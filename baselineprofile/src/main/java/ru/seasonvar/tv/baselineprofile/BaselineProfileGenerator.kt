package ru.seasonvar.tv.baselineprofile

import android.content.Intent
import android.os.Build
import android.view.KeyEvent
import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BaselineProfileGenerator {
    @get:Rule val profile = BaselineProfileRule()
    private val packageName = "ru.seasonvar.tv.baseline"
    private val launcher = "ru.seasonvar.app.LauncherActivity"
    private val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    @Test fun startup() {
        check(Build.MODEL.contains("sdk", true) || Build.HARDWARE.contains("ranchu", true))
        profile.collect(packageName, maxIterations = 5, stableIterations = 2, includeInStartupProfile = true) {
            pressHome()
            startActivityAndWait(Intent().setClassName(packageName, launcher))
        }
    }

    @Test fun cachedPersonalStartup() {
        check(Build.MODEL.contains("sdk", true) || Build.HARDWARE.contains("ranchu", true))
        profile.collect(packageName, maxIterations = 5, stableIterations = 2, includeInStartupProfile = true) {
            pressHome()
            startActivityAndWait(Intent().setClassName(packageName, "ru.seasonvar.tv.baseline.BaselineActivity")
                .putExtra("cached_personal_start", true))
            check(device.wait(Until.hasObject(By.text("Карточка 001")), 10_000)) { "Cached personal cards are missing" }
            check(device.wait(Until.hasObject(By.focused(true).hasDescendant(By.text("На чём остановились"))), 10_000))
            device.pressDPadRight()
            val focusedCard = By.focused(true).hasDescendant(By.text("Карточка 001"))
            check(device.wait(Until.hasObject(focusedCard), 10_000))
            check(device.wait(Until.hasObject(By.textContains("Сохранённые данные")), 10_000))
            device.pressKeyCode(KeyEvent.KEYCODE_F7)
            check(device.wait(Until.hasObject(By.desc("Не удалось проверить вход")), 10_000))
            check(device.hasObject(focusedCard)) { "Personal card lost focus while offline" }
            device.pressKeyCode(KeyEvent.KEYCODE_F8)
            check(device.wait(Until.gone(By.textContains("Сохранённые данные")), 10_000))
            check(device.wait(Until.hasObject(focusedCard), 10_000)) { "Personal card lost focus after confirmation" }
        }
    }

    @Test fun returnFromLauncher() {
        check(Build.MODEL.contains("sdk", true) || Build.HARDWARE.contains("ranchu", true))
        profile.collect(packageName, maxIterations = 5, stableIterations = 2, includeInStartupProfile = false) {
            pressHome()
            startActivityAndWait(Intent().setClassName(packageName, launcher))
            check(device.wait(Until.hasObject(By.focused(true).hasDescendant(By.text("Сегодня"))), 10_000))
            device.pressDPadDown()
            val selected = By.focused(true).hasDescendant(By.text("Обновления"))
            check(device.wait(Until.hasObject(selected), 10_000))

            pressHome()
            val launcherFlags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            device.executeShellCommand("am start -W -a ${Intent.ACTION_MAIN} " +
                "-c ${Intent.CATEGORY_LEANBACK_LAUNCHER} -f $launcherFlags -n $packageName/$launcher")
            check(device.wait(Until.hasObject(selected), 10_000)) { "Launcher return changed the selected section" }
        }
    }

    @Test fun searchNavigation() {
        check(Build.MODEL.contains("sdk", true) || Build.HARDWARE.contains("ranchu", true))
        profile.collect(packageName, maxIterations = 5, stableIterations = 2, includeInStartupProfile = false) {
            pressHome()
            startActivityAndWait(Intent().setClassName(packageName, "ru.seasonvar.tv.baseline.BaselineActivity")
                .putExtra("search", true))
            check(device.wait(Until.hasObject(By.focused(true).hasDescendant(By.text("Сегодня"))), 10_000))
            device.pressDPadUp()
            device.pressDPadCenter()
            val recent = By.focused(true).hasDescendant(By.text("Тестовый запрос"))
            check(device.wait(Until.hasObject(recent), 10_000))
            val clear = By.desc("Очистить строку поиска")
            check(device.hasObject(clear) && device.hasObject(By.desc("Обновить")))
            device.pressBack()
            check(device.wait(Until.gone(recent), 10_000))
            device.pressDPadCenter()
            check(device.wait(Until.hasObject(recent), 10_000))
            device.pressDPadCenter()
            val card = By.focused(true).hasDescendant(By.text("Карточка 001"))
            check(device.wait(Until.hasObject(card), 10_000))
            device.pressDPadUp()
            val field = By.clazz("android.widget.EditText").focused(true)
            check(device.wait(Until.hasObject(field), 10_000))
            device.pressDPadDown()
            check(device.wait(Until.hasObject(card), 10_000))
            device.pressDPadUp()
            device.pressDPadRight()
            check(device.wait(Until.hasObject(By.focused(true).hasDescendant(clear)), 10_000))
            device.pressDPadCenter()
            check(device.wait(Until.hasObject(field), 10_000))
            check(device.wait(Until.gone(By.clazz("android.widget.EditText").text("Тестовый запрос")), 10_000))
            check(device.hasObject(clear) && device.hasObject(By.desc("Обновить")))
            check(device.wait(Until.hasObject(By.text("Тестовый запрос")), 10_000))
        }
    }

    @Test fun navigation() {
        check(Build.MODEL.contains("sdk", true) || Build.HARDWARE.contains("ranchu", true))
        profile.collect(packageName, maxIterations = 5, stableIterations = 2, includeInStartupProfile = false) {
            for (glass in listOf(false, true)) for (grid in listOf(false, true)) {
                pressHome()
                startActivityAndWait(Intent().setClassName(packageName, "ru.seasonvar.tv.baseline.BaselineActivity")
                    .putExtra("glass", glass).putExtra("grid", grid))
                check(device.wait(Until.hasObject(By.text("Карточка 001")), 10_000))
                check(device.wait(Until.hasObject(By.focused(true).hasDescendant(By.text("Топ"))), 10_000))
                device.pressDPadRight()
                check(device.wait(Until.hasObject(By.focused(true).hasDescendant(By.text("Карточка 001"))), 10_000))
                device.pressDPadCenter()
                check(device.wait(Until.hasObject(By.textStartsWith("Прогресс:")), 10_000)) {
                    "Details missing: glass=$glass grid=$grid focus=" + device.findObject(By.focused(true))?.text
                }
                device.pressBack()
                check(device.wait(Until.gone(By.textStartsWith("Прогресс:")), 10_000))
                check(device.wait(Until.hasObject(By.focused(true).hasDescendant(By.text("Карточка 001"))), 10_000))
                repeat(8) { if (grid) device.pressDPadDown() else device.pressDPadRight(); device.waitForIdle(1_000) }
                repeat(8) { if (grid) device.pressDPadUp() else device.pressDPadLeft(); device.waitForIdle(1_000) }
                device.pressBack()
                repeat(4) { device.pressDPadDown(); device.waitForIdle(1_000) }
                repeat(4) { device.pressDPadUp(); device.waitForIdle(1_000) }
            }
        }
    }
}
