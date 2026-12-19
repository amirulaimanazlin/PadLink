using System.Diagnostics;
using System.Drawing.Imaging;
using System.Runtime.InteropServices;
using System.Text;

namespace PadLink.Pc.Media;

/// <summary>The window the user is working in, for the phone's top bar.</summary>
internal static class ActiveWindow
{
    private static readonly Dictionary<string, string> IconCache = new(StringComparer.OrdinalIgnoreCase);

    /// <summary>Title, app name and the app's icon (32 px PNG, Base64; "" if unknown).</summary>
    public static (string Title, string App, string IconPng) Get()
    {
        IntPtr hwnd = GetForegroundWindow();
        if (hwnd == IntPtr.Zero) return ("", "", "");

        var sb = new StringBuilder(512);
        GetWindowText(hwnd, sb, sb.Capacity);
        string title = sb.ToString();

        GetWindowThreadProcessId(hwnd, out uint pid);
        var (app, path) = AppFor(pid);
        string icon = path is null ? "" : IconFor(path);
        if (title.Length == 0) title = app;
        return (title.Length > 200 ? title[..200] : title, app, icon);
    }

    /// <summary>The app's friendly name ("Google Chrome") and exe path, for process <paramref name="pid"/>.</summary>
    internal static (string App, string? Path) AppFor(uint pid)
    {
        string app = "";
        string? path = null;
        try
        {
            using var process = Process.GetProcessById((int)pid);
            app = process.ProcessName;
            path = ProcessPath(pid);
            if (path is not null)
            {
                try
                {
                    var info = FileVersionInfo.GetVersionInfo(path);
                    if (!string.IsNullOrWhiteSpace(info.FileDescription)) app = info.FileDescription!;
                }
                catch (Exception) { }
            }
        }
        catch (Exception)
        {
            // The process exited, or belongs to another user / is elevated: name unknown.
        }
        return (app, path);
    }

    /// <summary>The exe's icon as a 32 px PNG, Base64 ("" if none). Cached.</summary>
    internal static string IconFor(string exePath)
    {
        lock (IconCache)
        {
            if (IconCache.TryGetValue(exePath, out var cached)) return cached;
            string result = "";
            try
            {
                using var ico = Icon.ExtractAssociatedIcon(exePath);
                if (ico is not null)
                {
                    using var bmp = new Bitmap(32, 32);
                    using (var g = Graphics.FromImage(bmp))
                    {
                        g.InterpolationMode = System.Drawing.Drawing2D.InterpolationMode.HighQualityBicubic;
                        g.DrawIcon(ico, new Rectangle(0, 0, 32, 32));
                    }
                    using var ms = new MemoryStream();
                    bmp.Save(ms, ImageFormat.Png);
                    result = Convert.ToBase64String(ms.ToArray());
                }
            }
            catch (Exception) { }
            if (IconCache.Count > 100) IconCache.Clear();
            IconCache[exePath] = result;
            return result;
        }
    }

    private static string? ProcessPath(uint pid)
    {
        IntPtr h = OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, false, pid);
        if (h == IntPtr.Zero) return null;
        try
        {
            var sb = new StringBuilder(1024);
            int size = sb.Capacity;
            return QueryFullProcessImageName(h, 0, sb, ref size) ? sb.ToString() : null;
        }
        finally
        {
            CloseHandle(h);
        }
    }

    private const uint PROCESS_QUERY_LIMITED_INFORMATION = 0x1000;

    [DllImport("user32.dll")] private static extern IntPtr GetForegroundWindow();
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] private static extern int GetWindowText(IntPtr h, StringBuilder s, int n);
    [DllImport("user32.dll")] private static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
    [DllImport("kernel32.dll")] private static extern IntPtr OpenProcess(uint access, bool inherit, uint pid);
    [DllImport("kernel32.dll")] private static extern bool CloseHandle(IntPtr h);
    [DllImport("kernel32.dll", CharSet = CharSet.Unicode)]
    private static extern bool QueryFullProcessImageName(IntPtr h, int flags, StringBuilder name, ref int size);
}
