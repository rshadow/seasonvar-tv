package ru.seasonvar.tv.ui.details

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import ru.seasonvar.tv.data.*
import ru.seasonvar.tv.data.playback.PlaybackResult
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class DetailsRefreshTest {
    private val dispatcher = StandardTestDispatcher()
    @Before fun setup() = Dispatchers.setMain(dispatcher)
    @After fun reset() = Dispatchers.resetMain()
    private val entry = SeriesEntry("12", "https://seasonvar.ru/serial-12-Test.html", "Тест", 1, "", "")
    private fun episodes(size: Int) = (1..size).map { Episode("${it}_seriya", it.toString()) }
    private fun page(size: Int) = SeriesDetails(entry, "77", listOf("Описание $size"), emptyList(), emptyList(),
        listOf(SeasonOption(entry.id, entry.url, "Сезон 1", 1)), listOf(
            Translation("0", "Стандартный", episodes(size)),
            Translation("8", "Вторая", episodes(size))), "0")

    @Test fun cached_four_are_usable_while_loading_eight_and_the_latest_selection_wins() = runTest(dispatcher) {
        val answer = CompletableDeferred<SeriesDetails>()
        val point = ResumePoint(entry.id, "0", "4_seriya", 23_000)
        val vm = SeriesDetailsViewModel(loadResume = { point }, needsRefresh = { true },
            reload = { answer.await() }) { page(4) }
        vm.open(entry)
        runCurrent()
        with(vm.state.value) {
            assertFalse(loading)
            assertEquals(4, episodes?.size)
            assertEquals(point, resume)
        }
        vm.selectTranslation("8")
        vm.selectEpisode("3_seriya")
        answer.complete(page(8))
        advanceUntilIdle()
        with(vm.state.value) {
            assertEquals(8, episodes?.size)
            assertEquals("8", translationId)
            assertEquals("3_seriya", episodeId)
            assertEquals(point, seasonResume)
            assertNull(refreshNotice)
            assertEquals(0L, contentRevision)
        }
        assertEquals(8, vm.playbackRequest()!!.episodes.size)
    }

    @Test fun fresh_playlist_recovers_local_resume_missing_from_cache() = runTest(dispatcher) {
        val answer = CompletableDeferred<SeriesDetails>()
        val point = ResumePoint(entry.id, "8", "7_seriya", 23_000)
        val vm = SeriesDetailsViewModel(loadResume = { point }, needsRefresh = { true },
            reload = { answer.await() }) { page(4) }
        vm.open(entry)
        runCurrent()
        assertNull(vm.state.value.seasonResume)
        assertEquals("1_seriya", vm.state.value.episodeId)
        assertNull(vm.playbackRequest()!!.resumePositionMillis)
        vm.refreshResume()
        runCurrent()
        answer.complete(page(8))
        advanceUntilIdle()
        assertEquals(point, vm.state.value.resume)
        assertEquals(point.positionMillis, vm.playbackRequest()!!.resumePositionMillis)
    }

    @Test fun manual_refresh_recovers_an_explicit_position_including_zero_in_a_missing_episode() = runTest(dispatcher) {
        for (position in listOf(53_000L, 0L)) {
            val hint = EntrySelection(translationId = "8", episodeLabel = "7", positionMillis = position)
            val vm = SeriesDetailsViewModel(loadResume = { ResumePoint(entry.id, "0", "2_seriya", 15_000) },
                reload = { page(8) }) { page(4) }
            vm.open(entry.copy(initialSelection = hint))
            advanceUntilIdle()
            assertNotNull(vm.state.value.selectionFailure)
            assertNull(vm.playbackRequest())
            vm.clearCacheAndReload()
            advanceUntilIdle()
            assertNull(vm.state.value.selectionFailure)
            assertEquals(ResumePoint(entry.id, "8", "7_seriya", position), vm.state.value.resume)
            assertEquals(position, vm.playbackRequest()!!.resumePositionMillis)
        }
    }

    @Test fun pending_resume_cannot_replace_the_users_episode_or_translation() = runTest(dispatcher) {
        val point = ResumePoint(entry.id, "8", "7_seriya", 23_000)
        for (explicit in listOf(false, true)) {
            val answer = CompletableDeferred<SeriesDetails>()
            val vm = SeriesDetailsViewModel(loadResume = { point }, needsRefresh = { true },
                reload = { answer.await() }) { page(4) }
            val hint = if (explicit) EntrySelection(translationId = "8", episodeId = "7_seriya", positionMillis = 50_000)
                else EntrySelection()
            vm.open(entry.copy(initialSelection = hint))
            runCurrent()
            vm.selectTranslation("0")
            vm.selectEpisode("3_seriya")
            answer.complete(page(8))
            advanceUntilIdle()
            assertEquals("0", vm.state.value.translationId)
            assertEquals("3_seriya", vm.state.value.episodeId)
            assertEquals(if (explicit) null else point, vm.state.value.seasonResume)
            assertNull(vm.playbackRequest()!!.resumePositionMillis)
        }
    }

    @Test fun switching_only_the_voice_while_waiting_does_not_transfer_an_explicit_time() = runTest(dispatcher) {
        val answer = CompletableDeferred<SeriesDetails>()
        val hint = EntrySelection(translationId = "8", episodeId = "7_seriya", positionMillis = 50_000)
        val vm = SeriesDetailsViewModel(needsRefresh = { true }, reload = { answer.await() }) { page(4) }
        vm.open(entry.copy(initialSelection = hint))
        runCurrent()
        vm.selectTranslation("0")
        answer.complete(page(8))
        advanceUntilIdle()
        assertEquals("0", vm.state.value.translationId)
        assertEquals("7_seriya", vm.state.value.episodeId)
        assertNull(vm.playbackRequest()!!.resumePositionMillis)
    }

    @Test fun a_manual_reset_joins_the_network_request_and_keeps_resume_and_focus_context() = runTest(dispatcher) {
        val answer = CompletableDeferred<SeriesDetails>()
        var loads = 0
        val cleared = mutableListOf<SeriesDetails?>()
        val warmed = mutableListOf<SeriesDetails>()
        val point = ResumePoint(entry.id, "0", "4_seriya", 23_000)
        val vm = SeriesDetailsViewModel(loadResume = { point }, needsRefresh = { true },
            reload = { loads++; answer.await() }, clearSeries = { _, _, keep -> cleared.add(keep) },
            reloadOtherSeasons = { warmed.add(it) }) { page(4) }
        vm.open(entry)
        runCurrent()
        vm.clearCacheAndReload()
        vm.clearCacheAndReload()
        runCurrent()
        assertTrue(vm.state.value.refreshing)
        assertEquals(1, loads)
        answer.complete(page(8))
        advanceUntilIdle()
        assertEquals(1, loads)
        assertEquals(listOf(page(8)), cleared)
        assertEquals(listOf(page(8)), warmed)
        with(vm.state.value) {
            assertEquals(DetailsRefreshNotice.UPDATED, refreshNotice)
            assertEquals(1L, contentRevision)
            assertEquals(point, resume)
            assertFalse(refreshing)
        }
        vm.consumeRefreshNotice()
        assertNull(vm.state.value.refreshNotice)
    }

    @Test fun manual_reset_of_a_fresh_card_bypasses_cache_retries_after_error_and_keeps_selection() = runTest(dispatcher) {
        val events = mutableListOf<String>()
        val vm = SeriesDetailsViewModel(clearSeries = { _, _, keep ->
            if (events.size == 1) assertNull(keep) else assertEquals(page(8), keep)
            events += "clear"
        }, reload = {
            events += "load"
            if (events.size == 1) throw IOException()
            page(8)
        }) { page(4) }
        vm.open(entry)
        advanceUntilIdle()
        assertTrue(events.isEmpty())
        vm.selectEpisode("4_seriya")
        vm.clearCacheAndReload()
        advanceUntilIdle()
        assertEquals(DetailsRefreshNotice.FAILED, vm.state.value.refreshNotice)
        assertEquals(4, vm.state.value.episodes?.size)
        assertTrue(vm.state.value.canPlay)
        vm.clearCacheAndReload()
        advanceUntilIdle()
        assertEquals(listOf("load", "clear", "load", "clear"), events)
        assertEquals(8, vm.state.value.episodes?.size)
        assertEquals("4_seriya", vm.state.value.episodeId)
        assertEquals(DetailsRefreshNotice.UPDATED, vm.state.value.refreshNotice)
    }

    @Test fun network_failure_keeps_the_usable_card_and_new_player_episodes_are_available_on_return() = runTest(dispatcher) {
        val vm = SeriesDetailsViewModel(needsRefresh = { true }, reload = { throw IOException() }) { page(4) }
        vm.open(entry)
        advanceUntilIdle()
        assertTrue(vm.state.value.canPlay)
        assertNull(vm.state.value.refreshNotice)
        assertNull(vm.state.value.failure)
        vm.onPlaybackFinished(PlaybackResult(entry.id, "0", "7_seriya", episodes(8)))
        assertEquals("7_seriya", vm.state.value.episodeId)
        assertEquals(8, vm.state.value.episodes?.size)
        vm.onPlaybackFinished(PlaybackResult(entry.id, "0", "3_seriya", episodes(4)))
        assertEquals(8, vm.state.value.episodes?.size)
    }

    @Test fun closing_a_card_cancels_the_old_response() = runTest(dispatcher) {
        val pending = CompletableDeferred<SeriesDetails>()
        val vm = SeriesDetailsViewModel(needsRefresh = { it == entry.id }, reload = { pending.await() }) {
            page(4).copy(entry = it)
        }
        vm.open(entry)
        runCurrent()
        vm.close()
        vm.open(entry.copy(id = "99"))
        pending.complete(page(8))
        advanceUntilIdle()
        assertEquals("99", vm.state.value.entry?.id)
        assertEquals(4, vm.state.value.episodes?.size)
    }
}
