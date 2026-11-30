package ru.seasonvar.tv

import ru.seasonvar.tv.app.SeasonvarServicesApplication
import ru.seasonvar.tv.data.PublicFeed
import ru.seasonvar.tv.diagnostics.StartupDiagnostics
import ru.seasonvar.tv.diagnostics.startupMark
import ru.seasonvar.tv.diagnostics.startupMeasure
import ru.seasonvar.tv.ui.settings.InterfaceSettings

abstract class SeasonvarApplication : SeasonvarServicesApplication() {
    internal val interfaceSettings by lazy { InterfaceSettings(this) }
    internal val posterBackdrops by lazy { ru.seasonvar.tv.data.images.PosterBackdropCache() }
    val homeChannels by lazy { ru.seasonvar.tv.data.home.HomeChannels(this, applicationScope) }

    override val publicFeedObserver: ((PublicFeed) -> Unit)? get() = if (BuildConfig.BUILD_TYPE == "profile") {
        { feed -> StartupDiagnostics.request(feed.name) }
    } else null

    override fun onCreate() {
        startupMark("application_on_create")
        super.onCreate()
    }

    override fun startPac() = startupMeasure("application_pac_start") { super.startPac() }

    protected fun startTvFeatures() {
        startupMeasure("application_channels_start") { homeChannels.start() }
        startupMark("application_created")
    }
}
