using System.Text.Json;
using PadLink.Pc.Net;
using static PadLink.Pc.Input.NativeInput;

namespace PadLink.Pc.Input;

/// <summary>
/// Types text and presses keys sent by connected phones. See docs/PROTOCOL.md, "Step 4".
/// </summary>
internal sealed class KeyboardHandler
{
    private const int MaxText = 2000;

    private const ushort VK_BACK = 0x08, VK_TAB = 0x09, VK_RETURN = 0x0D, VK_SHIFT = 0x10, VK_CONTROL = 0x11,
        VK_MENU = 0x12, VK_ESCAPE = 0x1B, VK_SPACE = 0x20, VK_LWIN = 0x5B, VK_F1 = 0x70;

    // name -> (virtual key, needs the "extended" flag)
    private static readonly Dictionary<string, (ushort Vk, bool Extended)> Named = new()
    {
        ["backspace"] = (VK_BACK, false),
        ["tab"] = (VK_TAB, false),
        ["enter"] = (VK_RETURN, false),
        ["escape"] = (VK_ESCAPE, false),
        ["space"] = (VK_SPACE, false),
        ["pageup"] = (0x21, true),
        ["pagedown"] = (0x22, true),
        ["end"] = (0x23, true),
        ["home"] = (0x24, true),
        ["left"] = (0x25, true),
        ["up"] = (0x26, true),
        ["right"] = (0x27, true),
        ["down"] = (0x28, true),
        ["insert"] = (0x2D, true),
        ["delete"] = (0x2E, true),
        ["printscreen"] = (0x2C, true),
        ["menu"] = (0x5D, true),
        ["win"] = (VK_LWIN, true),
    };

    // Modifier name -> (virtual key, extended, VkKeyScan shift bit)
    private static readonly (string Name, ushort Vk, bool Extended, int Bit)[] Modifiers =
    [
        ("ctrl", VK_CONTROL, false, 2),
        ("alt", VK_MENU, false, 4),
        ("shift", VK_SHIFT, false, 1),
        ("win", VK_LWIN, true, 0),
    ];

    static KeyboardHandler()
    {
        for (int i = 1; i <= 12; i++) Named[$"f{i}"] = ((ushort)(VK_F1 + i - 1), false);
    }

    private int _blockedLogged;

    public KeyboardHandler(ControlServer server) => server.MessageReceived += OnMessage;

    private void OnMessage(ConnectedPhone phone, JsonElement message)
    {
        switch (Json.Type(message))
        {
            case "text":
                if (message.TryGetProperty("text", out var t) && t.ValueKind == JsonValueKind.String)
                    Send(TypeText(t.GetString()!));
                break;
            case "key":
                if (message.TryGetProperty("key", out var k) && k.ValueKind == JsonValueKind.String)
                    Send(PressKey(k.GetString()!, ReadMods(message)));
                break;
        }
    }

    /// <summary>Key events that type <paramref name="text"/>. Newlines and tabs become Enter and Tab.</summary>
    internal static List<Key> TypeText(string text)
    {
        if (text.Length > MaxText) text = text[..MaxText];
        var keys = new List<Key>(text.Length * 2);
        foreach (char ch in text)
        {
            switch (ch)
            {
                case '\r': break;
                case '\n': Tap(keys, VK_RETURN); break;
                case '\t': Tap(keys, VK_TAB); break;
                default:
                    if (char.IsControl(ch)) break;
                    keys.Add(Unicode(ch, up: false));
                    keys.Add(Unicode(ch, up: true));
                    break;
            }
        }
        return keys;
    }

    /// <summary>
    /// Key events for one key press with modifiers held, e.g. ("c", {ctrl}) for Ctrl+C.
    /// <paramref name="key"/> is a name from the protocol table or a single character.
    /// </summary>
    internal static List<Key> PressKey(string key, HashSet<string> mods)
    {
        var keys = new List<Key>();
        ushort vk;
        bool extended = false;
        if (Named.TryGetValue(key.ToLowerInvariant(), out var named))
        {
            (vk, extended) = named;
        }
        else if (key.Length == 1 && KeyFor(key[0]) is { } found)
        {
            vk = found.Vk;
            // Characters that need Shift (or AltGr) on this layout, like "?" or "@", get it added.
            foreach (var m in Modifiers)
                if ((found.Shift & m.Bit) != 0) mods.Add(m.Name);
        }
        else
        {
            // Not on this keyboard layout: type it as text (modifiers can't apply).
            return key.Length is > 0 and <= 2 ? TypeText(key) : keys;
        }

        var held = Modifiers.Where(m => mods.Contains(m.Name) && m.Vk != vk).ToList();
        foreach (var m in held) keys.Add(VirtualKey(m.Vk, up: false, m.Extended));
        Tap(keys, vk, extended);
        for (int i = held.Count - 1; i >= 0; i--) keys.Add(VirtualKey(held[i].Vk, up: true, held[i].Extended));
        return keys;
    }

    private static HashSet<string> ReadMods(JsonElement message)
    {
        var mods = new HashSet<string>();
        if (message.TryGetProperty("mods", out var m) && m.ValueKind == JsonValueKind.Array)
        {
            foreach (var item in m.EnumerateArray())
                if (item.GetString() is "ctrl" or "alt" or "shift" or "win") mods.Add(item.GetString()!);
        }
        return mods;
    }

    private static void Tap(List<Key> keys, ushort vk, bool extended = false)
    {
        keys.Add(VirtualKey(vk, up: false, extended));
        keys.Add(VirtualKey(vk, up: true, extended));
    }

    private void Send(List<Key> keys)
    {
        if (!Keys(keys) && Interlocked.Exchange(ref _blockedLogged, 1) == 0)
            Log.Write("Windows blocked injected key input (lock screen or a secure desktop?)");
    }
}
