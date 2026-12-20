package com.padlink.app.net

import android.os.SystemClock
import com.padlink.app.discovery.PcDevice
import com.padlink.app.discovery.Protocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.security.GeneralSecurityException
import java.security.interfaces.ECPublicKey
import java.util.concurrent.ConcurrentHashMap

sealed interface ConnectionState {
    data object Idle : ConnectionState
    data class Connecting(val pc: PcDevice, val pairing: Boolean) : ConnectionState
    /** Waiting for the user to type the code shown on the PC. */
    data class EnterCode(val pc: PcDevice, val attemptsLeft: Int, val lastWasWrong: Boolean) : ConnectionState
    data class Connected(val pc: PcDevice, val latencyMs: Long?) : ConnectionState
    data class Failed(val pc: PcDevice, val message: String) : ConnectionState
}

/** An error with a message meant for the user. */
private class PcError(message: String) : Exception(message)

/**
 * Pairs with a PC and keeps one authenticated, encrypted session to it.
 * See docs/PROTOCOL.md, "Step 2".
 */
class PcConnection(private val store: PairingStore, private val scope: CoroutineScope) {

    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Idle)
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _status = MutableStateFlow(PcStatus())
    /** Volume and "now playing" from the connected PC; reset when the session ends. */
    val status: StateFlow<PcStatus> = _status.asStateFlow()

    /** The socket of one connect() call, so closing an old attempt never touches a newer one. */
    private class Attempt {
        @Volatile var socket: Socket? = null
        fun close() {
            runCatching { socket?.close() }
        }
    }

    private var job: Job? = null
    @Volatile private var current: Attempt? = null
    @Volatile private var channel: SecureChannel? = null
    @Volatile private var codeEntry: CompletableDeferred<String?>? = null
    @Volatile private var inputs: Channel<InputEvent>? = null

    private val _clipEvents = MutableSharedFlow<ClipEvent>(extraBufferCapacity = 8)
    /** Clipboard content from the PC, and confirmations that the PC saved ours. */
    val clipEvents: SharedFlow<ClipEvent> = _clipEvents.asSharedFlow()

    /** Clears [PcStatus.notice] once the user has seen it. */
    fun dismissNotice() {
        _status.value = _status.value.copy(notice = null)
    }

    /**
     * Messages the session doesn't handle itself (files, ring) go here first, on the connection's
     * thread; return true if handled. Runs before [PcStatus.apply].
     */
    @Volatile var extraHandler: ((JSONObject) -> Boolean)? = null

    /** Sends right away on the calling (background) thread, so big transfers go at the network's pace. */
    fun sendNow(message: JSONObject) {
        val ch = channel ?: throw IOException("Not connected")
        ch.send(message)
    }

    /** Queues mouse input for the connected PC. Dropped if there's no session. Safe from the UI thread. */
    fun send(event: InputEvent) {
        inputs?.trySend(event)
    }

    /** Connects to [pc], pairing first if this phone hasn't paired with it yet. */
    fun connect(pc: PcDevice) {
        stopJob()
        val attempt = Attempt()
        current = attempt
        job = scope.launch(Dispatchers.IO) {
            try {
                var key = store.keyFor(pc.id)
                if (key == null) {
                    set(ConnectionState.Connecting(pc, pairing = true))
                    key = pair(pc, attempt) ?: return@launch
                }
                set(ConnectionState.Connecting(pc, pairing = false))
                runSession(pc, key, attempt)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                set(ConnectionState.Failed(pc, friendly(e, pc)))
            } finally {
                if (current === attempt) channel = null
                attempt.close()
            }
        }
    }

    /** Ends the session (politely, if possible). */
    fun disconnect() {
        val ch = channel
        stopJob()
        _state.value = ConnectionState.Idle
        if (ch != null) {
            scope.launch(Dispatchers.IO) { runCatching { ch.send(JSONObject().put("type", "bye")) } }
        }
    }

    fun submitCode(code: String) {
        codeEntry?.complete(code)
    }

    fun cancelPairing() {
        codeEntry?.complete(null)
    }

    /** Clears a [ConnectionState.Failed] message. */
    fun dismissError() {
        if (_state.value is ConnectionState.Failed) _state.value = ConnectionState.Idle
    }

    private fun stopJob() {
        val old = current
        current = null
        channel = null
        inputs = null
        job?.cancel()
        job = null
        codeEntry?.complete(null)
        // Unblocks any socket read/write so the cancelled job finishes promptly.
        scope.launch(Dispatchers.IO) {
            delay(200) // give a "bye" or "pair_cancel" a moment to go out first
            old?.close()
        }
    }

    private fun CoroutineScope.set(state: ConnectionState) {
        if (isActive) _state.value = state
    }

    private fun open(pc: PcDevice, attempt: Attempt): FrameStream {
        attempt.close()
        val s = Socket()
        attempt.socket = s
        s.connect(InetSocketAddress(pc.address, pc.controlPort), 5_000)
        s.tcpNoDelay = true
        s.soTimeout = 10_000
        return FrameStream(
            DataInputStream(BufferedInputStream(s.getInputStream())),
            DataOutputStream(BufferedOutputStream(s.getOutputStream())),
        )
    }

    // ------------------------------------------------------------ pairing

    /** Returns the new pairing key, or null if the user cancelled. */
    private suspend fun CoroutineScope.pair(pc: PcDevice, attempt: Attempt): ByteArray? {
        val frames = open(pc, attempt)
        val keyPair = Crypto.newKeyPair()
        val phonePub = Crypto.encodePublic(keyPair.public)
        val phoneNonce = Crypto.random(Crypto.NONCE_LENGTH)

        frames.writeJson(
            JSONObject()
                .put("type", "pair_start")
                .put("v", Protocol.VERSION)
                .put("deviceId", store.phoneId)
                .put("deviceName", store.phoneName)
                .put("commit", Crypto.sha256(phonePub, phoneNonce).b64())
        )

        val pcKey = frames.readJson()
        when (pcKey.type) {
            "pair_pc_key" -> Unit
            "pair_failed" -> throw PcError(
                if (pcKey.optString("reason") == "busy") "${pc.name} is already pairing with another device. Try again in a moment."
                else "${pc.name} refused to pair."
            )
            else -> throw IOException("Unexpected reply '${pcKey.type}'")
        }
        if (pcKey.optString("pcId") != pc.id) throw PcError("The PC that answered isn't ${pc.name}.")
        val pcPub = pcKey.bytes("pub", Crypto.PUBLIC_KEY_LENGTH)
        val pcNonce = pcKey.bytes("nonce", Crypto.NONCE_LENGTH)

        frames.writeJson(
            JSONObject()
                .put("type", "pair_phone_key")
                .put("pub", phonePub.b64())
                .put("nonce", phoneNonce.b64())
        )

        val params = (keyPair.public as ECPublicKey).params
        val shared = Crypto.ecdh(keyPair.private, Crypto.decodePublic(pcPub, params))
        val transcript = Crypto.sha256(Crypto.utf8("padlink-pair-v1"), phonePub, pcPub, phoneNonce, pcNonce)
        val code = Crypto.pairingCode(transcript)
        val pairKey = Crypto.hkdf(shared, transcript, "padlink pairing key", Crypto.KEY_LENGTH)

        var attemptsLeft = 3
        var lastWasWrong = false
        while (true) {
            val entry = CompletableDeferred<String?>()
            codeEntry = entry
            set(ConnectionState.EnterCode(pc, attemptsLeft, lastWasWrong))
            val typed = entry.await()?.filter(Char::isDigit)
            codeEntry = null

            if (typed == null) {
                runCatching { frames.writeJson(JSONObject().put("type", "pair_cancel")) }
                set(ConnectionState.Idle)
                return null
            }
            if (typed == code) break

            attemptsLeft--
            lastWasWrong = true
            if (attemptsLeft == 0) {
                runCatching { frames.writeJson(JSONObject().put("type", "pair_cancel")) }
                throw PcError(
                    "The code didn't match 3 times, so pairing was stopped. " +
                        "If you typed it correctly, something on this network may be interfering."
                )
            }
        }

        set(ConnectionState.Connecting(pc, pairing = true))
        frames.writeJson(
            JSONObject()
                .put("type", "pair_confirm")
                .put("mac", Crypto.hmac(pairKey, Crypto.utf8("phone-confirm"), transcript).b64())
        )

        val reply = try {
            frames.readJson()
        } catch (e: EOFException) {
            throw PcError("Pairing was cancelled or timed out on ${pc.name}.")
        }
        if (reply.type == "pair_failed") throw PcError("Pairing was cancelled or timed out on ${pc.name}.")
        val expected = Crypto.hmac(pairKey, Crypto.utf8("pc-confirm"), transcript)
        if (reply.type != "pair_ok" || !Crypto.equal(reply.bytes("mac", 32), expected)) {
            throw PcError("${pc.name}'s confirmation didn't check out, so it wasn't paired.")
        }

        store.save(pc.id, pairKey)
        attempt.close() // the PC closes the pairing connection too; the session uses a new one
        return pairKey
    }

    // ------------------------------------------------------------ session

    private suspend fun CoroutineScope.runSession(pc: PcDevice, pairKey: ByteArray, attempt: Attempt) {
        val frames = open(pc, attempt)
        val nP = Crypto.random(Crypto.NONCE_LENGTH)
        frames.writeJson(
            JSONObject()
                .put("type", "hello")
                .put("v", Protocol.VERSION)
                .put("deviceId", store.phoneId)
                .put("nonce", nP.b64())
        )

        val challenge = frames.readJson()
        if (challenge.type == "error" && challenge.optString("code") == "not_paired") {
            store.remove(pc.id)
            throw PcError("${pc.name} doesn't recognise this phone any more. Tap it to pair again.")
        }
        if (challenge.type != "challenge") throw IOException("Unexpected reply '${challenge.type}'")
        val nC = challenge.bytes("nonce", Crypto.NONCE_LENGTH)
        val pcProof = Crypto.hmac(pairKey, Crypto.utf8("pc-auth"), nP, nC)
        if (!Crypto.equal(challenge.bytes("proof", 32), pcProof)) {
            throw PcError("This PC couldn't prove it's the ${pc.name} you paired with, so PadLink didn't connect.")
        }
        frames.writeJson(
            JSONObject()
                .put("type", "auth")
                .put("proof", Crypto.hmac(pairKey, Crypto.utf8("phone-auth"), nP, nC).b64())
        )

        val okm = Crypto.hkdf(pairKey, nP + nC, "padlink session v1", 64)
        val ch = SecureChannel(frames, sendKey = okm.copyOfRange(0, 32), receiveKey = okm.copyOfRange(32, 64))
        val ready = ch.receive()
        if (ready.type != "ready") throw IOException("Unexpected message '${ready.type}'")

        attempt.socket?.soTimeout = 6_000 // the PC answers our pings every 2 s
        val queue = Channel<InputEvent>(Channel.UNLIMITED)
        if (current === attempt) {
            channel = ch
            inputs = queue
        }
        store.lastPcId = pc.id
        set(ConnectionState.Connected(pc, latencyMs = null))

        val pingsSent = ConcurrentHashMap<Long, Long>()
        val clips = ClipAssembler()
        coroutineScope {
            val sender = launch {
                val batch = ArrayList<InputEvent>()
                for (first in queue) {
                    batch += first
                    while (true) batch += queue.tryReceive().getOrNull() ?: break
                    try {
                        for (e in coalesce(batch)) ch.send(e.toJson())
                    } catch (e: IOException) {
                        attempt.close() // wakes the reader below
                        throw e
                    }
                    batch.clear()
                }
            }
            val pinger = launch {
                var id = 0L
                while (isActive) {
                    pingsSent[id] = SystemClock.elapsedRealtime()
                    try {
                        ch.send(JSONObject().put("type", "ping").put("id", id))
                    } catch (e: IOException) {
                        attempt.close() // wakes the reader below
                        throw e
                    }
                    id++
                    delay(2_000)
                }
            }
            try {
                while (isActive) {
                    val message = ch.receive()
                    when (message.type) {
                        "pong" -> pingsSent.remove(message.optLong("id"))?.let { sentAt ->
                            set(ConnectionState.Connected(pc, SystemClock.elapsedRealtime() - sentAt))
                            pingsSent.keys.removeAll { it < message.optLong("id") }
                        }
                        "bye" -> throw PcError("${pc.name} closed the connection.")
                        "clip_part" -> clips.add(message)?.let { _clipEvents.tryEmit(ClipEvent.Received(it)) }
                        "clip_empty" -> _clipEvents.tryEmit(ClipEvent.PcClipboardEmpty)
                        "clip_saved" -> ClipKind.entries.firstOrNull { it.wire == message.optString("kind") }
                            ?.let { _clipEvents.tryEmit(ClipEvent.SavedOnPc(it)) }
                        else -> if (extraHandler?.invoke(message) != true) _status.value.apply(message, SystemClock.elapsedRealtime())
                            ?.let { if (current === attempt) _status.value = it }
                    }
                }
            } finally {
                pinger.cancel()
                sender.cancel()
                queue.close()
                if (inputs === queue) inputs = null
                if (current == null || current === attempt) _status.value = PcStatus()
            }
        }
    }

    private fun friendly(e: Exception, pc: PcDevice): String = when (e) {
        is PcError -> e.message!!
        is SocketTimeoutException -> "Lost contact with ${pc.name}."
        is ConnectException, is NoRouteToHostException ->
            "Couldn't reach ${pc.name}. Make sure PadLink is running there and allowed through Windows Firewall."
        is EOFException, is SocketException -> "${pc.name} closed the connection."
        is GeneralSecurityException -> "A security check failed, so the connection was closed."
        else -> e.message ?: e.javaClass.simpleName
    }
}
