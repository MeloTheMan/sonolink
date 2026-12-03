package dev.sonolink.core.security

import dev.sonolink.core.util.Address
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Seals and opens packet payloads of a protected session (design §9).
 *
 * A sealed payload is `nonce(4) ‖ ciphertext ‖ tag(6)`; the tag authenticates the packet header (with the
 * `SEALED` flag already set), the nonce and the ciphertext.
 */
public interface SessionCipher {
    /** 16-bit key tag carried in the beacons of the session, so that joiners can check their code first. */
    public val keyTag: Int

    /** Seals [plaintext] of a packet with [header] (10 bytes, `SEALED` set) sent by [source] with [nonce]. */
    public fun seal(header: ByteArray, source: Address, nonce: Int, plaintext: ByteArray): ByteArray

    /** Opens [sealed] of a packet with [header] sent by [source]; null when it is too short or not authentic. */
    public fun open(header: ByteArray, source: Address, sealed: ByteArray): ByteArray?

    /** Sizes of the sealed format. */
    public companion object {
        /** Nonce bytes in front of the ciphertext. */
        public const val NONCE_SIZE: Int = 4

        /** Truncated HMAC-SHA256 tag bytes after the ciphertext. */
        public const val TAG_SIZE: Int = 6

        /** Bytes added to a payload by sealing. */
        public const val OVERHEAD: Int = NONCE_SIZE + TAG_SIZE
    }
}

/**
 * [SessionCipher] keyed by a passphrase: PBKDF2-HMAC-SHA256 (10,000 iterations, salt `"SonoLink/v1/" + appTag`)
 * gives a 16-byte AES-128-CTR key and a 16-byte HMAC-SHA256 key. Key derivation takes a few milliseconds of CPU,
 * so build one instance per session, not per packet. The passphrase is not kept.
 *
 * @param passphrase the group code (not empty).
 * @param appTag app tag of the session; the same code in two apps gives two different keys.
 */
public class PassphraseCipher(passphrase: String, appTag: Int) : SessionCipher {
    private val encKey: SecretKeySpec
    private val macKey: SecretKeySpec

    init {
        require(passphrase.isNotEmpty()) { "passphrase must not be empty" }
        require(appTag in 0..0xFF) { "appTag must fit in one byte: $appTag" }
        val chars = passphrase.toCharArray()
        val spec = PBEKeySpec(chars, "SonoLink/v1/$appTag".encodeToByteArray(), ITERATIONS, 256)
        val bytes = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
        encKey = SecretKeySpec(bytes.copyOfRange(0, 16), "AES")
        macKey = SecretKeySpec(bytes.copyOfRange(16, 32), MAC_ALGORITHM)
        bytes.fill(0)
    }

    override val keyTag: Int = mac(KEY_TAG_LABEL).let { ((it[0].toInt() and 0xFF) shl 8) or (it[1].toInt() and 0xFF) }

    override fun seal(header: ByteArray, source: Address, nonce: Int, plaintext: ByteArray): ByteArray {
        val out = ByteArray(SessionCipher.NONCE_SIZE + plaintext.size + SessionCipher.TAG_SIZE)
        for (i in 0 until SessionCipher.NONCE_SIZE) out[i] = (nonce ushr (24 - 8 * i)).toByte()
        val ct = ctr(out, source, plaintext, 0, plaintext.size)
        ct.copyInto(out, SessionCipher.NONCE_SIZE)
        val tag = mac(header, out, SessionCipher.NONCE_SIZE + ct.size)
        tag.copyInto(out, SessionCipher.NONCE_SIZE + ct.size, 0, SessionCipher.TAG_SIZE)
        return out
    }

    override fun open(header: ByteArray, source: Address, sealed: ByteArray): ByteArray? {
        if (sealed.size < SessionCipher.OVERHEAD) return null
        val body = sealed.size - SessionCipher.TAG_SIZE
        val expected = mac(header, sealed, body).copyOf(SessionCipher.TAG_SIZE)
        if (!MessageDigest.isEqual(expected, sealed.copyOfRange(body, sealed.size))) return null
        return ctr(sealed, source, sealed, SessionCipher.NONCE_SIZE, body - SessionCipher.NONCE_SIZE)
    }

    /** AES-CTR over `data[offset, offset + length)` with IV `nonce(4, from nonceSrc) ‖ source(2) ‖ 0…0`. */
    private fun ctr(nonceSrc: ByteArray, source: Address, data: ByteArray, offset: Int, length: Int): ByteArray {
        val iv = ByteArray(16)
        nonceSrc.copyInto(iv, 0, 0, SessionCipher.NONCE_SIZE)
        iv[4] = (source.value ushr 8).toByte()
        iv[5] = source.value.toByte()
        val cipher = Cipher.getInstance("AES/CTR/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, encKey, IvParameterSpec(iv))
        return cipher.doFinal(data, offset, length)
    }

    private fun mac(header: ByteArray, body: ByteArray, length: Int): ByteArray {
        val m = Mac.getInstance(MAC_ALGORITHM)
        m.init(macKey)
        m.update(header)
        m.update(body, 0, length)
        return m.doFinal()
    }

    private fun mac(data: ByteArray): ByteArray {
        val m = Mac.getInstance(MAC_ALGORITHM)
        m.init(macKey)
        return m.doFinal(data)
    }

    override fun toString(): String = "PassphraseCipher(keyTag=0x${keyTag.toString(16)})"

    private companion object {
        const val ITERATIONS = 10_000
        const val MAC_ALGORITHM = "HmacSHA256"
        val KEY_TAG_LABEL = "key-tag".encodeToByteArray()
    }
}
