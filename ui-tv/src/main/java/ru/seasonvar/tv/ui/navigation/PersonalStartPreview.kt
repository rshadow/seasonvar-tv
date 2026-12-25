package ru.seasonvar.tv.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import ru.seasonvar.tv.data.account.AccountSession
import ru.seasonvar.tv.data.account.PersonalListFilters
import ru.seasonvar.tv.ui.account.AccountUiState
import ru.seasonvar.tv.ui.catalog.CatalogUiState
import ru.seasonvar.tv.ui.catalog.LoadFailure

internal data class PersonalStartPreview(
    val section: Section,
    val owner: String,
    val state: CatalogUiState,
    val filters: PersonalListFilters = PersonalListFilters(),
) {
    fun isAvailable(account: AccountSession, status: AccountUiState): Boolean {
        if (account.expired) return false
        val user = account.user
        if (user != null) return user.id == owner
        if (status.recovering) return status.previewOwner(account) == owner
        return account.version == 0L && status.busy
    }
}

internal val CatalogUiState.replacesPreview: Boolean get() = loaded && (!cached || !loading)

/** До подтверждения читаем с диска только выбранный раздел. Не убираем его во время повторной проверки. */
@Composable
internal fun rememberPersonalPreview(section: Section, account: AccountSession, status: AccountUiState,
    initial: PersonalStartPreview?, load: suspend (Section, String) -> PersonalStartPreview?): PersonalStartPreview? {
    if (!section.requiresAccount) return null
    if (initial?.section == section) return initial
    val owner = status.previewOwner(account)
    val displayOwner = owner ?: account.user?.id ?: return null
    var cached by remember(section, displayOwner) { mutableStateOf<PersonalStartPreview?>(null) }
    LaunchedEffect(section, owner) {
        if (owner == null) return@LaunchedEffect
        cached = load(section, owner) ?: PersonalStartPreview(section, owner,
            CatalogUiState(loading = false, failure = LoadFailure.NETWORK))
    }
    // После подтверждения того же аккаунта сохраняем выдачу до получения живого списка.
    return cached?.takeIf { it.section == section && it.isAvailable(account, status) && (account.user == null || it.state.loaded) }
}
