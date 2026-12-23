using System.Text.Json;
using Microsoft.Win32;
using PadLink.Pc.Net;

namespace PadLink.Pc.Power;

/// <summary>
/// "Shut down in 30 minutes" from a phone: <c>shutdown_timer {minutes}</c> starts it (or changes it; 0
/// cancels). The PC keeps the time, so it goes on when the phone disconnects. For the last minute a
/// countdown shows on the PC, where it can be cancelled. Every phone gets <c>shutdown_timer_status</c>
/// on connect and on every change. See docs/PROTOCOL.md, "Shutdown timer".
/// </summary>
internal sealed class ShutdownTimer
{
    public const int MaxMinutes = 24 * 60;
    private const int CountdownSeconds = 60;
    /// <summary>This far past the time means the PC was asleep: don't shut down whoever just woke it.</summary>
    private static readonly TimeSpan Missed = TimeSpan.FromSeconds(30);

    private readonly ControlServer _server;
    private readonly AppSettings _settings;
    private readonly Action<Action> _onUi;
    private readonly System.Threading.Timer _tick;
    private readonly object _lock = new();
    private DateTime? _endsAt; // UTC
    private CountdownForm? _countdown; // UI thread only

    public ShutdownTimer(ControlServer server, AppSettings settings, Action<Action> onUi)
    {
        _server = server;
        _settings = settings;
        _onUi = onUi;
        _tick = new System.Threading.Timer(_ => _onUi(Tick), null, Timeout.Infinite, Timeout.Infinite);
        server.MessageReceived += (phone, message) =>
        {
            if (Json.Type(message) != "shutdown_timer") return;
            if (!message.TryGetProperty("minutes", out var m) || m.ValueKind != JsonValueKind.Number || !m.TryGetInt32(out int minutes)) return;
            if (minutes > 0 && !_settings.AllowPowerControl)
            {
                Log.Write($"Shutdown timer from '{phone.Name}' refused (turned off in settings)");
                _ = SendAsync(phone, new { type = "power_refused", action = "shutdown" });
                return;
            }
            if (minutes <= 0) Cancel($"by '{phone.Name}'");
            else Start(minutes, phone.Name);
        };
        server.PhoneConnected += phone => _ = SendAsync(phone, Status());
        SystemEvents.PowerModeChanged += (_, e) =>
        {
            if (e.Mode == PowerModes.Resume) _onUi(Tick);
        };
    }

    /// <summary>When the PC will shut down, or null.</summary>
    public DateTime? EndsAt { get { lock (_lock) return _endsAt; } }

    public void Start(int minutes, string who)
    {
        minutes = Math.Clamp(minutes, 1, MaxMinutes);
        lock (_lock) _endsAt = DateTime.UtcNow.AddMinutes(minutes);
        Log.Write($"Shutdown timer: {minutes} min, set by '{who}'");
        _onUi(CloseCountdown); // it was in its last minute: starts over
        _tick.Change(TimeSpan.Zero, TimeSpan.FromSeconds(1));
        Broadcast();
    }

    public void Cancel(string why)
    {
        lock (_lock)
        {
            if (_endsAt is null) return;
            _endsAt = null;
        }
        _tick.Change(Timeout.Infinite, Timeout.Infinite);
        Log.Write($"Shutdown timer cancelled {why}");
        _onUi(CloseCountdown);
        Broadcast();
    }

    /// <summary>Once a second on the UI thread.</summary>
    private void Tick()
    {
        if (EndsAt is not { } endsAt) return;
        var left = endsAt - DateTime.UtcNow;
        if (left < -Missed)
        {
            Cancel("(the PC was asleep when it ran out)");
            return;
        }
        if (_countdown is not null || left.TotalSeconds > CountdownSeconds) return;

        var form = new CountdownForm("Shutdown timer: shutting down in", Math.Max(1, (int)Math.Ceiling(left.TotalSeconds)), "Shut down now");
        _countdown = form;
        form.Finished += now =>
        {
            if (_countdown != form) return; // closed because the phone cancelled or changed it
            _countdown = null;
            if (!now) { Cancel("on the PC"); return; }
            // The form counts seconds of its own; after a sleep it can be long past the time.
            if (EndsAt is not { } end || DateTime.UtcNow - end > Missed) { Cancel("(the PC was asleep when it ran out)"); return; }
            if (!_settings.AllowPowerControl) { Cancel("(power controls were turned off)"); return; }
            Cancel("(done: shutting down)");
            PowerHandler.Perform("shutdown");
        };
        form.Show();
    }

    private void CloseCountdown()
    {
        var form = _countdown;
        _countdown = null;
        if (form is { IsDisposed: false }) form.Close();
    }

    private object Status() => new
    {
        type = "shutdown_timer_status",
        secondsLeft = EndsAt is { } end ? Math.Max(0, (int)Math.Ceiling((end - DateTime.UtcNow).TotalSeconds)) : -1,
    };

    private void Broadcast()
    {
        var status = Status();
        foreach (var phone in _server.Connected) _ = SendAsync(phone, status);
    }

    private static async Task SendAsync(ConnectedPhone phone, object message)
    {
        try { await phone.SendAsync(message); }
        catch (Exception ex) when (ex is not OutOfMemoryException) { /* session ending */ }
    }
}
