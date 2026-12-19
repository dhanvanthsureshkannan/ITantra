package com.itantra.app.session

import android.content.Context
import android.util.Base64
import android.util.Log
import com.itantra.app.core.Lang
import com.itantra.app.core.Prefs
import com.itantra.app.core.TextPack
import com.itantra.app.net.BluetoothLink
import com.itantra.app.net.BroadcastSos
import com.itantra.app.net.Hello
import com.itantra.app.net.Link
import com.itantra.app.net.NearbyPeer
import com.itantra.app.net.PType
import com.itantra.app.net.Packet
import com.itantra.app.net.TransportKind
import com.itantra.app.net.WifiDirect
import com.itantra.app.speech.LidEngine
import com.itantra.app.speech.MicPipeline
import com.itantra.app.speech.SttEngine
import com.itantra.app.speech.TtsEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

enum class Mode { WALKIE, DUPLEX }
enum class Floor { FREE, REQUESTING, ME, PEER }
enum class MsgStatus { SENDING, DELIVERED, FAILED, RECEIVED }

data class PeerInfo(val name: String, val lang: Lang, val deviceId: String, val address: String, val transport: TransportKind)

sealed interface Conn {
    data object Idle : Conn
    data class Outgoing(val name: String, val waitingAccept: Boolean) : Conn
    data class Incoming(val peer: PeerInfo) : Conn
    data class Connected(val peer: PeerInfo) : Conn
    data class Reconnecting(val peer: PeerInfo) : Conn
}

data class Caption(
    val id: Long,
    val mine: Boolean,
    val speaker: String,
    val lang: Lang,
    val text: String,
    val status: MsgStatus,
    val at: Long = System.currentTimeMillis(),
)

data class SosAlert(val key: String, val from: String, val lang: Lang, val text: String, val viaBroadcast: Boolean)

data class LinkQuality(val bars: Int, val label: String, val rttMs: Int?)

/**
 * The whole conversation logic, independent of the UI:
 * discovery -> consent handshake -> encrypted link -> push-to-talk floor lock / full duplex -> sentence packets
 * with ACK + retry + de-duplication -> TTS on the receiver, plus SOS (connected and broadcast).
 */
class SessionManager(
    private val context: Context,
    val prefs: Prefs,
    val stt: SttEngine,
    val tts: TtsEngine,
    val lid: LidEngine,
    private val scope: CoroutineScope,
) {
    val transport = MutableStateFlow(TransportKind.WIFI_DIRECT)
    val wifi = WifiDirect(context, scope, ::onLink, ::onBroadcastSos)
    val bluetooth = BluetoothLink(context, scope, ::onLink)
    val mic = MicPipeline(stt, lid, scope, isSpeakerBusy = { tts.isPlaying },
        language = { prefs.current.lang to prefs.current.autoDetect })

    val conn = MutableStateFlow<Conn>(Conn.Idle)
    val mode = MutableStateFlow(Mode.WALKIE)
    val floor = MutableStateFlow(Floor.FREE)
    val captions = MutableStateFlow<List<Caption>>(emptyList())
    val sosAlert = MutableStateFlow<SosAlert?>(null)
    val modeRequest = MutableStateFlow<Mode?>(null)
    val quality = MutableStateFlow(LinkQuality(0, "—", null))
    val muted = MutableStateFlow(false)
    val pttHeld = MutableStateFlow(false)
    val sosBroadcasting = MutableStateFlow(false)
    val notices = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val peerTalking = MutableStateFlow(false)

    val peers: StateFlow<List<NearbyPeer>> = combine(transport, wifi.peers, bluetooth.peers) { t, w, b ->
        (if (t == TransportKind.WIFI_DIRECT) w.values else b.values).sortedBy { it.name.lowercase() }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private var link: Link? = null
    private var outgoing = false
    private var myAccepted = false
    private var peerAccepted = false
    private var peerHello: Hello? = null
    private var lastPeer: PeerInfo? = null
    private val nextMsgId = AtomicInteger(Random.nextInt(1, 1 shl 20))
    private val nextCaptionId = AtomicInteger(1)
    private var seq = 0
    private val pendingAcks = ConcurrentHashMap<Int, Long>()       // msgId -> caption id
    private val seen = LinkedHashSet<String>()
    private val seenSos = HashSet<String>()
    private var pingJob: Job? = null
    private var reconnectJob: Job? = null
    private var floorTimeout: Job? = null
    private var sosJob: Job? = null
    private var sosRepeatJob: Job? = null
    private var lastPongAt = 0L
    private var peerFloorSince = 0L
    private var lastPeerTextAt = 0L
    private var started = false

    // ------------------------------------------------------------------ lifecycle

    fun start() {
        if (started) return
        started = true
        scope.launch(Dispatchers.Default) {
            while (isActive) {
                housekeeping()
                delay(1000)
            }
        }
        startDiscovery()
    }

    fun startDiscovery() {
        when (transport.value) {
            TransportKind.WIFI_DIRECT -> { bluetooth.stop(); wifi.start(); publishRecord() }
            TransportKind.BLUETOOTH -> { wifi.pauseScan(); bluetooth.start() }
        }
    }

    fun setTransport(t: TransportKind) {
        if (transport.value == t) return
        transport.value = t
        startDiscovery()
    }

    fun rescan() = startDiscovery()

    fun stopDiscovery() { wifi.pauseScan(); bluetooth.stop() }

    fun shutdown() {
        disconnect(notify = false)
        wifi.stop(); bluetooth.stop()
        tts.stopAll()
        started = false
    }

    fun publishRecord() {
        val s = prefs.current
        val rec = mutableMapOf(
            "v" to "1", "i" to s.deviceId, "n" to s.name.take(24), "l" to s.lang.code,
            "b" to if (conn.value is Conn.Connected) "1" else "0",
        )
        currentSosRecord?.let { rec["s"] = it }
        wifi.setRecord(rec)
    }

    // ------------------------------------------------------------------ connecting

    fun connectTo(peer: NearbyPeer) {
        if (conn.value !is Conn.Idle) return
        outgoing = true
        conn.value = Conn.Outgoing(peer.name, waitingAccept = false)
        when (peer.transport) {
            TransportKind.WIFI_DIRECT -> wifi.connect(peer.address)
            TransportKind.BLUETOOTH -> bluetooth.connect(peer.address)
        }
        // Give up if nothing happens.
        scope.launch {
            delay(45_000)
            val c = conn.value
            if (c is Conn.Outgoing) {
                notices.tryEmit("${c.name} did not answer")
                cancelOutgoing()
            }
        }
    }

    fun cancelOutgoing() {
        closeLink(sendBye = true)
        wifi.cancelConnect()
        conn.value = Conn.Idle
        outgoing = false
    }

    private fun onLink(newLink: Link, isOutgoing: Boolean) {
        val current = link
        if (current != null && !current.closed) { newLink.close(); return }
        link = newLink
        outgoing = isOutgoing || outgoing
        myAccepted = outgoing
        peerAccepted = false
        peerHello = null
        newLink.start(scope, ::onPacket) { onLinkClosed(newLink) }
        scope.launch {
            val s = prefs.current
            val hello = Hello(s.deviceId, s.name, s.lang.ordinal, newLink.crypto.publicKey, outgoing)
            newLink.send(Packet(PType.HELLO, body = hello.toBody(), lang = s.lang.ordinal), forcePlain = true)
            val c = conn.value
            if (c is Conn.Outgoing) conn.value = c.copy(waitingAccept = true)
        }
    }

    fun acceptIncoming() {
        val c = conn.value as? Conn.Incoming ?: return
        myAccepted = true
        scope.launch { send(Packet(PType.ACCEPT)) ; maybeConnected(c.peer) }
    }

    fun rejectIncoming() {
        scope.launch {
            send(Packet(PType.REJECT))
            delay(300)
            closeLink(sendBye = false)
            wifi.disconnect()
            conn.value = Conn.Idle
        }
    }

    private fun maybeConnected(peer: PeerInfo) {
        if (!(myAccepted && peerAccepted)) return
        lastPeer = peer
        conn.value = Conn.Connected(peer)
        outgoing = false
        mode.value = Mode.WALKIE
        floor.value = Floor.FREE
        prefs.update { it.copy(lastPeerName = peer.name, lastPeerAddress = peer.address) }
        publishRecord()
        wifi.pauseScan()
        startPing()
    }

    fun disconnect(notify: Boolean = true) {
        reconnectJob?.cancel()
        mic.stop()
        closeLink(sendBye = true)
        wifi.disconnect()
        conn.value = Conn.Idle
        floor.value = Floor.FREE
        mode.value = Mode.WALKIE
        modeRequest.value = null
        lastPeer = null
        publishRecord()
        if (notify) startDiscovery()
    }

    private fun closeLink(sendBye: Boolean) {
        val l = link ?: return
        link = null
        pingJob?.cancel()
        if (sendBye && !l.closed) scope.launch { l.send(Packet(PType.BYE)); l.close() } else l.close()
        wifi.linkClosed()
    }

    private fun onLinkClosed(closed: Link) {
        if (link !== closed && link != null) return
        link = null
        pingJob?.cancel()
        wifi.linkClosed()
        mic.stop()
        floor.value = Floor.FREE
        when (val c = conn.value) {
            is Conn.Connected -> startReconnect(c.peer)
            is Conn.Outgoing -> { notices.tryEmit("Could not connect to ${c.name}"); conn.value = Conn.Idle; startDiscovery() }
            is Conn.Incoming -> { conn.value = Conn.Idle; startDiscovery() }
            else -> {}
        }
    }

    private fun startReconnect(peer: PeerInfo) {
        conn.value = Conn.Reconnecting(peer)
        wifi.disconnect()
        startDiscovery()
        reconnectJob?.cancel()
        reconnectJob = scope.launch {
            val iRetry = prefs.current.deviceId < peer.deviceId   // only one side dials, to avoid collisions
            val until = System.currentTimeMillis() + 25_000
            while (isActive && System.currentTimeMillis() < until && conn.value is Conn.Reconnecting) {
                if (iRetry) {
                    outgoing = true
                    when (peer.transport) {
                        TransportKind.WIFI_DIRECT -> wifi.connect(peer.address)
                        TransportKind.BLUETOOTH -> bluetooth.connect(peer.address)
                    }
                }
                delay(8_000)
            }
            if (conn.value is Conn.Reconnecting) {
                notices.tryEmit("Lost the connection to ${peer.name}")
                outgoing = false
                conn.value = Conn.Idle
                lastPeer = null
                publishRecord()
                startDiscovery()
            }
        }
    }

    // ------------------------------------------------------------------ packets

    private suspend fun send(p: Packet): Boolean = link?.send(p) ?: false

    private fun newId() = nextMsgId.incrementAndGet()

    private suspend fun onPacket(p: Packet) {
        val l = link ?: return
        when (p.type) {
            PType.HELLO -> onHello(l, p)
            PType.ACCEPT -> { peerAccepted = true; peerInfo(l)?.let { maybeConnected(it) } }
            PType.REJECT -> {
                notices.tryEmit("${peerHello?.name ?: "They"} declined")
                closeLink(sendBye = false); wifi.disconnect(); conn.value = Conn.Idle; outgoing = false; startDiscovery()
            }
            PType.BYE -> {
                notices.tryEmit("${peerHello?.name ?: "The other phone"} ended the session")
                reconnectJob?.cancel()
                closeLink(sendBye = false); wifi.disconnect()
                conn.value = Conn.Idle; floor.value = Floor.FREE; mode.value = Mode.WALKIE; mic.stop()
                lastPeer = null; publishRecord(); startDiscovery()
            }
            PType.PING -> send(Packet(PType.PONG, msgId = p.msgId, timeMs = p.timeMs))
            PType.PONG -> {
                lastPongAt = System.currentTimeMillis()
                val rtt = (lastPongAt - p.timeMs).toInt().coerceAtLeast(0)
                quality.value = when {
                    rtt < 80 -> LinkQuality(4, "Strong", rtt)
                    rtt < 200 -> LinkQuality(3, "Good", rtt)
                    rtt < 500 -> LinkQuality(2, "Fair", rtt)
                    else -> LinkQuality(1, "Weak", rtt)
                }
            }
            PType.TEXT -> onText(p, sos = false)
            PType.SOS -> onText(p, sos = true)
            PType.ACK -> {
                val capId = pendingAcks.remove(p.msgId) ?: return
                setStatus(capId, MsgStatus.DELIVERED)
            }
            PType.FLOOR_REQ -> {
                val myId = prefs.current.deviceId
                val peerId = peerHello?.deviceId ?: ""
                val iWin = floor.value == Floor.ME || (floor.value == Floor.REQUESTING && myId < peerId)
                if (iWin) send(Packet(PType.FLOOR_DENY, msgId = p.msgId))
                else {
                    floor.value = Floor.PEER; peerFloorSince = System.currentTimeMillis()
                    send(Packet(PType.FLOOR_GRANT, msgId = p.msgId))
                }
            }
            PType.FLOOR_GRANT -> if (floor.value == Floor.REQUESTING) {
                floorTimeout?.cancel()
                if (pttHeld.value) { floor.value = Floor.ME; startTalking() }
                else { floor.value = Floor.FREE; send(Packet(PType.FLOOR_RELEASE)) }
            }
            PType.FLOOR_DENY -> if (floor.value == Floor.REQUESTING) {
                floorTimeout?.cancel()
                floor.value = Floor.PEER; peerFloorSince = System.currentTimeMillis()
                notices.tryEmit("Only one person can speak at a time")
            }
            PType.FLOOR_RELEASE -> if (floor.value == Floor.PEER) floor.value = Floor.FREE
            PType.MODE_REQ -> {
                val m = Mode.entries.getOrNull(p.body.firstOrNull()?.toInt() ?: -1) ?: return
                if (m == Mode.WALKIE) { applyMode(Mode.WALKIE); send(Packet(PType.MODE_ACCEPT, body = byteArrayOf(m.ordinal.toByte()))) }
                else modeRequest.value = m
            }
            PType.MODE_ACCEPT -> {
                val m = Mode.entries.getOrNull(p.body.firstOrNull()?.toInt() ?: -1) ?: return
                applyMode(m)
            }
            PType.MODE_DECLINE -> notices.tryEmit("${peerHello?.name ?: "They"} prefers walkie-talkie mode")
        }
    }

    private suspend fun onHello(l: Link, p: Packet) {
        val h = Hello.parse(p.body) ?: return
        try {
            l.crypto.derive(h.publicKey, prefs.current.deviceId, h.deviceId)
        } catch (e: Exception) {
            Log.w(TAG, "key agreement failed", e); l.close(); return
        }
        peerHello = h
        val peer = peerInfo(l) ?: return
        val c = conn.value
        when {
            // The same phone coming back after a drop: resume without asking again.
            c is Conn.Reconnecting && c.peer.deviceId == h.deviceId -> {
                myAccepted = true
                reconnectJob?.cancel()
                send(Packet(PType.ACCEPT))
                maybeConnected(peer)
            }
            outgoing -> {
                // The phone that asked has consented already; the other one shows the Accept dialog.
                conn.value = Conn.Outgoing(peer.name, waitingAccept = true)
                send(Packet(PType.ACCEPT))
            }
            else -> conn.value = Conn.Incoming(peer)
        }
    }

    private fun peerInfo(l: Link): PeerInfo? {
        val h = peerHello ?: return null
        return PeerInfo(h.name.ifBlank { "Phone" }, Lang.fromIndex(h.lang) ?: Lang.HI, h.deviceId, l.peerAddress, l.transport)
    }

    private suspend fun onText(p: Packet, sos: Boolean) {
        send(Packet(PType.ACK, msgId = p.msgId))
        val key = "${peerHello?.deviceId}:${p.msgId}"
        if (!seen.add(key)) return                       // duplicate (a retry whose ACK was lost)
        if (seen.size > 500) seen.remove(seen.first())
        val lang = Lang.fromIndex(p.lang) ?: return
        val text = TextPack.decode(p.body, lang)
        val from = peerHello?.name ?: "Phone"
        lastPeerTextAt = System.currentTimeMillis()
        if (floor.value == Floor.PEER) peerFloorSince = lastPeerTextAt
        if (sos) {
            showSos(SosAlert("${peerHello?.deviceId}:${p.msgId}", from, lang, text, viaBroadcast = false))
            return
        }
        val cap = Caption(nextCaptionId.getAndIncrement().toLong(), false, from, lang, text, MsgStatus.RECEIVED)
        addCaption(cap)
        if (prefs.current.autoPlay) tts.enqueue(TtsEngine.Job(cap.id, text, lang, priority = false, speed = prefs.current.ttsSpeed))
    }

    // ------------------------------------------------------------------ talking

    /** Push-to-talk pressed. */
    fun pttDown() {
        if (conn.value !is Conn.Connected || mode.value != Mode.WALKIE) return
        pttHeld.value = true
        when (floor.value) {
            Floor.PEER -> notices.tryEmit("${peerHello?.name ?: "The other person"} is speaking")
            Floor.FREE -> {
                floor.value = Floor.REQUESTING
                scope.launch {
                    if (!send(Packet(PType.FLOOR_REQ, msgId = newId()))) { floor.value = Floor.FREE; return@launch }
                    floorTimeout?.cancel()
                    floorTimeout = scope.launch {
                        delay(2500)
                        if (floor.value == Floor.REQUESTING) { floor.value = Floor.FREE; notices.tryEmit("No answer from the other phone") }
                    }
                }
            }
            else -> {}
        }
    }

    /** Push-to-talk released: finish the last sentence, then give the floor back. */
    fun pttUp() {
        pttHeld.value = false
        if (floor.value == Floor.ME) mic.stop()
    }

    private fun startTalking() {
        tts.stopAll()
        mic.start(duplex = false, onSentence = { text, lang, _ -> sendSentence(text, lang) }) {
            if (floor.value == Floor.ME) { floor.value = Floor.FREE; send(Packet(PType.FLOOR_RELEASE)) }
        }
    }

    private suspend fun sendSentence(text: String, lang: Lang) {
        val cap = Caption(nextCaptionId.getAndIncrement().toLong(), true, "You", lang, text, MsgStatus.SENDING)
        addCaption(cap)
        val id = newId()
        pendingAcks[id] = cap.id
        val packet = Packet(PType.TEXT, msgId = id, seq = ++seq, lang = lang.ordinal, body = TextPack.encode(text, lang))
        reliableSend(packet, cap.id)
    }

    private fun reliableSend(packet: Packet, captionId: Long?) {
        scope.launch {
            repeat(4) { attempt ->
                if (attempt > 0 && !pendingAcks.containsKey(packet.msgId)) return@launch
                send(packet)
                delay(1500)
                if (!pendingAcks.containsKey(packet.msgId)) return@launch
            }
            if (pendingAcks.remove(packet.msgId) != null && captionId != null) setStatus(captionId, MsgStatus.FAILED)
        }
    }

    fun requestMode(m: Mode) {
        if (conn.value !is Conn.Connected || mode.value == m) return
        if (m == Mode.WALKIE) applyMode(Mode.WALKIE)
        scope.launch { send(Packet(PType.MODE_REQ, body = byteArrayOf(m.ordinal.toByte()))) }
        if (m == Mode.DUPLEX) notices.tryEmit("Asking ${peerHello?.name ?: "the other phone"} to switch to phone mode…")
    }

    fun answerModeRequest(accept: Boolean) {
        val m = modeRequest.value ?: return
        modeRequest.value = null
        scope.launch {
            if (accept) { send(Packet(PType.MODE_ACCEPT, body = byteArrayOf(m.ordinal.toByte()))); applyMode(m) }
            else send(Packet(PType.MODE_DECLINE))
        }
    }

    private fun applyMode(m: Mode) {
        if (mode.value == m && !(m == Mode.DUPLEX && !mic.active.value)) return
        mic.stop()
        floor.value = Floor.FREE
        mode.value = m
        if (m == Mode.DUPLEX && !muted.value) scope.launch { delay(300); startDuplexMic() }
    }

    private fun startDuplexMic() {
        if (mode.value != Mode.DUPLEX || conn.value !is Conn.Connected) return
        mic.start(duplex = true, onSentence = { text, lang, _ -> sendSentence(text, lang) })
    }

    fun setMuted(m: Boolean) {
        muted.value = m
        if (mode.value != Mode.DUPLEX) return
        if (m) mic.stop() else scope.launch { delay(300); startDuplexMic() }
    }

    fun replay(c: Caption) {
        tts.enqueue(TtsEngine.Job(c.id, c.text, c.lang, priority = false, speed = prefs.current.ttsSpeed))
    }

    // ------------------------------------------------------------------ SOS

    private var currentSosRecord: String? = null

    /** Sends an SOS to the connected phone (if any) and broadcasts it to every nearby iTantra phone. */
    fun sendSos() {
        val s = prefs.current
        val text = prefs.sosMessage()
        val id = Random.nextInt(1, Int.MAX_VALUE)
        if (conn.value is Conn.Connected) {
            val packet = Packet(PType.SOS, msgId = id, seq = ++seq, lang = s.lang.ordinal, body = TextPack.encode(text, s.lang))
            pendingAcks[id] = -1
            reliableSend(packet, null)
        }
        // Broadcast in the Wi-Fi Direct discovery record: id(4) | lang(1) | packed text, at most ~150 bytes.
        var cut = text
        var packed = TextPack.encode(cut, s.lang)
        while (packed.size > 145 && cut.length > 10) {
            cut = cut.dropLast(8)
            packed = TextPack.encode(cut, s.lang)
        }
        val raw = byteArrayOf((id ushr 24).toByte(), (id ushr 16).toByte(), (id ushr 8).toByte(), id.toByte(), s.lang.ordinal.toByte()) + packed
        currentSosRecord = Base64.encodeToString(raw, Base64.NO_WRAP)
        sosBroadcasting.value = true
        publishRecord()
        if (transport.value != TransportKind.WIFI_DIRECT) wifi.start()
        notices.tryEmit("SOS sent to every nearby iTantra phone")
        sosJob?.cancel()
        sosJob = scope.launch {
            delay(5 * 60_000L)
            stopSosBroadcast()
        }
    }

    fun stopSosBroadcast() {
        sosJob?.cancel()
        currentSosRecord = null
        sosBroadcasting.value = false
        publishRecord()
    }

    private fun onBroadcastSos(b: BroadcastSos) {
        val lang = Lang.fromCode(b.langCode) ?: return
        val text = try { TextPack.decode(b.packed, lang) } catch (_: Exception) { return }
        showSos(SosAlert("b:${b.id}", b.name, lang, text, viaBroadcast = true))
    }

    private fun showSos(a: SosAlert) {
        synchronized(seenSos) { if (!seenSos.add(a.key)) return }
        sosAlert.value = a
        tts.enqueue(TtsEngine.Job(-a.key.hashCode().toLong(), a.text, a.lang, priority = true))
        sosRepeatJob?.cancel()
        sosRepeatJob = scope.launch {
            repeat(3) {
                delay(20_000)
                if (sosAlert.value?.key != a.key) return@launch
                tts.enqueue(TtsEngine.Job(-a.key.hashCode().toLong(), a.text, a.lang, priority = true))
            }
        }
    }

    fun acknowledgeSos() {
        sosRepeatJob?.cancel()
        sosAlert.value = null
        tts.stopAll()
    }

    // ------------------------------------------------------------------ helpers

    private fun startPing() {
        pingJob?.cancel()
        lastPongAt = System.currentTimeMillis()
        pingJob = scope.launch {
            while (isActive && link != null) {
                send(Packet(PType.PING, msgId = newId()))
                delay(2000)
                if (System.currentTimeMillis() - lastPongAt > 6000) quality.value = LinkQuality(1, "Weak", null)
            }
        }
    }

    private fun housekeeping() {
        val now = System.currentTimeMillis()
        // Captions are temporary: they fade a few seconds after they are spoken / sent.
        val speaking = tts.speakingId.value
        captions.value = captions.value.filter { c ->
            c.id == speaking || c.status == MsgStatus.SENDING || now - c.at < CAPTION_TTL_MS
        }
        // A peer that holds the floor without sending anything for too long loses it (stale lock).
        if (floor.value == Floor.PEER && now - peerFloorSince > 45_000) floor.value = Floor.FREE
        peerTalking.value = floor.value == Floor.PEER || now - lastPeerTextAt < 2500
    }

    private fun addCaption(c: Caption) {
        captions.value = (captions.value + c).takeLast(4)
    }

    private fun setStatus(captionId: Long, status: MsgStatus) {
        captions.value = captions.value.map { if (it.id == captionId) it.copy(status = status, at = System.currentTimeMillis()) else it }
    }

    companion object {
        private const val TAG = "Session"
        const val CAPTION_TTL_MS = 12_000L
    }
}
