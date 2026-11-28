package ru.seasonvar.mobile

import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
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
    SettingsHeading("Диагностика устройства")
    TextButton(onClick = { result = null; request++ }) { Text("Обновить диагностику") }
    val report = result
    SettingRow("Свободное место", report?.freeBytes?.let { Formatter.formatFileSize(context, it) } ?: status(report?.freeSpace))
    SettingRow("Хранилище настроек", status(report?.storage))
    SettingRow("Кэш", status(report?.cache))
    SettingRow("Шифрование", status(report?.encryption))
    SettingRow("Сохранённый вход", status(report?.savedSession))
    SettingRow("Установка обновлений", status(report?.installPermission))
    if (report != null) {
        if (report.sessionFailures.isEmpty()) SettingRow("Последний сбой входа", "Сбоев нет")
        report.sessionFailures.forEach {
            SettingRow(if (it.operation == SessionOperation.RESTORE) "Сбой восстановления входа" else "Сбой сохранения входа",
                status(DiagnosticResult.Failed(it.failure)))
        }
    }
    if (report?.installPermission == DiagnosticResult.PERMISSION_REQUIRED) {
        TextButton(onClick = {
            launchFailure = runCatching { permission.launch(UpdateInstaller(context.applicationContext).permissionIntent()) }.isFailure
        }) { Text("Разрешить установку обновлений") }
    }
    if (launchFailure) Text("Настройки установки недоступны на этом устройстве")
}

private fun status(result: DiagnosticResult?): String = when (result) {
    null -> "Проверяем…"
    DiagnosticResult.OK -> "Доступно"
    DiagnosticResult.NO_SESSION -> "Вход не сохранён"
    DiagnosticResult.UNENCRYPTED_SESSION -> "Вход сохранён без шифрования"
    DiagnosticResult.PERMISSION_REQUIRED -> "Требуется разрешение"
    is DiagnosticResult.Failed -> "Ошибка · ${result.failure.code}"
}
