package ru.seasonvar.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import ru.seasonvar.tv.app.InterfaceMode
import ru.seasonvar.tv.app.InterfaceModeSettings

class LauncherActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A second launch from Home should reveal the current screen and back stack.
        if (isTaskRoot) {
            val target = if (InterfaceModeSettings.resolved(this) == InterfaceMode.MOBILE) {
                "ru.seasonvar.mobile.MobileActivity"
            } else {
                "ru.seasonvar.tv.MainActivity"
            }
            startActivity(Intent().setClassName(packageName, target))
        }
        finish()
    }
}
