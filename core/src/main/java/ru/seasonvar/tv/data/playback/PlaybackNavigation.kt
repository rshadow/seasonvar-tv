package ru.seasonvar.tv.data.playback

import android.content.Intent
import android.os.Bundle
import ru.seasonvar.tv.data.Episode

data class PlaybackResult(
    val seasonId: String,
    val translationId: String,
    val episodeId: String,
    val episodes: List<Episode> = emptyList(),
    val openSeasonPicker: Boolean = false,
) {
    fun toIntent() = Intent().putExtra("season", seasonId).putExtra("translation", translationId).putExtra("episode", episodeId)
        .putExtra("open_season_picker", openSeasonPicker)
        .putExtras(Bundle().apply { putEpisodes(episodes) })

    companion object {
        fun read(intent: Intent?): PlaybackResult? = intent?.extras?.let {
            PlaybackResult(it.getString("season") ?: return null, it.getString("translation") ?: return null,
                it.getString("episode") ?: return null, it.readEpisodes(), it.getBoolean("open_season_picker"))
        }
    }
}

fun PlaybackRequest.navigationResult(openSeasonPicker: Boolean = false) =
    PlaybackResult(seasonId, translationId, episodeId, episodes, openSeasonPicker && canChooseSeason)

private fun Bundle.putEpisodes(episodes: List<Episode>) {
    putStringArrayList("episode_ids", ArrayList(episodes.map { it.id }))
    putStringArrayList("episode_labels", ArrayList(episodes.map { it.label }))
}

private fun Bundle.readEpisodes() =
    playbackEpisodes(getStringArrayList("episode_ids"), getStringArrayList("episode_labels"))

fun PlaybackRequest.toBundle() = Bundle().apply {
    putString("serial", serialId)
    putString("season", seasonId)
    putString("page", pageUrl)
    putString("translation", translationId)
    putString("episode", episodeId)
    putString("label", episodeLabel)
    putString("title", title)
    putLong("resume_position", resumePositionMillis ?: -1L)
    putInt("season_number", seasonNumber ?: -1)
    putBoolean("can_choose_season", canChooseSeason)
    putEpisodes(episodes)
}

fun playbackRequestFrom(bundle: Bundle?): PlaybackRequest? {
    bundle ?: return null
    return PlaybackRequest(
        bundle.getString("season") ?: return null, bundle.getString("page") ?: return null,
        bundle.getString("translation") ?: return null, bundle.getString("episode") ?: return null,
        bundle.getString("label") ?: return null, bundle.getString("title").orEmpty(),
        bundle.readEpisodes(),
        bundle.getLong("resume_position", -1L).takeIf { it >= 0 }, bundle.getInt("season_number", -1).takeIf { it >= 0 },
        bundle.getString("serial")?.takeIf { it.isNotBlank() },
        canChooseSeason = bundle.getBoolean("can_choose_season"),
    )
}
