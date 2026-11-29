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
import kotlinx.coroutines.delay
import androidx.compose.ui.res.stringResource
import ru.seasonvar.core.R
import ru.seasonvar.tv.app.SeasonvarServices
import ru.seasonvar.tv.data.playback.MarkSyncPhase
import ru.seasonvar.tv.data.playback.PlaybackSession
import ru.seasonvar.tv.data.playback.PlaybackSessionState
import ru.seasonvar.tv.data.playback.navigationResult
import ru.seasonvar.tv.data.playback.playbackRequestFrom
import ru.seasonvar.tv.data.playback.toBundle
import ru.seasonvar.tv.data.playback.markOwner
import ru.seasonvar.tv.data.playback.MarkEvent
import ru.seasonvar.tv.data.playback.PlaybackRequest
import ru.seasonvar.tv.data.playback.PlaybackSpeed
import ru.seasonvar.tv.ui.player.PlayerClockPosition
import ru.seasonvar.tv.ui.player.formatPlayerClock
import java.time.ZoneId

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
                    val syncMessage = when {
                        accountSession.expired -> R.string.account_expired
                        markSync.owner == null || markSync.owner != markOwner(accountSession.user) -> null
                        markSync.phase == MarkSyncPhase.RETRYING -> R.string.player_progress_sync_retry
                        markSync.phase == MarkSyncPhase.FAILED -> R.string.player_progress_sync_error
                        else -> null
                    }
                    PlayerScreen(state.request ?: initial, state, defaultSpeed, controls, clock, playerViewId, syncMessage,
                        ::finish, session::retry, session::chooseSpeed, session::switchEpisode)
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

    override fun finish() {
        session.cancelAutoNext()
        session.savePosition(MarkEvent.STOP)
        session.state.value.request?.let { setResult(RESULT_OK, it.navigationResult().toIntent()) }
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

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun PlayerScreen(request: PlaybackRequest, state: PlaybackSessionState, defaultSpeed: PlaybackSpeed,
    allControls: Boolean, clock: PlayerClockPosition, playerViewId: Int, syncMessage: Int?, back: () -> Unit,
    retry: () -> Unit, chooseSpeed: (PlaybackSpeed?) -> Unit, changeEpisode: (Int) -> Unit) {
    val player = state.player
    val failure = state.failure
    var speedOpen by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            player != null -> AndroidView(
                factory = { context -> PlayerView(context).apply {
                    id = playerViewId
                    setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
                    setShowNextButton(false)
                    setShowPreviousButton(false)
                    setShowRewindButton(false)
                    setShowFastForwardButton(false)
                    findViewById<View>(androidx.media3.ui.R.id.exo_settings)?.visibility = View.GONE
                    controlsVisible = isControllerFullyVisible
                    setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { visibility ->
                        controlsVisible = visibility == View.VISIBLE
                    })
                } },
                update = {
                    it.useController = failure == null && !state.completionVisible && !state.seasonTransitionPending
                    it.player = player
                },
                onRelease = {
                    it.setControllerVisibilityListener(null as PlayerView.ControllerVisibilityListener?)
                    it.player = null
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        LaunchedEffect(player) { speedOpen = false }
        if (state.loading || failure != null) Column(Modifier.align(Alignment.Center).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(failure ?: R.string.player_loading))
            if (failure != null) Row {
                if (request.adjacent(-1) != null) TextButton(onClick = { changeEpisode(-1) }) {
                    Text(stringResource(R.string.player_previous_episode))
                }
                TextButton(onClick = retry) { Text(stringResource(R.string.retry)) }
                if (request.adjacent(1) != null) TextButton(onClick = { changeEpisode(1) }) {
                    Text(stringResource(R.string.player_next_episode))
                }
            }
        }
        if (state.completionVisible) Card(Modifier.align(Alignment.BottomEnd).padding(16.dp)) {
            Column(Modifier.padding(12.dp)) {
                Text(stringResource(R.string.player_auto_next_none))
                TextButton(onClick = back) { Text(stringResource(R.string.player_auto_next_close)) }
            }
        }
        syncMessage?.let { Text(stringResource(it), Modifier.align(Alignment.TopCenter).padding(top = 72.dp)) }
        if (controlsVisible || speedOpen || state.loading || failure != null) {
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.65f))
                    .displayCutoutPadding().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = back) { Text("‹ Назад") }
                val title = request.seasonNumber?.let { season ->
                    stringResource(R.string.player_title_with_season, request.title, season, request.episodeLabel)
                } ?: stringResource(R.string.player_title, request.title, request.episodeLabel)
                Text(title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (allControls) TextButton(onClick = { changeEpisode(-1) }, enabled = request.adjacent(-1) != null) { Text("Предыдущая") }
                Box {
                    TextButton(onClick = { speedOpen = true }, enabled = player != null && failure == null && !request.serialId.isNullOrBlank()) {
                        Text(state.speed.storageId.replace('.', ',') + "×")
                    }
                    DropdownMenu(expanded = speedOpen, onDismissRequest = { speedOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.playback_speed_inherit, defaultSpeed.storageId.replace('.', ',') + "×")) },
                            onClick = { chooseSpeed(null); speedOpen = false },
                        )
                        PlaybackSpeed.entries.forEach { option ->
                            DropdownMenuItem(text = { Text(option.storageId.replace('.', ',') + "×") },
                                onClick = { chooseSpeed(option); speedOpen = false })
                        }
                    }
                }
                if (allControls) TextButton(onClick = { changeEpisode(1) }, enabled = request.adjacent(1) != null) { Text("Следующая") }
            }
        }
        if (clock != PlayerClockPosition.OFF && failure == null) {
            var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
            LaunchedEffect(Unit) {
                while (true) { delay(60_000 - now % 60_000); now = System.currentTimeMillis() }
            }
            val alignment = when (clock) {
                PlayerClockPosition.LEFT -> Alignment.TopStart
                PlayerClockPosition.CENTER -> Alignment.TopCenter
                else -> Alignment.TopEnd
            }
            Text(formatPlayerClock(now, ZoneId.systemDefault()), Modifier.align(alignment).displayCutoutPadding()
                .padding(top = if (controlsVisible) 54.dp else 8.dp, start = 12.dp, end = 12.dp)
                .background(Color.Black.copy(alpha = 0.55f)).padding(4.dp))
        }
    }
}
