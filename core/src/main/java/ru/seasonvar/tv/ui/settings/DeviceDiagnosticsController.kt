package ru.seasonvar.tv.ui.settings

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.text.format.Formatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.seasonvar.core.R
import ru.seasonvar.tv.data.account.SessionOperation
import ru.seasonvar.tv.data.settings.DeviceDiagnosticResults
import ru.seasonvar.tv.data.settings.DeviceDiagnostics
import ru.seasonvar.tv.data.settings.DiagnosticResult
import ru.seasonvar.tv.data.update.UpdateInstaller

data class DeviceDiagnosticsState(
    val report: DeviceDiagnosticResults? = null,
    val checking: Boolean = true,
    val settingsUnavailable: Boolean = false,
) {
    val needsPermission get() = report?.installPermission == DiagnosticResult.PERMISSION_REQUIRED
}

class DeviceDiagnosticsController(context: Context, private val scope: CoroutineScope) {
    private val appContext = context.applicationContext
    private val mutableState = MutableStateFlow(DeviceDiagnosticsState())
    val state = mutableState.asStateFlow()
    private var check: Job? = null
    private var expiry: Job? = null

    fun refresh() {
        check?.cancel()
        mutableState.update { it.copy(checking = true, settingsUnavailable = false) }
        check = scope.launch {
            val report = withContext(Dispatchers.IO) { DeviceDiagnostics.check(appContext) }
            expiry?.cancel()
            mutableState.update { it.copy(report = report, checking = false) }
            expiry = scope.launch {
                while (true) {
                    val failures = state.value.report?.sessionFailures.orEmpty()
                    val next = failures.minOfOrNull { it.expiresAtMillis } ?: break
                    delay((next - System.currentTimeMillis()).coerceAtLeast(0))
                    val expiredBy = maxOf(next, System.currentTimeMillis())
                    mutableState.update { current ->
                        current.copy(report = current.report?.let {
                            it.copy(sessionFailures = it.sessionFailures.filter { record -> record.expiresAtMillis > expiredBy })
                        })
                    }
                }
            }
        }
    }

    fun openInstallSettings(launch: (Intent) -> Unit): Boolean {
        if (!state.value.needsPermission) return false
        try {
            launch(UpdateInstaller(appContext).permissionIntent())
            return true
        } catch (_: ActivityNotFoundException) {
            mutableState.update { it.copy(settingsUnavailable = true) }
        } catch (_: SecurityException) {
            mutableState.update { it.copy(settingsUnavailable = true) }
        }
        return false
    }
}

data class DiagnosticRow(val title: Int, val result: DiagnosticResult?, val text: String)

fun DeviceDiagnosticsState.rows(context: Context): List<DiagnosticRow> = buildList {
    val completed = report.takeUnless { checking }
    fun line(title: Int, result: DiagnosticResult?, text: String? = null) {
        add(DiagnosticRow(title, result, text ?: diagnosticResultText(context, result)))
    }
    line(R.string.device_diagnostics_free_space, completed?.freeSpace, completed?.freeBytes?.let { Formatter.formatFileSize(context, it) })
    line(R.string.device_diagnostics_storage, completed?.storage)
    line(R.string.device_diagnostics_cache, completed?.cache)
    line(R.string.device_diagnostics_encryption, completed?.encryption)
    line(R.string.device_diagnostics_session, completed?.savedSession)
    line(R.string.device_diagnostics_install, completed?.installPermission)
    val failures = report?.sessionFailures.orEmpty()
    if (failures.isEmpty()) {
        line(R.string.device_diagnostics_last_session_failure, completed?.let { DiagnosticResult.NO_SESSION },
            completed?.let { context.getString(R.string.device_diagnostics_no_failure) })
    } else failures.forEach { record ->
        val label = when (record.operation) {
            SessionOperation.RESTORE -> R.string.device_diagnostics_last_restore_failure
            SessionOperation.SAVE -> R.string.device_diagnostics_last_save_failure
        }
        line(label, DiagnosticResult.Failed(record.failure))
    }
}

private fun diagnosticResultText(context: Context, result: DiagnosticResult?): String = when (result) {
    null -> context.getString(R.string.connection_checking)
    DiagnosticResult.OK -> context.getString(R.string.connection_available)
    DiagnosticResult.NO_SESSION -> context.getString(R.string.device_diagnostics_no_session)
    DiagnosticResult.UNENCRYPTED_SESSION -> context.getString(R.string.device_diagnostics_session_unencrypted)
    DiagnosticResult.PERMISSION_REQUIRED -> context.getString(R.string.device_diagnostics_permission_required)
    is DiagnosticResult.Failed -> diagnosticFailureLabel(context, result.failure)
}
