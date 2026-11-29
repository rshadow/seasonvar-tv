package ru.seasonvar.tv.data.images

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.sync.Semaphore
import ru.seasonvar.tv.data.SeriesEntry
import ru.seasonvar.tv.data.seriesListWindow

fun <T : Any> orderedCardResources(
    slots: List<IndexedValue<SeriesEntry>>,
    visible: IntRange,
    selectedKey: String?,
    images: List<PrefetchImage>,
    description: (SeriesEntry) -> T?,
    image: (PrefetchImage) -> T,
): List<T> {
    val byUrl = images.groupBy(PrefetchImage::url)
    return buildList {
        for ((index, entry) in slots) {
            if (index in visible || entry.key == selectedKey) description(entry)?.let(::add)
        }
        for ((index, entry) in slots) {
            if (index !in visible && entry.key != selectedKey) description(entry)?.let(::add)
            for (url in listOfNotNull(entry.posterUrl, entry.largePosterUrl)) byUrl[url]?.forEach { add(image(it)) }
        }
    }
}

class CardResourcePrefetcher(
    scope: CoroutineScope,
    loadDescription: suspend (SeriesEntry) -> Unit,
    loadPoster: suspend (PrefetchImage) -> Unit,
    permits: Semaphore,
) {
    private sealed interface Request {
        val key: String
        data class Description(val entry: SeriesEntry) : Request {
            override val key get() = "description:${entry.id}:${entry.url}"
        }
        data class Poster(val image: PrefetchImage) : Request {
            override val key get() = "image:${image.key}"
        }
    }

    private val queue = WindowPrefetcher<Request>(scope, Request::key, { resource ->
        when (resource) {
            is Request.Description -> loadDescription(resource.entry)
            is Request.Poster -> loadPoster(resource.image)
        }
    }, permits = permits)

    fun update(entries: List<SeriesEntry>, visible: IntRange, pageSize: Int, width: Int, height: Int) {
        if (visible.isEmpty() || visible.first !in entries.indices) { clear(); return }
        val first = visible.first
        val window = seriesListWindow(entries.size, first, pageSize, visible, prefetchEnabled = true)
        val images = imagePrefetchPlan(entries, first, window, width, height, selectedPosterVisible = false).filter { it.url.isNotBlank() }
        val slots = window.preparationOrder(first).map { IndexedValue(it, entries[it]) }
        queue.update(orderedCardResources(slots, window.visible, entries[first].key, images, { Request.Description(it) }, { Request.Poster(it) }))
    }

    fun clear() = queue.clear()
}
