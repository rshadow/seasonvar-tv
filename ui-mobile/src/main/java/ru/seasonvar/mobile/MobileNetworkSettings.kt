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
import androidx.compose.ui.res.stringResource
import ru.seasonvar.core.R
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
    SettingToggle(stringResource(R.string.image_prefetch_title), stringResource(R.string.image_prefetch_description), images, settings::setImagePrefetchEnabled)
    SettingToggle(stringResource(R.string.list_prefetch_title), stringResource(R.string.list_prefetch_description), lists, settings::setListPrefetchEnabled)
    SettingsHeading(stringResource(R.string.connection_title))
    ConnectionTarget.entries.forEach { target ->
        SettingRow(when (target) {
            ConnectionTarget.SITE -> stringResource(R.string.connection_site)
            ConnectionTarget.POSTERS -> stringResource(R.string.connection_posters)
            ConnectionTarget.VIDEO -> stringResource(R.string.connection_video)
        }, connectionLabel(checks.results.getValue(target)))
    }
    TextButton(onClick = model::refresh) { Text(stringResource(R.string.connection_refresh)) }
    SettingToggle(stringResource(R.string.bypass_title), stringResource(R.string.bypass_description), configuration.bypassEnabled, network::setBypassEnabled)
    SettingChoice(stringResource(R.string.dns_setting_title), configuration.dnsProvider, DnsProvider.entries, label = {
        when (it) {
            DnsProvider.SYSTEM -> stringResource(R.string.dns_system)
            DnsProvider.QUAD9_DOH -> stringResource(R.string.dns_quad9)
            DnsProvider.CLOUDFLARE_DOH -> stringResource(R.string.dns_cloudflare)
        }
    }, description = stringResource(R.string.dns_description), change = network::setDnsProvider)
    val proxyLabel = if (configuration.proxy == ProxyConfiguration.Unavailable) R.string.proxy_unavailable
        else ProxyKind.from(configuration.proxy).label
    SettingRow(stringResource(R.string.proxy_title), stringResource(proxyLabel), onClick = { proxyOpen = true })
    if (proxyOpen) ProxyEditor(configuration.proxy, services, save = { proxy ->
        model.reconfigure {
            services.selectProxy(proxy)
            true
        }
    }, close = { proxyOpen = false })
}

@Composable
private fun connectionLabel(result: ConnectionResult): String = when (result.status) {
    ConnectionStatus.CHECKING -> stringResource(R.string.connection_checking)
    ConnectionStatus.AVAILABLE -> stringResource(R.string.connection_available)
    ConnectionStatus.FAILED -> when (result.failure) {
        ConnectionFailure.TIMEOUT -> stringResource(R.string.connection_timeout)
        ConnectionFailure.NETWORK -> stringResource(R.string.connection_network_failure)
        ConnectionFailure.TLS -> stringResource(R.string.connection_tls_failure)
        ConnectionFailure.HTTP -> stringResource(R.string.connection_http_failure)
        ConnectionFailure.CONTENT -> stringResource(R.string.connection_content_failure)
        ConnectionFailure.SOURCE -> stringResource(R.string.connection_source_failure)
        null -> "Недоступно"
    }
}

private enum class ProxyKind(val label: Int) {
    OFF(R.string.proxy_off), HTTP(R.string.proxy_http), SOCKS(R.string.proxy_socks5), PAC(R.string.proxy_pac), ANTIZAPRET(R.string.proxy_antizapret);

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
    AlertDialog(onDismissRequest = { if (!saving) close() }, title = { Text(stringResource(R.string.proxy_title)) }, text = {
        Column(Modifier.heightIn(max = 410.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingChoice(stringResource(R.string.proxy_type_title), kind, ProxyKind.entries, label = { stringResource(it.label) }) { kind = it; error = null }
            if (kind == ProxyKind.PAC) ProxyField(stringResource(R.string.pac_url), address, KeyboardType.Uri, saving) { address = it }
            if (pac != null) {
                val manager = remember(pac) { services.pac.manager(pac) }
                PacControls(manager, services, pac)
            }
            if (kind == ProxyKind.HTTP || kind == ProxyKind.SOCKS) {
                ProxyField(stringResource(R.string.proxy_host), host, KeyboardType.Uri, saving) { host = it }
                ProxyField(stringResource(R.string.proxy_port), port, KeyboardType.Number, saving) { port = it }
                ProxyField(stringResource(R.string.proxy_username), username, KeyboardType.Text, saving) { username = it }
                OutlinedTextField(password, { password = it }, label = { Text(stringResource(R.string.proxy_password)) },
                    enabled = !saving, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = {
        val invalid = stringResource(if (kind == ProxyKind.PAC) R.string.pac_invalid_url else R.string.proxy_invalid)
        val saveFailed = stringResource(R.string.proxy_save_failed)
        TextButton(enabled = !saving, onClick = {
            val proxy = try {
                when (kind) {
                    ProxyKind.OFF -> ProxyConfiguration.Disabled
                    ProxyKind.PAC, ProxyKind.ANTIZAPRET -> requireNotNull(pac)
                    ProxyKind.HTTP, ProxyKind.SOCKS -> ProxyConfiguration.Server(canonicalHost(host), port.toInt(), username, password,
                        if (kind == ProxyKind.SOCKS) ProxyProtocol.SOCKS5 else ProxyProtocol.HTTP_CONNECT)
                }
            } catch (_: IllegalArgumentException) {
                error = invalid
                return@TextButton
            }
            saving = true
            error = null
            scope.launch {
                try { if (save(proxy)) close() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { error = saveFailed }
                finally { saving = false }
            }
        }) { Text(if (saving) "Сохраняем…" else stringResource(R.string.proxy_save)) }
    }, dismissButton = { TextButton(onClick = close, enabled = !saving) { Text(stringResource(R.string.proxy_cancel)) } })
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
    SettingChoice(stringResource(R.string.pac_interval_title), state.interval, PacRefreshInterval.entries, label = {
        stringResource(when (it) {
            PacRefreshInterval.HOUR -> R.string.pac_hour
            PacRefreshInterval.SIX_HOURS -> R.string.pac_six_hours
            PacRefreshInterval.TWELVE_HOURS -> R.string.pac_twelve_hours
            PacRefreshInterval.DAY -> R.string.pac_day
            PacRefreshInterval.WEEK -> R.string.pac_week
        })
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
    }) { Text(if (cooldown > 0) stringResource(R.string.pac_wait, cooldown) else stringResource(R.string.pac_refresh)) }
    if (error || state.failure != null) Text(stringResource(R.string.pac_first_failed), color = MaterialTheme.colorScheme.error)
}
