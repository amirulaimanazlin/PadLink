using System.Collections.Concurrent;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Text.Json;

namespace PadLink.Pc.Net;

/// <summary>A pairing in progress, shown to the user as a code window.</summary>
internal sealed class PairingPrompt
{
    private readonly CancellationTokenSource _cts;
    private int _finished;

    public PairingPrompt(string phoneName, string code, CancellationTokenSource cts)
    {
        PhoneName = phoneName;
        Code = code;
        _cts = cts;
    }

    public string PhoneName { get; }
    public string Code { get; }
    public bool IsFinished => Volatile.Read(ref _finished) == 1;

    /// <summary>Raised once, on a worker thread: (success, message for the user).</summary>
    public event Action<bool, string>? Finished;

    /// <summary>User closed the code window on the PC.</summary>
    public void Cancel()
    {
        if (IsFinished) return;
        try { _cts.Cancel(); } catch (ObjectDisposedException) { }
    }

    internal void Finish(bool success, string message)
    {
        if (Interlocked.Exchange(ref _finished, 1) == 0) Finished?.Invoke(success, message);
    }
}

/// <summary>A paired phone with a live, authenticated, encrypted session.</summary>
internal sealed class ConnectedPhone
{
    private readonly SecureChannel _channel;
    private readonly IFrameTransport _transport;

    public ConnectedPhone(string id, string name, SecureChannel channel, IFrameTransport transport, bool isBrowser)
    {
        Id = id;
        Name = name;
        _channel = channel;
        _transport = transport;
        IsBrowser = isBrowser;
    }

    public string Id { get; }
    /// <summary>"address:port" the phone connected from.</summary>
    public string Remote => _transport.Remote;
    public string Name { get; }
    /// <summary>Connected through the web version rather than the Android app.</summary>
    public bool IsBrowser { get; }
    /// <summary>The phone ended the session on purpose ("bye"), rather than the connection being lost.</summary>
    public bool SaidBye { get; set; }

    public Task SendAsync(object message, CancellationToken ct = default) => _channel.SendJsonAsync(message, ct);

    public void Close() => _transport.Dispose();
}

/// <summary>
/// TCP server on <see cref="Protocol.ControlPort"/>: handles pairing requests and
/// authenticated sessions from paired phones. See docs/PROTOCOL.md, "Step 2".
/// The web version's connections come in through <see cref="HandleAsync"/> from <see cref="Web.WebServer"/>.
/// </summary>
internal sealed class ControlServer : IDisposable
{
    private readonly DeviceIdentity _identity;
    private readonly PairingStore _store;
    private readonly ConcurrentDictionary<string, ConnectedPhone> _sessions = new();
    private TcpListener? _listener;
    private CancellationTokenSource? _cts;
    private int _pairingBusy;

    public ControlServer(DeviceIdentity identity, PairingStore store)
    {
        _identity = identity;
        _store = store;
    }

    // All events are raised on worker threads.
    public event Action<PairingPrompt>? PairingStarted;
    public event Action<ConnectedPhone>? PhoneConnected;
    public event Action<ConnectedPhone>? PhoneDisconnected;
    /// <summary>Any session message that isn't part of the protocol itself (used from step 3).</summary>
    public event Action<ConnectedPhone, JsonElement>? MessageReceived;
    public event Action<string>? Error;

    /// <summary>Runs an authenticated audio connection (phone name, channel) until it ends.</summary>
    public Func<string, SecureChannel, CancellationToken, Task>? AudioSessionHandler { get; set; }

    public IReadOnlyCollection<ConnectedPhone> Connected => _sessions.Values.ToList();

    public void Start()
    {
        if (_cts is not null) return;
        try
        {
            _listener = new TcpListener(IPAddress.Any, Protocol.ControlPort);
            _listener.Start();
        }
        catch (SocketException ex)
        {
            _listener = null;
            Error?.Invoke($"Can't accept connections on TCP {Protocol.ControlPort}: {ex.Message}");
            Log.Write($"Listen failed: {ex.Message}");
            return;
        }
        _cts = new CancellationTokenSource();
        _ = AcceptLoopAsync(_listener, _cts.Token);
        Log.Write($"Control server listening on TCP {Protocol.ControlPort}");
    }

    public void Stop()
    {
        _cts?.Cancel();
        _listener?.Stop();
        foreach (var phone in _sessions.Values) phone.Close();
        _cts?.Dispose();
        _cts = null;
        _listener = null;
    }

    public void Dispose() => Stop();

    /// <summary>Drops the live session for a phone, if any (e.g. after "Forget").</summary>
    public void Disconnect(string phoneId)
    {
        if (_sessions.TryGetValue(phoneId, out var phone)) phone.Close();
    }

    private async Task AcceptLoopAsync(TcpListener listener, CancellationToken ct)
    {
        while (!ct.IsCancellationRequested)
        {
            TcpClient client;
            try
            {
                client = await listener.AcceptTcpClientAsync(ct);
            }
            catch (Exception ex) when (ex is OperationCanceledException or ObjectDisposedException)
            {
                return;
            }
            catch (SocketException)
            {
                continue;
            }
            _ = HandleAsync(new TcpFrameTransport(client), isBrowser: false, ct);
        }
    }

    /// <summary>Runs one connection (a pairing or a session) to its end, then closes it.</summary>
    public async Task HandleAsync(IFrameTransport transport, bool isBrowser, CancellationToken ct)
    {
        var remote = transport.Remote;
        using (transport)
        {
            try
            {
                var first = await ReadJsonWithTimeoutAsync(transport, Protocol.HandshakeTimeout, ct);
                switch (Json.Type(first))
                {
                    case "pair_start":
                        await PairAsync(transport, first, remote, ct);
                        break;
                    case "hello":
                        await RunSessionAsync(transport, first, remote, isBrowser, ct);
                        break;
                    default:
                        Log.Write($"{remote}: unexpected first message '{Json.Type(first)}'");
                        break;
                }
            }
            catch (Exception ex) when (!ct.IsCancellationRequested)
            {
                Log.Write($"{remote}: connection ended ({ex.GetType().Name}: {ex.Message})");
            }
            catch (Exception)
            {
                // Shutting down.
            }
        }
    }

    private static async Task<JsonElement> ReadJsonWithTimeoutAsync(IFrameTransport stream, TimeSpan timeout, CancellationToken ct)
    {
        using var timeoutCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        timeoutCts.CancelAfter(timeout);
        return await stream.ReadJsonAsync(timeoutCts.Token);
    }

    // ---------------------------------------------------------------- pairing

    private async Task PairAsync(IFrameTransport stream, JsonElement start, string remote, CancellationToken ct)
    {
        if (Interlocked.Exchange(ref _pairingBusy, 1) == 1)
        {
            await stream.WriteJsonAsync(new { type = "pair_failed", reason = "busy" }, ct);
            return;
        }

        PairingPrompt? prompt = null;
        using var promptCts = CancellationTokenSource.CreateLinkedTokenSource(ct);
        try
        {
            var phoneId = Json.Str(start, "deviceId", 64);
            var phoneName = Json.Str(start, "deviceName", 60);
            var commit = Json.Bytes(start, "commit", 32);
            Log.Write($"{remote}: pairing request from '{phoneName}'");

            using var ecdh = CryptoUtil.NewKeyPair();
            var pcPub = CryptoUtil.ExportPublic(ecdh);
            var pcNonce = RandomNumberGenerator.GetBytes(CryptoUtil.NonceLength);
            await stream.WriteJsonAsync(new
            {
                type = "pair_pc_key",
                pcId = _identity.Id,
                pcName = _identity.Name,
                pub = Json.B64(pcPub),
                nonce = Json.B64(pcNonce),
            }, ct);

            var reveal = await ReadJsonWithTimeoutAsync(stream, Protocol.HandshakeTimeout, ct);
            Json.Expect(reveal, "pair_phone_key");
            var phonePub = Json.Bytes(reveal, "pub", CryptoUtil.PublicKeyLength);
            var phoneNonce = Json.Bytes(reveal, "nonce", CryptoUtil.NonceLength);
            if (!CryptoUtil.Equal(CryptoUtil.Sha256(phonePub, phoneNonce), commit))
                throw new CryptographicException("Phone's key doesn't match its commitment");

            using var phoneKey = CryptoUtil.ImportPublic(phonePub);
            var shared = ecdh.DeriveRawSecretAgreement(phoneKey.PublicKey);
            var transcript = CryptoUtil.Sha256(CryptoUtil.Utf8("padlink-pair-v1"), phonePub, pcPub, phoneNonce, pcNonce);
            var pairKey = CryptoUtil.Hkdf(shared, transcript, "padlink pairing key", CryptoUtil.KeyLength);

            promptCts.CancelAfter(Protocol.PairingCodeTimeout);
            prompt = new PairingPrompt(phoneName, CryptoUtil.PairingCode(transcript), promptCts);
            PairingStarted?.Invoke(prompt);

            JsonElement confirm;
            try
            {
                confirm = await stream.ReadJsonAsync(promptCts.Token);
            }
            catch (OperationCanceledException) when (!ct.IsCancellationRequested)
            {
                await TrySendAsync(stream, new { type = "pair_failed", reason = "cancelled" });
                prompt.Finish(false, "Pairing cancelled or timed out.");
                return;
            }

            if (Json.Type(confirm) == "pair_cancel")
            {
                prompt.Finish(false, $"Pairing cancelled on {phoneName}.");
                return;
            }
            Json.Expect(confirm, "pair_confirm");
            var expected = CryptoUtil.Hmac(pairKey, CryptoUtil.Utf8("phone-confirm"), transcript);
            if (!CryptoUtil.Equal(Json.Bytes(confirm, "mac", CryptoUtil.MacLength), expected))
            {
                await TrySendAsync(stream, new { type = "pair_failed", reason = "bad_confirm" });
                prompt.Finish(false, "Pairing failed: the phone's confirmation didn't check out.");
                return;
            }

            _store.Save(phoneId, phoneName, pairKey);
            await stream.WriteJsonAsync(new
            {
                type = "pair_ok",
                mac = Json.B64(CryptoUtil.Hmac(pairKey, CryptoUtil.Utf8("pc-confirm"), transcript)),
            }, ct);
            Log.Write($"{remote}: paired with '{phoneName}'");
            prompt.Finish(true, $"Paired with {phoneName}.");
        }
        finally
        {
            prompt?.Finish(false, "Pairing failed: the connection was lost.");
            Volatile.Write(ref _pairingBusy, 0);
        }
    }

    private static async Task TrySendAsync(IFrameTransport stream, object message)
    {
        try
        {
            using var cts = new CancellationTokenSource(TimeSpan.FromSeconds(2));
            await stream.WriteJsonAsync(message, cts.Token);
        }
        catch (Exception) { }
    }

    // ---------------------------------------------------------------- session

    private async Task RunSessionAsync(IFrameTransport stream, JsonElement hello, string remote, bool isBrowser, CancellationToken ct)
    {
        var phoneId = Json.Str(hello, "deviceId", 64);
        var nP = Json.Bytes(hello, "nonce", CryptoUtil.NonceLength);

        var pairKey = _store.GetKey(phoneId);
        if (pairKey is null)
        {
            Log.Write($"{remote}: hello from an unpaired phone");
            await stream.WriteJsonAsync(new { type = "error", code = "not_paired" }, ct);
            return;
        }

        var nC = RandomNumberGenerator.GetBytes(CryptoUtil.NonceLength);
        await stream.WriteJsonAsync(new
        {
            type = "challenge",
            pcId = _identity.Id,
            nonce = Json.B64(nC),
            proof = Json.B64(CryptoUtil.Hmac(pairKey, CryptoUtil.Utf8("pc-auth"), nP, nC)),
        }, ct);

        var auth = await ReadJsonWithTimeoutAsync(stream, Protocol.HandshakeTimeout, ct);
        Json.Expect(auth, "auth");
        var expected = CryptoUtil.Hmac(pairKey, CryptoUtil.Utf8("phone-auth"), nP, nC);
        if (!CryptoUtil.Equal(Json.Bytes(auth, "proof", CryptoUtil.MacLength), expected))
        {
            Log.Write($"{remote}: authentication failed");
            return;
        }

        var okm = CryptoUtil.Hkdf(pairKey, CryptoUtil.Concat(nP, nC), "padlink session v1", 64);
        using var channel = new SecureChannel(stream, sendKey: okm[32..64], receiveKey: okm[..32]);

        // A second connection just for sound (phone as mic / speaker), so audio never delays input.
        if (hello.TryGetProperty("channel", out var kind) && kind.ValueKind == JsonValueKind.String && kind.GetString() == "audio")
        {
            await channel.SendJsonAsync(new { type = "ready", pcName = _identity.Name }, ct);
            var name = _store.NameOf(phoneId) ?? "Phone";
            Log.Write($"{remote}: audio connection from '{name}'");
            if (AudioSessionHandler is { } handler) await handler(name, channel, ct);
            return;
        }

        var phone = new ConnectedPhone(phoneId, _store.NameOf(phoneId) ?? "Phone", channel, stream, isBrowser);

        // One session per phone: a reconnect replaces the old one.
        if (_sessions.TryGetValue(phoneId, out var previous)) previous.Close();
        _sessions[phoneId] = phone;

        try
        {
            await channel.SendJsonAsync(new { type = "ready", pcName = _identity.Name }, ct);
            Log.Write($"{remote}: session started with '{phone.Name}'");
            PhoneConnected?.Invoke(phone);

            while (true)
            {
                JsonElement message;
                using (var idle = CancellationTokenSource.CreateLinkedTokenSource(ct))
                {
                    idle.CancelAfter(Protocol.SessionIdleTimeout);
                    message = await channel.ReceiveJsonAsync(idle.Token);
                }

                switch (Json.Type(message))
                {
                    case "ping":
                        long id = message.TryGetProperty("id", out var idElement) && idElement.TryGetInt64(out var v) ? v : 0;
                        await channel.SendJsonAsync(new { type = "pong", id }, ct);
                        break;
                    case "bye":
                        phone.SaidBye = true;
                        return;
                    default:
                        MessageReceived?.Invoke(phone, message);
                        break;
                }
            }
        }
        finally
        {
            _sessions.TryRemove(new KeyValuePair<string, ConnectedPhone>(phoneId, phone));
            Log.Write($"{remote}: session with '{phone.Name}' ended");
            PhoneDisconnected?.Invoke(phone);
        }
    }
}
