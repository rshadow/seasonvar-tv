package ru.seasonvar.tv.data.images

import android.content.Context
import coil.annotation.ExperimentalCoilApi
import coil.imageLoader
import coil.intercept.Interceptor
import coil.request.ImageResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import ru.seasonvar.tv.app.SeasonvarServicesApplication
import ru.seasonvar.tv.data.ActorImages
import ru.seasonvar.tv.data.PosterImages
import ru.seasonvar.tv.data.SeriesDetails
import java.util.concurrent.ConcurrentHashMap

/** URL keys used by Coil for the card, thumbnails, and large previews. */
internal fun seriesImageUrls(sources: Collection<String>, seasonIds: Set<String>): Set<String> = buildSet {
    // The catalog and history can have a poster even after the HTML of this season has expired.
    val catalog = seasonIds.map { "https://cdn.svstat.net/oblojka/$it.jpg" }
    for (url in sources + catalog) {
        if (url.isBlank() || url == ActorImages.PLACEHOLDER_URL) continue
        add(url)
        val large = PosterImages.largeUrl(url) ?: continue
        add(large)
        add(large.replaceFirst("/oblojka/large/", "/oblojka/"))
        add(large.replaceFirst("/oblojka/large/", "/oblojka/small/"))
    }
}

/**
 * An old Coil fetch can still be writing a disk entry. Drain only the affected
 * requests, then evict the entries before allowing new readers through.
 */
internal class SeriesImageGate {
    private val lock = Any()
    private val reads = mutableMapOf<String, MutableSet<CompletableDeferred<Unit>>>()
    private val refresh = Mutex()
    private val blocked = mutableMapOf<String, CompletableDeferred<Unit>>()
    private val versions = MutableStateFlow<Map<String, Long>>(emptyMap())
    val revisions = versions.asStateFlow()

    suspend fun <T> read(url: String, load: suspend () -> T): T {
        val done = CompletableDeferred<Unit>()
        val barrier = synchronized(lock) {
            reads.getOrPut(url) { mutableSetOf() }.add(done)
            blocked[url]
        }
        try {
            barrier?.await()
            return load()
        } finally {
            synchronized(lock) {
                reads[url]?.let { requests ->
                    requests.remove(done)
                    if (requests.isEmpty()) reads.remove(url)
                }
            }
            done.complete(Unit)
        }
    }

    suspend fun invalidate(urls: Set<String>, evict: () -> Unit) = refresh.withLock {
        val barrier = CompletableDeferred<Unit>()
        val previous = synchronized(lock) {
            for (url in urls) blocked[url] = barrier
            urls.flatMap { reads[it].orEmpty() }
        }
        try {
            previous.awaitAll()
            evict()
            val old = versions.value
            versions.value = old + urls.associateWith { (old[it] ?: 0L) + 1 }
        } finally {
            synchronized(lock) { blocked.clear() }
            barrier.complete(Unit)
        }
    }
}

object SeriesImageRequests : Interceptor {
    internal val gate = SeriesImageGate()
    internal val pendingWarm = ConcurrentHashMap.newKeySet<String>()
    val revisions = gate.revisions

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val url = chain.request.data as? String ?: return chain.proceed(chain.request)
        return gate.read(url) {
            pendingWarm.remove(url)
            chain.proceed(chain.request)
        }
    }
}

/** Extra copies owned by the TV interface and Android TV launcher. */
interface SeriesImageCopies {
    fun publishedPosters(seasonIds: Set<String>): Set<String>
    suspend fun invalidateImageCopies(urls: Set<String>)
}

@OptIn(ExperimentalCoilApi::class)
suspend fun refreshSeriesImages(context: Context, seasonIds: Set<String>, urls: Set<String>): Unit = withContext(Dispatchers.IO) {
    val app = context.applicationContext
    val copies = app as? SeriesImageCopies
    val targets = seriesImageUrls(urls + copies?.publishedPosters(seasonIds).orEmpty(), seasonIds)
    if (targets.isEmpty()) return@withContext
    val loader = app.imageLoader
    SeriesImageRequests.gate.invalidate(targets) {
        val removed = mutableSetOf<String>()
        loader.memoryCache?.let { cache ->
            for (key in cache.keys) if (key.key in targets && cache.remove(key)) removed.add(key.key)
        }
        loader.diskCache?.let { cache ->
            for (url in targets) if (cache.remove(url)) removed.add(url)
        }
        SeriesImageRequests.pendingWarm.removeAll(targets)
        if (app is SeasonvarServicesApplication && app.appSettings.imagePrefetchEnabled.value)
            SeriesImageRequests.pendingWarm.addAll(removed)
    }
    copies?.invalidateImageCopies(targets)
}

/** Only re-download evicted files that are still used and have not already been requested by the UI. */
fun warmSeriesImages(context: Context, details: SeriesDetails) {
    val app = context.applicationContext as? SeasonvarServicesApplication ?: return
    if (!app.appSettings.imagePrefetchEnabled.value) return
    app.applicationScope.launch {
        val sources = seriesImageUrls(listOf(details.entry.posterUrl) + details.actors.map { it.photoUrl }, setOf(details.entry.id))
        for (url in sources) {
            if (!app.appSettings.imagePrefetchEnabled.value) break
            if (url !in SeriesImageRequests.pendingWarm) continue
            try {
                app.listResourcePermits.withPermit {
                    if (SeriesImageRequests.pendingWarm.remove(url)) app.preparePoster(PrefetchImage(url, PrefetchKind.LARGE))
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* A visible request can retry this image. */ }
        }
    }
}
