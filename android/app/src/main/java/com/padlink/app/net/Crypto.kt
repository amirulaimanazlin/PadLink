package com.padlink.app.net

import java.math.BigInteger
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Crypto helpers. Every formula here must match CryptoUtil.cs on the PC byte for byte. */
object Crypto {
    const val PUBLIC_KEY_LENGTH = 65
    const val NONCE_LENGTH = 16
    const val KEY_LENGTH = 32

    private val random = SecureRandom()

    fun random(length: Int): ByteArray = ByteArray(length).also(random::nextBytes)

    fun utf8(s: String): ByteArray = s.toByteArray(Charsets.UTF_8)

    fun sha256(vararg parts: ByteArray): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        parts.forEach(md::update)
        return md.digest()
    }

    fun hmac(key: ByteArray, vararg parts: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        parts.forEach(mac::update)
        return mac.doFinal()
    }

    fun equal(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)

    /** RFC 5869 HKDF-SHA256. */
    fun hkdf(ikm: ByteArray, salt: ByteArray, info: String, length: Int): ByteArray {
        val prk = hmac(salt, ikm)
        val infoBytes = utf8(info)
        val out = ByteArray(length)
        var previous = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            previous = hmac(prk, previous, infoBytes, byteArrayOf(counter.toByte()))
            val n = minOf(previous.size, length - offset)
            System.arraycopy(previous, 0, out, offset, n)
            offset += n
            counter++
        }
        return out
    }

    /** The 6-digit code compared during pairing. */
    fun pairingCode(transcript: ByteArray): String {
        val h = sha256(utf8("padlink-sas"), transcript)
        val v = ByteBuffer.wrap(h, 0, 4).int.toLong() and 0xFFFF_FFFFL
        return (v % 1_000_000).toString().padStart(6, '0')
    }

    fun newKeyPair(): KeyPair =
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    fun encodePublic(key: PublicKey): ByteArray {
        val w = (key as ECPublicKey).w
        return byteArrayOf(0x04) + fixed32(w.affineX) + fixed32(w.affineY)
    }

    fun decodePublic(raw: ByteArray, params: ECParameterSpec): PublicKey {
        require(raw.size == PUBLIC_KEY_LENGTH && raw[0] == 0x04.toByte()) { "Bad public key" }
        val point = ECPoint(BigInteger(1, raw.copyOfRange(1, 33)), BigInteger(1, raw.copyOfRange(33, 65)))
        return KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(point, params))
    }

    /** Raw ECDH shared secret (the X coordinate, 32 bytes). */
    fun ecdh(own: PrivateKey, other: PublicKey): ByteArray =
        KeyAgreement.getInstance("ECDH").run {
            init(own)
            doPhase(other, true)
            generateSecret()
        }

    private fun fixed32(n: BigInteger): ByteArray {
        val bytes = n.toByteArray()
        return when {
            bytes.size == 32 -> bytes
            bytes.size > 32 -> bytes.copyOfRange(bytes.size - 32, bytes.size) // strip sign byte
            else -> ByteArray(32 - bytes.size) + bytes
        }
    }
}
