using System.Text.Json;

namespace PadLink.Pc;

/// <summary>Stable identity of this PC, persisted in %APPDATA%\PadLink\device.json.</summary>
internal sealed record DeviceIdentity(string Id, string Name)
{
    private static readonly string FilePath = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "PadLink", "device.json");

    public static DeviceIdentity LoadOrCreate()
    {
        try
        {
            if (File.Exists(FilePath))
            {
                var loaded = JsonSerializer.Deserialize<DeviceIdentity>(File.ReadAllText(FilePath));
                if (loaded is { Id.Length: > 0, Name.Length: > 0 }) return loaded;
            }
        }
        catch (Exception ex) when (ex is IOException or JsonException or UnauthorizedAccessException)
        {
            // Corrupt or unreadable: fall through and regenerate.
        }

        var created = new DeviceIdentity(Guid.NewGuid().ToString("N"), Environment.MachineName);
        try
        {
            Directory.CreateDirectory(Path.GetDirectoryName(FilePath)!);
            File.WriteAllText(FilePath, JsonSerializer.Serialize(created, new JsonSerializerOptions { WriteIndented = true }));
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException)
        {
            // Still usable for this session, just not persisted.
        }
        return created;
    }
}
