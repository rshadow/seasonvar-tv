package ru.seasonvar.mobile

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import ru.seasonvar.tv.ui.player.*
import ru.seasonvar.core.R
import ru.seasonvar.tv.app.SeasonvarServices
import ru.seasonvar.tv.data.playback.PlaybackSession
import ru.seasonvar.tv.data.playback.PlaybackSessionState
import ru.seasonvar.tv.data.playback.navigationResult
import ru.seasonvar.tv.data.playback.playbackRequestFrom
import ru.seasonvar.tv.data.playback.toBundle
import ru.seasonvar.tv.data.playback.MarkEvent
import ru.seasonvar.tv.data.playback.PlaybackRequest
import ru.seasonvar.tv.data.playback.PlaybackScale
import ru.seasonvar.tv.data.playback.PlaybackSpeed

@androidx.annotation.OptIn(UnstableApi::class)
class MobilePlayerActivity : ComponentActivity() {
    private val services get() = application as SeasonvarServices
    private val playerViewId = View.generateViewId()
    private val session by lazy {
        PlaybackSession(this, services, lifecycleScope,
            resources.getInteger(R.integer.seasonvar_player_seek_ms).toLong(),
            resources.getInteger(R.integer.seasonvar_player_progress_interval_ms).toLong(),
            { lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) },
            { findViewById<PlayerView>(playerViewId)?.player = null })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initial = playbackRequestFrom(savedInstanceState ?: intent.extras)
        if (initial == null) { finish(); return }
        session.restore(initial, savedInstanceState?.getBoolean("history_submitted") ?: false)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val insets = WindowCompat.getInsetsController(window, window.decorView)
        insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insets.hide(WindowInsetsCompat.Type.systemBars())
        setContent {
            MobileTheme(services) {
                Surface(color = Color.Black, contentColor = MaterialTheme.colorScheme.onSurface) {
                    val state by session.state.collectAsStateWithLifecycle()
                    val controls by services.appSettings.showPlayerControls.collectAsStateWithLifecycle()
                    val clock by services.appSettings.playerClockPosition.collectAsStateWithLifecycle()
                    val speeds = services.appSettings.playbackSpeeds
                    val defaultSpeed by speeds.defaultSpeed.collectAsStateWithLifecycle()
                    val markSync by services.accountMarks.state.collectAsStateWithLifecycle()
                    val accountSession by services.account.session.collectAsStateWithLifecycle()
                    val syncMessage = playerSyncMessage(accountSession, markSync)
                    PlayerScreen(state.request ?: initial, state, defaultSpeed, controls, clock, playerViewId, syncMessage,
                        ::finish, { finishPlayback(openSeasonPicker = state.canChooseSeason) },
                        session::retry, session::chooseSpeed, session::chooseScale, session::switchEpisode)
                }
            }
        }
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.isFromSource(InputDevice.SOURCE_MOUSE) && event.actionMasked == MotionEvent.ACTION_HOVER_MOVE)
            findViewById<PlayerView>(playerViewId)?.showController()
        return super.dispatchGenericMotionEvent(event)
    }

    override fun onStart() {
        super.onStart()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        session.prepare()
    }

    override fun onPause() {
        session.pause()
        super.onPause()
    }

    override fun onStop() {
        session.stop()
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        super.onStop()
    }

    override fun finish() = finishPlayback(openSeasonPicker = false)

    private fun finishPlayback(openSeasonPicker: Boolean) {
        session.cancelAutoNext()
        session.savePosition(MarkEvent.STOP)
        session.state.value.request?.let { setResult(RESULT_OK, it.navigationResult(openSeasonPicker).toIntent()) }
        super.finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        session.state.value.request?.let { outState.putAll(it.toBundle()) }
        outState.putBoolean("history_submitted", session.historySubmitted)
    }

    companion object {
        internal fun intent(context: Context, request: PlaybackRequest) =
            Intent(context, MobilePlayerActivity::class.java).putExtras(request.toBundle())
    }
}

private enum class PlayerMenu { SCALE, SPEED }

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun PlayerScreen(request: PlaybackRequest, state: PlaybackSessionState, defaultSpeed: PlaybackSpeed,
    allControls: Boolean, clock: PlayerClockPosition, playerViewId: Int, syncMessage: Int?, back: () -> Unit, onCompletionAction: () -> Unit,
    retry: () -> Unit, chooseSpeed: (PlaybackSpeed?) -> Unit, chooseScale: (PlaybackScale?) -> Unit,
    changeEpisode: (Int) -> Unit) {
    val context = LocalContext.current
    val player = state.player
    val failure = state.failure
    var menu by remember(player, state.controlsAvailable) { mutableStateOf<PlayerMenu?>(null) }
    var controlsVisible by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            player != null -> AndroidView(
                factory = { context -> PlayerView(context).apply {
                    id = playerViewId
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    setShowNextButton(false)
                    setShowPreviousButton(false)
                    findViewById<View>(androidx.media3.ui.R.id.exo_settings)?.visibility = View.GONE
                    controlsVisible = isControllerFullyVisible
                    setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
                        controlsVisible = visibility == View.VISIBLE
                    })
                } },
                update = {
                    it.setShowRewindButton(allControls)
                    it.setShowFastForwardButton(allControls)
                    it.useController = state.controlsAvailable
                    it.player = player
                    it.applyPlaybackScale(state.scale)
                },
                onRelease = {
                    it.setControllerVisibilityListener(null as PlayerView.ControllerVisibilityListener?)
                    it.player = null
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (state.loading || failure != null) Column(Modifier.align(Alignment.Center).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(failure ?: R.string.player_loading))
            if (failure != null) Row {
                if (state.canSwitchPrevious) TextButton(onClick = { changeEpisode(-1) }) {
                    Text(stringResource(R.string.player_previous_episode))
                }
                TextButton(onClick = retry) { Text(stringResource(R.string.retry)) }
                if (state.canSwitchNext) TextButton(onClick = { changeEpisode(1) }) {
                    Text(stringResource(R.string.player_next_episode))
                }
            }
        }
        if (state.completionVisible) Card(Modifier.align(Alignment.BottomEnd).padding(16.dp)) {
            Column(Modifier.padding(12.dp)) {
                Text(stringResource(R.string.player_season_completed))
                TextButton(onClick = onCompletionAction) { Text(stringResource(state.completionActionLabel)) }
            }
        }
        Column(Modifier.align(Alignment.TopCenter).fillMaxWidth().displayCutoutPadding()) {
            if (!state.completionVisible && (controlsVisible || menu != null || state.loading || failure != null)) {
                PlayerToolbar(request.playerTitle(context), state, allControls, defaultSpeed, menu,
                    { menu = it }, back, chooseScale, chooseSpeed, changeEpisode)
            }
            if (clock != PlayerClockPosition.OFF && failure == null) {
                val clockSource = remember(context) { observePlayerClock(context) }
                val time by clockSource.collectAsStateWithLifecycle(initialValue = currentPlayerClock())
                val clockDescription = stringResource(R.string.player_clock_accessibility, time)
                val alignment = when (clock) {
                    PlayerClockPosition.LEFT -> Alignment.Start
                    PlayerClockPosition.CENTER -> Alignment.CenterHorizontally
                    else -> Alignment.End
                }
                Text(time, Modifier.align(alignment).padding(top = 8.dp, start = 12.dp, end = 12.dp)
                    .background(Color.Black.copy(alpha = 0.55f)).padding(4.dp)
                    .semantics { contentDescription = clockDescription })
            }
            syncMessage?.let { Text(stringResource(it), Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp)) }
        }
    }
}

@Composable
private fun PlayerToolbar(title: String, state: PlaybackSessionState, allControls: Boolean, defaultSpeed: PlaybackSpeed,
    menu: PlayerMenu?, showMenu: (PlayerMenu?) -> Unit, back: () -> Unit, chooseScale: (PlaybackScale?) -> Unit,
    chooseSpeed: (PlaybackSpeed?) -> Unit, changeEpisode: (Int) -> Unit) {
    val context = LocalContext.current
    BoxWithConstraints(Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.65f)).padding(horizontal = 8.dp)) {
        val compact = maxWidth < 560.dp * LocalDensity.current.fontScale
        FlowRow(Modifier.fillMaxWidth(), maxItemsInEachRow = if (compact) 1 else 2,
            horizontalArrangement = Arrangement.Center) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = back) { Text("‹ Назад") }
                Text(title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (allControls) {
                    if (compact) IconButton(onClick = { changeEpisode(-1) }, enabled = state.canSwitchPrevious) {
                        Icon(painterResource(ru.seasonvar.mobile.R.drawable.ic_episode_previous),
                            stringResource(R.string.player_previous_episode))
                    } else TextButton(onClick = { changeEpisode(-1) }, enabled = state.canSwitchPrevious) { Text("Предыдущая") }
                }
                Box {
                    val currentScale = stringResource(playbackScaleLabel(state.scale))
                    TextButton(onClick = { showMenu(PlayerMenu.SCALE) }, enabled = state.canChooseScale,
                        modifier = Modifier.semantics { stateDescription = currentScale }) {
                        Text(stringResource(R.string.playback_scale_button))
                    }
                    DropdownMenu(expanded = menu == PlayerMenu.SCALE, onDismissRequest = { showMenu(null) }) {
                        playbackScaleOptions.forEach { option ->
                            val checked = option == state.scaleOverride
                            DropdownMenuItem(
                                text = {
                                    Column(Modifier.padding(vertical = 6.dp)) {
                                        Text(playbackScaleOptionText(context, option, state.defaultScale))
                                        playbackScaleDescription(option)?.let {
                                            Text(stringResource(it), style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                },
                                leadingIcon = { RadioButton(selected = checked, onClick = null) },
                                modifier = Modifier.semantics { selected = checked },
                                onClick = { chooseScale(option); showMenu(null) },
                            )
                        }
                    }
                }
                Box {
                    TextButton(onClick = { showMenu(PlayerMenu.SPEED) }, enabled = state.canChooseSpeed) {
                        Text(stringResource(playbackSpeedLabel(state.speed)))
                    }
                    DropdownMenu(expanded = menu == PlayerMenu.SPEED, onDismissRequest = { showMenu(null) }) {
                        playbackSpeedOptions.forEach { option ->
                            DropdownMenuItem(text = { Text(playbackSpeedOptionText(context, option, defaultSpeed)) },
                                onClick = { chooseSpeed(option); showMenu(null) })
                        }
                    }
                }
                if (allControls) {
                    if (compact) IconButton(onClick = { changeEpisode(1) }, enabled = state.canSwitchNext) {
                        Icon(painterResource(ru.seasonvar.mobile.R.drawable.ic_episode_next),
                            stringResource(R.string.player_next_episode))
                    } else TextButton(onClick = { changeEpisode(1) }, enabled = state.canSwitchNext) { Text("Следующая") }
                }
            }
        }
    }
}
