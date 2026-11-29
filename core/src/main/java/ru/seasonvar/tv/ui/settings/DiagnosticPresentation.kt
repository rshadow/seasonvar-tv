package ru.seasonvar.tv.ui.settings

import android.content.Context
import ru.seasonvar.core.R
import ru.seasonvar.tv.diagnostics.DiagnosticStep
import ru.seasonvar.tv.diagnostics.LocalDiagnosticFailure

fun diagnosticFailureLabel(context: Context, failure: LocalDiagnosticFailure): String {
    val label = when (failure.step) {
        DiagnosticStep.FREE_SPACE -> R.string.device_check_free_space
        DiagnosticStep.PREFERENCES_OPEN -> R.string.device_check_preferences_open
        DiagnosticStep.PREFERENCES_WRITE -> R.string.device_check_preferences_write
        DiagnosticStep.PREFERENCES_READ -> R.string.device_check_preferences_read
        DiagnosticStep.CACHE_CREATE -> R.string.device_check_cache_create
        DiagnosticStep.CACHE_WRITE -> R.string.device_check_cache_write
        DiagnosticStep.CACHE_READ -> R.string.device_check_cache_read
        DiagnosticStep.KEYSTORE_OPEN -> R.string.device_check_keystore_open
        DiagnosticStep.KEY_LOOKUP -> if (failure.reason == "MISSING") R.string.device_check_key_missing else R.string.device_check_key_lookup
        DiagnosticStep.KEY_CREATE -> R.string.device_check_key_create
        DiagnosticStep.KEY_CLEANUP -> R.string.device_check_key_cleanup
        DiagnosticStep.CRYPTO_ENCRYPT -> R.string.device_check_encrypt
        DiagnosticStep.CRYPTO_DECRYPT -> R.string.device_check_decrypt
        DiagnosticStep.CRYPTO_FORMAT -> R.string.device_check_ciphertext_format
        DiagnosticStep.SESSION_READ -> R.string.device_check_session_read
        DiagnosticStep.SESSION_DECODE -> R.string.device_check_session_decode
        DiagnosticStep.SESSION_ENCODE -> R.string.device_check_session_encode
        DiagnosticStep.SESSION_WRITE -> R.string.device_check_session_write
        DiagnosticStep.INSTALL_PERMISSION -> R.string.device_check_install_permission
    }
    return context.getString(R.string.device_diagnostics_failure_detail, context.getString(label), failure.code)
}
