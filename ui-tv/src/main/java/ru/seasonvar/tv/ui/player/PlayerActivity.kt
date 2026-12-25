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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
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
import ru.seasonvar.tv.data.playback.MarkEvent
import ru.seasonvar.tv.data.playback.PlaybackRequest
import ru.seasonvar.tv.data.playback.PlaybackScale
import ru.seasonvar.tv.data.playback.PlaybackSession
import ru.seasonvar.tv.data.playback.navigationResult
import ru.seasonvar.tv.data.playback.playbackRequestFrom
import ru.seasonvar.tv.data.playback.toBundle
import ru.seasonvar.tv.data.playback.PlaybackSpeed
import ru.seasonvar.tv.ui.SettingsChoiceDialog
import ru.seasonvar.tv.ui.ThemeButton
import ru.seasonvar.tv.ui.theme.SeasonvarTheme

@androidx.annotation.OptIn(UnstableApi::class)
class PlayerActivity : ComponentActivity() {
    private enum class PlayerMenu { SPEED, SCALE }

    private val speedFocus = FocusRequester()
    private val scaleFocus = FocusRequester()
    private var focusedButton: PlayerMenu? = null
    private var restoreMenuFocus by mutableStateOf<PlayerMenu?>(null)
    private var openMenu by mutableStateOf<PlayerMenu?>(null)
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
            override fun handleOnBackPressed() { if (openMenu != null) closeMenu() else finish() }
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
            val currentSpeed = playbackState.speed
            val interfaceTheme by container.interfaceThemes.selected.collectAsStateWithLifecycle()
            val fontSize by container.appSettings.fontSize.collectAsStateWithLifecycle()
            SeasonvarTheme(interfaceTheme, fontSize, player = true) {
                val appearance = SeasonvarTheme.playerAppearance
                val d = SeasonvarTheme.dimensions
                val markSync by container.accountMarks.state.collectAsStateWithLifecycle()
                val accountSession by container.account.session.collectAsStateWithLifecycle()
                val clockPosition by container.appSettings.playerClockPosition.collectAsStateWithLifecycle()
                val showPlayerControls by container.appSettings.showPlayerControls.collectAsStateWithLifecycle()
                val syncMessage = playerSyncMessage(accountSession, markSync)
                ShortMessageEffect(syncMessage?.let { stringResource(it) })
                val retry = remember { FocusRequester() }
                val surface = remember { FocusRequester() }
                val completionFocus = remember { FocusRequester() }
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
                        native.applyPlaybackScale(playbackState.scale)
                        native.setShowRewindButton(showPlayerControls)
                        native.setShowFastForwardButton(showPlayerControls)
                        native.setShowNextButton(showPlayerControls)
                        native.setShowPreviousButton(showPlayerControls)
                        native.findViewById<View>(androidx.media3.ui.R.id.exo_play_pause)?.visibility =
                            if (showPlayerControls) View.VISIBLE else View.GONE
                        if (native.player !== controlsPlayer) {
                            native.player = controlsPlayer
                            if (controlsPlayer != null) native.requestFocus()
                        }
                        native.useController = playbackState.controlsAvailable
                        native.isFocusable = playbackState.controlsAvailable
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
                                val title = checkNotNull(request).playerTitle(this@PlayerActivity)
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
                    if (controlsVisible && playbackState.controlsAvailable) {
                        Row(Modifier.align(Alignment.BottomEnd).padding(d.spacingSmall),
                            horizontalArrangement = Arrangement.spacedBy(d.spacingSmall)) {
                            val scaleLabel = stringResource(playbackScaleLabel(playbackState.scale))
                            ThemeButton(stringResource(SharedR.string.playback_scale_button), { showMenu(PlayerMenu.SCALE) },
                                Modifier.height(d.headerButtonSize).menuButton(PlayerMenu.SCALE)
                                    .semantics { stateDescription = scaleLabel },
                                enabled = playbackState.canChooseScale, showOutline = false)
                            ThemeButton(stringResource(playbackSpeedLabel(currentSpeed)), { showMenu(PlayerMenu.SPEED) },
                                Modifier.height(d.headerButtonSize).menuButton(PlayerMenu.SPEED),
                                enabled = playbackState.canChooseSpeed, showOutline = false)
                        }
                    }
                    if (completionVisible) {
                        Column(Modifier.align(Alignment.BottomEnd).padding(d.spacingLarge).width(d.playerAutoNextWidth)
                            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(d.cardCornerRadius))
                            .padding(d.spacingMedium), verticalArrangement = Arrangement.spacedBy(d.spacingSmall)) {
                            Text(stringResource(SharedR.string.player_season_completed),
                                color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium)
                            ThemeButton(stringResource(playbackState.completionActionLabel),
                                { finishPlayback(openSeasonPicker = playbackState.canChooseSeason) },
                                Modifier.focusRequester(completionFocus).focusProperties {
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
                            if (playbackState.canSwitchPrevious) ThemeButton(stringResource(SharedR.string.player_previous_episode),
                                { switchEpisode(-1) }, Modifier.height(d.headerButtonSize))
                            ThemeButton(stringResource(SharedR.string.retry), { retryPlayback() },
                                Modifier.focusRequester(retry).height(d.headerButtonSize))
                            if (playbackState.canSwitchNext) ThemeButton(stringResource(SharedR.string.player_next_episode),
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
                        completionFocus.requestFocus()
                    }
                    else if (failure == null) { withFrameNanos { }; surface.requestFocus() }
                }
                LaunchedEffect(restoreMenuFocus) {
                    val target = restoreMenuFocus ?: return@LaunchedEffect
                    repeat(2) { withFrameNanos { } }
                    if (controlsVisible && playbackState.controlsAvailable) {
                        buttonFocus(target).requestFocus()
                    }
                    restoreMenuFocus = null
                }
                if (openMenu == PlayerMenu.SPEED) {
                    val speeds = container.appSettings.playbackSpeeds
                    val defaultSpeed by speeds.defaultSpeed.collectAsStateWithLifecycle()
                    SettingsChoiceDialog<PlaybackSpeed?>(SharedR.string.playback_speed_title,
                        playbackSpeedOptions, speeds.overrideFor(request?.serialId),
                        label = { playbackSpeedLabel(it ?: defaultSpeed) },
                        textLabel = { playbackSpeedOptionText(this@PlayerActivity, it, defaultSpeed) },
                        onSelect = { speed ->
                            session.chooseSpeed(speed)
                            closeMenu()
                        }, onClose = ::closeMenu, onBack = ::closeMenu, onInteraction = {})
                } else if (openMenu == PlayerMenu.SCALE) {
                    val defaultScale = playbackState.defaultScale
                    SettingsChoiceDialog<PlaybackScale?>(SharedR.string.playback_scale_title,
                        playbackScaleOptions, playbackState.scaleOverride,
                        label = { playbackScaleLabel(it ?: defaultScale) },
                        textLabel = { playbackScaleOptionText(this@PlayerActivity, it, defaultScale) },
                        optionDescription = ::playbackScaleDescription,
                        onSelect = { scale ->
                            session.chooseScale(scale)
                            closeMenu()
                        }, onClose = ::closeMenu, onBack = ::closeMenu, onInteraction = {})
                }
                LaunchedEffect(failure) {
                    if (failure != null) { repeat(2) { withFrameNanos { } }; retry.requestFocus() }
                }
            }
        }
    }

    private fun buttonFocus(menu: PlayerMenu) = if (menu == PlayerMenu.SPEED) speedFocus else scaleFocus

    private fun Modifier.menuButton(menu: PlayerMenu) = focusRequester(buttonFocus(menu))
        .onFocusChanged {
            if (it.isFocused) {
                focusedButton = menu
                navigatingControls = true
                view?.showController()
            } else if (focusedButton == menu) focusedButton = null
        }.focusProperties {
            left = if (menu == PlayerMenu.SPEED) scaleFocus else FocusRequester.Cancel
            right = if (menu == PlayerMenu.SCALE) speedFocus else FocusRequester.Cancel
            down = FocusRequester.Cancel
        }

    private fun showMenu(menu: PlayerMenu) {
        view?.controllerShowTimeoutMs = 0
        openMenu = menu
    }

    private fun closeMenu() {
        restoreMenuFocus = openMenu
        openMenu = null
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
        openMenu = null
        restoreMenuFocus = null
        focusedButton = null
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

    override fun finish() = finishPlayback(openSeasonPicker = false)

    private fun finishPlayback(openSeasonPicker: Boolean) {
        session.cancelAutoNext()
        session.savePosition(MarkEvent.STOP)
        request?.let { setResult(RESULT_OK, it.navigationResult(openSeasonPicker).toIntent()) }
        super.finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        request?.let { outState.putAll(it.toBundle()) }
        outState.putBoolean("history_submitted", session.historySubmitted)
        super.onSaveInstanceState(outState)
    }

    private fun handlePlaybackKey(event: KeyEvent): Boolean {
        if (openMenu != null) return false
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
                    if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && (timelineFocused || focusedButton != null)) {
                        if (focusedButton == null && session.state.value.canChooseSpeed) speedFocus.requestFocus()
                    } else if (!showPlayerControls && timelineFocused) {
                        navigatingControls = false
                        view?.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                        view?.requestFocus()
                    } else {
                        val target = if (event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN || focusedButton != null || !showPlayerControls)
                            androidx.media3.ui.R.id.exo_progress else androidx.media3.ui.R.id.exo_play_pause
                        view?.findViewById<View>(target)?.requestFocus()
                    }
                }
                return true
            }
            val controlsHandleKey = when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> true
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> showPlayerControls || focusedButton != null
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
        val focus = focusedButton?.name?.lowercase() ?: when (view?.findFocus()?.id) {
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
