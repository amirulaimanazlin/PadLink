using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text.Json;
using PadLink.Pc.Input;
using PadLink.Pc.Net;

namespace PadLink.Pc.Power;

/// <summary>
/// Lock, sleep, screen off, sign out, restart and shut down from a paired phone.
/// The phone asks for confirmation first (for sign out / restart / shut down); the PC acts at once.
/// See docs/PROTOCOL.md, "Step 6".
/// </summary>
internal sealed class PowerHandler
{
    private static readonly HashSet<string> Actions = ["lock", "sleep", "screenoff", "signout", "restart", "shutdown"];

    private readonly AppSettings _settings;

    public PowerHandler(ControlServer server, AppSettings settings)
    {
        _settings = settings;
        server.MessageReceived += OnMessage;
    }

    private void OnMessage(ConnectedPhone phone, JsonElement message)
    {
        if (Json.Type(message) != "power") return;
        var action = message.TryGetProperty("action", out var a) ? a.GetString() : null;
        if (action is null || !Actions.Contains(action)) return;
        if (!_settings.AllowPowerControl)
        {
            Log.Write($"Power action '{action}' from '{phone.Name}' refused (turned off in settings)");
            _ = Send(phone, new { type = "power_refused", action });
            return;
        }
        Log.Write($"Power action '{action}' requested by '{phone.Name}'");
        Perform(action);
    }

    internal static void Perform(string action)
    {
        if (NativeInput.DryRun)
        {
            Log.Write($"[dry-run] power {action}");
            return;
        }
        try
        {
            switch (action)
            {
                case "lock": LockWorkStation(); break;
                case "sleep": Application.SetSuspendState(PowerState.Suspend, force: false, disableWakeEvent: false); break;
                case "screenoff": PostMessage(HWND_BROADCAST, WM_SYSCOMMAND, SC_MONITORPOWER, MONITOR_OFF); break;
                // No /f: Windows asks apps to close, so unsaved work prompts instead of being lost.
                case "signout": RunShutdown("/l"); break;
                case "restart": RunShutdown("/r /t 0"); break;
                case "shutdown": RunShutdown("/s /t 0"); break;
            }
        }
        catch (Exception ex)
        {
            Log.Write($"Power action '{action}' failed: {ex.Message}");
        }
    }

    private static void RunShutdown(string args) =>
        Process.Start(new ProcessStartInfo(Path.Combine(Environment.SystemDirectory, "shutdown.exe"), args)
        {
            UseShellExecute = false,
            CreateNoWindow = true,
        })?.Dispose();

    private static async Task Send(ConnectedPhone phone, object message)
    {
        try { await phone.SendAsync(message); } catch (Exception) { }
    }

    private static readonly IntPtr HWND_BROADCAST = new(0xFFFF);
    private const uint WM_SYSCOMMAND = 0x0112;
    private static readonly IntPtr SC_MONITORPOWER = new(0xF170);
    private static readonly IntPtr MONITOR_OFF = new(2);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool LockWorkStation();

    [DllImport("user32.dll")]
    private static extern bool PostMessage(IntPtr hWnd, uint msg, IntPtr wParam, IntPtr lParam);
}
