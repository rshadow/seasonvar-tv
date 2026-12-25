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
import ru.seasonvar.tv.data.images.PrefetchImage
import ru.seasonvar.tv.data.playback.PlaybackResult
import ru.seasonvar.tv.ui.account.entryForMark
import ru.seasonvar.tv.ui.actor.ActorSeriesViewModel
import ru.seasonvar.tv.ui.catalog.*
import ru.seasonvar.tv.ui.details.SeriesDetailsViewModel
import ru.seasonvar.tv.ui.navigation.Section
import ru.seasonvar.tv.ui.reviews.ReviewsViewModel

internal class MobileBrowseModel(private val services: SeasonvarServices) : ViewModel() {
    private val children = ViewModelStore()
    private class ActorRoute(val parent: MobilePage?, val parentDetails: SeriesDetailsViewModel,
        val store: ViewModelStore, val list: ActorSeriesViewModel)

    private val actorRoutes = ArrayDeque<ActorRoute>()
    private val reviewStore = ViewModelStore()
    private fun <T : ViewModel> child(key: String, factory: ViewModelProvider.Factory, type: Class<T>,
        store: ViewModelStore = children): T = ViewModelProvider(store, factory)[key, type]

    private val browsing = child("browse", BrowseModels.Factory(services), BrowseModels::class.java)
    val catalog get() = browsing.catalog
    val search get() = browsing.search
    val searchScroll = SearchResultsScroll()
    val historyClear get() = browsing.historyClear
    var details by mutableStateOf(browsing.details)
        private set
    val actorDepth get() = actorRoutes.size

    var tab by mutableStateOf(MobileTab.HOME)
        private set
    var page by mutableStateOf<MobilePage?>(null)
        private set
    enum class SettingsPage { ROOT, ACCOUNT }
    var settingsPage by mutableStateOf<SettingsPage?>(null)
        private set
    val settings get() = settingsPage != null
    var reviews by mutableStateOf<ReviewsViewModel?>(null)
        private set
    private var initialized = false

    init {
        viewModelScope.launch {
            services.account.session.map { it.version to (it.user != null) }.distinctUntilChanged().drop(1).collect { (_, signedIn) ->
                if (actorRoutes.isNotEmpty()) {
                    details.close()
                    actorRoutes.forEach { route -> route.parentDetails.close(); route.list.refresh(clear = true) }
                }
                if (!signedIn && page?.requiresAccount == true) {
                    details.close()
                    page = null
                }
            }
        }
        viewModelScope.launch {
            services.networkSettings.configuration.drop(1).collect {
                actorRoutes.lastOrNull()?.list?.refresh()
            }
        }
    }

    fun activate(access: MobileAccountAccess, busy: Boolean) {
        val hidden = services.appSettings.hiddenSections.value
        val signedIn = access.signedIn
        if (!access.canBrowse && page?.requiresAccount == true && !busy) page = null
        if (!initialized && !busy) {
            initialized = true
            services.appSettings.startPage.value?.availableAtStart(access.canBrowse, hidden,
                services.appSettings.menuOrder.value)?.mobilePage()?.let {
                tab = if (it is MobilePage.Personal) MobileTab.PERSONAL else MobileTab.HOME
                openPage(it)
            }
        }
        val visible = visiblePage()
        val searchSelected = !settings && (page == MobilePage.Search ||
            tab == MobileTab.SEARCH && (page == null || page is MobilePage.Actor))
        search.setSectionSelected(searchSelected)
        val smartVisible = signedIn && (visible == MobilePage.Continue ||
            visible == null && tab == MobileTab.HOME && details.state.value.entry == null && !settings &&
            Section.SMART_CONTINUE !in hidden)
        browsing.continueWatching.setVisible(smartVisible)
        browsing.setVisible(visible?.section()?.takeIf { signedIn || !it.requiresAccount }
            ?: Section.SMART_CONTINUE.takeIf { smartVisible })
        if (!busy) {
            when (visible) {
                is MobilePage.Personal -> if (signedIn) browsing.personalLists.getValue(visible.feed).activate()
                is MobilePage.Public -> browsing.publicLists.getValue(visible.feed).activate()
                MobilePage.Catalog -> catalog.activate()
                else -> Unit
            }
        }
        browsing.preload(busy, signedIn, hidden)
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

    suspend fun cachedPage(owner: String, page: MobilePage): List<SeriesEntry>? {
        require(page.requiresAccount)
        return cachedPersonalSection(services, owner, checkNotNull(page.section()))
    }

    fun resume() = browsing.resume()

    fun selectTab(target: MobileTab) {
        initialized = true
        if (tab == target && page == null) return
        clearReviews()
        actorRoutes.forEach { it.store.clear() }
        actorRoutes.clear()
        details = browsing.details
        browsing.setDetailsModel(details)
        details.close()
        settingsPage = null
        page = null
        tab = target
    }

    fun openPage(target: MobilePage) { initialized = true; page = target }
    fun openSettings() { initialized = true; settingsPage = SettingsPage.ROOT }
    fun openAccountSettings() { settingsPage = SettingsPage.ACCOUNT }
    fun openAbout() { page = MobilePage.About; settingsPage = null }

    fun back(): Boolean {
        val parent = page as? MobilePage.Actor
        when {
            reviews != null -> clearReviews()
            settingsPage == SettingsPage.ACCOUNT -> openSettings()
            settings -> settingsPage = null
            details.state.value.entry != null -> details.close()
            parent != null -> {
                val route = actorRoutes.removeLast()
                route.store.clear()
                details = route.parentDetails
                browsing.setDetailsModel(details)
                page = route.parent
            }
            page == MobilePage.About -> { page = null; settingsPage = SettingsPage.ROOT }
            page != null -> page = null
            tab != MobileTab.HOME -> selectTab(MobileTab.HOME)
            else -> return false
        }
        return true
    }

    fun rows(page: MobilePage): StateFlow<CatalogUiState> = when (page) {
        is MobilePage.Public -> browsing.publicLists.getValue(page.feed).state
        is MobilePage.Personal -> browsing.personalLists.getValue(page.feed).state
        is MobilePage.Actor -> actorRoutes.last().list.state
        MobilePage.Continue -> browsing.continueWatching.state
        else -> error("Use the catalog or search state directly")
    }

    fun filters(page: MobilePage) = when (page) {
        is MobilePage.Public -> browsing.publicLists.getValue(page.feed).filters
        is MobilePage.Personal -> browsing.personalLists.getValue(page.feed).filters
        else -> null
    }

    fun reload(page: MobilePage) {
        when (page) {
            is MobilePage.Public -> browsing.publicLists.getValue(page.feed).refresh()
            is MobilePage.Personal -> browsing.personalLists.getValue(page.feed).retryOrRefresh()
            is MobilePage.Actor -> actorRoutes.last().list.refresh()
            MobilePage.Continue -> browsing.continueWatching.refresh()
            MobilePage.Catalog -> catalog.refresh()
            MobilePage.Search -> search.submit()
            MobilePage.About -> Unit
        }
    }

    fun more(page: MobilePage, retry: Boolean = false) {
        if (page is MobilePage.Personal) browsing.personalLists.getValue(page.feed).loadMore(retry)
    }

    val listResourcePermits get() = services.listResourcePermits
    suspend fun prepareDescription(entry: SeriesEntry) { services.repository.description(entry) }
    suspend fun preparePoster(image: PrefetchImage) = services.preparePoster(image)
    fun cardMark(id: String) = services.repository.cardMark(id)
    fun cardMarks(id: String) = services.repository.observeCardMark(id)

    fun openSeries(entry: SeriesEntry) {
        if (visiblePage() == MobilePage.Search) search.rememberCurrentQuery()
        details.open(entry)
    }
    fun season(option: SeasonOption) = details.selectSeason(option.id)
    fun translation(id: String) = details.selectTranslation(id)
    fun markEntry(episodeId: String? = null): SeriesEntry? {
        val state = details.state.value
        return state.entryForMark(episodeId ?: state.episodeId)
    }

    fun playback(episodeId: String?): ru.seasonvar.tv.data.playback.PlaybackRequest? {
        if (episodeId == null) return details.playbackRequest()
        details.selectEpisode(episodeId)
        return details.playbackRequest(episodeId)
    }

    fun onPlaybackFinished(result: PlaybackResult?) {
        if (result != null) details.onPlaybackFinished(result.seasonId, result.translationId, result.episodeId, result.episodes)
        details.refreshResume()
    }

    fun openActor(name: String, url: String) {
        if (details.state.value.entry == null) return
        val store = ViewModelStore()
        val actor = child("actor", ActorSeriesViewModel.Factory(services.repository, url, ::prepare),
            ActorSeriesViewModel::class.java, store)
        actorRoutes.addLast(ActorRoute(page, details, store, actor))
        page = MobilePage.Actor(name, url)
        details = child("details", BrowseModels.detailsFactory(services), SeriesDetailsViewModel::class.java, store)
        browsing.setDetailsModel(details)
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
