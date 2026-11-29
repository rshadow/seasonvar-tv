package ru.seasonvar.tv.ui.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import ru.seasonvar.core.R
import ru.seasonvar.tv.data.account.AccountSession
import ru.seasonvar.tv.data.playback.MarkSyncPhase
import ru.seasonvar.tv.data.playback.MarkSyncState
import ru.seasonvar.tv.data.playback.PlaybackRequest
import ru.seasonvar.tv.data.playback.PlaybackSpeed
import ru.seasonvar.tv.data.playback.markOwner
import java.time.ZoneId

fun PlaybackRequest.playerTitle(context: Context): String = seasonNumber?.let { season ->
    context.getString(R.string.player_title_with_season, title, season, episodeLabel)
} ?: context.getString(R.string.player_title, title, episodeLabel)

val playbackSpeedOptions: List<PlaybackSpeed?> = listOf(null) + PlaybackSpeed.entries

fun playbackSpeedOptionText(context: Context, option: PlaybackSpeed?, default: PlaybackSpeed): String =
    if (option != null) context.getString(playbackSpeedLabel(option))
    else context.getString(R.string.playback_speed_inherit, context.getString(playbackSpeedLabel(default)))

fun playerSyncMessage(session: AccountSession, mark: MarkSyncState): Int? = when {
    session.expired -> R.string.account_expired
    mark.owner == null || mark.owner != markOwner(session.user) -> null
    mark.phase == MarkSyncPhase.RETRYING -> R.string.player_progress_sync_retry
    mark.phase == MarkSyncPhase.FAILED -> R.string.player_progress_sync_error
    else -> null
}

fun currentPlayerClock(): String = formatPlayerClock(System.currentTimeMillis(), ZoneId.systemDefault())

fun observePlayerClock(context: Context) = callbackFlow {
    val appContext = context.applicationContext
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { trySend(currentPlayerClock()) }
    }
    val filter = IntentFilter().apply {
        addAction(Intent.ACTION_TIME_TICK)
        addAction(Intent.ACTION_TIME_CHANGED)
        addAction(Intent.ACTION_TIMEZONE_CHANGED)
    }
    ContextCompat.registerReceiver(appContext, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    trySend(currentPlayerClock())
    awaitClose { appContext.unregisterReceiver(receiver) }
}.conflate()
