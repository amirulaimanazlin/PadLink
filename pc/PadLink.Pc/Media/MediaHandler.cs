using System.Text.Json;
using PadLink.Pc.Input;
using PadLink.Pc.Net;
using Windows.Media.Control;

namespace PadLink.Pc.Media;

/// <summary>
/// Media and volume remote: media keys from the phone, and the PC's volume and "now playing"
/// sent back to connected phones whenever they change. See docs/PROTOCOL.md, "Step 5".
/// </summary>
internal sealed class MediaHandler : IDisposable
{
    private static readonly Dictionary<string, ushort> MediaKeys = new()
    {
        ["playpause"] = 0xB3, // VK_MEDIA_PLAY_PAUSE
        ["next"] = 0xB0,      // VK_MEDIA_NEXT_TRACK
        ["previous"] = 0xB1,  // VK_MEDIA_PREV_TRACK
        ["stop"] = 0xB2,      // VK_MEDIA_STOP
        ["volumeup"] = 0xAF,  // VK_VOLUME_UP (Windows shows its volume pop-up)
        ["volumedown"] = 0xAE,
        ["mute"] = 0xAD,
    };

    private readonly ControlServer _server;
    private readonly System.Threading.Timer _timer;
    private readonly object _lock = new();
    private GlobalSystemMediaTransportControlsSessionManager? _sessions;
    private object? _volume;     // last state sent, as an anonymous message object
    private object? _nowPlaying;
    private object? _window;
    private object? _devices;
    private object? _players;
    private Dictionary<string, GlobalSystemMediaTransportControlsSession> _playerSessions = new();
    private string _volumeKey = "", _nowPlayingKey = "", _windowKey = "", _devicesKey = "", _playersKey = "";
    private int _ticking, _tick;
    // Album art: the last few covers (JPEG, base64; "" = none), and which each phone already has.
    private readonly Dictionary<string, string> _art = new();
    private readonly Queue<string> _artOrder = new();
    private readonly Dictionary<string, HashSet<string>> _artSent = new();
    private List<(string Key, Windows.Storage.Streams.IRandomAccessStreamReference Thumb)> _artWanted = new();

    public MediaHandler(ControlServer server)
    {
        _server = server;
        server.MessageReceived += OnMessage;
        server.PhoneConnected += OnPhoneConnected;
        server.PhoneDisconnected += phone => { lock (_artSent) _artSent.Remove(phone.Id); };
        _timer = new System.Threading.Timer(_ => _ = TickAsync(), null, TimeSpan.FromSeconds(1), TimeSpan.FromMilliseconds(400));
    }

    public void Dispose() => _timer.Dispose();

    private void OnMessage(ConnectedPhone phone, JsonElement message)
    {
        switch (Json.Type(message))
        {
            case "media":
                if (message.TryGetProperty("action", out var a) && a.GetString() is { } action &&
                    MediaKeys.TryGetValue(action, out var vk))
                {
                    NativeInput.Keys([NativeInput.VirtualKey(vk, false, true), NativeInput.VirtualKey(vk, true, true)]);
                    _ = TickAsync(); // report the new volume / track straight away
                }
                break;
            case "volume_set":
                if (message.TryGetProperty("level", out var l) && l.TryGetInt32(out int level))
                {
                    if (NativeInput.DryRun) Log.Write($"[dry-run] volume_set {level}");
                    else SystemVolume.Set(level);
                    _ = TickAsync();
                }
                break;
            case "media_control":
                _ = ControlPlayerAsync(message.Clone(), seek: false);
                break;
            case "media_seek":
                _ = ControlPlayerAsync(message.Clone(), seek: true);
                break;
            case "audio_device_set":
                if (message.TryGetProperty("id", out var idElement) && idElement.GetString() is { Length: > 0 and < 400 } id)
                {
                    try { AudioDevices.SetDefault(id); }
                    catch (Exception ex) when (ex is not OutOfMemoryException) { Log.Write($"Switching the sound device failed: {ex.Message}"); }
                    Publish(DevicesMessage(), ref _devices, ref _devicesKey);
                    _ = TickAsync(); // the volume shown is the new device's
                }
                break;
        }
    }

    private void OnPhoneConnected(ConnectedPhone phone)
    {
        object? volume, nowPlaying, window, devices;
        lock (_lock) (volume, nowPlaying, window, devices) = (_volume, _nowPlaying, _window, _devices);
        _ = SendAsync(phone, volume ?? VolumeMessage());
        // The cached "now playing" and players have old positions: send fresh ones at the next tick.
        lock (_lock) { _nowPlayingKey = ""; _playersKey = ""; }
        if (window is not null) _ = SendAsync(phone, window);
        _ = SendAsync(phone, devices ?? DevicesMessage());
        _ = TickAsync();
    }

    private async Task TickAsync(bool force = false)
    {
        if (_server.Connected.Count == 0) return;
        if (Interlocked.Exchange(ref _ticking, 1) == 1) return;
        try
        {
            var volume = VolumeMessage();
            Publish(volume, ref _volume, ref _volumeKey);

            var (title, app, icon) = ActiveWindow.Get();
            Publish(new { type = "active_window", title, app, icon }, ref _window, ref _windowKey);

            // "Now playing" is slower to read; every other tick is plenty.
            if (_tick % 2 == 0 || force)
            {
                var (message, key) = await NowPlayingMessageAsync();
                Publish(message, ref _nowPlaying, ref _nowPlayingKey, key);
                var (players, playersKey) = await PlayersMessageAsync();
                Publish(players, ref _players, ref _playersKey, playersKey);
                await SendArtAsync();
            }
            // Speakers / microphones plugged in or switched: every 2 s.
            if (_tick % 5 == 0) Publish(DevicesMessage(), ref _devices, ref _devicesKey);
            _tick++;
        }
        catch (Exception ex)
        {
            Log.Write($"Media status failed: {ex.GetType().Name}: {ex.Message}");
        }
        finally
        {
            Volatile.Write(ref _ticking, 0);
        }
    }

    /// <summary>Sends <paramref name="message"/> to every phone if it differs from what was sent last.</summary>
    private void Publish(object message, ref object? last, ref string lastKey, string? key = null)
    {
        key ??= JsonSerializer.Serialize(message);
        lock (_lock)
        {
            if (key == lastKey) return;
            lastKey = key;
            last = message;
        }
        foreach (var phone in _server.Connected) _ = SendAsync(phone, message);
    }

    private static object VolumeMessage() =>
        SystemVolume.Get() is { } v
            ? new { type = "volume", available = true, level = v.Level, muted = v.Muted }
            : new { type = "volume", available = false, level = 0, muted = false };

    private static object DevicesMessage()
    {
        try
        {
            static object Item(AudioDevice d) => new { id = d.Id, name = d.Name, @default = d.IsDefault };
            return new
            {
                type = "audio_devices",
                outputs = AudioDevices.List(NAudio.CoreAudioApi.DataFlow.Render).Select(Item).ToList(),
                inputs = AudioDevices.List(NAudio.CoreAudioApi.DataFlow.Capture).Select(Item).ToList(),
            };
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            return new { type = "audio_devices", outputs = Array.Empty<object>(), inputs = Array.Empty<object>() };
        }
    }

    /// <summary>
    /// The current media session, with how far into the track it is (for synced lyrics). The key
    /// leaves out the ever-changing position: it changes only when the track, state or a seek does.
    /// </summary>
    private async Task<(object Message, string Key)> NowPlayingMessageAsync()
    {
        try
        {
            _sessions ??= await GlobalSystemMediaTransportControlsSessionManager.RequestAsync();
            var session = _sessions.GetCurrentSession();
            if (session is not null)
            {
                var props = await session.TryGetMediaPropertiesAsync();
                var status = session.GetPlaybackInfo()?.PlaybackStatus;
                bool playing = status == GlobalSystemMediaTransportControlsSessionPlaybackStatus.Playing;
                var (positionMs, durationMs) = Timeline(session, playing);
                var message = new
                {
                    type = "now_playing",
                    title = props?.Title ?? "",
                    artist = props?.Artist ?? "",
                    album = props?.AlbumTitle ?? "",
                    app = FriendlyAppName(session.SourceAppUserModelId),
                    playing,
                    positionMs,
                    durationMs,
                };
                // While playing, "when the track started" stays put; when paused, the position does.
                long anchor = positionMs < 0 ? -1
                    : playing ? (Environment.TickCount64 - positionMs) / 1500 : positionMs / 1500;
                return (message, $"{message.title}|{message.artist}|{message.app}|{playing}|{durationMs}|{anchor}");
            }
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            // Media sessions can vanish mid-read; report nothing playing.
        }
        var none = new { type = "now_playing", title = "", artist = "", album = "", app = "", playing = false, positionMs = -1L, durationMs = -1L };
        return (none, "none");
    }

    /// <summary>Position and length in ms, or -1 if the player doesn't say.</summary>
    private static (long PositionMs, long DurationMs) Timeline(GlobalSystemMediaTransportControlsSession session, bool playing)
    {
        var t = session.GetTimelineProperties();
        if (t is null || t.EndTime <= TimeSpan.Zero) return (-1, -1);
        var position = t.Position;
        // Players (Spotify) only update the position now and then; add the time since.
        if (playing && t.LastUpdatedTime.Year > 2000)
            position += DateTimeOffset.Now - t.LastUpdatedTime;
        var duration = t.EndTime - t.StartTime;
        position = TimeSpan.FromTicks(Math.Clamp(position.Ticks, 0, duration.Ticks));
        return ((long)position.TotalMilliseconds, (long)duration.TotalMilliseconds);
    }


    // ------------------------------------------------------------ every player, controlled one by one

    /// <summary>
    /// Every app with a media session (Spotify, a browser tab, a video player…), so the phone can
    /// show them all and control the one the user picks: media keys only reach the one Windows
    /// thinks is current. Ids are the app's id, plus "#n" for a second session of the same app.
    /// </summary>
    private async Task<(object Message, string Key)> PlayersMessageAsync()
    {
        _sessions ??= await GlobalSystemMediaTransportControlsSessionManager.RequestAsync();
        var current = _sessions.GetCurrentSession();
        var players = new List<object>();
        var byId = new Dictionary<string, GlobalSystemMediaTransportControlsSession>();
        var seen = new Dictionary<string, int>();
        var key = new System.Text.StringBuilder();
        var artWanted = new List<(string, Windows.Storage.Streams.IRandomAccessStreamReference)>();
        foreach (var session in _sessions.GetSessions())
        {
            if (players.Count >= 10) break;
            try
            {
                var aumid = session.SourceAppUserModelId ?? "";
                int n = seen.GetValueOrDefault(aumid);
                seen[aumid] = n + 1;
                var id = n == 0 ? aumid : $"{aumid}#{n}";
                var props = await session.TryGetMediaPropertiesAsync();
                var info = session.GetPlaybackInfo();
                bool playing = info?.PlaybackStatus == GlobalSystemMediaTransportControlsSessionPlaybackStatus.Playing;
                var (positionMs, durationMs) = Timeline(session, playing);
                bool isCurrent = current is not null && n == 0 && current.SourceAppUserModelId == aumid;
                string art = "";
                if (props?.Thumbnail is { } thumb)
                {
                    art = ArtKey(aumid, props.Title, props.Artist, props.AlbumTitle);
                    artWanted.Add((art, thumb));
                }
                var p = new
                {
                    id,
                    app = FriendlyAppName(aumid),
                    title = props?.Title ?? "",
                    artist = props?.Artist ?? "",
                    album = props?.AlbumTitle ?? "",
                    playing,
                    current = isCurrent,
                    canPrevious = info?.Controls?.IsPreviousEnabled ?? true,
                    canNext = info?.Controls?.IsNextEnabled ?? true,
                    canSeek = info?.Controls?.IsPlaybackPositionEnabled ?? false,
                    positionMs,
                    durationMs,
                    art,
                };
                players.Add(p);
                byId[id] = session;
                long anchor = positionMs < 0 ? -1
                    : playing ? (Environment.TickCount64 - positionMs) / 1500 : positionMs / 1500;
                key.Append($"{id}|{p.title}|{p.artist}|{playing}|{isCurrent}|{p.canPrevious}|{p.canNext}|{durationMs}|{anchor};");
            }
            catch (Exception ex) when (ex is not OutOfMemoryException)
            {
                // This session vanished mid-read; leave it out.
            }
        }
        lock (_lock) _playerSessions = byId;
        lock (_lock) _artWanted = artWanted;
        return (new { type = "media_players", players }, key.ToString());
    }

    // ------------------------------------------------------------ album art

    private const int ArtSize = 320, ArtCache = 12;
    internal const int MaxArtChars = 48_000;

    private static string ArtKey(string app, string? title, string? artist, string? album) =>
        Convert.ToHexString(System.Security.Cryptography.SHA256.HashData(
            System.Text.Encoding.UTF8.GetBytes($"{app}\n{title}\n{artist}\n{album}")))[..16];

    /// <summary>
    /// Sends each player's cover (<c>media_art {key, image}</c>) to every phone that doesn't have it
    /// yet. Covers are read once per track and kept for the last few tracks.
    /// </summary>
    private async Task SendArtAsync()
    {
        List<(string Key, Windows.Storage.Streams.IRandomAccessStreamReference Thumb)> wanted;
        lock (_lock) wanted = _artWanted;
        foreach (var (key, thumb) in wanted)
        {
            string? image;
            lock (_art) _art.TryGetValue(key, out image);
            if (image is null)
            {
                image = await LoadArtAsync(thumb) ?? "";
                lock (_art)
                {
                    _art[key] = image;
                    _artOrder.Enqueue(key);
                    while (_artOrder.Count > ArtCache) _art.Remove(_artOrder.Dequeue());
                }
            }
            if (image.Length == 0) continue;
            foreach (var phone in _server.Connected)
            {
                bool isNew;
                lock (_artSent)
                {
                    if (!_artSent.TryGetValue(phone.Id, out var sent)) _artSent[phone.Id] = sent = new();
                    isNew = sent.Add(key);
                }
                if (isNew) _ = SendAsync(phone, new { type = "media_art", key, image });
            }
        }
    }

    /// <summary>The cover as a small JPEG (base64), or null if the player has none or it can't be read.</summary>
    private static async Task<string?> LoadArtAsync(Windows.Storage.Streams.IRandomAccessStreamReference thumb)
    {
        try
        {
            using var stream = await thumb.OpenReadAsync();
            if (stream.Size == 0 || stream.Size > 8_000_000) return null;
            using var input = System.IO.WindowsRuntimeStreamExtensions.AsStreamForRead(stream);
            using var source = System.Drawing.Image.FromStream(input);
            double scale = Math.Min(1.0, (double)ArtSize / Math.Max(source.Width, source.Height));
            int w = Math.Max(1, (int)(source.Width * scale)), h = Math.Max(1, (int)(source.Height * scale));
            using var small = new System.Drawing.Bitmap(w, h);
            using (var g = System.Drawing.Graphics.FromImage(small))
            {
                g.InterpolationMode = System.Drawing.Drawing2D.InterpolationMode.HighQualityBicubic;
                g.DrawImage(source, 0, 0, w, h);
            }
            return EncodeArt(small);
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            return null;
        }
    }

    /// <summary>
    /// A JPEG (base64) of at most <see cref="MaxArtChars"/>: a very detailed cover gets a lower quality. It has to
    /// fit in one frame (<see cref="Protocol.MaxFrame"/>), or the phone drops the connection, every time it connects.
    /// </summary>
    internal static string? EncodeArt(System.Drawing.Bitmap image)
    {
        var jpeg = System.Drawing.Imaging.ImageCodecInfo.GetImageEncoders().First(c => c.FormatID == System.Drawing.Imaging.ImageFormat.Jpeg.Guid);
        foreach (long level in (long[])[82, 70, 55, 40, 25, 10])
        {
            using var output = new MemoryStream();
            using var quality = new System.Drawing.Imaging.EncoderParameters(1);
            quality.Param[0] = new System.Drawing.Imaging.EncoderParameter(System.Drawing.Imaging.Encoder.Quality, level);
            image.Save(output, jpeg, quality);
            var data = Convert.ToBase64String(output.ToArray());
            if (data.Length <= MaxArtChars) return data;
        }
        return null;
    }

    /// <summary>Phone → PC <c>media_control {player, action}</c> / <c>media_seek {player, positionMs}</c>.</summary>
    private async Task ControlPlayerAsync(JsonElement message, bool seek)
    {
        if (!message.TryGetProperty("player", out var p) || p.GetString() is not { Length: < 400 } id) return;
        GlobalSystemMediaTransportControlsSession? session;
        lock (_lock) session = _playerSessions.GetValueOrDefault(id);
        if (session is null) return;
        try
        {
            if (seek)
            {
                if (!message.TryGetProperty("positionMs", out var pos) || !pos.TryGetInt64(out long ms) || ms < 0) return;
                if (NativeInput.DryRun) { Log.Write($"[dry-run] media_seek {id} {ms}"); return; }
                bool moved = await session.TryChangePlaybackPositionAsync(TimeSpan.FromMilliseconds(ms).Ticks);
                Log.Write($"Seek {session.SourceAppUserModelId} to {TimeSpan.FromMilliseconds(ms):h\\:mm\\:ss}: {(moved ? "done" : "the player refused")}");
                // Some players say yes and then ignore it: note where it really is a moment later.
                _ = Task.Delay(1500).ContinueWith(_ =>
                {
                    try { Log.Write($"  {session.SourceAppUserModelId} now at {session.GetTimelineProperties().Position:h\\:mm\\:ss}"); }
                    catch (Exception ex) when (ex is not OutOfMemoryException) { }
                });
            }
            else
            {
                var action = message.TryGetProperty("action", out var a) ? a.GetString() : null;
                if (NativeInput.DryRun) { Log.Write($"[dry-run] media_control {id} {action}"); return; }
                _ = action switch
                {
                    "playpause" => await session.TryTogglePlayPauseAsync(),
                    "play" => await session.TryPlayAsync(),
                    "pause" => await session.TryPauseAsync(),
                    "next" => await session.TrySkipNextAsync(),
                    "previous" => await session.TrySkipPreviousAsync(),
                    "stop" => await session.TryStopAsync(),
                    _ => false,
                };
            }
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            Log.Write($"Media control failed: {ex.GetType().Name}: {ex.Message}");
        }
        await Task.Delay(150); // let the player update its state before reporting it
        await TickAsync(force: true);
    }

    private static readonly Dictionary<string, string> KnownApps = new(StringComparer.OrdinalIgnoreCase)
    {
        ["SpotifyMusic"] = "Spotify",
        ["ZuneMusic"] = "Media Player",
        ["ZuneVideo"] = "Films & TV",
        ["msedge"] = "Edge",
        ["chrome"] = "Chrome",
        ["firefox"] = "Firefox",
        ["vlc"] = "VLC",
    };

    /// <summary>"Spotify.exe" → "Spotify", "SpotifyAB.SpotifyMusic_zpdnekdrzrea0!Spotify" → "Spotify".</summary>
    internal static string FriendlyAppName(string? id)
    {
        if (string.IsNullOrWhiteSpace(id)) return "";
        var name = id.Split('!')[0].Split('_')[0];
        if (name.EndsWith(".exe", StringComparison.OrdinalIgnoreCase)) name = name[..^4];
        var dot = name.LastIndexOf('.');
        if (dot >= 0 && dot < name.Length - 1) name = name[(dot + 1)..];
        if (KnownApps.TryGetValue(name, out var known)) return known;
        if (name.Length > 0) name = char.ToUpperInvariant(name[0]) + name[1..];
        // Some apps (e.g. Firefox) register with a random-looking hex ID.
        return name.Length >= 12 && name.All(Uri.IsHexDigit) ? "" : name;
    }

    private static async Task SendAsync(ConnectedPhone phone, object message)
    {
        try
        {
            await phone.SendAsync(message);
        }
        catch (Exception)
        {
            // The session is ending; its own loop reports that.
        }
    }
}
