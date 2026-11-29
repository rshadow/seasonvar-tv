package ru.seasonvar.tv.ui.details

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import ru.seasonvar.tv.data.SeriesEntry
import ru.seasonvar.tv.data.comments.CommentsPage
import ru.seasonvar.tv.data.comments.SeasonComment

class SeasonCommentFeed {
    private val mutex = Mutex()
    private val pages = sortedMapOf<Int, CommentsPage>()
    private val mutableEntries = MutableStateFlow(emptyList<SeasonComment>())
    val entriesFlow = mutableEntries.asStateFlow()
    var entries
        get() = mutableEntries.value
        private set(value) { mutableEntries.value = value }
    private val mutableNext = MutableStateFlow<Int?>(1)
    val nextFlow = mutableNext.asStateFlow()
    var next
        get() = mutableNext.value
        private set(value) { mutableNext.value = value }
    private val mutableLoading = MutableStateFlow(false)
    val loadingFlow = mutableLoading.asStateFlow()
    var loading
        get() = mutableLoading.value
        private set(value) { mutableLoading.value = value }
    private val mutableFailed = MutableStateFlow(false)
    val failedFlow = mutableFailed.asStateFlow()
    var failed
        get() = mutableFailed.value
        private set(value) { mutableFailed.value = value }

    fun retry() { failed = false }

    suspend fun append(page: Int, entry: SeriesEntry, load: suspend (SeriesEntry, Int) -> CommentsPage) {
        if (next != page || loading || failed) return
        loading = true
        try {
            mutex.withLock {
                if (next == page && !failed) {
                    pages[page] = load(entry, page)
                    updateEntries()
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            failed = true
        } finally {
            loading = false
        }
    }

    suspend fun refresh(parentId: String?, entry: SeriesEntry, load: suspend (SeriesEntry, Int) -> CommentsPage) {
        mutex.withLock {
            val page = pages.entries.firstOrNull { (_, result) -> result.entries.any { it.id == parentId } }?.key
            if (page != null) pages[page] = load(entry, page)
            else {
                val refreshed = sortedMapOf<Int, CommentsPage>()
                var nextPage: Int? = 1
                repeat(pages.size.coerceAtLeast(1)) {
                    val current = nextPage ?: return@repeat
                    val result = load(entry, current)
                    refreshed[current] = result
                    nextPage = result.next
                }
                pages.clear()
                pages.putAll(refreshed)
            }
            failed = false
            updateEntries()
        }
    }

    private fun updateEntries() {
        entries = pages.values.flatMap(CommentsPage::entries).distinctBy(SeasonComment::id)
        next = pages[pages.lastKey()]?.next
    }
}
