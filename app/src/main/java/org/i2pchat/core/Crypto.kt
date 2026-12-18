package org.i2pchat.core

import org.bouncycastle.crypto.agreement.X25519Agreement
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.X25519PrivateKeyParameters
import org.bouncycastle.crypto.params.X25519PublicKeyParameters
import java.security.MessageDigest
import java.security.SecureRandom

class Identity(val priv: ByteArray, val pub: ByteArray)

/**
 * Per-connection secure channel between two contacts whose long-term X25519 keys are known.
 *
 * Both parties contribute an ephemeral key, and the session key mixes four Diffie-Hellman results:
 *   ee (ephemeral-ephemeral: forward secrecy), es, se (each side proves possession of its static key),
 *   ss (static-static). Frames are ChaCha20-Poly1305 with a per-direction counter nonce.
 * No key is ever reused across connections. This is a Noise-style design, but it is custom:
 * have it reviewed before trusting it with anything that matters.
 */
object Crypto {
    private val rng = SecureRandom()

    fun newIdentity(): Identity {
        val k = X25519PrivateKeyParameters(rng)
        return Identity(k.encoded, k.generatePublicKey().encoded)
    }

    private fun dh(priv: ByteArray, pub: ByteArray): ByteArray {
        val a = X25519Agreement()
        a.init(X25519PrivateKeyParameters(priv, 0))
        val out = ByteArray(32)
        a.calculateAgreement(X25519PublicKeyParameters(pub, 0), out, 0)
        if (out.all { it == 0.toByte() }) throw SecurityException("degenerate DH output")
        return out
    }

    class Keys(val send: ByteArray, val recv: ByteArray)

    fun derive(initiator: Boolean, ourStatic: Identity, theirStaticPub: ByteArray, ourEph: Identity, theirEphPub: ByteArray): Keys {
        val ee = dh(ourEph.priv, theirEphPub)
        val ss = dh(ourStatic.priv, theirStaticPub)
        // x1 = DH(eInit, sResp), x2 = DH(sInit, eResp): same bytes on both sides.
        val x1 = if (initiator) dh(ourEph.priv, theirStaticPub) else dh(ourStatic.priv, theirEphPub)
        val x2 = if (initiator) dh(ourStatic.priv, theirEphPub) else dh(ourEph.priv, theirStaticPub)
        val md = MessageDigest.getInstance("SHA-256")
        if (initiator) {
            md.update(ourStatic.pub); md.update(ourEph.pub); md.update(theirStaticPub); md.update(theirEphPub)
        } else {
            md.update(theirStaticPub); md.update(theirEphPub); md.update(ourStatic.pub); md.update(ourEph.pub)
        }
        val salt = md.digest()
        val hkdf = HKDFBytesGenerator(SHA256Digest())
        hkdf.init(HKDFParameters(ee + x1 + x2 + ss, salt, "i2pchat-v1".toByteArray()))
        val out = ByteArray(64)
        hkdf.generateBytes(out, 0, 64)
        val a = out.copyOfRange(0, 32)
        val b = out.copyOfRange(32, 64)
        return if (initiator) Keys(a, b) else Keys(b, a)
    }

    class Channel(private val sendKey: ByteArray, private val recvKey: ByteArray) {
        private var sc = 0L
        private var rc = 0L
        fun seal(pt: ByteArray): ByteArray = aead(true, sendKey, sc++, pt)
        fun open(ct: ByteArray): ByteArray = aead(false, recvKey, rc++, ct)

        private fun aead(enc: Boolean, key: ByteArray, ctr: Long, data: ByteArray): ByteArray {
            val nonce = ByteArray(12)
            for (i in 0 until 8) nonce[11 - i] = (ctr ushr (8 * i)).toByte()
            val c = ChaCha20Poly1305()
            c.init(enc, AEADParameters(KeyParameter(key), 128, nonce))
            val out = ByteArray(c.getOutputSize(data.size))
            var n = c.processBytes(data, 0, data.size, out, 0)
            n += c.doFinal(out, n)
            return out.copyOf(n)
        }
    }

    /** Short human-comparable fingerprint of a public key. */
    fun fingerprint(pub: ByteArray): String {
        val h = MessageDigest.getInstance("SHA-256").digest(pub)
        return h.take(10).joinToString("") { "%02X".format(it) }.chunked(4).joinToString(" ")
    }
}
