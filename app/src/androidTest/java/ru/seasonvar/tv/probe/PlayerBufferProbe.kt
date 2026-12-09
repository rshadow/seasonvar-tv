package ru.seasonvar.tv.probe

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import ru.seasonvar.tv.SeasonvarApplication
import ru.seasonvar.tv.data.SeriesDetailsParser
import ru.seasonvar.tv.data.SeriesEntry
import ru.seasonvar.tv.data.playback.PlaybackRequest
import ru.seasonvar.tv.data.playback.toBundle

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
object PlayerBufferProbe {
    fun run(probe: Instrumentation, args: Bundle) = with(probe) {
        val app = targetContext.applicationContext as SeasonvarApplication
        val result = Bundle()
        val settings = app.appSettings
        val auto = settings.autoNextEnabled.value
        val limit = settings.episodeLimit.value
        val progress = targetContext.getSharedPreferences("playback-progress", Context.MODE_PRIVATE)
        val id = "32752"
        val saved = progress.all.filterKeys { it in listOf("season-$id", "updated-$id", "completed-$id") }
        val artifacts = File(targetContext.getExternalFilesDir("player-probe"), "buffer-" + System.currentTimeMillis())
        var activity: Activity? = null
        fun open(request: PlaybackRequest) {
            val name = if (args.getString("surface") == "mobile") "ru.seasonvar.mobile.MobilePlayerActivity"
                else "ru.seasonvar.tv.ui.player.PlayerActivity"
            activity = startActivitySync(Intent().setClassName(targetContext, name).putExtras(request.toBundle())
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        fun view(root: View): PlayerView? {
            if (root is PlayerView) return root
            if (root is ViewGroup) for (i in 0 until root.childCount) view(root.getChildAt(i))?.let { return it }
            return null
        }
        fun media() = checkNotNull(view(checkNotNull(activity).window.decorView)?.player)
        fun waitUntil(check: () -> Boolean) {
            val end = SystemClock.elapsedRealtime() + 120_000
            while (!check()) { check(SystemClock.elapsedRealtime() < end); Thread.sleep(150) }
        }
        fun playing() = waitUntil {
            var ready = false
            runOnMainSync { ready = view(checkNotNull(activity).window.decorView)?.player?.isPlaying == true }
            ready
        }
        fun capture(name: String) {
            val bmp = checkNotNull(uiAutomation.takeScreenshot())
            File(artifacts, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
        }
        fun stage(name: String) {
            result.putString("phase", name)
            sendStatus(Activity.RESULT_OK, Bundle().apply { putString("phase", name) })
        }
        try {
            check(android.os.Build.MODEL.contains("sdk", true))
            check(artifacts.mkdirs())
            runBlocking { app.applicationScope.coroutineContext[Job]?.cancelAndJoin() }
            val page = "https://seasonvar.ru/serial-32752-Lyubov__smert__i_roboty_psxknda-3-season.html"
            val details = runBlocking { SeriesDetailsParser.parse(app.siteClient.get(page), SeriesEntry(id, page, "Проверка памяти", null, "", "")) }
            val voice = details.translations.first { it.id == "0" }
            val episodes = checkNotNull(voice.episodes)
            val request = PlaybackRequest(id, page, voice.id, episodes.first().id, episodes.first().label, details.entry.title,
                episodes, resumePositionMillis = 300_000, serialId = details.serialId)
            check(settings.episodeLimits.filter { it > 0 }.map { it / (1024 * 1024) } ==
                listOf(32L, 64L, 128L, 256L, 512L, 768L, 1024L))
            settings.setEpisodeLimit(-1)
            check(settings.episodeLimitBytes() == null)
            settings.setEpisodeLimit(0)
            settings.setAutoNextEnabled(false)
            stage("download")
            open(request)
            playing()
            waitUntil {
                var buffered = 0L
                runOnMainSync { buffered = media().totalBufferedDuration }
                result.putLong("buffered_ms", buffered)
                buffered > 50_000
            }
            runOnMainSync { media().pause(); media().seekTo(65_000) }
            Thread.sleep(1500)
            capture("paused")
            runOnMainSync { media().play() }
            playing()
            Thread.sleep(2000)
            capture("playing-a")
            Thread.sleep(2000)
            capture("playing-b")
            runOnMainSync { media().seekTo(media().duration - 15_000) }
            playing()
            Thread.sleep(1500)
            capture("near-end")
            stage("reopen")
            sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            waitUntil { activity?.isDestroyed == true }
            open(request.copy(resumePositionMillis = null))
            playing()
            runOnMainSync { check(media().currentPosition > media().duration - 25_000) }
            capture("reopened")
            runOnMainSync { media().seekTo(media().duration - 1000) }
            waitUntil {
                var ended = false
                runOnMainSync { ended = media().playbackState == Player.STATE_ENDED }
                ended
            }
            stage("replacement")
            runOnMainSync { activity?.finish() }
            waitUntil { activity?.isDestroyed == true }
            settings.setEpisodeLimit(settings.episodeLimits.first { it > 0 })
            open(checkNotNull(request.adjacent(1)))
            playing()
            Thread.sleep(2000)
            capture("replacement-a")
            Thread.sleep(2000)
            capture("replacement-b")
            result.putBoolean("verified", true)
        } catch (e: Throwable) {
            result.putString("error", e.javaClass.simpleName)
            result.putInt("line", e.stackTrace.firstOrNull { "PlayerBufferProbe" in it.className }?.lineNumber ?: 0)
        } finally {
            runOnMainSync { activity?.finish() }
            activity?.let { waitUntil { it.isDestroyed } }
            settings.setEpisodeLimit(limit)
            settings.setAutoNextEnabled(auto)
            progress.edit().apply {
                for (key in listOf("season-$id", "updated-$id", "completed-$id")) when (val value = saved[key]) {
                    is String -> putString(key, value)
                    is Long -> putLong(key, value)
                    is Boolean -> putBoolean(key, value)
                    else -> remove(key)
                }
            }.commit()
            result.putString("artifacts", artifacts.absolutePath)
        }
        finish(if (result.getBoolean("verified")) Activity.RESULT_OK else Activity.RESULT_CANCELED, result)
    }
}
