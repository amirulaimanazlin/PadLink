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

        // Explorer's "Send to › Phone (PadLink)": hand the files to the running PadLink and stop.
        int sendAt = Array.IndexOf(args, "--send-to-phone");
        if (sendAt >= 0)
        {
            var files = args.Skip(sendAt + 1).Where(a => !a.StartsWith("--", StringComparison.Ordinal)).ToList();
            if (files.Count > 0 && !Transfers.SendToPhone.TrySend(files))
                MessageBox.Show("PadLink isn't running. Start PadLink, connect your phone, then try again.", "PadLink",
                    MessageBoxButtons.OK, MessageBoxIcon.Information);
            return;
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

        // A bug must never take the tray app down: log it and carry on.
        Application.SetUnhandledExceptionMode(UnhandledExceptionMode.CatchException);
        Application.ThreadException += (_, e) => Log.Write($"Unexpected error (kept running): {e.Exception}");
        AppDomain.CurrentDomain.UnhandledException += (_, e) => Log.Write($"Fatal error: {e.ExceptionObject}");
        TaskScheduler.UnobservedTaskException += (_, e) => { Log.Write($"Background error: {e.Exception}"); e.SetObserved(); };

        ApplicationConfiguration.Initialize();
        Application.Run(new TrayContext());
    }
}
