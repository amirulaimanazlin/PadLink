using System.Buffers.Binary;
using System.Security.Cryptography;
using System.Text;

namespace PadLink.Pc.Net;

/// <summary>Crypto helpers. Every formula here must match Crypto.kt on the phone byte for byte.</summary>
internal static class CryptoUtil
{
    public const int PublicKeyLength = 65; // uncompressed P-256 point
    public const int NonceLength = 16;
    public const int KeyLength = 32;
    public const int MacLength = 32;

    public static byte[] Utf8(string s) => Encoding.UTF8.GetBytes(s);

    public static byte[] Concat(params byte[][] parts)
    {
        var result = new byte[parts.Sum(p => p.Length)];
        int offset = 0;
        foreach (var p in parts)
        {
            p.CopyTo(result, offset);
            offset += p.Length;
        }
        return result;
    }

    public static byte[] Sha256(params byte[][] parts) => SHA256.HashData(Concat(parts));

    public static byte[] Hmac(byte[] key, params byte[][] parts) => HMACSHA256.HashData(key, Concat(parts));

    public static bool Equal(byte[] a, byte[] b) => CryptographicOperations.FixedTimeEquals(a, b);

    public static byte[] Hkdf(byte[] ikm, byte[] salt, string info, int length) =>
        HKDF.DeriveKey(HashAlgorithmName.SHA256, ikm, length, salt, Utf8(info));

    /// <summary>The 6-digit code both screens show/compare during pairing.</summary>
    public static string PairingCode(byte[] transcript)
    {
        var h = Sha256(Utf8("padlink-sas"), transcript);
        uint v = BinaryPrimitives.ReadUInt32BigEndian(h);
        return (v % 1_000_000).ToString("D6");
    }

    public static ECDiffieHellman NewKeyPair() => ECDiffieHellman.Create(ECCurve.NamedCurves.nistP256);

    public static byte[] ExportPublic(ECDiffieHellman key)
    {
        var p = key.ExportParameters(includePrivateParameters: false);
        return Concat([0x04], p.Q.X!, p.Q.Y!);
    }

    /// <summary>Imports a phone's public key; throws if it isn't a valid point on P-256.</summary>
    public static ECDiffieHellman ImportPublic(byte[] raw)
    {
        if (raw.Length != PublicKeyLength || raw[0] != 0x04) throw new CryptographicException("Bad public key");
        return ECDiffieHellman.Create(new ECParameters
        {
            Curve = ECCurve.NamedCurves.nistP256,
            Q = new ECPoint { X = raw[1..33], Y = raw[33..65] },
        });
    }
}
