package ru.seasonvar.tv

import ru.seasonvar.tv.app.SeasonvarServicesApplication
import ru.seasonvar.tv.data.PublicFeed
import ru.seasonvar.tv.data.images.SeriesImageCopies
import ru.seasonvar.tv.diagnostics.StartupDiagnostics
import ru.seasonvar.tv.diagnostics.startupMark
import ru.seasonvar.tv.diagnostics.startupMeasure
import ru.seasonvar.tv.ui.settings.InterfaceSettings

abstract class SeasonvarApplication : SeasonvarServicesApplication(), SeriesImageCopies {
    internal val interfaceSettings by lazy { InterfaceSettings(this) }
    internal val posterBackdrops by lazy { ru.seasonvar.tv.data.images.PosterBackdropCache() }
    val supportsHomeChannels by lazy {
        ru.seasonvar.tv.app.InterfaceModeSettings.deviceMode(this) == ru.seasonvar.tv.app.InterfaceMode.TELEVISION &&
            packageManager.resolveContentProvider(android.media.tv.TvContract.AUTHORITY, 0) != null
    }
    val homeChannels by lazy { ru.seasonvar.tv.data.home.HomeChannels(this, applicationScope) }

    override fun publishedPosters(seasonIds: Set<String>): Set<String> =
        if (supportsHomeChannels) homeChannels.publishedPosters(seasonIds) else emptySet()

    override suspend fun invalidateImageCopies(urls: Set<String>) {
        posterBackdrops.invalidate(urls)
        if (supportsHomeChannels) homeChannels.invalidatePosters(urls)
    }

    override val publicFeedObserver: ((PublicFeed) -> Unit)? get() = if (BuildConfig.BUILD_TYPE == "profile") {
        { feed -> StartupDiagnostics.request(feed.name) }
    } else null

    override fun onCreate() {
        startupMark("application_on_create")
        super.onCreate()
    }

    override fun startPac() = startupMeasure("application_pac_start") { super.startPac() }

    protected fun startTvFeatures() {
        startupMeasure("application_channels_start") {
            if (supportsHomeChannels) homeChannels.start()
            else getSystemService(android.app.job.JobScheduler::class.java).cancel(ru.seasonvar.tv.data.home.HomeChannels.JOB_ID)
        }
        startupMark("application_created")
    }
}
