using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Text;
using PadLink.Pc.Net;

namespace PadLink.Pc.Apps;

/// <summary>
/// Tells the phone whether a presentation is open on this PC, so it shows its Slides tab only then:
/// <c>slides_status {open}</c> on connect and whenever it changes. See docs/PROTOCOL.md, "Slides tab".
/// Desktop apps count by process (PowerPoint, LibreOffice Impress, WPS Presentation); web ones
/// (Google Slides, Canva, PowerPoint for the web, Prezi, Keynote) by the browser window's
/// title, which is its tab in front.
/// </summary>
internal sealed class SlidesWatch
{
    private static readonly string[] Processes = ["POWERPNT", "wpp", "simpress"];
    private static readonly string[] Titles =
        ["Google Slides", "PowerPoint", "LibreOffice Impress", "Keynote", "Prezi"];
    // Canva as a whole word, with any dash around it ("Design – Canva"), but not "Canvas".
    private static readonly System.Text.RegularExpressions.Regex CanvaTitle = new(@"\bCanva\b", System.Text.RegularExpressions.RegexOptions.IgnoreCase);

    private readonly ControlServer _server;
    private readonly System.Threading.Timer _watch;
    private int _open = -1; // last state sent: -1 not checked yet, 0 no, 1 yes

    public SlidesWatch(ControlServer server)
    {
        _server = server;
        server.PhoneConnected += phone => _ = SendAsync(phone, IsOpen());
        _watch = new System.Threading.Timer(_ => Watch(), null, TimeSpan.FromSeconds(2), TimeSpan.FromSeconds(2));
    }

    private void Watch()
    {
        if (_server.Connected.Count == 0) return;
        bool open = IsOpen();
        if (Interlocked.Exchange(ref _open, open ? 1 : 0) == (open ? 1 : 0)) return;
        foreach (var phone in _server.Connected) _ = SendAsync(phone, open);
    }

    private static async Task SendAsync(ConnectedPhone phone, bool open)
    {
        try { await phone.SendAsync(new { type = "slides_status", open }); }
        catch (Exception ex) when (ex is not OutOfMemoryException) { /* session ending */ }
    }

    internal static bool IsOpen()
    {
        foreach (var name in Processes)
        {
            var found = Process.GetProcessesByName(name);
            bool any = found.Length > 0;
            foreach (var p in found) p.Dispose();
            if (any) return true;
        }
        // Browsers (the tab in front) and LibreOffice, which runs every document in soffice, say so in the title.
        bool open = false;
        var sb = new StringBuilder(512);
        EnumWindows((hwnd, _) =>
        {
            if (!IsWindowVisible(hwnd) || GetWindowTextLength(hwnd) == 0) return true;
            sb.Clear();
            GetWindowText(hwnd, sb, sb.Capacity);
            string title = sb.ToString();
            if ((Titles.Any(t => title.Contains(t, StringComparison.OrdinalIgnoreCase)) || CanvaTitle.IsMatch(title)) && !title.Contains("PadLink", StringComparison.OrdinalIgnoreCase))
            {
                open = true;
                return false;
            }
            return true;
        }, IntPtr.Zero);
        return open;
    }

    private delegate bool EnumWindowsProc(IntPtr hwnd, IntPtr lParam);
    [DllImport("user32.dll")] private static extern bool EnumWindows(EnumWindowsProc cb, IntPtr lParam);
    [DllImport("user32.dll")] private static extern bool IsWindowVisible(IntPtr h);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] private static extern int GetWindowText(IntPtr h, StringBuilder s, int n);
    [DllImport("user32.dll", CharSet = CharSet.Unicode)] private static extern int GetWindowTextLength(IntPtr h);
}
