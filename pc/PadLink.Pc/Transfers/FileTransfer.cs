using System.Collections.Concurrent;
using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text.Json;
using PadLink.Pc.Input;
using PadLink.Pc.Net;

namespace PadLink.Pc.Transfers;

/// <summary>
/// Files and links between the phone and this PC. See docs/PROTOCOL.md, "Sending files and links".
///
/// Phone → PC: files land in Downloads; a link opens in the browser; other text goes on the clipboard.
/// PC → phone: <see cref="SendFilesAsync"/> (tray menu, Explorer's "Send to" menu).
/// Both ways use the same messages: <c>file_start</c>, <c>file_part</c> (in order), <c>file_end</c>.
/// </summary>
internal sealed class FileTransfer
{
    /// <summary>Raw bytes per <c>file_part</c>: 48 000 Base64 characters, well inside a 64 KiB frame.</summary>
    public const int PartBytes = 36_000;
    public const long MaxBytes = 4L * 1024 * 1024 * 1024;

    private readonly ControlServer _server;
    private readonly Action<Action> _onUi;
    private readonly Action<string, string?> _notify; // message, file to show in Explorer when clicked
    private readonly ConcurrentDictionary<string, Incoming> _incoming = new();
    private readonly SemaphoreSlim _sending = new(1, 1);

    private sealed class Incoming
    {
        public required FileStream Stream;
        public required string TempPath;
        public required string FinalPath;
        public required long Size;
        public required string PhoneName;
        public long Written;
        public int NextIndex;
    }

    public FileTransfer(ControlServer server, Action<Action> onUi, Action<string, string?> notify)
    {
        _server = server;
        _onUi = onUi;
        _notify = notify;
        server.MessageReceived += OnMessage;
        server.PhoneDisconnected += phone =>
        {
            foreach (var key in _incoming.Keys.Where(k => k.StartsWith(phone.Id + "/", StringComparison.Ordinal)))
                Abort(key);
        };
    }

    // ------------------------------------------------------------ phone → PC

    private void OnMessage(ConnectedPhone phone, JsonElement message)
    {
        switch (Json.Type(message))
        {
            case "share_text": ShareText(phone, message); break;
            case "file_start": Start(phone, message); break;
            case "file_part": Part(phone, message); break;
            case "file_end": End(phone, message); break;
            case "file_cancel": Abort(Key(phone, message)); break;
        }
    }

    private static string Key(ConnectedPhone phone, JsonElement m) => $"{phone.Id}/{Json.Str(m, "id", 40)}";

    private void ShareText(ConnectedPhone phone, JsonElement m)
    {
        var text = (m.TryGetProperty("text", out var t) ? t.GetString() : null)?.Trim() ?? "";
        if (text.Length == 0 || text.Length > 100_000) return;

        // One web address and nothing else: open it. Anything else goes on the clipboard.
        if (!text.Any(char.IsWhiteSpace) && Uri.TryCreate(text, UriKind.Absolute, out var uri)
            && (uri.Scheme == Uri.UriSchemeHttp || uri.Scheme == Uri.UriSchemeHttps))
        {
            Log.Write($"Opening a link from '{phone.Name}'");
            if (NativeInput.DryRun) Log.Write($"[dry-run] open {uri.Host}");
            else
            {
                try { Process.Start(new ProcessStartInfo(uri.AbsoluteUri) { UseShellExecute = true })?.Dispose(); }
                catch (Exception ex) when (ex is not OutOfMemoryException) { Log.Write($"Couldn't open the link: {ex.Message}"); }
            }
            Reply(phone, new { type = "share_done", action = "opened" });
            return;
        }

        Log.Write($"Text from '{phone.Name}' ({text.Length} chars) put on the clipboard");
        if (NativeInput.DryRun) Log.Write("[dry-run] clipboard not changed");
        else _onUi(() =>
        {
            try { System.Windows.Forms.Clipboard.SetText(text); }
            catch (Exception ex) when (ex is not OutOfMemoryException) { Log.Write($"Clipboard busy: {ex.Message}"); }
        });
        _notify($"Text from {phone.Name} is on the clipboard: paste it with Ctrl+V.", null);
        Reply(phone, new { type = "share_done", action = "copied" });
    }

    private void Start(ConnectedPhone phone, JsonElement m)
    {
        string key = Key(phone, m);
        string id = Json.Str(m, "id", 40);
        long size = m.TryGetProperty("size", out var s) && s.TryGetInt64(out var v) ? v : -1;
        if (id.Length == 0) return;
        if (size < 0 || size > MaxBytes)
        {
            Reply(phone, new { type = "file_failed", id, message = "That file is too big (4 GB at most)." });
            return;
        }
        Abort(key);
        try
        {
            string folder = DownloadsFolder();
            Directory.CreateDirectory(folder);
            string final = UniquePath(folder, SafeName(Json.Str(m, "name", 300)));
            string temp = final + ".padlink-part";
            var stream = new FileStream(temp, FileMode.Create, FileAccess.Write, FileShare.None, 1 << 16);
            _incoming[key] = new Incoming { Stream = stream, TempPath = temp, FinalPath = final, Size = size, PhoneName = phone.Name };
            Log.Write($"Receiving a file from '{phone.Name}' ({size} bytes)");
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            Log.Write($"Couldn't start saving a file: {ex.Message}");
            Reply(phone, new { type = "file_failed", id, message = "The PC couldn't save the file in Downloads." });
        }
    }

    private void Part(ConnectedPhone phone, JsonElement m)
    {
        string key = Key(phone, m);
        if (!_incoming.TryGetValue(key, out var f)) return;
        int index = m.TryGetProperty("index", out var i) && i.TryGetInt32(out var n) ? n : -1;
        try
        {
            if (index != f.NextIndex) throw new InvalidDataException("parts out of order");
            var bytes = Convert.FromBase64String(m.GetProperty("data").GetString() ?? "");
            if (bytes.Length > PartBytes || f.Written + bytes.Length > f.Size) throw new InvalidDataException("more data than announced");
            f.Stream.Write(bytes);
            f.Written += bytes.Length;
            f.NextIndex++;
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            Log.Write($"File from '{phone.Name}' failed: {ex.Message}");
            Abort(key);
            Reply(phone, new { type = "file_failed", id = Json.Str(m, "id", 40), message = "The file didn't arrive in one piece. Try again." });
        }
    }

    private void End(ConnectedPhone phone, JsonElement m)
    {
        string key = Key(phone, m);
        string id = Json.Str(m, "id", 40);
        if (!_incoming.TryRemove(key, out var f)) return;
        try
        {
            f.Stream.Dispose();
            if (f.Written != f.Size) throw new InvalidDataException($"got {f.Written} of {f.Size} bytes");
            File.Move(f.TempPath, f.FinalPath);
            Log.Write($"Saved a file from '{phone.Name}'");
            string name = Path.GetFileName(f.FinalPath);
            _notify($"{name} from {phone.Name} is in Downloads. Click to show it.", f.FinalPath);
            Reply(phone, new { type = "file_saved", id, name });
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            Log.Write($"File from '{phone.Name}' failed at the end: {ex.Message}");
            TryDelete(f.TempPath);
            Reply(phone, new { type = "file_failed", id, message = "The file didn't arrive in one piece. Try again." });
        }
    }

    private void Abort(string key)
    {
        if (!_incoming.TryRemove(key, out var f)) return;
        try { f.Stream.Dispose(); } catch (IOException) { }
        TryDelete(f.TempPath);
    }

    // ------------------------------------------------------------ PC → phone

    /// <summary>Sends the files to every connected phone (not the web version), one after another.</summary>
    public async Task SendFilesAsync(IReadOnlyList<string> paths)
    {
        var phones = _server.Connected.Where(p => !p.IsBrowser).ToList();
        if (phones.Count == 0)
        {
            _notify("No phone is connected. Open PadLink on your phone first.", null);
            return;
        }
        var files = paths.Where(File.Exists).ToList();
        if (files.Count < paths.Count) _notify("Folders can't be sent; only the files were.", null);
        if (files.Count == 0) return;

        await _sending.WaitAsync();
        try
        {
            foreach (var phone in phones)
            {
                int sent = 0;
                foreach (var path in files)
                {
                    if (await SendOneAsync(phone, path)) sent++;
                    else break; // the phone went away
                }
                if (sent > 0)
                    _notify(sent == 1 ? $"Sent {Path.GetFileName(files[0])} to {phone.Name}." : $"Sent {sent} files to {phone.Name}.", null);
            }
        }
        finally
        {
            _sending.Release();
        }
    }

    /// <summary>Sends one file; false if the phone went away (stop sending it more).</summary>
    private static async Task<bool> SendOneAsync(ConnectedPhone phone, string path)
    {
        FileStream stream;
        try
        {
            stream = new FileStream(path, FileMode.Open, FileAccess.Read, FileShare.ReadWrite, 1 << 16, useAsync: true);
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException)
        {
            Log.Write($"Couldn't open a file to send: {ex.Message}");
            return true;
        }
        string id = Guid.NewGuid().ToString("N");
        using (stream)
        {
            if (stream.Length > MaxBytes)
            {
                Log.Write("Not sending a file over 4 GB");
                return true;
            }
            try
            {
                await phone.SendAsync(new { type = "file_start", id, name = Path.GetFileName(path), size = stream.Length });
                var buffer = new byte[PartBytes];
                int index = 0, read;
                while ((read = await stream.ReadAsync(buffer)) > 0)
                    await phone.SendAsync(new { type = "file_part", id, index = index++, data = Convert.ToBase64String(buffer, 0, read) });
                await phone.SendAsync(new { type = "file_end", id });
                Log.Write($"Sent a file to '{phone.Name}' ({stream.Length} bytes)");
                return true;
            }
            catch (Exception ex) when (ex is not OutOfMemoryException)
            {
                Log.Write($"Sending a file to '{phone.Name}' stopped: {ex.Message}");
                try { await phone.SendAsync(new { type = "file_cancel", id }); } catch (Exception) { }
                return false;
            }
        }
    }

    // ------------------------------------------------------------ helpers

    private static void Reply(ConnectedPhone phone, object message) =>
        _ = Task.Run(async () =>
        {
            try { await phone.SendAsync(message); }
            catch (Exception ex) when (ex is not OutOfMemoryException) { /* session ending */ }
        });

    private static void TryDelete(string path)
    {
        try { File.Delete(path); } catch (Exception ex) when (ex is IOException or UnauthorizedAccessException) { }
    }

    /// <summary>A file name that's safe to create here: no folders, no characters Windows refuses.</summary>
    internal static string SafeName(string name)
    {
        name = Path.GetFileName(name.Replace('\\', '/').Split('/').Last());
        var invalid = Path.GetInvalidFileNameChars();
        name = new string(name.Select(c => invalid.Contains(c) || char.IsControl(c) ? '_' : c).ToArray()).Trim().TrimEnd('.');
        if (name.Length == 0) name = "file";
        string stem = Path.GetFileNameWithoutExtension(name), ext = Path.GetExtension(name);
        if (ext.Length > 20) { ext = ""; stem = name; }
        if (stem.Length > 120) stem = stem[..120];
        string[] reserved = ["CON", "PRN", "AUX", "NUL", "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
            "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9"];
        if (reserved.Contains(stem.ToUpperInvariant())) stem = "_" + stem;
        if (ext.EndsWith(".padlink-part", StringComparison.OrdinalIgnoreCase)) ext = ".bin";
        return stem + ext;
    }

    private static string UniquePath(string folder, string name)
    {
        string path = Path.Combine(folder, name);
        string stem = Path.GetFileNameWithoutExtension(name), ext = Path.GetExtension(name);
        for (int n = 2; File.Exists(path) || File.Exists(path + ".padlink-part"); n++)
            path = Path.Combine(folder, $"{stem} ({n}){ext}");
        return path;
    }

    private static string DownloadsFolder()
    {
        // Test copies never write into the real Downloads folder.
        if (NativeInput.DryRun) return Path.Combine(Path.GetTempPath(), "PadLink-test-downloads");
        var downloads = new Guid("374DE290-123F-4565-9164-39C4925E467B");
        if (SHGetKnownFolderPath(downloads, 0, IntPtr.Zero, out var p) == 0)
        {
            try { return Marshal.PtrToStringUni(p)!; }
            finally { Marshal.FreeCoTaskMem(p); }
        }
        return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), "Downloads");
    }

    [DllImport("shell32.dll")]
    private static extern int SHGetKnownFolderPath([MarshalAs(UnmanagedType.LPStruct)] Guid id, uint flags, IntPtr token, out IntPtr path);
}
