namespace PadLink.Pc;

internal static class Program
{
    [STAThread]
    private static void Main(string[] args)
    {
        // Only one tray instance at a time (a second one would fight over the ports).
        // --allow-multiple is for development only: lets a new build run next to an old one.
        using var mutex = new Mutex(initiallyOwned: true, "PadLink.Pc.SingleInstance", out bool isFirst);
        if (!isFirst && !args.Contains("--allow-multiple")) return;
        // Development only: log mouse/keyboard input instead of injecting it.
        Input.NativeInput.DryRun = args.Contains("--dry-run-input");

        ApplicationConfiguration.Initialize();
        Application.Run(new TrayContext());
    }
}
