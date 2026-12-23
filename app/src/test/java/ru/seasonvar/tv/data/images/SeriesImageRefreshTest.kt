package ru.seasonvar.tv.data.images

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import ru.seasonvar.tv.data.ActorImages

@OptIn(ExperimentalCoroutinesApi::class)
class SeriesImageRefreshTest {
    @Test fun covers_catalog_and_html_variants_without_deleting_shared_placeholders_or_other_series() {
        val cdn = "https://cdn.svstat.net"
        val targets = seriesImageUrls(listOf(
            "$cdn/oblojka/small/123.webp?v=2", "$cdn/a/1/9.jpg", ActorImages.PLACEHOLDER_URL, "",
        ), setOf("45"))
        assertEquals(setOf(
            "$cdn/oblojka/123.webp?v=2", "$cdn/oblojka/small/123.webp?v=2", "$cdn/oblojka/large/123.webp?v=2",
            "$cdn/oblojka/45.jpg", "$cdn/oblojka/small/45.jpg", "$cdn/oblojka/large/45.jpg", "$cdn/a/1/9.jpg",
        ), targets)
    }

    @Test fun eviction_follows_old_writes_and_precedes_same_url_reload_without_blocking_other_images() = runTest {
        val gate = SeriesImageGate()
        val finish = CompletableDeferred<Unit>()
        val order = mutableListOf<String>()
        launch { gate.read("poster") { finish.await(); order.add("old") } }
        launch { gate.invalidate(setOf("poster", "actor")) { order.add("evict") } }
        launch { gate.read("actor") { order.add("new") } }
        launch { gate.read("other") { order.add("other") } }
        runCurrent()
        assertEquals(listOf("other"), order)
        assertTrue(gate.revisions.value.isEmpty())
        finish.complete(Unit)
        runCurrent()
        assertEquals(listOf("other", "old", "evict", "new"), order)
        gate.invalidate(setOf("poster")) {}
        assertEquals(mapOf("poster" to 2L, "actor" to 1L), gate.revisions.value)
    }

    @Test fun cancellation_releases_waiters_and_does_not_signal_an_incomplete_purge() = runTest {
        val gate = SeriesImageGate()
        val finish = CompletableDeferred<Unit>()
        val loading = launch { gate.read("poster") { finish.await() } }
        val clearing = launch { gate.invalidate(setOf("poster")) { fail("Unexpected purge") } }
        val waiting = launch { gate.read("poster") {} }
        runCurrent()
        assertFalse(waiting.isCompleted)
        clearing.cancelAndJoin()
        waiting.join()
        assertTrue(gate.revisions.value.isEmpty())
        loading.cancelAndJoin()
        gate.invalidate(setOf("poster")) {}
        assertEquals(1L, gate.revisions.value["poster"])
    }
}
