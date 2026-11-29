package ru.seasonvar.mobile

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.seasonvar.core.R
import ru.seasonvar.tv.ui.settings.DeviceDiagnosticsController
import ru.seasonvar.tv.ui.settings.rows

@Composable
internal fun DeviceDiagnosticsSettings() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val diagnostics = remember(context, scope) { DeviceDiagnosticsController(context, scope) }
    val state by diagnostics.state.collectAsStateWithLifecycle()
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { diagnostics.refresh() }
    LaunchedEffect(diagnostics) { diagnostics.refresh() }
    SettingsHeading(stringResource(R.string.device_diagnostics_title))
    TextButton(onClick = diagnostics::refresh) { Text(stringResource(R.string.device_diagnostics_refresh)) }
    val rows = remember(context, state) { state.rows(context) }
    rows.forEach { SettingRow(stringResource(it.title), it.text) }
    if (state.needsPermission) TextButton(onClick = { diagnostics.openInstallSettings { permission.launch(it) } }) {
        Text(stringResource(R.string.device_diagnostics_open_install_settings))
    }
    if (state.settingsUnavailable) Text(stringResource(R.string.device_diagnostics_settings_unavailable))
}
