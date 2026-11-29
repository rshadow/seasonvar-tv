package ru.seasonvar.tv.ui.account

import android.content.Context
import coil.request.CachePolicy
import coil.request.ImageRequest
import java.time.format.DateTimeFormatter
import java.util.Locale
import ru.seasonvar.core.R
import ru.seasonvar.tv.ui.openBrowser
import ru.seasonvar.tv.data.SeriesEntry
import ru.seasonvar.tv.data.account.AccountPremium
import ru.seasonvar.tv.data.account.AccountUser
import ru.seasonvar.tv.data.account.AccountSession
import ru.seasonvar.tv.data.account.AccountListStatus

const val REGISTRATION_URL = "https://seasonvar.ru/?mod=reg"

fun AccountUiState.errorMessage(session: AccountSession): Int? = when {
    failure == AccountFailure.CREDENTIALS -> R.string.account_bad_credentials
    failure == AccountFailure.EXPIRED || session.expired -> R.string.account_expired
    failure == AccountFailure.NETWORK -> R.string.account_network_error
    failure == AccountFailure.HTTP -> R.string.account_http_error
    failure == AccountFailure.STORAGE -> R.string.account_storage_error
    failure != null -> R.string.account_markup_error
    else -> null
}

val AccountUiState.canCheckSession: Boolean get() = when (failure) {
    AccountFailure.NETWORK, AccountFailure.HTTP, AccountFailure.MARKUP, AccountFailure.STORAGE -> true
    else -> false
}

fun listStatusLabel(status: AccountListStatus): Int = when (status) {
    AccountListStatus.WANT_TO_WATCH -> R.string.mark_list_want
    AccountListStatus.WATCHING -> R.string.mark_list_watching
    AccountListStatus.WATCHED -> R.string.mark_list_watched
    AccountListStatus.NOT_WATCHING -> R.string.mark_list_not_watching
}

val accountRegistrationSteps = listOf(
    R.string.account_registration_step_form,
    R.string.account_registration_step_email,
    R.string.account_registration_step_sign_in,
)

fun openAccountRegistration(context: Context): Boolean = openBrowser(context, REGISTRATION_URL)

fun accountAvatarRequest(context: Context, user: AccountUser, version: Long): ImageRequest =
    ImageRequest.Builder(context).data(user.avatarUrl).diskCachePolicy(CachePolicy.DISABLED)
        .memoryCacheKey("account-pane-avatar-${user.id}-$version-${user.avatarUrl}").build()

private val premiumDateFormat = DateTimeFormatter.ofPattern("dd.MM.uuuu", Locale.ROOT)
private val markProgressPrefix = Regex("""^Отмечено\b\s*:?\s*""", RegexOption.IGNORE_CASE)

fun accountPremiumText(context: Context, premium: AccountPremium): String = when (premium) {
    is AccountPremium.Until -> context.getString(R.string.account_premium_until, premium.date.format(premiumDateFormat))
    AccountPremium.Inactive -> context.getString(R.string.account_premium_inactive)
    AccountPremium.Unknown -> context.getString(R.string.account_premium_unknown)
}

fun accountProgressText(context: Context, entry: SeriesEntry, compact: Boolean = false): String? {
    val progress = entry.accountProgress
        ?: return entry.accountMark?.progress?.trim()?.replaceFirst(markProgressPrefix, "")?.trim()?.takeIf { it.isNotBlank() }
    val seasons = progress.seasons?.let {
        context.getString(if (compact) R.string.details_progress_season else R.string.account_progress_seasons, it.marked, it.total)
    }
    val episodes = progress.episodes?.takeIf { it.seasonId == entry.id }?.counter?.let {
        context.getString(if (compact) R.string.details_progress_episode else R.string.account_progress_episodes, it.marked, it.total)
    }
    return listOfNotNull(seasons, episodes).joinToString(" · ").takeIf { it.isNotBlank() }
}
