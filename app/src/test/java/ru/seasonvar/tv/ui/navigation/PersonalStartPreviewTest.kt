package ru.seasonvar.tv.ui.navigation

import org.junit.Assert.*
import org.junit.Test
import ru.seasonvar.tv.data.account.AccountSession
import ru.seasonvar.tv.data.account.AccountUser
import ru.seasonvar.tv.ui.account.AccountFailure
import ru.seasonvar.tv.ui.account.AccountUiState
import ru.seasonvar.tv.ui.catalog.CatalogUiState

class PersonalStartPreviewTest {
    private val preview = PersonalStartPreview(Section.HISTORY, "12", CatalogUiState(cached = true))
    private val startup = AccountSession()
    private val retry = AccountUiState(busy = false, recovering = true, cachedOwner = "12")

    @Test fun only_the_verified_owner_keeps_the_preview_during_outage_and_retries() {
        assertTrue(preview.isAvailable(startup, AccountUiState(checkingSavedSession = true)))
        for (failure in listOf(AccountFailure.NETWORK, AccountFailure.HTTP, AccountFailure.MARKUP)) {
            val failed = retry.copy(failure = failure)
            assertTrue(preview.isAvailable(startup, failed))
            assertTrue(preview.isAvailable(startup, failed.copy(busy = true, checkingSavedSession = true)))
            assertFalse(preview.isAvailable(startup, failed.copy(cachedOwner = null)))
            assertFalse(preview.isAvailable(startup, failed.copy(cachedOwner = "13", busy = true)))
            assertFalse(preview.isAvailable(startup, AccountUiState(busy = false, failure = failure)))
        }
    }

    @Test fun changing_owner_or_ending_the_session_revokes_the_preview_even_with_an_old_status() {
        assertTrue(preview.isAvailable(AccountSession(AccountUser("12", "Owner", null), 1), retry))
        assertFalse(preview.isAvailable(AccountSession(AccountUser("13", "Other", null), 1), retry))
        assertFalse(preview.isAvailable(AccountSession(version = 1), retry))
        assertFalse(preview.isAvailable(AccountSession(expired = true), retry))
        assertNull(retry.previewOwner(AccountSession(AccountUser("12", "Owner", null), 1)))
        assertNull(retry.previewOwner(AccountSession(expired = true)))
    }
}
