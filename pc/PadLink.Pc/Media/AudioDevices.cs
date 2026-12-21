using System.Runtime.InteropServices;
using NAudio.CoreAudioApi;

namespace PadLink.Pc.Media;

/// <summary>One playback or recording device, as the phone shows it.</summary>
internal sealed record AudioDevice(string Id, string Name, bool IsDefault);

/// <summary>
/// Lists the PC's speakers/headphones and microphones and changes the default ones, like the
/// Sound settings page does. See docs/PROTOCOL.md, "Audio devices".
/// </summary>
internal static class AudioDevices
{
    public static List<AudioDevice> List(DataFlow flow) => CoreAudioThread.Run(() => ListHere(flow), $"listing {flow} devices");

    private static List<AudioDevice> ListHere(DataFlow flow)
    {
        using var enumerator = new MMDeviceEnumerator();
        string? defaultId = null;
        try
        {
            using var d = enumerator.GetDefaultAudioEndpoint(flow, Role.Multimedia);
            defaultId = d.ID;
        }
        catch (COMException) { } // no device of this kind

        var result = new List<AudioDevice>();
        foreach (var device in enumerator.EnumerateAudioEndPoints(flow, DeviceState.Active))
        {
            using (device)
            {
                // Some drivers store an odd name property (VB-CABLE's "CABLE In 16ch" throws an
                // InvalidCastException): one bad device must not break the whole list.
                var name = NameOf(device);
                if (name is null) continue;
                result.Add(new AudioDevice(device.ID, name, device.ID == defaultId));
            }
        }
        return result.OrderBy(d => d.Name, StringComparer.CurrentCultureIgnoreCase).ToList();
    }

    /// <summary>The device's name, or null if Windows can't give one.</summary>
    internal static string? NameOf(MMDevice device)
    {
        try { return device.FriendlyName; }
        catch (Exception ex) when (ex is COMException or InvalidCastException) { }
        try { return device.DeviceFriendlyName; }
        catch (Exception ex) when (ex is COMException or InvalidCastException) { }
        return null;
    }

    /// <summary>
    /// Turns off VB-CABLE's extra 16-channel cable ("CABLE In 16ch" / "CABLE Out 16ch"), which its
    /// newer driver packs add next to the normal one. PadLink only uses the normal cable, and the
    /// extra one just clutters Windows' sound lists. Same as "Don't allow" in Sound settings, so
    /// the person can turn it back on there. Returns how many devices were found.
    /// </summary>
    public static int HideExtraCables() => CoreAudioThread.Run(HideExtraCablesHere, "hiding VB-CABLE 16ch");

    private static int HideExtraCablesHere()
    {
        var extra = List(DataFlow.Render).Concat(List(DataFlow.Capture))
            .Where(d => d.Name.Contains("VB-Audio", StringComparison.OrdinalIgnoreCase) &&
                        d.Name.Contains("16ch", StringComparison.OrdinalIgnoreCase))
            .ToList();
        if (extra.Count == 0) return 0;
        if (Input.NativeInput.DryRun)
        {
            foreach (var d in extra) Log.Write($"[dry-run] would turn off '{d.Name}'");
            return extra.Count;
        }
        var config = (IPolicyConfig)new PolicyConfigClient();
        try
        {
            foreach (var d in extra)
            {
                int hr = config.SetEndpointVisibility(d.Id, false);
                Log.Write(hr == 0 ? $"Turned off '{d.Name}' (an extra VB-CABLE device PadLink doesn't use)"
                                  : $"Couldn't turn off '{d.Name}' (0x{hr:X8})");
            }
            return extra.Count;
        }
        finally
        {
            Marshal.ReleaseComObject(config);
        }
    }

    /// <summary>The default device's id for one role (Console: apps; Communications: calls), or null.</summary>
    public static string? DefaultId(DataFlow flow, Role role) => CoreAudioThread.Run(() =>
    {
        using var enumerator = new MMDeviceEnumerator();
        try
        {
            using var d = enumerator.GetDefaultAudioEndpoint(flow, role);
            return d.ID;
        }
        catch (COMException) { return null; } // no device of this kind
    });

    /// <summary>Makes <paramref name="id"/> the default device for every role (apps, calls, system sounds).</summary>
    public static bool SetDefault(string id) => CoreAudioThread.Run(() => SetDefaultHere(id, Role.Console, Role.Multimedia, Role.Communications));

    /// <summary>Makes <paramref name="id"/> the default device for the given roles only.</summary>
    public static bool SetDefault(string id, params Role[] roles) => CoreAudioThread.Run(() => SetDefaultHere(id, roles));

    private static bool SetDefaultHere(string id, params Role[] roles)
    {
        // Only ids of devices that exist: never pass arbitrary phone input to Windows.
        if (!List(DataFlow.Render).Concat(List(DataFlow.Capture)).Any(d => d.Id == id)) return false;
        if (Input.NativeInput.DryRun)
        {
            Log.Write($"[dry-run] default audio device -> {id} ({string.Join(", ", roles)})");
            return true;
        }
        var config = (IPolicyConfig)new PolicyConfigClient();
        try
        {
            foreach (var role in roles)
                Marshal.ThrowExceptionForHR(config.SetDefaultEndpoint(id, (ERole)(int)role));
            return true;
        }
        catch (COMException ex)
        {
            Log.Write($"Couldn't change the default audio device: {ex.Message}");
            return false;
        }
        finally
        {
            Marshal.ReleaseComObject(config);
        }
    }

    private enum ERole { Console = 0, Multimedia = 1, Communications = 2 }

    // Undocumented but stable since Windows 7; it's what the Sound control panel itself uses.
    [ComImport, Guid("870af99c-171d-4f9e-af0d-e63df40c2bc9")]
    private class PolicyConfigClient { }

    [ComImport, Guid("f8679f50-850a-41cf-9c72-430f290290c8"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IPolicyConfig
    {
        [PreserveSig] int GetMixFormat(string deviceId, IntPtr format);
        [PreserveSig] int GetDeviceFormat(string deviceId, bool useDefault, IntPtr format);
        [PreserveSig] int ResetDeviceFormat(string deviceId);
        [PreserveSig] int SetDeviceFormat(string deviceId, IntPtr endpointFormat, IntPtr mixFormat);
        [PreserveSig] int GetProcessingPeriod(string deviceId, bool useDefault, IntPtr defaultPeriod, IntPtr minPeriod);
        [PreserveSig] int SetProcessingPeriod(string deviceId, IntPtr period);
        [PreserveSig] int GetShareMode(string deviceId, IntPtr mode);
        [PreserveSig] int SetShareMode(string deviceId, IntPtr mode);
        [PreserveSig] int GetPropertyValue(string deviceId, IntPtr key, IntPtr value);
        [PreserveSig] int SetPropertyValue(string deviceId, IntPtr key, IntPtr value);
        [PreserveSig] int SetDefaultEndpoint([MarshalAs(UnmanagedType.LPWStr)] string deviceId, ERole role);
        [PreserveSig] int SetEndpointVisibility(string deviceId, bool visible);
    }
}
