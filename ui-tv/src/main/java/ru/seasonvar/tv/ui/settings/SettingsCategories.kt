package ru.seasonvar.tv.ui.settings

import ru.seasonvar.core.R as SharedR
import androidx.compose.foundation.layout.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import ru.seasonvar.tv.R
import ru.seasonvar.tv.app.InterfaceMode
import ru.seasonvar.tv.app.InterfaceModeSettings
import ru.seasonvar.tv.data.network.DnsProvider
import ru.seasonvar.tv.data.network.ProxyConfiguration
import ru.seasonvar.tv.ui.navigation.MenuOrder
import ru.seasonvar.tv.ui.navigation.Section
import ru.seasonvar.tv.data.playback.PlaybackSpeed
import ru.seasonvar.tv.ui.player.playbackSpeedLabel
import ru.seasonvar.tv.ui.player.PlayerClockPosition
import ru.seasonvar.tv.ui.sectionTitle
import ru.seasonvar.tv.ui.theme.SeasonvarTheme

@Composable
internal fun ApplicationSettingsSection(startPage: Section, onStartPageChange: (Section) -> Unit,
    hiddenSections: Set<Section>, onSectionVisibilityChange: (Section, Boolean) -> Unit,
    menuOrder: MenuOrder, onMenuOrderChange: (MenuOrder) -> Unit, signedIn: Boolean,
    translationSettingsModel: TranslationSettingsViewModel?, showActors: Boolean, onShowActorsChange: (Boolean) -> Unit,
    showComments: Boolean, onShowCommentsChange: (Boolean) -> Unit,
    interfaceTheme: InterfaceTheme, onInterfaceThemeChange: (InterfaceTheme) -> Unit,
    fontSize: InterfaceFontSize, onFontSizeChange: (InterfaceFontSize) -> Unit,
    focus: SettingsFocus, onBack: () -> Unit, onCloseDialog: () -> Unit, onInteraction: () -> Unit) {
    val d = SeasonvarTheme.dimensions
    SettingsGroupTitle(SharedR.string.application_settings_title)
    SettingsChoice(SharedR.string.start_page_title, SharedR.string.start_page_description, SharedR.string.start_page_dialog_title,
        Section.startPages(signedIn, hiddenSections, menuOrder), startPage.availableAtStart(signedIn, hiddenSections, menuOrder), ::sectionTitle, onStartPageChange,
        focus.start, focus.menu, FocusRequester.Cancel, focus.visibility, onBack, onCloseDialog, onInteraction)
    Spacer(Modifier.height(d.spacingMedium))
    MenuVisibilitySetting(hiddenSections, onSectionVisibilityChange, menuOrder, onMenuOrderChange,
        focus.visibility, focus.menu, focus.start, focus.translations, onBack, onCloseDialog, onInteraction)
    Spacer(Modifier.height(d.spacingMedium))
    PreferredTranslationsSetting(translationSettingsModel, focus.translations,
        focus.menu, focus.visibility, focus.actors, onBack, onCloseDialog, onInteraction)
    Spacer(Modifier.height(d.spacingMedium))
    SettingsToggle(SharedR.string.show_actors_title, SharedR.string.show_actors_description, showActors,
        { onInteraction(); onShowActorsChange(it) }, focus.actors, focus.menu, focus.translations, focus.comments)
    Spacer(Modifier.height(d.spacingMedium))
    SettingsToggle(SharedR.string.comments_setting_title, SharedR.string.comments_setting_description, showComments,
        { onInteraction(); onShowCommentsChange(it) }, focus.comments, focus.menu, focus.actors, focus.appearance)
    Spacer(Modifier.height(d.spacingMedium))
    InterfaceThemeSetting(interfaceTheme, onInterfaceThemeChange,
        focus.appearance, focus.menu, focus.comments, focus.fontSize, onBack, onCloseDialog, onInteraction)
    Spacer(Modifier.height(d.spacingMedium))
    SettingsChoice(SharedR.string.font_size_title, SharedR.string.font_size_description,
        options = InterfaceFontSize.entries, selected = fontSize, label = { if (it == InterfaceFontSize.LARGE) SharedR.string.font_size_large else SharedR.string.font_size_normal },
        onChange = onFontSizeChange, focus = focus.fontSize, menu = focus.menu,
        previous = focus.appearance, next = focus.interfaceMode, onBack = onBack, onClose = onCloseDialog, onInteraction = onInteraction)
    Spacer(Modifier.height(d.spacingMedium))
    val context = LocalContext.current
    var mode by remember { mutableStateOf(InterfaceModeSettings.read(context)) }
    SettingsChoice(SharedR.string.interface_mode_title, SharedR.string.interface_mode_description,
        options = InterfaceMode.entries, selected = mode, label = { value -> when (value) {
            InterfaceMode.AUTOMATIC -> SharedR.string.interface_mode_automatic
            InterfaceMode.TELEVISION -> SharedR.string.interface_mode_television
            InterfaceMode.MOBILE -> SharedR.string.interface_mode_mobile
        } },
        onChange = { mode = it; InterfaceModeSettings.change(context, it) },
        focus = focus.interfaceMode, menu = focus.menu, previous = focus.fontSize, next = focus.playbackApp,
        onBack = onBack, onClose = onCloseDialog, onInteraction = onInteraction)
}

@Composable
internal fun PlayerSettingsSection(autoNextEnabled: Boolean, onAutoNextChange: (Boolean) -> Unit,
    autoNextSeasonEnabled: Boolean, onAutoNextSeasonChange: (Boolean) -> Unit,
    playerClockPosition: PlayerClockPosition, onPlayerClockPositionChange: (PlayerClockPosition) -> Unit,
    playbackSpeed: PlaybackSpeed, onPlaybackSpeedChange: (PlaybackSpeed) -> Unit,
    showPlayerControls: Boolean, onShowPlayerControlsChange: (Boolean) -> Unit,
    focus: SettingsFocus, onBack: () -> Unit, onCloseDialog: () -> Unit, onInteraction: () -> Unit) {
    val d = SeasonvarTheme.dimensions
    SettingsGroupTitle(SharedR.string.player_settings_title)
    val context = LocalContext.current
    val settings = (context.applicationContext as ru.seasonvar.tv.app.SeasonvarServices).appSettings
    val selected by settings.externalPlayer.collectAsStateWithLifecycle()
    val players = remember(context, selected) { ru.seasonvar.tv.data.playback.playerOptions(context, selected) }
    SettingsChoice(SharedR.string.playback_app, SharedR.string.playback_app_hint, options = players,
        selected = players.first { it.component == selected }, label = { SharedR.string.builtin_player },
        textLabel = { it.label }, onChange = { settings.setExternalPlayer(it.component) }, focus = focus.playbackApp,
        menu = focus.menu, previous = focus.interfaceMode, next = focus.autoNext, onBack = onBack,
        onClose = onCloseDialog, onInteraction = onInteraction)
    Spacer(Modifier.height(d.spacingMedium))
    SettingsToggle(SharedR.string.auto_next_setting_title, SharedR.string.auto_next_setting_description, autoNextEnabled,
        { onInteraction(); onAutoNextChange(it) }, focus.autoNext, focus.menu, focus.playbackApp, focus.autoSeason)
    Spacer(Modifier.height(d.spacingMedium))
    SettingsToggle(SharedR.string.auto_next_season_setting_title, SharedR.string.auto_next_season_setting_description, autoNextSeasonEnabled,
        { onInteraction(); onAutoNextSeasonChange(it) }, focus.autoSeason, focus.menu, focus.autoNext, focus.clock)
    Spacer(Modifier.height(d.spacingMedium))
    SettingsChoice(SharedR.string.player_clock_title, SharedR.string.player_clock_description,
        options = PlayerClockPosition.entries, selected = playerClockPosition, label = ::playerClockLabel, onChange = onPlayerClockPositionChange,
        focus = focus.clock, menu = focus.menu, previous = focus.autoSeason, next = focus.speed,
        onBack = onBack, onClose = onCloseDialog, onInteraction = onInteraction)
    Spacer(Modifier.height(d.spacingMedium))
    SettingsChoice(SharedR.string.playback_speed_default_title, SharedR.string.playback_speed_default_description,
        options = PlaybackSpeed.entries, selected = playbackSpeed, label = ::playbackSpeedLabel, onChange = onPlaybackSpeedChange,
        focus = focus.speed, menu = focus.menu, previous = focus.clock, next = focus.showPlayerControls,
        onBack = onBack, onClose = onCloseDialog, onInteraction = onInteraction)
    Spacer(Modifier.height(d.spacingMedium))
    SettingsToggle(SharedR.string.show_player_controls_title, R.string.show_player_controls_description, showPlayerControls,
        { onInteraction(); onShowPlayerControlsChange(it) }, focus.showPlayerControls, focus.menu, focus.speed, if (focus.supportsChannels) focus.publication else focus.prefetch)
}

@Composable
internal fun NetworkSettingsSection(imagePrefetchEnabled: Boolean, onImagePrefetchChange: (Boolean) -> Unit,
    listPrefetchEnabled: Boolean, onListPrefetchChange: (Boolean) -> Unit,
    focus: SettingsFocus, onInteraction: () -> Unit) {
    SettingsGroupTitle(SharedR.string.network_title)
    SettingsToggle(SharedR.string.image_prefetch_title, SharedR.string.image_prefetch_description, imagePrefetchEnabled,
        { onInteraction(); onImagePrefetchChange(it) }, focus.prefetch, focus.menu, if (focus.supportsChannels) focus.home else focus.showPlayerControls, focus.listPrefetch)
    Spacer(Modifier.height(SeasonvarTheme.dimensions.spacingMedium))
    SettingsToggle(SharedR.string.list_prefetch_title, SharedR.string.list_prefetch_description, listPrefetchEnabled,
        { onInteraction(); onListPrefetchChange(it) }, focus.listPrefetch, focus.menu, focus.prefetch, focus.connectionRefresh)
}

@Composable
internal fun ConnectionSettingsSection(connectionCheck: ConnectionCheckState, onConnectionRefresh: () -> Unit,
    bypassEnabled: Boolean, onBypassChange: (Boolean) -> Unit, dnsProvider: DnsProvider, onDnsChange: (DnsProvider) -> Unit,
    proxy: ProxyConfiguration, onProxyChange: suspend (ProxyConfiguration) -> Boolean,
    focus: SettingsFocus, onBack: () -> Unit, onCloseDialog: () -> Unit, onInteraction: () -> Unit) {
    val d = SeasonvarTheme.dimensions
    val c = MaterialTheme.colorScheme
    ConnectionChecks(connectionCheck, { onInteraction(); onConnectionRefresh() },
        focus.connectionRefresh, focus.listPrefetch, focus.bypass, focus.menu)
    Spacer(Modifier.height(d.spacingMedium))
    SettingsToggle(SharedR.string.bypass_title, SharedR.string.bypass_description, bypassEnabled,
        onBypassChange, focus.bypass, focus.menu, focus.connectionRefresh, focus.dns)
    Spacer(Modifier.height(d.spacingLarge))
    SettingsChoice(SharedR.string.dns_setting_title, SharedR.string.dns_description, SharedR.string.dns_title,
        DnsProvider.entries, dnsProvider, ::dnsLabel, onDnsChange, focus.dns, focus.menu, focus.bypass, focus.proxy,
        onBack, onCloseDialog, onInteraction)
    Spacer(Modifier.height(d.spacingLarge))
    ProxySetting(proxy, onProxyChange, focus.proxy, focus.dns, focus.diagnosticsRefresh, focus.menu)
    Spacer(Modifier.height(d.spacingLarge))
    Text(stringResource(R.string.network_applies), color = c.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
    Spacer(Modifier.height(d.spacingSmall))
    Text(stringResource(R.string.network_external_tools_hint), color = c.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
}

@Composable
internal fun SettingsGroupTitle(title: Int) {
    Text(stringResource(title), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
    Spacer(Modifier.height(SeasonvarTheme.dimensions.spacingMedium))
}

private fun dnsLabel(provider: DnsProvider): Int = when (provider) {
    DnsProvider.SYSTEM -> SharedR.string.dns_system
    DnsProvider.QUAD9_DOH -> SharedR.string.dns_quad9
    DnsProvider.CLOUDFLARE_DOH -> SharedR.string.dns_cloudflare
}

private fun playerClockLabel(position: PlayerClockPosition): Int = when (position) {
    PlayerClockPosition.OFF -> SharedR.string.player_clock_off
    PlayerClockPosition.LEFT -> SharedR.string.player_clock_left
    PlayerClockPosition.CENTER -> SharedR.string.player_clock_center
    PlayerClockPosition.RIGHT -> SharedR.string.player_clock_right
}

