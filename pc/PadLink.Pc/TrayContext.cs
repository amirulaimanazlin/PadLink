using System.Drawing.Drawing2D;
using System.Runtime.InteropServices;
using PadLink.Pc.Net;

namespace PadLink.Pc;

/// <summary>The tray icon and its menu. Owns discovery (beacon) and the control server.</summary>
internal sealed class TrayContext : ApplicationContext
{
    private readonly DeviceIdentity _identity = DeviceIdentity.LoadOrCreate();
    private readonly PairingStore _pairings = new();
    private readonly AppSettings _settings = AppSettings.Load();
    private readonly BeaconService _beacon;
    private readonly ControlServer _server;
    private readonly Media.MediaHandler _media;
    private readonly NotifyIcon _tray;
    private readonly ToolStripMenuItem _statusItem;
    private readonly ToolStripMenuItem _connectedItem;
    private readonly ToolStripMenuItem _addressesItem;
    private readonly ToolStripMenuItem _pairedMenu;
    private readonly ToolStripMenuItem _toggleItem;
    private readonly Icon _onIcon = CreateIcon(Color.FromArgb(34, 160, 90));
    private readonly Icon _connectedIcon = CreateIcon(Color.FromArgb(30, 110, 220));
    private readonly Icon _offIcon = CreateIcon(Color.FromArgb(140, 140, 140));
    private readonly SynchronizationContext _ui;

    public TrayContext()
    {
        _ui = SynchronizationContext.Current ?? new WindowsFormsSynchronizationContext();

        _beacon = new BeaconService(_identity);
        _beacon.Error += msg => OnUi(() => ShowBalloon(msg, ToolTipIcon.Warning));

        _server = new ControlServer(_identity, _pairings);
        _server.Error += msg => OnUi(() => ShowBalloon(msg, ToolTipIcon.Warning));
        _server.PairingStarted += prompt => OnUi(() => ShowPairing(prompt));
        _server.PhoneConnected += phone => OnUi(() =>
        {
            RefreshState();
            ShowBalloon($"{phone.Name} connected.", ToolTipIcon.Info);
        });
        _server.PhoneDisconnected += _ => OnUi(RefreshState);
        // These live as long as the server's events hold them.
        _ = new Input.MouseHandler(_server);
        _ = new Input.KeyboardHandler(_server);
        _media = new Media.MediaHandler(_server);
        _ = new Power.PowerHandler(_server, _settings);
        _ = new Apps.AppSwitcher(_server);
        _ = new Clipboard.ClipboardHandler(_server, OnUi);

        _statusItem = new ToolStripMenuItem { Enabled = false };
        _connectedItem = new ToolStripMenuItem { Enabled = false };
        _addressesItem = new ToolStripMenuItem { Enabled = false };
        _pairedMenu = new ToolStripMenuItem("Paired phones");
        _toggleItem = new ToolStripMenuItem("", null, (_, _) => ToggleBroadcast());

        var menu = new ContextMenuStrip();
        menu.Items.Add(new ToolStripMenuItem($"PadLink — {_identity.Name}") { Enabled = false, Font = new Font(menu.Font, FontStyle.Bold) });
        menu.Items.Add(_statusItem);
        menu.Items.Add(_connectedItem);
        menu.Items.Add(_addressesItem);
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add(_pairedMenu);
        menu.Items.Add(_toggleItem);
        var powerItem = new ToolStripMenuItem("Allow power controls from phones")
        {
            Checked = _settings.AllowPowerControl,
            CheckOnClick = true,
            ToolTipText = "Lock, sleep, sign out, restart and shut down from a paired phone",
        };
        powerItem.CheckedChanged += (_, _) =>
        {
            _settings.AllowPowerControl = powerItem.Checked;
            _settings.Save();
        };
        menu.Items.Add(powerItem);
        var startupItem = new ToolStripMenuItem("Start with Windows")
        {
            Checked = StartWithWindows.IsOn,
            ToolTipText = "Start PadLink in the tray when you sign in, so your phone can always find this PC",
        };
        startupItem.Click += (_, _) =>
        {
            if (StartWithWindows.Set(!startupItem.Checked)) startupItem.Checked = StartWithWindows.IsOn;
        };
        menu.Items.Add(startupItem);
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add(new ToolStripMenuItem("Exit", null, (_, _) => ExitThread()));
        menu.Opening += (_, _) =>
        {
            RefreshAddresses();
            RefreshPairedMenu();
        };

        _tray = new NotifyIcon { ContextMenuStrip = menu, Visible = true };

        _server.Start();
        _beacon.Start();
        RefreshState();
        RefreshAddresses();
        RefreshPairedMenu();
    }

    private void OnUi(Action action) => _ui.Post(_ => action(), null);

    private void ShowPairing(PairingPrompt prompt)
    {
        prompt.Finished += (success, message) => OnUi(() =>
            ShowBalloon(message, success ? ToolTipIcon.Info : ToolTipIcon.Warning));
        var form = new PairingForm(prompt);
        form.FormClosed += (_, _) => form.Dispose();
        form.Show();
    }

    private void ToggleBroadcast()
    {
        if (_beacon.IsRunning) _beacon.Stop(); else _beacon.Start();
        RefreshState();
    }

    private void RefreshState()
    {
        bool visible = _beacon.IsRunning;
        var connected = _server.Connected;

        _tray.Icon = connected.Count > 0 ? _connectedIcon : visible ? _onIcon : _offIcon;
        _statusItem.Text = visible ? "● Visible on this Wi-Fi" : "○ Paused (hidden from phones)";
        _connectedItem.Text = connected.Count == 0
            ? "No phone connected"
            : "Connected: " + string.Join(", ", connected.Select(p => p.Name));
        _toggleItem.Text = visible ? "Pause" : "Resume";

        var tip = connected.Count > 0 ? $"PadLink — {connected.First().Name} connected"
            : visible ? "PadLink — visible to your phone" : "PadLink — paused";
        _tray.Text = tip.Length > 63 ? tip[..63] : tip; // NotifyIcon.Text limit
    }

    private void RefreshAddresses()
    {
        var ips = BeaconService.GetLocalIPv4().Select(x => x.Address.ToString()).Distinct().ToList();
        _addressesItem.Text = ips.Count == 0 ? "No network connection" : "IP: " + string.Join(", ", ips);
    }

    private void RefreshPairedMenu()
    {
        _pairedMenu.DropDownItems.Clear();
        var phones = _pairings.List();
        if (phones.Count == 0)
        {
            _pairedMenu.DropDownItems.Add(new ToolStripMenuItem("None yet — open PadLink on your phone") { Enabled = false });
            return;
        }
        foreach (var phone in phones)
        {
            var item = new ToolStripMenuItem(phone.Name);
            item.DropDownItems.Add(new ToolStripMenuItem($"Paired {phone.PairedAt.ToLocalTime():d MMM yyyy}") { Enabled = false });
            item.DropDownItems.Add(new ToolStripMenuItem("Forget this phone", null, (_, _) => Forget(phone)));
            _pairedMenu.DropDownItems.Add(item);
        }
    }

    private void Forget(PairedPhone phone)
    {
        var answer = MessageBox.Show(
            $"Forget “{phone.Name}”? It will have to pair again to control this PC.",
            "PadLink", MessageBoxButtons.OKCancel, MessageBoxIcon.Question);
        if (answer != DialogResult.OK) return;
        _pairings.Remove(phone.Id);
        _server.Disconnect(phone.Id);
        RefreshState();
    }

    private void ShowBalloon(string message, ToolTipIcon icon) =>
        _tray.ShowBalloonTip(4000, "PadLink", message, icon);

    protected override void ExitThreadCore()
    {
        _beacon.Dispose();
        _media.Dispose();
        _server.Dispose();
        _tray.Visible = false;
        _tray.Dispose();
        _onIcon.Dispose();
        _connectedIcon.Dispose();
        _offIcon.Dispose();
        base.ExitThreadCore();
    }

    /// <summary>Draws a small phone-shaped icon so we don't need an .ico file yet.</summary>
    private static Icon CreateIcon(Color color)
    {
        using var bmp = new Bitmap(32, 32);
        using (var g = Graphics.FromImage(bmp))
        {
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.Clear(Color.Transparent);
            using var body = RoundedRect(new Rectangle(8, 2, 16, 28), 4);
            using var fill = new SolidBrush(color);
            g.FillPath(fill, body);
            using var screen = new SolidBrush(Color.White);
            g.FillRectangle(screen, 11, 6, 10, 17);
            g.FillEllipse(screen, 14, 25, 4, 3);
        }
        IntPtr hIcon = bmp.GetHicon();
        try { return (Icon)Icon.FromHandle(hIcon).Clone(); }
        finally { DestroyIcon(hIcon); }
    }

    private static GraphicsPath RoundedRect(Rectangle r, int radius)
    {
        var path = new GraphicsPath();
        int d = radius * 2;
        path.AddArc(r.X, r.Y, d, d, 180, 90);
        path.AddArc(r.Right - d, r.Y, d, d, 270, 90);
        path.AddArc(r.Right - d, r.Bottom - d, d, d, 0, 90);
        path.AddArc(r.X, r.Bottom - d, d, d, 90, 90);
        path.CloseFigure();
        return path;
    }

    [DllImport("user32.dll")]
    private static extern bool DestroyIcon(IntPtr hIcon);
}
