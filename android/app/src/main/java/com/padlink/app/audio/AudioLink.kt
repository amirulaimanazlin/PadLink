package com.padlink.app.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import androidx.core.content.ContextCompat
import com.padlink.app.discovery.PcDevice
import com.padlink.app.discovery.Protocol
import com.padlink.app.net.Crypto
import com.padlink.app.net.FrameStream
import com.padlink.app.net.SecureChannel
import com.padlink.app.net.b64
import com.padlink.app.net.bytes
import com.padlink.app.net.type
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/**
 * The phone as the PC's microphone and/or speaker (for Discord and the like), over its own
 * encrypted connection so sound never delays the trackpad. See docs/PROTOCOL.md,
 * "Phone as mic and speaker". Lives for the whole app process; [AudioService] keeps it running
 * with the screen off.
 */
object AudioLink {
    const val SAMPLE_RATE = 48_000
    private const val MIC_FRAME: Byte = 1
    private const val SPEAKER_FRAME: Byte = 2
    private const val MIC_CHUNK_SAMPLES = 960 // 20 ms

    /** What the PC reports for each direction. */
    enum class PcSide { Off, On, NoCable, Error, Waiting }

    data class State(
        val mic: Boolean = false,
        val speaker: Boolean = false,
        val pcName: String = "",
        val connected: Boolean = false,
        val micState: PcSide = PcSide.Off,
        val speakerState: PcSide = PcSide.Off,
        /** What to pick as the microphone in Discord ("CABLE Output ..."). */
        val micDevice: String = "",
        val speakerDevice: String = "",
        val error: String? = null,
        /** VB-CABLE set-up on the PC: "", "installing", "done", "restart" or "failed". */
        val cableSetup: String = "",
        val cableError: String = "",
        /** Sound arriving from the PC, KB/s over the last 2 s (-1 = not measured yet). */
        val receivedKBps: Int = -1,
        /** The phone's media volume is at zero. */
        val mediaMuted: Boolean = false,
        /** How the phone's player is doing, for the sheet. */
        val playerNote: String = "",
    ) {
        val active get() = mic || speaker
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var target: Triple<String, Boolean, Boolean>? = null
    @Volatile private var appContext: Context? = null
    private val speakerBytes = java.util.concurrent.atomic.AtomicLong()

    /**
     * Turns the phone's mic / speaker on or off for [pc]. Changing either reconnects (quick).
     * The mic needs the RECORD_AUDIO permission already granted.
     */
    @Synchronized
    fun set(context: Context, pc: PcDevice, pairKey: ByteArray, phoneId: String, mic: Boolean, speaker: Boolean) {
        val app = context.applicationContext
        appContext = app
        val micAllowed = mic && ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!micAllowed && !speaker) {
            stop(app)
            return
        }
        val wanted = Triple(pc.id, micAllowed, speaker)
        if (wanted == target && job?.isActive == true) return
        target = wanted
        job?.cancel()
        _state.value = State(mic = micAllowed, speaker = speaker, pcName = pc.name,
            micState = if (micAllowed) PcSide.Waiting else PcSide.Off,
            speakerState = if (speaker) PcSide.Waiting else PcSide.Off)
        AudioService.start(app, micAllowed, speaker)
        job = scope.launch { runLoop(pc, pairKey, phoneId, micAllowed, speaker) }
    }

    @Synchronized
    fun stop(context: Context) {
        target = null
        job?.cancel()
        job = null
        _state.value = State()
        context.applicationContext.stopService(Intent(context.applicationContext, AudioService::class.java))
    }

    @Volatile private var channel: SecureChannel? = null

    /** Asks the PC to offer installing VB-CABLE (the person clicks Yes there). */
    fun requestCableSetup() {
        val ch = channel ?: return
        scope.launch { runCatching { ch.send(JSONObject().put("type", "audio_setup")) } }
    }

    // ------------------------------------------------------------ connection

    private suspend fun runLoop(pc: PcDevice, pairKey: ByteArray, phoneId: String, mic: Boolean, speaker: Boolean) {
        var delayMs = 1_000L
        while (scope.isActive) {
            val socket = Socket()
            try {
                session(socket, pc, pairKey, phoneId, mic, speaker)
                delayMs = 1_000L
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(connected = false, error = "Reconnecting to ${pc.name}…")
            } finally {
                runCatching { socket.close() }
            }
            delay(delayMs)
            delayMs = minOf(delayMs * 2, 8_000L)
        }
    }

    private suspend fun session(socket: Socket, pc: PcDevice, pairKey: ByteArray, phoneId: String, mic: Boolean, speaker: Boolean) {
        socket.connect(InetSocketAddress(pc.address, pc.controlPort), 5_000)
        socket.tcpNoDelay = true
        socket.soTimeout = 10_000
        val frames = FrameStream(
            DataInputStream(BufferedInputStream(socket.getInputStream())),
            DataOutputStream(BufferedOutputStream(socket.getOutputStream())),
        )

        // Same login as the main session, marked as the audio connection.
        val nP = Crypto.random(Crypto.NONCE_LENGTH)
        frames.writeJson(
            JSONObject().put("type", "hello").put("v", Protocol.VERSION).put("deviceId", phoneId)
                .put("nonce", nP.b64()).put("channel", "audio")
        )
        val challenge = frames.readJson()
        if (challenge.type != "challenge") throw IOException("Not accepted (${challenge.optString("code")})")
        val nC = challenge.bytes("nonce", Crypto.NONCE_LENGTH)
        if (!Crypto.equal(challenge.bytes("proof", 32), Crypto.hmac(pairKey, Crypto.utf8("pc-auth"), nP, nC))) {
            throw IOException("The PC couldn't prove it's ${pc.name}")
        }
        frames.writeJson(JSONObject().put("type", "auth").put("proof", Crypto.hmac(pairKey, Crypto.utf8("phone-auth"), nP, nC).b64()))
        val okm = Crypto.hkdf(pairKey, nP + nC, "padlink session v1", 64)
        val ch = SecureChannel(frames, sendKey = okm.copyOfRange(0, 32), receiveKey = okm.copyOfRange(32, 64))
        channel = ch
        if (ch.receive().type != "ready") throw IOException("Unexpected answer")
        socket.soTimeout = 6_000

        ch.send(JSONObject().put("type", "audio_start").put("mic", mic).put("speaker", speaker))
        _state.value = _state.value.copy(connected = true, error = null)

        val player = if (speaker) Player() else null
        try {
            coroutineScope {
                // Turned off or failed: close the socket at once, which unblocks the reader.
                launch {
                    try { kotlinx.coroutines.awaitCancellation() } finally { runCatching { socket.close() } }
                }
                launch {
                    var id = 0L
                    while (isActive) {
                        ch.send(JSONObject().put("type", "ping").put("id", id++))
                        delay(2_000)
                    }
                }
                if (mic) launch { record(ch) }
                if (speaker) launch {
                    // What the sheet shows: is sound arriving, and is the phone muted?
                    val audio = appContext?.getSystemService(android.media.AudioManager::class.java)
                    speakerBytes.set(0)
                    while (isActive) {
                        delay(2_000)
                        val kbps = (speakerBytes.getAndSet(0) / 2048).toInt()
                        val muted = audio?.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) == 0
                        _state.value = _state.value.copy(receivedKBps = kbps, mediaMuted = muted, playerNote = player?.describe() ?: "")
                    }
                }
                launch {
                    while (isActive) {
                        val payload = ch.receiveBytes()
                        if (payload.isEmpty()) continue
                        when (payload[0]) {
                            SPEAKER_FRAME -> {
                                speakerBytes.addAndGet(payload.size - 1L)
                                player?.write(payload, 1, payload.size - 1)
                            }
                            '{'.code.toByte() -> onJson(JSONObject(String(payload, Charsets.UTF_8)))
                        }
                    }
                }
            }
        } finally {
            player?.release()
            channel = null
        }
    }

    private fun onJson(message: JSONObject) {
        if (message.type != "audio_status") return
        fun side(s: String) = when (s) {
            "on" -> PcSide.On
            "no_cable" -> PcSide.NoCable
            "error" -> PcSide.Error
            else -> PcSide.Off
        }
        _state.value = _state.value.copy(
            micState = side(message.optString("mic")),
            speakerState = side(message.optString("speaker")),
            micDevice = message.optString("micDevice").take(120),
            speakerDevice = message.optString("speakerDevice").take(120),
            error = message.optString("error").take(200).ifBlank { null },
            cableSetup = message.optString("cableSetup").take(20),
            cableError = message.optString("cableError").take(300),
        )
    }

    // ------------------------------------------------------------ microphone

    @SuppressLint("MissingPermission") // checked in set()
    private suspend fun record(ch: SecureChannel) = coroutineScope {
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        // VOICE_COMMUNICATION: the phone's own echo cancelling and noise suppression, as in calls.
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION, SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
            maxOf(min, MIC_CHUNK_SAMPLES * 2 * 4),
        )
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            throw IOException("The phone's microphone is busy")
        }
        val effects = listOfNotNull(
            if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(recorder.audioSessionId) else null,
            if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(recorder.audioSessionId) else null,
        )
        effects.forEach { runCatching { it.enabled = true } }
        try {
            recorder.startRecording()
            val chunk = ByteArray(1 + MIC_CHUNK_SAMPLES * 2)
            chunk[0] = MIC_FRAME
            while (isActive) {
                var got = 0
                while (got < MIC_CHUNK_SAMPLES * 2 && isActive) {
                    val n = recorder.read(chunk, 1 + got, MIC_CHUNK_SAMPLES * 2 - got)
                    if (n < 0) throw IOException("Microphone read failed ($n)")
                    got += n
                }
                ch.sendBytes(chunk)
            }
        } finally {
            effects.forEach { runCatching { it.release() } }
            runCatching { recorder.stop() }
            recorder.release()
        }
    }

    // ------------------------------------------------------------ speaker

    /**
     * Plays the PC's sound (48 kHz stereo 16-bit) with an adaptive jitter buffer. Far from the
     * router, Wi-Fi resends lost packets and sound arrives in bursts after stalls: when the
     * buffer runs dry, it waits to refill and keeps more in hand from then on (up to 800 ms);
     * after a calm spell it shrinks back. If more piles up than needed, it skips ahead so the
     * sound doesn't drift behind the picture.
     */
    private class Player {
        private val track: AudioTrack
        private var written = 0L // frames handed to the track
        private var targetMs = MIN_TARGET_MS
        private var buffering = true
        private var lastUnderruns = 0
        private var calmSince = android.os.SystemClock.elapsedRealtime()
        private var lastArrival = 0L

        init {
            val format = AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .build()
            val min = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_UNKNOWN)
                        .build()
                )
                .setAudioFormat(format)
                // Room for 1.5 s; how much is actually kept is decided below.
                .setBufferSizeInBytes(maxOf(min * 2, SAMPLE_RATE * 4 * 3 / 2))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            // Starts paused: play() once the first targetMs have arrived.
        }

        fun describe(): String = when {
            track.state != AudioTrack.STATE_INITIALIZED -> "the phone couldn't open its speaker"
            buffering -> "filling up (${queuedMs()} of $targetMs ms)"
            track.playState == AudioTrack.PLAYSTATE_PLAYING -> "playing, ${queuedMs()} ms in hand"
            else -> "paused"
        }

        /** Frames written but not played yet. */
        private fun queuedMs(): Long {
            val played = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
            return maxOf(0L, written - played) * 1000 / SAMPLE_RATE
        }

        fun write(data: ByteArray, offset: Int, length: Int) {
            val now = android.os.SystemClock.elapsedRealtime()
            // The PC sends nothing while it's silent: a long gap is that, not bad Wi-Fi.
            val longGap = lastArrival != 0L && now - lastArrival > SILENCE_GAP_MS
            lastArrival = now

            val underruns = track.underrunCount
            if (underruns != lastUnderruns) {
                lastUnderruns = underruns
                if (!buffering) {
                    if (!longGap) targetMs = minOf(targetMs + STEP_UP_MS, MAX_TARGET_MS)
                    buffering = true
                    track.pause()
                }
                calmSince = now
            } else if (!buffering && now - calmSince > CALM_MS && targetMs > MIN_TARGET_MS) {
                targetMs = maxOf(MIN_TARGET_MS, targetMs - STEP_DOWN_MS)
                calmSince = now
            }

            // Too much in hand (a burst after a stall): skip this piece to catch up.
            if (!buffering && queuedMs() > targetMs + SLACK_MS) return

            val n = track.write(data, offset, length - length % 4, AudioTrack.WRITE_NON_BLOCKING)
            if (n > 0) written += n / 4
            if (buffering && queuedMs() >= targetMs) {
                buffering = false
                track.play()
            }
        }

        companion object {
            const val MIN_TARGET_MS = 150L
            const val MAX_TARGET_MS = 800L
            const val STEP_UP_MS = 100L
            const val STEP_DOWN_MS = 25L
            const val CALM_MS = 30_000L
            const val SLACK_MS = 250L
            const val SILENCE_GAP_MS = 500L
        }

        fun release() {
            runCatching { track.pause(); track.flush() }
            track.release()
        }
    }
}
