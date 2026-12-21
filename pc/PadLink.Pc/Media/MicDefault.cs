using System.Text.Json;
using NAudio.CoreAudioApi;

namespace PadLink.Pc.Media;

/// <summary>
/// While a phone is the microphone, VB-CABLE's "CABLE Output" is Windows' default microphone, so
/// Discord (and any app whose input is "Default") uses the phone with nothing to set up. The
/// microphones that were the defaults before come back when the phone mic is turned off, a few
/// seconds later so a Wi-Fi reconnect doesn't make apps switch back and forth.
///
/// What to put back is also kept in %APPDATA%\PadLink\mic-default.json, so it is restored at the
/// next start if PadLink was closed while the phone mic was on (a crash, or the PC shutting down).
/// </summary>
internal static class MicDefault
{
    private static readonly string FilePath = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "PadLink", "mic-default.json");
    private static readonly TimeSpan RestoreDelay = TimeSpan.FromSeconds(5);

    private static readonly object Gate = new();
    private static int _users;
    private static Saved? _saved;
    private static System.Threading.Timer? _restoreTimer;

    /// <summary>The defaults before the phone took over: for apps (Console) and for calls (Communications).</summary>
    private sealed record Saved(string? Console, string? Communications, string Cable);

    /// <summary>Makes the cable the default microphone. True if it is (now or already).</summary>
    public static bool Use(string cableId)
    {
        lock (Gate)
        {
            _users++;
            _restoreTimer?.Dispose();
            _restoreTimer = null;
            try
            {
                _saved ??= Load(); // left over from last time: still the person's own mic
                var console = AudioDevices.DefaultId(DataFlow.Capture, Role.Console);
                var calls = AudioDevices.DefaultId(DataFlow.Capture, Role.Communications);
                if (console == cableId && calls == cableId) return true;
                // A quick reconnect keeps what was saved first: that's the person's own mic.
                if (_saved is null || _saved.Cable != cableId)
                {
                    _saved = new Saved(console == cableId ? null : console, calls == cableId ? null : calls, cableId);
                    Persist();
                }
                bool ok = AudioDevices.SetDefault(cableId);
                Log.Write(ok ? "Phone mic: CABLE Output is now the default microphone (Discord follows it while its input is Default)"
                             : "Phone mic: couldn't make CABLE Output the default microphone");
                return ok;
            }
            catch (Exception ex) when (ex is not OutOfMemoryException)
            {
                Log.Write($"Phone mic: couldn't change the default microphone: {ex.Message}");
                return false;
            }
        }
    }

    /// <summary>The phone mic stopped: put the person's microphone back, after a short wait.</summary>
    public static void Release()
    {
        lock (Gate)
        {
            if (_users == 0) return;
            if (--_users > 0) return;
            _restoreTimer?.Dispose();
            _restoreTimer = new System.Threading.Timer(_ => RestoreNow(), null, RestoreDelay, Timeout.InfiniteTimeSpan);
        }
    }

    /// <summary>Puts the saved microphones back now (PadLink exiting, or one left over from last time).</summary>
    public static void RestoreNow(bool exiting = false)
    {
        lock (Gate)
        {
            _restoreTimer?.Dispose();
            _restoreTimer = null;
            if (exiting) _users = 0;
            if (_users > 0) return;
            var saved = _saved ?? Load();
            _saved = null;
            if (saved is null) return;
            try
            {
                // Only where the cable is still the default: if the person picked another mic
                // meanwhile, that choice stays.
                if (saved.Console is not null && AudioDevices.DefaultId(DataFlow.Capture, Role.Console) == saved.Cable)
                    AudioDevices.SetDefault(saved.Console, Role.Console, Role.Multimedia);
                if (saved.Communications is not null && AudioDevices.DefaultId(DataFlow.Capture, Role.Communications) == saved.Cable)
                    AudioDevices.SetDefault(saved.Communications, Role.Communications);
                Log.Write("Phone mic: the PC's own microphone is the default again");
            }
            catch (Exception ex) when (ex is not OutOfMemoryException)
            {
                Log.Write($"Phone mic: couldn't put the default microphone back: {ex.Message}");
            }
            finally
            {
                Forget();
            }
        }
    }

    // Development copies (--dry-run-input) share the real settings folder: they don't touch the file.
    private static void Persist()
    {
        if (Input.NativeInput.DryRun) return;
        try
        {
            Directory.CreateDirectory(Path.GetDirectoryName(FilePath)!);
            File.WriteAllText(FilePath, JsonSerializer.Serialize(_saved));
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException)
        {
            Log.Write($"Couldn't save the default microphone: {ex.Message}");
        }
    }

    private static Saved? Load()
    {
        if (Input.NativeInput.DryRun) return null;
        try
        {
            return File.Exists(FilePath) ? JsonSerializer.Deserialize<Saved>(File.ReadAllText(FilePath)) : null;
        }
        catch (Exception ex) when (ex is IOException or JsonException or UnauthorizedAccessException)
        {
            return null;
        }
    }

    private static void Forget()
    {
        if (Input.NativeInput.DryRun) return;
        try { File.Delete(FilePath); } catch (Exception ex) when (ex is IOException or UnauthorizedAccessException) { }
    }
}
