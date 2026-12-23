package ru.seasonvar.tv.data.playback

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import ru.seasonvar.tv.data.Episode

class VideoRepositoryTest {
    private val saved = PlaybackRequest(
        "123", "https://seasonvar.ru/serial-123-test.html", "9", "ep4", "4", "Тест",
        episodes = (1..4).map { Episode("ep$it", "$it") }, resumePositionMillis = 23_000, serialId = "40",
    )

    @Test fun resolves_new_episodes_of_selected_voice_from_the_same_page_and_returns_them_to_card() = runBlocking {
        val calls = mutableListOf<String>()
        val expected = (1..8).map { Episode("ep$it", "$it") }
        val nodes = expected.reversed().joinToString(",") { episode ->
            val next = expected.getOrNull(episode.label.toInt())?.label.orEmpty()
            """"${episode.id}":{"n":"${episode.label}","next":"$next"}"""
        }
        val repository = VideoRepository { url, _ ->
            calls += url
            if (url == saved.pageUrl) """
                <div class="pgs-sinfo" data-id-season="123" data-id-serial="40"></div>
                <script>
                    var pl = {'0':'/standard.txt','9':'/selected.txt'};
                    var arEpisodes = {"0":{"ep4":{"n":"4"}},"9":{"":{"next":"1"},$nodes}};
                </script>
            """ else """[{"id":"4","vars":"400","file":"https://media.example.test/ep4.mp4"}]"""
        }
        val source = repository.resolve(saved)
        val prepared = saved.preparedWith(source)
        assertEquals(saved.copy(episodes = expected, resumePositionMillis = null), prepared)
        assertEquals(23_000L, saved.resumePositionMillis)
        assertEquals("ep5", prepared.adjacent(1)?.episodeId)
        assertEquals("ep3", prepared.adjacent(-1)?.episodeId)
        assertEquals(PlaybackResult("123", "9", "ep5", expected), prepared.adjacent(1)?.navigationResult())
        assertEquals(PlaybackHistoryEvent("123", saved.pageUrl, "40", "400", "9", "4"), source.history)
        assertEquals(listOf(saved.pageUrl, "https://seasonvar.ru/selected.txt"), calls)
    }

    @Test fun absent_malformed_or_mismatched_metadata_keeps_the_playable_episode_and_its_previous_queue() = runBlocking {
        for (markup in listOf(
            "",
            """var arEpisodes = {;""",
            """var arEpisodes = {"0":{"ep4":{"n":"4"}}};""",
            """var arEpisodes = {"9":{"ep4":{"n":"4","next":"5"}}};""",
            """var arEpisodes = {"9":{"other":{"n":"4"}}};""",
            """var arEpisodes = {"9":{"ep4":{"n":"40"}}};""",
        )) {
            val repository = VideoRepository { url, _ ->
                if (url == saved.pageUrl) """
                    <div class="pgs-sinfo" data-id-season="123" data-id-serial="40"></div>
                    <script>var pl = {'9':'/selected.txt'}; $markup</script>
                """ else """[{"id":"4","file":"https://media.example.test/ep4.mp4"}]"""
            }
            val source = repository.resolve(saved)
            assertEquals("https://media.example.test/ep4.mp4", source.url)
            assertEquals(saved.episodes, saved.preparedWith(source).episodes)
        }
    }

    @Test fun history_uses_the_same_page_and_selected_playlist_leaf_without_extra_requests() = runBlocking {
        val calls = mutableListOf<String>()
        val request = PlaybackRequest("123", "https://seasonvar.ru/serial-123-test.html", "9", "201_seriya", "201", "Тест")
        val repository = VideoRepository { url, _ ->
            calls += url
            if (url == request.pageUrl) """<div class="pgs-sinfo" data-id-season="123" data-id-serial="40"></div><script>var pl = {'9': '/list.txt'};</script>"""
            else """[{"folder":[{"id":"200","vars":800,"file":"https://media.example.test/old.mp4"},{"id":"201","vars":"900","file":"https://media.example.test/new.mp4"}]}]"""
        }
        val source = repository.resolve(request)
        assertEquals("https://media.example.test/new.mp4", source.url)
        assertEquals(PlaybackHistoryEvent("123", request.pageUrl, "40", "900", "9", "201"), source.history)
        assertEquals(listOf(request.pageUrl, "https://seasonvar.ru/list.txt"), calls)
    }

    @Test fun refreshes_page_and_playlist_on_each_launch_with_the_correct_referer() = runBlocking {
        val calls = mutableListOf<Pair<String, String>>()
        val request = PlaybackRequest("1", "https://seasonvar.ru/serial-1-test.html", "0", "1_seriya", "1", "Тест")
        val playlist = "https://seasonvar.ru/example.txt"
        val repository = VideoRepository { url, referer ->
            calls += url to referer
            if (url == request.pageUrl) """<div class="pgs-sinfo" data-id-season="1"></div><script>var pl = {'0': '/example.txt'};</script>"""
            else """[{"id":"1","file":"https://media.example.test/one.mp4"}]"""
        }
        repeat(2) { assertEquals("https://media.example.test/one.mp4", repository.resolve(request).url) }
        assertEquals(listOf(request.pageUrl to "https://seasonvar.ru/", playlist to request.pageUrl,
            request.pageUrl to "https://seasonvar.ru/", playlist to request.pageUrl), calls)
    }
    @Test fun rejects_foreign_pages_before_any_network_request() = runBlocking {
        val repository = VideoRepository { _, _ -> error("Unexpected request") }
        val request = PlaybackRequest("1", "https://foreign.example.test/serial-1.html", "0", "1_seriya", "1", "Тест")
        try { repository.resolve(request); fail("Expected rejection") }
        catch (_: ru.seasonvar.tv.data.MarkupChangedException) { }
    }

}
