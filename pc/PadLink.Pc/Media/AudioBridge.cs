using System.Text.Json;
using System.Threading.Channels;
using NAudio.CoreAudioApi;
using NAudio.Wave;
using PadLink.Pc.Net;

namespace PadLink.Pc.Media;

/// <summary>
/// The phone as a microphone and speaker (e.g. for Discord), over a separate encrypted
/// "audio" connection. See docs/PROTOCOL.md, "Phone as mic and speaker".
///
/// - Mic: the phone's microphone is played into a virtual audio cable (VB-CABLE's "CABLE Input");
///   apps then pick the cable's other end, "CABLE Output", as their microphone. Windows can't add
///   a microphone without a driver, so the free cable has to be installed.
/// - Speaker: whatever the PC plays on its default output is captured (WASAPI loopback) and sent
///   to the phone.
/// </summary>
internal sealed class AudioBridge
{
    public const int SampleRate = 48000;
    public const byte MicFrame = 1;      // phone → PC: 48 kHz mono 16-bit little-endian PCM
    public const byte SpeakerFrame = 2;  // PC → phone: 48 kHz stereo 16-bit little-endian PCM

    private CancellationTokenSource? _current;

    /// <summary>Whether a phone is streaming right now (the tray shows it).</summary>
    public bool Active => _current is { IsCancellationRequested: false };

    /// <summary>
    /// A phone wants to be the microphone but VB-CABLE is missing: the tray offers to install it.
    /// <c>asked</c> = the user tapped "Set up on the PC" (rather than just turning the mic on).
    /// </summary>
    public event Action<string, bool>? CableNeeded;

    public async Task RunAsync(string phoneName, SecureChannel channel, CancellationToken ct)
    {
        // One audio connection at a time: a new one (a reconnect, another phone) replaces the old.
        using var cts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        var previous = Interlocked.Exchange(ref _current, cts);
        try { previous?.Cancel(); } catch (ObjectDisposedException) { }

        // Everything to the phone goes through one queue, so audio chunks keep their order. It
        // holds about half a second of sound (20 ms pieces), so a short Wi-Fi stall loses none;
        // after a longer one the oldest goes, so the sound doesn't fall behind.
        var outgoing = Channel.CreateBounded<byte[]>(new BoundedChannelOptions(25)
        {
            FullMode = BoundedChannelFullMode.DropOldest,
            SingleReader = true,
        });
        var sender = Task.Run(async () =>
        {
            await foreach (var payload in outgoing.Reader.ReadAllAsync(cts.Token))
                await channel.SendAsync(payload, cts.Token);
        }, cts.Token);
        void SendJson(object message) => outgoing.Writer.TryWrite(JsonSerializer.SerializeToUtf8Bytes(message));

        MicSink? mic = null;
        SpeakerSource? speaker = null;
        bool wantMic = false, wantSpeaker = false;
        string? micError = null, speakerError = null;
        bool offered = false;
        bool micIsDefault = false, usingDefault = false;

        void Apply()
        {
            if (wantMic && mic is null)
            {
                mic = MicSink.TryCreate(out micError);
                // Windows' default microphone becomes the cable, so Discord uses the phone by itself.
                micIsDefault = mic?.RecordingId is { } recording && MicDefault.Use(recording);
                usingDefault = mic?.RecordingId is not null;
            }
            else if (!wantMic && mic is not null)
            {
                mic.Dispose();
                mic = null;
                micIsDefault = false;
                if (usingDefault) { usingDefault = false; MicDefault.Release(); }
            }
            if (!wantMic) micError = null;

            // Follow the sound: the default speakers, or wherever sound is actually playing when
            // an app (e.g. Spotify) was set to its own device in Windows' volume mixer.
            string? pick = wantSpeaker ? SpeakerSource.PickDeviceId(speaker?.DeviceId) : null;
            if (speaker is not null && (!wantSpeaker || (pick is not null && speaker.DeviceId != pick)))
            {
                speaker.Dispose();
                speaker = null;
            }
            if (wantSpeaker && speaker is null)
            {
                speaker = SpeakerSource.TryCreate(pick, pcm => outgoing.Writer.TryWrite(pcm), out speakerError);
                if (speaker is not null) Log.Write($"Phone speaker: capturing '{speaker.DeviceName}'");
            }
            if (!wantSpeaker) speakerError = null;
        }

        object Status() => new
        {
            type = "audio_status",
            mic = !wantMic ? "off" : mic is not null ? "on" : micError == MicSink.NoCable ? "no_cable" : "error",
            micDevice = mic?.AppDeviceName ?? MicSink.CableName(),
            micDefault = micIsDefault,
            speaker = !wantSpeaker ? "off" : speaker is not null ? "on" : "error",
            speakerDevice = speaker?.DeviceName ?? "",
            error = micError is not null && micError != MicSink.NoCable ? micError : speakerError ?? "",
            cableSetup = CableInstaller.State,
            cableError = CableInstaller.Error,
        };

        try
        {
            while (true)
            {
                byte[] frame;
                using (var idle = CancellationTokenSource.CreateLinkedTokenSource(cts.Token))
                {
                    idle.CancelAfter(Protocol.SessionIdleTimeout);
                    frame = await channel.ReceiveAsync(idle.Token);
                }
                if (frame.Length == 0) continue;

                if (frame[0] == MicFrame)
                {
                    mic?.Write(frame.AsSpan(1));
                    continue;
                }
                if (frame[0] != (byte)'{') continue;

                var message = Framing.ParseJson(frame);
                switch (Json.Type(message))
                {
                    case "audio_start":
                        wantMic = message.TryGetProperty("mic", out var m) && m.ValueKind == JsonValueKind.True;
                        wantSpeaker = message.TryGetProperty("speaker", out var s) && s.ValueKind == JsonValueKind.True;
                        Apply();
                        Log.Write($"Audio for '{phoneName}': mic {(mic is not null ? "on" : wantMic ? $"failed ({micError})" : "off")}, " +
                                  $"speaker {(speaker is not null ? "on" : wantSpeaker ? $"failed ({speakerError})" : "off")}");
                        if (wantMic && micError == MicSink.NoCable && !offered)
                        {
                            offered = true;
                            CableNeeded?.Invoke(phoneName, false);
                        }
                        SendJson(Status());
                        break;
                    case "ping":
                        // Answer first: the phone times the round trip.
                        long id = message.TryGetProperty("id", out var i) && i.TryGetInt64(out var v) ? v : 0;
                        SendJson(new { type = "pong", id });
                        Apply(); // picks up a changed default output
                        SendJson(Status());
                        break;
                    case "speaker_stats":
                        int N(string key) => message.TryGetProperty(key, out var p) && p.TryGetInt32(out var x) ? x : -1;
                        bool fast = message.TryGetProperty("lowLatency", out var ll) && ll.ValueKind == JsonValueKind.True;
                        Log.Write($"Phone speaker delay: phone buffer {N("bufferMs")} ms (aiming for {N("targetMs")}), " +
                                  $"inside Android {N("androidMs")} ms ({(fast ? "fast" : "normal")} path, track {N("trackMs")} ms), " +
                                  $"Wi-Fi round trip {N("rttMs")} ms, longest gap {N("maxGapMs")} ms, " +
                                  $"{N("underruns")} ran dry, {N("androidRanDry")} ran dry inside Android, {N("dropped")} pieces skipped; " +
                                  $"PC pieces {speaker?.PieceMs ?? 0} ms, {outgoing.Reader.Count} waiting to send");
                        break;
                    case "audio_setup":
                        CableNeeded?.Invoke(phoneName, true);
                        break;
                    case "bye":
                        return;
                }
            }
        }
        finally
        {
            mic?.Dispose();
            if (usingDefault) MicDefault.Release();
            speaker?.Dispose();
            outgoing.Writer.TryComplete();
            try { cts.Cancel(); } catch (ObjectDisposedException) { }
            try { await sender; } catch (Exception) { }
            Interlocked.CompareExchange(ref _current, null, cts);
            Log.Write($"Audio for '{phoneName}' ended");
        }
    }
}

/// <summary>Plays the phone's microphone into the virtual cable.</summary>
internal sealed class MicSink : IDisposable
{
    public const string NoCable = "no_cable";
    private static readonly TimeSpan MaxDelay = TimeSpan.FromMilliseconds(160);

    private readonly WasapiOut _output;
    private readonly BufferedWaveProvider _buffer;
    private readonly MMDevice _device;

    private MicSink(MMDevice device, string appDeviceName, string? recordingId)
    {
        _device = device;
        AppDeviceName = appDeviceName;
        RecordingId = recordingId;
        _buffer = new BufferedWaveProvider(new WaveFormat(AudioBridge.SampleRate, 16, 1))
        {
            BufferDuration = TimeSpan.FromSeconds(1),
            DiscardOnBufferOverflow = true,
            ReadFully = true, // silence when the phone falls behind, instead of stopping
        };
        _output = new WasapiOut(device, AudioClientShareMode.Shared, useEventSync: true, latency: 40);
        _output.Init(_buffer);
        _output.Play();
    }

    /// <summary>What apps (Discord) should pick as their microphone.</summary>
    public string AppDeviceName { get; }

    /// <summary>The cable's recording end ("CABLE Output"), made the default microphone while on.</summary>
    public string? RecordingId { get; }

    /// <summary>
    /// The cable's playback end (we play into it) and the name of its recording end; null if it
    /// isn't installed. Throws if Windows couldn't say: that is not "missing", and must never make
    /// PadLink offer to install it again.
    /// </summary>
    public static (string PlaybackId, string AppName, string? RecordingId)? FindCable() =>
        CoreAudioThread.Run(FindCableHere, "looking for VB-CABLE");

    /// <summary>The name apps should pick, or "" if unknown right now.</summary>
    public static string CableName()
    {
        try { return FindCable()?.AppName ?? ""; }
        catch (Exception ex) when (ex is not OutOfMemoryException) { return ""; }
    }

    private static (string PlaybackId, string AppName, string? RecordingId)? FindCableHere()
    {
        var playback = AudioDevices.List(DataFlow.Render).FirstOrDefault(d => IsCable(d.Name, "Input"));
        if (playback is null) return null;
        var recording = AudioDevices.List(DataFlow.Capture).FirstOrDefault(d => IsCable(d.Name, "Output"));
        return (playback.Id, recording?.Name ?? "CABLE Output", recording?.Id);
    }

    // VB-Audio's free cable: "CABLE Input (VB-Audio Virtual Cable)" / "CABLE Output (...)".
    private static bool IsCable(string name, string end) =>
        name.Contains("VB-Audio", StringComparison.OrdinalIgnoreCase) &&
        name.Contains(end, StringComparison.OrdinalIgnoreCase);

    public static MicSink? TryCreate(out string? error)
    {
        error = null;
        try
        {
            var cable = FindCable();
            if (cable is null)
            {
                error = NoCable;
                return null;
            }
            // On the Core Audio thread, like every other device call (it retries Windows' hiccups).
            return CoreAudioThread.Run(() =>
            {
                using var enumerator = new MMDeviceEnumerator();
                return new MicSink(enumerator.GetDevice(cable.Value.PlaybackId), cable.Value.AppName, cable.Value.RecordingId);
            }, "opening the cable");
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            error = $"Windows' sound system didn't answer ({ex.Message}). Turn the mic off and on again.";
            Log.Write($"Phone mic: couldn't open the cable: {ex.Message}");
            return null;
        }
    }

    public void Write(ReadOnlySpan<byte> pcm)
    {
        // Keep the delay short: if sound piled up (a Wi-Fi hiccup), skip ahead.
        if (_buffer.BufferedDuration > MaxDelay) _buffer.ClearBuffer();
        var copy = pcm.ToArray();
        _buffer.AddSamples(copy, 0, copy.Length);
    }

    public void Dispose()
    {
        try { _output.Stop(); } catch (Exception) { }
        _output.Dispose();
        _device.Dispose();
    }
}

/// <summary>Captures what the default speakers play and hands it out as 48 kHz stereo 16-bit.</summary>
internal sealed class SpeakerSource : IDisposable
{
    /// <summary>
    /// Loopback capture with a 20 ms buffer: NAudio's own loopback class asks for 100 ms and
    /// hands sound over every 50 ms, which the phone has to buffer for.
    /// </summary>
    private sealed class QuickLoopback : WasapiCapture
    {
        public QuickLoopback(MMDevice device) : base(device, false, 20) { }
        protected override AudioClientStreamFlags GetAudioClientStreamFlags() => AudioClientStreamFlags.Loopback;
    }

    private readonly WasapiCapture _capture;
    private readonly MMDevice _device;
    private readonly PcmConverter _converter;
    private readonly Action<byte[]> _onAudio;
    private long _sentBytes, _reportAt;
    private int _peak;

    private SpeakerSource(MMDevice device, Action<byte[]> onAudio)
    {
        _device = device;
        DeviceId = device.ID;
        DeviceName = AudioDevices.NameOf(device) ?? "the PC's speakers";
        _onAudio = onAudio;
        _capture = new QuickLoopback(device);
        _converter = new PcmConverter(_capture.WaveFormat, AudioBridge.SampleRate);
        _capture.DataAvailable += OnData;
        _capture.StartRecording();
    }

    public string DeviceId { get; }
    public string DeviceName { get; }

    /// <summary>How much sound each capture piece holds, for the delay report.</summary>
    public int PieceMs { get; private set; }

    /// <summary>
    /// Which output to capture: the one in use if it's playing; else the default if it's
    /// playing; else whichever other output is playing (an app set to its own device); else
    /// keep the current one (or the default). VB-CABLE's outputs are never picked: that's where
    /// the phone's own microphone goes.
    /// </summary>
    public static string? PickDeviceId(string? currentId)
    {
        try
        {
            return CoreAudioThread.Run(() =>
            {
                using var enumerator = new MMDeviceEnumerator();
                string? defaultId = null;
                try
                {
                    using var d = enumerator.GetDefaultAudioEndpoint(DataFlow.Render, Role.Multimedia);
                    defaultId = d.ID;
                }
                catch (System.Runtime.InteropServices.COMException) { }

                var playing = new Dictionary<string, float>();
                foreach (var device in enumerator.EnumerateAudioEndPoints(DataFlow.Render, DeviceState.Active))
                {
                    using (device)
                    {
                        var name = AudioDevices.NameOf(device) ?? "";
                        if (name.Contains("VB-Audio", StringComparison.OrdinalIgnoreCase)) continue;
                        float peak;
                        try { peak = device.AudioMeterInformation.MasterPeakValue; }
                        catch (Exception ex) when (ex is System.Runtime.InteropServices.COMException or InvalidCastException) { continue; }
                        playing[device.ID] = peak;
                    }
                }
                bool Plays(string? id) => id is not null && playing.TryGetValue(id, out var p) && p > 0.0005f;

                if (Plays(currentId)) return currentId;
                if (Plays(defaultId)) return defaultId;
                var loudest = playing.Where(kv => kv.Value > 0.0005f).OrderByDescending(kv => kv.Value).Select(kv => kv.Key).FirstOrDefault();
                if (loudest is not null) return loudest;
                return currentId is not null && playing.ContainsKey(currentId) ? currentId : defaultId;
            }, "picking the speaker device");
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            return currentId;
        }
    }

    public static SpeakerSource? TryCreate(string? deviceId, Action<byte[]> onAudio, out string? error)
    {
        error = null;
        try
        {
            // On the Core Audio thread, like every other device call: from a thread-pool thread
            // these calls can fail with "Specified cast is not valid".
            return CoreAudioThread.Run(() =>
            {
                using var enumerator = new MMDeviceEnumerator();
                var device = deviceId is null
                    ? enumerator.GetDefaultAudioEndpoint(DataFlow.Render, Role.Multimedia)
                    : enumerator.GetDevice(deviceId);
                return new SpeakerSource(device, onAudio);
            }, "starting the phone speaker");
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            error = ex.Message;
            Log.Write($"Phone speaker: couldn't capture {deviceId ?? "the default"}: {ex}");
            return null;
        }
    }

    private void OnData(object? sender, WaveInEventArgs e)
    {
        if (e.BytesRecorded == 0) return;
        var pcm = _converter.Convert(e.Buffer.AsSpan(0, e.BytesRecorded));
        if (pcm.Length == 0) return;
        PieceMs = pcm.Length * 1000 / (AudioBridge.SampleRate * 4);
        // ~10 ms per capture callback: send as it comes, a kind byte in front.
        var frame = new byte[pcm.Length + 1];
        frame[0] = AudioBridge.SpeakerFrame;
        pcm.CopyTo(frame, 1);
        _onAudio(frame);

        // Once, 10 s in, log how much was sent and how loud it was: tells "nothing playing / wrong
        // device" (no data or silence) apart from a problem on the way to the phone.
        _sentBytes += pcm.Length;
        for (int i = 0; i + 1 < pcm.Length; i += 2)
        {
            int level = Math.Abs((int)BitConverter.ToInt16(pcm, i));
            if (level > _peak) _peak = level;
        }
        var now = Environment.TickCount64;
        if (_reportAt == 0) _reportAt = now + 10_000;
        else if (now >= _reportAt)
        {
            Log.Write($"Phone speaker: sent {_sentBytes / 1024} KB in 10 s from '{DeviceName}', loudest {_peak * 100 / 32767}%");
            _sentBytes = 0;
            _peak = 0;
            _reportAt = long.MaxValue; // once is enough
        }
    }

    public void Dispose()
    {
        _capture.DataAvailable -= OnData;
        try { _capture.StopRecording(); } catch (Exception) { }
        try
        {
            CoreAudioThread.Run(() =>
            {
                _capture.Dispose();
                _device.Dispose();
            }, "stopping the phone speaker");
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            Log.Write($"Phone speaker: stopping: {ex.Message}");
        }
    }
}

/// <summary>
/// Turns captured audio (usually 32-bit float, any rate, any number of channels) into
/// 16-bit stereo at <c>outRate</c>. Resampling is linear, which is fine for listening.
/// </summary>
internal sealed class PcmConverter
{
    private readonly int _channels, _bytesPerSample, _inRate, _outRate;
    private readonly bool _float;
    private float _prevL, _prevR;
    private double _pos; // position of the next output sample, in input samples, relative to the current block

    public PcmConverter(WaveFormat format, int outRate)
    {
        _channels = Math.Max(1, format.Channels);
        _bytesPerSample = format.BitsPerSample / 8;
        _inRate = format.SampleRate;
        _outRate = outRate;
        _float = format.Encoding == WaveFormatEncoding.IeeeFloat ||
                 (format is WaveFormatExtensible ext && ext.SubFormat == NAudio.Dmo.AudioMediaSubtypes.MEDIASUBTYPE_IEEE_FLOAT);
        if (_bytesPerSample is not (2 or 3 or 4)) throw new NotSupportedException($"{format.BitsPerSample}-bit audio");
    }

    public byte[] Convert(ReadOnlySpan<byte> input)
    {
        int frameBytes = _channels * _bytesPerSample;
        int frames = input.Length / frameBytes;
        if (frames == 0) return [];

        var left = new float[frames];
        var right = new float[frames];
        for (int f = 0; f < frames; f++)
        {
            var at = input.Slice(f * frameBytes);
            left[f] = Sample(at);
            right[f] = _channels > 1 ? Sample(at.Slice(_bytesPerSample)) : left[f];
        }

        var output = new List<short>(frames * 2 * _outRate / _inRate + 4);
        double step = (double)_inRate / _outRate;
        // Sample index -1 is the last sample of the previous block, so blocks join smoothly.
        while (_pos < frames - 1)
        {
            int i = (int)Math.Floor(_pos);
            double t = _pos - i;
            float l0 = i < 0 ? _prevL : left[i], r0 = i < 0 ? _prevR : right[i];
            float l1 = left[i + 1], r1 = right[i + 1];
            output.Add(ToShort(l0 + (l1 - l0) * t));
            output.Add(ToShort(r0 + (r1 - r0) * t));
            _pos += step;
        }
        _pos -= frames;
        _prevL = left[frames - 1];
        _prevR = right[frames - 1];

        var bytes = new byte[output.Count * 2];
        Buffer.BlockCopy(output.ToArray(), 0, bytes, 0, bytes.Length);
        return bytes;
    }

    private float Sample(ReadOnlySpan<byte> b) => _bytesPerSample switch
    {
        4 when _float => BitConverter.ToSingle(b),
        4 => BitConverter.ToInt32(b) / 2147483648f,
        3 => ((b[0] << 8 | b[1] << 16 | b[2] << 24) >> 8) / 8388608f,
        _ => BitConverter.ToInt16(b) / 32768f,
    };

    private static short ToShort(double v) => (short)Math.Clamp(Math.Round(v * 32767), short.MinValue, short.MaxValue);
}
