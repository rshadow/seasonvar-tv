package ru.seasonvar.mobile

import ru.seasonvar.tv.data.PublicFeed
import ru.seasonvar.tv.data.ResumePoint
import ru.seasonvar.tv.data.SeriesDetails
import ru.seasonvar.tv.data.SeriesEntry
import ru.seasonvar.tv.data.account.PersonalFeed
import ru.seasonvar.tv.data.comments.SeasonComment

internal enum class MobileTab(val label: String, val icon: String) {
    HOME("Главная", "⌂"), CATALOG("Каталог", "▦"), SEARCH("Поиск", "⌕"), PERSONAL("Моё", "♡"),
}

internal sealed interface MobilePage {
    val title: String

    data class Public(val feed: PublicFeed) : MobilePage {
        override val title get() = when (feed) {
            PublicFeed.TODAY -> "Сегодня"
            PublicFeed.UPDATES -> "Обновления"
            PublicFeed.TOP -> "Топ"
            PublicFeed.NEWEST -> "Новинки"
            PublicFeed.BEST -> "Лучшие сериалы"
            PublicFeed.ANNOUNCEMENTS -> "Анонсы"
        }
    }

    data class Personal(val feed: PersonalFeed) : MobilePage {
        override val title get() = when (feed) {
            PersonalFeed.RESUME -> "На чём остановились"
            PersonalFeed.UPDATES -> "Есть обновления"
            PersonalFeed.NO_UPDATES -> "Нет новых серий"
            PersonalFeed.WANT -> "Хочу посмотреть"
            PersonalFeed.WATCHED -> "Посмотрел"
            PersonalFeed.HISTORY -> "История просмотров"
        }
    }

    data object Continue : MobilePage { override val title = "Продолжить" }
    data object Catalog : MobilePage { override val title = "Каталог" }
    data object Search : MobilePage { override val title = "Результаты поиска" }
}

internal data class MobileRows(
    val entries: List<SeriesEntry> = emptyList(),
    val loading: Boolean = false,
    val loaded: Boolean = false,
    val error: String? = null,
    val hasMore: Boolean = false,
)

internal data class MobileSeriesState(
    val entry: SeriesEntry,
    val details: SeriesDetails? = null,
    val loading: Boolean = true,
    val error: String? = null,
    val selectionHint: String? = null,
    val translationId: String? = null,
    val episodeId: String? = null,
    val resume: ResumePoint? = null,
    val comments: List<SeasonComment> = emptyList(),
    val commentPage: Int? = 1,
    val commentsLoading: Boolean = false,
    val commentsError: String? = null,
) {
    val translation get() = details?.translations?.firstOrNull { it.id == translationId }
    fun resumeFor(episodeId: String) = resume?.takeIf {
        it.seasonId == entry.id && it.translationId == translationId && it.episodeId == episodeId
    }

    fun playButtonLabel(): String? {
        val episode = translation?.episodes?.firstOrNull { it.id == episodeId } ?: return null
        val position = resumeFor(episode.id)?.positionMillis
        return when {
            position == null -> "Смотреть серию ${episode.label}"
            position > 0 -> "Продолжить · серия ${episode.label} · ${time(position)}"
            else -> "Продолжить · серия ${episode.label}"
        }
    }
}

internal fun ru.seasonvar.tv.ui.navigation.Section.mobilePage(): MobilePage? = when {
    publicFeed != null -> publicFeed?.let { MobilePage.Public(it) }
    personalFeed != null -> personalFeed?.let { MobilePage.Personal(it) }
    this == ru.seasonvar.tv.ui.navigation.Section.SMART_CONTINUE -> MobilePage.Continue
    else -> null
}

internal fun ru.seasonvar.tv.ui.navigation.Section.mobileTitle(): String = mobilePage()?.title ?: storageId
