using System.Drawing.Imaging;
using System.Text.Json;
using PadLink.Pc.Input;
using PadLink.Pc.Net;

namespace PadLink.Pc.Clipboard;

/// <summary>
/// Clipboard sync with the phone, only when the phone asks: <c>clip_get</c> sends the PC's
/// clipboard (text or picture); <c>clip_part</c>s from the phone are put on the PC's clipboard,
/// optionally followed by Ctrl+V. See docs/PROTOCOL.md, "Step 8".
/// </summary>
internal sealed class ClipboardHandler
{
    // 8000 chars stay under the 64 KiB frame even if every one is JSON-escaped as \uXXXX.
    private const int TextPart = 8_000, ImagePart = 40_000;
    private const int MaxText = 1_000_000, MaxImageB64 = 20_000_000;

    private readonly Action<Action> _onUi; // the clipboard needs the UI (STA) thread
    private readonly Dictionary<string, ClipAssembler> _incoming = new();

    public ClipboardHandler(ControlServer server, Action<Action> onUi)
    {
        _onUi = onUi;
        server.MessageReceived += OnMessage;
        server.PhoneDisconnected += phone => { lock (_incoming) _incoming.Remove(phone.Id); };
    }

    private void OnMessage(ConnectedPhone phone, JsonElement message)
    {
        switch (Json.Type(message))
        {
            case "clip_get":
                _onUi(() => _ = SendClipboardAsync(phone, ReadClipboard()));
                break;
            case "clip_part":
                ClipAssembler assembler;
                lock (_incoming)
                {
                    if (!_incoming.TryGetValue(phone.Id, out assembler!)) _incoming[phone.Id] = assembler = new();
                }
                if (assembler.Add(message) is { } clip)
                {
                    bool paste = message.TryGetProperty("paste", out var p) && p.ValueKind == JsonValueKind.True;
                    _onUi(() => Save(phone, clip, paste));
                }
                break;
        }
    }

    /// <summary>Text, PNG bytes, or null. UI thread.</summary>
    private static object? ReadClipboard()
    {
        if (NativeInput.DryRun) return "[dry-run] PC clipboard text"; // tests never read the real clipboard
        try
        {
            if (System.Windows.Forms.Clipboard.ContainsText())
            {
                var text = System.Windows.Forms.Clipboard.GetText();
                return text.Length > MaxText ? text[..MaxText] : text;
            }
            if (System.Windows.Forms.Clipboard.ContainsImage() && System.Windows.Forms.Clipboard.GetImage() is { } image)
            {
                using (image)
                using (var ms = new MemoryStream())
                {
                    image.Save(ms, ImageFormat.Png);
                    return ms.Length * 4 / 3 > MaxImageB64 ? null : ms.ToArray();
                }
            }
        }
        catch (Exception ex)
        {
            Log.Write($"Reading the clipboard failed: {ex.Message}"); // e.g. another app has it open
        }
        return null;
    }

    private static async Task SendClipboardAsync(ConnectedPhone phone, object? content)
    {
        try
        {
            if (content is null)
            {
                await phone.SendAsync(new { type = "clip_empty" });
                return;
            }
            var (kind, data, size) = content is string s ? ("text", s, TextPart) : ("image", Convert.ToBase64String((byte[])content), ImagePart);
            int count = Math.Max(1, (data.Length + size - 1) / size);
            long id = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
            for (int i = 0; i < count; i++)
            {
                var chunk = data.Substring(i * size, Math.Min(size, data.Length - i * size));
                await phone.SendAsync(new { type = "clip_part", id, kind, index = i, count, data = chunk, paste = false });
            }
            Log.Write($"Sent the clipboard ({kind}, {data.Length} chars) to '{phone.Name}'");
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            // The session is ending; its own loop reports that.
        }
    }

    /// <summary>Puts the phone's clip on the PC's clipboard. UI thread.</summary>
    private static void Save(ConnectedPhone phone, Clip clip, bool paste)
    {
        if (NativeInput.DryRun)
        {
            Log.Write(clip.Text is { } t
                ? $"[dry-run] clipboard text from '{phone.Name}': {(t.Length > 60 ? t[..60] + "…" : t)}{(paste ? " + Ctrl+V" : "")}"
                : $"[dry-run] clipboard picture from '{phone.Name}': {clip.Png!.Length} bytes{(paste ? " + Ctrl+V" : "")}");
        }
        else
        {
            try
            {
                if (clip.Text is { } text) System.Windows.Forms.Clipboard.SetText(text);
                else
                {
                    using var ms = new MemoryStream(clip.Png!);
                    using var image = Image.FromStream(ms);
                    System.Windows.Forms.Clipboard.SetImage(image);
                }
            }
            catch (Exception ex)
            {
                Log.Write($"Setting the clipboard failed: {ex.Message}");
                return;
            }
            Log.Write(clip.Text is null ? $"Picture from '{phone.Name}' is on the clipboard ({clip.Png!.Length / 1024} KB)" : $"Text from '{phone.Name}' is on the clipboard");
            if (paste)
            {
                NativeInput.Keys([
                    NativeInput.VirtualKey(0x11, false), NativeInput.VirtualKey(0x56, false),
                    NativeInput.VirtualKey(0x56, true), NativeInput.VirtualKey(0x11, true),
                ]);
            }
        }
        _ = phone.SendAsync(new { type = "clip_saved", kind = clip.Text is null ? "image" : "text" });
    }

    internal sealed record Clip(string? Text, byte[]? Png);

    /// <summary>Collects one phone's clip_part messages. Thread-safe.</summary>
    internal sealed class ClipAssembler
    {
        private long _id = long.MinValue;
        private string _kind = "";
        private string?[] _parts = [];
        private int _received;
        private long _chars;

        public Clip? Add(JsonElement m)
        {
            if (!m.TryGetProperty("id", out var idEl) || !idEl.TryGetInt64(out long id)) return null;
            if (!m.TryGetProperty("index", out var ie) || !ie.TryGetInt32(out int index)) return null;
            if (!m.TryGetProperty("count", out var ce) || !ce.TryGetInt32(out int count)) return null;
            var kind = m.TryGetProperty("kind", out var k) ? k.GetString() : null;
            var data = m.TryGetProperty("data", out var d) ? d.GetString() ?? "" : "";
            if (kind is not ("text" or "image")) return null;
            int max = kind == "text" ? MaxText : MaxImageB64;
            if (count < 1 || count > max / 1000 + 1 || index < 0 || index >= count) return null;

            lock (this)
            {
                if (id != _id || count != _parts.Length || kind != _kind)
                {
                    (_id, _kind, _parts, _received, _chars) = (id, kind, new string?[count], 0, 0);
                }
                if (_parts[index] is null)
                {
                    _chars += data.Length;
                    if (_chars > max)
                    {
                        (_id, _parts, _received, _chars) = (long.MinValue, [], 0, 0);
                        return null;
                    }
                    _parts[index] = data;
                    _received++;
                }
                if (_received < _parts.Length) return null;
                var joined = string.Concat(_parts);
                (_id, _parts, _received, _chars) = (long.MinValue, [], 0, 0);
                if (kind == "text") return new Clip(joined, null);
                try { return new Clip(null, Convert.FromBase64String(joined)); }
                catch (FormatException) { return null; }
            }
        }
    }
}
