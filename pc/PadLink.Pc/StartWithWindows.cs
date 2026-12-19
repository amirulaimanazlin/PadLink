using Microsoft.Win32;

namespace PadLink.Pc;

/// <summary>
/// "Start with Windows": a value under HKCU\...\Run (this user only, no admin needed) that starts
/// this exe at sign-in. Turned off by default.
/// </summary>
internal static class StartWithWindows
{
    private const string RunKey = @"Software\Microsoft\Windows\CurrentVersion\Run";
    private const string ValueName = "PadLink";

    private static string Command => $"\"{Environment.ProcessPath}\"";

    /// <summary>On, and pointing at this copy of PadLink.</summary>
    public static bool IsOn
    {
        get
        {
            try
            {
                using var key = Registry.CurrentUser.OpenSubKey(RunKey);
                return string.Equals(key?.GetValue(ValueName) as string, Command, StringComparison.OrdinalIgnoreCase);
            }
            catch (Exception)
            {
                return false;
            }
        }
    }

    /// <summary>Returns false (and logs) if the setting couldn't be changed.</summary>
    public static bool Set(bool on)
    {
        try
        {
            using var key = Registry.CurrentUser.CreateSubKey(RunKey);
            if (on) key.SetValue(ValueName, Command);
            else key.DeleteValue(ValueName, throwOnMissingValue: false);
            Log.Write($"Start with Windows turned {(on ? "on" : "off")}");
            return true;
        }
        catch (Exception ex)
        {
            Log.Write($"Changing \"Start with Windows\" failed: {ex.Message}");
            return false;
        }
    }
}
