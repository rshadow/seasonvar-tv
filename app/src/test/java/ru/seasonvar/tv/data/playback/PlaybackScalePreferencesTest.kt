package ru.seasonvar.tv.data.playback

import org.junit.Assert.*
import org.junit.Test
import ru.seasonvar.tv.ui.player.playbackScaleOptions

class PlaybackScalePreferencesTest {
    private val values = mutableMapOf<String, String>()

    private fun save(key: String, value: String?) {
        if (value == null) values.remove(key) else values[key] = value
    }

    private fun scales() = PlaybackScalePreferences(values::get, ::save)

    @Test fun new_and_invalid_settings_keep_the_full_frame() {
        assertEquals(PlaybackScale.ORIGINAL, scales().effective("a"))
        values["playback_scale"] = "missing"
        values["playback_scale_serial_a"] = "200"
        val settings = scales()
        assertEquals(PlaybackScale.ORIGINAL, settings.defaultScale.value)
        settings.setDefault(PlaybackScale.ZOOM)
        assertNull(settings.overrideFor("a"))
        assertEquals(PlaybackScale.ZOOM, settings.effective("a"))
        assertEquals(PlaybackScale.ZOOM, settings.effective(null))
        assertEquals(PlaybackScale.ZOOM, settings.effective(" "))
    }

    @Test fun all_choices_round_trip_and_are_independent_of_speed() {
        values["playback_speed"] = "1.25"
        values["playback_speed_serial_a"] = "1.5"
        val speeds = PlaybackSpeedPreferences(values::get, ::save)
        for (choice in PlaybackScale.entries) {
            scales().setDefault(choice)
            scales().setOverride("a", choice)
            assertEquals(choice, scales().overrideFor("a"))
            assertEquals(choice, scales().effective("b"))
            assertEquals(PlaybackSpeed.ONE_QUARTER, speeds.effective("b"))
            assertEquals(PlaybackSpeed.ONE_HALF, speeds.effective("a"))
        }
        speeds.setOverride("a", null)
        assertEquals(PlaybackScale.ZOOM_150, scales().overrideFor("a"))
    }

    @Test fun explicit_original_and_inheritance_are_distinct() {
        val settings = scales()
        settings.setOverride("a", PlaybackScale.ORIGINAL)
        settings.setDefault(PlaybackScale.STRETCH)
        assertEquals(PlaybackScale.ORIGINAL, scales().effective("a"))
        settings.setOverride("a", null)
        assertFalse(values.containsKey("playback_scale_serial_a"))
        assertEquals(PlaybackScale.STRETCH, scales().effective("a"))
        settings.setDefault(PlaybackScale.ZOOM_120)
        assertEquals(PlaybackScale.ZOOM_120, scales().effective("a"))
    }

    @Test fun session_tracks_default_only_without_a_series_choice() {
        val base = PlaybackSessionState(defaultScale = PlaybackScale.ZOOM_132)
        assertEquals(PlaybackScale.ZOOM_132, base.scale)
        val specific = base.copy(scaleOverride = PlaybackScale.ORIGINAL)
        assertEquals(PlaybackScale.ORIGINAL, specific.copy(defaultScale = PlaybackScale.STRETCH).scale)
        assertEquals(PlaybackScale.ZOOM_132, specific.copy(scaleOverride = null).scale)
        assertFalse(base.canChooseScale)
    }

    @Test fun menu_starts_with_inheritance_and_only_manual_modes_enlarge_the_fitted_frame() {
        assertEquals(listOf(null) + PlaybackScale.entries, playbackScaleOptions)
        assertEquals(listOf(1f, 1f, 1f, 1.1f, 1.2f, 1.32f, 1.5f),
            PlaybackScale.entries.map { it.magnification })
    }
}
