package ru.seasonvar.tv.ui.player

import ru.seasonvar.core.R as SharedR
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.focusable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import ru.seasonvar.tv.BuildConfig
import ru.seasonvar.tv.R
import ru.seasonvar.tv.ui.ShortMessageEffect
import ru.seasonvar.tv.SeasonvarApplication
import ru.seasonvar.tv.data.playback.markOwner
import ru.seasonvar.tv.data.playback.MarkEvent
import ru.seasonvar.tv.data.playback.MarkSyncPhase
import ru.seasonvar.tv.data.playback.PlaybackRequest
import ru.seasonvar.tv.data.playback.PlaybackSession
import ru.seasonvar.tv.data.playback.navigationResult
import ru.seasonvar.tv.data.playback.playbackRequestFrom
import ru.seasonvar.tv.data.playback.toBundle
import ru.seasonvar.tv.data.playback.PlaybackSpeed
import ru.seasonvar.tv.ui.SettingsChoiceDialog
import ru.seasonvar.tv.ui.ThemeButton
import ru.seasonvar.tv.ui.theme.SeasonvarTheme
import ru.seasonvar.tv.ui.theme.playerInterfaceTheme

@androidx.annotation.OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {
    private val speedFocus = FocusRequester()
    private var speedFocused = false
    private var restoreSpeedFocus by mutableStateOf(false)
    private var speedMenuOpen by mutableStateOf(false)
    private var navigatingControls = false
    private val seekKeys by lazy {
        SeekKeySequence(resources.getInteger(R.integer.seasonvar_player_seek_pulse_gap_ms).toLong(),
            resources.getInteger(R.integer.seasonvar_player_seek_pulse_duration_ms).toLong())
    }
    private var controlsVisible by mutableStateOf(false)
    private var view: PlayerView? = null
    private val container get() = application as SeasonvarApplication
    private val session by lazy {
        PlaybackSession(this, container, lifecycleScope,
            resources.getInteger(SharedR.integer.seasonvar_player_seek_ms).toLong(),
            resources.getInteger(SharedR.integer.seasonvar_player_progress_interval_ms).toLong(),
            { lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }, ::detachPlayerView,
            trace = ::trace, onRequestChanged = { intent = intent(this, it) })
    }
    private val request get() = session.state.value.request
    private val playback get() = session.state.value.player
    private val failure get() = session.state.value.failure
    private val completionVisible get() = session.state.value.completionVisible
    private val seasonTransitionPending get() = session.state.value.seasonTransitionPending

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initial = playbackRequestFrom(savedInstanceState ?: intent.extras)
        if (initial == null) { finish(); return }
        session.restore(initial, savedInstanceState?.getBoolean("history_submitted") ?: false)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (speedMenuOpen) closeSpeedMenu() else finish() }
        })
        setContent {
            val playbackState by session.state.collectAsStateWithLifecycle()
            val request = playbackState.request
            val playback = playbackState.player
            val controlsPlayer = remember(playback) {
                if (playback != null && request != null) EpisodeControlsPlayer(playback, request, ::switchEpisode) else null
            }
            val failure = playbackState.failure
            val loading = playbackState.loading
            val completionVisible = playbackState.completionVisible
            val seasonTransitionPending = playbackState.seasonTransitionPending
            val currentSpeed = playbackState.speed
            val interfaceTheme by container.interfaceSettings.interfaceTheme.collectAsStateWithLifecycle()
            val fontSize by container.appSettings.fontSize.collectAsStateWithLifecycle()
            val playerTheme = remember(interfaceTheme, LocalConfiguration.current) {
                playerInterfaceTheme(this@PlayerActivity, interfaceTheme)
            }
            SeasonvarTheme(playerTheme, fontSize) {
                val appearance = SeasonvarTheme.playerAppearance
                val d = SeasonvarTheme.dimensions
                val markSync by container.accountMarks.state.collectAsStateWithLifecycle()
                val accountSession by container.account.session.collectAsStateWithLifecycle()
                val clockPosition by container.appSettings.playerClockPosition.collectAsStateWithLifecycle()
                val showPlayerControls by container.appSettings.showPlayerControls.collectAsStateWithLifecycle()
                val syncMessage = when {
                    accountSession.expired -> SharedR.string.account_expired
                    markSync.owner != markOwner(accountSession.user) -> null
                    markSync.phase == MarkSyncPhase.RETRYING -> SharedR.string.player_progress_sync_retry
                    markSync.phase == MarkSyncPhase.FAILED -> SharedR.string.player_progress_sync_error
                    else -> null
                }
                ShortMessageEffect(syncMessage?.let { stringResource(it) })
                val retry = remember { FocusRequester() }
                val surface = remember { FocusRequester() }
                val cancelNext = remember { FocusRequester() }
                Box(Modifier.fillMaxSize().background(appearance.background)
                    .focusRequester(surface).onPreviewKeyEvent { handlePlaybackKey(it.nativeKeyEvent) }.focusable()) {
                    AndroidView(factory = { context ->
                        object : PlayerView(context) {
                            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                                val handled = handlePlaybackKey(event) || super.dispatchKeyEvent(event)
                                if (navigatingControls) traceControls()
                                return handled
                            }
                        }.apply {
                            setShowRewindButton(false)
                            setShowFastForwardButton(false)
                            findViewById<View>(androidx.media3.ui.R.id.exo_settings)?.visibility = View.GONE
                            controllerShowTimeoutMs = resources.getInteger(R.integer.seasonvar_player_controls_timeout_ms)
                            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                            findViewById<View>(androidx.media3.ui.R.id.exo_prev)?.contentDescription = getString(SharedR.string.player_previous_episode)
                            findViewById<View>(androidx.media3.ui.R.id.exo_next)?.contentDescription = getString(SharedR.string.player_next_episode)
                            setControllerVisibilityListener(PlayerView.ControllerVisibilityListener {
                                if (it == View.VISIBLE && completionVisible) hideController()
                                else {
                                    controlsVisible = it == View.VISIBLE
                                    if (!controlsVisible && navigatingControls) {
                                        navigatingControls = false
                                        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                                        requestFocus()
                                    }
                                }
                            })
                            view = this
                        }
                    }, update = { native ->
                        applyPlayerAppearance(native, appearance)
                        native.setShowNextButton(showPlayerControls)
                        native.setShowPreviousButton(showPlayerControls)
                        native.findViewById<View>(androidx.media3.ui.R.id.exo_play_pause)?.visibility =
                            if (showPlayerControls) View.VISIBLE else View.GONE
                        if (native.player !== controlsPlayer) {
                            native.player = controlsPlayer
                            if (controlsPlayer != null) native.requestFocus()
                        }
                        native.useController = failure == null && !completionVisible && !seasonTransitionPending
                        native.isFocusable = failure == null && !completionVisible && !seasonTransitionPending
                    }, modifier = Modifier.fillMaxSize())
                    Column(
                        Modifier.align(Alignment.TopStart).fillMaxWidth().padding(d.spacingLarge),
                    ) {
                        val titleVisible = controlsVisible || loading || failure != null
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                            if (clockPosition == PlayerClockPosition.LEFT) {
                                PlayerClock(clockPosition, Modifier.alignByBaseline())
                                if (titleVisible) Spacer(Modifier.width(d.spacingMedium))
                            }
                            if (titleVisible) {
                                val selected = checkNotNull(request)
                                val title = selected.seasonNumber?.let { season ->
                                    stringResource(SharedR.string.player_title_with_season, selected.title, season, selected.episodeLabel)
                                } ?: stringResource(SharedR.string.player_title, selected.title, selected.episodeLabel)
                                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f).alignByBaseline().then(
                                        if (clockPosition == PlayerClockPosition.CENTER || clockPosition == PlayerClockPosition.RIGHT)
                                            Modifier.padding(end = d.spacingMedium) else Modifier),
                                    color = MaterialTheme.colorScheme.onBackground,
                                    style = MaterialTheme.typography.titleMedium)
                            } else Spacer(Modifier.weight(1f))
                            if (clockPosition == PlayerClockPosition.CENTER || clockPosition == PlayerClockPosition.RIGHT) {
                                PlayerClock(clockPosition, Modifier.alignByBaseline())
                            }
                            if (clockPosition == PlayerClockPosition.CENTER) Spacer(Modifier.weight(1f))
                        }
                    }
                    if (controlsVisible && failure == null && !completionVisible && !seasonTransitionPending) {
                        ThemeButton(stringResource(playbackSpeedLabel(currentSpeed)), {
                            view?.controllerShowTimeoutMs = 0
                            speedMenuOpen = true
                        }, Modifier.align(Alignment.BottomEnd).padding(d.spacingSmall)
                            .height(d.headerButtonSize).focusRequester(speedFocus)
                            .onFocusChanged {
                                speedFocused = it.isFocused
                                if (it.isFocused) {
                                    navigatingControls = true
                                    view?.showController()
                                }
                            }.focusProperties {
                                left = FocusRequester.Cancel; right = FocusRequester.Cancel
                                down = FocusRequester.Cancel
                            }, enabled = !request?.serialId.isNullOrBlank() && playback != null,
                            showOutline = false)
                    }
                    if (completionVisible) {
                        Column(Modifier.align(Alignment.BottomEnd).padding(d.spacingLarge).width(d.playerAutoNextWidth)
                            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(d.cardCornerRadius))
                            .padding(d.spacingMedium), verticalArrangement = Arrangement.spacedBy(d.spacingSmall)) {
                            Text(stringResource(SharedR.string.player_auto_next_none),
                                color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium)
                            ThemeButton(stringResource(SharedR.string.player_auto_next_close), { finish() },
                                Modifier.focusRequester(cancelNext).focusProperties {
                                    left = FocusRequester.Cancel; right = FocusRequester.Cancel
                                    up = FocusRequester.Cancel; down = FocusRequester.Cancel
                                })
                        }
                    }
                    if (loading || failure != null) Column(Modifier.align(Alignment.Center).padding(d.spacingLarge),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(d.spacingMedium)) {
                        Text(stringResource(failure ?: SharedR.string.player_loading), color = MaterialTheme.colorScheme.onBackground,
                            style = MaterialTheme.typography.titleLarge)
                        if (failure != null) Row(horizontalArrangement = Arrangement.spacedBy(d.spacingSmall)) {
                            if (request?.adjacent(-1) != null) ThemeButton(stringResource(SharedR.string.player_previous_episode),
                                { switchEpisode(-1) }, Modifier.height(d.headerButtonSize))
                            ThemeButton(stringResource(SharedR.string.retry), { retryPlayback() },
                                Modifier.focusRequester(retry).height(d.headerButtonSize))
                            if (request?.adjacent(1) != null) ThemeButton(stringResource(SharedR.string.player_next_episode),
                                { switchEpisode(1) }, Modifier.height(d.headerButtonSize))
                        }
                    }
                }
                LaunchedEffect(playback, failure, completionVisible) {
                    if (completionVisible) {
                        navigatingControls = false
                        view?.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                        view?.hideController()
                        repeat(2) { withFrameNanos { } }
                        cancelNext.requestFocus()
                    }
                    else if (failure == null) { withFrameNanos { }; surface.requestFocus() }
                }
                LaunchedEffect(restoreSpeedFocus) {
                    if (restoreSpeedFocus) {
                        repeat(2) { withFrameNanos { } }
                        if (controlsVisible && failure == null && !completionVisible && !seasonTransitionPending) {
                            speedFocus.requestFocus()
                        }
                        restoreSpeedFocus = false
                    }
                }
                if (speedMenuOpen) {
                    val speeds = container.appSettings.playbackSpeeds
                    val defaultSpeed by speeds.defaultSpeed.collectAsStateWithLifecycle()
                    SettingsChoiceDialog<PlaybackSpeed?>(SharedR.string.playback_speed_title,
                        listOf(null) + PlaybackSpeed.entries, speeds.overrideFor(request?.serialId),
                        label = { playbackSpeedLabel(it ?: defaultSpeed) },
                        textLabel = { speed -> speed?.let { getString(playbackSpeedLabel(it)) }
                            ?: getString(SharedR.string.playback_speed_inherit, getString(playbackSpeedLabel(defaultSpeed))) },
                        onSelect = { speed ->
                            session.chooseSpeed(speed)
                            closeSpeedMenu()
                        }, onClose = ::closeSpeedMenu, onBack = ::closeSpeedMenu, onInteraction = {})
                }
                LaunchedEffect(failure) {
                    if (failure != null) { repeat(2) { withFrameNanos { } }; retry.requestFocus() }
                }
            }
        }
    }

    private fun closeSpeedMenu() {
        speedMenuOpen = false
        restoreSpeedFocus = true
        view?.controllerShowTimeoutMs = resources.getInteger(R.integer.seasonvar_player_controls_timeout_ms)
        view?.showController()
    }

    override fun onStart() {
        super.onStart()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        session.prepare()
    }

    private fun switchEpisode(direction: Int) = session.switchEpisode(direction)
    private fun retryPlayback() = session.retry()

    private fun detachPlayerView() {
        speedMenuOpen = false
        restoreSpeedFocus = false
        view?.controllerShowTimeoutMs = resources.getInteger(R.integer.seasonvar_player_controls_timeout_ms)
        seekKeys.reset()
        navigatingControls = false
        view?.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        view?.player = null
    }

    override fun onPause() {
        seekKeys.reset()
        session.pause()
        super.onPause()
    }

    override fun onStop() {
        session.stop()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        container.homeChannels.requestRefresh()
        super.onStop()
    }

    override fun finish() {
        session.cancelAutoNext()
        session.savePosition(MarkEvent.STOP)
        request?.let { setResult(RESULT_OK, it.navigationResult().toIntent()) }
        super.finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        request?.let { outState.putAll(it.toBundle()) }
        outState.putBoolean("history_submitted", session.historySubmitted)
        super.onSaveInstanceState(outState)
    }

    private fun handlePlaybackKey(event: KeyEvent): Boolean {
        if (speedMenuOpen) return false
        val seekKey = event.keyCode in setOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)
        if (seekKey && event.action == KeyEvent.ACTION_UP) {
            seekKeys.up(event.keyCode, event.eventTime, event.isCanceled)
        } else if (!seekKey && event.action == KeyEvent.ACTION_DOWN) {
            seekKeys.reset()
        }
        if (event.keyCode in setOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_ESCAPE)) {
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) finish()
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_MEDIA_NEXT || event.keyCode == KeyEvent.KEYCODE_MEDIA_PREVIOUS) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                switchEpisode(if (event.keyCode == KeyEvent.KEYCODE_MEDIA_NEXT) 1 else -1)
            }
            return true
        }
        if (completionVisible && event.keyCode in setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)) return false
        if (seasonTransitionPending && failure == null) return true
        val player = playback
        if (player != null && failure == null) {
            val showPlayerControls = container.appSettings.showPlayerControls.value
            if (!navigatingControls && event.keyCode in setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN)) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    navigatingControls = true
                    view?.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
                    view?.showController()
                    val target = if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN || !showPlayerControls)
                        androidx.media3.ui.R.id.exo_progress else androidx.media3.ui.R.id.exo_play_pause
                    view?.findViewById<View>(target)?.requestFocus()
                    traceControls()
                }
                return true
            }
            if (navigatingControls && event.keyCode in setOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN)) {
                if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                    val timelineFocused = view?.findFocus()?.id == androidx.media3.ui.R.id.exo_progress
                    view?.showController()
                    if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && (timelineFocused || speedFocused)) {
                        if (!request?.serialId.isNullOrBlank()) speedFocus.requestFocus()
                    } else if (!showPlayerControls && timelineFocused) {
                        navigatingControls = false
                        view?.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                        view?.requestFocus()
                    } else {
                        val target = if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN || speedFocused || !showPlayerControls)
                            androidx.media3.ui.R.id.exo_progress else androidx.media3.ui.R.id.exo_play_pause
                        view?.findViewById<View>(target)?.requestFocus()
                    }
                }
                return true
            }
            val controlsHandleKey = when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> true
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> showPlayerControls || speedFocused
                else -> false
            }
            if (navigatingControls && controlsHandleKey) {
                if (event.action == KeyEvent.ACTION_DOWN) view?.showController()
                return false
            }
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_SPACE,
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                    if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                        val play = when (event.keyCode) {
                            KeyEvent.KEYCODE_MEDIA_PLAY -> true
                            KeyEvent.KEYCODE_MEDIA_PAUSE -> false
                            else -> !player.playWhenReady
                        }
                        if (play) player.play()
                        else if (player.playWhenReady) { player.pause(); session.savePosition(MarkEvent.PAUSE) }
                        view?.showController()
                        trace("toggle playing=" + player.playWhenReady)
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
                KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                    if (event.action == KeyEvent.ACTION_DOWN) {
                        val heldMs = seekKeys.down(event.keyCode, event.eventTime, event.repeatCount)
                        val step = acceleratedSeekStep(
                            heldMs = heldMs,
                            initialStepMs = resources.getInteger(SharedR.integer.seasonvar_player_seek_ms),
                            doublingIntervalMs = resources.getInteger(R.integer.seasonvar_player_seek_doubling_ms),
                            maxStepMs = resources.getInteger(R.integer.seasonvar_player_seek_max_ms),
                        )
                        val backwards = event.keyCode in setOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND)
                        val maximum = if (player.duration > 0) player.duration else Long.MAX_VALUE
                        player.seekTo((player.currentPosition + if (backwards) -step else step).coerceIn(0, maximum))
                        view?.showController()
                        trace("seek positionMs=" + player.currentPosition)
                    }
                    return true
                }
            }
        }
        return false
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        handlePlaybackKey(event) || super.onKeyDown(keyCode, event)

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) seekKeys.reset()
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        handlePlaybackKey(event) || super.onKeyUp(keyCode, event)

    private fun traceControls() {
        if (!BuildConfig.DEBUG) return
        val focus = if (speedFocused) "speed" else when (view?.findFocus()?.id) {
            androidx.media3.ui.R.id.exo_progress -> "timeline"
            androidx.media3.ui.R.id.exo_prev -> "previous"
            androidx.media3.ui.R.id.exo_next -> "next"
            androidx.media3.ui.R.id.exo_play_pause -> "play_pause"
            androidx.media3.ui.R.id.exo_rew -> "rewind"
            androidx.media3.ui.R.id.exo_ffwd -> "forward"
            else -> "video"
        }
        trace("controls previous=" + (view?.findViewById<View>(androidx.media3.ui.R.id.exo_prev)?.isEnabled == true) +
            " next=" + (view?.findViewById<View>(androidx.media3.ui.R.id.exo_next)?.isEnabled == true) + " focus=" + focus)
    }

    private fun trace(message: String) { if (BuildConfig.DEBUG) android.util.Log.d("SeasonvarPlayback", message) }

    companion object {
        fun intent(context: Context, request: PlaybackRequest): Intent =
            Intent(context, PlayerActivity::class.java).putExtras(request.toBundle())
    }
}
