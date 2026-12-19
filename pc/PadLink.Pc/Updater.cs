using System.Diagnostics;
using System.Net.Http.Headers;
using System.Reflection;
using System.Security.Cryptography;
using System.Text.Json;

namespace PadLink.Pc;

/// <summary>
/// Keeps the installed PadLink up to date from the GitHub releases: checks at startup and every
/// 6 hours, downloads a newer PadLink.exe, checks its SHA-256 against the one GitHub reports,
/// swaps it in and restarts. Waits while a phone is connected so nobody is cut off mid-use.
/// Only the installed, published copy updates itself (not "dotnet run" or dev copies).
/// </summary>
internal sealed class Updater : IDisposable
{
    public const string Repo = "amirulaimanazlin/PhoneMouse";
    private const string AssetName = "PadLink.exe";
    private static readonly TimeSpan CheckEvery = TimeSpan.FromHours(6);
    private static readonly TimeSpan RetryWhileBusy = TimeSpan.FromMinutes(30);

    /// <summary>Set by Program: false for development copies.</summary>
    public static bool Enabled { get; set; } = true;

    public static Version Current { get; } =
        Assembly.GetExecutingAssembly().GetName().Version is { } v ? new Version(v.Major, v.Minor, Math.Max(0, v.Build)) : new Version(0, 0, 0);

    private readonly Func<bool> _isBusy;   // true while a phone is connected
    private readonly Action _exit;         // exits the tray app (called on the UI thread)
    private readonly Action<Action> _onUi;
    private readonly System.Threading.Timer _timer;
    private int _checking;

    /// <summary>Raised (on a worker thread) with a short status for the tray menu.</summary>
    public event Action<string>? Status;

    public Updater(Func<bool> isBusy, Action exit, Action<Action> onUi)
    {
        _isBusy = isBusy;
        _exit = exit;
        _onUi = onUi;
        CleanUpOldCopy();
        _timer = new System.Threading.Timer(_ => _ = CheckAsync(manual: false), null,
            Enabled && CanUpdate ? TimeSpan.FromSeconds(20) : Timeout.InfiniteTimeSpan, CheckEvery);
    }

    public void Dispose() => _timer.Dispose();

    /// <summary>Running as a single published exe we can replace (not "dotnet run" / a build folder).</summary>
    private static bool CanUpdate
    {
        get
        {
            var path = Environment.ProcessPath ?? "";
            if (!path.EndsWith(AssetName, StringComparison.OrdinalIgnoreCase)) return false;
            var dir = Path.GetDirectoryName(path) ?? "";
            // A framework-dependent build folder has PadLink.dll next to the exe; the published one doesn't.
            return !File.Exists(Path.Combine(dir, "PadLink.dll"));
        }
    }

    public async Task CheckAsync(bool manual)
    {
        if (!Enabled || !CanUpdate)
        {
            if (manual) Status?.Invoke("Updates only work for the installed copy");
            return;
        }
        if (Interlocked.Exchange(ref _checking, 1) == 1) return;
        try
        {
            using var http = new HttpClient { Timeout = TimeSpan.FromMinutes(5) };
            http.DefaultRequestHeaders.UserAgent.Add(new ProductInfoHeaderValue("PadLink-updater", Current.ToString()));
            http.DefaultRequestHeaders.Accept.Add(new MediaTypeWithQualityHeaderValue("application/vnd.github+json"));

            using var doc = JsonDocument.Parse(await http.GetStringAsync($"https://api.github.com/repos/{Repo}/releases/latest"));
            var root = doc.RootElement;
            var tag = root.GetProperty("tag_name").GetString() ?? "";
            if (!TryParseTag(tag, out var latest) || latest <= Current)
            {
                Status?.Invoke($"Up to date ({Current})");
                return;
            }

            JsonElement? asset = null;
            foreach (var a in root.GetProperty("assets").EnumerateArray())
                if (string.Equals(a.GetProperty("name").GetString(), AssetName, StringComparison.OrdinalIgnoreCase)) asset = a;
            if (asset is not { } found)
            {
                Status?.Invoke($"Version {latest} has no PC download yet");
                return;
            }
            if (_isBusy() && !manual)
            {
                Log.Write($"Update {latest} available; waiting until no phone is connected");
                Status?.Invoke($"Update {latest} will install when no phone is connected");
                _timer.Change(RetryWhileBusy, CheckEvery);
                return;
            }

            Status?.Invoke($"Downloading {latest}…");
            Log.Write($"Downloading update {latest}");
            var exe = Environment.ProcessPath!;
            var newPath = exe + ".new";
            var bytes = await http.GetByteArrayAsync(found.GetProperty("browser_download_url").GetString());
            if (found.TryGetProperty("size", out var size) && size.GetInt64() != bytes.Length)
                throw new InvalidDataException("download size doesn't match");
            // GitHub reports each asset's SHA-256 ("sha256:…"); refuse anything that doesn't match.
            if (found.TryGetProperty("digest", out var digest) && digest.GetString() is { } d && d.StartsWith("sha256:"))
            {
                var actual = Convert.ToHexString(SHA256.HashData(bytes));
                if (!actual.Equals(d["sha256:".Length..], StringComparison.OrdinalIgnoreCase))
                    throw new InvalidDataException("download checksum doesn't match");
            }
            await File.WriteAllBytesAsync(newPath, bytes);

            // A running exe can be renamed (not overwritten): move it aside, put the new one in place.
            var oldPath = exe + ".old";
            if (File.Exists(oldPath)) File.Delete(oldPath);
            File.Move(exe, oldPath);
            try
            {
                File.Move(newPath, exe);
            }
            catch
            {
                File.Move(oldPath, exe); // put things back
                throw;
            }

            Log.Write($"Updated {Current} → {latest}; restarting");
            Process.Start(new ProcessStartInfo(exe, $"--wait-for {Environment.ProcessId}")
            {
                UseShellExecute = false,
                WorkingDirectory = Path.GetDirectoryName(exe)!,
            })?.Dispose();
            _onUi(_exit);
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            Log.Write($"Update check failed: {ex.Message}");
            Status?.Invoke(manual ? $"Couldn't check for updates: {ex.Message}" : $"Version {Current}");
        }
        finally
        {
            Volatile.Write(ref _checking, 0);
        }
    }

    /// <summary>"v1.2.0" or "1.2" → 1.2.0.</summary>
    internal static bool TryParseTag(string tag, out Version version)
    {
        version = new Version(0, 0, 0);
        var s = tag.Trim().TrimStart('v', 'V');
        int dash = s.IndexOfAny(['-', '+']);
        if (dash >= 0) s = s[..dash];
        if (!Version.TryParse(s, out var v)) return false;
        version = new Version(v.Major, v.Minor, Math.Max(0, v.Build));
        return true;
    }

    private static void CleanUpOldCopy()
    {
        try
        {
            var old = Environment.ProcessPath + ".old";
            if (File.Exists(old)) File.Delete(old);
        }
        catch (Exception)
        {
            // Still in use for a moment after an update; next start cleans it up.
        }
    }
}
