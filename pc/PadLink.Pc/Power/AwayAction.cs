using System.Collections.Concurrent;
using System.Text.Json;
using System.Net;
using System.Net.NetworkInformation;
using Microsoft.Win32;
using PadLink.Pc.Net;

namespace PadLink.Pc.Power;

/// <summary>
/// "When I walk away with my phone": the phone sets <c>away_action {action}</c> (none, lock, sleep,
/// shutdown). If that phone's connection is lost (not ended on purpose with "bye") and it doesn't
/// come back within <see cref="Grace"/>, this PC locks, or sleeps / shuts down after a countdown
/// that can be cancelled. See docs/PROTOCOL.md, "When the phone leaves".
/// </summary>
internal sealed class AwayAction
{
    public static readonly TimeSpan Grace = TimeSpan.FromSeconds(30);
    private const int CountdownSeconds = 30;
    private static readonly string[] Actions = ["none", "lock", "sleep", "shutdown"];

    private readonly ControlServer _server;
    private readonly AppSettings _settings;
    private readonly Action<Action> _onUi;
    private readonly ConcurrentDictionary<string, string> _choice = new(); // phone id → action
    private readonly object _lock = new();
    private CancellationTokenSource? _pending;
    private DateTime _ignoreUntil = DateTime.MinValue;
    private CountdownForm? _countdown;

    public AwayAction(ControlServer server, AppSettings settings, Action<Action> onUi)
    {
        _server = server;
        _settings = settings;
        _onUi = onUi;
        server.MessageReceived += (phone, message) =>
        {
            if (Json.Type(message) != "away_action" || phone.IsBrowser) return;
            var action = Json.Str(message, "action", 20);
            if (!Actions.Contains(action)) return;
            if (_choice.TryGetValue(phone.Id, out var old) && old == action) return;
            _choice[phone.Id] = action;
            Log.Write($"When '{phone.Name}' leaves: {action}");
        };
        server.PhoneConnected += _ => Cancel("a phone came back");
        server.PhoneDisconnected += OnDisconnected;
        // Connections drop while the PC sleeps: never treat that as the phone leaving.
        SystemEvents.PowerModeChanged += (_, e) =>
        {
            if (e.Mode == PowerModes.Suspend)
            {
                lock (_lock) _ignoreUntil = DateTime.MaxValue;
                Cancel("the PC is going to sleep");
            }
            else if (e.Mode == PowerModes.Resume)
            {
                lock (_lock) _ignoreUntil = DateTime.UtcNow.AddMinutes(3);
            }
        };
    }

    private void OnDisconnected(ConnectedPhone phone)
    {
        if (phone.SaidBye || phone.IsBrowser) return;
        if (!_choice.TryGetValue(phone.Id, out var action) || action == "none") return;
        CancellationTokenSource cts;
        lock (_lock)
        {
            if (DateTime.UtcNow < _ignoreUntil) return;
            _pending?.Cancel();
            _pending = cts = new CancellationTokenSource();
        }
        Log.Write($"Lost '{phone.Name}'; will {action} in {Grace.TotalSeconds:0} s unless it comes back or still answers on the network");
        _ = Task.Run(async () =>
        {
            try
            {
                if (await StillHereAsync(phone, cts.Token)) return;
            }
            catch (OperationCanceledException) { return; }
            if (_server.Connected.Any(p => p.Id == phone.Id)) return;
            Act(phone.Name, action, cts.Token);
        });
    }

    /// <summary>
    /// Waits out <see cref="Grace"/>, pinging the phone every few seconds. Leaving means the phone left the
    /// Wi-Fi: if it still answers, only the connection dropped (Android stopped PadLink, a hiccup), so
    /// nothing happens. Nor if this PC itself is off the network.
    /// </summary>
    private async Task<bool> StillHereAsync(ConnectedPhone phone, CancellationToken ct)
    {
        IPAddress? address = IPEndPoint.TryParse(phone.Remote, out var ep) ? ep.Address : null;
        var until = DateTime.UtcNow + Grace;
        using var ping = new Ping();
        while (DateTime.UtcNow < until)
        {
            if (address is not null)
            {
                try
                {
                    var reply = await ping.SendPingAsync(address, 1500);
                    if (reply.Status == IPStatus.Success)
                    {
                        Cancel($"'{phone.Name}' still answers on the network: only the connection dropped");
                        return true;
                    }
                }
                catch (PingException) { }
            }
            await Task.Delay(TimeSpan.FromSeconds(4), ct);
        }
        if (!OnNetwork())
        {
            Cancel("this PC is off the network itself");
            return true;
        }
        return false;
    }

    /// <summary>This PC still has a working network connection with a gateway.</summary>
    private static bool OnNetwork()
    {
        try
        {
            return NetworkInterface.GetAllNetworkInterfaces().Any(n =>
                n.OperationalStatus == OperationalStatus.Up && n.NetworkInterfaceType != NetworkInterfaceType.Loopback &&
                n.GetIPProperties().GatewayAddresses.Any(g => !g.Address.Equals(IPAddress.Any) && !g.Address.Equals(IPAddress.IPv6Any)));
        }
        catch (NetworkInformationException) { return true; }
    }

    private void Cancel(string why)
    {
        CountdownForm? form;
        lock (_lock)
        {
            if (_pending is null) return;
            _pending.Cancel();
            _pending = null;
            form = _countdown;
            _countdown = null;
        }
        Log.Write($"Walk-away action cancelled: {why}");
        if (form is not null) _onUi(() => form.Close());
    }

    private void Act(string phoneName, string action, CancellationToken ct)
    {
        if ((action == "sleep" || action == "shutdown") && !_settings.AllowPowerControl)
        {
            // Power controls are turned off on this PC: locking is still safe.
            Log.Write($"'{action}' isn't allowed (power controls are off); locking instead");
            action = "lock";
        }
        if (action == "lock")
        {
            Log.Write($"'{phoneName}' left: locking");
            PowerHandler.Perform("lock");
            return;
        }
        _onUi(() =>
        {
            if (ct.IsCancellationRequested) return;
            var verb = action == "sleep" ? "Going to sleep" : "Shutting down";
            var form = new CountdownForm($"{phoneName} left. {verb} in", CountdownSeconds, action == "sleep" ? "Sleep now" : "Shut down now");
            lock (_lock) _countdown = form;
            ct.Register(() => _onUi(() => { if (!form.IsDisposed) form.Close(); }));
            form.Finished += now =>
            {
                lock (_lock) { if (_countdown == form) _countdown = null; }
                if (!now || ct.IsCancellationRequested) { Log.Write("Walk-away action cancelled on the PC"); return; }
                Log.Write($"'{phoneName}' left: {action}");
                PowerHandler.Perform(action, force: false);
            };
            form.Show();
        });
    }
}

/// <summary>A small always-on-top countdown in the corner: "Shutting down in 30 s" with Cancel.</summary>
internal sealed class CountdownForm : Form
{
    private readonly System.Windows.Forms.Timer _timer = new() { Interval = 1000 };
    private readonly Label _label;
    private readonly string _text;
    private int _left;
    private bool _done;

    /// <summary>True: time ran out or "now" was clicked. False: cancelled.</summary>
    public event Action<bool>? Finished;

    public CountdownForm(string text, int seconds, string nowLabel)
    {
        _text = text;
        _left = seconds;
        Text = "PadLink";
        FormBorderStyle = FormBorderStyle.FixedToolWindow;
        StartPosition = FormStartPosition.Manual;
        TopMost = true;
        ShowInTaskbar = false;
        AutoSize = true;
        AutoSizeMode = AutoSizeMode.GrowAndShrink;
        AutoScaleMode = AutoScaleMode.Dpi;
        Font = new Font("Segoe UI", 11f);

        var layout = new TableLayoutPanel { AutoSize = true, ColumnCount = 2, Padding = new Padding(14), Dock = DockStyle.Fill };
        _label = new Label { AutoSize = true, Margin = new Padding(0, 0, 0, 12), Font = new Font("Segoe UI", 12f, FontStyle.Bold) };
        layout.Controls.Add(_label, 0, 0);
        layout.SetColumnSpan(_label, 2);
        var cancel = new Button { Text = "Cancel", AutoSize = true, Padding = new Padding(10, 4, 10, 4) };
        var now = new Button { Text = nowLabel, AutoSize = true, Padding = new Padding(10, 4, 10, 4) };
        cancel.Click += (_, _) => Finish(false);
        now.Click += (_, _) => Finish(true);
        layout.Controls.Add(cancel, 0, 1);
        layout.Controls.Add(now, 1, 1);
        Controls.Add(layout);
        AcceptButton = cancel;
        CancelButton = cancel;

        _timer.Tick += (_, _) =>
        {
            if (--_left <= 0) Finish(true);
            else UpdateText();
        };
        UpdateText();
        Load += (_, _) =>
        {
            var area = Screen.PrimaryScreen?.WorkingArea ?? new Rectangle(0, 0, 800, 600);
            Location = new Point(area.Right - Width - 16, area.Bottom - Height - 16);
            _timer.Start();
            Activate();
        };
        FormClosed += (_, _) =>
        {
            _timer.Dispose();
            if (!_done) { _done = true; Finished?.Invoke(false); }
        };
    }

    private void UpdateText() => _label.Text = $"{_text} {_left} s";

    private void Finish(bool now)
    {
        if (_done) return;
        _done = true;
        _timer.Stop();
        Finished?.Invoke(now);
        Close();
    }
}
