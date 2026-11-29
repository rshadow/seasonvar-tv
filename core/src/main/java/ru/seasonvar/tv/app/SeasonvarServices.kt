package ru.seasonvar.tv.app

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Semaphore
import ru.seasonvar.tv.data.images.PrefetchImage
import ru.seasonvar.tv.data.CatalogRepository
import ru.seasonvar.tv.data.SearchHistory
import ru.seasonvar.tv.data.SiteClient
import ru.seasonvar.tv.data.account.AccountRepository
import ru.seasonvar.tv.data.comments.CommentsRepository
import ru.seasonvar.tv.data.network.NetworkConfiguration
import ru.seasonvar.tv.data.network.NetworkSettings
import ru.seasonvar.tv.data.playback.AccountMarkWriter
import ru.seasonvar.tv.data.playback.PlaybackHistoryWriter
import ru.seasonvar.tv.data.playback.PlaybackProgress
import ru.seasonvar.tv.data.playback.VideoRepository
import ru.seasonvar.tv.data.smart.SharedSmartContinueSource

/** Access to the same session and repositories from either interface. */
interface SeasonvarServices {
    val repository: CatalogRepository
    val listResourcePermits: Semaphore
    suspend fun preparePoster(image: PrefetchImage)
    val account: AccountRepository
    val listFilterPreferences: ru.seasonvar.tv.ui.filters.ListFilterPreferences
    val reviews: ru.seasonvar.tv.data.reviews.ReviewsRepository
    val updates: ru.seasonvar.tv.data.update.UpdateRepository
    val updateInstaller: ru.seasonvar.tv.data.update.UpdateInstaller
    val smartContinueCache: ru.seasonvar.tv.data.smart.PreferencesSmartContinueCache
    val comments: CommentsRepository
    val searchHistory: SearchHistory
    val networkSettings: NetworkSettings
    val siteClient: SiteClient
    val videos: VideoRepository
    val playbackProgress: PlaybackProgress
    val playbackHistory: PlaybackHistoryWriter
    val accountMarks: AccountMarkWriter
    val smartContinue: SharedSmartContinueSource
    val appearance: Flow<AppearancePalette>
    fun currentAppearance(): AppearancePalette
    fun availableAppearances(): List<AppearancePalette>
    fun setAppearance(id: String)
    val appSettings: AppSettings
    val pac: ru.seasonvar.tv.data.network.pac.PacCoordinator
    val translationCatalog: ru.seasonvar.tv.data.TranslationCatalogRepository
    val nextSeasons: ru.seasonvar.tv.data.playback.NextSeasonResolver
    suspend fun selectProxy(proxy: ru.seasonvar.tv.data.network.ProxyConfiguration)
    suspend fun prepareNetwork(configuration: NetworkConfiguration)
}

/** Visual values shared across surfaces, adapted to each interface's layout. */
data class AppearancePalette(val id: String, val label: String, val background: Int, val surface: Int,
    val inactiveSurface: Int, val panel: Int, val primary: Int, val onPrimary: Int, val text: Int, val secondaryText: Int)
