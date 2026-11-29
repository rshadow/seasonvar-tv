package ru.seasonvar.mobile

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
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
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import ru.seasonvar.tv.app.SeasonvarServices
import ru.seasonvar.tv.data.ResumePoint
import ru.seasonvar.tv.data.playback.markOwner
import ru.seasonvar.tv.data.playback.AccountMarkPolicy
import ru.seasonvar.tv.data.playback.MarkEvent
import ru.seasonvar.tv.data.playback.PlaybackHistoryStart
import ru.seasonvar.tv.data.playback.PlaybackRequest
import ru.seasonvar.tv.data.playback.PlaybackSample
import ru.seasonvar.tv.data.playback.PlaybackSpeed
import ru.seasonvar.tv.data.playback.playbackEpisodes
import ru.seasonvar.tv.ui.player.PlayerClockPosition
import ru.seasonvar.tv.ui.player.formatPlayerClock
import java.time.ZoneId

@androidx.annotation.OptIn(UnstableApi::class)
class MobilePlayerActivity : ComponentActivity() {
    private val services get() = application as SeasonvarServices
    private val playerViewId = View.generateViewId()
    private var player by mutableStateOf<ExoPlayer?>(null)
    private var request by mutableStateOf<PlaybackRequest?>(null)
    private var speed by mutableStateOf(PlaybackSpeed.NORMAL)
    private var failure by mutableStateOf(false)
    private var resolveJob: Job? = null
    private var accountSampler: AccountMarkPolicy? = null
    private var ownerVersion: Long? = null
    private var continuation: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val initial = read(savedInstanceState ?: intent.extras)
        if (initial == null) { finish(); return }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        val insets = WindowCompat.getInsetsController(window, window.decorView)
        insets.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        insets.hide(WindowInsetsCompat.Type.systemBars())
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            MobileTheme(services) {
                Surface(color = Color.Black, contentColor = MaterialTheme.colorScheme.onSurface) {
                    val controls by services.appSettings.showPlayerControls.collectAsStateWithLifecycle()
                    val clock by services.appSettings.playerClockPosition.collectAsStateWithLifecycle()
                    PlayerScreen(request ?: initial, player, speed, failure, controls, clock, playerViewId, ::finish,
                        retry = { request?.let(::open) }, chooseSpeed = ::chooseSpeed, changeEpisode = ::adjacent)
                }
            }
        }
        open(initial)
        lifecycleScope.launch {
            while (true) {
                delay(1000)
                save(MarkEvent.SAMPLE)
            }
        }
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.isFromSource(InputDevice.SOURCE_MOUSE) && event.actionMasked == MotionEvent.ACTION_HOVER_MOVE) {
            findViewById<PlayerView>(playerViewId)?.showController()
        }
        return super.dispatchGenericMotionEvent(event)
    }

    private fun open(selected: PlaybackRequest) {
        resolveJob?.cancel()
        continuation?.cancel()
        save(MarkEvent.STOP)
        releasePlayer()
        request = selected
        speed = services.appSettings.playbackSpeeds.effective(selected.serialId)
        failure = false
        resolveJob = lifecycleScope.launch {
            try {
                services.prepareNetwork(services.networkSettings.configuration.value)
                val position = selected.resumePositionMillis ?: services.playbackProgress.read(selected.seasonId)
                    ?.takeIf { it.episodeId == selected.episodeId && it.translationId == selected.translationId }?.positionMillis
                val source = services.videos.resolve(selected)
                ensureActive()
                val transport = OkHttpDataSource.Factory(services.siteClient.mediaCalls)
                    .setDefaultRequestProperties(mapOf("Referer" to selected.pageUrl))
                val media = ExoPlayer.Builder(this@MobilePlayerActivity)
                    .setMediaSourceFactory(DefaultMediaSourceFactory(transport))
                    .setSeekBackIncrementMs(10_000)
                    .setSeekForwardIncrementMs(10_000)
                    .build()
                val account = services.account.session.value
                ownerVersion = account.version.takeIf { markOwner(account.user) != null }
                accountSampler = ownerVersion?.let { AccountMarkPolicy(selected) }
                val history = PlaybackHistoryStart()
                fun recordHistory(started: Boolean) {
                    val version = ownerVersion ?: return
                    if (started && version == services.account.session.value.version) source.history?.let {
                        services.playbackHistory.enqueue(it, version)
                    }
                }
                media.addListener(object : Player.Listener {
                    override fun onRenderedFirstFrame() { if (player === media) recordHistory(history.firstFrame(media.isPlaying)) }
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (player !== media) return
                        recordHistory(history.playing(isPlaying))
                        save(MarkEvent.SAMPLE)
                    }
                    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                        if (player === media && !playWhenReady) save(MarkEvent.PAUSE)
                    }
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (player === media && playbackState == Player.STATE_ENDED) {
                            save(MarkEvent.ENDED)
                            advanceWhenEnded(media, selected)
                        }
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        if (player === media) { save(MarkEvent.STOP); failure = true }
                    }
                })
                player = media
                media.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
                media.setHandleAudioBecomingNoisy(true)
                media.playbackParameters = PlaybackParameters(speed.multiplier, 1f)
                media.setMediaItem(MediaItem.fromUri(source.url))
                if (position != null && position > 0) media.seekTo(position)
                request = selected.copy(resumePositionMillis = null)
                media.prepare()
                media.playWhenReady = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { releasePlayer(); failure = true }
        }
    }

    private fun advanceWhenEnded(media: ExoPlayer, selected: PlaybackRequest) {
        if (continuation?.isActive == true || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        continuation = lifecycleScope.launch {
            try {
                val following = selected.adjacent(1)
                val settings = services.appSettings
                val next = if (following != null) following.takeIf { settings.autoNextEnabled.value }
                    else if (settings.autoNextSeasonEnabled.value) services.nextSeasons.next(selected) else null
                if (next != null && player === media && media.playbackState == Player.STATE_ENDED &&
                    lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    continuation = null
                    open(next.copy(resumePositionMillis = 0))
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { if (player === media) failure = true }
        }
    }

    override fun finish() {
        request?.let { setResult(RESULT_OK, Intent().putExtra("season", it.seasonId)) }
        super.finish()
    }

    private fun chooseSpeed(next: PlaybackSpeed) {
        speed = next
        player?.playbackParameters = PlaybackParameters(next.multiplier, 1f)
        request?.serialId?.takeIf { it.isNotBlank() }?.let { services.appSettings.playbackSpeeds.setOverride(it, next) }
    }

    private fun adjacent(direction: Int) {
        request?.adjacent(direction)?.let { open(it.copy(resumePositionMillis = 0)) }
    }

    private fun save(event: MarkEvent) {
        val item = request ?: return
        val media = player ?: return
        val position = media.currentPosition
        val completed = event == MarkEvent.ENDED || media.playbackState == Player.STATE_ENDED
        if (event != MarkEvent.SAMPLE && (position > 0 || completed) && media.duration > 0) {
            services.playbackProgress.save(ResumePoint(
                item.seasonId, item.translationId, item.episodeId, if (completed) 0 else position,
            ), completed)
        }
        val version = ownerVersion ?: return
        if (version != services.account.session.value.version) return
        accountSampler?.sample(PlaybackSample(position, media.duration, media.isPlaying, SystemClock.elapsedRealtime()), event)
            ?.let { services.accountMarks.enqueue(it, version) }
    }

    override fun onPause() {
        save(MarkEvent.PAUSE)
        player?.pause()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        request?.let { write(outState, it.copy(resumePositionMillis = player?.currentPosition ?: it.resumePositionMillis)) }
    }

    override fun onDestroy() {
        resolveJob?.cancel()
        continuation?.cancel()
        save(MarkEvent.STOP)
        releasePlayer()
        super.onDestroy()
    }

    private fun releasePlayer() {
        val previous = player
        player = null
        previous?.release()
    }

    companion object {
        internal fun intent(context: Context, request: PlaybackRequest) = Intent(context, MobilePlayerActivity::class.java)
            .putExtras(Bundle().also { write(it, request) })

        private fun write(bundle: Bundle, item: PlaybackRequest) {
            bundle.putString("season", item.seasonId)
            bundle.putString("page", item.pageUrl)
            bundle.putString("voice", item.translationId)
            bundle.putString("episode", item.episodeId)
            bundle.putString("label", item.episodeLabel)
            bundle.putString("title", item.title)
            bundle.putString("serial", item.serialId)
            item.resumePositionMillis?.let { bundle.putLong("position", it) }
            bundle.putStringArrayList("ids", ArrayList(item.episodes.map { it.id }))
            bundle.putStringArrayList("labels", ArrayList(item.episodes.map { it.label }))
        }

        private fun read(bundle: Bundle?): PlaybackRequest? {
            if (bundle == null) return null
            return PlaybackRequest(
                bundle.getString("season") ?: return null,
                bundle.getString("page") ?: return null,
                bundle.getString("voice") ?: return null,
                bundle.getString("episode") ?: return null,
                bundle.getString("label") ?: return null,
                bundle.getString("title").orEmpty(),
                playbackEpisodes(bundle.getStringArrayList("ids"), bundle.getStringArrayList("labels")),
                bundle.getLong("position").takeIf { bundle.containsKey("position") },
                serialId = bundle.getString("serial"),
            )
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun PlayerScreen(request: PlaybackRequest, player: ExoPlayer?, speed: PlaybackSpeed, failure: Boolean, allControls: Boolean, clock: PlayerClockPosition,
    playerViewId: Int, back: () -> Unit, retry: () -> Unit, chooseSpeed: (PlaybackSpeed) -> Unit, changeEpisode: (Int) -> Unit) {
    var speedOpen by remember { mutableStateOf(false) }
    var controlsVisible by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when {
            failure -> Failure("Не удалось воспроизвести видео.", retry)
            player == null -> Loading()
            else -> AndroidView(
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
                    it.player = player
                },
                onRelease = {
                    it.setControllerVisibilityListener(null as PlayerView.ControllerVisibilityListener?)
                    it.player = null
                },
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (controlsVisible || speedOpen || player == null || failure) {
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().background(Color.Black.copy(alpha = 0.65f))
                    .displayCutoutPadding().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = back) { Text("‹ Назад") }
                Text("Серия " + request.episodeLabel, Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (allControls) TextButton(onClick = { changeEpisode(-1) }, enabled = request.adjacent(-1) != null) { Text("Предыдущая") }
                Box {
                    TextButton(onClick = { speedOpen = true }, enabled = player != null && !failure) {
                        Text(speed.storageId.replace('.', ',') + "×")
                    }
                    DropdownMenu(expanded = speedOpen, onDismissRequest = { speedOpen = false }) {
                        PlaybackSpeed.entries.forEach { option ->
                            DropdownMenuItem(text = { Text(option.storageId.replace('.', ',') + "×") },
                                onClick = { chooseSpeed(option); speedOpen = false })
                        }
                    }
                }
                if (allControls) TextButton(onClick = { changeEpisode(1) }, enabled = request.adjacent(1) != null) { Text("Следующая") }
            }
        }
        if (clock != PlayerClockPosition.OFF && !failure) {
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
