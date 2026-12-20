using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;

namespace PadLink.Pc;

/// <summary>
/// Announces this PC on the local network:
///  - broadcasts a beacon every second to UDP <see cref="Protocol.BeaconPort"/>;
///  - answers phone probes on UDP <see cref="Protocol.ProbePort"/> with an immediate unicast beacon.
/// </summary>
internal sealed class BeaconService : IDisposable
{
    private readonly DeviceIdentity _identity;
    private CancellationTokenSource? _cts;
    private UdpClient? _sender;
    private UdpClient? _probeListener;

    public BeaconService(DeviceIdentity identity) => _identity = identity;

    public bool IsRunning => _cts is not null;

    /// <summary>Raised (on a worker thread) when something goes wrong, e.g. the probe port is taken.</summary>
    public event Action<string>? Error;

    public void Start()
    {
        if (_cts is not null) return;
        _cts = new CancellationTokenSource();

        _sender = new UdpClient(AddressFamily.InterNetwork) { EnableBroadcast = true };
        _ = BroadcastLoopAsync(_sender, _cts.Token);

        try
        {
            _probeListener = new UdpClient(new IPEndPoint(IPAddress.Any, Protocol.ProbePort));
            _ = ProbeLoopAsync(_probeListener, _cts.Token);
        }
        catch (SocketException ex)
        {
            // Beacons still work; the phone just waits up to 1 s instead of getting an instant reply.
            Error?.Invoke($"Can't listen for probes on UDP {Protocol.ProbePort}: {ex.Message}");
        }
    }

    public void Stop()
    {
        _cts?.Cancel();
        _cts?.Dispose();
        _cts = null;
        _sender?.Dispose();
        _sender = null;
        _probeListener?.Dispose();
        _probeListener = null;
    }

    public void Dispose() => Stop();

    private byte[] BuildBeacon() => JsonSerializer.SerializeToUtf8Bytes(new
    {
        app = Protocol.App,
        v = Protocol.Version,
        type = "beacon",
        id = _identity.Id,
        name = _identity.Name,
        port = Protocol.ControlPort,
    });

    private async Task BroadcastLoopAsync(UdpClient sender, CancellationToken ct)
    {
        var payload = BuildBeacon();
        using var timer = new PeriodicTimer(Protocol.BeaconInterval);
        do
        {
            foreach (var address in GetBroadcastAddresses())
            {
                try
                {
                    await sender.SendAsync(payload, new IPEndPoint(address, Protocol.BeaconPort), ct);
                }
                catch (SocketException)
                {
                    // Adapter went away mid-loop, network unreachable, etc. Try again next tick.
                }
                catch (Exception) when (ct.IsCancellationRequested)
                {
                    return;
                }
            }
        }
        while (await WaitNextAsync(timer, ct));
    }

    private async Task ProbeLoopAsync(UdpClient listener, CancellationToken ct)
    {
        var reply = BuildBeacon();
        while (!ct.IsCancellationRequested)
        {
            UdpReceiveResult received;
            try
            {
                received = await listener.ReceiveAsync(ct);
            }
            catch (Exception) when (ct.IsCancellationRequested)
            {
                return;
            }
            catch (SocketException)
            {
                continue; // e.g. ICMP port unreachable surfaced as a receive error
            }

            if (!IsProbe(received.Buffer)) continue;

            try
            {
                var target = new IPEndPoint(received.RemoteEndPoint.Address, Protocol.BeaconPort);
                await listener.SendAsync(reply, target, ct);
            }
            catch (SocketException) { }
            catch (Exception) when (ct.IsCancellationRequested) { return; }
        }
    }

    private static bool IsProbe(byte[] data)
    {
        try
        {
            using var doc = JsonDocument.Parse(Encoding.UTF8.GetString(data));
            var root = doc.RootElement;
            return root.TryGetProperty("app", out var app) && app.GetString() == Protocol.App
                && root.TryGetProperty("type", out var type) && type.GetString() == "probe";
        }
        catch (JsonException)
        {
            return false;
        }
    }

    private static async Task<bool> WaitNextAsync(PeriodicTimer timer, CancellationToken ct)
    {
        try { return await timer.WaitForNextTickAsync(ct); }
        catch (OperationCanceledException) { return false; }
    }

    /// <summary>Subnet broadcast address of every active IPv4 adapter, plus 255.255.255.255.</summary>
    internal static IReadOnlyCollection<IPAddress> GetBroadcastAddresses()
    {
        var result = new HashSet<IPAddress> { IPAddress.Broadcast };
        foreach (var (address, mask) in GetLocalIPv4())
        {
            var a = address.GetAddressBytes();
            var m = mask.GetAddressBytes();
            var b = new byte[4];
            for (int i = 0; i < 4; i++) b[i] = (byte)(a[i] | ~m[i]);
            result.Add(new IPAddress(b));
        }
        return result;
    }

    /// <summary>
    /// This PC's IPv4 addresses for phones on the same network: adapters with a default gateway
    /// (the real Wi-Fi / Ethernet) first, virtual adapters (Hyper-V, WSL, VPNs without one) last.
    /// </summary>
    internal static List<IPAddress> GetLanIPv4()
    {
        var withGateway = new List<IPAddress>();
        var others = new List<IPAddress>();
        NetworkInterface[] interfaces;
        try { interfaces = NetworkInterface.GetAllNetworkInterfaces(); }
        catch (NetworkInformationException) { return []; }

        foreach (var nic in interfaces)
        {
            if (nic.OperationalStatus != OperationalStatus.Up) continue;
            if (nic.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;
            var props = nic.GetIPProperties();
            bool gateway = props.GatewayAddresses.Any(g =>
                g.Address.AddressFamily == AddressFamily.InterNetwork && !g.Address.Equals(IPAddress.Any));
            foreach (var ua in props.UnicastAddresses)
            {
                if (ua.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                if (ua.Address.GetAddressBytes() is [169, 254, ..]) continue; // no DHCP answer
                (gateway ? withGateway : others).Add(ua.Address);
            }
        }
        return withGateway.Concat(others).Distinct().ToList();
    }

    /// <summary>IPv4 addresses of adapters that are up (not loopback/tunnel).</summary>
    internal static IEnumerable<(IPAddress Address, IPAddress Mask)> GetLocalIPv4()
    {
        NetworkInterface[] interfaces;
        try { interfaces = NetworkInterface.GetAllNetworkInterfaces(); }
        catch (NetworkInformationException) { yield break; }

        foreach (var nic in interfaces)
        {
            if (nic.OperationalStatus != OperationalStatus.Up) continue;
            if (nic.NetworkInterfaceType is NetworkInterfaceType.Loopback or NetworkInterfaceType.Tunnel) continue;

            foreach (var ua in nic.GetIPProperties().UnicastAddresses)
            {
                if (ua.Address.AddressFamily != AddressFamily.InterNetwork) continue;
                if (ua.IPv4Mask is null || ua.IPv4Mask.Equals(IPAddress.Any)) continue;
                yield return (ua.Address, ua.IPv4Mask);
            }
        }
    }
}
