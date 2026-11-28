package ru.seasonvar.mobile

import android.text.format.DateFormat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ru.seasonvar.tv.app.SeasonvarServices
import ru.seasonvar.tv.data.network.*
import ru.seasonvar.tv.data.network.pac.PacManager
import ru.seasonvar.tv.data.settings.PacRefreshInterval
import ru.seasonvar.tv.data.settings.PacSettings
import ru.seasonvar.tv.ui.settings.ConnectionCheckViewModel
import java.util.Date

@Composable
internal fun NetworkSettings(services: SeasonvarServices, model: ConnectionCheckViewModel) {
    val settings = services.appSettings
    val images by settings.imagePrefetchEnabled.collectAsStateWithLifecycle()
    val lists by settings.listPrefetchEnabled.collectAsStateWithLifecycle()
    val network = services.networkSettings
    val configuration by network.configuration.collectAsStateWithLifecycle()
    val checks by model.state.collectAsStateWithLifecycle()
    var proxyOpen by remember { mutableStateOf(false) }
    DisposableEffect(model) {
        model.setVisible(true)
        onDispose { model.setVisible(false) }
    }
    SettingToggle("Предзагрузка карточек", "Загружать постеры следующих карточек", images, settings::setImagePrefetchEnabled)
    SettingToggle("Предзагрузка списков", "Загружать списки меню в фоне после запуска", lists, settings::setListPrefetchEnabled)
    ConnectionTarget.entries.forEach { target ->
        SettingRow(when (target) {
            ConnectionTarget.SITE -> "Сайт"
            ConnectionTarget.POSTERS -> "Постеры"
            ConnectionTarget.VIDEO -> "Видео"
        }, connectionLabel(checks.results.getValue(target)))
    }
    TextButton(onClick = model::refresh) { Text("Проверить подключение") }
    SettingToggle("Обход DPI", "Применять обход ограничений для запросов к Seasonvar", configuration.bypassEnabled, network::setBypassEnabled)
    SettingChoice("DNS", configuration.dnsProvider, DnsProvider.entries, label = {
        when (it) {
            DnsProvider.SYSTEM -> "Системный"
            DnsProvider.QUAD9_DOH -> "Quad9"
            DnsProvider.CLOUDFLARE_DOH -> "Cloudflare"
        }
    }, change = network::setDnsProvider)
    SettingRow("Прокси", ProxyKind.from(configuration.proxy).label, onClick = { proxyOpen = true })
    if (proxyOpen) ProxyEditor(configuration.proxy, services, save = { proxy ->
        model.reconfigure {
            services.selectProxy(proxy)
            true
        }
    }, close = { proxyOpen = false })
}

private fun connectionLabel(result: ConnectionResult): String = when (result.status) {
    ConnectionStatus.CHECKING -> "Проверяем…"
    ConnectionStatus.AVAILABLE -> "Доступно"
    ConnectionStatus.FAILED -> when (result.failure) {
        ConnectionFailure.TIMEOUT -> "Истекло время ожидания"
        ConnectionFailure.NETWORK -> "Ошибка сети"
        ConnectionFailure.TLS -> "Ошибка защищённого соединения"
        ConnectionFailure.HTTP -> "Ошибка HTTP"
        ConnectionFailure.CONTENT -> "Неожиданный ответ"
        ConnectionFailure.SOURCE -> "Источник недоступен"
        null -> "Недоступно"
    }
}

private enum class ProxyKind(val label: String) {
    OFF("Выключен"), HTTP("HTTP CONNECT"), SOCKS("SOCKS5"), PAC("Свой PAC"), ANTIZAPRET("АнтиЗапрет");

    companion object {
        fun from(proxy: ProxyConfiguration) = when (proxy) {
            ProxyConfiguration.Disabled -> OFF
            ProxyConfiguration.Unavailable -> HTTP
            ProxyConfiguration.AntiZapret -> ANTIZAPRET
            is ProxyConfiguration.Pac -> PAC
            is ProxyConfiguration.Server -> if (proxy.protocol == ProxyProtocol.SOCKS5) SOCKS else HTTP
        }
    }
}

@Composable
private fun ProxyEditor(value: ProxyConfiguration, services: SeasonvarServices,
    save: suspend (ProxyConfiguration) -> Boolean, close: () -> Unit) {
    val network = services.networkSettings
    val server = remember(value) { value as? ProxyConfiguration.Server ?: network.savedManualProxy() }
    var kind by remember { mutableStateOf(ProxyKind.from(value)) }
    var address by remember { mutableStateOf((value as? ProxyConfiguration.Pac)?.url ?: network.savedPacUrl()) }
    var host by remember { mutableStateOf(server?.host.orEmpty()) }
    var port by remember { mutableStateOf(server?.port?.toString().orEmpty()) }
    var username by remember { mutableStateOf(server?.username.orEmpty()) }
    var password by remember { mutableStateOf(server?.password.orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val pac = remember(kind, address) {
        when (kind) {
            ProxyKind.ANTIZAPRET -> ProxyConfiguration.AntiZapret
            ProxyKind.PAC -> runCatching { ProxyConfiguration.Pac(address.trim()) }.getOrNull()
            else -> null
        }
    }
    AlertDialog(onDismissRequest = { if (!saving) close() }, title = { Text("Прокси") }, text = {
        Column(Modifier.heightIn(max = 410.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingChoice("Тип прокси", kind, ProxyKind.entries, ProxyKind::label) { kind = it; error = null }
            if (kind == ProxyKind.PAC) ProxyField("URL PAC", address, KeyboardType.Uri, saving) { address = it }
            if (pac != null) {
                val manager = remember(pac) { services.pac.manager(pac) }
                PacControls(manager, services, pac)
            }
            if (kind == ProxyKind.HTTP || kind == ProxyKind.SOCKS) {
                ProxyField("Сервер", host, KeyboardType.Uri, saving) { host = it }
                ProxyField("Порт", port, KeyboardType.Number, saving) { port = it }
                ProxyField("Имя пользователя", username, KeyboardType.Text, saving) { username = it }
                OutlinedTextField(password, { password = it }, label = { Text("Пароль") },
                    enabled = !saving, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = {
        TextButton(enabled = !saving, onClick = {
            val proxy = try {
                when (kind) {
                    ProxyKind.OFF -> ProxyConfiguration.Disabled
                    ProxyKind.PAC, ProxyKind.ANTIZAPRET -> requireNotNull(pac)
                    ProxyKind.HTTP, ProxyKind.SOCKS -> ProxyConfiguration.Server(canonicalHost(host), port.toInt(), username, password,
                        if (kind == ProxyKind.SOCKS) ProxyProtocol.SOCKS5 else ProxyProtocol.HTTP_CONNECT)
                }
            } catch (_: IllegalArgumentException) {
                error = "Проверьте параметры прокси"
                return@TextButton
            }
            saving = true
            error = null
            scope.launch {
                try { if (save(proxy)) close() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { error = "Не удалось сохранить прокси" }
                finally { saving = false }
            }
        }) { Text(if (saving) "Сохраняем…" else "Сохранить") }
    }, dismissButton = { TextButton(onClick = close, enabled = !saving) { Text("Отмена") } })
}

@Composable
private fun ProxyField(label: String, value: String, type: KeyboardType, saving: Boolean, change: (String) -> Unit) {
    OutlinedTextField(value, change, label = { Text(label) }, enabled = !saving, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = type))
}

@Composable
private fun PacControls(manager: PacManager, services: SeasonvarServices, proxy: ProxyConfiguration) {
    val context = LocalContext.current
    val state by manager.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var cooldown by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf(false) }
    LaunchedEffect(manager) {
        while (true) { cooldown = manager.cooldownSeconds(); delay(1000) }
    }
    SettingChoice("Период обновления PAC", state.interval, PacRefreshInterval.entries, label = {
        if (it == PacRefreshInterval.WEEK) "Неделя" else "${it.hours} ч"
    }) { interval -> scope.launch {
        try { manager.setInterval(interval); services.pac.reschedule() }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { error = true }
    } }
    if (state.fetchedAt > 0L) Text("Обновлён " + DateFormat.getDateFormat(context).format(Date(state.fetchedAt)))
    TextButton(enabled = cooldown == 0 && !state.downloading && !state.preparing, onClick = {
        if (proxy == ProxyConfiguration.AntiZapret) cooldown = (PacSettings.REFRESH_COOLDOWN_MILLIS / 1000).toInt()
        scope.launch {
            try { error = !manager.refresh(services.networkSettings.configuration.value.copy(proxy = proxy)) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error = true }
            finally { cooldown = manager.cooldownSeconds(); services.pac.reschedule() }
        }
    }) { Text(if (cooldown > 0) "Повтор через $cooldown с" else "Обновить PAC") }
    if (error || state.failure != null) Text("Не удалось обновить PAC", color = MaterialTheme.colorScheme.error)
}
