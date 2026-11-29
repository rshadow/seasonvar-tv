package ru.seasonvar.tv.ui.settings

import ru.seasonvar.core.R as SharedR
import android.content.ActivityNotFoundException
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import ru.seasonvar.tv.R
import ru.seasonvar.tv.data.account.SessionOperation
import ru.seasonvar.tv.data.settings.DeviceDiagnosticResults
import ru.seasonvar.tv.data.settings.DeviceDiagnostics
import ru.seasonvar.tv.data.settings.DiagnosticResult
import ru.seasonvar.tv.data.update.UpdateInstaller
import ru.seasonvar.tv.ui.ThemeButton
import ru.seasonvar.tv.ui.showShortMessage
import ru.seasonvar.tv.ui.theme.SeasonvarTheme

@Composable
internal fun DeviceDiagnosticsSection(focus: SettingsFocus, onInteraction: () -> Unit) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val d = SeasonvarTheme.dimensions
    val section = remember { BringIntoViewRequester() }
    var request by remember { mutableIntStateOf(0) }
    var results by remember { mutableStateOf<DeviceDiagnosticResults?>(null) }
    var checking by remember { mutableStateOf(true) }
    var refreshFocused by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { request++ }
    LaunchedEffect(request) {
        checking = true
        results = withContext(Dispatchers.IO) { DeviceDiagnostics.check(appContext) }
        checking = false
    }

    val needsPermission = results?.installPermission == DiagnosticResult.PERMISSION_REQUIRED
    val sessionFailures = results?.sessionFailures.orEmpty()
    val nextExpiration = sessionFailures.minOfOrNull { it.expiresAtMillis }
    LaunchedEffect(nextExpiration) {
        if (nextExpiration == null) return@LaunchedEffect
        delay((nextExpiration - System.currentTimeMillis()).coerceAtLeast(0))
        results = results?.let { current ->
            current.copy(sessionFailures = current.sessionFailures.filter { it.expiresAtMillis > nextExpiration })
        }
    }
    LaunchedEffect(refreshFocused, needsPermission, sessionFailures.size) {
        if (refreshFocused) section.bringIntoView()
    }

    Column(Modifier.fillMaxWidth().bringIntoViewRequester(section)) {
        SettingsRefreshHeader(SharedR.string.device_diagnostics_title, SharedR.string.device_diagnostics_refresh,
            { onInteraction(); request++ },
            Modifier.focusRequester(focus.diagnosticsRefresh).focusProperties {
                up = focus.proxy
                down = if (needsPermission) focus.installPermission else FocusRequester.Cancel
                left = focus.menu
            }.onFocusChanged { refreshFocused = it.isFocused })
        Spacer(Modifier.height(d.spacingSmall))
        DiagnosticResults(results, checking)
        if (needsPermission) {
            Spacer(Modifier.height(d.spacingSmall))
            val unavailable = stringResource(R.string.device_diagnostics_settings_unavailable)
            ThemeButton(stringResource(SharedR.string.device_diagnostics_open_install_settings), {
                onInteraction()
                try {
                    permissionLauncher.launch(UpdateInstaller(appContext).permissionIntent())
                    focus.diagnosticsRefresh.requestFocus()
                } catch (_: ActivityNotFoundException) {
                    showShortMessage(context, unavailable)
                } catch (_: SecurityException) {
                    showShortMessage(context, unavailable)
                }
            }, Modifier.heightIn(min = d.headerButtonSize).focusRequester(focus.installPermission).focusProperties {
                up = focus.diagnosticsRefresh
                down = FocusRequester.Cancel
                left = focus.menu
            })
        }
    }
}

@Composable
private fun DiagnosticResults(results: DeviceDiagnosticResults?, checking: Boolean) {
    val context = LocalContext.current
    val completed = results.takeUnless { checking }
    DiagnosticLine(SharedR.string.device_diagnostics_free_space, completed?.freeSpace,
        completed?.freeBytes?.let { Formatter.formatFileSize(context, it) })
    DiagnosticLine(SharedR.string.device_diagnostics_storage, completed?.storage)
    DiagnosticLine(SharedR.string.device_diagnostics_cache, completed?.cache)
    DiagnosticLine(SharedR.string.device_diagnostics_encryption, completed?.encryption)
    DiagnosticLine(SharedR.string.device_diagnostics_session, completed?.savedSession)
    DiagnosticLine(SharedR.string.device_diagnostics_install, completed?.installPermission)
    val sessionFailures = results?.sessionFailures.orEmpty()
    if (sessionFailures.isEmpty()) {
        DiagnosticLine(SharedR.string.device_diagnostics_last_session_failure, completed?.let { DiagnosticResult.NO_SESSION },
            if (completed != null) stringResource(SharedR.string.device_diagnostics_no_failure) else null)
    } else {
        sessionFailures.forEach { record ->
            val label = when (record.operation) {
                SessionOperation.RESTORE -> SharedR.string.device_diagnostics_last_restore_failure
                SessionOperation.SAVE -> SharedR.string.device_diagnostics_last_save_failure
            }
            DiagnosticLine(label, DiagnosticResult.Failed(record.failure))
        }
    }
}

@Composable
private fun DiagnosticLine(label: Int, result: DiagnosticResult?, details: String? = null) {
    val d = SeasonvarTheme.dimensions
    val icon = when (result) {
        null -> R.drawable.ic_reload
        DiagnosticResult.OK, DiagnosticResult.NO_SESSION, DiagnosticResult.UNENCRYPTED_SESSION -> R.drawable.ic_check
        is DiagnosticResult.Failed, DiagnosticResult.PERMISSION_REQUIRED -> R.drawable.ic_connection_failed
    }
    val status = details ?: when (result) {
        null -> stringResource(SharedR.string.connection_checking)
        DiagnosticResult.OK -> stringResource(SharedR.string.connection_available)
        is DiagnosticResult.Failed -> diagnosticFailureLabel(LocalContext.current, result.failure)
        DiagnosticResult.NO_SESSION -> stringResource(SharedR.string.device_diagnostics_no_session)
        DiagnosticResult.UNENCRYPTED_SESSION -> stringResource(SharedR.string.device_diagnostics_session_unencrypted)
        DiagnosticResult.PERMISSION_REQUIRED -> stringResource(SharedR.string.device_diagnostics_permission_required)
    }
    val tint = when (result) {
        DiagnosticResult.OK, DiagnosticResult.UNENCRYPTED_SESSION -> SeasonvarTheme.statusSuccess
        is DiagnosticResult.Failed -> SeasonvarTheme.statusFailure
        else -> SeasonvarTheme.statusPending
    }
    Row(Modifier.fillMaxWidth().heightIn(min = d.headerButtonSize),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.spacingSmall)) {
        Icon(painterResource(icon), contentDescription = null, Modifier.size(d.headerButtonIconSize), tint = tint)
        Text(stringResource(label), Modifier.weight(1f), color = MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.bodyLarge)
        Text(status, Modifier.weight(1f), textAlign = TextAlign.End,
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
    }
}
