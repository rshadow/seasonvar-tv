package ru.seasonvar.mobile

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import ru.seasonvar.tv.data.cache.CardMarkChange
import ru.seasonvar.tv.data.account.PersonalFeed
import ru.seasonvar.tv.data.images.PrefetchImage
import ru.seasonvar.tv.ui.navigation.Section
import ru.seasonvar.tv.app.SeasonvarServices
import ru.seasonvar.tv.data.CatalogFilterOptions
import ru.seasonvar.tv.data.CatalogFilters
import ru.seasonvar.tv.data.EntrySelection
import ru.seasonvar.tv.data.EntrySelectionResolver
import ru.seasonvar.tv.data.ListParsingWindow
import ru.seasonvar.tv.data.MarkupChangedException
import ru.seasonvar.tv.data.ParsedSeriesEntries
import ru.seasonvar.tv.data.ResumePoint
import ru.seasonvar.tv.data.SeasonOption
import ru.seasonvar.tv.data.SearchHistoryQueries
import ru.seasonvar.tv.data.SeriesEntry
import ru.seasonvar.tv.data.SiteHttpException
import ru.seasonvar.tv.data.account.SessionExpiredException
import ru.seasonvar.tv.data.playback.PlaybackRequest
import java.io.IOException
import java.time.LocalDate

internal class MobileBrowseModel(private val services: SeasonvarServices) : ViewModel() {
    var tab by mutableStateOf(MobileTab.HOME)
        private set
    var page by mutableStateOf<MobilePage?>(null)
        private set
    var series by mutableStateOf<MobileSeriesState?>(null)
        private set
    var settings by mutableStateOf(false)
        private set
    var query by mutableStateOf("")
        private set
    var recentQueries by mutableStateOf(emptyList<String>())
        private set
    var filters by mutableStateOf(CatalogFilters())
        private set
    var filterOptions by mutableStateOf<CatalogFilterOptions?>(null)
        private set
    var filtersLoading by mutableStateOf(false)
        private set
    var filterError by mutableStateOf<String?>(null)
        private set
    var catalogRevision by mutableStateOf(0)
        private set
    var searchRevision by mutableStateOf(0)
        private set

    private val rows = mutableStateMapOf<MobilePage, MobileRows>()
    private val jobs = mutableMapOf<MobilePage, Job>()
    private val windows = mutableMapOf<MobilePage, ListParsingWindow>()
    private val nextPersonal = mutableMapOf<MobilePage.Personal, String>()
    private var detailsJob: Job? = null
    private var commentsJob: Job? = null
    private var submittedQuery = ""
    private var initialized = false
    private val preloadOnStart = services.appSettings.listPrefetchEnabled.value
    private val stalePrivatePages = mutableSetOf<MobilePage>()

    val listResourcePermits get() = services.listResourcePermits
    suspend fun prepareDescription(entry: SeriesEntry) { services.repository.description(entry) }
    suspend fun preparePoster(image: PrefetchImage) = services.preparePoster(image)
    fun cardMark(id: String) = services.repository.cardMark(id)
    fun cardMarks(id: String) = services.repository.observeCardMark(id)

    init {
        viewModelScope.launch {
            services.account.session.map { it.version to (it.user != null) }.distinctUntilChanged().drop(1).collect { (_, signedIn) ->
                val privatePages = (rows.keys + jobs.keys).filter { it == MobilePage.Continue || it is MobilePage.Personal }.toSet()
                privatePages.forEach(::discard)
                if (!signedIn && (page is MobilePage.Personal || page == MobilePage.Continue)) {
                    closeSeries()
                    page = null
                }
            }
        }
        viewModelScope.launch {
            var applied = services.account.marksRevision.value
            services.account.marksRevision.collect { revision ->
                if (revision == applied) return@collect
                val changes = services.repository.cardMarkChangesSince(applied)
                applied = revision
                val owner = services.account.session.value.user?.id ?: return@collect
                for (change in changes) {
                    if (change.scope?.owner != owner) continue
                    series?.takeIf { it.entry.id == change.entry.id }?.let { state ->
                        series = state.copy(entry = change.apply(state.entry, state.details))
                    }
                    rows.keys.filterIsInstance<MobilePage.Personal>().forEach { updatePersonalAfterMark(it, change) }
                }
                invalidatePrivate(MobilePage.Continue)
            }
        }
        viewModelScope.launch {
            services.account.historyRevision.drop(1).collect {
                invalidatePrivate(MobilePage.Personal(PersonalFeed.HISTORY))
                invalidatePrivate(MobilePage.Continue)
            }
        }
        viewModelScope.launch {
            services.networkSettings.configuration.drop(1).collect {
                services.account.invalidateSharedReads()
                services.smartContinue.invalidateIfChanged()
                val visible = page ?: when (tab) {
                    MobileTab.CATALOG -> MobilePage.Catalog
                    MobileTab.SEARCH -> MobilePage.Search
                    else -> null
                }
                (rows.keys + jobs.keys).toSet().forEach(::discard)
                visible?.let { load(it) }
                accountReady(services.account.session.value.user != null)
            }
        }
        viewModelScope.launch {
            services.searchHistory.load()
            services.searchHistory.queries.collect { recentQueries = it }
        }
    }

    fun initialize(signedIn: Boolean) {
        if (initialized) return
        initialized = true
        val settings = services.appSettings
        settings.startPage.value?.availableAtStart(signedIn, settings.hiddenSections.value, settings.menuOrder.value)
            ?.mobilePage()?.let { initial ->
                tab = if (initial is MobilePage.Personal) MobileTab.PERSONAL else MobileTab.HOME
                openPage(initial)
            }
    }

    fun accountReady(signedIn: Boolean) {
        val hidden = services.appSettings.hiddenSections.value
        if (signedIn) {
            if (homeContinueVisible()) load(MobilePage.Continue)
            (page as? MobilePage.Personal)?.let { load(it) }
            if (page == MobilePage.Continue) load(MobilePage.Continue)
        }
        if (preloadOnStart) Section.preloadPages(signedIn, hidden).mapNotNull { it.mobilePage() }.forEach { load(it) }
    }

    private fun homeContinueVisible() = tab == MobileTab.HOME && page == null && series == null && !settings &&
        Section.SMART_CONTINUE !in services.appSettings.hiddenSections.value

    private fun invalidatePrivate(target: MobilePage) {
        if (target !in rows) return
        jobs.remove(target)?.cancel()
        rows[target] = rows(target).copy(loading = false)
        stalePrivatePages.add(target)
        if (page == target || target == MobilePage.Continue && homeContinueVisible()) load(target)
    }

    private suspend fun updatePersonalAfterMark(target: MobilePage.Personal, change: CardMarkChange) {
        if (target.feed == PersonalFeed.HISTORY) return
        val current = rows(target)
        val existing = current.entries.firstOrNull { it.id == change.entry.id }
        val belongs = change.belongsTo(target.feed, existing ?: change.entry)
        if (!current.loaded || belongs == null || belongs && existing == null && change.entry.title.isBlank()) {
            invalidatePrivate(target)
            return
        }
        if (belongs == (existing != null)) {
            if (current.loading) invalidatePrivate(target)
            return
        }
        jobs.remove(target)?.cancel()
        val window = windows[target]
        val added = change.apply(change.entry).copy(sourceKey = "local-mark:" + change.entry.id)
        val updated = if (window != null) {
            if (belongs) window.prependSeason(added, change.revision) else window.excludeSeason(change.entry.id, change.revision)
            if (windows[target] !== window) return
            window.state.value.entries
        } else {
            if (belongs) listOf(added) + current.entries else current.entries.filterNot { it.id == change.entry.id }
        }
        rows[target] = current.copy(entries = updated, loading = false)
    }

    fun rows(page: MobilePage) = rows[page] ?: MobileRows()

    fun selectTab(target: MobileTab) {
        if (tab == target && page == null) return
        closeSeries()
        settings = false
        page = null
        tab = target
        if (target == MobileTab.CATALOG) load(MobilePage.Catalog)
    }

    fun openPage(target: MobilePage) {
        page = target
        load(target)
    }

    fun openSettings() { settings = true }

    fun back(): Boolean {
        when {
            settings -> settings = false
            series != null -> closeSeries()
            page != null -> page = null
            tab != MobileTab.HOME -> selectTab(MobileTab.HOME)
            else -> return false
        }
        return true
    }

    fun editQuery(value: String) { query = value }

    fun search(value: String = query) {
        val text = SearchHistoryQueries.normalize(value) ?: return
        val changed = submittedQuery != text
        query = text
        submittedQuery = text
        if (changed) {
            discard(MobilePage.Search)
            searchRevision++
        }
        load(MobilePage.Search, force = true)
        viewModelScope.launch { services.searchHistory.remember(text) }
    }

    fun loadFilterOptions() {
        if (filtersLoading || filterOptions != null) return
        filtersLoading = true
        filterError = null
        viewModelScope.launch {
            try {
                val cached = services.repository.cachedCatalogOptions()
                filterOptions = cached ?: run {
                    prepare()
                    services.repository.catalogOptions()
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { filterError = message(error) }
            finally { filtersLoading = false }
        }
    }

    fun applyFilters(value: CatalogFilters) {
        if (filters == value) return
        filters = value
        catalogRevision++
        discard(MobilePage.Catalog)
        load(MobilePage.Catalog, force = true)
    }

    fun load(target: MobilePage, force: Boolean = false) {
        val previous = rows(target)
        if (jobs[target]?.isActive == true || (!force && previous.loaded && target !in stalePrivatePages)) return
        if (target == MobilePage.Search && submittedQuery.isBlank()) return
        rows[target] = previous.copy(loading = true, error = null)
        val filter = filters
        val search = submittedQuery
        jobs[target] = viewModelScope.launch {
            try {
                if (!previous.loaded) {
                    val cached = when (target) {
                        is MobilePage.Public -> services.repository.cached(LocalDate.now(), target.feed)?.entries
                        is MobilePage.Personal -> services.account.cachedPersonalList(target.feed, windowed = true)?.entries
                        MobilePage.Catalog -> services.repository.cachedCatalog(filter)?.entries
                        MobilePage.Continue -> services.account.session.value.user?.id?.let(services.smartContinue::cached)
                        MobilePage.Search -> null
                    }
                    if (cached != null) publish(target, cached, refreshing = true)
                }
                prepare()
                val entries = when (target) {
                    is MobilePage.Public -> services.repository.load(LocalDate.now(), target.feed).entries
                    is MobilePage.Personal -> services.account.personalList(target.feed, windowed = true).let {
                        saveNext(target, it.nextPage)
                        it.entries
                    }
                    MobilePage.Catalog -> services.repository.catalog(filter).entries
                    MobilePage.Continue -> services.smartContinue.load(foreground = page == MobilePage.Continue || homeContinueVisible()).let {
                        if (it.entries.isEmpty() && it.failure != null) throw checkNotNull(it.failure)
                        it.entries
                    }
                    MobilePage.Search -> services.repository.search(search)
                }
                ensureActive()
                publish(target, entries)
                stalePrivatePages.remove(target)
            } catch (cancelled: CancellationException) {
                if (kotlin.coroutines.coroutineContext[Job]?.isActive == true) {
                    rows[target] = rows(target).copy(loading = false, error = "Данные изменились. Обновите список.")
                }
                throw cancelled
            } catch (error: Exception) {
                rows[target] = rows(target).copy(loading = false, error = message(error))
            }
        }
    }

    fun more(target: MobilePage) {
        val current = rows(target)
        if (!current.hasMore || current.loading || jobs[target]?.isActive == true) return
        val window = windows[target]
        val next = (target as? MobilePage.Personal)?.let(nextPersonal::get)
        rows[target] = current.copy(loading = true, error = null)
        jobs[target] = viewModelScope.launch {
            try {
                if (window?.state?.value?.hasMore == true) {
                    window.advance(current.entries.lastIndex.coerceAtLeast(0))
                    ensureActive()
                    val updated = window.state.value
                    rows[target] = current.copy(entries = updated.entries, loading = false,
                        hasMore = updated.hasMore || next != null)
                } else if (target is MobilePage.Personal && next != null) {
                    prepare()
                    val fetched = services.account.personalList(target.feed, pageUrl = next)
                    saveNext(target, fetched.nextPage?.takeUnless { it == next })
                    rows[target] = current.copy(entries = (current.entries + fetched.entries).distinctBy { it.key },
                        loading = false, hasMore = target in nextPersonal)
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { rows[target] = current.copy(loading = false, error = message(error)) }
        }
    }

    private fun saveNext(page: MobilePage.Personal, next: String?) {
        if (next == null) nextPersonal.remove(page) else nextPersonal[page] = next
    }

    private fun publish(target: MobilePage, entries: List<SeriesEntry>, refreshing: Boolean = false) {
        windows.remove(target)?.close()
        val window = (entries as? ParsedSeriesEntries)?.window
        if (window != null) windows[target] = window
        rows[target] = MobileRows(entries, refreshing, loaded = true,
            hasMore = window?.state?.value?.hasMore == true || target in nextPersonal)
    }

    private fun discard(target: MobilePage) {
        jobs.remove(target)?.cancel()
        windows.remove(target)?.close()
        stalePrivatePages.remove(target)
        rows.remove(target)
        if (target is MobilePage.Personal) nextPersonal.remove(target)
    }

    private fun closeSeries() {
        detailsJob?.cancel()
        commentsJob?.cancel()
        series = null
    }

    fun openSeries(source: SeriesEntry) {
        val entry = services.repository.currentEntry(source)
        detailsJob?.cancel()
        commentsJob?.cancel()
        series = MobileSeriesState(entry)
        detailsJob = viewModelScope.launch {
            try {
                prepare()
                val details = services.repository.details(entry)
                val hint = entry.initialSelection
                val local = EntrySelectionResolver.validResume(services.playbackProgress.read(entry.id), details)
                val selected = EntrySelectionResolver.resolve(details, hint, local, services.appSettings.preferredTranslations.value)
                val position = hint.positionMillis
                val voice = selected.translationId
                val episode = selected.episodeId
                val resume = if (position != null && position >= 0 && voice != null && episode != null) {
                    ResumePoint(details.entry.id, voice, episode, position)
                } else local
                series = MobileSeriesState(details.entry, details, loading = false,
                    selectionHint = selected.failure?.let { "Озвучка или серия из списка недоступна. Выберите другую." },
                    translationId = voice, episodeId = episode, resume = resume)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { series = MobileSeriesState(entry, loading = false, error = message(error)) }
        }
    }

    fun season(option: SeasonOption) {
        val entry = series?.entry ?: return
        if (option.id == entry.id) return
        openSeries(entry.copy(id = option.id, url = option.url, season = option.number,
            initialSelection = EntrySelection(), accountMark = null, accountProgress = null))
    }

    fun translation(id: String) {
        val current = series ?: return
        val details = current.details ?: return
        val selected = EntrySelectionResolver.resolve(details, EntrySelection(translationId = id), null)
        series = current.copy(translationId = id, episodeId = selected.episodeId, selectionHint = null)
    }

    fun markEntry(episodeId: String? = null): SeriesEntry? {
        val current = series ?: return null
        val voice = current.translation
        val episode = voice?.episodes?.firstOrNull { it.id == (episodeId ?: current.episodeId) }
        return current.entry.copy(initialSelection = EntrySelection(episodeId = episode?.id, episodeLabel = episode?.label,
            translationId = voice?.id, translationLabel = voice?.label))
    }

    fun playback(episodeId: String? = null): PlaybackRequest? {
        val current = series ?: return null
        val details = current.details ?: return null
        if (details.playbackUnavailableReason != null) return null
        val translation = current.translation ?: return null
        val episodes = translation.episodes ?: return null
        val episode = episodes.firstOrNull { it.id == (episodeId ?: current.episodeId) } ?: return null
        val resume = current.resumeFor(episode.id)
        series = current.copy(episodeId = episode.id)
        return PlaybackRequest(details.entry.id, details.entry.url, translation.id, episode.id, episode.label,
            details.entry.title, episodes.toList(), resume?.positionMillis, details.entry.season, details.serialId)
    }

    fun refreshResume(seasonId: String?) {
        val current = series ?: return
        val details = current.details ?: return
        if (seasonId != null && seasonId != current.entry.id) {
            details.seasons.firstOrNull { it.id == seasonId }?.let(::season)
            return
        }
        viewModelScope.launch {
            val saved = services.playbackProgress.latest(listOf(current.entry.id)) ?: return@launch
            val latest = series?.takeIf { it.entry.id == current.entry.id } ?: return@launch
            val selected = saved.point.takeIf {
                it.translationId == latest.translationId &&
                    latest.translation?.episodes.orEmpty().any { episode -> episode.id == it.episodeId }
            }
            series = latest.copy(episodeId = selected?.episodeId ?: latest.episodeId,
                resume = saved.point.takeUnless { saved.completed })
        }
    }

    fun loadComments() {
        val current = series ?: return
        val page = current.commentPage ?: return
        if (current.commentsLoading || current.details == null) return
        series = current.copy(commentsLoading = true, commentsError = null)
        commentsJob = viewModelScope.launch {
            try {
                val result = services.comments.load(current.entry, page)
                val latest = series?.takeIf { it.entry.id == current.entry.id } ?: return@launch
                series = latest.copy(comments = (latest.comments + result.entries).distinctBy { it.id },
                    commentPage = result.next?.takeIf { it > page }, commentsLoading = false)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                val latest = series?.takeIf { it.entry.id == current.entry.id } ?: return@launch
                series = latest.copy(commentsLoading = false, commentsError = message(error))
            }
        }
    }

    private suspend fun prepare() = services.prepareNetwork(services.networkSettings.configuration.value)

    override fun onCleared() {
        windows.values.forEach(ListParsingWindow::close)
    }

    private fun message(error: Exception): String = when (error) {
        is SessionExpiredException -> "Сессия истекла. Войдите снова."
        is SiteHttpException -> "Сайт временно недоступен."
        is IOException -> "Не удалось подключиться к сайту."
        is MarkupChangedException -> "Не удалось прочитать данные сайта."
        else -> "Не удалось загрузить данные."
    }
}
