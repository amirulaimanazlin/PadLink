using System.Collections.Concurrent;

namespace PadLink.Pc.Media;

/// <summary>
/// Runs Windows Core Audio calls (volume, device lists, the default device) on one dedicated
/// MTA thread. Called from wherever they happen to be (the tray's STA thread, thread-pool threads
/// that some audio code may have left in another COM apartment), these calls failed on some PCs
/// with "Specified cast is not valid". On a thread of their own they always run the same way.
/// </summary>
internal static class CoreAudioThread
{
    private static readonly BlockingCollection<Action> Work = new();
    private static readonly Thread Thread = StartThread();

    private static Thread StartThread()
    {
        var thread = new Thread(() =>
        {
            foreach (var action in Work.GetConsumingEnumerable()) action();
        })
        {
            IsBackground = true,
            Name = "PadLink Core Audio",
        };
        thread.SetApartmentState(ApartmentState.MTA);
        thread.Start();
        return thread;
    }

    /// <summary>Runs <paramref name="call"/> on the audio thread and returns its result (or rethrows).</summary>
    public static T Run<T>(Func<T> call)
    {
        if (Thread.CurrentThread == Thread) return call();
        var done = new TaskCompletionSource<T>(TaskCreationOptions.RunContinuationsAsynchronously);
        Work.Add(() =>
        {
            try { done.SetResult(call()); }
            catch (Exception ex) { done.SetException(ex); }
        });
        if (!done.Task.Wait(TimeSpan.FromSeconds(5)))
            throw new TimeoutException("Windows' audio service didn't answer.");
        return done.Task.GetAwaiter().GetResult();
    }

    public static void Run(Action call) => Run(() => { call(); return 0; });
}
