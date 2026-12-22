package ru.seasonvar.tv.data.playback

enum class PlaybackSpeed(val multiplier: Float, val storageId: String) {
    HALF(0.5f, "0.5"), THREE_QUARTERS(0.75f, "0.75"), NORMAL(1f, "1"),
    ONE_QUARTER(1.25f, "1.25"), ONE_HALF(1.5f, "1.5"), ONE_THREE_QUARTERS(1.75f, "1.75"), DOUBLE(2f, "2");

    companion object {
        fun fromStorage(value: String?): PlaybackSpeed? = entries.firstOrNull { it.storageId == value }
    }
}

class PlaybackSpeedPreferences(
    read: (String) -> String?,
    write: (String, String?) -> Unit,
) : SeriesPlaybackPreference<PlaybackSpeed>(
    "playback_speed", PlaybackSpeed.NORMAL, read, write, PlaybackSpeed.Companion::fromStorage, PlaybackSpeed::storageId,
) {
    val defaultSpeed get() = defaultValue
}
