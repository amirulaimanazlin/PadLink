using System.Buffers.Binary;
using System.Security.Cryptography;
using System.Text.Json;

namespace PadLink.Pc.Net;

/// <summary>
/// AES-256-GCM over length-prefixed frames. Each direction has its own key and a message
/// counter used as the nonce, so replayed, reordered or tampered frames fail to decrypt.
/// One reader at a time; sends are serialized.
/// </summary>
internal sealed class SecureChannel : IDisposable
{
    private const int TagLength = 16;

    private readonly Stream _stream;
    private readonly AesGcm _send;
    private readonly AesGcm _receive;
    private readonly SemaphoreSlim _writeLock = new(1, 1);
    private ulong _sendCounter;
    private ulong _receiveCounter;

    public SecureChannel(Stream stream, byte[] sendKey, byte[] receiveKey)
    {
        _stream = stream;
        _send = new AesGcm(sendKey, TagLength);
        _receive = new AesGcm(receiveKey, TagLength);
    }

    private static byte[] Nonce(ulong counter)
    {
        var nonce = new byte[12];
        BinaryPrimitives.WriteUInt64BigEndian(nonce.AsSpan(4), counter);
        return nonce;
    }

    public async Task SendAsync(byte[] plaintext, CancellationToken ct)
    {
        await _writeLock.WaitAsync(ct);
        try
        {
            var frame = new byte[plaintext.Length + TagLength];
            _send.Encrypt(Nonce(_sendCounter++), plaintext,
                frame.AsSpan(0, plaintext.Length), frame.AsSpan(plaintext.Length));
            await Framing.WriteFrameAsync(_stream, frame, ct);
        }
        finally
        {
            _writeLock.Release();
        }
    }

    public Task SendJsonAsync(object message, CancellationToken ct) =>
        SendAsync(JsonSerializer.SerializeToUtf8Bytes(message), ct);

    public async Task<byte[]> ReceiveAsync(CancellationToken ct)
    {
        var frame = await Framing.ReadFrameAsync(_stream, ct);
        if (frame.Length < TagLength) throw new InvalidDataException("Frame too short");
        var plaintext = new byte[frame.Length - TagLength];
        // Throws AuthenticationTagMismatchException on tampering / wrong key / replay.
        _receive.Decrypt(Nonce(_receiveCounter++), frame.AsSpan(0, plaintext.Length),
            frame.AsSpan(plaintext.Length), plaintext);
        return plaintext;
    }

    public async Task<JsonElement> ReceiveJsonAsync(CancellationToken ct) =>
        Framing.ParseJson(await ReceiveAsync(ct));

    public void Dispose()
    {
        _send.Dispose();
        _receive.Dispose();
        _writeLock.Dispose();
    }
}
