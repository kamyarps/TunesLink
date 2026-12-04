package com.kamyarps.tuneslink

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Jumping a long list to a letter or a position, past the rows the phone holds. */
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryFastScrollTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun mainDispatcher() = Dispatchers.setMain(dispatcher)
    @After fun resetDispatcher() = Dispatchers.resetMain()

    private class PagingClient : FakeClient() {
        val collectionOffsets = mutableListOf<Int>()
        var collections: Result<LibraryCollectionPage>? = null

        override fun getCollections(bridge: SecureStore.SavedBridge, kind: String, parentId: String,
            query: String, offset: Int, limit: Int, result: Result<LibraryCollectionPage>): Cancellation {
            collectionOffsets += offset
            collections = result
            return Cancellation.NONE
        }
    }

    private val letters = listOf(
        BridgeClient.LibrarySection("A", 0),
        BridgeClient.LibrarySection("M", 400),
        BridgeClient.LibrarySection("Z", 900),
    )

    private fun page(offset: Int, total: Int, sections: List<BridgeClient.LibrarySection> = letters) =
        BridgeClient.LibraryCollectionPage(
            (offset until minOf(offset + 60, total)).map {
                BridgeClient.LibraryCollection("Artist$it", "Artist $it", "", 3, "")
            }, offset, 60, total, offset + 60 < total, "r1", sections)

    private fun tracks(offset: Int, total: Int) = BridgeClient.LibraryPage(
        (offset until minOf(offset + 60, total)).map {
            BridgeClient.LibraryTrack("t$it", "Song $it", "Artist", "Album", 60.0, 0, 0, "", "")
        }, offset, 60, total, offset + 60 < total, "r1")

    private fun connected(client: FakeClient): Pair<TunesLinkViewModel, BridgeRepository> {
        val repository = BridgeRepository(client, pairedStore())
        val vm = testViewModel(repository, TunesLinkUiState(
            route = TunesLinkRoute.Connected(TunesLinkDestination.Library),
            connection = ConnectionState.Connected("PC"),
        ))
        dispatcher.scheduler.runCurrent()
        return vm to repository
    }

    @Test fun theIndexOfTheWholeListArrivesWithEachPage() {
        val client = PagingClient()
        val (vm, repository) = connected(client)
        vm.openLibraryKind(LibraryBrowseKind.Artists)
        requireNotNull(client.collections).success(page(0, 1000))
        assertEquals(
            listOf(LibrarySectionUiState("A", 0), LibrarySectionUiState("M", 400),
                LibrarySectionUiState("Z", 900)),
            vm.mutableState.value.browse.collectionSections)
        repository.close()
    }

    @Test fun jumpingToALetterLoadsTheRowsAroundIt() {
        val client = PagingClient()
        val (vm, repository) = connected(client)
        vm.openLibraryKind(LibraryBrowseKind.Artists)
        requireNotNull(client.collections).success(page(0, 1000))

        vm.jumpBrowse(LibraryBrowseTarget.Collections, 400)
        // A few rows before the letter come too, so it does not land against the top.
        assertEquals(392, client.collectionOffsets.last())
        val loading = vm.mutableState.value.browse
        assertTrue(loading.collectionsCursor.isLoading)
        // The rows on screen stay until the new ones replace them.
        assertEquals(60, loading.collections.size)

        requireNotNull(client.collections).success(page(392, 1000))
        val landed = vm.mutableState.value.browse
        assertEquals(392, landed.collectionsCursor.windowStart)
        assertEquals("Artist392", landed.collections.first().id)
        assertTrue(landed.collectionsCursor.hasPrevious)
        assertFalse(landed.collectionsCursor.isLoading)
        repository.close()
    }

    @Test fun aPageStillLoadingForTheOldPositionIsDropped() {
        val client = PagingClient()
        val (vm, repository) = connected(client)
        vm.openLibraryKind(LibraryBrowseKind.Artists)
        requireNotNull(client.collections).success(page(0, 1000))
        vm.loadMoreBrowse(LibraryBrowseTarget.Collections)
        val stale = requireNotNull(client.collections)

        vm.jumpBrowse(LibraryBrowseTarget.Collections, 900)
        stale.success(page(60, 1000))
        assertEquals(0, vm.mutableState.value.browse.collectionsCursor.windowStart)
        requireNotNull(client.collections).success(page(892, 1000))
        assertEquals(892, vm.mutableState.value.browse.collectionsCursor.windowStart)
        repository.close()
    }

    @Test fun songsJumpToAPosition() {
        val client = FakeClient()
        val (vm, repository) = connected(client)
        vm.openLibraryKind(LibraryBrowseKind.Songs)
        requireNotNull(client.library).success(tracks(0, 5000))

        vm.jumpBrowse(LibraryBrowseTarget.Tracks, 4990)
        // The last page is a whole page, ending at the last song.
        assertEquals(4940, client.libraryOffset)
        requireNotNull(client.library).success(tracks(4940, 5000))
        val browse = vm.mutableState.value.browse
        assertEquals(4940, browse.tracksCursor.windowStart)
        assertFalse(browse.tracksCursor.hasMore)
        repository.close()
    }

    @Test fun aJumpOutsideTheListIsIgnored() {
        val client = PagingClient()
        val (vm, repository) = connected(client)
        vm.openLibraryKind(LibraryBrowseKind.Artists)
        requireNotNull(client.collections).success(page(0, 100))
        vm.jumpBrowse(LibraryBrowseTarget.Collections, 100)
        vm.jumpBrowse(LibraryBrowseTarget.Collections, -1)
        assertEquals(listOf(0), client.collectionOffsets)
        repository.close()
    }

    @Test fun whereAJumpStarts() {
        assertEquals(0, browseJumpStart(3, 1000))
        assertEquals(92, browseJumpStart(100, 1000))
        assertEquals(940, browseJumpStart(999, 1000))
        // A list shorter than a page starts at its top.
        assertEquals(0, browseJumpStart(30, 40))
    }

    @Test fun aTouchPicksASectionOrARow() {
        assertEquals(0, fastScrollSectionAt(0f, 26))
        assertEquals(13, fastScrollSectionAt(0.5f, 26))
        assertEquals(25, fastScrollSectionAt(1f, 26))
        // A drag past either end stays on the first or last section.
        assertEquals(0, fastScrollSectionAt(-0.2f, 26))
        assertEquals(25, fastScrollSectionAt(1.4f, 26))
        assertEquals(0, fastScrollOffsetAt(0f, 5000))
        assertEquals(4999, fastScrollOffsetAt(1f, 5000))
        assertEquals(2500, fastScrollOffsetAt(0.5f, 5001))
    }

    @Test fun theCurrentSectionIsTheLastOneStartedAbove() {
        val sections = listOf(LibrarySectionUiState("#", 0), LibrarySectionUiState("A", 4),
            LibrarySectionUiState("B", 30))
        assertEquals(0, sectionIndexAt(sections, 3))
        assertEquals(1, sectionIndexAt(sections, 4))
        assertEquals(1, sectionIndexAt(sections, 29))
        assertEquals(2, sectionIndexAt(sections, 500))
    }

    @Test fun aShortScrollerShowsSomeLettersWithDotsBetween() {
        val alphabet = ('A'..'Z').mapIndexed { index, letter -> LibrarySectionUiState("$letter", index * 10) }
        assertEquals(alphabet.map { it.label }, fastScrollLabels(alphabet, 26))
        // The first and last letters are always shown.
        assertEquals(listOf("A", "•", "G", "•", "M", "•", "S", "•", "Z"), fastScrollLabels(alphabet, 9))
        assertEquals(listOf("A", "•", "Z"), fastScrollLabels(alphabet, 3))
    }

    @Test fun theFirstRowOnScreenIsCountedFromTheWindow() {
        // The count heading is item 0 at the top of the list.
        assertEquals(0, firstVisibleOffset(0, 1, 0, 60))
        assertEquals(9, firstVisibleOffset(10, 1, 0, 60))
        assertEquals(400, firstVisibleOffset(0, 0, 400, 60))
        assertEquals(459, firstVisibleOffset(80, 0, 400, 60))
        val loadingAbove = LibraryPageCursor(windowStart = 400, isLoadingPrevious = true)
        assertEquals(1, loadingAbove.leadingItems(heading = true))
        assertEquals(1, LibraryPageCursor().leadingItems(heading = true))
        assertEquals(0, LibraryPageCursor().leadingItems(heading = false))
    }

    @Test fun shortListsHaveNoScroller() {
        assertFalse(showsFastScroller(FAST_SCROLL_MIN_ROWS - 1))
        assertTrue(showsFastScroller(FAST_SCROLL_MIN_ROWS))
    }

    @Test fun anIndexThePhoneCannotFollowIsDropped() {
        fun section(label: String, offset: Int) = BridgeClient.LibrarySection(label, offset)
        val valid = listOf(section("#", 0), section("A", 5), section("𝔄", 9))
        assertEquals(3, BridgeClient.checkedSections(valid, 10).size)
        assertTrue(BridgeClient.checkedSections(listOf(section("A", 0), section("B", 10)), 10).isEmpty())
        assertTrue(BridgeClient.checkedSections(listOf(section("B", 4), section("A", 4)), 10).isEmpty())
        assertTrue(BridgeClient.checkedSections(listOf(section(" ", 0)), 10).isEmpty())
        assertTrue(BridgeClient.checkedSections(listOf(section("ABC", 0)), 10).isEmpty())
        assertTrue(BridgeClient.checkedSections(listOf(section("A", -1)), 10).isEmpty())
        val tooMany = (0..BridgeClient.MAX_SECTIONS).map { section("A", it) }
        assertTrue(BridgeClient.checkedSections(tooMany, 1000).isEmpty())
    }
}
