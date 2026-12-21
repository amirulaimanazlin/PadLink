using System.Net;
using System.Net.Security;
using System.Net.Sockets;
using System.Net.WebSockets;
using System.Security.Authentication;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using PadLink.Pc.Net;

namespace PadLink.Pc.Web;

/// <summary>
/// The web version: an HTTPS server on <see cref="Protocol.WebPort"/> that serves the browser
/// client (embedded in the exe) and accepts its WebSocket at /ws. The WebSocket speaks the same
/// pairing and encrypted-session protocol as the Android app, one frame per message, handled by
/// <see cref="ControlServer.HandleAsync"/>. HTTPS is needed because browsers only offer WebCrypto
/// on secure pages; the certificate is self-signed (see <see cref="WebCertificate"/>).
/// </summary>
internal sealed class WebServer : IDisposable
{
    private const int MaxRequestHead = 8 * 1024;
    private static readonly TimeSpan RequestTimeout = TimeSpan.FromSeconds(15);

    private static readonly Dictionary<string, (string Resource, string ContentType)> Files = new()
    {
        ["/"] = ("index.html", "text/html; charset=utf-8"),
        ["/core.js"] = ("core.js", "text/javascript; charset=utf-8"),
        ["/app.js"] = ("app.js", "text/javascript; charset=utf-8"),
        ["/audio-worklet.js"] = ("audio-worklet.js", "text/javascript; charset=utf-8"),
        ["/app.css"] = ("app.css", "text/css; charset=utf-8"),
        ["/manifest.webmanifest"] = ("manifest.webmanifest", "application/manifest+json"),
        ["/icon.png"] = ("icon.png", "image/png"),
    };

    private readonly ControlServer _control;
    private X509Certificate2? _certificate;
    private TcpListener? _listener;
    private TcpListener? _devListener;
    private CancellationTokenSource? _cts;

    /// <summary>Development only (--web-http): also plain HTTP, on 127.0.0.1 only, one port up.</summary>
    public static bool DevLoopbackHttp { get; set; }

    public WebServer(ControlServer control) => _control = control;

    public event Action<string>? Error;

    public bool IsRunning => _listener is not null;

    public void Start()
    {
        if (_cts is not null) return;
        try
        {
            _certificate ??= WebCertificate.LoadOrCreate();
            _listener = new TcpListener(IPAddress.Any, Protocol.WebPort);
            _listener.Start();
        }
        catch (Exception ex) when (ex is SocketException or CryptographicException or IOException)
        {
            _listener = null;
            Error?.Invoke($"The web version can't start on port {Protocol.WebPort}: {ex.Message}");
            Log.Write($"Web server failed to start: {ex.Message}");
            // A development copy next to an installed PadLink: the plain HTTP listener still works.
            if (!DevLoopbackHttp) return;
        }
        _cts = new CancellationTokenSource();
        if (_listener is not null)
        {
            _ = AcceptLoopAsync(_listener, tls: true, _cts.Token);
            Log.Write($"Web server listening on HTTPS {Protocol.WebPort}");
        }

        if (DevLoopbackHttp)
        {
            try
            {
                _devListener = new TcpListener(IPAddress.Loopback, Protocol.WebPort + 1);
                _devListener.Start();
                _ = AcceptLoopAsync(_devListener, tls: false, _cts.Token);
                Log.Write($"Web server (development) on http://127.0.0.1:{Protocol.WebPort + 1}");
            }
            catch (SocketException ex)
            {
                Log.Write($"Development HTTP listener failed: {ex.Message}");
            }
        }
    }

    public void Dispose()
    {
        _cts?.Cancel();
        _listener?.Stop();
        _devListener?.Stop();
        _cts?.Dispose();
        _cts = null;
        _listener = null;
        _certificate?.Dispose();
    }

    /// <summary>The addresses a phone on the same Wi-Fi can open, the likeliest first.</summary>
    public static List<string> Urls() =>
        BeaconService.GetLanIPv4().Select(ip => $"https://{ip}:{Protocol.WebPort}/").ToList();

    private async Task AcceptLoopAsync(TcpListener listener, bool tls, CancellationToken ct)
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
            _ = HandleClientAsync(client, tls, ct);
        }
    }

    private async Task HandleClientAsync(TcpClient client, bool tls, CancellationToken ct)
    {
        var remote = client.Client.RemoteEndPoint?.ToString() ?? "?";
        bool handedOff = false;
        Stream ssl = tls ? new SslStream(client.GetStream(), leaveInnerStreamOpen: false) : client.GetStream();
        try
        {
            client.NoDelay = true;
            if (ssl is SslStream secure)
            {
                using var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct);
                timeout.CancelAfter(RequestTimeout);
                await secure.AuthenticateAsServerAsync(new SslServerAuthenticationOptions
                {
                    ServerCertificate = _certificate,
                    EnabledSslProtocols = SslProtocols.Tls12 | SslProtocols.Tls13,
                    ApplicationProtocols = [SslApplicationProtocol.Http11],
                }, timeout.Token);
            }

            // Keep-alive: answer requests on this connection until it goes quiet or upgrades.
            while (!ct.IsCancellationRequested)
            {
                HttpRequest? request;
                using (var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct))
                {
                    timeout.CancelAfter(RequestTimeout);
                    request = await HttpRequest.ReadAsync(ssl, MaxRequestHead, timeout.Token);
                }
                if (request is null) return;
                request.Scheme = tls ? "https" : "http";

                if (request.Path == "/ws")
                {
                    if (!await TryUpgradeAsync(ssl, request, ct)) return;
                    var socket = WebSocket.CreateFromStream(ssl, new WebSocketCreationOptions
                    {
                        IsServer = true,
                        KeepAliveInterval = TimeSpan.FromSeconds(20),
                    });
                    handedOff = true;
                    var transport = new WebSocketFrameTransport(socket, new Closer(ssl, client), remote + " (browser)");
                    await _control.HandleAsync(transport, isBrowser: true, ct);
                    return;
                }

                if (!await ServeFileAsync(ssl, request, ct)) return;
            }
        }
        catch (Exception ex) when (ex is IOException or SocketException or AuthenticationException
                                       or OperationCanceledException or InvalidDataException or ObjectDisposedException)
        {
            // Browsers open spare connections and drop them, and refuse our certificate until it's
            // accepted; none of that is worth logging.
        }
        catch (Exception ex)
        {
            Log.Write($"{remote}: web request failed ({ex.GetType().Name}: {ex.Message})");
        }
        finally
        {
            if (!handedOff)
            {
                ssl.Dispose();
                client.Dispose();
            }
        }
    }

    private static async Task<bool> ServeFileAsync(Stream stream, HttpRequest request, CancellationToken ct)
    {
        if (request.Method is not ("GET" or "HEAD"))
        {
            await WriteResponseAsync(stream, request, "405 Method Not Allowed", "text/plain", "Method not allowed"u8.ToArray(), ct);
            return false;
        }
        if (!Files.TryGetValue(request.Path, out var file))
        {
            await WriteResponseAsync(stream, request, "404 Not Found", "text/plain", "Not found"u8.ToArray(), ct);
            return request.KeepAlive;
        }
        await WriteResponseAsync(stream, request, "200 OK", file.ContentType, Resource(file.Resource), ct);
        return request.KeepAlive;
    }

    private static async Task WriteResponseAsync(Stream stream, HttpRequest request, string status,
        string contentType, byte[] body, CancellationToken ct)
    {
        var head = new StringBuilder()
            .Append($"HTTP/1.1 {status}\r\n")
            .Append($"Content-Type: {contentType}\r\n")
            .Append($"Content-Length: {body.Length}\r\n")
            // Always fresh, so the page updates together with the PC app.
            .Append("Cache-Control: no-cache\r\n")
            .Append("X-Content-Type-Options: nosniff\r\n")
            .Append("Referrer-Policy: no-referrer\r\n")
            .Append("Content-Security-Policy: default-src 'self'; img-src 'self' data:; ")
            .Append($"connect-src 'self' https://lrclib.net {(request.Scheme == "https" ? "wss" : "ws")}://{request.Host}; frame-ancestors 'none'\r\n")
            .Append(request.KeepAlive ? "Connection: keep-alive\r\n" : "Connection: close\r\n")
            .Append("\r\n")
            .ToString();
        await stream.WriteAsync(Encoding.ASCII.GetBytes(head), ct);
        if (request.Method != "HEAD") await stream.WriteAsync(body, ct);
        await stream.FlushAsync(ct);
    }

    /// <summary>Answers a WebSocket upgrade, refusing pages from other sites.</summary>
    private static async Task<bool> TryUpgradeAsync(Stream stream, HttpRequest request, CancellationToken ct)
    {
        var key = request.Header("Sec-WebSocket-Key");
        bool isUpgrade = request.Method == "GET"
            && request.Header("Upgrade")?.Equals("websocket", StringComparison.OrdinalIgnoreCase) == true
            && !string.IsNullOrEmpty(key);
        // Only our own page may connect: a site open in the phone's browser can't reach this PC.
        bool sameOrigin = request.Header("Origin") == $"{request.Scheme}://{request.Host}";
        if (!isUpgrade || !sameOrigin)
        {
            await WriteResponseAsync(stream, request, "403 Forbidden", "text/plain", "Forbidden"u8.ToArray(), ct);
            return false;
        }
        var accept = Convert.ToBase64String(SHA1.HashData(Encoding.ASCII.GetBytes(key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11")));
        var head = "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                   $"Sec-WebSocket-Accept: {accept}\r\n\r\n";
        await stream.WriteAsync(Encoding.ASCII.GetBytes(head), ct);
        await stream.FlushAsync(ct);
        return true;
    }

    private static readonly Dictionary<string, byte[]> ResourceCache = new();

    private static byte[] Resource(string name)
    {
        lock (ResourceCache)
        {
            if (ResourceCache.TryGetValue(name, out var cached)) return cached;
            using var s = typeof(WebServer).Assembly.GetManifestResourceStream("PadLink.web." + name)
                ?? throw new FileNotFoundException(name);
            using var ms = new MemoryStream();
            s.CopyTo(ms);
            return ResourceCache[name] = ms.ToArray();
        }
    }

    /// <summary>Closes the TLS stream and the socket under a WebSocket.</summary>
    private sealed class Closer(Stream ssl, TcpClient client) : IDisposable
    {
        public void Dispose()
        {
            ssl.Dispose();
            client.Dispose();
        }
    }
}

/// <summary>The request line and headers of one HTTP/1.1 request (bodies aren't used).</summary>
internal sealed class HttpRequest
{
    private readonly Dictionary<string, string> _headers;

    private HttpRequest(string method, string path, string version, Dictionary<string, string> headers)
    {
        Method = method;
        Path = path;
        _headers = headers;
        Host = Header("Host") ?? "";
        var connection = Header("Connection") ?? "";
        KeepAlive = version == "HTTP/1.1"
            ? !connection.Contains("close", StringComparison.OrdinalIgnoreCase)
            : connection.Contains("keep-alive", StringComparison.OrdinalIgnoreCase);
    }

    public string Method { get; }
    public string Path { get; }
    public string Host { get; }
    public bool KeepAlive { get; }
    public string Scheme { get; set; } = "https";

    public string? Header(string name) => _headers.TryGetValue(name, out var v) ? v : null;

    /// <summary>Reads one request head; null if the connection closed cleanly before one began.</summary>
    public static async Task<HttpRequest?> ReadAsync(Stream stream, int maxLength, CancellationToken ct)
    {
        // Byte at a time so nothing past the head (a WebSocket's first frame) is swallowed.
        var buffer = new byte[maxLength];
        int length = 0;
        var one = new byte[1];
        while (true)
        {
            int read = await stream.ReadAsync(one, ct);
            if (read == 0)
            {
                if (length == 0) return null;
                throw new EndOfStreamException();
            }
            if (length == maxLength) throw new InvalidDataException("Request head too long");
            buffer[length++] = one[0];
            if (length >= 4 && buffer[length - 4] == '\r' && buffer[length - 3] == '\n'
                && buffer[length - 2] == '\r' && buffer[length - 1] == '\n') break;
        }

        var lines = Encoding.ASCII.GetString(buffer, 0, length - 4).Split("\r\n");
        var parts = lines[0].Split(' ');
        if (parts.Length != 3) throw new InvalidDataException("Bad request line");
        var headers = new Dictionary<string, string>(StringComparer.OrdinalIgnoreCase);
        foreach (var line in lines.Skip(1))
        {
            int colon = line.IndexOf(':');
            if (colon > 0) headers[line[..colon].Trim()] = line[(colon + 1)..].Trim();
        }
        var path = parts[1];
        int query = path.IndexOfAny(['?', '#']);
        if (query >= 0) path = path[..query];
        return new HttpRequest(parts[0], path, parts[2], headers);
    }
}
