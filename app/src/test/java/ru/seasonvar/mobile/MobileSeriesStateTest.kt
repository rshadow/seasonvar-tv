package ru.seasonvar.mobile

import org.junit.Assert.assertEquals
import org.junit.Test
import ru.seasonvar.tv.data.Episode
import ru.seasonvar.tv.data.ResumePoint
import ru.seasonvar.tv.data.SeriesDetails
import ru.seasonvar.tv.data.SeriesEntry
import ru.seasonvar.tv.data.Translation
import ru.seasonvar.tv.ui.details.DetailsUiState

class MobileSeriesStateTest {
    private val entry = SeriesEntry("2", "https://seasonvar.ru/serial-2-test.html", "Тест", 2, "", "")
    private val voice = Translation("a", "Озвучка", listOf(Episode("3_seriya", "3")))
    private val details = SeriesDetails(entry, "1", emptyList(), emptyList(), emptyList(), emptyList(), listOf(voice), voice.id)
    private val state = DetailsUiState(entry, details, translationId = voice.id, episodeId = "3_seriya")
    private val resume = ResumePoint(entry.id, voice.id, "3_seriya", 0)

    @Test fun next_episode_starts_from_zero_and_still_says_continue() {
        assertEquals("Продолжить · серия 3", state.copy(seasonResume = resume).playButtonLabel())
    }

    @Test fun continuing_an_episode_keeps_the_position_inside_the_button() {
        assertEquals("Продолжить · серия 3 · 18:32", state.copy(seasonResume = resume.copy(positionMillis = 1_112_000)).playButtonLabel())
    }

    @Test fun new_or_different_selection_says_watch() {
        listOf(null, resume.copy(seasonId = "1"), resume.copy(translationId = "b"), resume.copy(episodeId = "1_seriya")).forEach { point ->
            assertEquals("Смотреть серию 3", state.copy(seasonResume = point).playButtonLabel())
        }
    }
}
