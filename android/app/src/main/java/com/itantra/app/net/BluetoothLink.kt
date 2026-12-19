package com.itantra.app.net

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Bluetooth Classic fallback (framework API only): an insecure RFCOMM server with the iTantra service UUID
 * and device discovery. Phones show up by their Bluetooth name; the HELLO exchange then tells us the
 * iTantra name and language. The other phone must be visible (Settings or the "Make visible" button).
 */
class BluetoothLink(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onLink: (Link, outgoing: Boolean) -> Unit,
) {
    private val adapter: BluetoothAdapter? =
        (context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager?)?.adapter

    val peers = MutableStateFlow<Map<String, NearbyPeer>>(emptyMap())
    val scanning = MutableStateFlow(false)
    val lastError = MutableStateFlow<String?>(null)
    val enabled: Boolean get() = adapter?.isEnabled == true
    val supported: Boolean get() = adapter != null

    private var serverJob: Job? = null
    private var scanJob: Job? = null
    private var server: BluetoothServerSocket? = null
    private var receiverRegistered = false
    @Volatile private var connecting = false

    private val receiver = object : BroadcastReceiver() {
        @SuppressLint("MissingPermission")
        override fun onReceive(c: Context, intent: Intent) {
            if (intent.action != BluetoothDevice.ACTION_FOUND) return
            val device: BluetoothDevice = (if (Build.VERSION.SDK_INT >= 33)
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)) ?: return
            val name = try { device.name } catch (_: SecurityException) { null } ?: return
            // Phones only (skip headsets, speakers, watches...).
            val major = try { device.bluetoothClass?.majorDeviceClass } catch (_: SecurityException) { null }
            if (major != null && major != android.bluetooth.BluetoothClass.Device.Major.PHONE) return
            val rssi = intent.getShortExtra(BluetoothDevice.EXTRA_RSSI, Short.MIN_VALUE).toInt().takeIf { it != Short.MIN_VALUE.toInt() }
            val p = NearbyPeer(device.address, name, null, null, false, TransportKind.BLUETOOTH, rssi)
            peers.value = peers.value + (p.address to p)
        }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        val a = adapter ?: return
        if (!a.isEnabled) { lastError.value = "Bluetooth is off"; return }
        if (!receiverRegistered) {
            ContextCompat.registerReceiver(context, receiver, IntentFilter(BluetoothDevice.ACTION_FOUND), ContextCompat.RECEIVER_EXPORTED)
            receiverRegistered = true
        }
        startServer()
        scanJob?.cancel()
        scanJob = scope.launch(Dispatchers.Main) {
            scanning.value = true
            while (isActive) {
                try {
                    if (!connecting) { a.cancelDiscovery(); a.startDiscovery() }
                } catch (e: SecurityException) { lastError.value = "permission" }
                val now = System.currentTimeMillis()
                peers.value = peers.value.filterValues { now - it.lastSeen < 90_000 }
                delay(15_000)
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startServer() {
        if (serverJob?.isActive == true) return
        serverJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                try {
                    val ss = adapter!!.listenUsingInsecureRfcommWithServiceRecord("iTantra", SERVICE_UUID)
                    server = ss
                    val socket = ss.accept()
                    try { ss.close() } catch (_: Exception) {}
                    val link = Link(TransportKind.BLUETOOTH, socket.remoteDevice.address, socket.inputStream, socket.outputStream, socket)
                    onLink(link, false)
                    // One link at a time: wait until it closes before listening again.
                    while (isActive && !link.closed) delay(500)
                } catch (e: Exception) {
                    if (!isActive) break
                    Log.i(TAG, "server: ${e.message}")
                    delay(2000)
                }
            }
        }
    }

    fun stop() {
        scanJob?.cancel(); scanJob = null
        scanning.value = false
        serverJob?.cancel(); serverJob = null
        try { server?.close() } catch (_: Exception) {}
        try { adapter?.cancelDiscovery() } catch (_: SecurityException) {}
        if (receiverRegistered) { try { context.unregisterReceiver(receiver) } catch (_: Exception) {}; receiverRegistered = false }
    }

    @SuppressLint("MissingPermission")
    fun connect(address: String) {
        val a = adapter ?: return
        connecting = true
        scope.launch(Dispatchers.IO) {
            try {
                a.cancelDiscovery()
                val device = a.getRemoteDevice(address)
                val socket = device.createInsecureRfcommSocketToServiceRecord(SERVICE_UUID)
                socket.connect()
                onLink(Link(TransportKind.BLUETOOTH, address, socket.inputStream, socket.outputStream, socket), true)
            } catch (e: Exception) {
                lastError.value = "Could not reach that phone over Bluetooth. Is iTantra open there?"
            } finally {
                connecting = false
            }
        }
    }

    companion object {
        private const val TAG = "BluetoothLink"
        val SERVICE_UUID: UUID = UUID.fromString("6a1f3c2e-9b7d-4e51-8f0a-17a7a0e7c001")

        fun requiredPermissions(): List<String> = if (Build.VERSION.SDK_INT >= 31)
            listOf(android.Manifest.permission.BLUETOOTH_SCAN, android.Manifest.permission.BLUETOOTH_CONNECT,
                android.Manifest.permission.BLUETOOTH_ADVERTISE)
        else listOf(android.Manifest.permission.ACCESS_FINE_LOCATION)
    }
}
