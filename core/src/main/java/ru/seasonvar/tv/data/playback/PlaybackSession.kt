package ru.seasonvar.tv.data.playback

import android.content.Context
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import ru.seasonvar.core.BuildConfig
import ru.seasonvar.core.R
import ru.seasonvar.tv.app.SeasonvarServices
import ru.seasonvar.tv.data.ResumePoint
import ru.seasonvar.tv.data.SiteHttpException
import ru.seasonvar.tv.diagnostics.failureSummary
import java.io.IOException

data class PlaybackSessionState(
    val request: PlaybackRequest? = null,
    val player: ExoPlayer? = null,
    val speed: PlaybackSpeed = PlaybackSpeed.NORMAL,
    val defaultScale: PlaybackScale = PlaybackScale.ORIGINAL,
    val scaleOverride: PlaybackScale? = null,
    val loading: Boolean = true,
    val failure: Int? = null,
    val seasonTransitionPending: Boolean = false,
    val completionVisible: Boolean = false,
) {
    val controlsAvailable get() = failure == null && !completionVisible && !seasonTransitionPending
    val scale get() = scaleOverride ?: defaultScale
    private val canChooseForSeries get() = controlsAvailable && player != null && !request?.serialId.isNullOrBlank()
    val canChooseSpeed get() = canChooseForSeries
    val canChooseScale get() = canChooseForSeries
    val canChooseSeason get() = completionVisible && request?.canChooseSeason == true
    val completionActionLabel get() = if (canChooseSeason) R.string.player_choose_season else R.string.player_auto_next_close
    val canSwitchPrevious get() = request?.adjacent(-1) != null
    val canSwitchNext get() = request?.adjacent(1) != null
}

/** The same playback and persistence rules drive both Android surfaces. Call on the main thread. */
@OptIn(UnstableApi::class)
class PlaybackSession(
    private val context: Context,
    private val services: SeasonvarServices,
    private val scope: CoroutineScope,
    private val seekMillis: Long,
    private val progressIntervalMillis: Long,
    private val resumed: () -> Boolean,
    private val detachPlayerView: () -> Unit,
    private val trace: (String) -> Unit = {},
    private val onRequestChanged: (PlaybackRequest) -> Unit = {},
) {
    private val mutableState = MutableStateFlow(PlaybackSessionState())
    val state = mutableState.asStateFlow()
    private var resolveJob: Job? = null
    private var progressJob: Job? = null
    private var autoNextJob: Job? = null
    private var ready = false
    private var markPolicy: AccountMarkPolicy? = null
    private var markOwnerVersion: Long? = null
    private var historyStart = PlaybackHistoryStart()
    private val settings get() = services.appSettings

    init {
        // Media3's diagnostic exceptions may contain temporary media URLs.
        androidx.media3.common.util.Log.setLogLevel(androidx.media3.common.util.Log.LOG_LEVEL_OFF)
        scope.launch {
            settings.autoNextEnabled.collect { enabled ->
                if (!enabled && state.value.request?.adjacent(1) != null) cancelAutoNext()
            }
        }
        scope.launch {
            settings.autoNextSeasonEnabled.collect { enabled ->
                if (!enabled && state.value.seasonTransitionPending) {
                    cancelAutoNext()
                    if (state.value.player?.playbackState == Player.STATE_ENDED) showCompletion()
                }
            }
        }
        scope.launch { settings.playbackSpeeds.defaultSpeed.collect { applySpeed() } }
        scope.launch {
            settings.playbackScales.defaultScale.collect { scale ->
                mutableState.update { it.copy(defaultScale = scale) }
            }
        }
    }

    fun restore(request: PlaybackRequest, historySubmitted: Boolean) {
        historyStart.submitted = historySubmitted
        mutableState.update { it.withRequest(request) }
    }

    val historySubmitted get() = historyStart.submitted

    private fun PlaybackSessionState.withRequest(request: PlaybackRequest) = copy(
        request = request,
        defaultScale = settings.playbackScales.defaultScale.value,
        scaleOverride = settings.playbackScales.overrideFor(request.serialId),
    )

    fun chooseScale(scale: PlaybackScale?) {
        val serialId = state.value.request?.serialId?.takeIf { it.isNotBlank() } ?: return
        settings.playbackScales.setOverride(serialId, scale)
        mutableState.update { it.copy(scaleOverride = scale) }
    }

    fun chooseSpeed(speed: PlaybackSpeed?) {
        val serialId = state.value.request?.serialId?.takeIf { it.isNotBlank() } ?: return
        settings.playbackSpeeds.setOverride(serialId, speed)
        applySpeed()
    }

    private fun applySpeed() {
        val speed = settings.playbackSpeeds.effective(state.value.request?.serialId)
        mutableState.update { it.copy(speed = speed) }
        state.value.player?.playbackParameters = PlaybackParameters(speed.multiplier, 1f)
        trace("speed=" + speed.multiplier + " pitch=1.0")
    }

    fun switchEpisode(direction: Int) {
        val next = state.value.request?.adjacent(direction) ?: return
        prepare(next, resume = false)
    }

    fun prepare(selected: PlaybackRequest? = state.value.request, resume: Boolean = true) {
        selected ?: return
        resolveJob?.cancel()
        release()
        if (!resume) historyStart = PlaybackHistoryStart()
        historyStart.resetSurface()
        val historyGate = historyStart
        val historyAccount = services.account.session.value
        trace("open season=" + selected.seasonId + " translation=" + selected.translationId + " episode=" + selected.episodeId)
        mutableState.update { it.withRequest(selected).copy(loading = true, failure = null) }
        onRequestChanged(selected)
        resolveJob = scope.launch {
            try {
                services.prepareNetwork(services.networkSettings.configuration.value)
                val position = if (!resume) null else selected.resumePositionMillis ?: services.playbackProgress.read(selected.seasonId)?.takeIf {
                    it.translationId == selected.translationId && it.episodeId == selected.episodeId
                }?.positionMillis
                val source = services.videos.resolve(selected)
                ensureActive()
                val transport = OkHttpDataSource.Factory(services.siteClient.mediaCalls)
                    .setUserAgent("Mozilla/5.0 (Android TV) SeasonvarTV/" + BuildConfig.VERSION_NAME)
                    .setDefaultRequestProperties(mapOf("Referer" to selected.pageUrl))
                val builder = ExoPlayer.Builder(context)
                settings.episodeLimitBytes()?.let { target ->
                    builder.setLoadControl(DefaultLoadControl.Builder()
                        .setTargetBufferBytes(target)
                        .setBufferDurationsMsForStreaming(DefaultLoadControl.DEFAULT_MIN_BUFFER_MS, Int.MAX_VALUE,
                            DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_MS, DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS)
                        .setPrioritizeTimeOverSizeThresholdsForStreaming(false)
                        .build())
                }
                val player = builder
                    .setMediaSourceFactory(DefaultMediaSourceFactory(transport))
                    .setSeekBackIncrementMs(seekMillis).setSeekForwardIncrementMs(seekMillis).build()
                player.setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
                player.setHandleAudioBecomingNoisy(true)
                fun recordHistory(started: Boolean) {
                    if (started && services.account.session.value.version == historyAccount.version)
                        source.history?.let { services.playbackHistory.enqueue(it, historyAccount.version) }
                }
                player.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(newState: Int) {
                        if (state.value.player !== player) return
                        if (newState == Player.STATE_READY) ready = true
                        mutableState.update { it.copy(loading = !ready && newState == Player.STATE_BUFFERING) }
                        if (newState == Player.STATE_ENDED) {
                            savePosition(MarkEvent.ENDED)
                            startAutoNext(player)
                        } else {
                            cancelAutoNext()
                            sampleAccountMark()
                        }
                        trace("state=" + newState + " positionMs=" + player.currentPosition)
                    }
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (state.value.player !== player) return
                        sampleAccountMark()
                        recordHistory(historyGate.playing(isPlaying))
                    }
                    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                        if (state.value.player !== player) return
                        if (!playWhenReady) savePosition(MarkEvent.PAUSE) else sampleAccountMark()
                    }
                    override fun onRenderedFirstFrame() {
                        if (state.value.player !== player) return
                        trace("first-frame positionMs=" + player.currentPosition)
                        recordHistory(historyGate.firstFrame(player.isPlaying))
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        if (state.value.player !== player) return
                        cancelAutoNext()
                        mutableState.update { it.copy(loading = false, failure = R.string.player_playback_error) }
                        trace("error=" + error.errorCodeName + " " + failureSummary(error))
                    }
                })
                val account = services.account.session.value
                val current = selected.preparedWith(source)
                markPolicy = if (markOwner(account.user) != null) AccountMarkPolicy(current) else null
                markOwnerVersion = account.version
                // TV captures the navigation queue when it attaches the new player.
                mutableState.update { it.copy(player = player, request = current) }
                if (current != selected) onRequestChanged(current)
                applySpeed()
                player.setMediaItem(MediaItem.fromUri(source.url))
                if (position != null) player.seekTo(position.coerceAtLeast(0))
                player.prepare()
                player.playWhenReady = true
                trace("prepared resumeMs=" + (position ?: 0))
                progressJob = scope.launch {
                    while (isActive) { delay(progressIntervalMillis); savePosition() }
                }
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                ensureActive()
                mutableState.update { it.copy(loading = false, failure = playbackFailure(error)) }
                trace("resolve-error=" + failureSummary(error))
            }
        }
    }

    fun savePosition(event: MarkEvent = MarkEvent.SAMPLE) {
        val state = state.value
        val player = state.player ?: return
        val selected = state.request ?: return
        if (!ready) return
        val ended = player.playbackState == Player.STATE_ENDED
        val position = if (ended) 0L else player.currentPosition.coerceAtLeast(0)
        services.playbackProgress.save(ResumePoint(selected.seasonId, selected.translationId, selected.episodeId, position), completed = ended)
        trace("saved positionMs=" + position)
        sampleAccountMark(event)
    }

    private fun sampleAccountMark(event: MarkEvent = MarkEvent.SAMPLE) {
        val player = state.value.player ?: return
        val version = markOwnerVersion ?: return
        if (!ready || services.account.session.value.version != version) return
        val mark = markPolicy?.sample(PlaybackSample(player.currentPosition.coerceAtLeast(0), player.duration,
            player.isPlaying, SystemClock.elapsedRealtime()), event) ?: return
        services.accountMarks.enqueue(mark, version)
    }

    private fun startAutoNext(player: ExoPlayer) {
        if (!resumed()) return
        val current = state.value.request ?: return
        if (current.adjacent(1) == null) {
            if (settings.autoNextSeasonEnabled.value) startNextSeason(player, current) else showCompletion()
            return
        }
        if (!settings.autoNextEnabled.value || autoNextJob?.isActive == true) return
        autoNextJob = scope.launch {
            yield()
            if (state.value.player === player && player.playbackState == Player.STATE_ENDED && state.value.failure == null &&
                settings.autoNextEnabled.value && resumed()) switchEpisode(1)
        }
    }

    private fun startNextSeason(player: ExoPlayer, source: PlaybackRequest) {
        if (autoNextJob?.isActive == true) return
        mutableState.update { it.copy(seasonTransitionPending = true, loading = true, failure = null, completionVisible = false) }
        autoNextJob = scope.launch {
            try {
                val next = services.nextSeasons.next(source)
                ensureActive()
                if (state.value.player !== player || !settings.autoNextSeasonEnabled.value || !resumed()) return@launch
                mutableState.update { it.copy(seasonTransitionPending = false) }
                if (next == null) showCompletion()
                else { autoNextJob = null; prepare(next, resume = false) }
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                ensureActive()
                mutableState.update { it.copy(loading = false, failure = playbackFailure(error)) }
                trace("season-error=" + failureSummary(error))
            }
        }
    }

    fun retry() {
        val current = state.value
        val player = current.player
        val request = current.request
        if (current.seasonTransitionPending && player != null && request != null) startNextSeason(player, request)
        else prepare()
    }

    private fun showCompletion() {
        mutableState.update { it.copy(failure = null, loading = false, completionVisible = true) }
    }

    fun cancelAutoNext() {
        autoNextJob?.cancel()
        autoNextJob = null
        mutableState.update { it.copy(loading = it.loading && !it.seasonTransitionPending,
            seasonTransitionPending = false, completionVisible = false) }
    }

    fun pause() {
        cancelAutoNext()
        savePosition(MarkEvent.STOP)
        state.value.player?.pause()
    }

    fun stop() {
        resolveJob?.cancel()
        release()
    }

    private fun release() {
        cancelAutoNext()
        progressJob?.cancel()
        savePosition(MarkEvent.STOP)
        detachPlayerView()
        val previous = state.value.player
        mutableState.update { it.copy(player = null) }
        ready = false
        markPolicy = null
        markOwnerVersion = null
        previous?.release()
    }
}

private fun playbackFailure(error: Exception): Int = when (error) {
    is IOException -> R.string.player_network_error
    is SiteHttpException -> R.string.player_http_error
    is VideoUnavailableException -> R.string.player_unavailable
    else -> R.string.player_source_error
}
