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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.seasonvar.tv.app.InterfaceMode
import ru.seasonvar.tv.app.InterfaceModeSettings
import ru.seasonvar.tv.app.SeasonvarServices
import ru.seasonvar.tv.data.playback.PlaybackSpeed
import ru.seasonvar.tv.ui.navigation.Section
import ru.seasonvar.tv.ui.player.PlayerClockPosition
import ru.seasonvar.tv.ui.settings.ConnectionCheckViewModel
import ru.seasonvar.tv.ui.settings.InterfaceFontSize
import ru.seasonvar.tv.ui.settings.TranslationSettingsViewModel

@Composable
internal fun MobileSettings(services: SeasonvarServices, signedIn: Boolean,
    connections: ConnectionCheckViewModel, translations: TranslationSettingsViewModel) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        SettingsHeading("Приложение")
        ApplicationSettings(services, signedIn, translations)
        HorizontalDivider(Modifier.padding(vertical = 12.dp))
        SettingsHeading("Плеер")
        PlaybackSettings(services)
        HorizontalDivider(Modifier.padding(vertical = 12.dp))
        SettingsHeading("Сеть")
        NetworkSettings(services, connections)
        HorizontalDivider(Modifier.padding(vertical = 12.dp))
        DeviceDiagnosticsSettings()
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
    SettingChoice("При запуске", preferredStart, listOf(null) + startOptions,
        label = { it?.mobileTitle() ?: "Главная" }, change = { if (it == null) settings.clearStartPage() else settings.setStartPage(it) })
    SettingRow("Разделы меню", "Порядок и видимость списков", onClick = { menuOpen = true })
    if (menuOpen) AlertDialog(onDismissRequest = { menuOpen = false }, title = { Text("Разделы меню") },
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
        }, confirmButton = { TextButton(onClick = { menuOpen = false }) { Text("Готово") } })
    PreferredVoices(translations)
    SettingToggle("Актёры", "Показывать актёров в карточке сериала", actors, settings::setShowActors)
    SettingToggle("Комментарии", "Показывать комментарии под описанием сезона", comments, settings::setShowComments)
    val appearances = remember(services) { services.availableAppearances() }
    SettingChoice("Тема оформления", LocalAppearance.current, appearances, label = { it.label }) { services.setAppearance(it.id) }
    SettingChoice("Размер шрифта", font, InterfaceFontSize.entries,
        label = { if (it == InterfaceFontSize.NORMAL) "Обычный" else "Крупный" }, change = settings::setFontSize)
    SettingChoice("Интерфейс", mode, InterfaceMode.entries, label = {
        when (it) {
            InterfaceMode.AUTOMATIC -> "Автоматически"
            InterfaceMode.TELEVISION -> "Телевизор"
            InterfaceMode.MOBILE -> "Телефон и планшет"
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
    SettingRow("Предпочитаемые озвучки", preferred.joinToString().ifEmpty { "По умолчанию" }, onClick = { open = true })
    if (open) AlertDialog(onDismissRequest = { open = false }, title = { Text("Предпочитаемые озвучки") }, text = {
        Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState())) {
            preferred.forEachIndexed { index, voice ->
                OrderRow(voice, index > 0, index < preferred.lastIndex, move = { model.move(voice, it) }, remove = { model.remove(voice) })
            }
            TextButton(onClick = { add = true; search = ""; model.openChoices() }) { Text("Добавить озвучку") }
        }
    }, confirmButton = { TextButton(onClick = { open = false }) { Text("Готово") } })
    if (add) {
        fun close() { add = false; model.closeChoices() }
        AlertDialog(onDismissRequest = ::close, title = { Text("Выберите озвучку") }, text = {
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
    val controls by settings.showPlayerControls.collectAsStateWithLifecycle()
    SettingToggle("Автопереход к следующей серии", "Запускать следующую серию по окончании текущей", autoEpisode, settings::setAutoNextEnabled)
    SettingToggle("Автопереход к следующему сезону", "Открывать следующий сезон после последней серии", autoSeason, settings::setAutoNextSeasonEnabled)
    SettingChoice("Часы в плеере", clock, PlayerClockPosition.entries, label = {
        when (it) {
            PlayerClockPosition.OFF -> "Скрыть"
            PlayerClockPosition.LEFT -> "Слева"
            PlayerClockPosition.CENTER -> "По центру"
            PlayerClockPosition.RIGHT -> "Справа"
        }
    }, change = settings::setPlayerClockPosition)
    SettingChoice("Скорость по умолчанию", speed, PlaybackSpeed.entries,
        label = { it.storageId.replace('.', ',') + "×" }, change = settings.playbackSpeeds::setDefault)
    SettingToggle("Все элементы управления", "При отключении останутся пауза, перемотка и скорость", controls, settings::setShowPlayerControls)
}

@Composable
internal fun SettingsHeading(title: String) {
    Text(title, Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.titleLarge)
}

@Composable
internal fun SettingRow(title: String, detail: String = "", onClick: (() -> Unit)? = null) {
    val action = if (onClick == null) Modifier else Modifier.pointerHoverIcon(PointerIcon.Hand).clickable(role = Role.Button, onClick = onClick)
    Column(Modifier.fillMaxWidth().then(action).padding(vertical = 10.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (detail.isNotEmpty()) Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun SettingToggle(title: String, detail: String, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand).toggleable(enabled, role = Role.Switch, onValueChange = change).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (detail.isNotEmpty()) Text(detail, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(enabled, onCheckedChange = null)
    }
}

@Composable
internal fun <T> SettingChoice(title: String, selected: T, options: List<T>, label: (T) -> String, change: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    SettingRow(title, label(selected), onClick = { open = true })
    if (open) AlertDialog(onDismissRequest = { open = false }, title = { Text(title) }, text = {
        Column(Modifier.heightIn(max = 410.dp).verticalScroll(rememberScrollState())) {
            options.forEach { value ->
                Row(Modifier.fillMaxWidth().pointerHoverIcon(PointerIcon.Hand).selectable(value == selected, role = Role.RadioButton,
                    onClick = { open = false; change(value) }).padding(vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(value == selected, onClick = null)
                    Text(label(value))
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
