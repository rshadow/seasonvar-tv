package ru.seasonvar.tv.app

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
import ru.seasonvar.tv.data.playback.PlaybackSpeedPreferences
import ru.seasonvar.tv.data.playback.VideoRepository
import ru.seasonvar.tv.data.smart.SharedSmartContinueSource

/** Access to the same session and repositories from either interface. */
interface SeasonvarServices {
    val repository: CatalogRepository
    val account: AccountRepository
    val comments: CommentsRepository
    val searchHistory: SearchHistory
    val networkSettings: NetworkSettings
    val siteClient: SiteClient
    val videos: VideoRepository
    val playbackProgress: PlaybackProgress
    val playbackHistory: PlaybackHistoryWriter
    val accountMarks: AccountMarkWriter
    val smartContinue: SharedSmartContinueSource
    val playbackSpeeds: PlaybackSpeedPreferences
    fun autoNextEnabled(): Boolean
    fun preferredTranslations(): List<String>
    suspend fun prepareNetwork(configuration: NetworkConfiguration)
}
