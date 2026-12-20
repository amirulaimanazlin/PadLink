using System.Drawing;
using System.Drawing.Imaging;
using System.Text.Json;
using PadLink.Pc.Net;

namespace PadLink.Pc.Apps;

/// <summary>
/// The phone's Screen tab: a still picture of one of this PC's screens, taken when the phone asks.
/// See docs/PROTOCOL.md, "Screen snapshots". Paired phones only (not browsers), only while
/// "Let phones see the screen" is on in the tray menu, and the PC says so when one looks.
/// </summary>
internal sealed class ScreenPeek
{
    /// <summary>Base64 characters per <c>screen_shot</c> part, well inside a 64 KiB frame.</summary>
    private const int PartChars = 48_000;
    private const int MaxSide = 1600;
    private static readonly TimeSpan NoticeEvery = TimeSpan.FromMinutes(5);

    private readonly AppSettings _settings;
    private readonly Action<string> _notice;
    private readonly object _busy = new();
    private DateTime _lastNotice = DateTime.MinValue;

    public ScreenPeek(ControlServer server, AppSettings settings, Action<string> notice)
    {
        _settings = settings;
        _notice = notice;
        server.MessageReceived += (phone, message) =>
        {
            if (Json.Type(message) != "screen_peek") return;
            int monitor = message.TryGetProperty("monitor", out var m) && m.ValueKind == JsonValueKind.Number && m.TryGetInt32(out var i) ? i : -1;
            _ = Task.Run(() => ReplyAsync(phone, monitor));
        };
    }

    private async Task ReplyAsync(ConnectedPhone phone, int monitor)
    {
        try
        {
            if (phone.IsBrowser)
            {
                await phone.SendAsync(new { type = "screen_denied", message = "The screen can only be seen from the PadLink app." });
                return;
            }
            if (!_settings.AllowScreenPeek)
            {
                await phone.SendAsync(new { type = "screen_denied", message = "Turned off on the PC: tick \"Let phones see the screen\" in PadLink's tray menu." });
                return;
            }

            byte[] jpeg;
            int width, height, index, count;
            lock (_busy) (jpeg, width, height, index, count) = Capture(monitor);
            Log.Write($"Screen {index + 1} of {count} sent to '{phone.Name}' ({width}x{height}, {jpeg.Length / 1024} KB)");
            if (DateTime.UtcNow - _lastNotice > NoticeEvery)
            {
                _lastNotice = DateTime.UtcNow;
                _notice($"{phone.Name} is looking at your screen. You can turn this off in PadLink's tray menu.");
            }

            string data = Convert.ToBase64String(jpeg);
            int parts = (data.Length + PartChars - 1) / PartChars;
            string id = Guid.NewGuid().ToString("N")[..12];
            for (int p = 0; p < parts; p++)
            {
                await phone.SendAsync(new
                {
                    type = "screen_shot", id, part = p, parts, width, height, monitor = index, monitors = count,
                    data = data.Substring(p * PartChars, Math.Min(PartChars, data.Length - p * PartChars)),
                });
            }
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            Log.Write($"Screen snapshot failed: {ex.Message}");
            try { await phone.SendAsync(new { type = "screen_denied", message = "Couldn't take a picture of the screen (is the PC locked?)." }); }
            catch (Exception ex2) when (ex2 is not OutOfMemoryException) { /* session ending */ }
        }
    }

    /// <summary>Screen <paramref name="monitor"/> (−1: the one with the mouse), as a JPEG at most 1600 px wide or tall.</summary>
    private static (byte[] Jpeg, int Width, int Height, int Index, int Count) Capture(int monitor)
    {
        var screens = Screen.AllScreens;
        int index = monitor >= 0 && monitor < screens.Length ? monitor : Array.IndexOf(screens, Screen.FromPoint(Cursor.Position));
        if (index < 0) index = 0;
        var bounds = screens[index].Bounds;

        using var full = new Bitmap(bounds.Width, bounds.Height, PixelFormat.Format24bppRgb);
        using (var g = Graphics.FromImage(full)) g.CopyFromScreen(bounds.Location, Point.Empty, bounds.Size);

        double scale = Math.Min(1.0, (double)MaxSide / Math.Max(bounds.Width, bounds.Height));
        int w = Math.Max(1, (int)(bounds.Width * scale)), h = Math.Max(1, (int)(bounds.Height * scale));
        using var small = new Bitmap(w, h, PixelFormat.Format24bppRgb);
        using (var g = Graphics.FromImage(small))
        {
            g.InterpolationMode = System.Drawing.Drawing2D.InterpolationMode.HighQualityBicubic;
            g.DrawImage(full, 0, 0, w, h);
        }

        var codec = ImageCodecInfo.GetImageEncoders().First(c => c.FormatID == ImageFormat.Jpeg.Guid);
        using var options = new EncoderParameters(1);
        options.Param[0] = new EncoderParameter(System.Drawing.Imaging.Encoder.Quality, 72L);
        using var stream = new MemoryStream();
        small.Save(stream, codec, options);
        return (stream.ToArray(), w, h, index, screens.Length);
    }
}
