package ru.seasonvar.tv.ui.settings

import ru.seasonvar.core.R as SharedR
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.seasonvar.tv.R
import ru.seasonvar.tv.data.settings.DiagnosticResult
import ru.seasonvar.tv.ui.ThemeButton
import ru.seasonvar.tv.ui.ShortMessageEffect
import ru.seasonvar.tv.ui.theme.SeasonvarTheme

@Composable
internal fun DeviceDiagnosticsSection(focus: SettingsFocus, onInteraction: () -> Unit) {
    val context = LocalContext.current
    val d = SeasonvarTheme.dimensions
    val section = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    val diagnostics = remember(context, scope) { DeviceDiagnosticsController(context, scope) }
    val state by diagnostics.state.collectAsStateWithLifecycle()
    val rows = remember(state, context) { state.rows(context) }
    var refreshFocused by remember { mutableStateOf(false) }
    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { diagnostics.refresh() }
    LaunchedEffect(diagnostics) { diagnostics.refresh() }
    LaunchedEffect(refreshFocused, state.needsPermission, rows.size) {
        if (refreshFocused) section.bringIntoView()
    }

    Column(Modifier.fillMaxWidth().bringIntoViewRequester(section)) {
        SettingsRefreshHeader(SharedR.string.device_diagnostics_title, SharedR.string.device_diagnostics_refresh,
            { onInteraction(); diagnostics.refresh() },
            Modifier.focusRequester(focus.diagnosticsRefresh).focusProperties {
                up = focus.proxy
                down = if (state.needsPermission) focus.installPermission else FocusRequester.Cancel
                left = focus.menu
            }.onFocusChanged { refreshFocused = it.isFocused })
        Spacer(Modifier.height(d.spacingSmall))
        rows.forEach { DiagnosticLine(it) }
        val unavailable = stringResource(SharedR.string.device_diagnostics_settings_unavailable)
        ShortMessageEffect(unavailable.takeIf { state.settingsUnavailable })
        if (state.needsPermission) {
            Spacer(Modifier.height(d.spacingSmall))
            ThemeButton(stringResource(SharedR.string.device_diagnostics_open_install_settings), {
                onInteraction()
                if (diagnostics.openInstallSettings { permissionLauncher.launch(it) }) focus.diagnosticsRefresh.requestFocus()
            }, Modifier.heightIn(min = d.headerButtonSize).focusRequester(focus.installPermission).focusProperties {
                up = focus.diagnosticsRefresh
                down = FocusRequester.Cancel
                left = focus.menu
            })
        }
    }
}

@Composable
private fun DiagnosticLine(row: DiagnosticRow) {
    val d = SeasonvarTheme.dimensions
    val result = row.result
    val icon = when (result) {
        null -> R.drawable.ic_reload
        DiagnosticResult.OK, DiagnosticResult.NO_SESSION, DiagnosticResult.UNENCRYPTED_SESSION -> R.drawable.ic_check
        is DiagnosticResult.Failed, DiagnosticResult.PERMISSION_REQUIRED -> R.drawable.ic_connection_failed
    }
    val tint = when (result) {
        DiagnosticResult.OK, DiagnosticResult.UNENCRYPTED_SESSION -> SeasonvarTheme.statusSuccess
        is DiagnosticResult.Failed -> SeasonvarTheme.statusFailure
        else -> SeasonvarTheme.statusPending
    }
    Row(Modifier.fillMaxWidth().heightIn(min = d.headerButtonSize),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(d.spacingSmall)) {
        Icon(painterResource(icon), contentDescription = null, Modifier.size(d.headerButtonIconSize), tint = tint)
        Text(stringResource(row.title), Modifier.weight(1f), color = MaterialTheme.colorScheme.onBackground,
            style = MaterialTheme.typography.bodyLarge)
        Text(row.text, Modifier.weight(1f), textAlign = TextAlign.End,
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
    }
}
