using System.Diagnostics;
using System.Text.Json;

namespace TunesLinkBridge;

internal sealed class IsolatedItunesController : IMediaController
{
    private readonly ItunesWorkerClient interactiveWorker;
    private readonly ItunesWorkerClient libraryWorker;

    internal IsolatedItunesController(string workerArgument = "--itunes-worker",
                                      bool diagnostics = true,
                                      TimeSpan? workerIdleTimeout = null,
                                      string? configDirectory = null)
    {
        interactiveWorker = new(workerArgument, diagnostics, workerIdleTimeout, configDirectory);
        libraryWorker = new(workerArgument, diagnostics, workerIdleTimeout, configDirectory);
    }

    public Task<PlaybackState> GetStateAsync(CancellationToken cancellationToken = default) =>
        interactiveWorker.GetStateAsync(cancellationToken);

    public Task<LibraryPage> GetLibraryAsync(string query, int offset, int limit,
        CancellationToken cancellationToken = default) =>
        libraryWorker.GetLibraryAsync(query, offset, limit, cancellationToken);

    public Task<LibraryCollectionPage> GetCollectionsAsync(string kind, string query, int offset,
        int limit, CancellationToken cancellationToken = default) =>
        libraryWorker.GetCollectionsAsync(kind, query, offset, limit, cancellationToken);

    public Task<LibraryCollectionPage> GetCollectionAlbumsAsync(string kind, string id, string query,
        int offset, int limit, CancellationToken cancellationToken = default) =>
        libraryWorker.GetCollectionAlbumsAsync(kind, id, query, offset, limit, cancellationToken);

    public Task<LibraryPage> GetCollectionTracksAsync(string kind, string id, string query,
        int offset, int limit, CancellationToken cancellationToken = default) =>
        libraryWorker.GetCollectionTracksAsync(kind, id, query, offset, limit, cancellationToken);

    public Task PlayTrackAsync(PlaybackSelection selection,
        CancellationToken cancellationToken = default) =>
        interactiveWorker.PlayTrackAsync(selection, cancellationToken);

    public Task ExecuteAsync(PlayerCommand command, CancellationToken cancellationToken = default) =>
        interactiveWorker.ExecuteAsync(command, cancellationToken);

    public Task<ArtworkData?> GetArtworkAsync(string id, int maxSize,
        CancellationToken cancellationToken = default) =>
        libraryWorker.GetArtworkAsync(id, maxSize, cancellationToken);

    internal ItunesWorkerClient InteractiveWorker => interactiveWorker;
    internal ItunesWorkerClient LibraryWorker => libraryWorker;

    public void Dispose()
    {
        libraryWorker.Dispose();
        interactiveWorker.Dispose();
    }
}

internal sealed class ItunesWorkerClient : IDisposable
{
    private static readonly TimeSpan CancelDrainTimeout = TimeSpan.FromSeconds(2);

    private readonly SemaphoreSlim requestGate = new(1, 1);
    private readonly string workerArgument;
    private readonly string? configDirectory;
    private readonly bool diagnostics;
    private readonly TimeSpan workerIdleTimeout;
    private readonly System.Threading.Timer idleTimer;
    private Process? worker;
    private BoundedLineReader? workerResponses;
    private int nextRequestId;
    private int workerGeneration;
    private Task indexJob = Task.CompletedTask;
    private Exception? indexFailure;
    private bool disposed;

    internal ItunesWorkerClient(string workerArgument, bool diagnostics,
                                TimeSpan? workerIdleTimeout, string? configDirectory = null)
    {
        this.workerArgument = workerArgument;
        // The worker keeps its library index and playback queue beside the bridge's own data.
        this.configDirectory = string.IsNullOrWhiteSpace(configDirectory)
            ? null : Path.GetFullPath(configDirectory);
        this.diagnostics = diagnostics;
        // Keep the isolated worker alive long enough to reuse its bounded library snapshot.
        // The process still exits after inactivity and remains isolated from the WinUI host.
        this.workerIdleTimeout = workerIdleTimeout ?? ItunesController.LibrarySnapshotLifetime;
        idleTimer = new(_ => TerminateIdleWorker(), null,
            Timeout.InfiniteTimeSpan, Timeout.InfiniteTimeSpan);
    }

    public Task<PlaybackState> GetStateAsync(CancellationToken cancellationToken = default) =>
        CallAsync(new ItunesWorkerRequest(NextId(), "state"),
            response => response.State ?? throw MissingPayload("state"),
            BridgeProtocol.StateTimeout, cancellationToken);

    public Task<LibraryPage> GetLibraryAsync(string query, int offset, int limit,
        CancellationToken cancellationToken = default) =>
        CallLibraryAsync(new ItunesWorkerRequest(NextId(), "library", query, offset, limit),
            response => response.Library ?? throw MissingPayload("library"),
            BridgeProtocol.LibraryTimeout, cancellationToken);

    public Task<LibraryCollectionPage> GetCollectionsAsync(string kind, string query, int offset,
        int limit, CancellationToken cancellationToken = default) =>
        CallLibraryAsync(new ItunesWorkerRequest(NextId(), "collections", query, offset, limit,
                CollectionKind: kind),
            response => response.Collections ?? throw MissingPayload("collections"),
            BridgeProtocol.CollectionTimeout, cancellationToken);

    public Task<LibraryCollectionPage> GetCollectionAlbumsAsync(string kind, string id, string query,
        int offset, int limit, CancellationToken cancellationToken = default) =>
        CallLibraryAsync(new ItunesWorkerRequest(NextId(), "collectionAlbums", query, offset, limit,
                CollectionKind: kind, CollectionId: id),
            response => response.Collections ?? throw MissingPayload("collection albums"),
            BridgeProtocol.CollectionTimeout, cancellationToken);

    public Task<LibraryPage> GetCollectionTracksAsync(string kind, string id, string query,
        int offset, int limit, CancellationToken cancellationToken = default) =>
        CallLibraryAsync(new ItunesWorkerRequest(NextId(), "collectionTracks", query, offset, limit,
                CollectionKind: kind, CollectionId: id),
            response => response.Library ?? throw MissingPayload("collection tracks"),
            BridgeProtocol.CollectionTimeout, cancellationToken);

    public Task PlayTrackAsync(PlaybackSelection selection,
        CancellationToken cancellationToken = default) =>
        CallAsync(new ItunesWorkerRequest(NextId(), "play",
            TrackId: selection.TrackId,
                CollectionKind: selection.CollectionKind,
                CollectionId: selection.CollectionId),
            _ => true, BridgeProtocol.PlaybackTimeout, cancellationToken);

    public Task ExecuteAsync(PlayerCommand command, CancellationToken cancellationToken = default) =>
        CallAsync(new ItunesWorkerRequest(NextId(), "command", Command: command),
            _ => true, command.Command is "previous" or "shuffle" or "repeat"
                ? BridgeProtocol.PlaybackTimeout : BridgeProtocol.StateTimeout, cancellationToken);

    public Task<ArtworkData?> GetArtworkAsync(string id, int maxSize,
        CancellationToken cancellationToken = default) =>
        CallAsync(new ItunesWorkerRequest(NextId(), "artwork", TrackId: id, MaxSize: maxSize),
            response => response.Artwork, BridgeProtocol.MediaTimeout, cancellationToken);

    internal bool WorkerRunning => worker is { HasExited: false };
    internal int WorkerGeneration => workerGeneration;
    internal void StopWorker() => TerminateWorker();

    internal int NextId() => Interlocked.Increment(ref nextRequestId);

    private async Task<T> CallLibraryAsync<T>(ItunesWorkerRequest request,
        Func<ItunesWorkerResponse, T> select, TimeSpan timeout, CancellationToken token)
    {
        try
        {
            return await CallAsync(request, select, timeout, token).ConfigureAwait(false);
        }
        catch (ItunesWorkerException exception) when (exception.Category == ItunesWorkerFailureCategory.LibraryIndexing)
        {
            // A small library can finish within the original request, including for older phones.
            Task job = indexJob;
            await Task.WhenAny(job, Task.Delay(TimeSpan.FromMilliseconds(350), token)).ConfigureAwait(false);
            token.ThrowIfCancellationRequested();
            if (!job.IsCompleted) throw;
        }
        return await CallAsync(request with { Id = NextId() }, select, timeout, token).ConfigureAwait(false);
    }

    internal async Task<T> CallAsync<T>(ItunesWorkerRequest request,
                                       Func<ItunesWorkerResponse, T> select,
                                       TimeSpan timeout,
                                       CancellationToken cancellationToken)
    {
        ObjectDisposedException.ThrowIf(disposed, this);
        idleTimer.Change(Timeout.InfiniteTimeSpan, Timeout.InfiniteTimeSpan);
        using CancellationTokenSource operation =
            CancellationTokenSource.CreateLinkedTokenSource(cancellationToken);
        operation.CancelAfter(timeout);
        bool entered = false;
        bool terminateOnFailure = true;
        Task<string?>? responseTask = null;
        try
        {
            await requestGate.WaitAsync(operation.Token).ConfigureAwait(false);
            entered = true;
            ObjectDisposedException.ThrowIf(disposed, this);
            Process process = EnsureWorker();
            BoundedLineReader responses = workerResponses!;
            string requestJson = JsonSerializer.Serialize(request, ItunesWorkerProtocol.JsonOptions);
            await process.StandardInput.WriteLineAsync(requestJson.AsMemory(), operation.Token)
                .ConfigureAwait(false);
            await process.StandardInput.FlushAsync(operation.Token).ConfigureAwait(false);
            responseTask = responses.ReadLineAsync(CancellationToken.None);
            string? line = await responseTask.WaitAsync(operation.Token).ConfigureAwait(false);
            if (line is null)
                throw new ItunesWorkerException(ItunesWorkerFailureCategory.Internal,
                    "The iTunes worker stopped unexpectedly");
            ItunesWorkerResponse response;
            try
            {
                response = JsonSerializer.Deserialize<ItunesWorkerResponse>(
                    line, ItunesWorkerProtocol.JsonOptions)
                    ?? throw MalformedResponse("The iTunes worker returned an empty response");
            }
            catch (JsonException exception)
            {
                throw MalformedResponse("The iTunes worker returned malformed data", exception);
            }
            if (response.Id != request.Id)
                throw MalformedResponse("The iTunes worker response was out of sequence");
            if (request.Operation != "indexStep" && NeedsIndex(response))
            {
                terminateOnFailure = false;
                Exception? failure = Interlocked.Exchange(ref indexFailure, null);
                if (failure is not null && !response.Ok)
                    System.Runtime.ExceptionServices.ExceptionDispatchInfo.Throw(failure);
                StartIndexJob();
            }
            if (!response.Ok)
            {
                ItunesWorkerFailureCategory category = FailureCategory(response);
                terminateOnFailure = !ItunesWorkerProtocol.CanReuseWorker(category);
                throw WorkerException(response);
            }
            return select(response);
        }
        catch (OperationCanceledException) when (entered && responseTask is not null)
        {
            if (!await TryCancelPendingRequestAsync(request.Id, responseTask)
                    .ConfigureAwait(false))
            {
                AbandonPendingResponse(responseTask);
                TerminateWorker();
            }
            throw;
        }
        catch (Exception exception)
        {
            if (diagnostics && exception is not OperationCanceledException)
                BridgeDiagnostics.Record("itunes.worker", exception);
            if (entered && terminateOnFailure) TerminateWorker();
            // A broken worker pipe is a worker failure. Left as an IOException, the HTTP layer
            // could not tell it apart from the phone's own connection failing.
            if (exception is IOException)
                throw new ItunesWorkerException(ItunesWorkerFailureCategory.Internal,
                    "The iTunes worker stopped unexpectedly", exception);
            throw;
        }
        finally
        {
            if (entered)
            {
                requestGate.Release();
                if (!disposed)
                    idleTimer.Change(workerIdleTimeout, Timeout.InfiniteTimeSpan);
            }
        }
    }

    private async Task<bool> TryCancelPendingRequestAsync(int requestId,
        Task<string?> pendingResponse)
    {
        Process? process = worker;
        if (process is null || process.HasExited) return false;
        try
        {
            string cancelJson = JsonSerializer.Serialize(
                new ItunesWorkerRequest(NextId(), "cancel", CancelTargetId: requestId),
                ItunesWorkerProtocol.JsonOptions);
            using CancellationTokenSource drain = new(CancelDrainTimeout);
            await process.StandardInput.WriteLineAsync(cancelJson.AsMemory(), drain.Token)
                .ConfigureAwait(false);
            await process.StandardInput.FlushAsync(drain.Token).ConfigureAwait(false);
            string? line = await pendingResponse.WaitAsync(drain.Token).ConfigureAwait(false);
            if (line is null) return false;
            ItunesWorkerResponse? response = JsonSerializer.Deserialize<ItunesWorkerResponse>(
                line, ItunesWorkerProtocol.JsonOptions);
            if (response is null || response.Id != requestId) return false;
            if (NeedsIndex(response)) StartIndexJob();
            return true;
        }
        catch
        {
            return false;
        }
    }

    private static bool NeedsIndex(ItunesWorkerResponse response) => response.IndexPending
        || response.FailureCategory == ItunesWorkerFailureCategory.LibraryIndexing;

    // Called with requestGate held. Each step yields the pipe to other waiting requests.
    private void StartIndexJob()
    {
        if (!disposed && indexJob.IsCompleted) indexJob = BuildIndexAsync();
    }

    private async Task BuildIndexAsync()
    {
        try
        {
            bool pending;
            do
            {
                pending = await CallAsync(new ItunesWorkerRequest(NextId(), "indexStep"),
                    response => response.IndexPending, BridgeProtocol.CollectionTimeout,
                    CancellationToken.None).ConfigureAwait(false);
            } while (!disposed && pending);
        }
        catch (Exception exception)
        {
            Interlocked.Exchange(ref indexFailure, exception);
            if (diagnostics && !disposed) BridgeDiagnostics.Record("library.index", exception);
        }
    }

    private static void AbandonPendingResponse(Task<string?> pendingResponse) =>
        _ = pendingResponse.ContinueWith(
            completed => _ = completed.Exception,
            CancellationToken.None,
            TaskContinuationOptions.OnlyOnFaulted | TaskContinuationOptions.ExecuteSynchronously,
            TaskScheduler.Default);

    private void TerminateIdleWorker()
    {
        if (disposed) return;
        bool entered;
        try { entered = requestGate.Wait(0); }
        catch (ObjectDisposedException) { return; }
        if (!entered) return;
        try
        {
            if (disposed) return;
            if (indexJob.IsCompleted) TerminateWorker();
            else idleTimer.Change(workerIdleTimeout, Timeout.InfiniteTimeSpan);
        }
        finally { requestGate.Release(); }
    }

    private Process EnsureWorker()
    {
        if (worker is { HasExited: false }) return worker;
        TerminateWorker();

        string executable = Environment.ProcessPath
            ?? throw new InvalidOperationException("Could not locate TunesLink Bridge");
        ProcessStartInfo start = new()
        {
            FileName = executable,
            UseShellExecute = false,
            RedirectStandardInput = true,
            RedirectStandardOutput = true,
            RedirectStandardError = true,
            CreateNoWindow = true,
            WindowStyle = ProcessWindowStyle.Hidden
        };
        if (string.Equals(Path.GetFileNameWithoutExtension(executable), "dotnet",
                StringComparison.OrdinalIgnoreCase))
        {
            string assemblyName = System.Reflection.Assembly.GetEntryAssembly()?.GetName().Name
                ?? throw new InvalidOperationException("Could not identify the bridge assembly");
            string assemblyPath = Path.Combine(AppContext.BaseDirectory, assemblyName + ".dll");
            if (!File.Exists(assemblyPath))
                throw new InvalidOperationException("Could not locate the bridge assembly");
            start.ArgumentList.Add(assemblyPath);
        }
        start.ArgumentList.Add(workerArgument);
        if (configDirectory is not null)
        {
            start.ArgumentList.Add(ItunesWorkerHost.ConfigDirectoryOption);
            start.ArgumentList.Add(configDirectory);
        }
        worker = Process.Start(start)
            ?? throw new InvalidOperationException("Could not start the iTunes worker");
        workerResponses = new BoundedLineReader(worker.StandardOutput,
            ItunesWorkerProtocol.MaxResponseCharacters);
        workerGeneration++;
        worker.ErrorDataReceived += (_, _) => { };
        worker.BeginErrorReadLine();
        return worker;
    }

    private static Exception WorkerException(ItunesWorkerResponse response)
    {
        string message = string.IsNullOrWhiteSpace(response.Error)
            ? "iTunes automation failed" : response.Error;
        ItunesWorkerFailureCategory category = FailureCategory(response);
        return category switch
        {
            ItunesWorkerFailureCategory.Validation => new ArgumentException(message),
            ItunesWorkerFailureCategory.NotFound => new MediaNotFoundException(message),
            _ => new ItunesWorkerException(category, message)
        };
    }

    private static ItunesWorkerFailureCategory FailureCategory(ItunesWorkerResponse response) =>
        response.FailureCategory
        ?? (response.ErrorType == nameof(ArgumentException)
            ? ItunesWorkerFailureCategory.Validation
            : ItunesWorkerFailureCategory.Internal);

    private static ItunesWorkerException MissingPayload(string operation) =>
        MalformedResponse($"The iTunes worker did not return {operation} data");

    private static ItunesWorkerException MalformedResponse(string message,
        Exception? innerException = null) =>
        new(ItunesWorkerFailureCategory.MalformedResponse, message, innerException);

    private void TerminateWorker()
    {
        Process? process = worker;
        worker = null;
        workerResponses = null;
        if (process is null) return;
        try
        {
            if (!process.HasExited) process.Kill(entireProcessTree: true);
        }
        catch { }
        try { process.WaitForExit(1500); } catch { }
        process.Dispose();
    }

    public void Dispose()
    {
        if (disposed) return;
        disposed = true;
        using ManualResetEvent callbacksFinished = new(false);
        idleTimer.Dispose(callbacksFinished);
        callbacksFinished.WaitOne(TimeSpan.FromSeconds(2));
        bool entered = false;
        try { entered = requestGate.Wait(TimeSpan.FromSeconds(2)); }
        catch (ObjectDisposedException) { }
        try { TerminateWorker(); }
        finally
        {
            if (entered)
            {
                requestGate.Release();
                requestGate.Dispose();
            }
        }
    }
}
