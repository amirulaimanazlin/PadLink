using System.IO.Compression;
using System.Runtime.InteropServices;
using System.Security.Cryptography.X509Certificates;

namespace PadLink.Pc.Media;

/// <summary>
/// Sets up VB-CABLE, the free virtual audio driver the phone-as-microphone needs (Windows can
/// only add a microphone through a signed driver). PadLink doesn't ship it, since VB-Audio's
/// licence doesn't allow that: on the user's click it downloads VB-Audio's own driver pack from
/// their site, checks the installer carries a valid code signature from VB-Audio, and runs it
/// (Windows asks for permission). See docs/PROTOCOL.md, "Phone as mic and speaker".
/// </summary>
internal static class CableInstaller
{
    // Newest first; VB-Audio keeps older packs online.
    private static readonly string[] PackUrls =
    [
        "https://download.vb-audio.com/Download_CABLE/VBCABLE_Driver_Pack45.zip",
        "https://download.vb-audio.com/Download_CABLE/VBCABLE_Driver_Pack43.zip",
    ];

    private static int _running;

    /// <summary>"" (idle), "installing", "done", "restart" (installed, the PC needs a restart) or "failed".</summary>
    public static string State { get; private set; } = "";

    /// <summary>Why it failed, for the user, when <see cref="State"/> is "failed".</summary>
    public static string Error { get; private set; } = "";

    /// <summary>
    /// Whether the cable is there. If Windows can't say right now, it counts as installed: a
    /// hiccup must never make PadLink offer to install it again.
    /// </summary>
    public static bool IsInstalled
    {
        get
        {
            try { return MicSink.FindCable() is not null; }
            catch (Exception ex) when (ex is not OutOfMemoryException)
            {
                Log.Write($"Looking for VB-CABLE failed, assuming it's there: {ex.Message}");
                return true;
            }
        }
    }

    /// <summary>Downloads and runs VB-Audio's installer. Returns a message for the user.</summary>
    public static async Task<(bool Success, string Message)> InstallAsync()
    {
        if (IsInstalled) return (true, "VB-CABLE is already installed.");
        if (Input.NativeInput.DryRun)
        {
            Log.Write("[dry-run] would download and install VB-CABLE");
            return (false, "Test copy: VB-CABLE not installed.");
        }
        if (Interlocked.Exchange(ref _running, 1) == 1) return (false, "VB-CABLE is already being installed.");
        State = "installing";
        Error = "";
        var folder = Path.Combine(Path.GetTempPath(), "PadLink-vbcable-" + Guid.NewGuid().ToString("N")[..8]);
        try
        {
            Directory.CreateDirectory(folder);
            var zip = Path.Combine(folder, "VBCABLE_Driver_Pack.zip");
            await DownloadAsync(zip);

            var unpacked = Path.Combine(folder, "pack");
            ZipFile.ExtractToDirectory(zip, unpacked);
            bool arm = RuntimeInformation.OSArchitecture == Architecture.Arm64;
            var setup = Directory.GetFiles(unpacked, "VBCABLE_Setup*.exe", SearchOption.AllDirectories)
                .OrderByDescending(f => Path.GetFileName(f).Contains(arm ? "ARM64" : "x64", StringComparison.OrdinalIgnoreCase))
                .FirstOrDefault()
                ?? throw new InvalidOperationException("The download didn't contain VB-CABLE's installer.");

            var signer = VerifySignature(setup);
            Log.Write($"VB-CABLE installer signed by {signer}; running it");

            // -i: install, -h: without its own window (Windows still asks for permission).
            var start = new System.Diagnostics.ProcessStartInfo(setup, "-i -h")
            {
                UseShellExecute = true,
                Verb = "runas",
                WorkingDirectory = Path.GetDirectoryName(setup)!,
            };
            using (var process = System.Diagnostics.Process.Start(start)
                   ?? throw new InvalidOperationException("The installer didn't start."))
            {
                await process.WaitForExitAsync().WaitAsync(TimeSpan.FromMinutes(5));
            }

            // The new devices show up a few seconds after the driver is in.
            for (int i = 0; i < 20 && !IsInstalled; i++) await Task.Delay(1000);
            if (IsInstalled)
            {
                State = "done";
                Log.Write("VB-CABLE installed");
                return (true, "VB-CABLE is installed. The phone's microphone turns on by itself; in Discord pick \"CABLE Output\" as the input device.");
            }
            State = "restart";
            Log.Write("VB-CABLE installer finished, but the cable isn't there yet (restart needed?)");
            return (true, "VB-CABLE's installer finished. Restart the PC to finish setting it up.");
        }
        catch (System.ComponentModel.Win32Exception ex) when (ex.NativeErrorCode == 1223)
        {
            return Fail("Installing VB-CABLE was cancelled.");
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            Log.Write($"VB-CABLE install failed: {ex.GetType().Name}: {ex.Message}");
            return Fail($"Couldn't install VB-CABLE: {ex.Message} You can install it yourself from vb-audio.com/Cable.");
        }
        finally
        {
            try { Directory.Delete(folder, recursive: true); } catch (Exception) { /* in use: Windows cleans temp */ }
            Volatile.Write(ref _running, 0);
        }

        static (bool, string) Fail(string message)
        {
            State = "failed";
            Error = message;
            return (false, message);
        }
    }

    private static async Task DownloadAsync(string path)
    {
        using var http = new HttpClient { Timeout = TimeSpan.FromMinutes(2) };
        http.DefaultRequestHeaders.UserAgent.ParseAdd($"PadLink/{Updater.Current}");
        Exception? last = null;
        foreach (var url in PackUrls)
        {
            try
            {
                using var response = await http.GetAsync(url, HttpCompletionOption.ResponseHeadersRead);
                response.EnsureSuccessStatusCode();
                if (response.Content.Headers.ContentLength is > 50_000_000)
                    throw new InvalidOperationException("The download is unexpectedly large.");
                await using var file = File.Create(path);
                await response.Content.CopyToAsync(file);
                return;
            }
            catch (Exception ex) when (ex is HttpRequestException or TaskCanceledException)
            {
                last = ex;
            }
        }
        throw new InvalidOperationException($"Couldn't download VB-CABLE from vb-audio.com ({last?.Message}).");
    }

    /// <summary>
    /// Checks Windows trusts the installer's code signature and that it's VB-Audio's (signed by
    /// its author, Vincent Burel). Returns the signer's name; throws if it isn't valid.
    /// </summary>
    private static string VerifySignature(string file)
    {
        int result = WinTrust.Verify(file);
        if (result != 0) throw new InvalidOperationException($"The installer's signature isn't valid (0x{result:X8}).");
#pragma warning disable SYSLIB0057 // reading the signer of a signed file
        using var cert = new X509Certificate2(X509Certificate.CreateFromSignedFile(file));
#pragma warning restore SYSLIB0057
        var subject = cert.Subject;
        bool vbAudio = subject.Contains("Burel", StringComparison.OrdinalIgnoreCase) ||
                       subject.Contains("VB-Audio", StringComparison.OrdinalIgnoreCase) ||
                       subject.Contains("VB Audio", StringComparison.OrdinalIgnoreCase);
        if (!vbAudio) throw new InvalidOperationException($"The installer is signed by someone else ({cert.GetNameInfo(X509NameType.SimpleName, false)}).");
        return cert.GetNameInfo(X509NameType.SimpleName, false);
    }

    /// <summary>WinVerifyTrust: is the file's Authenticode signature valid and trusted?</summary>
    private static class WinTrust
    {
        private static readonly Guid GenericVerifyV2 = new("00AAC56B-CD44-11d0-8CC2-00C04FC295EE");

        [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
        private struct FileInfo
        {
            public uint cbStruct;
            [MarshalAs(UnmanagedType.LPWStr)] public string pcwszFilePath;
            public IntPtr hFile;
            public IntPtr pgKnownSubject;
        }

        [StructLayout(LayoutKind.Sequential)]
        private struct TrustData
        {
            public uint cbStruct;
            public IntPtr pPolicyCallbackData;
            public IntPtr pSIPClientData;
            public uint dwUIChoice;          // 2 = WTD_UI_NONE
            public uint fdwRevocationChecks; // 0 = none
            public uint dwUnionChoice;       // 1 = WTD_CHOICE_FILE
            public IntPtr pFile;
            public uint dwStateAction;
            public IntPtr hWVTStateData;
            public IntPtr pwszURLReference;
            public uint dwProvFlags;
            public uint dwUIContext;
            public IntPtr pSignatureSettings;
        }

        [DllImport("wintrust.dll", CharSet = CharSet.Unicode)]
        private static extern int WinVerifyTrust(IntPtr hwnd, [MarshalAs(UnmanagedType.LPStruct)] Guid action, ref TrustData data);

        public static int Verify(string path)
        {
            var info = new FileInfo { cbStruct = (uint)Marshal.SizeOf<FileInfo>(), pcwszFilePath = path };
            var infoPtr = Marshal.AllocHGlobal(Marshal.SizeOf<FileInfo>());
            try
            {
                Marshal.StructureToPtr(info, infoPtr, false);
                var data = new TrustData
                {
                    cbStruct = (uint)Marshal.SizeOf<TrustData>(),
                    dwUIChoice = 2,
                    dwUnionChoice = 1,
                    pFile = infoPtr,
                    dwStateAction = 1, // WTD_STATEACTION_VERIFY
                };
                int result = WinVerifyTrust(new IntPtr(-1), GenericVerifyV2, ref data);
                data.dwStateAction = 2; // WTD_STATEACTION_CLOSE
                WinVerifyTrust(new IntPtr(-1), GenericVerifyV2, ref data);
                return result;
            }
            finally
            {
                Marshal.DestroyStructure<FileInfo>(infoPtr);
                Marshal.FreeHGlobal(infoPtr);
            }
        }
    }
}
