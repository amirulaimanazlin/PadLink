using System.Runtime.InteropServices;

namespace PadLink.Pc.Media;

/// <summary>Reads and sets the volume of the default speakers (Windows Core Audio).</summary>
internal static class SystemVolume
{
    /// <summary>Volume 0–100 and mute state, or null if there's no output device.</summary>
    public static (int Level, bool Muted)? Get()
    {
        try { return CoreAudioThread.Run(GetHere); }
        catch (TimeoutException ex) { LogOnce($"Reading the volume: {ex.Message}"); return null; }
    }

    private static (int Level, bool Muted)? GetHere()
    {
        try
        {
            return Use(v =>
            {
                Check(v.GetMasterVolumeLevelScalar(out float level));
                Check(v.GetMute(out bool muted));
                return ((int)Math.Round(level * 100), muted);
            });
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            LogOnce($"Reading the volume failed: {ex}");
        }
        // A second way in, through NAudio (its own COM wrappers).
        try
        {
            using var enumerator = new NAudio.CoreAudioApi.MMDeviceEnumerator();
            using var device = enumerator.GetDefaultAudioEndpoint(NAudio.CoreAudioApi.DataFlow.Render, NAudio.CoreAudioApi.Role.Multimedia);
            var v = device.AudioEndpointVolume;
            return ((int)Math.Round(v.MasterVolumeLevelScalar * 100), v.Mute);
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            LogOnce($"Reading the volume through NAudio failed too: {ex.GetType().Name}: {ex.Message}");
            return null;
        }
    }

    private static string _lastError = "";

    /// <summary>Logs each different failure once, not every 400 ms.</summary>
    private static void LogOnce(string message)
    {
        if (message == _lastError) return;
        _lastError = message;
        Log.Write(message);
    }

    /// <summary>Sets the volume (0–100). Like Windows' own slider, changing it unmutes.</summary>
    public static void Set(int level)
    {
        try { CoreAudioThread.Run(() => SetHere(level)); }
        catch (TimeoutException ex) { Log.Write($"Couldn't set volume: {ex.Message}"); }
    }

    private static void SetHere(int level)
    {
        level = Math.Clamp(level, 0, 100);
        try
        {
            Use(v =>
            {
                var ctx = Guid.Empty;
                Check(v.SetMasterVolumeLevelScalar(level / 100f, ref ctx));
                Check(v.GetMute(out bool muted));
                if (muted && level > 0) Check(v.SetMute(false, ref ctx));
                return 0;
            });
        }
        catch (Exception ex) when (ex is not OutOfMemoryException)
        {
            Log.Write($"Couldn't set volume: {ex.GetType().Name}: {ex.Message}; trying NAudio");
            try
            {
                using var enumerator = new NAudio.CoreAudioApi.MMDeviceEnumerator();
                using var device = enumerator.GetDefaultAudioEndpoint(NAudio.CoreAudioApi.DataFlow.Render, NAudio.CoreAudioApi.Role.Multimedia);
                var v = device.AudioEndpointVolume;
                v.MasterVolumeLevelScalar = level / 100f;
                if (v.Mute && level > 0) v.Mute = false;
            }
            catch (Exception ex2) when (ex2 is not OutOfMemoryException)
            {
                Log.Write($"Couldn't set volume through NAudio either: {ex2.GetType().Name}: {ex2.Message}");
            }
        }
    }

    private static T Use<T>(Func<IAudioEndpointVolume, T> action)
    {
        var enumerator = (IMMDeviceEnumerator)new MMDeviceEnumerator();
        IMMDevice? device = null;
        object? volume = null;
        try
        {
            Check(enumerator.GetDefaultAudioEndpoint(ERender, EMultimedia, out device));
            var iid = typeof(IAudioEndpointVolume).GUID;
            Check(device.Activate(ref iid, ClsctxAll, IntPtr.Zero, out volume));
            return action((IAudioEndpointVolume)volume);
        }
        finally
        {
            if (volume is not null) Marshal.ReleaseComObject(volume);
            if (device is not null) Marshal.ReleaseComObject(device);
            Marshal.ReleaseComObject(enumerator);
        }
    }

    private static void Check(int hr)
    {
        if (hr < 0) Marshal.ThrowExceptionForHR(hr);
    }

    private const int ERender = 0, EMultimedia = 1, ClsctxAll = 23;

    [ComImport, Guid("BCDE0395-E52F-467C-8E3D-C4579291692E")]
    private class MMDeviceEnumerator { }

    [ComImport, Guid("A95664D2-9614-4F35-A746-DE8DB63617E6"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IMMDeviceEnumerator
    {
        [PreserveSig] int EnumAudioEndpoints(int dataFlow, int stateMask, out IntPtr devices);
        [PreserveSig] int GetDefaultAudioEndpoint(int dataFlow, int role, out IMMDevice device);
    }

    [ComImport, Guid("D666063F-1587-4E43-81F1-B948E807363F"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IMMDevice
    {
        [PreserveSig]
        int Activate(ref Guid iid, int clsCtx, IntPtr activationParams, [MarshalAs(UnmanagedType.IUnknown)] out object iface);
    }

    // Methods in vtable order; only the ones we call need correct signatures, but all must be present up to them.
    [ComImport, Guid("5CDF2C82-841E-4546-9722-0CF74078229A"), InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
    private interface IAudioEndpointVolume
    {
        [PreserveSig] int RegisterControlChangeNotify(IntPtr notify);
        [PreserveSig] int UnregisterControlChangeNotify(IntPtr notify);
        [PreserveSig] int GetChannelCount(out uint count);
        [PreserveSig] int SetMasterVolumeLevel(float levelDb, ref Guid context);
        [PreserveSig] int SetMasterVolumeLevelScalar(float level, ref Guid context);
        [PreserveSig] int GetMasterVolumeLevel(out float levelDb);
        [PreserveSig] int GetMasterVolumeLevelScalar(out float level);
        [PreserveSig] int SetChannelVolumeLevel(uint channel, float levelDb, ref Guid context);
        [PreserveSig] int SetChannelVolumeLevelScalar(uint channel, float level, ref Guid context);
        [PreserveSig] int GetChannelVolumeLevel(uint channel, out float levelDb);
        [PreserveSig] int GetChannelVolumeLevelScalar(uint channel, out float level);
        [PreserveSig] int SetMute([MarshalAs(UnmanagedType.Bool)] bool mute, ref Guid context);
        [PreserveSig] int GetMute([MarshalAs(UnmanagedType.Bool)] out bool mute);
    }
}
