using System.Text;
using System.Text.Json;

namespace TunesLinkBridge;

/// <summary>One play of a song, newest first in <see cref="ListeningHistory"/>.</summary>
internal sealed record HistoryEntry(
    string TrackId,
    string Title,
    string Artist,
    string Album,
    double Duration,
    string ArtworkId,
    DateTimeOffset PlayedAt);

/// <summary>
/// The songs iTunes has played on this computer while the bridge was running, newest first. A song
/// counts once it has played for <see cref="CountedSeconds"/> seconds, or half of a shorter song,
/// so skipping through songs does not fill the history. Every play is kept, so a song played twice
/// is listed twice. The history stays on this computer and holds the latest
/// <see cref="MaxEntries"/> plays.
/// </summary>
internal sealed class ListeningHistory
{
    internal const int MaxEntries = 500;
    internal const double CountedSeconds = 30;
    internal const int SchemaVersion = 1;
    private const int MaxFileBytes = 4 * 1024 * 1024;
    // A position this far behind the last one is the song starting over, not a jitter.
    private const double RestartSeconds = 3;

    private sealed record Envelope(int SchemaVersion, HistoryEntry[] Entries);

    private readonly object gate = new();
    private readonly string? path;
    private readonly IAtomicFilePersistence persistence;
    private readonly TimeProvider timeProvider;
    private readonly List<HistoryEntry> entries;
    private string? listeningTrackId;
    private double listeningPosition;
    private bool listeningCounted;

    /// <param name="configDirectory">Where the history is kept; null keeps it in memory only.</param>
    internal ListeningHistory(string? configDirectory, TimeProvider? timeProvider = null,
        IAtomicFilePersistence? persistence = null)
    {
        path = configDirectory is null ? null : Path.Combine(configDirectory, "listening-history.json");
        this.persistence = persistence ?? AtomicFilePersistence.Instance;
        this.timeProvider = timeProvider ?? TimeProvider.System;
        entries = Load(path);
    }

    internal int Count
    {
        get { lock (gate) return entries.Count; }
    }

    /// <summary>
    /// Follows what iTunes is playing. Call it with every state sampled from iTunes, in order;
    /// samples a few seconds apart are enough.
    /// </summary>
    internal void Observe(PlaybackState state)
    {
        HistoryEntry? counted = null;
        HistoryEntry[]? snapshot = null;
        lock (gate)
        {
            if (!state.ITunesAvailable || string.IsNullOrEmpty(state.TrackId))
            {
                listeningTrackId = null;
                return;
            }
            bool restarted = listeningTrackId == state.TrackId
                && state.Position + RestartSeconds < listeningPosition;
            if (listeningTrackId != state.TrackId || restarted)
            {
                listeningTrackId = state.TrackId;
                listeningCounted = false;
            }
            listeningPosition = state.Position;
            if (listeningCounted || !state.Playing || state.Position < CountedAfter(state.Duration))
                return;
            listeningCounted = true;
            counted = new HistoryEntry(state.TrackId, state.Title, state.Artist, state.Album,
                state.Duration, state.ArtworkId, timeProvider.GetUtcNow());
            entries.Insert(0, counted);
            if (entries.Count > MaxEntries) entries.RemoveRange(MaxEntries, entries.Count - MaxEntries);
            snapshot = [.. entries];
        }
        Save(snapshot);
    }

    /// <summary>How far into a song it has to play to count.</summary>
    internal static double CountedAfter(double duration) =>
        duration > 0 ? Math.Min(CountedSeconds, duration / 2) : CountedSeconds;

    internal LibraryPage Page(int offset, int limit)
    {
        lock (gate)
        {
            int safeLimit = Math.Clamp(limit, 1, 60);
            int safeOffset = Math.Clamp(offset, 0, entries.Count);
            LibraryTrack[] page = [.. entries.Skip(safeOffset).Take(safeLimit).Select(entry =>
                new LibraryTrack(entry.TrackId, entry.Title, entry.Artist, entry.Album,
                    entry.Duration, 0, 0, entry.ArtworkId, "",
                    entry.PlayedAt.ToUnixTimeMilliseconds()))];
            return new LibraryPage(page, safeOffset, safeLimit, entries.Count,
                safeOffset + page.Length < entries.Count, Revision());
        }
    }

    // Every new play changes the revision, so a phone holding older pages starts over.
    private string Revision() => entries.Count == 0
        ? "history:0"
        : string.Create(System.Globalization.CultureInfo.InvariantCulture,
            $"history:{entries.Count}:{entries[0].PlayedAt.ToUnixTimeMilliseconds()}");

    private void Save(HistoryEntry[]? snapshot)
    {
        if (path is null || snapshot is null) return;
        try
        {
            persistence.WriteText(path, JsonSerializer.Serialize(new Envelope(SchemaVersion, snapshot)));
        }
        catch (Exception exception)
        {
            // The play stays listed until the bridge closes; the next one tries to save again.
            BridgeDiagnostics.Record("history.save", exception);
        }
    }

    private static List<HistoryEntry> Load(string? path)
    {
        if (path is null) return [];
        try
        {
            using FileStream stream = new(path, FileMode.Open, FileAccess.Read, FileShare.Read);
            if (stream.Length is <= 0 or > MaxFileBytes) return [];
            using StreamReader reader = new(stream, Encoding.UTF8);
            Envelope? value = JsonSerializer.Deserialize<Envelope>(reader.ReadToEnd());
            if (value?.SchemaVersion != SchemaVersion || value.Entries is null) return [];
            return [.. value.Entries
                .Where(entry => entry is not null && !string.IsNullOrEmpty(entry.TrackId))
                .Select(entry => entry with
                {
                    Title = entry.Title ?? "",
                    Artist = entry.Artist ?? "",
                    Album = entry.Album ?? "",
                    ArtworkId = entry.ArtworkId ?? "",
                })
                .Take(MaxEntries)];
        }
        catch (FileNotFoundException) { return []; }
        catch (DirectoryNotFoundException) { return []; }
        catch (Exception exception)
        {
            // An unreadable history starts empty rather than keeping the bridge from starting.
            BridgeDiagnostics.Record("history.load", exception);
            return [];
        }
    }
}
