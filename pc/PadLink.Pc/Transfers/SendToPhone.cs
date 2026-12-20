using System.Diagnostics;
using System.IO.Pipes;

namespace PadLink.Pc.Transfers;

/// <summary>
/// Explorer's right-click "Send to › Phone (PadLink)": a shortcut in the Send to folder starts
/// <c>PadLink.exe --send-to-phone files…</c>, which hands the files to the running PadLink over a
/// named pipe that only this Windows user (and session) can open, then exits.
/// </summary>
internal static class SendToPhone
{
    private static string PipeName => $"PadLink.SendToPhone.{Process.GetCurrentProcess().SessionId}";
    private static string ShortcutPath =>
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.SendTo), "Phone (PadLink).lnk");

    /// <summary>In the running PadLink: takes file lists from <see cref="TrySend"/> until <paramref name="ct"/> ends.</summary>
    public static async Task ListenAsync(Func<IReadOnlyList<string>, Task> onFiles, CancellationToken ct)
    {
        while (!ct.IsCancellationRequested)
        {
            try
            {
                using var server = new NamedPipeServerStream(PipeName, PipeDirection.In, 1, PipeTransmissionMode.Byte,
                    PipeOptions.Asynchronous | PipeOptions.CurrentUserOnly);
                await server.WaitForConnectionAsync(ct);
                using var reader = new StreamReader(server);
                var buffer = new char[256 * 1024];
                int length = await reader.ReadBlockAsync(buffer, ct);
                var paths = new string(buffer, 0, length).Split('\n', StringSplitOptions.RemoveEmptyEntries | StringSplitOptions.TrimEntries)
                    .Where(p => Path.IsPathFullyQualified(p)).Take(500).ToList();
                if (paths.Count > 0) _ = onFiles(paths);
            }
            catch (OperationCanceledException) { return; }
            catch (Exception ex) when (ex is not OutOfMemoryException)
            {
                Log.Write($"Send to phone: {ex.Message}");
                await Task.Delay(1000, CancellationToken.None);
            }
        }
    }

    /// <summary>In the <c>--send-to-phone</c> copy: false if PadLink isn't running.</summary>
    public static bool TrySend(IEnumerable<string> paths)
    {
        try
        {
            using var client = new NamedPipeClientStream(".", PipeName, PipeDirection.Out, PipeOptions.CurrentUserOnly);
            client.Connect(3000);
            using var writer = new StreamWriter(client);
            writer.Write(string.Join('\n', paths.Select(Path.GetFullPath)));
            return true;
        }
        catch (Exception ex) when (ex is IOException or TimeoutException or UnauthorizedAccessException)
        {
            return false;
        }
    }

    public static bool ShortcutExists => File.Exists(ShortcutPath);

    /// <summary>Adds (or points at this exe again) or removes the Send to menu entry.</summary>
    public static void SetShortcut(bool on)
    {
        try
        {
            if (!on)
            {
                if (File.Exists(ShortcutPath)) File.Delete(ShortcutPath);
                return;
            }
            var exe = Environment.ProcessPath!;
            var shellType = Type.GetTypeFromProgID("WScript.Shell") ?? throw new InvalidOperationException("no WScript.Shell");
            dynamic shell = Activator.CreateInstance(shellType)!;
            dynamic link = shell.CreateShortcut(ShortcutPath);
            link.TargetPath = exe;
            link.Arguments = "--send-to-phone";
            link.WorkingDirectory = Path.GetDirectoryName(exe);
            link.IconLocation = exe + ",0";
            link.Description = "Send these files to your phone with PadLink";
            link.Save();
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            Log.Write($"Couldn't {(on ? "add" : "remove")} the Send to menu entry: {ex.Message}");
        }
    }
}
