package ru.seasonvar.app

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import ru.seasonvar.mobile.MobileRoot
import ru.seasonvar.tv.TvRoot
import ru.seasonvar.tv.app.InterfaceMode
import ru.seasonvar.tv.app.InterfaceModeSettings

class LauncherActivity : ComponentActivity() {
    private var television: TvRoot? = null
    private var mobile: MobileRoot? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        val mode = InterfaceModeSettings.resolved(this)
        if (mode == InterfaceMode.MOBILE) setTheme(ru.seasonvar.mobile.R.style.Theme_SeasonvarMobile)
        super.onCreate(savedInstanceState)
        if (!isTaskRoot && intent.action == Intent.ACTION_MAIN && savedInstanceState == null) {
            finish()
            return
        }
        if (mode == InterfaceMode.TELEVISION) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            television = TvRoot(this).also { it.show() }
        } else {
            mobile = MobileRoot(this).also { it.show() }
        }
    }

    override fun onResume() { super.onResume(); television?.resume(); mobile?.resume() }
    override fun onPause() { television?.pause(); mobile?.pause(); super.onPause() }
    override fun onKeyDown(keyCode: Int, event: KeyEvent) =
        television?.keyDown(keyCode, event) == true || super.onKeyDown(keyCode, event)
    override fun onKeyUp(keyCode: Int, event: KeyEvent) =
        television?.keyUp(keyCode, event) == true || super.onKeyUp(keyCode, event)
}
