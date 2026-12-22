package ru.seasonvar.tv.data.playback

enum class PlaybackScale(val storageId: String, val magnification: Float = 1f) {
    ORIGINAL("original"), ZOOM("zoom"), STRETCH("stretch"),
    ZOOM_110("110", 1.1f), ZOOM_120("120", 1.2f), ZOOM_132("132", 1.32f), ZOOM_150("150", 1.5f);

    companion object {
        fun fromStorage(value: String?): PlaybackScale? = entries.firstOrNull { it.storageId == value }
    }
}

class PlaybackScalePreferences(
    read: (String) -> String?,
    write: (String, String?) -> Unit,
) : SeriesPlaybackPreference<PlaybackScale>(
    "playback_scale", PlaybackScale.ORIGINAL, read, write, PlaybackScale.Companion::fromStorage, PlaybackScale::storageId,
) {
    val defaultScale get() = defaultValue
}
