using System.Diagnostics;

namespace PadLink.Pc;

internal static class Program
{
    [STAThread]
    private static void Main(string[] args)
    {
        // After an update the old copy starts the new one with --wait-for <pid>: let it exit first,
        // so this one can take the single-instance lock and the ports.
        int wait = Array.IndexOf(args, "--wait-for");
        if (wait >= 0 && wait + 1 < args.Length && int.TryParse(args[wait + 1], out int oldPid))
        {
            try { using var old = Process.GetProcessById(oldPid); old.WaitForExit(15_000); }
            catch (ArgumentException) { } // already gone
        }

        // Only one tray instance at a time (a second one would fight over the ports).
        // --allow-multiple is for development only: lets a new build run next to an old one.
        using var mutex = new Mutex(initiallyOwned: true, "PadLink.Pc.SingleInstance", out bool isFirst);
        if (!isFirst && !args.Contains("--allow-multiple")) return;
        // Development only: log mouse/keyboard input instead of injecting it.
        Input.NativeInput.DryRun = args.Contains("--dry-run-input");
        // Development copies (--allow-multiple / --dry-run-input) never update themselves.
        Updater.Enabled = !args.Contains("--allow-multiple") && !Input.NativeInput.DryRun;
        // Development only: also serve the web version as plain HTTP on 127.0.0.1:47804, which
        // browsers treat as secure, so it can be tested without accepting the certificate.
        Web.WebServer.DevLoopbackHttp = args.Contains("--web-http");

        ApplicationConfiguration.Initialize();
        Application.Run(new TrayContext());
    }
}
