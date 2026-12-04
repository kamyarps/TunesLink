package com.kamyarps.tuneslink

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Narrowing a list of artists, albums, genres, or playlists by what the user types into it. */
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryFilterTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun mainDispatcher() = Dispatchers.setMain(dispatcher)
    @After fun resetDispatcher() = Dispatchers.resetMain()

    private class CollectionsClient : FakeClient() {
        data class Request(val kind: String, val parentId: String, val query: String, val offset: Int)
        val requests = mutableListOf<Request>()
        var collections: Result<LibraryCollectionPage>? = null

        override fun getCollections(bridge: SecureStore.SavedBridge, kind: String, parentId: String,
            query: String, offset: Int, limit: Int, result: Result<LibraryCollectionPage>): Cancellation {
            requests += Request(kind, parentId, query, offset)
            collections = result
            return Cancellation.NONE
        }
    }

    private fun page(prefix: String, offset: Int, total: Int) = BridgeClient.LibraryCollectionPage(
        (offset until minOf(offset + 60, total)).map {
            BridgeClient.LibraryCollection("$prefix$it", "$prefix $it", "", 3, "")
        }, offset, 60, total, offset + 60 < total)

    private fun connected(client: CollectionsClient): Pair<TunesLinkViewModel, BridgeRepository> {
        val repository = BridgeRepository(client, pairedStore())
        val vm = testViewModel(repository, TunesLinkUiState(
            route = TunesLinkRoute.Connected(TunesLinkDestination.Library),
            connection = ConnectionState.Connected("PC"),
        ))
        dispatcher.scheduler.runCurrent()
        return vm to repository
    }

    private fun settle() {
        dispatcher.scheduler.advanceTimeBy(300)
        dispatcher.scheduler.runCurrent()
    }

    @Test fun typingInGenresNarrowsTheListOnTheComputer() {
        val client = CollectionsClient()
        val (vm, repository) = connected(client)
        vm.openLibraryKind(LibraryBrowseKind.Genres)
        requireNotNull(client.collections).success(page("Genre", 0, 200))
        assertTrue(vm.mutableState.value.browse.showsFilterField)

        vm.updateBrowseFilter("ja")
        vm.updateBrowseFilter("jazz")
        dispatcher.scheduler.advanceTimeBy(100)
        dispatcher.scheduler.runCurrent()
        // Nothing is asked for while the user is still typing.
        assertEquals(1, client.requests.size)
        settle()
        assertEquals(CollectionsClient.Request("genres", "", "jazz", 0), client.requests.last())
        assertEquals(2, client.requests.size)
        // The unfiltered rows stay up until the narrowed list replaces them.
        val loading = vm.mutableState.value.browse
        assertEquals(60, loading.collections.size)
        assertTrue(loading.collectionsCursor.isLoading)

        requireNotNull(client.collections).success(page("Jazz", 0, 70))
        val narrowed = vm.mutableState.value.browse
        assertEquals("jazz", narrowed.collectionsFilter)
        assertEquals("Jazz0", narrowed.collections.first().id)
        assertEquals(70, narrowed.collectionsCursor.total)

        // The next page is the narrowed list's next page.
        vm.loadMoreBrowse(LibraryBrowseTarget.Collections)
        assertEquals(CollectionsClient.Request("genres", "", "jazz", 60), client.requests.last())
        repository.close()
    }

    @Test fun clearingTheFilterRestoresTheWholeListAtOnce() {
        val client = CollectionsClient()
        val (vm, repository) = connected(client)
        vm.openLibraryKind(LibraryBrowseKind.Playlists)
        requireNotNull(client.collections).success(page("List", 0, 10))
        vm.updateBrowseFilter(" road ")
        settle()
        // Surrounding spaces are not part of the filter.
        assertEquals("road", client.requests.last().query)
        requireNotNull(client.collections).success(page("Road", 0, 0))
        assertTrue(vm.mutableState.value.browse.collections.isEmpty())
        // An empty narrowed list keeps its field so the filter can be changed.
        assertTrue(vm.mutableState.value.browse.showsFilterField)

        vm.updateBrowseFilter("")
        dispatcher.scheduler.runCurrent()
        assertEquals("", client.requests.last().query)
        assertEquals(3, client.requests.size)
        repository.close()
    }

    @Test fun anArtistsFilterSurvivesOpeningOneOfThemAndComingBack() {
        val client = CollectionsClient()
        val (vm, repository) = connected(client)
        vm.openLibraryKind(LibraryBrowseKind.Artists)
        requireNotNull(client.collections).success(page("Artist", 0, 200))
        vm.updateBrowseFilter("beat")
        settle()
        requireNotNull(client.collections).success(page("Beat", 0, 3))
        val artist = vm.mutableState.value.browse.collections.first()

        vm.openPhoneLibraryCollection(artist, 0, 0)
        settle()
        val albums = vm.mutableState.value.browse
        assertEquals(artist.id, albums.albumParent?.id)
        // The artist's albums start unfiltered, with their own field.
        assertEquals("", albums.filterText)
        assertEquals(CollectionsClient.Request("artists", artist.id, "", 0), client.requests.last())
        val requestsBeforeReturning = client.requests.size

        assertTrue(vm.navigateUpLibrary())
        settle()
        val returned = vm.mutableState.value.browse
        assertEquals("beat", returned.filterText)
        assertEquals("beat", returned.collectionsFilter)
        assertEquals(3, returned.collections.size)
        // The filtered artists are shown again as they were, without asking the computer.
        assertEquals(requestsBeforeReturning, client.requests.size)
        repository.close()
    }

    @Test fun anAlbumsFilterAppliesToTheOpenedArtistsAlbums() {
        val client = CollectionsClient()
        val (vm, repository) = connected(client)
        vm.openLibraryKind(LibraryBrowseKind.Artists)
        requireNotNull(client.collections).success(page("Artist", 0, 5))
        vm.openPhoneLibraryCollection(vm.mutableState.value.browse.collections.first(), 0, 0)
        requireNotNull(client.collections).success(page("Album", 0, 20))
        assertEquals(R.string.filter_albums, vm.mutableState.value.browse.filterLabel())

        vm.updateBrowseFilter("live")
        settle()
        assertEquals(CollectionsClient.Request("artists", "Artist0", "live", 0), client.requests.last())
        repository.close()
    }

    @Test fun textTypedForAnotherListIsNotApplied() {
        val client = CollectionsClient()
        val (vm, repository) = connected(client)
        vm.openLibraryKind(LibraryBrowseKind.Genres)
        requireNotNull(client.collections).success(page("Genre", 0, 5))
        vm.updateBrowseFilter("rock")
        // The user switches lists before the text settles.
        vm.openLibraryKind(LibraryBrowseKind.Artists)
        settle()
        assertTrue(client.requests.none { it.query == "rock" })
        vm.commitBrowseFilter("rock")
        assertTrue(client.requests.none { it.query == "rock" })
        assertEquals("", vm.mutableState.value.browse.filterText)
        repository.close()
    }

    @Test fun songsAndTheCategoryListAreNotFiltered() {
        assertFalse(LibraryBrowseUiState().filterable)
        assertFalse(LibraryBrowseUiState(kind = LibraryBrowseKind.Songs).filterable)
        val emptyArtists = LibraryBrowseUiState(kind = LibraryBrowseKind.Artists)
        assertTrue(emptyArtists.filterable)
        // A library with no artists at all has nothing to narrow.
        assertFalse(emptyArtists.showsFilterField)
        assertTrue(emptyArtists.copy(filterText = "x").showsFilterField)
    }

    @Test fun aRetriedPageKeepsTheFilter() {
        val client = CollectionsClient()
        val (vm, repository) = connected(client)
        vm.openLibraryKind(LibraryBrowseKind.Albums)
        requireNotNull(client.collections).success(page("Album", 0, 300))
        vm.updateBrowseFilter("blue")
        settle()
        requireNotNull(client.collections).success(page("Blue", 0, 300))
        vm.loadMoreBrowse(LibraryBrowseTarget.Collections)
        requireNotNull(client.collections).failure("Offline", false)
        assertNotNull(vm.mutableState.value.browse.collectionsCursor.error)
        vm.retryBrowse(LibraryBrowseTarget.Collections)
        assertEquals(CollectionsClient.Request("albums", "", "blue", 60), client.requests.last())
        requireNotNull(client.collections).success(page("Blue", 60, 300))
        assertNull(vm.mutableState.value.browse.collectionsCursor.error)
        assertEquals(120, vm.mutableState.value.browse.collections.size)
        repository.close()
    }
}
