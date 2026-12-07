package ru.seasonvar.tv.ui.catalog

import kotlinx.coroutines.withContext
import ru.seasonvar.tv.data.ListParseState
import ru.seasonvar.tv.data.ListParsingWindow
import ru.seasonvar.tv.data.ParsedSeriesEntries
import ru.seasonvar.tv.data.SeriesEntry
import ru.seasonvar.tv.data.work.BackgroundCpu
import ru.seasonvar.tv.ui.navigation.removalNeighbor

val CatalogUiState.window: ListParsingWindow? get() = parsingWindow ?: (entries as? ParsedSeriesEntries)?.window

class CatalogRows(private val base: CatalogUiState, parsed: ListParseState?) {
    private val source = parsed?.entries ?: base.entries
    val entries = if (base.removedSeasons.isEmpty()) source else source.filterNot { it.id in base.removedSeasons }
    val parsing = parsed?.hasMore == true
    private val parseFailed = parsed?.failed == true
    private val exclusions = parsed?.excludedSeasons.orEmpty() + base.removedSeasons
    private val hasMore = parsing || base.hasMore
    val error = base.failure ?: base.moreFailure ?: LoadFailure.MARKUP.takeIf { parseFailed }
    val loadingMore = base.loadingMore || parsed?.loading == true
    private val retainTail = hasMore || parseFailed
    val updateKey = CatalogRowsKey(source, retainTail, exclusions, base.loaded)

    suspend fun reconcile(previous: List<SeriesEntry>): List<SeriesEntry> = when {
        previous === entries -> previous
        !base.loaded && entries.isEmpty() -> emptyList()
        else -> withContext(BackgroundCpu.dispatcher) { reconcileCatalogEntries(previous, entries, retainTail, exclusions) }
    }

    fun displayed(entries: List<SeriesEntry>) = base.copy(entries = entries, hasMore = hasMore, loadingMore = loadingMore,
        moreFailure = if (parseFailed) LoadFailure.MARKUP else base.moreFailure)

    suspend fun select(key: String?, displayed: List<SeriesEntry>) {
        if (!parsing) return
        val index = entries.indexOfFirst { it.key == key }
        val unresolved = index < 0 && displayed.any { it.key == key }
        base.window?.advance(if (unresolved) entries.size else index)
    }

    suspend fun approachedEnd(lastVisible: Int, requestRemote: () -> Unit) {
        if (!hasMore || entries.isEmpty() || base.moreFailure != null || parseFailed || lastVisible < entries.lastIndex - 5) return
        if (parsing) base.window?.advance(lastVisible) else requestRemote()
    }
}

class CatalogRowsKey internal constructor(
    private val entries: List<SeriesEntry>, private val retainTail: Boolean, private val exclusions: Set<String>, private val loaded: Boolean,
) {
    override fun equals(other: Any?): Boolean = other is CatalogRowsKey && entries === other.entries &&
        retainTail == other.retainTail && exclusions == other.exclusions && loaded == other.loaded
    override fun hashCode(): Int = 31 * (31 * (31 * System.identityHashCode(entries) + retainTail.hashCode()) +
        exclusions.hashCode()) + loaded.hashCode()
}

fun selectedKeyAfterRefresh(previous: List<SeriesEntry>, current: List<SeriesEntry>, selected: String?): String? =
    if (selected != null && current.none { it.key == selected } && previous.any { it.key == selected })
        removalNeighbor(previous.map { it.key }, current.map { it.key }, selected) else selected
