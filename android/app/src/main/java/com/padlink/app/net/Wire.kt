package com.padlink.app.net

import android.util.Base64
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

private const val MAX_FRAME = 64 * 1024

/** Length-prefixed frames: 4-byte big-endian length, then the payload. */
class FrameStream(private val input: DataInputStream, private val output: DataOutputStream) {

    fun write(payload: ByteArray) = synchronized(output) {
        // One buffer so header + payload usually go out in a single TCP segment.
        val frame = ByteBuffer.allocate(4 + payload.size).putInt(payload.size).put(payload).array()
        output.write(frame)
        output.flush()
    }

    fun read(): ByteArray {
        val length = input.readInt()
        if (length < 0 || length > MAX_FRAME) throw IOException("Bad frame length $length")
        return ByteArray(length).also(input::readFully)
    }

    fun writeJson(message: JSONObject) = write(message.toString().toByteArray(Charsets.UTF_8))

    fun readJson(): JSONObject = JSONObject(String(read(), Charsets.UTF_8))
}

/**
 * AES-256-GCM on top of [FrameStream]. Each direction has its own key and a message counter
 * used as the nonce, so replayed, reordered or tampered frames fail to decrypt.
 */
class SecureChannel(private val frames: FrameStream, sendKey: ByteArray, receiveKey: ByteArray) {
    private val sendKey = SecretKeySpec(sendKey, "AES")
    private val receiveKey = SecretKeySpec(receiveKey, "AES")
    private var sendCounter = 0L
    private var receiveCounter = 0L

    private fun nonce(counter: Long): ByteArray = ByteBuffer.allocate(12).putInt(0).putLong(counter).array()

    fun send(message: JSONObject) = sendBytes(message.toString().toByteArray(Charsets.UTF_8))

    /** Sends any payload (audio uses binary frames). */
    fun sendBytes(plaintext: ByteArray) {
        synchronized(this) {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, sendKey, GCMParameterSpec(128, nonce(sendCounter++)))
            frames.write(cipher.doFinal(plaintext)) // ciphertext ‖ 16-byte tag
        }
    }

    /** Single reader only. Throws on tampering / wrong key / replay. */
    fun receive(): JSONObject = JSONObject(String(receiveBytes(), Charsets.UTF_8))

    /** Single reader only. Throws on tampering / wrong key / replay. */
    fun receiveBytes(): ByteArray {
        val frame = frames.read()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, receiveKey, GCMParameterSpec(128, nonce(receiveCounter++)))
        return cipher.doFinal(frame)
    }
}

fun ByteArray.b64(): String = Base64.encodeToString(this, Base64.NO_WRAP)

fun JSONObject.bytes(name: String, expectedLength: Int): ByteArray {
    val bytes = try {
        Base64.decode(getString(name), Base64.DEFAULT)
    } catch (e: IllegalArgumentException) {
        throw IOException("'$name' is not Base64")
    }
    if (bytes.size != expectedLength) throw IOException("'$name' must be $expectedLength bytes")
    return bytes
}

val JSONObject.type: String get() = optString("type")
