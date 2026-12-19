using System.Buffers.Binary;
using System.Text.Json;

namespace PadLink.Pc.Net;

/// <summary>Length-prefixed frames: 4-byte big-endian length, then the payload.</summary>
internal static class Framing
{
    public static async Task WriteFrameAsync(Stream stream, ReadOnlyMemory<byte> payload, CancellationToken ct)
    {
        // One buffer so header + payload usually go out in a single TCP segment.
        var frame = new byte[4 + payload.Length];
        BinaryPrimitives.WriteInt32BigEndian(frame, payload.Length);
        payload.CopyTo(frame.AsMemory(4));
        await stream.WriteAsync(frame, ct);
        await stream.FlushAsync(ct);
    }

    public static async Task<byte[]> ReadFrameAsync(Stream stream, CancellationToken ct)
    {
        var header = new byte[4];
        await stream.ReadExactlyAsync(header, ct);
        int length = BinaryPrimitives.ReadInt32BigEndian(header);
        if (length < 0 || length > Protocol.MaxFrame) throw new InvalidDataException($"Bad frame length {length}");
        var payload = new byte[length];
        await stream.ReadExactlyAsync(payload, ct);
        return payload;
    }

    public static Task WriteJsonAsync(Stream stream, object message, CancellationToken ct) =>
        WriteFrameAsync(stream, JsonSerializer.SerializeToUtf8Bytes(message), ct);

    public static async Task<JsonElement> ReadJsonAsync(Stream stream, CancellationToken ct) =>
        ParseJson(await ReadFrameAsync(stream, ct));

    public static JsonElement ParseJson(byte[] utf8)
    {
        using var doc = JsonDocument.Parse(utf8);
        if (doc.RootElement.ValueKind != JsonValueKind.Object) throw new InvalidDataException("Expected a JSON object");
        return doc.RootElement.Clone();
    }
}

/// <summary>Strict accessors for incoming JSON messages.</summary>
internal static class Json
{
    public static string Type(JsonElement e) =>
        e.TryGetProperty("type", out var t) && t.ValueKind == JsonValueKind.String ? t.GetString()! : "";

    public static string Str(JsonElement e, string name, int maxLength = 200)
    {
        if (!e.TryGetProperty(name, out var v) || v.ValueKind != JsonValueKind.String)
            throw new InvalidDataException($"Missing '{name}'");
        var s = v.GetString()!;
        return s.Length > maxLength ? s[..maxLength] : s;
    }

    public static byte[] Bytes(JsonElement e, string name, int expectedLength)
    {
        var bytes = Convert.FromBase64String(Str(e, name, 4096));
        if (bytes.Length != expectedLength) throw new InvalidDataException($"'{name}' must be {expectedLength} bytes");
        return bytes;
    }

    public static void Expect(JsonElement e, string type)
    {
        if (Type(e) != type) throw new InvalidDataException($"Expected '{type}', got '{Type(e)}'");
    }

    public static string B64(byte[] bytes) => Convert.ToBase64String(bytes);
}
