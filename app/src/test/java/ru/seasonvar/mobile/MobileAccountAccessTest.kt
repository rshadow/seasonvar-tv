package ru.seasonvar.mobile

import org.junit.Assert.*
import org.junit.Test
import ru.seasonvar.tv.data.account.AccountSession
import ru.seasonvar.tv.data.account.AccountUser
import ru.seasonvar.tv.data.account.PersonalFeed
import ru.seasonvar.tv.ui.account.AccountFailure
import ru.seasonvar.tv.ui.account.AccountUiState

class MobileAccountAccessTest {
    private val saved = AccountUiState(busy = false, recovering = true,
        failure = AccountFailure.NETWORK, cachedOwner = "12")

    @Test fun startup_and_manual_retry_keep_the_login_form_out_of_view() {
        val initial = MobileAccountAccess(AccountSession(), AccountUiState(checkingSavedSession = true))
        assertTrue(initial.checking)
        assertFalse(initial.canBrowse)
        for (state in listOf(saved, saved.copy(busy = true, checkingSavedSession = true))) {
            val access = MobileAccountAccess(AccountSession(), state)
            assertTrue(access.recovering)
            assertFalse(access.signedIn)
            assertEquals("12", access.cachedOwner)
            assertTrue(access.canBrowse)
        }
    }

    @Test fun a_saved_login_without_a_bound_owner_can_only_retry_or_log_out() {
        val access = MobileAccountAccess(AccountSession(), saved.copy(cachedOwner = null))
        assertTrue(access.recovering)
        assertFalse(access.canBrowse)
    }

    @Test fun loss_or_replacement_of_the_owner_disables_cached_lists_immediately() {
        assertTrue(MobileAccountAccess(AccountSession(), saved.withCurrentOwner("12")).canBrowse)
        for (owner in listOf(null, "34")) {
            val access = MobileAccountAccess(AccountSession(), saved.withCurrentOwner(owner))
            assertFalse(access.canBrowse)
            assertTrue(access.recovering)
        }
        assertFalse(MobileAccountAccess(AccountSession(version = 1), saved).canBrowse)
    }

    @Test fun confirmed_owner_has_priority_and_expiry_rejects_stale_preview() {
        val signedIn = MobileAccountAccess(AccountSession(AccountUser("34", "Тест", null), 1), saved)
        assertTrue(signedIn.signedIn)
        assertFalse(signedIn.recovering)
        assertNull(signedIn.cachedOwner)
        assertEquals("34", signedIn.owner)
        val expired = MobileAccountAccess(AccountSession(version = 1, expired = true), saved)
        assertFalse(expired.canBrowse)
        assertFalse(expired.recovering)
        assertFalse(MobileAccountAccess(AccountSession(version = 1), saved.copy(recovering = false)).canBrowse)
    }

    @Test fun history_personal_lists_and_continue_all_require_account() {
        assertTrue(PersonalFeed.entries.all { MobilePage.Personal(it).requiresAccount })
        assertTrue(MobilePage.Continue.requiresAccount)
        assertFalse(MobilePage.Catalog.requiresAccount)
        assertFalse(MobilePage.Search.requiresAccount)
    }
}
