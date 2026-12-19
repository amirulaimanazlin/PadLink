using System.Security.Cryptography;
using System.Text.Json;

namespace PadLink.Pc;

internal sealed record PairedPhone(string Id, string Name, DateTime PairedAt);

/// <summary>
/// Phones this PC trusts, in %APPDATA%\PadLink\paired.json. Keys are encrypted with DPAPI,
/// so they're only readable by this Windows user on this PC.
/// </summary>
internal sealed class PairingStore
{
    private sealed record Entry(string Id, string Name, string ProtectedKey, DateTime PairedAt);

    private static readonly string FilePath = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "PadLink", "paired.json");
    private static readonly byte[] Entropy = "PadLink pairing key v1"u8.ToArray();

    private readonly object _gate = new();
    private List<Entry> _entries;

    public PairingStore() => _entries = Load();

    /// <summary>Raised on any thread after a phone is added or removed.</summary>
    public event Action? Changed;

    public IReadOnlyList<PairedPhone> List()
    {
        lock (_gate) return _entries.Select(e => new PairedPhone(e.Id, e.Name, e.PairedAt)).ToList();
    }

    public string? NameOf(string id)
    {
        lock (_gate) return _entries.FirstOrDefault(e => e.Id == id)?.Name;
    }

    public byte[]? GetKey(string id)
    {
        Entry? entry;
        lock (_gate) entry = _entries.FirstOrDefault(e => e.Id == id);
        if (entry is null) return null;
        try
        {
            return ProtectedData.Unprotect(Convert.FromBase64String(entry.ProtectedKey), Entropy, DataProtectionScope.CurrentUser);
        }
        catch (Exception ex) when (ex is CryptographicException or FormatException)
        {
            Log.Write($"Stored key for {entry.Name} is unreadable; treating as not paired");
            return null;
        }
    }

    public void Save(string id, string name, byte[] key)
    {
        var protectedKey = Convert.ToBase64String(ProtectedData.Protect(key, Entropy, DataProtectionScope.CurrentUser));
        lock (_gate)
        {
            _entries.RemoveAll(e => e.Id == id);
            _entries.Add(new Entry(id, name, protectedKey, DateTime.UtcNow));
            Persist();
        }
        Changed?.Invoke();
    }

    public void Remove(string id)
    {
        lock (_gate)
        {
            if (_entries.RemoveAll(e => e.Id == id) == 0) return;
            Persist();
        }
        Changed?.Invoke();
    }

    private static List<Entry> Load()
    {
        try
        {
            if (File.Exists(FilePath))
                return JsonSerializer.Deserialize<List<Entry>>(File.ReadAllText(FilePath)) ?? [];
        }
        catch (Exception ex) when (ex is IOException or JsonException or UnauthorizedAccessException)
        {
            Log.Write($"Couldn't read paired.json: {ex.Message}");
        }
        return [];
    }

    private void Persist()
    {
        try
        {
            Directory.CreateDirectory(Path.GetDirectoryName(FilePath)!);
            var tmp = FilePath + ".tmp";
            File.WriteAllText(tmp, JsonSerializer.Serialize(_entries, new JsonSerializerOptions { WriteIndented = true }));
            File.Move(tmp, FilePath, overwrite: true);
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException)
        {
            Log.Write($"Couldn't save paired.json: {ex.Message}");
        }
    }
}
