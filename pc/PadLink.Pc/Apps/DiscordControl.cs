using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text.Json;
using PadLink.Pc.Input;
using PadLink.Pc.Net;

namespace PadLink.Pc.Apps;

/// <summary>
/// The phone's Discord tab: mute, deafen, join or leave a voice channel, and open Discord. See docs/PROTOCOL.md,
/// "Discord".
///
/// Discord has no public way for other apps to mute you, but its own shortcuts work while its
/// window is in front: Ctrl+Shift+M (mute) and Ctrl+Shift+D (deafen). So PadLink brings Discord
/// forward for a moment, presses the shortcut, and puts back the window you were using (and hides
/// Discord again if it was minimised or in the tray).
/// </summary>
internal sealed class DiscordControl
{
    private static readonly string[] ProcessNames = ["Discord", "DiscordPTB", "DiscordCanary"];
    private readonly object _busy = new();
    private readonly ControlServer _server;
    private readonly System.Threading.Timer _watch;
    private int _running = -1; // last state sent: -1 not checked yet, 0 no, 1 yes

    public DiscordControl(ControlServer server)
    {
        _server = server;
        // The phone shows its Discord tab only while Discord's window is open: say so on connect and on change.
        server.PhoneConnected += phone => _ = SendStatusAsync(phone, IsRunning());
        _watch = new System.Threading.Timer(_ => Watch(), null, TimeSpan.FromSeconds(2), TimeSpan.FromSeconds(2));
        server.MessageReceived += (phone, message) =>
        {
            if (Json.Type(message) != "discord") return;
            if (!message.TryGetProperty("action", out var a) || a.GetString() is not { } action) return;
            if (action is not ("mute" or "deafen" or "leave" or "join" or "open")) return;
            string channel = message.TryGetProperty("channel", out var c) && c.ValueKind == JsonValueKind.String
                ? new string(c.GetString()!.Where(ch => !char.IsControl(ch)).Take(80).ToArray()).Trim() : "";
            if (action == "join" && channel.Length == 0) return;
            // Off the connection's thread: this waits for windows to come forward.
            _ = Task.Run(async () =>
            {
                string? problem;
                lock (_busy) problem = Act(action, channel);
                if (problem is not null)
                {
                    Log.Write($"Discord {action}: {problem}");
                    try { await phone.SendAsync(new { type = "discord_result", ok = false, message = problem }); }
                    catch (Exception ex) when (ex is not OutOfMemoryException) { /* session ending */ }
                }
            });
        };
    }

    private void Watch()
    {
        if (_server.Connected.Count == 0) return;
        bool running = IsRunning();
        if (Interlocked.Exchange(ref _running, running ? 1 : 0) == (running ? 1 : 0)) return;
        foreach (var phone in _server.Connected) _ = SendStatusAsync(phone, running);
    }

    private static async Task SendStatusAsync(ConnectedPhone phone, bool running)
    {
        try { await phone.SendAsync(new { type = "discord_status", running }); }
        catch (Exception ex) when (ex is not OutOfMemoryException) { /* session ending */ }
    }

    /// <summary>Discord's window is open (on screen or minimised), not just running in the tray.</summary>
    private static bool IsRunning()
    {
        var window = FindWindow(out _);
        return window != IntPtr.Zero && IsWindowVisible(window);
    }

    /// <summary>Does it; returns what went wrong for the phone to show, or null.</summary>
    private static string? Act(string action, string channel)
    {
        var window = FindWindow(out bool running);
        if (NativeInput.DryRun)
        {
            Log.Write($"[dry-run] discord {action}{(channel.Length > 0 ? " #" + channel : "")} (running: {running}, window: {window != IntPtr.Zero})");
            return null;
        }

        if (action == "open")
        {
            if (window != IntPtr.Zero)
            {
                Show(window);
                return null;
            }
            return Launch() ? null : "Couldn't find Discord on this PC.";
        }

        Log.Write($"Discord: {action}{(channel.Length > 0 ? " #" + channel : "")} (running: {running}, window: {window != IntPtr.Zero})");
        if (!running) return "Discord isn't running on this PC.";
        if (window == IntPtr.Zero) return "Couldn't find Discord's window. Open Discord on the PC once, then try again.";

        IntPtr previous = GetForegroundWindow();
        bool wasHidden = !IsWindowVisible(window);
        bool wasMinimized = IsIconic(window);
        if (previous != window)
        {
            Show(window);
            // Wait until it's really in front, or the keys go to the wrong window.
            for (int i = 0; i < 20 && GetForegroundWindow() != window; i++) Thread.Sleep(25);
            if (GetForegroundWindow() != window) return "Windows wouldn't bring Discord to the front. Try again.";
            Thread.Sleep(120);
        }

        switch (action)
        {
            case "mute": Chord(VK_M, VK_SHIFT); break;
            case "deafen": Chord(VK_D, VK_SHIFT); break;
            // Discord has no shortcut for this until you set one: the phone says to set Ctrl+Shift+F9.
            case "leave": Chord(VK_F9, VK_SHIFT); break;
            case "join":
                // The quick switcher: "!" lists voice channels only, and Enter joins the top match.
                Chord(VK_K);
                Thread.Sleep(350);
                var text = new List<NativeInput.Key>();
                foreach (char ch in "!" + channel) { text.Add(NativeInput.Unicode(ch, up: false)); text.Add(NativeInput.Unicode(ch, up: true)); }
                NativeInput.Keys(text);
                Thread.Sleep(700);
                NativeInput.Keys([NativeInput.VirtualKey(VK_RETURN, up: false), NativeInput.VirtualKey(VK_RETURN, up: true)]);
                Thread.Sleep(300);
                break;
        }

        if (previous != window)
        {
            Thread.Sleep(120);
            if (wasHidden) ShowWindow(window, SW_HIDE);
            else if (wasMinimized) ShowWindow(window, SW_MINIMIZE);
            if (previous != IntPtr.Zero && IsWindow(previous))
            {
                NativeInput.Mouse(MOUSEEVENTF_MOVE);
                SetForegroundWindow(previous);
            }
        }
        return null;
    }

    /// <summary>Ctrl (+ <paramref name="extra"/>) + <paramref name="key"/>.</summary>
    /// <summary>Ctrl (+ <paramref name="extra"/>) + <paramref name="key"/>, held briefly like a real press: Discord's own
    /// keybinds (Settings › Keybinds) miss keys pressed and released in the same instant.</summary>
    private static void Chord(ushort key, ushort extra = 0)
    {
        var down = new List<NativeInput.Key> { NativeInput.VirtualKey(VK_CONTROL, up: false) };
        if (extra != 0) down.Add(NativeInput.VirtualKey(extra, up: false));
        NativeInput.Keys(down);
        Thread.Sleep(40);
        NativeInput.Keys([NativeInput.VirtualKey(key, up: false)]);
        Thread.Sleep(80);
        NativeInput.Keys([NativeInput.VirtualKey(key, up: true)]);
        Thread.Sleep(30);
        var up = new List<NativeInput.Key>();
        if (extra != 0) up.Add(NativeInput.VirtualKey(extra, up: true));
        up.Add(NativeInput.VirtualKey(VK_CONTROL, up: true));
        NativeInput.Keys(up);
    }

    /// <summary>Discord's main window (visible or tucked away in the tray), or zero.</summary>
    private static IntPtr FindWindow(out bool running)
    {
        var pids = new HashSet<uint>();
        foreach (var name in ProcessNames)
        {
            foreach (var p in Process.GetProcessesByName(name))
            {
                pids.Add((uint)p.Id);
                p.Dispose();
            }
        }
        running = pids.Count > 0;
        if (!running) return IntPtr.Zero;

        // Discord's main window is a top-level, unowned window with a title ("Discord", or
        // "#channel - Server - Discord"). Its window class has changed between versions, so it isn't checked.
        IntPtr best = IntPtr.Zero;
        EnumWindows((hwnd, _) =>
        {
            GetWindowThreadProcessId(hwnd, out uint pid);
            if (!pids.Contains(pid) || GetWindow(hwnd, GW_OWNER) != IntPtr.Zero) return true;
            if (GetWindowTextLength(hwnd) == 0) return true;
            best = hwnd;
            return !IsWindowVisible(hwnd); // keep looking if it's hidden: a visible one is better
        }, IntPtr.Zero);
        return best;
    }

    private static void Show(IntPtr window)
    {
        if (!IsWindowVisible(window)) ShowWindow(window, SW_SHOW);
        if (IsIconic(window)) ShowWindow(window, SW_RESTORE);
        // Windows only lets the app with the latest input bring a window forward: a zero-length
        // mouse move from us counts, and moves nothing.
        NativeInput.Mouse(MOUSEEVENTF_MOVE);
        SetForegroundWindow(window);
    }

    /// <summary>Starts Discord the way its Start-menu shortcut does.</summary>
    private static bool Launch()
    {
        var local = Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
        foreach (var folder in new[] { "Discord", "DiscordPTB", "DiscordCanary" })
        {
            var updater = Path.Combine(local, folder, "Update.exe");
            if (!File.Exists(updater)) continue;
            try
            {
                Process.Start(new ProcessStartInfo(updater, $"--processStart {folder}.exe") { UseShellExecute = false })?.Dispose();
                return true;
            }
            catch (Exception ex) when (ex is not OutOfMemoryException)
            {
                Log.Write($"Starting Discord failed: {ex.Message}");
            }
        }
        return false;
    }

    private const ushort VK_CONTROL = 0x11, VK_SHIFT = 0x10, VK_M = 0x4D, VK_D = 0x44, VK_K = 0x4B, VK_F9 = 0x78, VK_RETURN = 0x0D;
    private const uint GW_OWNER = 4;
    private const int SW_HIDE = 0, SW_SHOW = 5, SW_MINIMIZE = 6, SW_RESTORE = 9;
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
    [DllImport("user32.dll")] private static extern uint GetWindowThreadProcessId(IntPtr h, out uint pid);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] private static extern int GetWindowTextLength(IntPtr h);
}
