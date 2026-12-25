package ru.seasonvar.mobile

import ru.seasonvar.tv.data.PublicFeed
import ru.seasonvar.tv.data.account.AccountSession
import ru.seasonvar.tv.data.account.PersonalFeed
import ru.seasonvar.tv.ui.account.AccountUiState

internal class MobileAccountAccess(session: AccountSession, state: AccountUiState) {
    val signedIn = session.user != null
    val recovering = !signedIn && !session.expired && state.recovering
    val checking = !signedIn && !recovering && state.checkingSavedSession
    val cachedOwner = state.previewOwner(session)
    val owner = session.user?.id ?: cachedOwner
    val canBrowse = owner != null
}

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
    data object About : MobilePage { override val title = "О программе" }
    data class Actor(val name: String, val url: String) : MobilePage { override val title get() = name }
}

internal val MobilePage.requiresAccount get() = this is MobilePage.Personal || this == MobilePage.Continue

internal fun ru.seasonvar.tv.ui.details.DetailsUiState.playButtonLabel(): String? {
    val label = episode?.label ?: return null
    val position = resume?.positionMillis ?: return "Смотреть серию $label"
    return if (position > 0) "Продолжить · серия $label · ${time(position)}" else "Продолжить · серия $label"
}

internal fun ru.seasonvar.tv.ui.navigation.Section.mobilePage(): MobilePage? = when {
    publicFeed != null -> publicFeed?.let { MobilePage.Public(it) }
    personalFeed != null -> personalFeed?.let { MobilePage.Personal(it) }
    this == ru.seasonvar.tv.ui.navigation.Section.SMART_CONTINUE -> MobilePage.Continue
    else -> null
}

internal fun ru.seasonvar.tv.ui.navigation.Section.mobileTitle(): String = mobilePage()?.title ?: storageId
