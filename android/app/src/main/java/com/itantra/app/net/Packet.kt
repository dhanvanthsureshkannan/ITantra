package com.itantra.app.net

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.zip.CRC32

/** Message types on the link. */
object PType {
    const val HELLO = 1          // plaintext: device id, name, language, EC public key, initiator flag
    const val ACCEPT = 2
    const val REJECT = 3
    const val TEXT = 4           // one recognised sentence (packed text)
    const val ACK = 5            // delivery receipt for TEXT / SOS
    const val FLOOR_REQ = 6
    const val FLOOR_GRANT = 7
    const val FLOOR_DENY = 8
    const val FLOOR_RELEASE = 9
    const val MODE_REQ = 10      // body: mode ordinal
    const val MODE_ACCEPT = 11
    const val MODE_DECLINE = 12
    const val SOS = 13           // distress alert (packed text)
    const val PING = 14
    const val PONG = 15
    const val BYE = 16
}

/**
 * Wire envelope (all integers big-endian):
 *   u8 version | u8 type | u32 msgId | u32 seq | u64 timeMs | u8 lang | u8 flags | u16 bodyLen | body | u32 crc32
 * The CRC covers everything before it. On an encrypted link the whole envelope is then sealed with AES-GCM.
 */
data class Packet(
    val type: Int,
    val msgId: Int = 0,
    val seq: Int = 0,
    val timeMs: Long = System.currentTimeMillis(),
    val lang: Int = 0,
    val flags: Int = 0,
    val body: ByteArray = ByteArray(0),
) {
    fun toBytes(): ByteArray {
        val bos = ByteArrayOutputStream(24 + body.size)
        DataOutputStream(bos).apply {
            writeByte(VERSION); writeByte(type); writeInt(msgId); writeInt(seq); writeLong(timeMs)
            writeByte(lang); writeByte(flags); writeShort(body.size); write(body)
        }
        val crc = CRC32().apply { update(bos.toByteArray()) }.value.toInt()
        DataOutputStream(bos).writeInt(crc)
        return bos.toByteArray()
    }

    companion object {
        const val VERSION = 1
        const val MAX_BODY = 4096

        /** Returns null for a corrupt or unknown packet (bad CRC, wrong version, bad length). */
        fun fromBytes(b: ByteArray): Packet? = try {
            if (b.size < 26) null else {
                val crcExpected = DataInputStream(ByteArrayInputStream(b, b.size - 4, 4)).readInt()
                val crc = CRC32().apply { update(b, 0, b.size - 4) }.value.toInt()
                if (crc != crcExpected) null else {
                    val d = DataInputStream(ByteArrayInputStream(b, 0, b.size - 4))
                    val v = d.readUnsignedByte()
                    if (v != VERSION) null else {
                        val type = d.readUnsignedByte(); val id = d.readInt(); val seq = d.readInt(); val t = d.readLong()
                        val lang = d.readUnsignedByte(); val flags = d.readUnsignedByte(); val len = d.readUnsignedShort()
                        if (len > MAX_BODY) null else {
                            val body = ByteArray(len); d.readFully(body)
                            Packet(type, id, seq, t, lang, flags, body)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            null
        }
    }
}

/** HELLO body. */
data class Hello(val deviceId: String, val name: String, val lang: Int, val publicKey: ByteArray, val initiator: Boolean) {
    fun toBody(): ByteArray {
        val bos = ByteArrayOutputStream()
        DataOutputStream(bos).apply {
            writeUTF(deviceId.take(32)); writeUTF(name.take(40)); writeByte(lang)
            writeShort(publicKey.size); write(publicKey); writeBoolean(initiator)
        }
        return bos.toByteArray()
    }

    companion object {
        fun parse(body: ByteArray): Hello? = try {
            val d = DataInputStream(ByteArrayInputStream(body))
            val id = d.readUTF(); val name = d.readUTF(); val lang = d.readUnsignedByte()
            val k = ByteArray(d.readUnsignedShort()); d.readFully(k)
            Hello(id, name, lang, k, d.readBoolean())
        } catch (e: Exception) {
            null
        }
    }
}
