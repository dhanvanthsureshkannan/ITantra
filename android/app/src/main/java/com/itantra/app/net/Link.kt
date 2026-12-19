package com.itantra.app.net

import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream

enum class TransportKind(val label: String) { WIFI_DIRECT("Wi-Fi Direct"), BLUETOOTH("Bluetooth") }

/**
 * A byte-stream connection to one peer (a TCP socket over Wi-Fi Direct or an RFCOMM socket over Bluetooth),
 * framed as  u8 sealed | u16 length | bytes.  Frames are AES-GCM sealed once [crypto] is ready.
 */
class Link(
    val transport: TransportKind,
    val peerAddress: String,
    private val input: InputStream,
    private val output: OutputStream,
    private val closeable: Closeable,
) {
    val crypto = SessionCrypto()
    private val writeLock = Mutex()
    private var readJob: Job? = null
    @Volatile var closed = false
        private set

    fun start(scope: CoroutineScope, onPacket: suspend (Packet) -> Unit, onClosed: () -> Unit) {
        readJob = scope.launch(Dispatchers.IO) {
            val din = DataInputStream(input)
            try {
                while (!closed) {
                    val sealed = din.readUnsignedByte() == 1
                    val len = din.readUnsignedShort()
                    if (len > Packet.MAX_BODY + 128) throw IllegalStateException("frame too large: $len")
                    val frame = ByteArray(len)
                    din.readFully(frame)
                    val plain = if (sealed) crypto.open(frame) else frame
                    if (plain == null) { Log.w(TAG, "dropped a packet that failed authentication"); continue }
                    if (!sealed && crypto.ready) { Log.w(TAG, "dropped a plaintext packet on a secure link"); continue }
                    val p = Packet.fromBytes(plain)
                    if (p == null) { Log.w(TAG, "dropped a corrupt packet"); continue }
                    onPacket(p)
                }
            } catch (e: Exception) {
                if (!closed) Log.i(TAG, "link closed: ${e.message}")
            } finally {
                close()
                onClosed()
            }
        }
    }

    /** Returns false when the link is gone. */
    suspend fun send(p: Packet, forcePlain: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        if (closed) return@withContext false
        try {
            val bytes = p.toBytes()
            val sealed = crypto.ready && !forcePlain
            val frame = if (sealed) crypto.seal(bytes) else bytes
            writeLock.withLock {
                val out = DataOutputStream(output)
                out.writeByte(if (sealed) 1 else 0)
                out.writeShort(frame.size)
                out.write(frame)
                out.flush()
            }
            true
        } catch (e: Exception) {
            close()
            false
        }
    }

    fun close() {
        if (closed) return
        closed = true
        try { closeable.close() } catch (_: Exception) {}
    }

    companion object { private const val TAG = "Link" }
}
