package ru.seasonvar.tv

import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.flow.map
import ru.seasonvar.tv.app.AppearancePalette
import ru.seasonvar.tv.app.SeasonvarServicesApplication
import ru.seasonvar.tv.data.PublicFeed
import ru.seasonvar.tv.diagnostics.StartupDiagnostics
import ru.seasonvar.tv.diagnostics.startupMark
import ru.seasonvar.tv.diagnostics.startupMeasure
import ru.seasonvar.tv.ui.settings.InterfaceSettings
import ru.seasonvar.tv.ui.settings.InterfaceTheme
import ru.seasonvar.tv.ui.theme.resolveInterfaceTheme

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

    override val appearance get() = interfaceSettings.interfaceTheme.map(::appearancePalette)

    override fun currentAppearance() = appearancePalette(interfaceSettings.interfaceTheme.value)

    override fun availableAppearances() = interfaceSettings.themes.entries.map(::appearancePalette)

    override fun setAppearance(id: String) {
        val selected = interfaceSettings.themes.entries.firstOrNull { it.storageId == id } ?: return
        interfaceSettings.setInterfaceTheme(selected)
    }

    private fun appearancePalette(theme: InterfaceTheme): AppearancePalette {
        val spec = resolveInterfaceTheme(this, theme)
        return AppearancePalette(theme.storageId, getString(theme.label), spec.pageBackground.toArgb(),
            spec.surface.toArgb(), spec.inactiveSurface.toArgb(), spec.dialogBackground.toArgb(), spec.primary.toArgb(),
            spec.onPrimary.toArgb(), spec.text.toArgb(), spec.secondaryText.toArgb())
    }
}
