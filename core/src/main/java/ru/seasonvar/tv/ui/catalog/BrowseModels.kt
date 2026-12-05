package ru.seasonvar.tv.ui.catalog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import ru.seasonvar.tv.app.SeasonvarServices
import ru.seasonvar.tv.data.PublicFeed
import ru.seasonvar.tv.data.account.PersonalFeed
import ru.seasonvar.tv.data.playback.markOwner
import ru.seasonvar.tv.ui.account.HistoryClearViewModel
import ru.seasonvar.tv.ui.account.PersonalListViewModel
import ru.seasonvar.tv.ui.details.SeriesDetailsViewModel
import ru.seasonvar.tv.ui.navigation.Section
import ru.seasonvar.tv.ui.search.SearchViewModel
import ru.seasonvar.tv.ui.smart.SmartContinueViewModel

/** Models shared by the TV and mobile browsing surfaces. Each surface provides its visible section. */
class BrowseModels(private val services: SeasonvarServices) : ViewModel() {
    private val store = ViewModelStore()
    private fun <T : ViewModel> model(key: String, factory: ViewModelProvider.Factory, type: Class<T>): T =
        ViewModelProvider(store, factory)[key, type]

    private val owner = { markOwner(services.account.session.value.user) }
    val publicLists = PublicFeed.entries.associateWith { feed ->
        model("public-${feed.name}", CatalogViewModel.Factory(services.repository, feed, services.listFilterPreferences,
            services.account, owner), CatalogViewModel::class.java)
    }
    val personalLists = PersonalFeed.entries.associateWith { feed ->
        model("personal-${feed.name}", PersonalListViewModel.Factory(services.account, feed, services.listFilterPreferences),
            PersonalListViewModel::class.java)
    }
    val catalog = model("catalog", BrowseCatalogViewModel.Factory(services.repository,
        services.listFilterPreferences, services.account, owner), BrowseCatalogViewModel::class.java)
    val search = model("search", SearchViewModel.Factory(services.repository, services.searchHistory), SearchViewModel::class.java)
    val continueWatching = model("continue", SmartContinueViewModel.Factory(services.account, services.smartContinueCache,
        services.smartContinue), SmartContinueViewModel::class.java)
    val details = model("details", detailsFactory(services), SeriesDetailsViewModel::class.java)

    private val history = personalLists.getValue(PersonalFeed.HISTORY)
    private var historyRevision = services.account.historyRevision.value
    private var activeDetails = details
    var onHistoryCleared: (() -> Unit)? = null
    val historyClear = model("history-clear", HistoryClearViewModel.Factory(services.account,
        onStarted = history::invalidate, onCleared = {
            historyRevision = services.account.historyRevision.value
            history.historyCleared()
            continueWatching.historyCleared()
            onHistoryCleared?.invoke()
        }), HistoryClearViewModel::class.java)

    private val refresh = ListRefreshCoordinator(viewModelScope, services.networkSettings.configuration.value,
        services::prepareNetwork, buildMap {
            for (section in Section.entries) {
                section.publicFeed?.let { feed ->
                    val list = publicLists.getValue(feed)
                    put(section, ListRefreshCoordinator.Target(list::cancelForNetworkChange, list::refreshIfStarted, list::activate))
                }
                section.personalFeed?.let { feed ->
                    val list = personalLists.getValue(feed)
                    put(section, ListRefreshCoordinator.Target(list::cancelForNetworkChange, list::refreshIfStarted, list::activate))
                }
            }
            put(Section.CATALOG, ListRefreshCoordinator.Target(catalog::cancelForNetworkChange, catalog::refreshIfStarted))
            put(Section.SEARCH, ListRefreshCoordinator.Target(search::cancelForNetworkChange, search::networkChanged))
            put(Section.SMART_CONTINUE, ListRefreshCoordinator.Target(continueWatching::cancelForNetworkChange,
                continueWatching::refreshIfStarted, continueWatching::preload))
        }, services.appSettings.listPrefetchEnabled.value)

    init {
        viewModelScope.launch {
            services.account.session.map { it.version }.distinctUntilChanged().drop(1).collect {
                publicLists.values.forEach(CatalogViewModel::sessionChanged)
                catalog.sessionChanged()
                search.sessionChanged()
            }
        }
        viewModelScope.launch {
            var applied = services.account.marksRevision.value
            services.account.marksRevision.collect { revision ->
                if (applied != revision) {
                    for (change in services.repository.cardMarkChangesSince(applied)) {
                        if (!change.matchesAccount(services.account.session.value.user)) continue
                        personalLists.forEach { (feed, list) -> list.markChanged(feed, change) }
                        activeDetails.applyCardMark(change)
                        continueWatching.markChanged(change, services.repository.cardData.knownDetails(change.entry.id))
                    }
                    applied = revision
                }
            }
        }
        viewModelScope.launch { services.account.historyRevision.collect(::refreshHistory) }
        viewModelScope.launch {
            services.appSettings.preferredTranslations.drop(1).collect { continueWatching.invalidate() }
        }
        viewModelScope.launch {
            services.networkSettings.configuration.drop(1).collect {
                services.account.invalidateSharedReads()
                services.smartContinue.invalidateIfChanged()
                refresh.networkChanged(it)
            }
        }
    }

    fun setVisible(section: Section?) {
        refresh.setVisible(section)
        if (section == Section.HISTORY && services.account.session.value.user != null) history.activate()
    }
    fun preload(accountBusy: Boolean, signedIn: Boolean, hidden: Set<Section>) =
        refresh.preloadMenuLists(accountBusy, signedIn, hidden)

    fun setDetailsModel(model: SeriesDetailsViewModel) { activeDetails = model }

    fun resume() {
        refreshHistory(services.account.historyRevision.value)
        continueWatching.invalidate()
        publicLists.values.forEach(CatalogViewModel::refreshIfDateChanged)
        activeDetails.refreshResume()
        services.accountMarks.retry()
    }

    private fun refreshHistory(revision: Long) {
        if (historyRevision == revision) return
        historyRevision = revision
        history.invalidate()
        if (refresh.visible == Section.HISTORY) history.activate()
        continueWatching.invalidate()
    }

    override fun onCleared() { store.clear() }

    companion object {
        fun detailsFactory(services: SeasonvarServices) = SeriesDetailsViewModel.Factory(
            services.repository, services.playbackProgress, services.account,
            { services.appSettings.preferredTranslations.value }, services.comments,
            { services.prepareNetwork(services.networkSettings.configuration.value) },
        )
    }

    class Factory(private val services: SeasonvarServices) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(BrowseModels::class.java))
            @Suppress("UNCHECKED_CAST")
            return BrowseModels(services) as T
        }
    }
}
