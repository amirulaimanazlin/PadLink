using System.Net.Sockets;
using System.Net.WebSockets;
using System.Text.Json;

namespace PadLink.Pc.Net;

/// <summary>
/// Carries whole protocol frames. The phone app uses length-prefixed frames over TCP; the web
/// version uses one WebSocket message per frame. Pairing and sessions don't care which.
/// </summary>
internal interface IFrameTransport : IDisposable
{
    string Remote { get; }
    Task<byte[]> ReadFrameAsync(CancellationToken ct);
    Task WriteFrameAsync(ReadOnlyMemory<byte> payload, CancellationToken ct);
}

internal static class FrameTransportExtensions
{
    public static Task WriteJsonAsync(this IFrameTransport t, object message, CancellationToken ct) =>
        t.WriteFrameAsync(JsonSerializer.SerializeToUtf8Bytes(message), ct);

    public static async Task<JsonElement> ReadJsonAsync(this IFrameTransport t, CancellationToken ct) =>
        Framing.ParseJson(await t.ReadFrameAsync(ct));
}

/// <summary>The phone app's TCP connection: 4-byte length + payload frames.</summary>
internal sealed class TcpFrameTransport : IFrameTransport
{
    private readonly TcpClient _client;
    private readonly NetworkStream _stream;

    public TcpFrameTransport(TcpClient client)
    {
        _client = client;
        _client.NoDelay = true;
        _stream = client.GetStream();
        Remote = client.Client.RemoteEndPoint?.ToString() ?? "?";
    }

    public string Remote { get; }
    public Task<byte[]> ReadFrameAsync(CancellationToken ct) => Framing.ReadFrameAsync(_stream, ct);
    public Task WriteFrameAsync(ReadOnlyMemory<byte> payload, CancellationToken ct) => Framing.WriteFrameAsync(_stream, payload, ct);
    public void Dispose() => _client.Close();
}

/// <summary>The web version's connection: one binary WebSocket message per frame.</summary>
internal sealed class WebSocketFrameTransport : IFrameTransport
{
    private readonly WebSocket _socket;
    private readonly IDisposable _underlying;
    private readonly SemaphoreSlim _writeLock = new(1, 1);

    public WebSocketFrameTransport(WebSocket socket, IDisposable underlying, string remote)
    {
        _socket = socket;
        _underlying = underlying;
        Remote = remote;
    }

    public string Remote { get; }

    public async Task<byte[]> ReadFrameAsync(CancellationToken ct)
    {
        var buffer = new byte[Protocol.MaxFrame];
        int length = 0;
        while (true)
        {
            if (length == buffer.Length) throw new InvalidDataException("Frame too long");
            var result = await _socket.ReceiveAsync(buffer.AsMemory(length), ct);
            if (result.MessageType == WebSocketMessageType.Close) throw new EndOfStreamException("WebSocket closed");
            if (result.MessageType != WebSocketMessageType.Binary) throw new InvalidDataException("Expected a binary message");
            length += result.Count;
            if (result.EndOfMessage) return buffer[..length];
        }
    }

    public async Task WriteFrameAsync(ReadOnlyMemory<byte> payload, CancellationToken ct)
    {
        await _writeLock.WaitAsync(ct);
        try
        {
            await _socket.SendAsync(payload, WebSocketMessageType.Binary, endOfMessage: true, ct);
        }
        finally
        {
            _writeLock.Release();
        }
    }

    public void Dispose()
    {
        _socket.Abort();
        _socket.Dispose();
        _underlying.Dispose();
    }
}
