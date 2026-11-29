package ru.seasonvar.tv.probe

import android.app.Instrumentation
import android.content.pm.ActivityInfo
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import ru.seasonvar.core.R
import ru.seasonvar.mobile.MobileMarksDialog
import ru.seasonvar.mobile.MobileTheme
import ru.seasonvar.tv.SeasonvarApplication
import ru.seasonvar.tv.data.EntrySelection
import ru.seasonvar.tv.data.SeriesEntry
import ru.seasonvar.tv.data.account.AccountListStatus
import ru.seasonvar.tv.data.account.AccountSession
import ru.seasonvar.tv.data.account.AccountUser
import ru.seasonvar.tv.data.account.EpisodeMarkConflict
import ru.seasonvar.tv.data.account.PlaybackMark
import ru.seasonvar.tv.data.account.PlaybackMarkSnapshot
import ru.seasonvar.tv.ui.account.MarkRemovalViewModel
import ru.seasonvar.tv.ui.settings.InterfaceTheme
import java.util.concurrent.atomic.AtomicInteger

internal object MobileMarksProbe {
    fun run(probe: Instrumentation) {
        val ui = UiScreensProbeSession(probe, InterfaceTheme.CLASSIC)
        val app = probe.targetContext.applicationContext as SeasonvarApplication
        ui.execute {
            val entry = SeriesEntry("123", "https://seasonvar.ru/serial-123-Test.html", "Тестовая карточка", 1, "", "",
                initialSelection = EntrySelection(episodeLabel = "3", translationId = "0"))
            val previous = PlaybackMarkSnapshot(mark = PlaybackMark(entry.id, entry.url, "5", "0", 0))
            val session = MutableStateFlow(AccountSession(AccountUser("fixture", "Тест", null), version = 2))
            val modelStore = ViewModelStore()
            val initialStatus = CompletableDeferred<Unit>()
            val removed = AtomicInteger()
            val changed = AtomicInteger()
            val completed = AtomicInteger()
            var status = AccountListStatus.WATCHING
            lateinit var model: MarkRemovalViewModel
            fun click(id: Int) {
                fun button(): AccessibilityNodeInfo? {
                    var node = ui.find(ui.uiAutomation.rootInActiveWindow, ui.text(id), exact = true) ?: return null
                    while (!node.isClickable && node.parent != null) node = node.parent
                    return node.takeIf { it.isClickable && it.isEnabled }
                }
                ui.waitFor { button() != null }
                check(checkNotNull(button()).performAction(AccessibilityNodeInfo.ACTION_CLICK))
                ui.settle()
            }
            fun waitClosed() = ui.waitFor { !model.state.value.visible }
            try {
                ui.setOrientation(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
                ui.main {
                    model = MarkRemovalViewModel(session, remove = { target, version ->
                        check(version == 2L && target.seasonId == entry.id)
                        removed.incrementAndGet()
                    }, onRemoved = {}, loadStatus = { initialStatus.await(); status }, changeStatus = { _, selected, version ->
                        check(version == 2L && selected == AccountListStatus.WANT_TO_WATCH)
                        status = selected
                        changed.incrementAndGet()
                        PlaybackMarkSnapshot(status = selected.code)
                    }, completeEpisode = { mark, version, confirmed ->
                        check(mark.episode == "3" && mark.translationId == "0" && mark.positionSeconds == 0L && version == 2L)
                        if (confirmed == null) throw EpisodeMarkConflict(previous)
                        check(confirmed == previous)
                        completed.incrementAndGet()
                    }).also { modelStore.put("mobile-marks", it) }
                    model.show(entry, fromDetails = true)
                }
                ui.render {
                    val view = model.state.collectAsStateWithLifecycle().value
                    MobileTheme(app) { MobileMarksDialog(view, model) }
                }
                ui.stage("mobile_status_loading")
                ui.waitFor { ui.find(ui.uiAutomation.rootInActiveWindow, ui.text(R.string.mark_list_loading)) != null &&
                    ui.control(ui.text(R.string.mark_list_watching))?.isEnabled != true }
                initialStatus.complete(Unit)
                ui.waitFor { ui.control(ui.text(R.string.mark_list_want))?.isEnabled == true }
                ui.capture("mobile-mark-actions")
                ui.stage("mobile_status_save")
                click(R.string.mark_list_want)
                waitClosed()
                check(changed.get() == 1)
                ui.stage("mobile_episode_confirm")
                ui.main { model.show(entry, fromDetails = true) }
                val markAction = ui.targetContext.getString(R.string.mark_episode_action, "3")
                ui.waitFor { ui.control(markAction)?.isEnabled == true }
                ui.click(markAction)
                ui.waitFor { ui.find(ui.uiAutomation.rootInActiveWindow, ui.text(R.string.mark_episode_replace_question)) != null }
                check(completed.get() == 0)
                ui.capture("mobile-episode-confirm")
                click(R.string.mark_episode_confirm)
                waitClosed()
                check(completed.get() == 1)
                ui.stage("mobile_remove_confirm")
                ui.main { model.show(entry) }
                ui.waitFor { ui.control(ui.text(R.string.mark_remove_from_list))?.isEnabled == true }
                click(R.string.mark_remove_from_list)
                ui.waitFor { ui.find(ui.uiAutomation.rootInActiveWindow, ui.text(R.string.mark_remove_question)) != null }
                check(removed.get() == 0)
                click(R.string.mark_remove_action)
                waitClosed()
                check(removed.get() == 1)
                ui.result.putBoolean("dialogs_verified", true)
                ui.result.putBoolean("fixture_only", true)
                ui.result.putBoolean("script_success", true)
            } finally { ui.main { modelStore.clear() } }
        }
    }
}
