package ru.seasonvar.mobile

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import ru.seasonvar.tv.app.SeasonvarServices
import ru.seasonvar.tv.data.*
import ru.seasonvar.tv.data.account.PersonalFeed
import ru.seasonvar.tv.data.images.PrefetchImage
import ru.seasonvar.tv.data.playback.PlaybackResult
import ru.seasonvar.tv.ui.account.HistoryClearViewModel
import ru.seasonvar.tv.ui.account.PersonalListViewModel
import ru.seasonvar.tv.ui.actor.ActorSeriesViewModel
import ru.seasonvar.tv.ui.catalog.*
import ru.seasonvar.tv.ui.details.SeriesDetailsViewModel
import ru.seasonvar.tv.ui.navigation.Section
import ru.seasonvar.tv.ui.reviews.ReviewsViewModel
import ru.seasonvar.tv.ui.search.SearchViewModel
import ru.seasonvar.tv.ui.smart.SmartContinueViewModel

internal class MobileBrowseModel(private val services: SeasonvarServices) : ViewModel() {
    private val children = ViewModelStore()
    private class ActorRoute(val parent: MobilePage?, val parentDetails: SeriesDetailsViewModel,
        val store: ViewModelStore, val list: ActorSeriesViewModel)

    private val actorRoutes = ArrayDeque<ActorRoute>()
    private val reviewStore = ViewModelStore()
    private fun <T : ViewModel> child(key: String, factory: ViewModelProvider.Factory, type: Class<T>,
        store: ViewModelStore = children): T = ViewModelProvider(store, factory)[key, type]

    private val owner = { services.account.session.value.user?.id }
    private val public = PublicFeed.entries.associateWith { feed ->
        child(feed.name, CatalogViewModel.Factory(services.repository, feed, services.listFilterPreferences,
            services.account, owner), CatalogViewModel::class.java)
    }
    private val personal = PersonalFeed.entries.associateWith { feed ->
        child("personal-${feed.name}", PersonalListViewModel.Factory(services.account, feed,
            services.listFilterPreferences), PersonalListViewModel::class.java)
    }
    val catalog = child("catalog", BrowseCatalogViewModel.Factory(services.repository,
        services.listFilterPreferences, services.account, owner), BrowseCatalogViewModel::class.java)
    val search = child("search", SearchViewModel.Factory(services.repository, services.searchHistory), SearchViewModel::class.java)
    private fun createDetails(store: ViewModelStore) = child("details",
        SeriesDetailsViewModel.Factory(services.repository, services.playbackProgress, services.account,
            { services.appSettings.preferredTranslations.value }, services.comments, ::prepare),
        SeriesDetailsViewModel::class.java, store)

    private val mainDetails = createDetails(children)
    var details by mutableStateOf(mainDetails)
        private set
    val actorDepth get() = actorRoutes.size
    private val smart = child("continue", SmartContinueViewModel.Factory(services.account, services.smartContinueCache,
        services.smartContinue), SmartContinueViewModel::class.java)
    val historyClear = child("history-clear", HistoryClearViewModel.Factory(services.account,
        { personal.getValue(PersonalFeed.HISTORY).invalidate() },
        { personal.getValue(PersonalFeed.HISTORY).historyCleared(); smart.historyCleared() }), HistoryClearViewModel::class.java)
    private val refresh = child("list-refresh", ListRefreshCoordinator.Factory(services.networkSettings.configuration.value,
        services::prepareNetwork, buildMap {
            public.forEach { (feed, model) -> put(Section.entries.first { it.publicFeed == feed },
                ListRefreshCoordinator.Target(model::cancelForNetworkChange, model::refreshIfStarted, model::activate)) }
            personal.forEach { (feed, model) -> put(Section.entries.first { it.personalFeed == feed },
                ListRefreshCoordinator.Target(model::cancelForNetworkChange, model::refreshIfStarted, model::activate)) }
            put(Section.CATALOG, ListRefreshCoordinator.Target(catalog::cancelForNetworkChange, catalog::refreshIfStarted))
            put(Section.SEARCH, ListRefreshCoordinator.Target(search::cancelForNetworkChange, search::networkChanged))
            put(Section.SMART_CONTINUE, ListRefreshCoordinator.Target(smart::cancelForNetworkChange, smart::refreshIfStarted, smart::preload))
        }, preloadOnStart = services.appSettings.listPrefetchEnabled.value), ListRefreshCoordinator::class.java)

    var tab by mutableStateOf(MobileTab.HOME)
        private set
    var page by mutableStateOf<MobilePage?>(null)
        private set
    var settings by mutableStateOf(false)
        private set
    var reviews by mutableStateOf<ReviewsViewModel?>(null)
        private set
    private var initialized = false

    init {
        viewModelScope.launch {
            services.account.session.map { it.version to (it.user != null) }.distinctUntilChanged().drop(1).collect { (_, signedIn) ->
                public.values.forEach(CatalogViewModel::sessionChanged)
                catalog.sessionChanged()
                search.sessionChanged()
                if (actorRoutes.isNotEmpty()) {
                    details.close()
                    actorRoutes.forEach { route -> route.parentDetails.close(); route.list.refresh(clear = true) }
                }
                if (!signedIn && (page is MobilePage.Personal || page == MobilePage.Continue)) {
                    details.close()
                    page = null
                }
            }
        }
        viewModelScope.launch {
            var applied = services.account.marksRevision.value
            services.account.marksRevision.collect { revision ->
                if (applied == revision) return@collect
                for (change in services.repository.cardMarkChangesSince(applied)) {
                    if (change.scope?.owner?.let { it != owner() } == true) continue
                    personal.forEach { (feed, model) -> model.markChanged(feed, change) }
                    val current = details.state.value
                    if (current.entry?.id == change.entry.id) details.applyCardMark(change)
                    smart.markChanged(change, services.repository.cardData.knownDetails(change.entry.id))
                }
                applied = revision
            }
        }
        viewModelScope.launch {
            services.account.historyRevision.drop(1).collect {
                personal.getValue(PersonalFeed.HISTORY).invalidate()
                smart.invalidate()
            }
        }
        viewModelScope.launch {
            services.appSettings.preferredTranslations.drop(1).collect { smart.invalidate() }
        }
        viewModelScope.launch {
            services.networkSettings.configuration.drop(1).collect {
                services.account.invalidateSharedReads()
                services.smartContinue.invalidateIfChanged()
                refresh.networkChanged(it)
                actorRoutes.lastOrNull()?.list?.refresh()
            }
        }
    }

    fun activate(signedIn: Boolean, busy: Boolean) {
        val hidden = services.appSettings.hiddenSections.value
        if (!initialized && !busy) {
            initialized = true
            services.appSettings.startPage.value?.availableAtStart(signedIn, hidden,
                services.appSettings.menuOrder.value)?.mobilePage()?.let {
                tab = if (it is MobilePage.Personal) MobileTab.PERSONAL else MobileTab.HOME
                openPage(it)
            }
        }
        val visible = visiblePage()
        val searchVisible = visible == MobilePage.Search
        if (searchVisible) search.activate() else search.deactivate()
        val smartVisible = signedIn && (visible == MobilePage.Continue ||
            visible == null && tab == MobileTab.HOME && details.state.value.entry == null && !settings &&
            Section.SMART_CONTINUE !in hidden)
        smart.setVisible(smartVisible)
        refresh.setVisible(visible?.section() ?: Section.SMART_CONTINUE.takeIf { smartVisible })
        if (!busy) {
            when (visible) {
                is MobilePage.Personal -> if (signedIn) personal.getValue(visible.feed).activate()
                is MobilePage.Public -> public.getValue(visible.feed).activate()
                MobilePage.Catalog -> catalog.activate()
                else -> Unit
            }
        }
        refresh.preloadMenuLists(busy, signedIn, hidden)
    }

    private fun visiblePage(): MobilePage? = when {
        settings || reviews != null || details.state.value.entry != null -> null
        page != null -> page
        tab == MobileTab.SEARCH -> MobilePage.Search
        tab == MobileTab.CATALOG -> MobilePage.Catalog
        else -> null
    }

    private fun MobilePage.section(): Section? = when (this) {
        is MobilePage.Public -> Section.entries.first { it.publicFeed == feed }
        is MobilePage.Personal -> Section.entries.first { it.personalFeed == feed }
        MobilePage.Catalog -> Section.CATALOG
        MobilePage.Search -> Section.SEARCH
        MobilePage.Continue -> Section.SMART_CONTINUE
        else -> null
    }

    fun resume() {
        services.accountMarks.retry()
        public.values.forEach(CatalogViewModel::refreshIfDateChanged)
        details.refreshResume()
        smart.invalidate()
    }

    fun selectTab(target: MobileTab) {
        if (tab == target && page == null) return
        clearReviews()
        actorRoutes.forEach { it.store.clear() }
        actorRoutes.clear()
        details = mainDetails
        details.close()
        settings = false
        page = null
        tab = target
    }

    fun openPage(target: MobilePage) { page = target }
    fun openSettings() { settings = true }
    fun openAbout() { page = MobilePage.About; settings = false }

    fun back(): Boolean {
        val parent = page as? MobilePage.Actor
        when {
            reviews != null -> clearReviews()
            settings -> settings = false
            details.state.value.entry != null -> details.close()
            parent != null -> {
                val route = actorRoutes.removeLast()
                route.store.clear()
                details = route.parentDetails
                page = route.parent
            }
            page == MobilePage.About -> { page = null; settings = true }
            page != null -> page = null
            tab != MobileTab.HOME -> selectTab(MobileTab.HOME)
            else -> return false
        }
        return true
    }

    fun rows(page: MobilePage): StateFlow<CatalogUiState> = when (page) {
        is MobilePage.Public -> public.getValue(page.feed).state
        is MobilePage.Personal -> personal.getValue(page.feed).state
        is MobilePage.Actor -> actorRoutes.last().list.state
        MobilePage.Continue -> smart.state
        else -> error("Use the catalog or search state directly")
    }

    fun filters(page: MobilePage) = when (page) {
        is MobilePage.Public -> public.getValue(page.feed).filters
        is MobilePage.Personal -> personal.getValue(page.feed).filters
        else -> null
    }

    fun reload(page: MobilePage) {
        when (page) {
            is MobilePage.Public -> public.getValue(page.feed).refresh()
            is MobilePage.Personal -> personal.getValue(page.feed).retryOrRefresh()
            is MobilePage.Actor -> actorRoutes.last().list.refresh()
            MobilePage.Continue -> smart.refresh()
            MobilePage.Catalog -> catalog.refresh()
            MobilePage.Search -> search.submit()
            MobilePage.About -> Unit
        }
    }

    fun more(page: MobilePage, retry: Boolean = false) {
        if (page is MobilePage.Personal) personal.getValue(page.feed).loadMore(retry)
    }

    val listResourcePermits get() = services.listResourcePermits
    suspend fun prepareDescription(entry: SeriesEntry) { services.repository.description(entry) }
    suspend fun preparePoster(image: PrefetchImage) = services.preparePoster(image)
    fun cardMark(id: String) = services.repository.cardMark(id)
    fun cardMarks(id: String) = services.repository.observeCardMark(id)

    fun openSeries(entry: SeriesEntry) = details.open(entry)
    fun season(option: SeasonOption) = details.selectSeason(option.id)
    fun translation(id: String) = details.selectTranslation(id)
    fun markEntry(episodeId: String? = null): SeriesEntry? {
        val current = details.state.value
        val voice = current.translation
        val episode = current.episodes?.firstOrNull { it.id == (episodeId ?: current.episodeId) }
        return current.entry?.copy(initialSelection = EntrySelection(episodeId = episode?.id, episodeLabel = episode?.label,
            translationId = voice?.id, translationLabel = voice?.label))
    }

    fun playback(episodeId: String?): ru.seasonvar.tv.data.playback.PlaybackRequest? {
        if (episodeId == null) return details.playbackRequest()
        details.selectEpisode(episodeId)
        return details.playbackRequest(episodeId)
    }

    fun onPlaybackFinished(result: PlaybackResult?) {
        if (result != null) details.onPlaybackFinished(result.seasonId, result.translationId, result.episodeId)
        details.refreshResume()
    }

    fun openActor(name: String, url: String) {
        if (details.state.value.entry == null) return
        val store = ViewModelStore()
        val actor = child("actor", ActorSeriesViewModel.Factory(services.repository, url, ::prepare),
            ActorSeriesViewModel::class.java, store)
        actorRoutes.addLast(ActorRoute(page, details, store, actor))
        page = MobilePage.Actor(name, url)
        details = createDetails(store)
        actor.refresh()
    }

    fun openReviews() {
        val entry = details.state.value.entry ?: return
        reviews = child("reviews", ReviewsViewModel.Factory(services.reviews, entry), ReviewsViewModel::class.java, reviewStore)
            .also { it.refresh() }
    }

    private fun clearReviews() {
        reviews = null
        reviewStore.clear()
    }

    private suspend fun prepare() = services.prepareNetwork(services.networkSettings.configuration.value)
    override fun onCleared() {
        reviewStore.clear()
        actorRoutes.forEach { it.store.clear() }
        children.clear()
    }
}

internal fun LoadFailure.message(): String = when (this) {
    LoadFailure.NETWORK -> "Не удалось подключиться к Seasonvar."
    LoadFailure.HTTP -> "Сайт вернул ошибку."
    LoadFailure.MARKUP -> "Не удалось прочитать данные Seasonvar."
}
