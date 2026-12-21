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

    /// <summary>
    /// Runs <paramref name="call"/> on the audio thread and returns its result (or rethrows).
    /// Windows sometimes answers a call with "Specified cast is not valid" for a moment (seen
    /// around device changes): that is tried again, then once more on a fresh thread.
    /// </summary>
    public static T Run<T>(Func<T> call, [CallerMemberName] string what = "")
    {
        // A call made from inside another one: the outer call does the retrying.
        if (Thread.CurrentThread.Name == "PadLink Core Audio") return call();
        for (int attempt = 0; ; attempt++)
        {
            try
            {
                var result = RunOnce(call, what);
                if (attempt > 0) Log.Write($"Windows' audio service answered on try {attempt + 1} ({what})");
                return result;
            }
            catch (InvalidCastException) when (attempt < 2)
            {
                if (attempt == 1) Recycle();
                else Thread.Sleep(150);
            }
        }
    }

    /// <summary>Leaves the current audio thread behind; the next calls get a fresh one.</summary>
    private static void Recycle()
    {
        lock (Gate)
        {
            _worker.Work.CompleteAdding();
            _worker = new Worker();
        }
    }

    private static T RunOnce<T>(Func<T> call, string what)
    {
        Worker worker;
        lock (Gate)
        {
            if (DateTime.UtcNow < _giveUpUntil)
                throw new TimeoutException("Windows' audio service isn't answering.");
            worker = _worker;
        }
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
            return RunOnce(call, what);
        }

        // WaitAny, not Wait: Wait would wrap the call's own exception in an AggregateException.
        if (Task.WaitAny([done.Task], Timeout) < 0)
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
