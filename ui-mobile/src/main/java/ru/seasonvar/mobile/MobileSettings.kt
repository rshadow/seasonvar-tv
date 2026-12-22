package ru.seasonvar.mobile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import ru.seasonvar.core.R
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.seasonvar.tv.app.InterfaceMode
import ru.seasonvar.tv.app.InterfaceModeSettings
import ru.seasonvar.tv.app.SeasonvarServices
import ru.seasonvar.tv.data.playback.PlaybackScale
import ru.seasonvar.tv.data.playback.PlaybackSpeed
import ru.seasonvar.tv.ui.navigation.Section
import ru.seasonvar.tv.ui.player.PlayerClockPosition
import ru.seasonvar.tv.ui.player.playbackScaleDescription
import ru.seasonvar.tv.ui.player.playbackScaleLabel
import ru.seasonvar.tv.ui.player.playbackSpeedLabel
import ru.seasonvar.tv.ui.settings.ConnectionCheckViewModel
import ru.seasonvar.tv.ui.settings.InterfaceFontSize
import ru.seasonvar.tv.ui.settings.TranslationSettingsViewModel

@Composable
internal fun MobileSettings(services: SeasonvarServices, signedIn: Boolean,
    connections: ConnectionCheckViewModel, translations: TranslationSettingsViewModel, openAccount: () -> Unit, openAbout: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        SettingRow(stringResource(R.string.account_title), onClick = openAccount)
        HorizontalDivider(Modifier.padding(vertical = 12.dp))
        SettingsHeading(stringResource(R.string.application_settings_title))
        ApplicationSettings(services, signedIn, translations)
        HorizontalDivider(Modifier.padding(vertical = 12.dp))
        SettingsHeading(stringResource(R.string.player_settings_title))
        PlaybackSettings(services)
        HorizontalDivider(Modifier.padding(vertical = 12.dp))
        SettingsHeading(stringResource(R.string.network_title))
        NetworkSettings(services, connections)
        HorizontalDivider(Modifier.padding(vertical = 12.dp))
        DeviceDiagnosticsSettings()
        HorizontalDivider(Modifier.padding(vertical = 12.dp))
        SettingRow(stringResource(R.string.about_title), onClick = openAbout)
    }
}

@Composable
private fun ApplicationSettings(services: SeasonvarServices, signedIn: Boolean, translations: TranslationSettingsViewModel) {
    val context = LocalContext.current
    val settings = services.appSettings
    val start by settings.startPage.collectAsStateWithLifecycle()
    val hidden by settings.hiddenSections.collectAsStateWithLifecycle()
    val order by settings.menuOrder.collectAsStateWithLifecycle()
    val actors by settings.showActors.collectAsStateWithLifecycle()
    val comments by settings.showComments.collectAsStateWithLifecycle()
    val font by settings.fontSize.collectAsStateWithLifecycle()
    var mode by remember { mutableStateOf(InterfaceModeSettings.read(context)) }
    var menuOpen by remember { mutableStateOf(false) }
    val startOptions = Section.startPages(signedIn, hidden, order).filter { it.mobilePage() != null }
    val preferredStart = start?.takeIf { it in startOptions }
    SettingChoice(stringResource(R.string.start_page_title), preferredStart, listOf(null) + startOptions,
        label = { it?.mobileTitle() ?: "Главная" }, description = stringResource(R.string.start_page_description), change = { if (it == null) settings.clearStartPage() else settings.setStartPage(it) })
    SettingRow(stringResource(R.string.menu_visibility_title), stringResource(R.string.menu_visibility_description), onClick = { menuOpen = true })
    if (menuOpen) AlertDialog(onDismissRequest = { menuOpen = false }, title = { Text(stringResource(R.string.menu_visibility_title)) },
        text = {
            Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
                order.groups().forEach { (group, sections) ->
                    val lists = sections.filter { it.mobilePage() != null }
                    if (lists.isNotEmpty()) {
                        if (lists.size > 1 || group.storageId == "group_smart") {
                            OrderRow(when (group.storageId) {
                                "group_catalog" -> "Подборки"
                                "group_smart" -> "Продолжить"
                                else -> "Личные списки"
                            }, order.move(group.storageId, -1) != order, order.move(group.storageId, 1) != order,
                                move = { settings.setMenuOrder(order.move(group.storageId, it)) })
                        }
                        lists.forEach { section ->
                            SettingToggle(section.mobileTitle(), "", section !in hidden) { settings.setSectionVisible(section, it) }
                            OrderRow("Порядок", order.move(section.storageId, -1) != order,
                                order.move(section.storageId, 1) != order, move = { settings.setMenuOrder(order.move(section.storageId, it)) })
                        }
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = { menuOpen = false }) { Text(stringResource(R.string.menu_visibility_done)) } })
    PreferredVoices(translations)
    SettingToggle(stringResource(R.string.show_actors_title), stringResource(R.string.show_actors_description), actors, settings::setShowActors)
    SettingToggle(stringResource(R.string.comments_setting_title), stringResource(R.string.comments_setting_description), comments, settings::setShowComments)
    val theme by services.interfaceThemes.selected.collectAsStateWithLifecycle()
    SettingChoice(stringResource(R.string.interface_theme_title), theme, services.interfaceThemes.catalog.entries,
        label = { stringResource(it.label) }, description = stringResource(R.string.interface_theme_description),
        change = services.interfaceThemes::select)
    SettingChoice(stringResource(R.string.font_size_title), font, InterfaceFontSize.entries,
        label = { if (it == InterfaceFontSize.NORMAL) stringResource(R.string.font_size_normal) else stringResource(R.string.font_size_large) }, description = stringResource(R.string.font_size_description), change = settings::setFontSize)
    SettingChoice(stringResource(R.string.interface_mode_title), mode, InterfaceMode.entries, label = {
        when (it) {
            InterfaceMode.AUTOMATIC -> stringResource(R.string.interface_mode_automatic)
            InterfaceMode.TELEVISION -> stringResource(R.string.interface_mode_television)
            InterfaceMode.MOBILE -> stringResource(R.string.interface_mode_mobile)
        }
    }) { mode = it; InterfaceModeSettings.change(context, it) }
}

@Composable
private fun PreferredVoices(model: TranslationSettingsViewModel) {
    val preferred by model.preferred.collectAsStateWithLifecycle()
    val choices by model.state.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    var add by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    SettingRow(stringResource(R.string.preferred_translation_title), value = preferred.joinToString().ifEmpty { "По умолчанию" }, onClick = { open = true })
    if (open) AlertDialog(onDismissRequest = { open = false }, title = { Text(stringResource(R.string.preferred_translation_title)) }, text = {
        Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
            preferred.forEachIndexed { index, voice ->
                OrderRow(voice, index > 0, index < preferred.lastIndex, move = { model.move(voice, it) }, remove = { model.remove(voice) })
            }
            TextButton(onClick = { add = true; search = ""; model.openChoices() }) { Text(stringResource(R.string.preferred_translations_add)) }
        }
    }, confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.menu_visibility_done)) } })
    if (add) {
        fun close() { add = false; model.closeChoices() }
        AlertDialog(onDismissRequest = ::close, title = { Text(stringResource(R.string.preferred_translations_add_title)) }, text = {
            Column {
                OutlinedTextField(search, { search = it }, label = { Text("Название") }, singleLine = true)
                when {
                    choices.loading -> Loading()
                    choices.failure != null -> Failure("Не удалось загрузить список озвучек", model::openChoices)
                    else -> Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                        choices.options.filter { it.contains(search, ignoreCase = true) }.take(100).forEach {
                            SettingRow(it, onClick = { model.add(it); close() })
                        }
                    }
                }
            }
        }, confirmButton = { TextButton(onClick = ::close) { Text("Закрыть") } })
    }
}

@Composable
private fun PlaybackSettings(services: SeasonvarServices) {
    val settings = services.appSettings
    val autoEpisode by settings.autoNextEnabled.collectAsStateWithLifecycle()
    val autoSeason by settings.autoNextSeasonEnabled.collectAsStateWithLifecycle()
    val clock by settings.playerClockPosition.collectAsStateWithLifecycle()
    val speed by settings.playbackSpeeds.defaultSpeed.collectAsStateWithLifecycle()
    val scale by settings.playbackScales.defaultScale.collectAsStateWithLifecycle()
    val controls by settings.showPlayerControls.collectAsStateWithLifecycle()
    SettingToggle(stringResource(R.string.auto_next_setting_title), stringResource(R.string.auto_next_setting_description), autoEpisode, settings::setAutoNextEnabled)
    SettingToggle(stringResource(R.string.auto_next_season_setting_title), stringResource(R.string.auto_next_season_setting_description), autoSeason, settings::setAutoNextSeasonEnabled)
    SettingChoice(stringResource(R.string.player_clock_title), clock, PlayerClockPosition.entries, label = {
        when (it) {
            PlayerClockPosition.OFF -> stringResource(R.string.player_clock_off)
            PlayerClockPosition.LEFT -> stringResource(R.string.player_clock_left)
            PlayerClockPosition.CENTER -> stringResource(R.string.player_clock_center)
            PlayerClockPosition.RIGHT -> stringResource(R.string.player_clock_right)
        }
    }, change = settings::setPlayerClockPosition)
    SettingChoice(stringResource(R.string.playback_speed_default_title), speed, PlaybackSpeed.entries,
        label = { stringResource(playbackSpeedLabel(it)) }, change = settings.playbackSpeeds::setDefault,
        description = stringResource(R.string.playback_speed_default_description))
    SettingChoice(stringResource(R.string.playback_scale_default_title), scale, PlaybackScale.entries,
        label = { stringResource(playbackScaleLabel(it)) }, change = settings.playbackScales::setDefault,
        description = stringResource(R.string.playback_scale_default_description),
        optionDescription = ::playbackScaleDescription)
    val limit by settings.episodeLimit.collectAsStateWithLifecycle()
    val options = settings.episodeLimits
    SettingChoice(stringResource(R.string.episode_ram_limit), limit, options,
        label = { settings.episodeLimitLabel(it) }, change = settings::setEpisodeLimit,
        description = stringResource(R.string.episode_ram_limit_detail),
        optionDescription = { if (it == 0L) R.string.episode_ram_auto_detail else null })
    SettingToggle(stringResource(R.string.show_player_controls_title), "При отключении останутся пауза, перемотка, масштаб и скорость", controls, settings::setShowPlayerControls)
}

@Composable
internal fun SettingsHeading(title: String) {
    Text(title, Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.titleLarge)
}

@Composable
internal fun SettingRow(title: String, detail: String = "", value: String? = null, onClick: (() -> Unit)? = null) {
    val action = if (onClick == null) Modifier else Modifier.pointerHoverIcon(PointerIcon.Hand).clickable(role = Role.Button, onClick = onClick)
    Row(Modifier.fillMaxWidth().then(action).heightIn(min = 48.dp).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        SettingLabel(title, detail, Modifier.weight(1f))
        if (value != null) Text(value, Modifier.widthIn(max = 136.dp), style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary, textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}

@Composable
private fun SettingLabel(title: String, detail: String, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun SettingToggle(title: String, detail: String, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand).toggleable(enabled, role = Role.Switch, onValueChange = change).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingLabel(title, detail, Modifier.weight(1f))
        Switch(enabled, onCheckedChange = null)
    }
}

@Composable
internal fun <T> SettingChoice(title: String, selected: T, options: List<T>, label: @Composable (T) -> String, description: String = "", optionDescription: ((T) -> Int?)? = null, change: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    SettingRow(title, description, value = label(selected), onClick = { open = true })
    if (open) AlertDialog(onDismissRequest = { open = false }, title = { Text(title) }, text = {
        Column(Modifier.heightIn(max = 410.dp).verticalScroll(rememberScrollState())) {
            options.forEach { value ->
                Row(Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand).selectable(value == selected, role = Role.RadioButton,
                    onClick = { open = false; change(value) }).padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(value == selected, onClick = null)
                    Column {
                        Text(label(value))
                        optionDescription?.invoke(value)?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        }
    }, confirmButton = { TextButton(onClick = { open = false }) { Text("Закрыть") } })
}

@Composable
private fun OrderRow(title: String, up: Boolean, down: Boolean, move: (Int) -> Unit, remove: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f))
        TextButton(onClick = { move(-1) }, enabled = up) { Text("↑") }
        TextButton(onClick = { move(1) }, enabled = down) { Text("↓") }
        if (remove != null) TextButton(onClick = remove) { Text("Удалить") }
    }
}
