using System.Text.Json;

namespace PadLink.Pc;

/// <summary>User settings, stored in %APPDATA%\PadLink\settings.json.</summary>
internal sealed class AppSettings
{
    private static readonly string FilePath = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "PadLink", "settings.json");

    /// <summary>Whether paired phones may lock, sleep, sign out, restart or shut down this PC.</summary>
    public bool AllowPowerControl { get; set; } = true;
    /// <summary>Paired phones may take a still picture of the screen (Screen tab).</summary>
    public bool AllowScreenPeek { get; set; } = true;
    /// <summary>Explorer's right-click "Send to › Phone (PadLink)".</summary>
    public bool SendToMenu { get; set; } = true;

    /// <summary>VB-CABLE's extra 16ch devices were turned off once (not again, in case the person turns them back on).</summary>
    public bool ExtraCablesHidden { get; set; }

    /// <summary>Phones (by id) that have had their one-time "connected" notification.</summary>
    public List<string> NotifiedPhones { get; set; } = [];

    /// <summary>False until phones paired before that notification became one-time were added to <see cref="NotifiedPhones"/>.</summary>
    public bool NotifiedPhonesSeeded { get; set; }

    public static AppSettings Load()
    {
        try
        {
            if (File.Exists(FilePath))
                return JsonSerializer.Deserialize<AppSettings>(File.ReadAllText(FilePath)) ?? new AppSettings();
        }
        catch (Exception ex) when (ex is IOException or JsonException or UnauthorizedAccessException)
        {
            Log.Write($"Couldn't read settings, using defaults: {ex.Message}");
        }
        return new AppSettings();
    }

    public void Save()
    {
        try
        {
            Directory.CreateDirectory(Path.GetDirectoryName(FilePath)!);
            var tmp = FilePath + ".tmp";
            File.WriteAllText(tmp, JsonSerializer.Serialize(this, new JsonSerializerOptions { WriteIndented = true }));
            File.Move(tmp, FilePath, overwrite: true);
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException)
        {
            Log.Write($"Couldn't save settings: {ex.Message}");
        }
    }
}
