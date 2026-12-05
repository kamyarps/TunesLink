package com.kamyarps.tuneslink

import android.graphics.Bitmap
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

internal enum class TunesLinkDestination { Library, NowPlaying, Search }

internal enum class RepeatMode(val wireValue: Double) {
    Off(0.0),
    All(2.0),
    One(1.0),
    ;

    fun next(): RepeatMode = when (this) {
        Off -> All
        All -> One
        One -> Off
    }

    companion object {
        fun fromWire(value: String): RepeatMode = when (value) {
            "all" -> All
            "one" -> One
            else -> Off
        }
    }
}

internal enum class LibraryBrowseKind(val wireValue: String) {
    Playlists("playlists"),
    Artists("artists"),
    Albums("albums"),
    Songs("songs"),
    Genres("genres"),
    /** The songs played on the computer, newest first. */
    History("history"),
    ;

    /** Songs and History list songs directly instead of collections to open. */
    val listsSongs: Boolean get() = this == Songs || this == History
}

internal sealed interface TunesLinkRoute {
    data object Welcome : TunesLinkRoute
    data object LocalNetworkPermission : TunesLinkRoute
    data object Connecting : TunesLinkRoute
    data class Connected(val destination: TunesLinkDestination) : TunesLinkRoute
}

internal sealed interface ConnectionState {
    data object Unpaired : ConnectionState
    data object Discovering : ConnectionState
    data object Pairing : ConnectionState
    data object Connecting : ConnectionState
    data class Connected(val computer: String) : ConnectionState
    data class RecoverableFailure(val computer: String) : ConnectionState
    data class Unauthorized(val computer: String) : ConnectionState
    data class IdentityChanged(val computer: String) : ConnectionState
}

internal data class PlayerUiState(
    val iTunesAvailable: Boolean = true,
    val playing: Boolean = false,
    val title: String = "",
    val artist: String = "",
    val album: String = "",
    val duration: Double = 0.0,
    val position: Double = 0.0,
    val volume: Int = 0,
    val artworkId: String = "",
    val trackId: String = "",
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.Off,
    val artworkState: ArtworkLoadState = ArtworkLoadState.Empty,
    val pendingMutations: Map<PlaybackAction, PendingMutation> = emptyMap(),
    val commandError: String? = null,
    /** The artwork ID the visible bitmap was loaded for. */
    val artworkOwnerId: String = "",
) {
    val artwork: Bitmap? get() = artworkState.visibleBitmap

    /**
     * False while a previous song's cover is still shown during a track change, so its
     * description must not name the new song.
     */
    val artworkIsCurrent: Boolean
        get() = artwork != null && artworkOwnerId.isNotEmpty() && artworkOwnerId == artworkId

    fun pending(action: PlaybackAction): PendingMutation? = pendingMutations[action]

    fun hasPendingConflict(action: PlaybackAction): Boolean {
        val fields = action.playerFields()
        return pendingMutations.values.any { mutation ->
            mutation.affectedFields.any(fields::contains)
        }
    }
}

internal enum class HapticIntent { None, Confirm, Reject }

internal data class UiAnnouncement(
    val id: Long,
    val messageRes: Int,
    val arguments: List<Any> = emptyList(),
    val quantity: Int? = null,
    val hapticIntent: HapticIntent = HapticIntent.None,
)

internal data class TrackUiState(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val duration: Double,
    val artworkId: String,
    val trackNumber: Int = 0,
    val discNumber: Int = 0,
    val albumArtist: String = "",
    /** When this play in the listening history happened, in Unix milliseconds; 0 elsewhere. */
    val playedAt: Long = 0,
) {
    /** Unique within a list: the history can hold a song more than once, at different times. */
    val rowKey: String get() = if (playedAt > 0) "$id@$playedAt" else id
}

internal data class LibraryCollectionUiState(
    val id: String,
    val title: String,
    val subtitle: String,
    val trackCount: Int,
    val artworkId: String,
)

internal data class SelectedLibraryCollection(
    val kind: LibraryBrowseKind,
    val id: String,
    val title: String,
    val subtitle: String,
)

internal enum class LibraryBrowseTarget { Collections, Tracks }

internal data class LibraryPageCursor(
    val total: Int = 0,
    val windowStart: Int = 0,
    val revision: String = "",
    val hasMore: Boolean = false,
    val hasPrevious: Boolean = false,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val isLoadingPrevious: Boolean = false,
    val error: String? = null,
    /** Which page failed; null when the window itself could not load. */
    val errorDirection: PageDirection? = null,
) {
    val isBusy: Boolean get() = isLoading || isLoadingMore || isLoadingPrevious

    /** A failed earlier page is offered above the rows; every other failure below them. */
    val showsPreviousError: Boolean
        get() = error != null && hasPrevious && errorDirection == PageDirection.Previous
    val showsTrailingError: Boolean
        get() = error != null && !showsPreviousError
}

/** Where the titles filed under [label] begin in the whole list of collections. */
internal data class LibrarySectionUiState(val label: String, val offset: Int)

internal data class LibraryBrowseUiState(
    val kind: LibraryBrowseKind? = null,
    val selectedCollection: SelectedLibraryCollection? = null,
    val collections: List<LibraryCollectionUiState> = emptyList(),
    val tracks: List<TrackUiState> = emptyList(),
    val collectionsCursor: LibraryPageCursor = LibraryPageCursor(),
    val tracksCursor: LibraryPageCursor = LibraryPageCursor(),
    val albumParent: SelectedLibraryCollection? = null,
    val parentBrowse: LibraryBrowseUiState? = null,
    val collectionScrollIndex: Int = 0,
    val collectionScrollOffset: Int = 0,
    /** What the user typed to narrow this list of collections. */
    val filterText: String = "",
    /** The filter [collections] were loaded with; trails [filterText] while typing settles. */
    val collectionsFilter: String = "",
    /** The letter index of the whole list of collections; empty when the computer sent none. */
    val collectionSections: List<LibrarySectionUiState> = emptyList(),
) {
    val canNavigateUp: Boolean get() = kind != null
    /** Artists, albums, genres, and playlists can be narrowed; Songs is what Search is for. */
    val filterable: Boolean get() = kind != null && !kind.listsSongs
    /** A list with nothing in it at all has nothing to narrow; a narrowed one keeps its field. */
    val showsFilterField: Boolean
        get() = filterable && (filterText.isNotEmpty() || collectionsFilter.isNotEmpty() ||
            collections.isNotEmpty())
    val showingTracks: Boolean
        get() = kind?.listsSongs == true || selectedCollection != null
    val visibleTarget: LibraryBrowseTarget
        get() = if (showingTracks) LibraryBrowseTarget.Tracks else LibraryBrowseTarget.Collections

    fun cursor(target: LibraryBrowseTarget): LibraryPageCursor =
        if (target == LibraryBrowseTarget.Tracks) tracksCursor else collectionsCursor

    fun withCursor(target: LibraryBrowseTarget, cursor: LibraryPageCursor): LibraryBrowseUiState =
        if (target == LibraryBrowseTarget.Tracks) {
            copy(tracksCursor = cursor)
        } else {
            copy(collectionsCursor = cursor)
        }

    val visibleItemsEmpty: Boolean get() = if (showingTracks) tracks.isEmpty() else collections.isEmpty()
    fun itemCount(target: LibraryBrowseTarget): Int =
        if (target == LibraryBrowseTarget.Tracks) tracks.size else collections.size
    val visibleCursor: LibraryPageCursor get() = cursor(visibleTarget)
    val total: Int get() = visibleCursor.total
    val hasMore: Boolean get() = visibleCursor.hasMore
    val isLoading: Boolean get() = visibleCursor.isLoading
    val isLoadingMore: Boolean get() = visibleCursor.isLoadingMore
    val isLoadingPrevious: Boolean get() = visibleCursor.isLoadingPrevious
    val error: String? get() = visibleCursor.error
}

internal data class LibraryUiState(
    val editingQuery: String = "",
    val loadedQuery: String? = null,
    val items: List<TrackUiState> = emptyList(),
    val total: Int = 0,
    val windowStart: Int = 0,
    val revision: String = "",
    val hasMore: Boolean = false,
    val hasPrevious: Boolean = false,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val isLoadingPrevious: Boolean = false,
    val error: String? = null,
    val searchActive: Boolean = false,
    /** A query is waiting for the computer; no results are shown for it yet. */
    val awaitingConnection: Boolean = false,
    /** Which page load produced [error]; null when the whole search failed. */
    val errorDirection: PageDirection? = null,
    /** The query [items] belong to; an earlier query's rows stay up only while the next loads. */
    val resultsQuery: String? = null,
)

internal sealed interface TunesLinkModal {
    data class Pairing(val bridge: BridgeClient.BridgeInfo) : TunesLinkModal
    data object ManualAddress : TunesLinkModal
    data object ConnectionDetails : TunesLinkModal
    data object Privacy : TunesLinkModal
    data object PcSetup : TunesLinkModal
    data object ForgetConfirmation : TunesLinkModal
}

internal data class TunesLinkUiState(
    val route: TunesLinkRoute = TunesLinkRoute.Welcome,
    val connection: ConnectionState = ConnectionState.Unpaired,
    val bridgeName: String = "",
    val bridgeAddress: String = "",
    val navigation: NavigationState = NavigationState(),
    val modalPresentation: ModalPresentation? = null,
    val discovered: List<BridgeClient.BridgeInfo> = emptyList(),
    val discoveryError: String? = null,
    /** Local network access was denied without a rationale: only Settings can grant it now. */
    val localNetworkBlocked: Boolean = false,
    val manualAddress: String = "",
    val manualAddressError: String? = null,
    val pairing: PairingUiState = PairingUiState(),
    val library: LibraryUiState = LibraryUiState(),
    val browse: LibraryBrowseUiState = LibraryBrowseUiState(),
    val player: PlayerUiState = PlayerUiState(),
    val announcement: UiAnnouncement? = null,
    val manualResolutionBusy: Boolean = false,
    val revocationRetryBusy: Boolean = false,
    val pendingRevocationCount: Int = 0,
    val forgetBusy: Boolean = false,
    val forgetError: String? = null,
    /** While choosing another computer: the still-paired computer the user can return to. */
    val returnComputer: String? = null,
) {
    val modal: TunesLinkModal? get() = modalPresentation?.destination
    val pairingCode: String get() = pairing.code
    val pairingBusy: Boolean get() = pairing.phase == PairingPhase.Submitting
}

@OptIn(FlowPreview::class)
internal fun Flow<String>.committedSearchQueries(): Flow<String> =
    debounce { query -> if (query.isEmpty()) 0L else 250L }.distinctUntilChanged()

/** A list's filter text. Opening another list restarts the debounce even for the same text. */
private data class BrowseFilterInput(val list: List<Any?>, val text: String)

/** The filter text each list of collections settles on, as [committedSearchQueries] does. */
@OptIn(FlowPreview::class)
internal fun Flow<TunesLinkUiState>.committedBrowseFilters(): Flow<String> =
    map { BrowseFilterInput(listOf(it.browse.kind, it.browse.albumParent?.id), it.browse.filterText) }
        .distinctUntilChanged()
        .debounce { input -> if (input.text.isEmpty()) 0L else 250L }
        .map { input -> input.text }
