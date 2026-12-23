using System.Diagnostics;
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
    private readonly Media.AudioBridge _audio;
    private readonly Web.WebServer _web;
    private readonly Transfers.FileTransfer _files;
    private readonly CancellationTokenSource _stopping = new();
    private string? _revealPath; // the file the last balloon is about: clicking it shows the file
    private Web.WebLinkForm? _webLinkForm;
    private Updater? _updater;
    private readonly Power.ShutdownTimer _shutdownTimer;
    private readonly NotifyIcon _tray;
    private readonly ToolStripMenuItem _statusItem;
    private readonly ToolStripMenuItem _connectedItem;
    private readonly ToolStripMenuItem _addressesItem;
    private readonly ToolStripMenuItem _pairedMenu;
    private readonly ToolStripMenuItem _toggleItem;
    // The logo's mouse in its purple; a green dot while a phone is connected; grey while hidden.
    private static readonly Color Purple = Color.FromArgb(0x7E, 0x4A, 0xFC);
    private readonly Icon _onIcon = CreateIcon(Purple, null);
    private readonly Icon _connectedIcon = CreateIcon(Purple, Color.FromArgb(34, 197, 94));
    private readonly Icon _offIcon = CreateIcon(Color.FromArgb(140, 140, 140), null);
    private readonly SynchronizationContext _ui;

    public TrayContext()
    {
        _ui = SynchronizationContext.Current ?? new WindowsFormsSynchronizationContext();

        // Phones paired with an older version have seen the "connected" pop-up already.
        if (!_settings.NotifiedPhonesSeeded)
        {
            foreach (var paired in _pairings.List())
                if (!_settings.NotifiedPhones.Contains(paired.Id)) _settings.NotifiedPhones.Add(paired.Id);
            _settings.NotifiedPhonesSeeded = true;
            _settings.Save();
        }

        _beacon = new BeaconService(_identity);
        _beacon.Error += msg => OnUi(() => ShowBalloon(msg, ToolTipIcon.Warning));

        _server = new ControlServer(_identity, _pairings);
        _server.Error += msg => OnUi(() => ShowBalloon(msg, ToolTipIcon.Warning));
        _server.PairingStarted += prompt => OnUi(() => ShowPairing(prompt));
        _server.PhoneConnected += phone => OnUi(() =>
        {
            RefreshState(); // the tray icon gets a green dot while a phone is connected
            // Say so only the first time a phone connects; after that it's just noise.
            if (!_settings.NotifiedPhones.Contains(phone.Id))
            {
                _settings.NotifiedPhones.Add(phone.Id);
                _settings.Save();
                ShowBalloon($"{phone.Name} connected. The tray icon shows a green dot whenever it is.", ToolTipIcon.Info);
            }
        });
        _server.PhoneDisconnected += _ => OnUi(RefreshState);
        // These live as long as the server's events hold them.
        _ = new Input.MouseHandler(_server);
        _ = new Input.KeyboardHandler(_server);
        _media = new Media.MediaHandler(_server);
        // Phone as mic / speaker, over its own audio connection.
        _audio = new Media.AudioBridge();
        _server.AudioSessionHandler = _audio.RunAsync;
        _audio.CableNeeded += (phoneName, asked) => OnUi(() => OfferCable(phoneName, asked));
        _ = HideExtraCablesAsync();
        // PadLink was closed last time while a phone was the microphone: put the PC's own back.
        if (!Input.NativeInput.DryRun) _ = Task.Run(() => Media.MicDefault.RestoreNow());
        _ = new Power.PowerHandler(_server, _settings);
        _shutdownTimer = new Power.ShutdownTimer(_server, _settings, OnUi);
        _ = new Apps.AppSwitcher(_server);
        _ = new Apps.DiscordControl(_server);
        _ = new Apps.SlidesWatch(_server);
        _ = new Clipboard.ClipboardHandler(_server, OnUi);
        _files = new Transfers.FileTransfer(_server, OnUi, (message, path) => OnUi(() => Notify(message, path)));
        _ = new Power.AwayAction(_server, _settings, OnUi);
        _ = new Apps.ScreenPeek(_server, _settings, message => OnUi(() => ShowBalloon(message, ToolTipIcon.Info)));

        // The web version: the same controls in a phone's browser, served from this PC.
        _web = new Web.WebServer(_server);
        _web.Error += msg => OnUi(() => ShowBalloon(msg, ToolTipIcon.Warning));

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
        menu.Items.Add(new ToolStripMenuItem("Send files to my phone…", null, (_, _) => PickFilesToSend()));
        menu.Items.Add(new ToolStripMenuItem("Ring my phone", null, (_, _) => RingPhone()));
        menu.Items.Add(new ToolStripMenuItem("Use from a phone's browser…", null, (_, _) => ShowWebLink()));
        var cableItem = new ToolStripMenuItem("Set up the phone as a microphone…", null, (_, _) => OfferCable(null, asked: true));
        menu.Opening += (_, _) =>
        {
            bool installed = Media.CableInstaller.IsInstalled;
            cableItem.Text = installed ? "Phone as microphone: ready (VB-CABLE installed)" : "Set up the phone as a microphone…";
            cableItem.Enabled = !installed;
        };
        menu.Items.Add(cableItem);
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
        var timerItem = new ToolStripMenuItem("", null, (_, _) => _shutdownTimer.Cancel("from the tray menu")) { Visible = false };
        menu.Opening += (_, _) =>
        {
            var endsAt = _shutdownTimer.EndsAt;
            timerItem.Visible = endsAt is not null;
            if (endsAt is { } at) timerItem.Text = $"Cancel the shutdown at {at.ToLocalTime():t}";
        };
        menu.Items.Add(timerItem);
        var screenItem = new ToolStripMenuItem("Let phones see the screen")
        {
            Checked = _settings.AllowScreenPeek,
            CheckOnClick = true,
            ToolTipText = "A paired phone can take a still picture of this PC's screen (its Screen tab)",
        };
        screenItem.CheckedChanged += (_, _) =>
        {
            _settings.AllowScreenPeek = screenItem.Checked;
            _settings.Save();
        };
        menu.Items.Add(screenItem);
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
        var sendToItem = new ToolStripMenuItem("Show \"Send to phone\" in Explorer")
        {
            Checked = _settings.SendToMenu,
            CheckOnClick = true,
            ToolTipText = "Right-click files, Send to, Phone (PadLink)",
        };
        sendToItem.CheckedChanged += (_, _) =>
        {
            _settings.SendToMenu = sendToItem.Checked;
            _settings.Save();
            Transfers.SendToPhone.SetShortcut(sendToItem.Checked);
        };
        menu.Items.Add(sendToItem);
        menu.Items.Add(new ToolStripSeparator());
        var updateItem = new ToolStripMenuItem($"Version {Updater.Current} — check for updates");
        updateItem.Click += (_, _) => _ = _updater?.CheckAsync(manual: true);
        menu.Items.Add(updateItem);
        menu.Items.Add(new ToolStripSeparator());
        menu.Items.Add(new ToolStripMenuItem("Exit", null, (_, _) => ExitThread()));

        // Updates itself from the GitHub releases (installed copy only), not while a phone is in use or a shutdown timer runs.
        _updater = new Updater(() => _server.Connected.Count > 0, () => _shutdownTimer.EndsAt is not null, ExitThread, OnUi);
        _updater.Status += text => OnUi(() => updateItem.Text = $"{text} — check for updates");
        menu.Opening += (_, _) =>
        {
            RefreshAddresses();
            RefreshPairedMenu();
        };

        _tray = new NotifyIcon { ContextMenuStrip = menu, Visible = true };
        _tray.BalloonTipClicked += (_, _) => RevealLast();
        _tray.BalloonTipClosed += (_, _) => _revealPath = null;

        // Explorer's "Send to" menu (installed copy only; dev builds would point it at themselves).
        if (Updater.Enabled) Transfers.SendToPhone.SetShortcut(_settings.SendToMenu);
        _ = Transfers.SendToPhone.ListenAsync(paths => _files.SendFilesAsync(paths), _stopping.Token);

        _server.Start();
        _web.Start();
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

    private void ShowWebLink()
    {
        if (_webLinkForm is { IsDisposed: false })
        {
            _webLinkForm.Activate();
            return;
        }
        if (!_web.IsRunning) _web.Start(); // e.g. the port was busy at startup
        _webLinkForm = new Web.WebLinkForm(Web.WebServer.Urls());
        _webLinkForm.FormClosed += (_, _) =>
        {
            _webLinkForm?.Dispose();
            _webLinkForm = null;
        };
        _webLinkForm.Show();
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

    private bool _cableDeclined, _cableAsking;

    /// <summary>
    /// Offers to install VB-CABLE (the phone-as-microphone needs it). Asked once per run when a
    /// phone turns its mic on; every time the user asks for it (phone button or tray menu).
    /// </summary>
    private async void OfferCable(string? phoneName, bool asked)
    {
        if (Media.CableInstaller.IsInstalled || _cableAsking) return;
        if (Input.NativeInput.DryRun)
        {
            Log.Write($"[dry-run] would offer to install VB-CABLE (phone: {phoneName ?? "tray menu"}, asked: {asked})");
            return;
        }
        if (!asked && _cableDeclined) return;
        _cableAsking = true;
        try
        {
            var who = phoneName is null ? "To use your phone as this PC's microphone (in Discord and other apps)" : $"“{phoneName}” wants to be this PC's microphone. For that";
            // An ordinary message box, owned by an invisible always-on-top window so it comes to
            // the front. (MessageBoxOptions.DefaultDesktopOnly could open out of sight and froze
            // the tray thread while it was up, so phones lost the connection.)
            using var owner = new Form
            {
                TopMost = true,
                ShowInTaskbar = false,
                FormBorderStyle = FormBorderStyle.None,
                StartPosition = FormStartPosition.CenterScreen,
                Size = new Size(1, 1),
                Opacity = 0,
            };
            owner.Show();
            owner.Activate();
            var answer = MessageBox.Show(
                owner,
                $"{who}, PadLink needs VB-CABLE, a free virtual audio driver by VB-Audio.\n\n" +
                "Download it from vb-audio.com and install it now? Windows will ask for permission.",
                "PadLink: phone as microphone", MessageBoxButtons.YesNo, MessageBoxIcon.Question,
                MessageBoxDefaultButton.Button1);
            if (answer != DialogResult.Yes)
            {
                _cableDeclined = true;
                return;
            }
            ShowBalloon("Downloading and installing VB-CABLE…", ToolTipIcon.Info);
            var (success, message) = await Media.CableInstaller.InstallAsync();
            ShowBalloon(message, success ? ToolTipIcon.Info : ToolTipIcon.Warning);
            if (success) await HideExtraCablesAsync();
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            Log.Write($"VB-CABLE set-up failed: {ex}");
            ShowBalloon($"Couldn't set up VB-CABLE: {ex.Message}", ToolTipIcon.Warning);
        }
        finally
        {
            _cableAsking = false;
        }
    }

    /// <summary>
    /// Turns off VB-CABLE's extra 16ch devices, once: at start (for a cable installed before) and
    /// right after PadLink installs the cable.
    /// </summary>
    private async Task HideExtraCablesAsync()
    {
        if (_settings.ExtraCablesHidden) return;
        try
        {
            int found = await Task.Run(Media.AudioDevices.HideExtraCables);
            if (found == 0 || Input.NativeInput.DryRun) return;
            _settings.ExtraCablesHidden = true;
            _settings.Save();
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            Log.Write($"Couldn't turn off VB-CABLE's 16ch devices: {ex.GetType().Name}: {ex.Message}");
        }
    }

    private void ShowBalloon(string message, ToolTipIcon icon)
    {
        _revealPath = null;
        _tray.ShowBalloonTip(4000, "PadLink", message, icon);
    }

    /// <summary>A pop-up; clicking it shows <paramref name="reveal"/> in Explorer, if given.</summary>
    private void Notify(string message, string? reveal)
    {
        _tray.ShowBalloonTip(5000, "PadLink", message, ToolTipIcon.Info);
        _revealPath = reveal;
    }

    private void RevealLast()
    {
        var path = _revealPath;
        _revealPath = null;
        if (path is null || !File.Exists(path)) return;
        try { Process.Start(new ProcessStartInfo("explorer.exe", $"/select,\"{path}\"") { UseShellExecute = false })?.Dispose(); }
        catch (Exception ex) when (ex is not OutOfMemoryException) { Log.Write($"Couldn't open Explorer: {ex.Message}"); }
    }

    private void PickFilesToSend()
    {
        if (_server.Connected.Count == 0)
        {
            ShowBalloon("No phone is connected. Open PadLink on your phone first.", ToolTipIcon.Info);
            return;
        }
        using var dialog = new OpenFileDialog { Title = "Send files to my phone", Multiselect = true };
        if (dialog.ShowDialog() == DialogResult.OK) _ = _files.SendFilesAsync(dialog.FileNames);
    }

    private void RingPhone()
    {
        var phones = _server.Connected.ToList();
        if (phones.Count == 0)
        {
            ShowBalloon("No phone is connected, so PadLink can't ring it. Phones stay connected in the background when that's on in their Settings.", ToolTipIcon.Info);
            return;
        }
        foreach (var phone in phones)
        {
            Log.Write($"Ringing '{phone.Name}'");
            _ = Task.Run(async () =>
            {
                try { await phone.SendAsync(new { type = "ring" }); }
                catch (Exception ex) when (ex is not OutOfMemoryException) { Log.Write($"Couldn't ring: {ex.Message}"); }
            });
        }
        ShowBalloon(phones.Count == 1 ? $"Ringing {phones[0].Name}…" : "Ringing your phones…", ToolTipIcon.Info);
    }

    protected override void ExitThreadCore()
    {
        _stopping.Cancel();
        try { Media.MicDefault.RestoreNow(exiting: true); } catch (Exception ex) when (ex is not OutOfMemoryException) { Log.Write($"Couldn't put the microphone back: {ex.Message}"); }
        _beacon.Dispose();
        _media.Dispose();
        _updater?.Dispose();
        _web.Dispose();
        _server.Dispose();
        _tray.Visible = false;
        _tray.Dispose();
        _onIcon.Dispose();
        _connectedIcon.Dispose();
        _offIcon.Dispose();
        base.ExitThreadCore();
    }

    /// <summary>The logo's mouse (no background) in <paramref name="color"/>, with an optional status dot.</summary>
    private static Icon CreateIcon(Color color, Color? dot)
    {
        using var bmp = new Bitmap(32, 32);
        using (var g = Graphics.FromImage(bmp))
        {
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.InterpolationMode = InterpolationMode.HighQualityBicubic;
            g.PixelOffsetMode = PixelOffsetMode.HighQuality;
            g.Clear(Color.Transparent);
            using (var stream = typeof(TrayContext).Assembly.GetManifestResourceStream("PadLink.logo-mask.png")!)
            using (var mask = new Bitmap(stream))
            using (var tint = new System.Drawing.Imaging.ImageAttributes())
            {
                tint.SetColorMatrix(new System.Drawing.Imaging.ColorMatrix([
                    [0, 0, 0, 0, 0], [0, 0, 0, 0, 0], [0, 0, 0, 0, 0], [0, 0, 0, 1, 0],
                    [color.R / 255f, color.G / 255f, color.B / 255f, 0, 1]]));
                g.DrawImage(mask, new Rectangle(0, 0, 32, 32), 0, 0, mask.Width, mask.Height, GraphicsUnit.Pixel, tint);
            }
            if (dot is { } d)
            {
                using var ring = new SolidBrush(Color.White);
                using var fill = new SolidBrush(d);
                g.FillEllipse(ring, 17, 17, 15, 15);
                g.FillEllipse(fill, 19, 19, 11, 11);
            }
        }
        IntPtr hIcon = bmp.GetHicon();
        try { return (Icon)Icon.FromHandle(hIcon).Clone(); }
        finally { DestroyIcon(hIcon); }
    }

    [DllImport("user32.dll")]
    private static extern bool DestroyIcon(IntPtr hIcon);
}
