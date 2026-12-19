package com.itantra.app.net

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.NetworkInfo
import android.net.wifi.WpsInfo
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceInfo
import android.net.wifi.p2p.nsd.WifiP2pDnsSdServiceRequest
import android.os.Build
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/** A nearby iTantra phone seen during discovery. */
data class NearbyPeer(
    val address: String,
    val name: String,
    val langCode: String?,
    val deviceId: String?,
    val busy: Boolean,
    val transport: TransportKind,
    val rssi: Int? = null,
    val lastSeen: Long = System.currentTimeMillis(),
)

/** An SOS seen in a nearby phone's discovery record (no connection needed). */
data class BroadcastSos(val id: Int, val name: String, val langCode: String, val packed: ByteArray)

/**
 * Wi-Fi Direct (WifiP2pManager, Android framework API only).
 * - Advertises a DNS-SD service "_itantra._tcp" whose TXT record carries: i=device id, n=name, l=language,
 *   b=busy, s=SOS (base64 of id|lang|packed text). Every scanning iTantra phone reads it, so an SOS reaches
 *   all nearby phones without pairing.
 * - Connecting forms a P2P group; the group owner listens on [PORT] and the other phone connects to it.
 */
class WifiDirect(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onLink: (Link, outgoing: Boolean) -> Unit,
    private val onSos: (BroadcastSos) -> Unit,
) {
    private val manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as WifiP2pManager?
    private var channel: WifiP2pManager.Channel? = null

    val peers = MutableStateFlow<Map<String, NearbyPeer>>(emptyMap())
    private val _enabled = MutableStateFlow(true)
    val enabled: StateFlow<Boolean> = _enabled
    val scanning = MutableStateFlow(false)
    val lastError = MutableStateFlow<String?>(null)

    private var txt: Map<String, String> = emptyMap()
    private var receiverRegistered = false
    private var discoveryJob: Job? = null
    private var serverSocket: ServerSocket? = null
    private var socketJob: Job? = null
    @Volatile private var outgoingAddress: String? = null
    @Volatile private var linkOpen = false

    val supported: Boolean get() = manager != null

    private val receiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(c: Context, intent: Intent) {
            when (intent.action) {
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    _enabled.value = state == WifiP2pManager.WIFI_P2P_STATE_ENABLED
                }
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> refreshPeerStatus()
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> {
                    @Suppress("DEPRECATION")
                    val info: NetworkInfo? = intent.getParcelableExtra(WifiP2pManager.EXTRA_NETWORK_INFO)
                    if (info?.isConnected == true) {
                        manager?.requestConnectionInfo(channel) { p2pInfo -> onGroupFormed(p2pInfo) }
                    }
                }
            }
        }
    }

    fun start() {
        val m = manager ?: return
        if (channel == null) channel = m.initialize(context, Looper.getMainLooper()) { channel = null }
        if (!receiverRegistered) {
            val f = IntentFilter().apply {
                addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
                addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            }
            ContextCompat.registerReceiver(context, receiver, f, ContextCompat.RECEIVER_NOT_EXPORTED)
            receiverRegistered = true
        }
        setupServiceListeners()
        publish()
        startDiscoveryLoop()
    }

    fun stop() {
        discoveryJob?.cancel(); discoveryJob = null
        scanning.value = false
        val m = manager ?: return
        try {
            m.stopPeerDiscovery(channel, null)
            m.clearServiceRequests(channel, null)
            m.clearLocalServices(channel, null)
        } catch (_: SecurityException) {}
        if (receiverRegistered) { try { context.unregisterReceiver(receiver) } catch (_: Exception) {}; receiverRegistered = false }
    }

    fun pauseScan() { discoveryJob?.cancel(); discoveryJob = null; scanning.value = false }
    fun resumeScan() { if (discoveryJob == null) startDiscoveryLoop() }

    /** Update what this phone advertises (name, language, busy flag, SOS). */
    fun setRecord(record: Map<String, String>) {
        txt = record
        publish()
    }

    @SuppressLint("MissingPermission")
    private fun publish() {
        val m = manager ?: return
        val ch = channel ?: return
        try {
            m.clearLocalServices(ch, object : WifiP2pManager.ActionListener {
                override fun onSuccess() = add()
                override fun onFailure(reason: Int) = add()
                fun add() {
                    try {
                        val info = WifiP2pDnsSdServiceInfo.newInstance("iTantra", SERVICE_TYPE, txt)
                        m.addLocalService(ch, info, null)
                    } catch (e: SecurityException) { lastError.value = "permission" }
                }
            })
        } catch (e: SecurityException) { lastError.value = "permission" }
    }

    @SuppressLint("MissingPermission")
    private fun setupServiceListeners() {
        val m = manager ?: return
        m.setDnsSdResponseListeners(channel,
            { _, _, _ -> },
            { fullDomain, record, device ->
                if (!fullDomain.contains(SERVICE_NAME)) return@setDnsSdResponseListeners
                val p = NearbyPeer(
                    address = device.deviceAddress,
                    name = record["n"]?.takeIf { it.isNotBlank() } ?: device.deviceName,
                    langCode = record["l"],
                    deviceId = record["i"],
                    busy = record["b"] == "1",
                    transport = TransportKind.WIFI_DIRECT,
                )
                peers.value = peers.value + (p.address to p)
                record["s"]?.let { s -> parseSos(s, p) }
            })
    }

    private fun parseSos(b64: String, p: NearbyPeer) {
        try {
            val raw = android.util.Base64.decode(b64, android.util.Base64.NO_WRAP)
            if (raw.size < 6) return
            val id = ((raw[0].toInt() and 0xFF) shl 24) or ((raw[1].toInt() and 0xFF) shl 16) or
                ((raw[2].toInt() and 0xFF) shl 8) or (raw[3].toInt() and 0xFF)
            val lang = com.itantra.app.core.Lang.fromIndex(raw[4].toInt() and 0xFF)?.code ?: return
            onSos(BroadcastSos(id, p.name, lang, raw.copyOfRange(5, raw.size)))
        } catch (_: Exception) {}
    }

    @SuppressLint("MissingPermission")
    private fun startDiscoveryLoop() {
        val m = manager ?: return
        discoveryJob?.cancel()
        discoveryJob = scope.launch(Dispatchers.Main) {
            scanning.value = true
            while (isActive) {
                try {
                    m.clearServiceRequests(channel, null)
                    m.addServiceRequest(channel, WifiP2pDnsSdServiceRequest.newInstance(), null)
                    m.discoverServices(channel, object : WifiP2pManager.ActionListener {
                        override fun onSuccess() { lastError.value = null }
                        override fun onFailure(reason: Int) { lastError.value = "discovery failed ($reason)" }
                    })
                    m.discoverPeers(channel, null)
                } catch (e: SecurityException) {
                    lastError.value = "permission"
                }
                // Forget phones not heard from for a while.
                val now = System.currentTimeMillis()
                peers.value = peers.value.filterValues { now - it.lastSeen < 60_000 }
                delay(12_000)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun refreshPeerStatus() {
        try {
            manager?.requestPeers(channel) { list ->
                val now = System.currentTimeMillis()
                val seen = list.deviceList.associateBy { it.deviceAddress }
                peers.value = peers.value.mapValues { (addr, p) ->
                    val d = seen[addr]
                    if (d != null) p.copy(lastSeen = now, busy = p.busy || d.status == WifiP2pDevice.CONNECTED && outgoingAddress != addr)
                    else p
                }
            }
        } catch (_: SecurityException) {}
    }

    @SuppressLint("MissingPermission")
    fun connect(address: String) {
        val m = manager ?: return
        outgoingAddress = address
        val config = WifiP2pConfig().apply {
            deviceAddress = address
            wps.setup = WpsInfo.PBC
            groupOwnerIntent = 0          // the phone that accepts becomes group owner
        }
        try {
            m.connect(channel, config, object : WifiP2pManager.ActionListener {
                override fun onSuccess() {}
                override fun onFailure(reason: Int) { lastError.value = "connect failed ($reason)"; outgoingAddress = null }
            })
        } catch (e: SecurityException) { lastError.value = "permission" }
    }

    fun cancelConnect() {
        outgoingAddress = null
        try { manager?.cancelConnect(channel, null) } catch (_: SecurityException) {}
        disconnect()
    }

    fun disconnect() {
        linkOpen = false
        socketJob?.cancel(); socketJob = null
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        try { manager?.removeGroup(channel, null) } catch (_: SecurityException) {}
    }

    private fun onGroupFormed(info: WifiP2pInfo) {
        if (!info.groupFormed || linkOpen) return
        linkOpen = true
        val outgoing = outgoingAddress != null
        socketJob?.cancel()
        socketJob = scope.launch(Dispatchers.IO) {
            try {
                val socket: Socket = if (info.isGroupOwner) {
                    val ss = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(PORT)) }
                    serverSocket = ss
                    ss.soTimeout = 30_000
                    ss.accept().also { try { ss.close() } catch (_: Exception) {} }
                } else {
                    var s: Socket? = null
                    var lastErr: Exception? = null
                    for (attempt in 0 until 15) {
                        try {
                            s = Socket().apply { connect(InetSocketAddress(info.groupOwnerAddress, PORT), 3000) }
                            break
                        } catch (e: Exception) { lastErr = e; delay(700) }
                    }
                    s ?: throw lastErr ?: IllegalStateException("no socket")
                }
                socket.tcpNoDelay = true
                val peerAddr = outgoingAddress ?: socket.inetAddress?.hostAddress ?: "p2p"
                val link = Link(TransportKind.WIFI_DIRECT, peerAddr, socket.getInputStream(), socket.getOutputStream(), socket)
                outgoingAddress = null
                onLink(link, outgoing)
            } catch (e: Exception) {
                Log.w(TAG, "socket setup failed: ${e.message}")
                lastError.value = "could not open the link"
                linkOpen = false
                disconnect()
            }
        }
    }

    /** The link was closed by the session: allow a new group/socket next time. */
    fun linkClosed() { linkOpen = false }

    companion object {
        private const val TAG = "WifiDirect"
        const val PORT = 8988
        const val SERVICE_NAME = "_itantra"
        const val SERVICE_TYPE = "_itantra._tcp"

        fun requiredPermissions(): List<String> = if (Build.VERSION.SDK_INT >= 33)
            listOf(android.Manifest.permission.NEARBY_WIFI_DEVICES)
        else listOf(android.Manifest.permission.ACCESS_FINE_LOCATION)
    }
}
