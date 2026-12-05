using System.Text.Json.Serialization;

namespace TunesLinkBridge;

internal sealed record PlaybackState(
    bool ITunesAvailable,
    bool Playing,
    string Title,
    string Artist,
    string Album,
    double Duration,
    double Position,
    int Volume,
    string ArtworkId,
    string TrackId,
    bool ShuffleEnabled,
    string RepeatMode);

internal sealed record ArtworkData(string Id, byte[] Bytes, string ContentType);

/// <param name="PlayedAt">When a song in the listening history was played, in Unix milliseconds;
/// null, and left out of the wire, for every other list.</param>
internal sealed record LibraryTrack(
    string Id,
    string Title,
    string Artist,
    string Album,
    double Duration,
    int TrackNumber,
    int DiscNumber,
    string ArtworkId,
    string AlbumArtist,
    [property: JsonIgnore(Condition = JsonIgnoreCondition.WhenWritingNull)] long? PlayedAt = null);

internal sealed record LibraryPage(
    IReadOnlyList<LibraryTrack> Items,
    int Offset,
    int Limit,
    int Total,
    bool HasMore,
    string Revision = "");

internal sealed record LibraryCollection(
    string Id,
    string Title,
    string Subtitle,
    int TrackCount,
    string ArtworkId);

/// <summary>Where the titles starting with <see cref="Label"/> begin in a sorted list.</summary>
internal sealed record LibrarySection(string Label, int Offset);

/// <summary>
/// One page of a list of collections. <see cref="Sections"/> indexes the whole list, not only
/// this page, so a phone can jump to a letter; it is empty when the list cannot be indexed.
/// </summary>
internal sealed record LibraryCollectionPage(
    IReadOnlyList<LibraryCollection> Items,
    int Offset,
    int Limit,
    int Total,
    bool HasMore,
    string Revision = "",
    IReadOnlyList<LibrarySection>? Sections = null);

internal sealed record PlayerCommand(string Command, double? Value);

internal sealed record PlaybackSelection(
    string TrackId,
    string CollectionKind = "",
    string CollectionId = "");

internal interface IMediaController : IDisposable
{
    Task<PlaybackState> GetStateAsync(CancellationToken cancellationToken = default);
    Task<LibraryPage> GetLibraryAsync(string query, int offset, int limit,
        CancellationToken cancellationToken = default);
    Task<LibraryCollectionPage> GetCollectionsAsync(string kind, string query, int offset,
        int limit, CancellationToken cancellationToken = default);
    Task<LibraryCollectionPage> GetCollectionAlbumsAsync(string kind, string id, string query,
        int offset, int limit, CancellationToken cancellationToken = default) =>
        CollectionAlbums.ReadAsync(this, kind, id, query, offset, limit, cancellationToken);
    Task<LibraryPage> GetCollectionTracksAsync(string kind, string id, string query, int offset,
        int limit, CancellationToken cancellationToken = default);
    Task PlayTrackAsync(PlaybackSelection selection,
        CancellationToken cancellationToken = default);
    Task ExecuteAsync(PlayerCommand command, CancellationToken cancellationToken = default);
    Task<ArtworkData?> GetArtworkAsync(string id, int maxSize,
        CancellationToken cancellationToken = default);
}

internal sealed record BridgeOptions(
    int Port = BridgeProtocol.DefaultPort,
    int DiscoveryPort = BridgeProtocol.DefaultDiscoveryPort,
    bool Headless = false,
    bool Demo = false,
    bool Background = false,
    string? ForcedPairCode = null,
    string? ConfigDirectory = null,
    bool LegacyState = false,
    string? ComputerName = null);
