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
import android.os.Build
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
        /** The PC made the cable its default microphone, so Discord on Default uses the phone by itself. */
        val micDefault: Boolean = false,
        val speakerDevice: String = "",
        val error: String? = null,
        /** VB-CABLE set-up on the PC: "", "installing", "done", "restart" or "failed". */
        val cableSetup: String = "",
        val cableError: String = "",
        /** The phone's media volume is at zero. */
        val mediaMuted: Boolean = false,
    ) {
        val active get() = mic || speaker
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null
    private var target: Triple<String, Boolean, Boolean>? = null
    @Volatile private var appContext: Context? = null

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

        // The phone as the mic: a speakerphone call, as in WhatsApp (see CallMode).
        val call = mic
        val callMode = if (call) appContext?.let { runCatching { CallMode(it) }.getOrNull() } else null
        val player = if (speaker) Player(call) else null
        try {
            coroutineScope {
                // Turned off or failed: close the socket at once, which unblocks the reader.
                launch {
                    try { kotlinx.coroutines.awaitCancellation() } finally { runCatching { socket.close() } }
                }
                launch {
                    var id = 0L
                    while (isActive) {
                        pingSentAt = android.os.SystemClock.elapsedRealtime()
                        pingId = id
                        ch.send(JSONObject().put("type", "ping").put("id", id++))
                        delay(2_000)
                    }
                }
                if (mic) launch { record(ch) }
                // Every 10 s, tell the PC where the delay is (it writes it to its log).
                if (player != null) launch {
                    while (isActive) {
                        delay(10_000)
                        ch.send(player.stats().put("type", "speaker_stats").put("rttMs", lastRttMs))
                    }
                }
                if (speaker) launch {
                    // The sheet warns when the phone's media volume is at zero.
                    val audio = appContext?.getSystemService(android.media.AudioManager::class.java)
                    while (isActive) {
                        val muted = audio?.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) == 0
                        if (muted != _state.value.mediaMuted) _state.value = _state.value.copy(mediaMuted = muted)
                        delay(2_000)
                    }
                }
                launch {
                    while (isActive) {
                        val payload = ch.receiveBytes()
                        if (payload.isEmpty()) continue
                        when (payload[0]) {
                            SPEAKER_FRAME -> player?.write(payload, 1, payload.size - 1)
                            '{'.code.toByte() -> onJson(JSONObject(String(payload, Charsets.UTF_8)))
                        }
                    }
                }
            }
        } finally {
            player?.release()
            callMode?.close()
            channel = null
        }
    }

    @Volatile private var pingSentAt = 0L
    @Volatile private var pingId = -1L
    @Volatile private var lastRttMs = -1L

    private fun onJson(message: JSONObject) {
        if (message.type == "pong") {
            if (message.optLong("id", -2) == pingId) lastRttMs = android.os.SystemClock.elapsedRealtime() - pingSentAt
            return
        }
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
            micDefault = message.optBoolean("micDefault"),
            speakerDevice = message.optString("speakerDevice").take(120),
            error = message.optString("error").take(200).ifBlank { null },
            cableSetup = message.optString("cableSetup").take(20),
            cableError = message.optString("cableError").take(300),
        )
    }

    // ------------------------------------------------------------ microphone

    /**
     * Records the phone's microphone the way a speakerphone call does (the phone is in call mode
     * on its loudspeaker meanwhile, see [CallMode]): the call source with Android's echo
     * cancelling, tuned for a phone away from the mouth, so it hears you across the desk and
     * leaves out what the phone itself plays.
     */
    @SuppressLint("MissingPermission") // checked in set()
    private suspend fun record(ch: SecureChannel) = coroutineScope {
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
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
        )
        effects.forEach { runCatching { it.enabled = true } }
        try {
            recorder.startRecording()
            val chunk = ByteArray(1 + MIC_CHUNK_SAMPLES * 2)
            chunk[0] = MIC_FRAME
            val level = MicGain() // bring speech up to a steady level, near or far
            while (isActive) {
                var got = 0
                while (got < MIC_CHUNK_SAMPLES * 2 && isActive) {
                    val n = recorder.read(chunk, 1 + got, MIC_CHUNK_SAMPLES * 2 - got)
                    if (n < 0) throw IOException("Microphone read failed ($n)")
                    got += n
                }
                level.process(chunk, 1, MIC_CHUNK_SAMPLES * 2)
                ch.sendBytes(chunk)
            }
        } finally {
            effects.forEach { runCatching { it.release() } }
            runCatching { recorder.stop() }
            recorder.release()
        }
    }

    /**
     * The phone in call mode on its loudspeaker while it is the PC's mic, as WhatsApp does for a
     * speakerphone call: the mic is tuned for a phone away from the mouth, and Android's call echo
     * cancelling knows what the loudspeaker plays and removes it from the mic. With headphones or
     * a Bluetooth headset the sound stays there. Call volume applies meanwhile; everything goes back when it's closed.
     */
    private class CallMode(context: Context) : AutoCloseable {
        private val audio = context.getSystemService(android.media.AudioManager::class.java)
        private val previousMode = audio.mode

        init {
            audio.mode = android.media.AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= 31) {
                // Calls start on the earpiece; move to the loudspeaker unless a headset is in use.
                if (audio.communicationDevice?.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE) {
                    audio.availableCommunicationDevices
                        .firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                        ?.let { audio.setCommunicationDevice(it) }
                }
            } else {
                @Suppress("DEPRECATION")
                if (!audio.isWiredHeadsetOn && !audio.isBluetoothScoOn) audio.isSpeakerphoneOn = true
            }
        }

        @Suppress("DEPRECATION")
        private fun turnOffSpeakerphone() { audio.isSpeakerphoneOn = false }

        override fun close() {
            runCatching {
                if (Build.VERSION.SDK_INT >= 31) audio.clearCommunicationDevice()
                else turnOffSpeakerphone()
            }
            runCatching { audio.mode = previousMode }
        }
    }

    // ------------------------------------------------------------ speaker

    /**
     * Plays the PC's sound (48 kHz stereo 16-bit) with an adaptive jitter buffer. Far from the
     * router, Wi-Fi resends lost packets and sound arrives in bursts after stalls: when the
     * buffer runs dry, it waits to refill and keeps more in hand from then on (up to 300 ms);
     * after a calm spell it shrinks back. If more piles up than needed, it skips ahead so the
     * sound doesn't drift behind the picture.
     *
     * The buffering is done here, in front of a small AudioTrack that plays from the start and
     * is fed by its own thread with writes that wait. A large AudioTrack buffer (as this used to
     * have) was silent on a Samsung phone while it reported playing; a small one plays.
     */
    private class Player(call: Boolean) {
        private val track: AudioTrack
        private val lock = Object()
        private val queue = ArrayDeque<ByteArray>()
        private var queuedBytes = 0L
        private var targetMs = MIN_TARGET_MS
        private var buffering = true
        private var lastArrival = 0L
        /** Recent waits between pieces (time, length in ms): the buffer is sized to cover them. */
        private val gaps = ArrayDeque<LongArray>()
        // The least in hand since windowStart: more than that was never needed, so it's delay.
        private var windowStart = android.os.SystemClock.elapsedRealtime()
        private var windowMinMs = Long.MAX_VALUE
        // For stats(): since the last report.
        private var underruns = 0
        private var maxGapMs = 0L
        private var queueMsSum = 0L
        private var queueSamples = 0
        private var dropped = 0
        @Volatile private var framesWritten = 0L
        private var trackFrames = 0
        private var lastTrackUnderruns = 0
        @Volatile private var running = true
        private val writer: Thread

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
                        .setUsage(if (call) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
                        .setContentType(if (call) AudioAttributes.CONTENT_TYPE_SPEECH else AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(format)
                .setBufferSizeInBytes(min * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY) // the fast path: less delay in Android itself
                .build()
            // Keep only ~20 ms inside Android: blocking writes fill whatever the track holds, and
            // all of it is delay. The buffer here covers Wi-Fi hiccups instead.
            trackFrames = track.setBufferSizeInFrames(SAMPLE_RATE * 20 / 1000).let { if (it > 0) it else track.bufferSizeInFrames }
            track.play()
            writer = Thread({ feed() }, "PadLink speaker").apply {
                priority = Thread.MAX_PRIORITY
                start()
            }
        }

        private fun queuedMs() = queuedBytes / 4 * 1000 / SAMPLE_RATE

        fun write(data: ByteArray, offset: Int, length: Int) {
            val size = length - length % 4
            if (size <= 0) return
            val pcm = data.copyOfRange(offset, offset + size)
            synchronized(lock) {
                val now = android.os.SystemClock.elapsedRealtime()
                val gap = now - lastArrival
                // A long gap is the PC being silent (it sends nothing then), not Wi-Fi.
                if (lastArrival > 0 && gap in GAP_COUNTS_MS until SILENCE_GAP_MS) {
                    gaps.addLast(longArrayOf(now, gap))
                    maxGapMs = maxOf(maxGapMs, gap)
                }
                while (gaps.isNotEmpty() && now - gaps.first()[0] > GAP_WINDOW_MS) gaps.removeFirst()
                targetMs = ((gaps.maxOfOrNull { it[1] } ?: 0L) + MARGIN_MS).coerceIn(MIN_TARGET_MS, MAX_TARGET_MS)
                lastArrival = now
                queue.addLast(pcm)
                queuedBytes += size
                lock.notifyAll()
            }
        }

        /** The writer thread: hands pieces to the track, waiting while the buffer refills. */
        private fun feed() {
            while (running) {
                val piece: ByteArray? = synchronized(lock) {
                    val now = android.os.SystemClock.elapsedRealtime()
                    if (!buffering && queue.isEmpty()) {
                        // Ran dry: refill to the target before playing on.
                        underruns++
                        buffering = true
                    }
                    if (buffering && queuedMs() >= targetMs) {
                        buffering = false
                        windowStart = now
                        windowMinMs = Long.MAX_VALUE
                    }
                    if (!buffering) {
                        val inHand = queuedMs()
                        queueMsSum += inHand; queueSamples++
                        windowMinMs = minOf(windowMinMs, inHand)
                        // Every few seconds: if some sound was always in hand beyond a small
                        // margin, that much is pure delay. Skip it (only above the target).
                        if (now - windowStart > TRIM_WINDOW_MS) {
                            var excess = minOf(windowMinMs - KEEP_MS, inHand - targetMs)
                            while (excess > 0 && queue.size > 1) {
                                val piece = queue.removeFirst()
                                queuedBytes -= piece.size
                                excess -= piece.size / 4 * 1000L / SAMPLE_RATE
                                dropped++
                            }
                            windowStart = now
                            windowMinMs = Long.MAX_VALUE
                        }
                    }
                    if (buffering) {
                        lock.wait(20)
                        null
                    } else {
                        queue.removeFirst().also { queuedBytes -= it.size }
                    }
                }
                if (piece != null && running) {
                    val n = track.write(piece, 0, piece.size, AudioTrack.WRITE_BLOCKING)
                    if (n > 0) framesWritten += n / 4
                }
            }
        }

        /** Where the delay is: the buffer here, and what sits inside Android (track + output). */
        fun stats(): JSONObject {
            var trackMs = -1L
            val ts = android.media.AudioTimestamp()
            if (track.getTimestamp(ts)) {
                val played = ts.framePosition + (System.nanoTime() - ts.nanoTime) * SAMPLE_RATE / 1_000_000_000L
                trackMs = (framesWritten - played) * 1000 / SAMPLE_RATE
            }
            return synchronized(lock) {
                JSONObject()
                    .put("bufferMs", if (queueSamples > 0) queueMsSum / queueSamples else queuedMs())
                    .put("targetMs", targetMs)
                    .put("androidMs", trackMs)
                    .put("underruns", underruns)
                    .put("dropped", dropped)
                    .put("maxGapMs", maxGapMs)
                    .put("trackMs", trackFrames * 1000L / SAMPLE_RATE)
                    .put("androidRanDry", track.underrunCount - lastTrackUnderruns.also { lastTrackUnderruns = track.underrunCount })
                    .put("lowLatency", track.performanceMode == AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .also { underruns = 0; dropped = 0; maxGapMs = 0; queueMsSum = 0; queueSamples = 0 }
            }
        }

        fun release() {
            running = false
            synchronized(lock) { lock.notifyAll() }
            runCatching { track.pause(); track.flush() } // unblocks a waiting write
            runCatching { writer.join(500) }
            track.release()
        }

        companion object {
            const val MIN_TARGET_MS = 50L
            const val MAX_TARGET_MS = 300L
            /** Waits shorter than this are normal (pieces come every 10-20 ms). */
            const val GAP_COUNTS_MS = 30L
            /** The buffer covers the longest wait of the last 15 s, plus this. */
            const val GAP_WINDOW_MS = 15_000L
            const val MARGIN_MS = 30L
            const val TRIM_WINDOW_MS = 4_000L
            const val KEEP_MS = 25L
            const val SILENCE_GAP_MS = 500L
        }
    }
}
