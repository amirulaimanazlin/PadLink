namespace PadLink.Pc;

/// <summary>Shared constants. Keep in sync with docs/PROTOCOL.md and the Android Protocol.kt.</summary>
internal static class Protocol
{
    public const string App = "padlink";
    public const int Version = 1;

    public const int BeaconPort = 47800;   // phone listens
    public const int ProbePort = 47801;    // PC listens
    public const int ControlPort = 47802;  // TCP: pairing + encrypted session
    public const int WebPort = 47803;      // HTTPS: the web version, and its WebSocket at /ws

    public const int MaxFrame = 64 * 1024;

    public static readonly TimeSpan BeaconInterval = TimeSpan.FromSeconds(1);
    public static readonly TimeSpan HandshakeTimeout = TimeSpan.FromSeconds(10);
    public static readonly TimeSpan PairingCodeTimeout = TimeSpan.FromMinutes(2);
    public static readonly TimeSpan SessionIdleTimeout = TimeSpan.FromSeconds(6);
}
