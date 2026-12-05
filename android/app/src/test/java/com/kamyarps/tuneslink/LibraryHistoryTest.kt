package com.kamyarps.tuneslink

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.util.TimeZone

/** The songs played on the computer, browsed newest first and played again from the phone. */
@OptIn(ExperimentalCoroutinesApi::class)
class LibraryHistoryTest {
    private val dispatcher = StandardTestDispatcher()

    @Before fun mainDispatcher() = Dispatchers.setMain(dispatcher)
    @After fun resetDispatcher() = Dispatchers.resetMain()

    private class HistoryClient : FakeClient() {
        val historyOffsets = mutableListOf<Int>()
        var history: Result<LibraryPage>? = null
        @Volatile var played: Triple<String, String, String>? = null

        override fun getHistory(bridge: SecureStore.SavedBridge, offset: Int, limit: Int,
            result: Result<LibraryPage>): Cancellation {
            historyOffsets += offset
            history = result
            return Cancellation.NONE
        }

        override fun playTrack(bridge: SecureStore.SavedBridge, trackId: String, collectionKind: String,
            collectionId: String, sequence: Long, result: Result<Boolean>): Cancellation {
            played = Triple(trackId, collectionKind, collectionId)
            return Cancellation.NONE
        }
    }

    private val day = 86_400_000L
    private val noon = 1_796_472_000_000L // 2026-12-05T12:00:00Z
    private val utc = TimeZone.getTimeZone("UTC")

    private fun play(id: String, playedAt: Long) =
        BridgeClient.LibraryTrack(id, "Song $id", "Artist", "Album", 200.0, 0, 0, "", "", playedAt)

    private fun page(vararg plays: BridgeClient.LibraryTrack, offset: Int = 0, total: Int = plays.size) =
        BridgeClient.LibraryPage(plays.toList(), offset, 60, total, offset + plays.size < total,
            "history:$total")

    private fun connected(client: FakeClient): Pair<TunesLinkViewModel, BridgeRepository> {
        val repository = BridgeRepository(client, pairedStore())
        val vm = testViewModel(repository, TunesLinkUiState(
            route = TunesLinkRoute.Connected(TunesLinkDestination.Library),
            connection = ConnectionState.Connected("PC"),
        ))
        dispatcher.scheduler.runCurrent()
        return vm to repository
    }

    @Test fun historyListsEveryPlayNewestFirst() {
        val client = HistoryClient()
        val (vm, repository) = connected(client)
        vm.openLibraryKind(LibraryBrowseKind.History)
        assertEquals(listOf(0), client.historyOffsets)
        val loading = vm.mutableState.value.browse
        assertTrue(loading.showingTracks)
        assertTrue(loading.showsHistory)
        assertFalse(loading.filterable)

        // The same song played twice is two rows.
        requireNotNull(client.history).success(page(play("a", noon), play("b", noon - 60_000),
            play("a", noon - day)))
        val browse = vm.mutableState.value.browse
        assertEquals(listOf("a", "b", "a"), browse.tracks.map { it.id })
        assertEquals(noon, browse.tracks.first().playedAt)
        assertEquals(3, browse.tracks.map { it.rowKey }.toSet().size)
        repository.close()
    }

    @Test fun overlappingPagesKeepEachPlayOnce() {
        val client = HistoryClient()
        val (vm, repository) = connected(client)
        vm.openLibraryKind(LibraryBrowseKind.History)
        val first = (0 until 60).map { play("s${it % 7}", noon - it * 60_000L) }
        requireNotNull(client.history).success(page(*first.toTypedArray(), total = 90))
        vm.loadMoreBrowse(LibraryBrowseTarget.Tracks)
        assertEquals(60, client.historyOffsets.last())
        // A new play moved everything down one row: the next page repeats the last row it held.
        val next = (59 until 90).map { play("s${it % 7}", noon - it * 60_000L) }
        requireNotNull(client.history).success(page(*next.toTypedArray(), offset = 60, total = 91))
        val tracks = vm.mutableState.value.browse.tracks
        assertEquals(tracks.size, tracks.map { it.rowKey }.toSet().size)
        repository.close()
    }

    @Test fun aPlayIsPlayedAgainOnItsOwn() {
        val client = HistoryClient()
        val (vm, repository) = connected(client)
        vm.openLibraryKind(LibraryBrowseKind.History)
        requireNotNull(client.history).success(page(play("a", noon)))
        vm.playTrack(vm.mutableState.value.browse.tracks.first())
        // The play request waits for its sequence number to be saved off the main thread.
        val deadline = System.nanoTime() + 5_000_000_000L
        while (client.played == null && System.nanoTime() < deadline) {
            dispatcher.scheduler.advanceUntilIdle()
            Thread.sleep(10)
        }
        assertEquals(Triple("a", "", ""), client.played)
        repository.close()
    }

    @Test fun anOlderComputerIsAskedToUpdate() {
        val client = HistoryClient()
        val (vm, repository) = connected(client)
        vm.openLibraryKind(LibraryBrowseKind.History)
        requireNotNull(client.history).failure("Not found", false, BridgeClient.ErrorCode.NOT_FOUND)
        assertEquals(testFormatString(R.string.history_needs_update, emptyList()),
            vm.mutableState.value.browse.tracksCursor.error)
        repository.close()
    }

    @Test fun aMissingSongElsewhereIsNotAboutTheHistory() {
        val client = HistoryClient()
        val (vm, repository) = connected(client)
        vm.openLibraryKind(LibraryBrowseKind.Songs)
        requireNotNull(client.library).failure("Not found", false, BridgeClient.ErrorCode.NOT_FOUND)
        val error = vm.mutableState.value.browse.tracksCursor.error
        assertTrue(error != testFormatString(R.string.history_needs_update, emptyList()))
        repository.close()
    }

    @Test fun playsAreGroupedByTheDayTheyWerePlayed() {
        val plays = listOf(
            TrackUiState("a", "A", "", "", 1.0, "", playedAt = noon),
            TrackUiState("b", "B", "", "", 1.0, "", playedAt = noon - 3_600_000L),
            TrackUiState("a", "A", "", "", 1.0, "", playedAt = noon - day),
        )
        val rows = historyRows(plays, utc)
        assertEquals(5, rows.size)
        assertEquals(LocalDate.of(2026, 12, 5).toEpochDay(), (rows[0] as HistoryRow.Day).epochDay)
        assertEquals(noon, (rows[0] as HistoryRow.Day).at)
        assertTrue(rows[1] is HistoryRow.Play && rows[2] is HistoryRow.Play)
        assertEquals(LocalDate.of(2026, 12, 4).toEpochDay(), (rows[3] as HistoryRow.Day).epochDay)
        assertEquals(rows.size, rows.map { it.key }.toSet().size)
        // Twelve hours ahead, the earlier two plays fall on the next day.
        val ahead = historyRows(plays, TimeZone.getTimeZone("GMT+13:00"))
        assertEquals(LocalDate.of(2026, 12, 6).toEpochDay(), (ahead[0] as HistoryRow.Day).epochDay)
        // Behind UTC, a play just after midnight UTC is still the day before.
        assertEquals(LocalDate.of(2026, 12, 4).toEpochDay(),
            localEpochDay(noon - 12 * 3_600_000L + 60_000L, TimeZone.getTimeZone("GMT-05:00")))
        assertTrue(historyRows(emptyList(), utc).isEmpty())
    }

    @Test fun aClockSetBackCannotRepeatAHeadingsKey() {
        val plays = listOf(
            TrackUiState("a", "A", "", "", 1.0, "", playedAt = noon),
            TrackUiState("b", "B", "", "", 1.0, "", playedAt = noon - day),
            TrackUiState("c", "C", "", "", 1.0, "", playedAt = noon + 1),
        )
        val rows = historyRows(plays, utc)
        assertEquals(rows.size, rows.map { it.key }.toSet().size)
    }

    @Test fun onlyHistoryPlaysCarryATime() {
        val song = TrackUiState("a", "A", "", "", 1.0, "")
        assertEquals("a", song.rowKey)
        assertEquals("a@5", song.copy(playedAt = 5).rowKey)
        assertTrue(LibraryBrowseKind.History.listsSongs && LibraryBrowseKind.Songs.listsSongs)
        assertFalse(LibraryBrowseKind.Playlists.listsSongs)
        assertNull(LibraryBrowseUiState(kind = LibraryBrowseKind.History).albumParent)
    }
}
