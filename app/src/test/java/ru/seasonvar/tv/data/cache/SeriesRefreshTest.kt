package ru.seasonvar.tv.data.cache

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import ru.seasonvar.tv.data.*
import ru.seasonvar.tv.data.settings.CacheSettings
import java.io.File

class SeriesRefreshTest {
    @get:Rule val folder = TemporaryFolder()
    private var now = 1_800_000_000_000L
    private val first = SeriesEntry("12", "https://seasonvar.ru/serial-12-Test.html", "Тест", 1, "", "")
    private val other = first.copy(id = "123", url = "https://seasonvar.ru/serial-123-Other.html")
    private fun html(id: String, count: Int): String {
        val items = (1..count).joinToString(",") {
            val next = if (it == count) "" else ""","next":"${it + 1}""""
            """"${it}_seriya":{"n":"$it"$next}"""
        }
        return """<div class="pgs-sinfo" data-id-season="$id" data-id-serial="${if (id == "123") "21" else "20"}">
            <div class="pgs-sinfo-img"><img src="https://cdn.svstat.net/oblojka/$id.jpg"></div>
            <div class="pgs-sinfo-actor"><a><img src="https://cdn.svstat.net/a/s/1/$id.jpg">Актёр</a></div>
            </div><div class="pgs-seaslist"><a href="/serial-13-Test.html">2 сезон</a></div>
            <script>var arEpisodes=[{"":{"next":"1"},$items}];</script>"""
    }

    private class Source(val read: suspend (String) -> String) : HtmlSource {
        override suspend fun get(url: String) = read(url.substringAfter("serial-").substringBefore("-"))
        override suspend fun sidebar(feed: PublicFeed) = error("Unexpected request")
    }

    @Test fun age_is_counted_from_prefetch_and_survives_restart_until_a_successful_refresh() = runBlocking {
        val dir = folder.newFolder()
        var calls = 0
        val source = Source { calls++; html(it, if (calls == 1) 4 else 8) }
        CatalogRepository(dir, source, nowMillis = { now }).description(first)
        now += CacheSettings.DETAILS_REFRESH_MILLIS - 1
        val repo = CatalogRepository(dir, source, nowMillis = { now })
        assertEquals(4, repo.details(first).translations.single().episodes?.size)
        assertFalse(repo.cardData.needsDetailsRefresh("12"))
        now++
        assertTrue(repo.cardData.needsDetailsRefresh("12"))
        assertEquals(1, calls)
        assertEquals(8, repo.details(first, true).translations.single().episodes?.size)
        assertFalse(repo.cardData.needsDetailsRefresh("12"))
        assertEquals(2, calls)
        assertEquals(8, CatalogRepository(dir, source, nowMillis = { now }).details(first).translations.single().episodes?.size)
        assertEquals(2, calls)
    }

    @Test fun clear_removes_memory_disk_extra_reviews_and_old_images_only_for_this_show() = runBlocking {
        val dir = folder.newFolder()
        val images = mutableSetOf<String>()
        val warmed = mutableListOf<String>()
        val repo = CatalogRepository(dir, Source { html(it, 8) }, nowMillis = { now }, background = this,
            refreshImages = { ids, urls ->
                assertEquals(setOf("12", "13"), ids)
                images.addAll(urls)
            }, warmImages = { warmed.add(it.entry.id) })
        val old = repo.details(first)
        repo.details(other)
        val disk = repo.htmlCache
        val before = disk.capture()
        disk.save("series-13.html", html("13", 3), before)
        for (id in listOf("12", "13", "123")) disk.save("reviews-more-$id-5.html", "reviews", before)
        repo.clearSeries(first, old, null)
        assertNull(repo.cardData.knownDetails("12"))
        assertNotNull(repo.cardData.knownDetails("123"))
        val after = disk.capture()
        for (id in listOf("12", "13")) {
            assertTrue("https://cdn.svstat.net/oblojka/$id.jpg" in images)
            assertTrue("https://cdn.svstat.net/a/1/$id.jpg" in images)
            disk.save("series-$id.html", "late", before)
            disk.save("reviews-more-$id-5.html", "late", before)
            assertNull(disk.read("series-$id.html", after))
            assertNull(disk.read("reviews-more-$id-5.html", after))
        }
        assertNotNull(disk.read("series-123.html", after))
        assertEquals("reviews", disk.read("reviews-more-123-5.html", after)?.html)
        disk.save("series-123.html", "unrelated", before)
        assertEquals("unrelated", disk.read("series-123.html", after)?.html)
        repo.reloadOtherSeasons(repo.details(first, true))
        coroutineContext.job.children.toList().joinAll()
        assertEquals(listOf("12", "13"), warmed)
        assertEquals(8, repo.cardData.knownDetails("13")?.translations?.single()?.episodes?.size)
    }

    @Test fun late_feed_prefetch_cannot_restore_a_cleared_card() = runBlocking {
        val dir = folder.newFolder()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val repo = CatalogRepository(dir, Source {
            started.complete(Unit)
            withContext(NonCancellable) { release.await() }
            html(it, 4)
        })
        val loading = async { repo.description(first) }
        started.await()
        repo.clearSeries(first, null, null)
        release.complete(Unit)
        loading.join()
        assertTrue(loading.isCancelled)
        assertNull(repo.cachedDescription(first))
        assertFalse(File(dir, "series-12.html").exists())
    }

    @Test fun reset_includes_a_season_only_listed_in_the_new_response_and_keeps_that_response() = runBlocking {
        val dir = folder.newFolder()
        val calls = mutableListOf<String>()
        val repo = CatalogRepository(dir, Source { calls.add(it); html(it, 8) }, nowMillis = { now }, background = this)
        val disk = repo.htmlCache
        val original = disk.capture()
        disk.save("series-12.html", html("12", 4).replace("pgs-seaslist", "empty"), original)
        disk.save("series-13.html", html("13", 3), original)
        disk.save("reviews-more-13-7.html", "old", original)
        val old = repo.details(first)
        assertEquals(listOf("12"), old.seasons.map { it.id })
        now += 1_000
        val fresh = repo.details(first, true)
        repo.clearSeries(first, old, fresh)
        assertNull(disk.read("reviews-more-13-7.html", disk.capture()))
        assertNull(disk.read("series-13.html", disk.capture()))
        assertEquals(html("12", 8), disk.read("series-12.html", disk.capture())?.html)
        assertEquals(fresh, repo.details(first))
        repo.reloadOtherSeasons(fresh)
        coroutineContext.job.children.toList().joinAll()
        assertEquals(listOf("12", "13"), calls)
        assertEquals(8, repo.cardData.knownDetails("13")?.translations?.single()?.episodes?.size)
    }

    @Test fun failed_disk_replacement_does_not_keep_the_previous_page_after_reset() = runBlocking {
        val dir = folder.newFolder()
        lateinit var repo: CatalogRepository
        repo = CatalogRepository(dir, Source {
            repo.htmlCache.invalidate("history-")
            html(it, 8)
        }, nowMillis = { now })
        val disk = repo.htmlCache
        disk.save("series-12.html", html("12", 4), disk.capture())
        val cached = repo.details(first)
        now += 1_000
        val fresh = repo.details(first, true)
        repo.clearSeries(first, cached, fresh)
        assertNull(disk.read("series-12.html", disk.capture()))
        assertEquals(8, repo.details(first).translations.single().episodes?.size)
    }

    @Test fun corrupt_offline_episodes_retry_once_and_a_broken_online_reply_preserves_the_good_card() = runBlocking {
        val dir = folder.newFolder()
        var calls = 0
        val broken = html("12", 4).replace("arEpisodes=[", "arEpisodes=;")
        val repo = CatalogRepository(dir, Source { if (++calls == 1) html(it, 8) else broken }, nowMillis = { now })
        val disk = repo.htmlCache
        disk.save("series-12.html", broken, disk.capture())
        assertEquals(8, repo.details(first).translations.single().episodes?.size)
        now += CacheSettings.DETAILS_REFRESH_MILLIS
        assertTrue(runCatching { repo.details(first, true) }.exceptionOrNull() is MarkupChangedException)
        assertTrue(repo.cardData.needsDetailsRefresh("12"))
        assertEquals(8, repo.details(first).translations.single().episodes?.size)
        assertEquals(html("12", 8), disk.read("series-12.html", disk.capture())?.html)
        assertEquals(2, calls)
    }

    @Test fun account_reset_drops_both_copies_and_leaves_other_titles_and_history_intact() = runBlocking {
        val dir = folder.newFolder()
        var scope = CacheScope(false, 0)
        val cache = HtmlResponseCache(dir, { scope }, { scope }, { now })
        val repo = CatalogRepository(dir, Source { error("Offline test") }, responseCache = cache)
        cache.save("series-12.html", html("12", 4), cache.capture())
        cache.save("series-123.html", html("123", 8), cache.capture())
        scope = CacheScope(true, 1, "22")
        cache.selectPrivateOwner("22")
        cache.save("series-12.html", html("12", 5), cache.capture())
        cache.save("history-list.html", "history", cache.capture())
        cache.save("reviews-more-123-7.html", "other", cache.capture())
        repo.clearSeries(first, null, null)
        assertNull(cache.read("series-12.html", cache.capture()))
        assertEquals("other", cache.read("reviews-more-123-7.html", cache.capture())?.html)
        assertEquals("history", cache.read("history-list.html", cache.capture())?.html)
        scope = CacheScope(false, 2)
        assertNull(cache.read("series-12.html", cache.capture()))
        assertNotNull(cache.read("series-123.html", cache.capture()))
    }

    @Test fun reset_does_not_split_or_cancel_other_titles_in_flight() = runBlocking {
        val dir = folder.newFolder()
        val scope = CacheScope(false, 0)
        val disk = HtmlResponseCache(dir, { scope }, { scope }, { now })
        val cache = CardDataCache(disk, now = { now })
        val repo = CatalogRepository(dir, Source { error("Offline test") }, responseCache = disk, cardCache = cache)
        val gate = CompletableDeferred<Unit>()
        var loads = 0
        suspend fun readOther() = cache.load(other, disk.capture(), false, fetch = {
            loads++
            gate.await()
            CachedHtml(html(other.id, 8), now)
        })
        val started = async(start = CoroutineStart.UNDISPATCHED) { readOther() }
        repo.clearSeries(first, null, null)
        val joined = async(start = CoroutineStart.UNDISPATCHED) { readOther() }
        gate.complete(Unit)
        assertEquals(started.await(), joined.await())
        assertEquals(1, loads)
    }
}
