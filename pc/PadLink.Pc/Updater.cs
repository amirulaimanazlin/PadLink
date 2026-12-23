using System.Diagnostics;
using System.Net.Http.Headers;
using System.Reflection;
using System.Security.Cryptography;
using System.Text.Json;

namespace PadLink.Pc;

/// <summary>
/// Keeps the installed PadLink up to date from the GitHub releases: checks at startup and every
/// 30 minutes, downloads a newer PadLink.exe, checks its SHA-256 against the one GitHub reports,
/// swaps it in and restarts. While a phone is connected it waits until nobody has used the PC (or the phone's
/// mouse and keyboard) for 2 minutes, so nobody is cut off mid-use; the phone reconnects by itself.
/// Only the installed, published copy updates itself (not "dotnet run" or dev copies).
/// </summary>
internal sealed class Updater : IDisposable
{
    public const string Repo = "amirulaimanazlin/PadLink";
    private const string AssetName = "PadLink.exe";
    private static readonly TimeSpan CheckEvery = TimeSpan.FromMinutes(30);
    private static readonly TimeSpan RetryWhileBusy = TimeSpan.FromMinutes(2);
    private static readonly TimeSpan IdleEnough = TimeSpan.FromMinutes(2);

    /// <summary>Set by Program: false for development copies.</summary>
    public static bool Enabled { get; set; } = true;

    public static Version Current { get; } =
        Assembly.GetExecutingAssembly().GetName().Version is { } v ? new Version(v.Major, v.Minor, Math.Max(0, v.Build)) : new Version(0, 0, 0);

    private readonly Func<bool> _isBusy;   // true while a phone is connected
    private readonly Func<bool> _timerRunning; // a shutdown timer runs: restarting would lose it
    private readonly Action _exit;         // exits the tray app (called on the UI thread)
    private readonly Action<Action> _onUi;
    private readonly System.Threading.Timer _timer;
    private int _checking;

    /// <summary>Raised (on a worker thread) with a short status for the tray menu.</summary>
    public event Action<string>? Status;

    public Updater(Func<bool> isBusy, Func<bool> timerRunning, Action exit, Action<Action> onUi)
    {
        _isBusy = isBusy;
        _timerRunning = timerRunning;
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

    private sealed record Latest(Version Version, string? Url, long Size, string? Sha256);

    /// <summary>
    /// The latest release. GitHub's API allows 60 unsigned-in calls an hour per home connection, shared
    /// by every PadLink (and browser) on it; when that runs out, read the version from the releases
    /// page instead and the checksum from the release's SHA256SUMS.txt (neither counts).
    /// </summary>
    private static async Task<Latest?> FindLatestAsync(HttpClient http)
    {
        try
        {
            using var doc = JsonDocument.Parse(await http.GetStringAsync($"https://api.github.com/repos/{Repo}/releases/latest"));
            var root = doc.RootElement;
            if (!TryParseTag(root.GetProperty("tag_name").GetString() ?? "", out var version)) return null;
            foreach (var a in root.GetProperty("assets").EnumerateArray())
            {
                if (!string.Equals(a.GetProperty("name").GetString(), AssetName, StringComparison.OrdinalIgnoreCase)) continue;
                string? sha = a.TryGetProperty("digest", out var d) && d.GetString() is { } s && s.StartsWith("sha256:") ? s["sha256:".Length..] : null;
                return new Latest(version, a.GetProperty("browser_download_url").GetString(), a.GetProperty("size").GetInt64(), sha);
            }
            return new Latest(version, null, -1, null);
        }
        catch (HttpRequestException ex) when (ex.StatusCode is System.Net.HttpStatusCode.Forbidden or System.Net.HttpStatusCode.TooManyRequests)
        {
            Log.Write("GitHub's API limit is used up for now; checking the releases page instead");
        }

        using var noRedirect = new HttpClient(new HttpClientHandler { AllowAutoRedirect = false }) { Timeout = TimeSpan.FromSeconds(30) };
        noRedirect.DefaultRequestHeaders.UserAgent.Add(new ProductInfoHeaderValue("PadLink-updater", Current.ToString()));
        using var page = await noRedirect.GetAsync($"https://github.com/{Repo}/releases/latest");
        var location = page.Headers.Location?.ToString() ?? "";
        int at = location.LastIndexOf("/tag/", StringComparison.Ordinal);
        if (at < 0) throw new InvalidDataException("no latest release");
        string tag = location[(at + 5)..];
        if (!System.Text.RegularExpressions.Regex.IsMatch(tag, @"^v?\d+(\.\d+){1,3}$") || !TryParseTag(tag, out var latest)) throw new InvalidDataException("odd release tag");
        if (latest <= Current) return new Latest(latest, null, -1, null);
        string sums = await http.GetStringAsync($"https://github.com/{Repo}/releases/download/{tag}/SHA256SUMS.txt");
        string? hash = sums.Split('\n').Select(l => l.Trim().Split(' ', StringSplitOptions.RemoveEmptyEntries))
            .FirstOrDefault(p => p.Length == 2 && p[1].TrimStart('*').Equals(AssetName, StringComparison.OrdinalIgnoreCase))?[0];
        // Never install without a checksum to check it against.
        if (hash is null || hash.Length != 64) return new Latest(latest, null, -1, null);
        return new Latest(latest, $"https://github.com/{Repo}/releases/download/{tag}/{AssetName}", -1, hash);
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

            var found = await FindLatestAsync(http);
            if (found is null || found.Version <= Current)
            {
                Status?.Invoke($"Up to date ({Current})");
                return;
            }
            var latest = found.Version;
            if (found.Url is null)
            {
                Status?.Invoke($"Version {latest} has no PC download yet");
                return;
            }
            if (_timerRunning())
            {
                Status?.Invoke($"Update {latest} will install after the shutdown timer");
                return;
            }
            if (_isBusy() && !manual && IdleFor() < IdleEnough)
            {
                Log.Write($"Update {latest} available; waiting until the PC is idle");
                Status?.Invoke($"Update {latest} will install when the PC is idle for 2 minutes");
                _timer.Change(RetryWhileBusy, CheckEvery);
                return;
            }

            Status?.Invoke($"Downloading {latest}…");
            Log.Write($"Downloading update {latest}");
            var exe = Environment.ProcessPath!;
            var newPath = exe + ".new";
            var bytes = await http.GetByteArrayAsync(found.Url);
            if (found.Size > 0 && found.Size != bytes.Length)
                throw new InvalidDataException("download size doesn't match");
            // GitHub reports each asset's SHA-256; refuse anything that doesn't match.
            if (found.Sha256 is { } expected
                && !Convert.ToHexString(SHA256.HashData(bytes)).Equals(expected, StringComparison.OrdinalIgnoreCase))
                throw new InvalidDataException("download checksum doesn't match");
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

    /// <summary>How long since the last keyboard or mouse input (the phone's included).</summary>
    private static TimeSpan IdleFor()
    {
        var info = new LastInputInfo { Size = (uint)System.Runtime.InteropServices.Marshal.SizeOf<LastInputInfo>() };
        if (!GetLastInputInfo(ref info)) return TimeSpan.Zero;
        return TimeSpan.FromMilliseconds(unchecked((uint)Environment.TickCount - info.Time));
    }

    private struct LastInputInfo { public uint Size; public uint Time; }

    [System.Runtime.InteropServices.DllImport("user32.dll")]
    private static extern bool GetLastInputInfo(ref LastInputInfo info);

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
