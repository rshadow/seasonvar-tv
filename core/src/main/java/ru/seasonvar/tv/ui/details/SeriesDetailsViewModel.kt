package ru.seasonvar.tv.ui.details

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import ru.seasonvar.tv.data.*
import ru.seasonvar.tv.diagnostics.failureSummary
import ru.seasonvar.tv.data.playback.PlaybackProgress
import ru.seasonvar.tv.data.playback.PlaybackRequest
import ru.seasonvar.tv.data.playback.PlaybackResult
import ru.seasonvar.tv.ui.catalog.LoadFailure

enum class DetailsRefreshNotice { UPDATED, FAILED }

data class DetailsUiState(
    val entry: SeriesEntry? = null,
    val details: SeriesDetails? = null,
    val loading: Boolean = false,
    val failure: LoadFailure? = null,
    val translationId: String? = null,
    val episodeId: String? = null,
    val seasonResume: ResumePoint? = null,
    val selectionFailure: SelectionFailure? = null,
    val progressFailure: LoadFailure? = null,
    val progressLoading: Boolean = false,
    val refreshing: Boolean = false,
    val refreshNotice: DetailsRefreshNotice? = null,
    val contentRevision: Long = 0,
    val openSeasonPicker: Boolean = false,
) {
    val resume get() = seasonResume?.takeIf {
        it.seasonId == entry?.id && it.translationId == translationId && it.episodeId == episodeId
    }
    val translation get() = details?.translations?.firstOrNull { it.id == translationId }
    val episodes get() = translation?.episodes.takeIf { details?.playbackUnavailableReason == null }
    val episode get() = episodes?.firstOrNull { it.id == episodeId }
    val episodeFocusId get() = episode?.id ?: episodes?.firstOrNull()?.id
    val canPlay get() = details != null && details.playbackUnavailableReason == null && episode != null && selectionFailure == null
}

class SeriesDetailsViewModel(
    private val loadResume: suspend (String) -> ResumePoint? = { null },
    private val reload: (suspend (SeriesEntry) -> SeriesDetails)? = null,
    private val loadAccountProgress: suspend (SeriesDetails) -> AccountProgress? = { null },
    private val loadAccountMark: suspend (SeriesEntry) -> ru.seasonvar.tv.data.account.AccountListMark? = { null },
    private val preferredTranslations: () -> List<String> = { emptyList() },
    private val currentEntry: (SeriesEntry) -> SeriesEntry = { it },
    private val hasConfirmedMark: (String) -> Boolean = { false },
    val loadComments: (suspend (SeriesEntry, Int) -> ru.seasonvar.tv.data.comments.CommentsPage)? = null,
    val refreshComments: (suspend (SeriesEntry, Int) -> ru.seasonvar.tv.data.comments.CommentsPage)? = null,
    val commentAccount: kotlinx.coroutines.flow.StateFlow<ru.seasonvar.tv.data.account.AccountSession> =
        MutableStateFlow(ru.seasonvar.tv.data.account.AccountSession()),
    val publishComment: (suspend (SeriesEntry, Long, String?, String) -> Unit)? = null,
    private val needsRefresh: (String) -> Boolean = { false },
    private val clearSeries: suspend (SeriesEntry, SeriesDetails?, SeriesDetails?) -> Unit = { _, _, _ -> },
    private val reloadOtherSeasons: (SeriesDetails) -> Unit = {},
    private val load: suspend (SeriesEntry) -> SeriesDetails,
) : ViewModel() {
    private val mutableState = MutableStateFlow(DetailsUiState())
    val state = mutableState.asStateFlow()
    private var job: Job? = null
    private var refreshJob: Job? = null
    private var resumeJob: Job? = null
    private var progressJob: Job? = null
    private var markJob: Job? = null
    // Keep the original point even when the cached playlist does not contain its episode yet.
    private var savedResume: ResumePoint? = null
    private var selectionIntent = EntrySelection()

    fun open(entry: SeriesEntry) = fetch(currentEntry(entry))
    fun retry() {
        val current = state.value
        current.entry?.let { entry ->
            fetch(entry, force = true, selection = reloadSelection(current))
        }
    }
    private fun selectedHint(current: DetailsUiState) = EntrySelection(
        episodeId = current.episode?.id, episodeLabel = current.episode?.label,
        translationId = current.translationId, translationLabel = current.translation?.label,
    )

    private fun reloadSelection(current: DetailsUiState): EntrySelection {
        // A fallback to episode one is provisional. Explicit user actions replace selectionIntent.
        if (current.episode == null || current.selectionFailure != null ||
            (savedResume != null && current.seasonResume == null)) return selectionIntent
        return selectedHint(current).copy(positionMillis = current.resume?.positionMillis?.takeIf { selectionIntent.positionMillis != null })
    }

    private fun resolveSelection(details: SeriesDetails, hint: EntrySelection): Pair<ResolvedSelection, ResumePoint?> {
        val point = if (hint.positionMillis == null) EntrySelectionResolver.validResume(savedResume, details) else null
        val selected = EntrySelectionResolver.resolve(details, hint, point, preferredTranslations())
        val position = hint.positionMillis
        val translation = selected.translationId
        val episode = selected.episodeId
        if (position != null && position >= 0 && translation != null && episode != null) {
            savedResume = ResumePoint(details.entry.id, translation, episode, position)
            return selected to savedResume
        }
        return selected to point
    }

    fun close() { job?.cancel(); refreshJob?.cancel(); resumeJob?.cancel(); progressJob?.cancel(); markJob?.cancel(); savedResume = null; selectionIntent = EntrySelection(); mutableState.value = DetailsUiState() }

    fun consumeRefreshNotice() {
        mutableState.value = state.value.copy(refreshNotice = null)
    }

    fun consumeSeasonPicker() {
        mutableState.value = state.value.copy(openSeasonPicker = false)
    }

    fun clearCacheAndReload() {
        val current = state.value
        if (current.entry == null || current.loading || current.refreshing) return
        mutableState.value = current.copy(refreshing = true, refreshNotice = null)
        if (refreshJob?.isActive != true) refresh(current.entry)
    }

    private fun refresh(entry: SeriesEntry) {
        refreshJob = viewModelScope.launch {
            val previous = state.value.details
            try {
                // Always bypass both caches. A manual reset can join this request.
                // Include newly discovered seasons and photos, even if the old page omitted them.
                var response: SeriesDetails? = null
                val fresh = try {
                    (reload ?: load)(entry).also { response = it }
                } finally {
                    ensureActive()
                    if (state.value.refreshing) clearSeries(entry, previous, response)
                }
                ensureActive()
                val current = state.value
                if (current.entry?.id != entry.id) return@launch
                val updated = fresh.entry.copy(
                    accountProgress = current.entry.accountProgress,
                    accountListMark = current.entry.accountListMark,
                    accountMark = current.entry.accountMark,
                )
                val details = fresh.copy(entry = updated)
                val (selected, point) = resolveSelection(details, reloadSelection(current))
                mutableState.value = current.copy(entry = updated, details = details, failure = null,
                    translationId = selected.translationId, episodeId = selected.episodeId, selectionFailure = selected.failure,
                    seasonResume = point, refreshing = false,
                    refreshNotice = if (current.refreshing) DetailsRefreshNotice.UPDATED else null,
                    contentRevision = if (current.refreshing) current.contentRevision + 1 else current.contentRevision)
                if (current.refreshing) reloadOtherSeasons(details)
                if (!hasConfirmedMark(entry.id) && current.details?.translations != fresh.translations) {
                    refreshAccountProgress(details)
                }
            } catch (e: Exception) {
                ensureActive()
                val current = state.value
                if (current.refreshing) mutableState.value = current.copy(
                    refreshing = false, refreshNotice = DetailsRefreshNotice.FAILED)
            }
        }
    }

    private fun fetch(entry: SeriesEntry, force: Boolean = false, selection: EntrySelection = entry.initialSelection,
        openSeasonPicker: Boolean = false) {
        job?.cancel()
        refreshJob?.cancel()
        resumeJob?.cancel()
        progressJob?.cancel()
        markJob?.cancel()
        savedResume = null
        selectionIntent = selection
        mutableState.value = DetailsUiState(entry = entry, loading = true, progressLoading = true)
        job = viewModelScope.launch {
            try {
                val details = (if (force) reload ?: load else load)(entry)
                ensureActive()
                val point = loadResume(entry.id)
                ensureActive()
                savedResume = point.takeIf { selection.positionMillis == null }
                val (selected, resume) = resolveSelection(details, selection)
                mutableState.value = DetailsUiState(details.entry, details,
                    translationId = selected.translationId, episodeId = selected.episodeId,
                    seasonResume = resume, selectionFailure = selected.failure, progressLoading = true,
                    openSeasonPicker = openSeasonPicker && details.seasons.size > 1)
                if (force || !hasConfirmedMark(details.entry.id)) {
                    refreshAccountProgress(details)
                    refreshAccountMark(details.entry)
                } else mutableState.value = state.value.copy(progressLoading = false)
                if (!force && needsRefresh(entry.id)) refresh(entry)
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                ensureActive()
                val failure = LoadFailure.from(e, fallback = LoadFailure.MARKUP)
                mutableState.value = DetailsUiState(entry = entry, failure = failure)
            }
        }
    }

    private fun refreshAccountProgress(details: SeriesDetails) {
        progressJob?.cancel()
        mutableState.value = state.value.copy(progressLoading = true, progressFailure = null)
        progressJob = viewModelScope.launch {
            try {
                val progress = loadAccountProgress(details)
                ensureActive()
                val current = state.value
                if (current.entry?.id != details.entry.id || current.details == null) return@launch
                val entry = if (progress != null) current.entry.copy(accountProgress = progress) else current.entry
                mutableState.value = current.copy(entry = entry, details = current.details.copy(entry = entry), progressLoading = false)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                ensureActive()
                val current = state.value
                if (current.entry?.id == details.entry.id) mutableState.value = current.copy(progressLoading = false, progressFailure = LoadFailure.from(e, fallback = LoadFailure.MARKUP))
            }
        }
    }

    private fun refreshAccountMark(entry: SeriesEntry) {
        markJob?.cancel()
        markJob = viewModelScope.launch {
            try {
                val mark = loadAccountMark(entry)
                ensureActive()
                val current = state.value
                if (current.entry?.id != entry.id || current.details == null) return@launch
                val updated = current.entry.copy(accountListMark = mark)
                mutableState.value = current.copy(entry = updated, details = current.details.copy(entry = updated))
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { /* Keep a known list entry available when its refresh fails. */ }
        }
    }

    fun applyCardMark(change: ru.seasonvar.tv.data.cache.CardMarkChange) {
        val current = state.value
        val entry = current.entry?.takeIf { it.id == change.entry.id } ?: return
        val updated = change.apply(entry, current.details)
        mutableState.value = current.copy(entry = updated, details = current.details?.copy(entry = updated))
    }

    fun markChanged(target: ru.seasonvar.tv.data.account.AccountListMark) {
        val current = state.value
        if (current.entry?.id != target.seasonId || current.details == null) return
        val entry = current.entry.copy(accountListMark = target, accountMark = null, accountProgress = null)
        mutableState.value = current.copy(entry = entry, details = current.details.copy(entry = entry))
        refreshAccountMark(entry)
        refreshAccountProgress(current.details)
    }

    fun markRemoved(target: ru.seasonvar.tv.data.account.AccountListMark) {
        val current = state.value
        if (current.entry?.id != target.seasonId || current.details == null) return
        markJob?.cancel(); progressJob?.cancel()
        val updated = current.entry.copy(accountListMark = null, accountMark = null, accountProgress = null)
        mutableState.value = current.copy(entry = updated, details = current.details.copy(entry = updated), progressLoading = false)
    }

    fun selectSeason(id: String) {
        val current = state.value
        if (current.loading || current.entry?.id == id) return
        val season = current.details?.seasons?.firstOrNull { it.id == id } ?: return
        fetch(current.details.entry.copy(id = season.id, url = season.url, season = season.number, update = "", accountMark = null, accountProgress = null, accountListMark = null, historyVisitedAt = null, initialSelection = EntrySelection()))
    }

    fun selectTranslation(id: String) {
        val current = state.value
        val translation = current.details?.translations?.firstOrNull { it.id == id } ?: return
        val selected = if (current.selectionFailure != null || (current.episode == null && selectionIntent.hasEpisode)) {
            val hint = selectionIntent.copy(translationId = id, translationLabel = null)
            EntrySelectionResolver.resolve(current.details, hint, savedResume)
        } else {
            val episode = translation.episodes?.firstOrNull { it.label == current.episode?.label }
                ?: translation.episodes?.firstOrNull()
            ResolvedSelection(id, episode?.id)
        }
        val next = current.copy(translationId = selected.translationId, episodeId = selected.episodeId,
            selectionFailure = selected.failure)
        selectionIntent = if (selected.failure == null && next.episode != null) selectedHint(next)
            else selectionIntent.copy(translationId = id, translationLabel = null,
                positionMillis = selectionIntent.positionMillis.takeIf { current.translationId == id })
        mutableState.value = next
    }

    fun selectEpisode(id: String) {
        val current = state.value
        if (current.episodes?.any { it.id == id } != true) return
        val next = current.copy(episodeId = id, selectionFailure = null)
        selectionIntent = selectedHint(next)
        mutableState.value = next
    }

    fun playbackRequest(episodeId: String? = state.value.episodeId): PlaybackRequest? {
        val current = state.value
        val details = current.details ?: return null
        if (details.playbackUnavailableReason != null || current.selectionFailure != null) return null
        val translation = current.translation ?: return null
        val episodes = translation.episodes ?: return null
        val episode = episodes.firstOrNull { it.id == episodeId } ?: return null
        return PlaybackRequest(details.entry.id, details.entry.url, translation.id, episode.id, episode.label, details.entry.title, episodes.toList(),
            current.resume?.takeIf { it.episodeId == episode.id && it.translationId == translation.id }?.positionMillis,
            seasonNumber = details.seasons.firstOrNull { it.id == details.entry.id }?.number ?: details.entry.season,
            serialId = details.serialId, canChooseSeason = details.seasons.size > 1)
    }

    fun onPlaybackFinished(result: PlaybackResult) {
        val (seasonId, translationId, episodeId, episodes) = result
        val current = state.value
        if (current.entry?.id != seasonId) {
            val season = current.details?.seasons?.singleOrNull { it.id == seasonId } ?: return
            val entry = current.entry ?: return
            fetch(entry.copy(id = season.id, url = season.url, season = season.number, update = "",
                accountMark = null, accountProgress = null, accountListMark = null, historyVisitedAt = null,
                initialSelection = EntrySelection(episodeId = episodeId, translationId = translationId)),
                openSeasonPicker = result.openSeasonPicker)
            return
        }
        if (current.translationId != translationId) return
        val details = current.details ?: return
        if (details.playbackUnavailableReason == null && episodes.size > current.episodes.orEmpty().size &&
            episodes.any { it.id == episodeId }) {
            mutableState.value = current.copy(details = details.copy(translations = details.translations.map {
                if (it.id == translationId) it.copy(episodes = episodes) else it
            }))
        }
        selectEpisode(episodeId)
        if (result.openSeasonPicker && details.seasons.size > 1 && state.value.episode?.id == episodeId) {
            mutableState.value = state.value.copy(openSeasonPicker = true)
        }
    }

    fun refreshResume() {
        val current = state.value
        val id = current.entry?.id ?: return
        if (current.details == null) return
        if (!hasConfirmedMark(id)) {
            refreshAccountProgress(current.details)
            refreshAccountMark(current.entry)
        }
        resumeJob?.cancel()
        resumeJob = viewModelScope.launch {
            val point = loadResume(id)
            ensureActive()
            val latest = state.value
            if (latest.entry?.id != id || latest.details == null) return@launch
            savedResume = point
            mutableState.value = latest.copy(seasonResume = EntrySelectionResolver.validResume(point, latest.details))
        }
    }

    class Factory(private val repository: CatalogRepository, private val progress: PlaybackProgress,
        private val account: ru.seasonvar.tv.data.account.AccountRepository? = null,
        private val preferredTranslations: () -> List<String> = { emptyList() },
        private val comments: ru.seasonvar.tv.data.comments.CommentsRepository? = null,
        private val prepare: suspend () -> Unit = {}) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(SeriesDetailsViewModel::class.java))
            suspend fun loadDetails(entry: SeriesEntry, force: Boolean): SeriesDetails =
                try {
                    prepare()
                    val details = repository.details(entry, force)
                    if (ru.seasonvar.core.BuildConfig.DEBUG && (entry.initialSelection.hasEpisode || entry.initialSelection.hasTranslation)) {
                        val selected = EntrySelectionResolver.resolve(details, entry.initialSelection, null)
                        android.util.Log.d("SeasonvarDetails", "selectionContext episodeKnown=" + entry.initialSelection.hasEpisode +
                            " voiceKnown=" + entry.initialSelection.hasTranslation + " voiceSelected=" + (selected.translationId != null) +
                            " standardSelected=" + (selected.translationId == EntrySelectionResolver.standard(details)?.id) +
                            " episodeMatched=" + (selected.episodeId != null) + " failure=" + (selected.failure != null))
                    }
                    details
                } catch (e: Exception) {
                    if (e !is CancellationException && ru.seasonvar.core.BuildConfig.DEBUG) {
                        android.util.Log.w("SeasonvarDetails", "season=" + entry.id + " " + failureSummary(e))
                    }
                    throw e
                }
            @Suppress("UNCHECKED_CAST")
            return SeriesDetailsViewModel(loadResume = progress::read, preferredTranslations = preferredTranslations,
                needsRefresh = repository.cardData::needsDetailsRefresh, clearSeries = repository::clearSeries,
                reloadOtherSeasons = repository::reloadOtherSeasons,
                currentEntry = repository::currentEntry, hasConfirmedMark = { (repository.cardMark(it)?.revision ?: 0) > 0 },
                reload = { loadDetails(it, true) },
                loadAccountMark = { entry -> account?.listMark(ru.seasonvar.tv.data.account.AccountListMark(entry.id, entry.url)) },
                loadAccountProgress = { details -> account?.progressSnapshot()?.let { snapshot ->
                    val parsed = ru.seasonvar.tv.data.account.AccountProgressParser.forDetails(details, snapshot)
                    if (ru.seasonvar.core.BuildConfig.DEBUG) {
                        val direct = snapshot.episodeCounters[details.entry.id]
                        val standard = EntrySelectionResolver.standard(details)
                        val sourceEpisode = details.entry.initialSelection.episodeId?.substringBefore('_')?.toIntOrNull()
                            ?: details.entry.initialSelection.episodeLabel?.toIntOrNull()
                        android.util.Log.d("SeasonvarAccount", "progressContract seasonsKnown=" + (parsed.seasons != null) +
                            " episodesKnown=" + (parsed.episodes != null) + " episodesFromSite=" + (direct != null) +
                            " totalMatchesPlaylist=" + (direct != null && direct.total == standard?.episodes?.size) +
                            " markMatchesSource=" + (direct != null && sourceEpisode != null && direct.marked == sourceEpisode))
                    }
                    parsed
                } }, loadComments = comments?.let { it::load }, refreshComments = comments?.let { it::refresh },
                commentAccount = account?.session ?: MutableStateFlow(ru.seasonvar.tv.data.account.AccountSession()),
                publishComment = account?.let { it::publishComment }, load = { loadDetails(it, false) }) as T
        }
    }
}
