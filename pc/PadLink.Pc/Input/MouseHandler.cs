using System.Collections.Concurrent;
using System.Text.Json;
using PadLink.Pc.Net;

namespace PadLink.Pc.Input;

/// <summary>
/// Turns trackpad messages from connected phones into real mouse input.
/// See docs/PROTOCOL.md, "Step 3".
/// </summary>
internal sealed class MouseHandler
{
    private const int MaxMove = 4000;      // px per message
    private const int MaxScroll = 120 * 20; // wheel units per message

    // Buttons each phone is holding down, so they can be released if it disconnects mid-drag.
    private readonly ConcurrentDictionary<string, HashSet<string>> _held = new();
    private int _blockedLogged;

    public MouseHandler(ControlServer server)
    {
        server.MessageReceived += OnMessage;
        server.PhoneDisconnected += phone => ReleaseAll(phone.Id);
    }

    private void OnMessage(ConnectedPhone phone, JsonElement message)
    {
        switch (Json.Type(message))
        {
            case "move":
            {
                int dx = Clamp(Int(message, "dx"), MaxMove), dy = Clamp(Int(message, "dy"), MaxMove);
                if (dx != 0 || dy != 0) Send(NativeInput.MOUSEEVENTF_MOVE, dx, dy);
                break;
            }
            case "scroll":
            {
                int dy = Clamp(Int(message, "dy"), MaxScroll), dx = Clamp(Int(message, "dx"), MaxScroll);
                if (dy != 0) Send(NativeInput.MOUSEEVENTF_WHEEL, data: dy);
                if (dx != 0) Send(NativeInput.MOUSEEVENTF_HWHEEL, data: dx);
                break;
            }
            case "click":
            {
                var button = ButtonName(message);
                if (button is null) break;
                Press(button, down: true);
                Press(button, down: false);
                break;
            }
            case "button":
            {
                var button = ButtonName(message);
                if (button is null) break;
                bool down = message.TryGetProperty("down", out var d) && d.ValueKind == JsonValueKind.True;
                var held = _held.GetOrAdd(phone.Id, _ => new HashSet<string>());
                lock (held)
                {
                    // Ignore repeats so a lost "up" can't leave Windows and us out of step.
                    if (down ? !held.Add(button) : !held.Remove(button)) break;
                }
                Press(button, down);
                break;
            }
        }
    }

    private void ReleaseAll(string phoneId)
    {
        if (!_held.TryRemove(phoneId, out var held)) return;
        string[] buttons;
        lock (held) buttons = held.ToArray();
        foreach (var button in buttons) Press(button, down: false);
    }

    private void Press(string button, bool down)
    {
        // "left" means the primary button: honour "swap mouse buttons" in Windows settings.
        if (NativeInput.ButtonsSwapped && button is "left" or "right") button = button == "left" ? "right" : "left";
        uint flags = (button, down) switch
        {
            ("left", true) => NativeInput.MOUSEEVENTF_LEFTDOWN,
            ("left", false) => NativeInput.MOUSEEVENTF_LEFTUP,
            ("right", true) => NativeInput.MOUSEEVENTF_RIGHTDOWN,
            ("right", false) => NativeInput.MOUSEEVENTF_RIGHTUP,
            ("middle", true) => NativeInput.MOUSEEVENTF_MIDDLEDOWN,
            _ => NativeInput.MOUSEEVENTF_MIDDLEUP,
        };
        Send(flags);
    }

    private void Send(uint flags, int dx = 0, int dy = 0, int data = 0)
    {
        if (!NativeInput.Mouse(flags, dx, dy, data) && Interlocked.Exchange(ref _blockedLogged, 1) == 0)
            Log.Write("Windows blocked injected mouse input (lock screen or a secure desktop?)");
    }

    private static string? ButtonName(JsonElement message) =>
        message.TryGetProperty("button", out var b) && b.GetString() is "left" or "right" or "middle"
            ? b.GetString()
            : null;

    private static int Int(JsonElement message, string name) =>
        message.TryGetProperty(name, out var v) && v.TryGetInt32(out var i) ? i : 0;

    private static int Clamp(int value, int max) => Math.Clamp(value, -max, max);
}
