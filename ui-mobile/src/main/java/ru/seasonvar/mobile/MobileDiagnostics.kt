package ru.seasonvar.mobile

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import ru.seasonvar.core.R
import ru.seasonvar.tv.ui.settings.diagnosticFailureLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import ru.seasonvar.tv.data.account.SessionOperation
import ru.seasonvar.tv.data.settings.DeviceDiagnosticResults
import ru.seasonvar.tv.data.settings.DeviceDiagnostics
import ru.seasonvar.tv.data.settings.DiagnosticResult
import ru.seasonvar.tv.data.update.UpdateInstaller

@Composable
internal fun DeviceDiagnosticsSettings() {
    val context = LocalContext.current
    var request by remember { mutableIntStateOf(0) }
    var result by remember { mutableStateOf<DeviceDiagnosticResults?>(null) }
    var launchFailure by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { request++ }
    LaunchedEffect(request) {
        result = withContext(Dispatchers.IO) { DeviceDiagnostics.check(context.applicationContext) }
    }
    val expiresAt = result?.sessionFailures?.minOfOrNull { it.expiresAtMillis }
    LaunchedEffect(expiresAt) {
        if (expiresAt != null) {
            delay((expiresAt - System.currentTimeMillis()).coerceAtLeast(0))
            result = result?.let { it.copy(sessionFailures = it.sessionFailures.filter { failure -> failure.expiresAtMillis > expiresAt }) }
        }
    }
    SettingsHeading(stringResource(R.string.device_diagnostics_title))
    TextButton(onClick = { result = null; request++ }) { Text(stringResource(R.string.device_diagnostics_refresh)) }
    val report = result
    SettingRow(stringResource(R.string.device_diagnostics_free_space), report?.freeBytes?.let { Formatter.formatFileSize(context, it) } ?: status(report?.freeSpace))
    SettingRow(stringResource(R.string.device_diagnostics_storage), status(report?.storage))
    SettingRow(stringResource(R.string.device_diagnostics_cache), status(report?.cache))
    SettingRow(stringResource(R.string.device_diagnostics_encryption), status(report?.encryption))
    SettingRow(stringResource(R.string.device_diagnostics_session), status(report?.savedSession))
    SettingRow(stringResource(R.string.device_diagnostics_install), status(report?.installPermission))
    if (report != null) {
        if (report.sessionFailures.isEmpty()) SettingRow(stringResource(R.string.device_diagnostics_last_session_failure), stringResource(R.string.device_diagnostics_no_failure))
        report.sessionFailures.forEach {
            SettingRow(if (it.operation == SessionOperation.RESTORE) stringResource(R.string.device_diagnostics_last_restore_failure) else stringResource(R.string.device_diagnostics_last_save_failure),
                status(DiagnosticResult.Failed(it.failure)))
        }
    }
    if (report?.installPermission == DiagnosticResult.PERMISSION_REQUIRED) {
        TextButton(onClick = {
            launchFailure = runCatching { permission.launch(UpdateInstaller(context.applicationContext).permissionIntent()) }.isFailure
        }) { Text(stringResource(R.string.device_diagnostics_open_install_settings)) }
    }
    if (launchFailure) Text("Настройки установки недоступны на этом устройстве")
}

@Composable
private fun status(result: DiagnosticResult?): String = when (result) {
    null -> stringResource(R.string.connection_checking)
    DiagnosticResult.OK -> stringResource(R.string.connection_available)
    DiagnosticResult.NO_SESSION -> stringResource(R.string.device_diagnostics_no_session)
    DiagnosticResult.UNENCRYPTED_SESSION -> stringResource(R.string.device_diagnostics_session_unencrypted)
    DiagnosticResult.PERMISSION_REQUIRED -> stringResource(R.string.device_diagnostics_permission_required)
    is DiagnosticResult.Failed -> diagnosticFailureLabel(LocalContext.current, result.failure)
}
