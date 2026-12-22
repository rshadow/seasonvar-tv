package ru.seasonvar.tv.ui.player

import android.content.Context
import android.view.View
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import ru.seasonvar.core.R
import ru.seasonvar.tv.data.playback.PlaybackScale

val playbackScaleOptions: List<PlaybackScale?> = listOf(null) + PlaybackScale.entries

fun playbackScaleLabel(scale: PlaybackScale): Int = when (scale) {
    PlaybackScale.ORIGINAL -> R.string.playback_scale_original
    PlaybackScale.ZOOM -> R.string.playback_scale_zoom
    PlaybackScale.STRETCH -> R.string.playback_scale_stretch
    PlaybackScale.ZOOM_110 -> R.string.playback_scale_110
    PlaybackScale.ZOOM_120 -> R.string.playback_scale_120
    PlaybackScale.ZOOM_132 -> R.string.playback_scale_132
    PlaybackScale.ZOOM_150 -> R.string.playback_scale_150
}

fun playbackScaleDescription(scale: PlaybackScale?): Int? = when (scale) {
    PlaybackScale.ORIGINAL -> R.string.playback_scale_original_detail
    PlaybackScale.ZOOM -> R.string.playback_scale_zoom_detail
    PlaybackScale.STRETCH -> R.string.playback_scale_stretch_detail
    else -> null
}

fun playbackScaleOptionText(context: Context, option: PlaybackScale?, default: PlaybackScale): String =
    if (option != null) context.getString(playbackScaleLabel(option))
    else context.getString(R.string.playback_scale_inherit, context.getString(playbackScaleLabel(default)))

/** Enlarge the fitted video around its centre, keeping the controller at screen size. */
@androidx.annotation.OptIn(UnstableApi::class)
fun PlayerView.applyPlaybackScale(scale: PlaybackScale) {
    resizeMode = when (scale) {
        PlaybackScale.ZOOM -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        PlaybackScale.STRETCH -> AspectRatioFrameLayout.RESIZE_MODE_FILL
        else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
    }
    val frame = findViewById<View>(androidx.media3.ui.R.id.exo_content_frame) ?: return
    frame.scaleX = scale.magnification
    frame.scaleY = scale.magnification
}
