using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using PadLink.Pc.Input;
using PadLink.Pc.Media;
using PadLink.Pc.Net;

namespace PadLink.Pc.Apps;

/// <summary>
/// The phone's app switcher (the PC's open windows: switch to, minimise, close) and its browser
/// remote's "open this address". See docs/PROTOCOL.md, "Step 7".
/// </summary>
internal sealed class AppSwitcher
{
    private const int MaxWindows = 40;

    // Icons are sent once per app per connection (they'd make the window list too big otherwise).
    private readonly Dictionary<string, HashSet<string>> _iconsSent = new();

    public AppSwitcher(ControlServer server)
    {
        server.MessageReceived += OnMessage;
        server.PhoneDisconnected += phone => { lock (_iconsSent) _iconsSent.Remove(phone.Id); };
    }

    private void OnMessage(ConnectedPhone phone, JsonElement message)
    {
        switch (Json.Type(message))
        {
            case "windows_list":
                _ = SendListAsync(phone);
                break;
            case "window_action":
                if (message.TryGetProperty("id", out var idEl) && idEl.TryGetInt64(out long id) &&
                    message.TryGetProperty("action", out var a) && a.GetString() is { } action)
                {
                    Act(new IntPtr(id), action);
                    _ = SendListAsync(phone);
                }
                break;
            case "open_url":
                if (message.TryGetProperty("url", out var u) && u.GetString() is { } url) OpenUrl(url);
                break;
        }
    }

    private async Task SendListAsync(ConnectedPhone phone)
    {
        try
        {
            var windows = List();
            HashSet<string> sent;
            lock (_iconsSent)
            {
                if (!_iconsSent.TryGetValue(phone.Id, out sent!)) _iconsSent[phone.Id] = sent = new();
            }
            foreach (var w in windows)
            {
                if (w.Path is null) continue;
                var key = IconKey(w.Path);
                bool isNew;
                lock (sent) isNew = sent.Add(key);
                if (isNew) await phone.SendAsync(new { type = "app_icon", key, icon = ActiveWindow.IconFor(w.Path) });
            }
            await phone.SendAsync(new
            {
                type = "windows",
                items = windows.Select(w => new
                {
                    id = w.Handle.ToInt64(),
                    title = w.Title,
                    app = w.App,
                    icon = w.Path is null ? "" : IconKey(w.Path),
                    active = w.Active,
                    minimized = w.Minimized,
                }),
            });
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            // The session is ending; its own loop reports that.
        }
    }

    private static string IconKey(string exePath) =>
        Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(exePath.ToLowerInvariant())))[..12];

    private sealed record WindowInfo(IntPtr Handle, string Title, string App, string? Path, bool Active, bool Minimized);

    /// <summary>The windows Alt+Tab would show, front to back.</summary>
    private static List<WindowInfo> List()
    {
        var result = new List<WindowInfo>();
        IntPtr foreground = GetForegroundWindow();
        uint ownPid = (uint)Environment.ProcessId;
        EnumWindows((hwnd, _) =>
        {
            if (result.Count >= MaxWindows) return false;
            if (!IsSwitchable(hwnd)) return true;
            GetWindowThreadProcessId(hwnd, out uint pid);
            if (pid == ownPid) return true;
            var sb = new StringBuilder(512);
            GetWindowText(hwnd, sb, sb.Capacity);
            var title = sb.ToString();
            var (app, path) = ActiveWindow.AppFor(pid);
            result.Add(new WindowInfo(hwnd, title.Length > 200 ? title[..200] : title, app, path,
                hwnd == foreground, IsIconic(hwnd)));
            return true;
        }, IntPtr.Zero);
        return result;
    }

    private static bool IsSwitchable(IntPtr hwnd)
    {
        if (!IsWindowVisible(hwnd) || GetWindow(hwnd, GW_OWNER) != IntPtr.Zero) return false;
        if (GetWindowTextLength(hwnd) == 0) return false;
        long exStyle = GetWindowLongPtr(hwnd, GWL_EXSTYLE).ToInt64();
        if ((exStyle & WS_EX_TOOLWINDOW) != 0 && (exStyle & WS_EX_APPWINDOW) == 0) return false;
        // Cloaked = hidden by Windows (suspended Store apps, windows on other virtual desktops).
        return DwmGetWindowAttribute(hwnd, DWMWA_CLOAKED, out int cloaked, sizeof(int)) != 0 || cloaked == 0;
    }

    private static void Act(IntPtr hwnd, string action)
    {
        // Only act on a window the switcher would list (not any handle a phone makes up).
        if (!IsWindow(hwnd) || !IsSwitchable(hwnd)) return;
        GetWindowThreadProcessId(hwnd, out uint pid);
        if (pid == (uint)Environment.ProcessId) return;

        if (NativeInput.DryRun)
        {
            var sb = new StringBuilder(256);
            GetWindowText(hwnd, sb, sb.Capacity);
            Log.Write($"[dry-run] window {action}: {sb}");
            return;
        }
        switch (action)
        {
            case "focus":
                if (IsIconic(hwnd)) ShowWindow(hwnd, SW_RESTORE);
                // Windows only lets the app that had the latest input bring a window forward:
                // a zero-length mouse move from us counts, and moves nothing.
                NativeInput.Mouse(MOUSEEVENTF_MOVE);
                SetForegroundWindow(hwnd);
                break;
            case "minimize":
                ShowWindow(hwnd, SW_MINIMIZE);
                break;
            case "close":
                // Like clicking X: the app can still ask to save first.
                PostMessage(hwnd, WM_CLOSE, IntPtr.Zero, IntPtr.Zero);
                break;
        }
    }

    /// <summary>Opens a web address in the default browser. Only http(s), so a phone can't run programs.</summary>
    internal static bool IsAllowedUrl(string url, out Uri? uri)
    {
        uri = null;
        if (url.Length is 0 or > 2000) return false;
        if (!Uri.TryCreate(url, UriKind.Absolute, out var u)) return false;
        if (u.Scheme != Uri.UriSchemeHttp && u.Scheme != Uri.UriSchemeHttps) return false;
        uri = u;
        return true;
    }

    private static void OpenUrl(string url)
    {
        if (!IsAllowedUrl(url, out var uri))
        {
            Log.Write("open_url refused (not an http/https address)");
            return;
        }
        if (NativeInput.DryRun)
        {
            Log.Write($"[dry-run] open_url {uri!.AbsoluteUri}");
            return;
        }
        try
        {
            Process.Start(new ProcessStartInfo(uri!.AbsoluteUri) { UseShellExecute = true })?.Dispose();
        }
        catch (Exception ex)
        {
            Log.Write($"open_url failed: {ex.Message}");
        }
    }

    private const uint GW_OWNER = 4;
    private const int GWL_EXSTYLE = -20;
    private const long WS_EX_TOOLWINDOW = 0x80, WS_EX_APPWINDOW = 0x40000;
    private const int DWMWA_CLOAKED = 14;
    private const int SW_RESTORE = 9, SW_MINIMIZE = 6;
    private const uint WM_CLOSE = 0x0010;
    private const uint MOUSEEVENTF_MOVE = 0x0001;

    private delegate bool EnumWindowsProc(IntPtr hwnd, IntPtr lParam);

    [DllImport("user32.dll")] private static extern bool EnumWindows(EnumWindowsProc cb, IntPtr lParam);
    [DllImport("user32.dll")] private static extern bool IsWindow(IntPtr h);
    [DllImport("user32.dll")] private static extern bool IsWindowVisible(IntPtr h);
    [DllImport("user32.dll")] private static extern bool IsIconic(IntPtr h);
    [DllImport("user32.dll")] private static extern IntPtr GetWindow(IntPtr h, uint cmd);
    [DllImport("user32.dll")] private static extern IntPtr GetForegroundWindow();
    [DllImport("user32.dll")] private static extern bool SetForegroundWindow(IntPtr h);
    [DllImport("user32.dll")] private static extern bool ShowWindow(IntPtr h, int cmd);
    [DllImport("user32.dll")] private static extern bool PostMessage(IntPtr h, uint msg, IntPtr w, IntPtr l);
    [DllImport("user32.dll")] private static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] private static extern int GetWindowText(IntPtr h, StringBuilder s, int n);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] private static extern int GetWindowTextLength(IntPtr h);
    [DllImport("user32.dll", EntryPoint = "GetWindowLongPtrW")] private static extern IntPtr GetWindowLongPtr(IntPtr h, int index);
    [DllImport("dwmapi.dll")] private static extern int DwmGetWindowAttribute(IntPtr h, int attr, out int value, int size);
}
