package com.itantra.app.net

import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Session encryption: ephemeral ECDH (P-256) key agreement during HELLO, then AES-256-GCM for every packet.
 * Key = SHA-256(shared secret || both device ids in sorted order || "itantra-v1").
 * Only standard Java/Android crypto (no third-party SDK).
 */
class SessionCrypto {
    private val keyPair: KeyPair = KeyPairGenerator.getInstance("EC").apply {
        initialize(ECGenParameterSpec("secp256r1"))
    }.generateKeyPair()
    private var key: SecretKeySpec? = null
    private val random = SecureRandom()

    val publicKey: ByteArray get() = keyPair.public.encoded
    val ready: Boolean get() = key != null

    fun derive(peerPublic: ByteArray, myId: String, peerId: String) {
        val pub = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(peerPublic))
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(keyPair.private)
        ka.doPhase(pub, true)
        val secret = ka.generateSecret()
        val ids = listOf(myId, peerId).sorted().joinToString("|")
        val md = MessageDigest.getInstance("SHA-256")
        md.update(secret); md.update(ids.toByteArray()); md.update("itantra-v1".toByteArray())
        key = SecretKeySpec(md.digest(), "AES")
    }

    /** nonce(12) || ciphertext+tag */
    fun seal(plain: ByteArray): ByteArray {
        val nonce = ByteArray(12).also { random.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce))
        return nonce + c.doFinal(plain)
    }

    /** Returns null when the packet was tampered with or sealed with another key. */
    fun open(sealed: ByteArray): ByteArray? = try {
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 0, 12))
        c.doFinal(sealed, 12, sealed.size - 12)
    } catch (e: Exception) {
        null
    }
}
