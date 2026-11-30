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
import ru.seasonvar.tv.ui.settings.*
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
        SettingRow(stringResource(connectionLabel(target)), stringResource(connectionResultLabel(checks.results.getValue(target))))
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
    SettingRow(stringResource(R.string.proxy_title), value = stringResource(proxyLabel(configuration.proxy)), onClick = { proxyOpen = true })
    if (proxyOpen) ProxyEditor(configuration.proxy, services, save = { proxy ->
        model.reconfigure {
            services.selectProxy(proxy)
            true
        }
    }, close = { proxyOpen = false })
}

@Composable
private fun ProxyEditor(value: ProxyConfiguration, services: SeasonvarServices,
    save: suspend (ProxyConfiguration) -> Boolean, close: () -> Unit) {
    val network = services.networkSettings
    val server = remember(value) { value as? ProxyConfiguration.Server ?: network.savedManualProxy() }
    var kind by remember { mutableStateOf(ProxyChoice.from(value)) }
    var address by remember { mutableStateOf((value as? ProxyConfiguration.Pac)?.url ?: network.savedPacUrl()) }
    var host by remember { mutableStateOf(server?.host.orEmpty()) }
    var port by remember { mutableStateOf(server?.port?.toString().orEmpty()) }
    var username by remember { mutableStateOf(server?.username.orEmpty()) }
    var password by remember { mutableStateOf(server?.password.orEmpty()) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val pac = remember(kind, address) { kind.pacCandidate(address) }
    AlertDialog(onDismissRequest = { if (!saving) close() }, title = { Text(stringResource(R.string.proxy_title)) }, text = {
        Column(Modifier.heightIn(max = 410.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingChoice(stringResource(R.string.proxy_type_title), kind, ProxyChoice.entries, label = { stringResource(it.label) }) { kind = it; error = null }
            if (kind == ProxyChoice.PAC) ProxyField(stringResource(R.string.pac_url), address, KeyboardType.Uri, saving) { address = it }
            if (pac != null) {
                val manager = remember(pac) { services.pac.manager(pac) }
                PacControls(manager, services, pac)
            }
            if (kind.usesServer) {
                ProxyField(stringResource(R.string.proxy_host), host, KeyboardType.Uri, saving) { host = it }
                ProxyField(stringResource(R.string.proxy_port), port, KeyboardType.Number, saving) { port = it }
                ProxyField(stringResource(R.string.proxy_username), username, KeyboardType.Text, saving) { username = it }
                OutlinedTextField(password, { password = it }, label = { Text(stringResource(R.string.proxy_password)) },
                    enabled = !saving, singleLine = true, visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                Text(stringResource(R.string.proxy_auth_hint))
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }, confirmButton = {
        val invalid = stringResource(if (kind.usesPac) R.string.pac_invalid_url else R.string.proxy_invalid)
        val saveFailed = stringResource(if (kind.usesPac) R.string.pac_enable_failed else R.string.proxy_save_failed)
        TextButton(enabled = !saving, onClick = {
            val proxy = try {
                kind.configuration(address, host, port, username, password)
            } catch (_: IllegalArgumentException) {
                error = invalid
                return@TextButton
            }
            saving = true
            error = null
            scope.launch {
                try { if (save(proxy)) close() else error = saveFailed }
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
        stringResource(pacIntervalLabel(it))
    }) { interval -> scope.launch {
        try { services.pac.setPacInterval(manager, interval) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { error = true }
    } }
    if (state.fetchedAt > 0L) {
        val date = Date(state.fetchedAt)
        Text(stringResource(R.string.pac_updated, DateFormat.getDateFormat(context).format(date) + " " +
            DateFormat.getTimeFormat(context).format(date)))
    } else Text(stringResource(R.string.pac_empty))
    TextButton(enabled = cooldown == 0 && !state.downloading && !state.preparing, onClick = {
        if (proxy == ProxyConfiguration.AntiZapret) cooldown = (PacSettings.REFRESH_COOLDOWN_MILLIS / 1000).toInt()
        scope.launch {
            try { error = !services.pac.refreshPac(manager, services.networkSettings.configuration.value.copy(proxy = proxy)) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error = true }
            finally { cooldown = manager.cooldownSeconds() }
        }
    }) { Text(if (cooldown > 0) stringResource(R.string.pac_wait, cooldown) else stringResource(R.string.pac_refresh)) }
    val status = if (error) R.string.pac_first_failed else pacStatusLabel(state)
    if (status != null) Text(stringResource(status),
        color = if (error || state.failure != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
}
