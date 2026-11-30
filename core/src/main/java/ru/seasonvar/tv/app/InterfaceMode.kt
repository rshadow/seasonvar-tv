package ru.seasonvar.tv.app

import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration

enum class InterfaceMode {
    AUTOMATIC, TELEVISION, MOBILE;

    fun resolved(television: Boolean, leanback: Boolean, touchscreen: Boolean): InterfaceMode = when {
        this != AUTOMATIC -> this
        television || leanback || !touchscreen -> TELEVISION
        else -> MOBILE
    }
}

object InterfaceModeSettings {
    private fun storage(context: Context) =
        context.getSharedPreferences("interface-mode", Context.MODE_PRIVATE)

    fun read(context: Context): InterfaceMode {
        val saved = storage(context).getString("mode", null)
        return InterfaceMode.entries.firstOrNull { it.name == saved } ?: InterfaceMode.AUTOMATIC
    }

    fun resolved(context: Context) = detect(context, read(context))

    fun deviceMode(context: Context) = detect(context, InterfaceMode.AUTOMATIC)

    private fun detect(context: Context, mode: InterfaceMode): InterfaceMode {
        val manager = context.getSystemService(UiModeManager::class.java)
        val features = context.packageManager
        return mode.resolved(
            television = manager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION,
            leanback = features.hasSystemFeature(PackageManager.FEATURE_LEANBACK),
            touchscreen = features.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN),
        )
    }

    fun change(context: Context, mode: InterfaceMode) {
        val previous = resolved(context)
        storage(context).edit().putString("mode", mode.name).apply()
        if (resolved(context) != previous) {
            val launcher = context.packageManager.getLaunchIntentForPackage(context.packageName)?.component ?: return
            context.startActivity(Intent.makeRestartActivityTask(launcher))
        }
    }
}
