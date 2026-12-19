using System.Runtime.InteropServices;

namespace PadLink.Pc.Input;

/// <summary>Thin wrapper over Win32 SendInput.</summary>
internal static class NativeInput
{
    public const uint MOUSEEVENTF_MOVE = 0x0001;
    public const uint MOUSEEVENTF_LEFTDOWN = 0x0002;
    public const uint MOUSEEVENTF_LEFTUP = 0x0004;
    public const uint MOUSEEVENTF_RIGHTDOWN = 0x0008;
    public const uint MOUSEEVENTF_RIGHTUP = 0x0010;
    public const uint MOUSEEVENTF_MIDDLEDOWN = 0x0020;
    public const uint MOUSEEVENTF_MIDDLEUP = 0x0040;
    public const uint MOUSEEVENTF_WHEEL = 0x0800;
    public const uint MOUSEEVENTF_HWHEEL = 0x1000;

    public const uint KEYEVENTF_EXTENDEDKEY = 0x0001;
    public const uint KEYEVENTF_KEYUP = 0x0002;
    public const uint KEYEVENTF_UNICODE = 0x0004;

    private const uint INPUT_MOUSE = 0;
    private const uint INPUT_KEYBOARD = 1;
    private const uint MAPVK_VK_TO_VSC = 0;
    private const int SM_SWAPBUTTON = 23;

    [StructLayout(LayoutKind.Sequential)]
    private struct INPUT
    {
        public uint type;
        public InputUnion U;
    }

    [StructLayout(LayoutKind.Explicit)]
    private struct InputUnion
    {
        [FieldOffset(0)] public MOUSEINPUT mi;
        [FieldOffset(0)] public KEYBDINPUT ki; // keeps the union the right size; used from step 4
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct MOUSEINPUT
    {
        public int dx;
        public int dy;
        public int mouseData;
        public uint dwFlags;
        public uint time;
        public IntPtr dwExtraInfo;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct KEYBDINPUT
    {
        public ushort wVk;
        public ushort wScan;
        public uint dwFlags;
        public uint time;
        public IntPtr dwExtraInfo;
    }

    [DllImport("user32.dll", SetLastError = true)]
    private static extern uint SendInput(uint nInputs, INPUT[] pInputs, int cbSize);

    [DllImport("user32.dll")]
    private static extern int GetSystemMetrics(int nIndex);

    [DllImport("user32.dll")]
    private static extern uint MapVirtualKeyW(uint uCode, uint uMapType);

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    private static extern short VkKeyScanW(char ch);

    /// <summary>
    /// The key and shift state that types <paramref name="ch"/> on the current keyboard layout,
    /// or null if no key does. Shift state bits: 1 = Shift, 2 = Ctrl, 4 = Alt.
    /// </summary>
    public static (ushort Vk, int Shift)? KeyFor(char ch)
    {
        short r = VkKeyScanW(ch);
        if (r == -1) return null;
        return ((ushort)(r & 0xFF), (r >> 8) & 0xFF);
    }

    /// <summary>A key press or release, by virtual-key code.</summary>
    public static Key VirtualKey(ushort vk, bool up, bool extended = false) =>
        new(vk, (ushort)MapVirtualKeyW(vk, MAPVK_VK_TO_VSC),
            (up ? KEYEVENTF_KEYUP : 0) | (extended ? KEYEVENTF_EXTENDEDKEY : 0));

    /// <summary>Types one UTF-16 code unit, whatever the keyboard layout.</summary>
    public static Key Unicode(char ch, bool up) => new(0, ch, KEYEVENTF_UNICODE | (up ? KEYEVENTF_KEYUP : 0));

    public readonly record struct Key(ushort Vk, ushort Scan, uint Flags);

    /// <summary>
    /// Development only (<c>--dry-run-input</c>): log input instead of injecting it, so the
    /// pipeline can be tested without touching whatever app has focus.
    /// </summary>
    public static bool DryRun { get; set; }

    /// <summary>Readable form of key events, e.g. "Ctrl↓ C↓ C↑ Ctrl↑" or "'h'".</summary>
    public static string Describe(IReadOnlyList<Key> keys) => string.Join(" ", keys
        .Where(k => (k.Flags & KEYEVENTF_UNICODE) == 0 || (k.Flags & KEYEVENTF_KEYUP) == 0)
        .Select(k => (k.Flags & KEYEVENTF_UNICODE) != 0
            ? $"'{(char)k.Scan}'"
            : $"{(System.Windows.Forms.Keys)k.Vk}{((k.Flags & KEYEVENTF_KEYUP) != 0 ? "↑" : "↓")}"));

    /// <summary>Sends key events in one batch, so other input can't land in the middle.</summary>
    public static bool Keys(IReadOnlyList<Key> keys)
    {
        if (keys.Count == 0) return true;
        if (DryRun)
        {
            Log.Write($"[dry-run] keys: {Describe(keys)}");
            return true;
        }
        var inputs = new INPUT[keys.Count];
        for (int i = 0; i < keys.Count; i++)
        {
            inputs[i] = new INPUT
            {
                type = INPUT_KEYBOARD,
                U = new InputUnion { ki = new KEYBDINPUT { wVk = keys[i].Vk, wScan = keys[i].Scan, dwFlags = keys[i].Flags } },
            };
        }
        return SendInput((uint)inputs.Length, inputs, Marshal.SizeOf<INPUT>()) == inputs.Length;
    }

    /// <summary>True if the user swapped the primary and secondary mouse buttons in Windows settings.</summary>
    public static bool ButtonsSwapped => GetSystemMetrics(SM_SWAPBUTTON) != 0;

    /// <summary>Sends one mouse event. Returns false if Windows blocked it (e.g. the lock screen).</summary>
    public static bool Mouse(uint flags, int dx = 0, int dy = 0, int data = 0)
    {
        if (DryRun)
        {
            if (flags != MOUSEEVENTF_MOVE) Log.Write($"[dry-run] mouse flags=0x{flags:X} data={data}");
            return true;
        }
        var input = new INPUT
        {
            type = INPUT_MOUSE,
            U = new InputUnion { mi = new MOUSEINPUT { dx = dx, dy = dy, mouseData = data, dwFlags = flags } },
        };
        return SendInput(1, [input], Marshal.SizeOf<INPUT>()) == 1;
    }
}
