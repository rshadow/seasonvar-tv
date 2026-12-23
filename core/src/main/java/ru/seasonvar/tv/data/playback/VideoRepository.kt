package ru.seasonvar.tv.data.playback

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jsoup.Jsoup
import ru.seasonvar.tv.data.MarkupChangedException
import ru.seasonvar.tv.data.SeriesDetailsParser
import java.net.URI

class VideoRepository(private val resource: suspend (String, String) -> String) {
    suspend fun resolve(request: PlaybackRequest): VideoSource = withContext(Dispatchers.IO) {
        val origin = try { URI(request.pageUrl) } catch (_: Exception) { throw MarkupChangedException() }
        if (origin.scheme != "https" || origin.host !in setOf("seasonvar.ru", "www.seasonvar.ru") ||
            origin.userInfo != null || origin.port !in listOf(-1, 443)) throw MarkupChangedException()
        val page = Jsoup.parse(resource(request.pageUrl, "https://seasonvar.ru/"), request.pageUrl)
        val playlist = VideoParser.playlistUrl(page, request)
        val serialId = VideoParser.serialId(page)
        val source = VideoParser.source(resource(playlist, request.pageUrl), request, serialId)
        // A missing or malformed queue must not block a playable, unambiguous playlist leaf.
        if (request.serialId != null && request.serialId != serialId) return@withContext source
        val episodes = try {
            SeriesDetailsParser.episodesFor(page, request.translationId)
        } catch (_: MarkupChangedException) { null }
        source.copy(episodes = episodes?.takeIf { list ->
            list.singleOrNull { it.id == request.episodeId }?.label == request.episodeLabel
        })
    }
}
