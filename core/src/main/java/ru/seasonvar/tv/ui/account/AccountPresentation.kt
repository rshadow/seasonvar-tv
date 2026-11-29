package ru.seasonvar.tv.ui.account

import ru.seasonvar.core.R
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
