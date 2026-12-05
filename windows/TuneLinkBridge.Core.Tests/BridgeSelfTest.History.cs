using System.Globalization;

namespace TunesLinkBridge;

internal static partial class BridgeSelfTest
{
    private static async Task TestListeningHistoryAsync(string rootDirectory)
    {
        MutableTimeProvider clock = new(DateTimeOffset.Parse("2026-12-05T09:00:00Z",
            CultureInfo.InvariantCulture));
        string directory = Path.Combine(rootDirectory, "listening-history");
        ListeningHistory history = new(directory, clock);
        static PlaybackState Playing(string id, double position, double duration = 240,
            bool playing = true) =>
            new(true, playing, "Song " + id, "Artist", "Album", duration, position, 50,
                "art-" + id, id, false, "off");

        history.Observe(Playing("a", 5));
        history.Observe(Playing("a", 29));
        Ensure(history.Count == 0, "a song does not count before it has played 30 seconds");
        history.Observe(Playing("a", 31));
        history.Observe(Playing("a", 120));
        Ensure(history.Count == 1, "a song counts once per play");
        history.Observe(Playing("b", 2));
        history.Observe(Playing("c", 1));
        Ensure(history.Count == 1, "skipping through songs leaves no history");
        history.Observe(Playing("d", 9, duration: 16));
        Ensure(history.Count == 2, "a short song counts after half of it");
        history.Observe(Playing("e", 200, playing: false));
        Ensure(history.Count == 2, "a paused song does not count by being moved forward");

        clock.Advance(TimeSpan.FromMinutes(5));
        history.Observe(Playing("a", 40));
        history.Observe(Playing("a", 1));
        history.Observe(Playing("a", 35));
        Ensure(history.Count == 4, "a song played again, or repeated, counts again");
        history.Observe(Playing("f", 60) with { ITunesAvailable = false });
        history.Observe(Playing("", 60));
        Ensure(history.Count == 4, "nothing counts while iTunes is closed or has no song");

        LibraryPage first = history.Page(0, 3);
        Ensure(first.Total == 4 && first.HasMore && first.Items.Count == 3
            && first.Items[0].Id == "a" && first.Items[2].Id == "d",
            "the history is paged newest first");
        Ensure(first.Items[0].PlayedAt == clock.GetUtcNow().ToUnixTimeMilliseconds()
            && first.Items[0].ArtworkId == "art-a" && first.Items[0].Title == "Song a",
            "each play keeps the song, its artwork, and when it was played");
        Ensure(history.Page(3, 3).Items.Count == 1 && history.Page(10, 3).Items.Count == 0,
            "pages past the end are empty");
        string revision = first.Revision;
        clock.Advance(TimeSpan.FromMinutes(5));
        history.Observe(Playing("g", 40));
        Ensure(history.Page(0, 3).Revision != revision, "a new play changes the revision");

        ListeningHistory reloaded = new(directory, clock);
        Ensure(reloaded.Count == 5 && reloaded.Page(0, 1).Items[0].Id == "g",
            "the history survives the bridge restarting");

        for (int play = 0; play < ListeningHistory.MaxEntries + 5; play++)
        {
            history.Observe(Playing("bulk" + play, 0));
            history.Observe(Playing("bulk" + play, 40));
        }
        Ensure(history.Count == ListeningHistory.MaxEntries
            && history.Page(0, 1).Items[0].Id == "bulk" + (ListeningHistory.MaxEntries + 4),
            "the history keeps only the latest plays");

        ListeningHistory failing = new(Path.Combine(rootDirectory, "unwritable-history"), clock,
            new FailingPersistence());
        failing.Observe(Playing("a", 40));
        Ensure(failing.Count == 1, "a failed save keeps the play listed");

        File.WriteAllText(Path.Combine(directory, "listening-history.json"), "{ not json");
        Ensure(new ListeningHistory(directory, clock).Count == 0,
            "an unreadable history starts empty");

        using CountingMediaController media = new();
        ListeningHistory hubHistory = new(null, clock);
        using (PlaybackStateHub hub = new(media, clock, hubHistory, mediaRunning: () => false))
        {
            await Task.Delay(100);
            Ensure(media.StateRequests == 0,
                "with iTunes closed the history never connects to it");
            _ = await hub.GetStateAsync();
            Ensure(media.StateRequests == 1, "a phone's request still reads the state");
        }
        Ensure(new LibraryTrack("id", "t", "a", "al", 1, 0, 0, "", "").PlayedAt is null
            && !System.Text.Json.JsonSerializer.Serialize(
                new LibraryTrack("id", "t", "a", "al", 1, 0, 0, "", "")).Contains("PlayedAt",
                StringComparison.Ordinal),
            "songs outside the history carry no play time on the wire");
    }
}
