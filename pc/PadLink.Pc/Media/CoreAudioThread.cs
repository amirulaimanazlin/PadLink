using System.Collections.Concurrent;
using System.Runtime.CompilerServices;

namespace PadLink.Pc.Media;

/// <summary>
/// Runs Windows Core Audio calls (volume, device lists, the default device) on a dedicated MTA
/// thread. Called from wherever they happen to be (the tray's STA thread, thread-pool threads),
/// these calls failed on some PCs with "Specified cast is not valid".
///
/// Windows' audio service can also leave a call hanging. One hung call must not hold up all the
/// ones after it (that made phones time out while connecting), so a call that takes too long is
/// left behind on its thread and the next calls get a fresh thread.
/// </summary>
internal static class CoreAudioThread
{
    private static readonly TimeSpan Timeout = TimeSpan.FromSeconds(3);
    /// <summary>After this many stuck threads, stop trying for a while instead of piling up more.</summary>
    private const int MaxStuck = 4;
    private static readonly TimeSpan GiveUpFor = TimeSpan.FromMinutes(1);

    private static readonly object Gate = new();
    private static Worker _worker = new();
    private static int _stuck;
    private static DateTime _giveUpUntil;

    private sealed class Worker
    {
        public readonly BlockingCollection<Action> Work = new();
        public readonly Thread Thread;

        public Worker()
        {
            Thread = new Thread(() =>
            {
                foreach (var action in Work.GetConsumingEnumerable()) action();
            })
            {
                IsBackground = true,
                Name = "PadLink Core Audio",
            };
            Thread.SetApartmentState(ApartmentState.MTA);
            Thread.Start();
        }
    }

    /// <summary>Runs <paramref name="call"/> on the audio thread and returns its result (or rethrows).</summary>
    public static T Run<T>(Func<T> call, [CallerMemberName] string what = "")
    {
        Worker worker;
        lock (Gate)
        {
            if (DateTime.UtcNow < _giveUpUntil)
                throw new TimeoutException("Windows' audio service isn't answering.");
            worker = _worker;
        }
        // Already on an audio thread (a call made from inside another one): just run it.
        if (Thread.CurrentThread.Name == "PadLink Core Audio") return call();

        var done = new TaskCompletionSource<T>(TaskCreationOptions.RunContinuationsAsynchronously);
        try
        {
            worker.Work.Add(() =>
            {
                try { done.SetResult(call()); }
                catch (Exception ex) { done.SetException(ex); }
            });
        }
        catch (InvalidOperationException)
        {
            // That thread was just left behind: try again on the new one.
            return Run(call, what);
        }

        if (!done.Task.Wait(Timeout))
        {
            lock (Gate)
            {
                if (_worker == worker)
                {
                    worker.Work.CompleteAdding();
                    if (++_stuck >= MaxStuck)
                    {
                        _giveUpUntil = DateTime.UtcNow + GiveUpFor;
                        _stuck = 0;
                    }
                    _worker = new Worker();
                    Log.Write($"Windows' audio service didn't answer ({what}); carrying on without it");
                }
            }
            throw new TimeoutException("Windows' audio service didn't answer.");
        }
        return done.Task.GetAwaiter().GetResult();
    }

    public static void Run(Action call, [CallerMemberName] string what = "") => Run(() => { call(); return 0; }, what);
}
