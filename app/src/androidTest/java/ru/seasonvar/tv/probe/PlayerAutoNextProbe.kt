package ru.seasonvar.tv.probe

import ru.seasonvar.core.R as SharedR

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.isActive
import ru.seasonvar.tv.R
import ru.seasonvar.tv.SeasonvarApplication
import ru.seasonvar.tv.data.SeriesDetailsParser
import ru.seasonvar.tv.data.SeriesEntry
import ru.seasonvar.tv.data.playback.PlaybackRequest
import ru.seasonvar.tv.data.playback.playbackRequestFrom
import ru.seasonvar.tv.ui.player.PlayerActivity
import ru.seasonvar.tv.ui.player.PlayerClockPosition
import ru.seasonvar.tv.ui.player.formatPlayerClock
import ru.seasonvar.tv.ui.player.playbackSpeedLabel
import ru.seasonvar.tv.ui.settings.InterfaceTheme
import java.io.File
import java.time.ZoneId

@androidx.annotation.OptIn(UnstableApi::class)
object PlayerAutoNextProbe {
    fun run(probe: Instrumentation, arguments: Bundle) = with(probe) {
        val result = Bundle()
        val app = targetContext.applicationContext as SeasonvarApplication
        // Фоновая задача лент может восстановить аккаунт независимо; проверка не должна отправлять отметки.
        runBlocking { app.applicationScope.coroutineContext[kotlinx.coroutines.Job]?.cancelAndJoin() }
        val preferences = targetContext.getSharedPreferences("playback-progress", Context.MODE_PRIVATE)
        val originalProgress = linkedMapOf<String, String?>()
        val originalTimes = linkedMapOf<String, Long?>()
        val originalCompleted = linkedMapOf<String, Boolean?>()
        fun rememberProgress(id: String) {
            val key = "season-$id"
            if (key !in originalProgress) originalProgress[key] = preferences.getString(key, null)
            if (id !in originalTimes) {
                originalTimes[id] = if (preferences.contains("updated-$id")) preferences.getLong("updated-$id", 0) else null
                originalCompleted[id] = if (preferences.contains("completed-$id")) preferences.getBoolean("completed-$id", false) else null
            }
        }
        var activity: PlayerActivity? = null
        val originalEnabled = app.appSettings.autoNextEnabled.value
        val originalSeasonEnabled = app.appSettings.autoNextSeasonEnabled.value
        val originalClockPosition = app.appSettings.playerClockPosition.value
        val settings = targetContext.getSharedPreferences("interface", Context.MODE_PRIVATE)
        val originalClockValue = settings.getString("player_clock_position", null)
        val originalTheme = app.interfaceThemes.selected.value
        val originalThemeValue = settings.getString("details_appearance", null)
        val originalControls = app.appSettings.showPlayerControls.value
        val hadControlsSetting = settings.contains("show_player_controls")
        var expectedClock: PlayerClockPosition? = null
        val originalProxy = app.networkSettings.configuration.value.proxy
        var proxyChanged = false
        var phase = "metadata"
        fun <T> main(block: () -> T): T {
            var value: Any? = null
            var error: Throwable? = null
            runOnMainSync { try { value = block() } catch (failure: Throwable) { error = failure } }
            error?.let { throw it }
            @Suppress("UNCHECKED_CAST")
            return value as T
        }
        fun waitFor(timeout: Long = 60_000, predicate: () -> Boolean) {
            val end = SystemClock.elapsedRealtime() + timeout
            while (!predicate()) { check(SystemClock.elapsedRealtime() < end); Thread.sleep(100) }
        }
        fun playerView(view: View): PlayerView? {
            if (view is PlayerView) return view
            if (view is ViewGroup) for (index in 0 until view.childCount) playerView(view.getChildAt(index))?.let { return it }
            return null
        }
        fun player(): Player = checkNotNull(playerView(checkNotNull(activity).window.decorView)?.player)
        fun currentEpisode(): String? = main { activity?.intent?.getStringExtra("episode") }
        fun playing(episode: String) = waitFor {
            main { activity?.intent?.getStringExtra("episode") == episode &&
                playerView(checkNotNull(activity).window.decorView)?.player?.let { it.playbackState == Player.STATE_READY && it.isPlaying } == true }
        }
        fun key(code: Int) { sendKeyDownUpSync(code); Thread.sleep(300) }
        fun visibleText(label: String, focusedOnly: Boolean = false): Boolean {
            fun contains(node: android.view.accessibility.AccessibilityNodeInfo?, includeText: Boolean): Boolean {
                node ?: return false
                val matchText = includeText || node.isFocused
                if (matchText && (node.text?.contains(label) == true || node.contentDescription?.contains(label) == true)) return true
                return (0 until node.childCount).any { contains(node.getChild(it), matchText) }
            }
            return contains(uiAutomation.rootInActiveWindow, !focusedOnly)
        }
        fun offer(): Boolean = visibleText(targetContext.getString(SharedR.string.player_season_completed))
        fun endEpisode(next: String? = null) {
            main { val media = player(); check(media.duration > 2000); media.seekTo(media.duration - 250); media.play() }
            if (next == null) waitFor { main { player().playbackState == Player.STATE_ENDED } }
            else waitFor(2000) { currentEpisode() == next }
        }
        val artifacts = File(checkNotNull(targetContext.getExternalFilesDir("player-probe")), "run-" + System.currentTimeMillis())
        fun clockMatches(position: PlayerClockPosition): Boolean {
            val root = uiAutomation.rootInActiveWindow ?: return false
            val clocks = mutableListOf<android.view.accessibility.AccessibilityNodeInfo>()
            val prefix = targetContext.getString(SharedR.string.player_clock_accessibility, "")
            fun collect(node: android.view.accessibility.AccessibilityNodeInfo) {
                if (node.contentDescription?.startsWith(prefix) == true) clocks += node
                for (index in 0 until node.childCount) node.getChild(index)?.let(::collect)
            }
            collect(root)
            if (position == PlayerClockPosition.OFF) return clocks.isEmpty()
            val clock = clocks.singleOrNull() ?: return false
            if (clock.isFocusable || clock.isFocused) return false
            val current = targetContext.getString(SharedR.string.player_clock_accessibility,
                formatPlayerClock(System.currentTimeMillis(), ZoneId.systemDefault()))
            if (clock.contentDescription?.toString() != current) return false
            val screen = Rect().also(root::getBoundsInScreen)
            val bounds = Rect().also(clock::getBoundsInScreen)
            if (bounds.top < screen.top || bounds.bottom > screen.top + screen.height() / 4) return false
            return when (position) {
                PlayerClockPosition.LEFT -> bounds.right < screen.left + screen.width() / 3
                PlayerClockPosition.CENTER -> kotlin.math.abs(bounds.centerX() - screen.centerX()) < screen.width() / 20
                PlayerClockPosition.RIGHT -> bounds.left > screen.left + screen.width() * 2 / 3
                PlayerClockPosition.OFF -> false
            }
        }
        fun capture(name: String) {
            if (name != "failure") expectedClock?.let { position -> waitFor(5000) { clockMatches(position) } }
            check(artifacts.isDirectory || artifacts.mkdirs())
            val bitmap = checkNotNull(uiAutomation.takeScreenshot())
            File(artifacts, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        fun stage(name: String) { phase = name; sendStatus(Activity.RESULT_OK, Bundle().apply { putString("phase", name) }) }
        try {
            check(android.os.Build.MODEL.contains("sdk", true) || android.os.Build.FINGERPRINT.contains("generic"))
            check(!app.applicationScope.isActive)
            if (arguments.getString("proxy-pac") == "true") {
                check(originalProxy != ru.seasonvar.tv.data.network.ProxyConfiguration.Unavailable)
                val selected = app.networkSettings.configuration.value.copy(proxy = ru.seasonvar.tv.data.network.ProxyConfiguration.AntiZapret)
                runBlocking { app.pac.activate(selected) }
                app.networkSettings.setProxy(selected.proxy)
                proxyChanged = true
            }
            arguments.getString("proxy-port")?.let { port ->
                check(originalProxy != ru.seasonvar.tv.data.network.ProxyConfiguration.Unavailable)
                val authenticated = arguments.getString("proxy-auth") == "true"
                app.networkSettings.setProxy(ru.seasonvar.tv.data.network.ProxyConfiguration.Server("10.0.2.2", port.toInt(),
                    if (authenticated) "fixture-user" else "", if (authenticated) "fixture-password" else "",
                    if (arguments.getString("proxy-protocol") == "socks5") ru.seasonvar.tv.data.network.ProxyProtocol.SOCKS5
                    else ru.seasonvar.tv.data.network.ProxyProtocol.HTTP_CONNECT))
                proxyChanged = true
                stage("proxy_tls")
                val clients = ru.seasonvar.tv.data.network.NetworkClients()
                for (bypass in listOf(false, true)) {
                    val config = app.networkSettings.configuration.value.copy(bypassEnabled = bypass)
                    val client = clients.forConfiguration(config)
                    client.newCall(okhttp3.Request.Builder().url("https://cloudflare-dns.com/dns-query").build()).execute().use {
                        check(it.code == 400 && it.handshake != null)
                    }
                    client.connectionPool.evictAll()
                }
                result.putBoolean("proxy_tls_transports_verified", true)
                stage("metadata")
            }
            val page = arguments.getString("page") ?: "https://seasonvar.ru/serial-2779--Naruto_pssrhvg-0-season.html"
            check(page.matches(Regex("https://seasonvar\\.ru/serial-[0-9]+[^/?#]*\\.html")))
            val id = checkNotNull(Regex("/serial-([0-9]+)").find(page)).groupValues[1]
            val details = runBlocking { SeriesDetailsParser.parse(app.siteClient.get(page), SeriesEntry(id, page, "Проверка плеера", null, "", "")) }
            val translation = details.translations.firstOrNull { it.id == "0" && (it.episodes?.size ?: 0) >= 2 }
                ?: details.translations.first { (it.episodes?.size ?: 0) >= 2 }
            val queue = checkNotNull(translation.episodes)
            val episodes = queue.takeLast(2)
            // Simulate a card saved before the final episode was published.
            val request = PlaybackRequest(id, page, translation.id, episodes[0].id, episodes[0].label, details.entry.title, queue.dropLast(1),
                resumePositionMillis = 10_000, seasonNumber = details.entry.season, serialId = details.serialId)
            rememberProgress(id)
            preferences.edit().remove("season-$id").commit()
            result.putBoolean("default_enabled", originalEnabled)
            result.putBoolean("default_season_enabled", originalSeasonEnabled)
            main { app.appSettings.setAutoNextEnabled(true); app.appSettings.setAutoNextSeasonEnabled(false) }
            activity = startActivitySync(PlayerActivity.intent(targetContext, request).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) as PlayerActivity
            stage("first_video"); playing(episodes[0].id)
            check(main { playbackRequestFrom(activity?.intent?.extras)?.episodes == queue })
            result.putBoolean("episode_queue_refreshed", true)
            waitFor { main { player().currentPosition in 10_000..25_000 } }
            result.putBoolean("explicit_resume_verified", true)
            stage("hidden_controls")
            val controlIds = listOf(androidx.media3.ui.R.id.exo_prev, androidx.media3.ui.R.id.exo_play_pause, androidx.media3.ui.R.id.exo_next)
            val rewindButtonIds = listOf(androidx.media3.ui.R.id.exo_rew, androidx.media3.ui.R.id.exo_rew_with_amount)
            val forwardButtonIds = listOf(androidx.media3.ui.R.id.exo_ffwd, androidx.media3.ui.R.id.exo_ffwd_with_amount)
            val timelineId = androidx.media3.ui.R.id.exo_progress
            fun control(id: Int) = checkNotNull(activity).findViewById<View>(id)
            main {
                app.interfaceThemes.select(InterfaceTheme.GLASS)
                app.appSettings.setShowPlayerControls(true)
                playerView(checkNotNull(activity).window.decorView)?.showController()
            }
            waitFor(5000) { main { controlIds.all { control(it).isShown } } }
            check(main { listOf(rewindButtonIds, forwardButtonIds).all { ids -> ids.any { control(it)?.isShown == true } } })
            key(KeyEvent.KEYCODE_MEDIA_PAUSE)
            waitFor(5000) { main { !player().isPlaying } }
            val startPosition = main { player().currentPosition }
            key(KeyEvent.KEYCODE_DPAD_UP)
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            waitFor(5000) { main { player().currentPosition == startPosition + 10_000 } }
            capture("seek-button-forward")
            key(KeyEvent.KEYCODE_DPAD_LEFT)
            key(KeyEvent.KEYCODE_DPAD_LEFT)
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            waitFor(5000) { main { player().currentPosition == startPosition } }
            capture("seek-button-rewind")
            key(KeyEvent.KEYCODE_MEDIA_PLAY)
            playing(episodes[0].id)
            main { playerView(checkNotNull(activity).window.decorView)?.hideController() }
            main { app.appSettings.setShowPlayerControls(false) }
            waitFor(5000) { main { control(timelineId).isShown && (controlIds + rewindButtonIds + forwardButtonIds).none { control(it)?.isShown == true } } }
            stage("hidden_controls_keys")
            key(KeyEvent.KEYCODE_DPAD_CENTER); waitFor(5000) { main { !player().isPlaying } }
            capture("hidden-controls-paused")
            val hiddenPausedAt = main { player().currentPosition }
            key(KeyEvent.KEYCODE_ENTER); playing(episodes[0].id)
            waitFor(5000) { main { player().currentPosition > hiddenPausedAt + 1600 } }
            capture("hidden-controls-playing")
            key(KeyEvent.KEYCODE_SPACE); waitFor(5000) { main { !player().isPlaying } }
            key(KeyEvent.KEYCODE_MEDIA_PLAY); playing(episodes[0].id)
            key(KeyEvent.KEYCODE_MEDIA_PAUSE); waitFor(5000) { main { !player().isPlaying } }
            key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); playing(episodes[0].id)
            stage("hidden_controls_focus")
            key(KeyEvent.KEYCODE_DPAD_UP); waitFor(5000) { main { control(timelineId).hasFocus() } }
            key(KeyEvent.KEYCODE_DPAD_CENTER); waitFor(5000) { main { !player().isPlaying } }
            key(KeyEvent.KEYCODE_ENTER); playing(episodes[0].id)
            key(KeyEvent.KEYCODE_DPAD_DOWN)
            capture("speed-focused")
            val speedTitle = targetContext.getString(SharedR.string.playback_speed_title)
            val speedButton = targetContext.getString(playbackSpeedLabel(app.appSettings.playbackSpeeds.effective(request.serialId)))
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            waitFor(5000) { visibleText(speedTitle) }
            key(KeyEvent.KEYCODE_BACK)
            waitFor(5000) { !visibleText(speedTitle) && visibleText(speedButton, focusedOnly = true) }
            stage("playback_scale_focus")
            val scaleButton = targetContext.getString(SharedR.string.playback_scale_button)
            val scaleTitle = targetContext.getString(SharedR.string.playback_scale_title)
            key(KeyEvent.KEYCODE_DPAD_LEFT)
            waitFor(5000) { visibleText(scaleButton, focusedOnly = true) }
            capture("scale-focused")
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            waitFor(5000) { visibleText(scaleTitle) }
            capture("scale-menu")
            key(KeyEvent.KEYCODE_BACK)
            waitFor(5000) { !visibleText(scaleTitle) && visibleText(scaleButton, focusedOnly = true) }
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            waitFor(5000) { visibleText(speedButton, focusedOnly = true) }
            key(KeyEvent.KEYCODE_DPAD_UP); waitFor(5000) { main { control(timelineId).hasFocus() } }
            result.putBoolean("playback_scale_navigation_verified", true)
            key(KeyEvent.KEYCODE_DPAD_UP); waitFor(5000) { main { !control(timelineId).hasFocus() } }
            main {
                app.interfaceThemes.select(originalTheme)
                app.appSettings.setShowPlayerControls(true)
            }
            result.putBoolean("hidden_controls_verified", true)
            stage("clock_positions")
            PlayerClockPosition.entries.forEach { position ->
                main { app.appSettings.setPlayerClockPosition(position) }
                expectedClock = position
                waitFor(5000) { clockMatches(position) }
                capture("clock-" + position.storageId)
                key(KeyEvent.KEYCODE_DPAD_CENTER)
                waitFor(5000) { main { !player().isPlaying } }
                capture("clock-" + position.storageId + "-title")
                key(KeyEvent.KEYCODE_DPAD_CENTER)
                playing(episodes[0].id)
            }
            result.putBoolean("clock_positions_verified", true)
            Thread.sleep(2500); capture("01-first-a"); Thread.sleep(2000); capture("02-first-b")
            stage("pause_seek")
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            waitFor(5000) { main { !player().isPlaying } }
            val paused = main { player().currentPosition }
            capture("03-paused-a"); Thread.sleep(1000); capture("04-paused-b")
            check(kotlin.math.abs(main { player().currentPosition } - paused) < 250)
            stage("seek_acceleration")
            main {
                val media = player()
                val screen = checkNotNull(activity)
                val downTime = SystemClock.uptimeMillis() - 6000
                val middle = media.duration / 2
                check(middle > 80_000)
                for (code in listOf(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_LEFT,
                        KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_MEDIA_REWIND)) {
                    val direction = if (code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_MEDIA_REWIND) -1 else 1
                    val holds = listOf(0L to 10_000L, 1999L to 10_000L, 2000L to 20_000L,
                        3999L to 20_000L, 4000L to 40_000L, 5999L to 40_000L, 6000L to 80_000L)
                    holds.forEachIndexed { index, (held, step) ->
                        media.seekTo(middle)
                        screen.dispatchKeyEvent(KeyEvent(downTime, downTime + held, KeyEvent.ACTION_DOWN, code, index))
                        check(media.currentPosition == middle + direction * step)
                    }
                    val beforeRelease = media.currentPosition
                    screen.dispatchKeyEvent(KeyEvent(downTime, downTime + 6000, KeyEvent.ACTION_UP, code, 0))
                    check(media.currentPosition == beforeRelease)
                    screen.dispatchKeyEvent(KeyEvent(downTime + 6000, downTime + 6000, KeyEvent.ACTION_DOWN, code, 0))
                    check(media.currentPosition == beforeRelease + direction * 10_000L)
                    screen.dispatchKeyEvent(KeyEvent(downTime + 6000, downTime + 6000, KeyEvent.ACTION_UP, code, 0))
                }
                media.seekTo(paused)
            }
            result.putBoolean("seek_acceleration_verified", true)
            stage("seek_keyboard_pulses")
            var pulseStart = 0L
            var pulseCount = 0
            do {
                val middle = main { player().duration / 2 }
                main { player().seekTo(middle) }
                val now = SystemClock.uptimeMillis()
                if (pulseCount == 0) pulseStart = now
                val elapsed = now - pulseStart
                val step = when {
                    elapsed >= 6000 -> 80_000L
                    elapsed >= 4000 -> 40_000L
                    elapsed >= 2000 -> 20_000L
                    else -> 10_000L
                }
                check(uiAutomation.injectInputEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, 0), true))
                check(uiAutomation.injectInputEvent(KeyEvent(now, now + 1, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_RIGHT, 0), true))
                check(main { player().currentPosition } == middle + step)
                pulseCount++
                waitFor(1000) { SystemClock.uptimeMillis() - now >= 84 }
            } while (SystemClock.uptimeMillis() - pulseStart < 6200)
            check(pulseCount > 30)
            waitFor(1000) { SystemClock.uptimeMillis() - pulseStart >= 6500 }
            val beforeFreshPress = main { player().currentPosition }
            key(KeyEvent.KEYCODE_DPAD_LEFT)
            check(main { player().currentPosition } == beforeFreshPress - 10_000)
            result.putBoolean("seek_keyboard_pulses_verified", true)
            key(KeyEvent.KEYCODE_DPAD_CENTER); playing(episodes[0].id)
            val beforeSeek = main { player().currentPosition }
            key(KeyEvent.KEYCODE_DPAD_RIGHT); playing(episodes[0].id)
            check(main { player().currentPosition } > beforeSeek + 5000); capture("05-forward")
            val forward = main { player().currentPosition }
            key(KeyEvent.KEYCODE_DPAD_LEFT); playing(episodes[0].id)
            check(main { player().currentPosition } < forward - 5000); capture("06-rewind")
            stage("automatic_next"); endEpisode(episodes[1].id); playing(episodes[1].id)
            check(!offer())
            Thread.sleep(2000); capture("08-auto-next-a"); Thread.sleep(2000); capture("09-auto-next-b")
            result.putBoolean("automatic_next", true)
            stage("manual_previous_and_disabled")
            key(KeyEvent.KEYCODE_MEDIA_PREVIOUS); playing(episodes[0].id); Thread.sleep(2000); capture("10-previous")
            main { app.appSettings.setAutoNextEnabled(false) }
            endEpisode(); Thread.sleep(6000)
            check(!offer() && currentEpisode() == episodes[0].id)
            result.putBoolean("disabled_stays", true)
            stage("manual_next_and_last")
            main { app.appSettings.setAutoNextEnabled(true) }
            key(KeyEvent.KEYCODE_MEDIA_NEXT); playing(episodes[1].id); Thread.sleep(2000); capture("11-manual-next-a"); Thread.sleep(2000); capture("12-manual-next-b")
            endEpisode(); Thread.sleep(6000)
            check(currentEpisode() == episodes[1].id)
            check(offer())
            check(visibleText(targetContext.getString(SharedR.string.player_auto_next_close), focusedOnly = true))
            capture("13-last-episode")
            result.putBoolean("last_stays", true)
            stage("return")
            key(KeyEvent.KEYCODE_DPAD_CENTER); waitFor(5000) { main { activity?.isDestroyed == true } }
            result.putBoolean("last_closes", true)
            activity = startActivitySync(PlayerActivity.intent(targetContext, request).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) as PlayerActivity
            playing(episodes[0].id); key(KeyEvent.KEYCODE_BACK)
            waitFor(5000) { main { activity?.isDestroyed == true } }
            stage("season_disabled")
            val seasonPage = checkNotNull(arguments.getString("season-page"))
            check(seasonPage.matches(Regex("https://seasonvar\\.ru/serial-[0-9]+[^/?#]*\\.html")))
            val seasonId = checkNotNull(Regex("/serial-([0-9]+)").find(seasonPage)).groupValues[1]
            val seasonDetails = runBlocking { app.repository.details(SeriesEntry(seasonId, seasonPage, "Проверка перехода сезонов", null, "", ""), force = true) }
            val seasonVoice = seasonDetails.translations.first { it.id == "0" && !it.episodes.isNullOrEmpty() }
            val seasonEpisodes = checkNotNull(seasonVoice.episodes)
            val last = seasonEpisodes.last()
            val seasonRequest = PlaybackRequest(seasonId, seasonPage, seasonVoice.id, last.id, last.label,
                seasonDetails.entry.title, seasonEpisodes, resumePositionMillis = 0, seasonNumber = seasonDetails.entry.season,
                canChooseSeason = seasonDetails.seasons.size > 1)
            val nextSeason = checkNotNull(runBlocking { app.nextSeasons.next(seasonRequest) })
            rememberProgress(seasonId); rememberProgress(nextSeason.seasonId)
            main { app.appSettings.setAutoNextEnabled(false); app.appSettings.setAutoNextSeasonEnabled(false) }
            activity = startActivitySync(PlayerActivity.intent(targetContext, seasonRequest).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) as PlayerActivity
            playing(last.id); endEpisode(); waitFor(5000) { offer() }
            check(main { activity?.intent?.getStringExtra("season") } == seasonId)
            waitFor(5000) { visibleText(targetContext.getString(SharedR.string.player_choose_season), focusedOnly = true) }
            capture("season-disabled")
            result.putBoolean("season_disabled_stays", true)
            key(KeyEvent.KEYCODE_BACK); waitFor(5000) { main { activity?.isDestroyed == true } }
            stage("automatic_season")
            main { app.appSettings.setAutoNextSeasonEnabled(true) }
            activity = startActivitySync(PlayerActivity.intent(targetContext, seasonRequest).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) as PlayerActivity
            playing(last.id)
            main { player().seekTo(60_000L.coerceAtMost(player().duration / 3)) }
            playing(last.id); Thread.sleep(2000); capture("18-previous-season-a"); Thread.sleep(2000); capture("19-previous-season-b")
            main { val media = player(); media.seekTo(media.duration - 250); media.play() }
            waitFor(120_000) { main { activity?.intent?.getStringExtra("season") == nextSeason.seasonId } }
            playing(nextSeason.episodeId); check(!offer())
            check(main { player().currentPosition } < 20_000)
            Thread.sleep(2500); capture("14-next-season-a"); Thread.sleep(2500); capture("15-next-season-b")
            result.putBoolean("automatic_season", true)
            key(KeyEvent.KEYCODE_DPAD_CENTER); waitFor(5000) { main { !player().isPlaying } }
            val seasonTitle = targetContext.getString(SharedR.string.player_title_with_season,
                nextSeason.title, checkNotNull(nextSeason.seasonNumber), nextSeason.episodeLabel)
            check(visibleText(seasonTitle))
            check(main { activity?.intent?.getIntExtra("season_number", -1) } == nextSeason.seasonNumber)
            result.putBoolean("season_title_verified", true)
            capture("16-season-paused")
            key(KeyEvent.KEYCODE_DPAD_CENTER); playing(nextSeason.episodeId)
            val seasonPosition = main { player().currentPosition }
            repeat(6) { key(KeyEvent.KEYCODE_DPAD_RIGHT) }; playing(nextSeason.episodeId)
            check(main { player().currentPosition } > seasonPosition + 50_000)
            Thread.sleep(2000); capture("17-season-seek"); Thread.sleep(2000); capture("20-season-after-seek")
            result.putBoolean("season_pause_seek", true)
            key(KeyEvent.KEYCODE_BACK); waitFor(5000) { main { activity?.isDestroyed == true } }
            check(!app.applicationScope.isActive && app.account.marksRevision.value == 0L && app.account.historyRevision.value == 0L)
            result.putBoolean("no_account_marks_written", true)
            result.putBoolean("script_success", true)
        } catch (error: Throwable) {
            runCatching { capture("failure") }
            result.putString("activity_state", main { activity?.lifecycle?.currentState?.name ?: "NONE" })
            result.putBoolean("offer_visible", offer())
            result.putBoolean("script_success", false)
            result.putString("failure_type", error.javaClass.simpleName)
            error.stackTrace.firstOrNull { it.className.startsWith("ru.seasonvar.tv") }?.let {
                result.putString("failure_origin", it.className.substringAfterLast('.').replace('$', '_') + ":" + it.lineNumber)
            }
            result.putString("phase", phase)
        } finally {
            main { activity?.finish() }
            if (proxyChanged) {
                app.networkSettings.setProxy(originalProxy)
                result.putBoolean("proxy_settings_restored", app.networkSettings.configuration.value.proxy == originalProxy)
            }
            activity?.let { runCatching { waitFor(5000) { main { it.isDestroyed } } } }
            originalProgress.forEach { (name, value) ->
                preferences.edit().apply { if (value == null) remove(name) else putString(name, value) }.commit()
            }
            preferences.edit().apply {
                originalTimes.forEach { (id, value) -> if (value == null) remove("updated-$id") else putLong("updated-$id", value) }
                originalCompleted.forEach { (id, value) -> if (value == null) remove("completed-$id") else putBoolean("completed-$id", value) }
            }.commit()
            result.putBoolean("position_restored", originalProgress.all { (name, value) -> preferences.getString(name, null) == value })
            main {
                app.appSettings.setAutoNextEnabled(originalEnabled)
                app.appSettings.setAutoNextSeasonEnabled(originalSeasonEnabled)
                app.appSettings.setPlayerClockPosition(originalClockPosition)
                app.interfaceThemes.select(originalTheme)
                app.appSettings.setShowPlayerControls(originalControls)
            }
            val saved = settings.edit().putBoolean("auto_next_episode", originalEnabled)
                .putBoolean("auto_next_season", originalSeasonEnabled).apply {
                    putString("details_appearance", originalThemeValue)
                    if (originalClockValue == null) remove("player_clock_position")
                    else putString("player_clock_position", originalClockValue)
                    if (!hadControlsSetting) remove("show_player_controls")
                }.commit()
            result.putBoolean("clock_setting_restored", saved && settings.getString("player_clock_position", null) == originalClockValue &&
                app.appSettings.playerClockPosition.value == originalClockPosition)
            result.putBoolean("settings_restored", saved && settings.getBoolean("auto_next_episode", !originalEnabled) == originalEnabled &&
                settings.getBoolean("auto_next_season", !originalSeasonEnabled) == originalSeasonEnabled &&
                settings.contains("show_player_controls") == hadControlsSetting &&
                settings.getBoolean("show_player_controls", true) == originalControls)
            result.putString("artifacts", artifacts.absolutePath)
        }
        finish(if (result.getBoolean("script_success")) Activity.RESULT_OK else Activity.RESULT_CANCELED, result)
    }
}
