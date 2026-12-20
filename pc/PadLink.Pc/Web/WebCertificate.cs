using System.Net;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;

namespace PadLink.Pc.Web;

/// <summary>
/// The web version's self-signed HTTPS certificate. Made once and kept in
/// %APPDATA%\PadLink\web-cert.bin, encrypted to this Windows user (DPAPI), so a phone's browser
/// only has to accept it once. Nothing trusts it; it exists so the page counts as secure.
/// </summary>
internal static class WebCertificate
{
    private static readonly string FilePath = Path.Combine(
        Environment.GetFolderPath(Environment.SpecialFolder.ApplicationData), "PadLink", "web-cert.bin");

    public static X509Certificate2 LoadOrCreate()
    {
        try
        {
            if (File.Exists(FilePath))
            {
                var pfx = ProtectedData.Unprotect(File.ReadAllBytes(FilePath), null, DataProtectionScope.CurrentUser);
                var loaded = Import(pfx);
                if (loaded.NotAfter > DateTime.Now.AddDays(30)) return loaded;
                loaded.Dispose();
            }
        }
        catch (Exception ex) when (ex is IOException or CryptographicException or UnauthorizedAccessException)
        {
            Log.Write($"Web certificate unreadable, making a new one: {ex.Message}");
        }

        var created = Create();
        try
        {
            Directory.CreateDirectory(Path.GetDirectoryName(FilePath)!);
            File.WriteAllBytes(FilePath, ProtectedData.Protect(created, null, DataProtectionScope.CurrentUser));
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException)
        {
            Log.Write($"Couldn't save the web certificate: {ex.Message}");
        }
        return Import(created);
    }

    /// <summary>SHA-256 of the certificate, shown on the PC so it can be compared with the browser's.</summary>
    public static string Fingerprint(X509Certificate2 cert) =>
        Convert.ToHexString(cert.GetCertHash(HashAlgorithmName.SHA256));

    private static byte[] Create()
    {
        using var key = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var name = Environment.MachineName;
        var request = new CertificateRequest($"CN=PadLink on {name}", key, HashAlgorithmName.SHA256);
        var san = new SubjectAlternativeNameBuilder();
        san.AddDnsName(name);
        san.AddDnsName("localhost");
        san.AddIpAddress(IPAddress.Loopback);
        foreach (var ip in BeaconService.GetLanIPv4()) san.AddIpAddress(ip);
        request.CertificateExtensions.Add(san.Build());
        request.CertificateExtensions.Add(new X509BasicConstraintsExtension(false, false, 0, true));
        request.CertificateExtensions.Add(new X509KeyUsageExtension(X509KeyUsageFlags.DigitalSignature, true));
        request.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension([new Oid("1.3.6.1.5.5.7.3.1")], false));
        using var cert = request.CreateSelfSigned(DateTimeOffset.Now.AddDays(-1), DateTimeOffset.Now.AddYears(10));
        return cert.Export(X509ContentType.Pfx);
    }

    // Windows' TLS (SChannel) can't use an in-memory "ephemeral" key, so the key is imported into
    // the user's key store for as long as the app runs.
    private static X509Certificate2 Import(byte[] pfx) =>
        new(pfx, (string?)null, X509KeyStorageFlags.UserKeySet);
}
