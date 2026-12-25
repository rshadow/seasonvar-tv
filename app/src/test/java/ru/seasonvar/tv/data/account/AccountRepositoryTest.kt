package ru.seasonvar.tv.data.account

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test
import ru.seasonvar.tv.data.MarkupChangedException
import ru.seasonvar.tv.data.SiteHttpException
import ru.seasonvar.tv.diagnostics.DiagnosticStep
import ru.seasonvar.tv.diagnostics.LocalDiagnosticFailure
import java.io.IOException

class AccountRepositoryTest {
    private val authenticated get() = javaClass.getResource("/account-resume.html")!!.readText()
    private val guest = """<div class="headblock-menu"><a href="/?mod=login">Вход</a></div><div class="pgs-marks"></div>"""
    private val site = "https://seasonvar.ru/".toHttpUrl()
    private class SwitchableSessionStore : SessionStore {
        var encryptedWritesAvailable = false
        private var saved = StoredSession(emptyList())
        override fun read() = saved.cookies
        override fun readSession() = saved
        override fun save(cookies: List<Cookie>) = saveSession(StoredSession(cookies))
        override fun saveSession(session: StoredSession) {
            if (!session.unencrypted && !encryptedWritesAvailable) {
                throw SessionStorageException(LocalDiagnosticFailure(DiagnosticStep.KEY_CREATE, "UNKNOWN"))
            }
            saved = if (session.unencrypted) StoredSession(session.cookies, unencrypted = true) else session
        }
        override fun clear() { saved = StoredSession(emptyList()) }
    }
    private inner class Transport : AccountTransport {
        val calls = mutableListOf<String>()
        val replies = ArrayDeque<suspend () -> String>()
        var page = authenticated
        var historyPage = javaClass.getResource("/account-history.html")!!.readText()
        var accepted = true
        var expired = false
        var offline = false
        override suspend fun get(url: String, jar: SessionCookies): String {
            calls += url
            replies.removeFirstOrNull()?.let { return it() }
            if (offline) throw IOException()
            return if ((url.endsWith("/resume") || HistoryParser.pageUrl(url) != null) && accepted && !expired && jar.loadForRequest(site).isNotEmpty()) {
                if (HistoryParser.pageUrl(url) != null) historyPage else page
            } else guest
        }
        override suspend fun saveMark(mark: PlaybackMark, jar: SessionCookies): String = error("Unexpected mark write")
        override suspend fun login(login: String, password: String, jar: SessionCookies): String {
            calls += "POST login"
            jar.saveFromResponse(site, listOf(Cookie.Builder().name("svid1").value("dummy-session").hostOnlyDomain("seasonvar.ru").secure().build()))
            return authenticated
        }
    }
    @Test fun login_is_verified_by_a_second_request_and_restore_does_not_need_password() = runBlocking {
        val store = MemorySessionStore(); val manager = SessionManager(store); val transport = Transport()
        val repository = AccountRepository(manager, transport)
        repository.login("example", "dummy-password")
        assertEquals(listOf("https://seasonvar.ru/?mod=login", "POST login", "https://seasonvar.ru/resume"), transport.calls)
        assertEquals("12", repository.session.value.user!!.id)
        assertEquals(2, repository.resume().entries.size)
        val restored = AccountRepository(SessionManager(store), transport)
        restored.restore()
        assertEquals("12", restored.session.value.user!!.id)
    }
    @Test fun profile_refresh_updates_premium_without_changing_the_session_generation() = runBlocking {
        val transport = Transport()
        fun premium(date: String) = authenticated.replace("headblock-menu\">",
            "headblock-menu\"><a href='/premium'>Премиум до $date</a>")
        transport.page = premium("10.11.2028")
        val repository = AccountRepository(SessionManager(MemorySessionStore()), transport)
        repository.login("example", "dummy-password")
        val version = repository.session.value.version
        assertEquals(AccountPremium.Until(java.time.LocalDate.of(2028, 11, 10)), repository.session.value.user!!.premium)
        transport.page = premium("11.12.2029")
        repository.restore()
        assertEquals(version, repository.session.value.version)
        assertEquals(AccountPremium.Until(java.time.LocalDate.of(2029, 12, 11)), repository.session.value.user!!.premium)
        transport.offline = true
        try { repository.restore(); fail() } catch (_: IOException) { }
        assertEquals(version, repository.session.value.version)
        assertEquals(AccountPremium.Until(java.time.LocalDate.of(2029, 12, 11)), repository.session.value.user!!.premium)
        transport.offline = false; transport.expired = true
        try { repository.restore(); fail() } catch (_: SessionExpiredException) { }
        assertNull(repository.session.value.user)
        assertTrue(repository.session.value.version > version)
    }

    @Test fun restoring_a_different_account_changes_the_session_generation() = runBlocking {
        val transport = Transport()
        val repository = AccountRepository(SessionManager(MemorySessionStore()), transport)
        repository.login("example", "dummy-password")
        val version = repository.session.value.version
        transport.page = authenticated.replace("/profile/12", "/profile/13")
        repository.restore()
        assertEquals("13", repository.session.value.user!!.id)
        assertEquals(version + 1, repository.session.value.version)
    }

    @Test fun unknown_account_identifier_does_not_preserve_the_session_generation() = runBlocking {
        val transport = Transport().apply { page = authenticated.replace("/profile/12", "/other") }
        val repository = AccountRepository(SessionManager(MemorySessionStore()), transport)
        repository.login("example", "dummy-password")
        val version = repository.session.value.version
        assertEquals("session", repository.session.value.user!!.id)
        repository.restore()
        assertEquals(version + 1, repository.session.value.version)
    }

    @Test fun successful_http_or_post_body_is_not_proof_of_login() = runBlocking {
        val store = MemorySessionStore(); val transport = Transport().apply { accepted = false }
        val repository = AccountRepository(SessionManager(store), transport)
        try { repository.login("example", "dummy-password"); fail() } catch (_: LoginRejectedException) { }
        assertNull(repository.session.value.user)
        assertTrue(store.cookies.isEmpty())
    }

    @Test fun approved_fallback_restores_and_rotates_cookies_then_migrates_to_keystore() = runBlocking {
        val store = SwitchableSessionStore()
        val transport = Transport()
        val repository = AccountRepository(SessionManager(store), transport)
        val pending = checkNotNull(repository.login("example", "dummy-password"))
        assertEquals("K03-UNKNOWN", pending.failure.diagnostic?.code)
        assertNull(repository.session.value.user)
        assertTrue(store.read().isEmpty())
        repository.finishLogin(pending, remember = true)
        assertEquals("12", repository.session.value.user?.id)
        assertTrue(store.readSession().unencrypted)
        assertNull(store.readSession().owner)
        assertEquals(1, transport.calls.count { it == "POST login" })

        val restartedManager = SessionManager(store)
        val restarted = AccountRepository(restartedManager, transport)
        restarted.restore()
        assertEquals("12", restarted.session.value.user?.id)
        assertTrue(store.readSession().unencrypted)
        val rotated = Cookie.Builder().name("svid1").value("rotated-fixture").hostOnlyDomain("seasonvar.ru").secure().build()
        restartedManager.current().saveFromResponse(site, listOf(rotated))
        assertEquals(listOf(rotated), store.read())

        store.encryptedWritesAvailable = true
        restarted.restore()
        assertFalse(store.readSession().unencrypted)
        assertEquals(listOf(rotated), store.read())
        assertEquals("12", store.readSession().owner)
        restarted.logout()
        assertTrue(store.read().isEmpty())
        assertNull(restarted.session.value.user)
    }

    @Test fun declining_fallback_keeps_the_verified_login_only_in_memory() = runBlocking {
        val store = SwitchableSessionStore()
        val transport = Transport()
        val manager = SessionManager(store)
        val repository = AccountRepository(manager, transport)
        val pending = checkNotNull(repository.login("example", "dummy-password"))
        repository.finishLogin(pending, remember = false)
        assertEquals("12", repository.session.value.user?.id)

        store.encryptedWritesAvailable = true
        manager.current().saveFromResponse(site, listOf(Cookie.Builder().name("svid1").value("rotated-fixture")
            .hostOnlyDomain("seasonvar.ru").secure().build()))
        repository.restore()
        assertTrue(store.read().isEmpty())
        val restarted = AccountRepository(SessionManager(store), transport)
        restarted.restore()
        assertNull(restarted.session.value.user)
    }

    @Test fun signing_out_clears_an_unencrypted_session_while_keystore_is_still_unavailable() = runBlocking {
        val store = SwitchableSessionStore()
        val transport = Transport()
        val repository = AccountRepository(SessionManager(store), transport)
        val pending = checkNotNull(repository.login("example", "dummy-password"))
        repository.finishLogin(pending, remember = true)
        repository.logout()

        val restarted = AccountRepository(SessionManager(store), transport)
        restarted.restore()
        assertNull(restarted.session.value.user)
        assertTrue(store.read().isEmpty())
    }
    @Test fun expired_session_clears_identity_and_private_list_instead_of_reporting_empty() = runBlocking {
        val store = MemorySessionStore(); val manager = SessionManager(store); val transport = Transport()
        val repository = AccountRepository(manager, transport)
        repository.login("example", "dummy-password")
        transport.expired = true
        try { repository.resume(); fail() } catch (_: SessionExpiredException) { }
        assertNull(repository.session.value.user)
        assertTrue(repository.session.value.expired)
        assertFalse(manager.hasSession())
    }
    @Test fun network_failure_does_not_destroy_persisted_session() = runBlocking {
        val store = MemorySessionStore(); val transport = Transport(); val repository = AccountRepository(SessionManager(store), transport)
        repository.login("example", "dummy-password")
        transport.offline = true
        try { repository.restore(); fail() } catch (_: IOException) { }
        assertNotNull(repository.session.value.user)
        assertFalse(store.cookies.isEmpty())
    }
    @Test fun single_guest_on_cold_start_or_personal_read_recovers_without_logging_in() = runBlocking {
        val store = MemorySessionStore(); val transport = Transport()
        AccountRepository(SessionManager(store), transport).login("example", "dummy-password")
        val repository = AccountRepository(SessionManager(store), transport)
        transport.calls.clear()
        transport.replies.add { guest }
        repository.restore()
        val current = repository.session.value
        assertEquals("12", current.user?.id)
        transport.replies.add { guest }
        assertEquals(2, repository.resume().entries.size)
        assertEquals(current, repository.session.value)
        assertEquals(List(4) { PersonalFeed.RESUME.url }, transport.calls)
        assertTrue(repository.hasSavedSession())
    }

    @Test fun failed_guest_confirmation_keeps_saved_login_until_two_explicit_guest_responses() = runBlocking {
        val store = MemorySessionStore(); val transport = Transport()
        AccountRepository(SessionManager(store), transport).login("example", "dummy-password")
        val repository = AccountRepository(SessionManager(store), transport)
        suspend fun checkFailure(type: Class<out Exception>, failure: suspend () -> String) {
            transport.replies.add { guest }
            transport.replies.add(failure)
            val error = runCatching { repository.restore() }.exceptionOrNull()
            assertEquals(type, error?.javaClass)
            assertEquals(AccountSession(), repository.session.value)
            assertTrue(repository.hasSavedSession())
            assertEquals("12", repository.startupOwner())
        }
        checkFailure(IOException::class.java) { throw IOException() }
        checkFailure(SiteHttpException::class.java) { throw SiteHttpException(503) }
        checkFailure(MarkupChangedException::class.java) { "<div class='headblock-menu'></div>" }
        transport.calls.clear()
        transport.expired = true
        assertTrue(runCatching { repository.restore() }.exceptionOrNull() is SessionExpiredException)
        assertEquals(List(2) { PersonalFeed.RESUME.url }, transport.calls)
        assertTrue(repository.session.value.expired)
        assertFalse(repository.hasSavedSession())
        assertTrue(store.cookies.isEmpty())
    }

    @Test fun incomplete_menu_or_unknown_profile_cannot_replace_the_confirmed_owner() = runBlocking {
        val store = MemorySessionStore(); val transport = Transport()
        val active = AccountRepository(SessionManager(store), transport)
        active.login("example", "dummy-password")
        val cold = AccountRepository(SessionManager(store), transport)
        val current = active.session.value
        for (reply in listOf("<div class='headblock-menu'></div>", authenticated.replace("/profile/12", "/other"))) {
            transport.page = reply
            assertTrue(runCatching { cold.restore() }.exceptionOrNull() is MarkupChangedException)
            assertTrue(runCatching { active.restore() }.exceptionOrNull() is MarkupChangedException)
            assertTrue(runCatching { active.resume() }.exceptionOrNull() is MarkupChangedException)
            assertEquals("12", cold.startupOwner())
        }
        transport.page = authenticated.replace("/profile/12", "/profile/13")
        assertTrue(runCatching { active.resume() }.exceptionOrNull() is MarkupChangedException)
        assertEquals(current, active.session.value)
        assertEquals("12", store.owner)
        assertTrue(store.cookies.isNotEmpty())
    }

    @Test fun logout_cancels_pending_guest_confirmation_and_does_not_expire_the_next_login() = runBlocking {
        val transport = Transport()
        val repository = AccountRepository(SessionManager(MemorySessionStore()), transport)
        repository.login("example", "dummy-password")
        val waiting = CompletableDeferred<Unit>()
        val response = CompletableDeferred<String>()
        transport.replies.add { guest }
        transport.replies.add { waiting.complete(Unit); response.await() }
        val read = async { repository.resume() }
        try {
            withTimeout(5_000) {
                waiting.await()
                repository.logout()
                repository.login("example", "dummy-password")
            }
        } finally { response.complete(guest) }
        read.join()
        assertTrue(read.isCancelled)
        assertEquals("12", repository.session.value.user?.id)
        assertTrue(repository.hasSavedSession())
    }

    @Test fun a_delayed_guest_cannot_expire_a_newer_profile_check_or_cookie_for_the_same_owner() = runBlocking {
        for (rotateCookie in listOf(false, true)) {
            val transport = Transport()
            val manager = SessionManager(MemorySessionStore())
            val repository = AccountRepository(manager, transport)
            repository.login("example", "dummy-password")
            val previous = repository.session.value
            val waiting = CompletableDeferred<Unit>()
            val response = CompletableDeferred<String>()
            transport.replies.add { guest }
            transport.replies.add { waiting.complete(Unit); response.await() }
            val read = async { runCatching { repository.resume() }.exceptionOrNull() }
            try {
                withTimeout(5_000) {
                    waiting.await()
                    if (rotateCookie) {
                        val jar = manager.current()
                        val exchange = checkNotNull(manager.beginExchange(jar))
                        exchange.saveFromResponse(site, listOf(Cookie.Builder().name("svid1").value("rotated")
                            .hostOnlyDomain("seasonvar.ru").secure().build()))
                        manager.finishExchange(jar, exchange, authenticated)
                    } else repository.restore()
                }
            } finally { response.complete(guest) }
            assertTrue(read.await() is MarkupChangedException)
            assertEquals(previous, repository.session.value)
            assertTrue(repository.hasSavedSession())
            if (rotateCookie) {
                assertNull(repository.startupOwner())
                repository.restore()
            }
            assertEquals("12", repository.startupOwner())
        }
    }
    @Test fun offline_logout_still_clears_local_identity_and_cookies() = runBlocking {
        val store = MemorySessionStore(); val manager = SessionManager(store); val transport = Transport()
        val repository = AccountRepository(manager, transport)
        repository.login("example", "dummy-password")
        transport.offline = true
        repository.logout()
        assertNull(repository.session.value.user)
        assertFalse(manager.hasSession())
        assertTrue(store.cookies.isEmpty())
    }
    @Test fun personal_sections_select_their_tab_and_history_uses_its_own_route() = runBlocking {
        val transport = Transport().apply { page = javaClass.getResource("/account-resume-current.html")!!.readText() }
        val repository = AccountRepository(SessionManager(MemorySessionStore()), transport)
        repository.login("example", "dummy-password")
        transport.calls.clear()
        val expected = listOf(listOf("123", "456"), listOf("123"), listOf("456"), listOf("789"), listOf("999"), listOf("123", "456", "123"))
        PersonalFeed.entries.forEachIndexed { index, feed ->
            assertEquals(expected[index], repository.personalList(feed).entries.map { it.id })
        }
        assertEquals(List(5) { "https://seasonvar.ru/resume" } + "https://seasonvar.ru/?mod=history", transport.calls)
    }
    @Test fun expiration_in_any_personal_section_clears_the_session() = runBlocking {
        PersonalFeed.entries.forEach { feed ->
            val manager = SessionManager(MemorySessionStore())
            val transport = Transport()
            val repository = AccountRepository(manager, transport)
            repository.login("example", "dummy-password")
            transport.calls.clear()
            transport.expired = true
            try { repository.personalList(feed); fail(feed.name) } catch (_: SessionExpiredException) { }
            assertEquals(listOf(feed.url, PersonalFeed.RESUME.url), transport.calls)
            assertNull(repository.session.value.user)
            assertTrue(repository.session.value.expired)
            assertFalse(manager.hasSession())
        }
    }

    @Test fun history_next_page_is_authenticated_but_untrusted_pagination_never_reaches_transport() = runBlocking {
        val transport = Transport()
        val repository = AccountRepository(SessionManager(MemorySessionStore()), transport)
        repository.login("example", "dummy-password")
        transport.calls.clear()
        val result = repository.personalList(PersonalFeed.HISTORY, "https://seasonvar.ru/?mod=history&page=2")
        assertEquals("https://seasonvar.ru/?mod=history&page=3", result.nextPage)
        try { repository.personalList(PersonalFeed.HISTORY, "https://foreign.example.test/?mod=history&page=3"); fail() }
        catch (_: ru.seasonvar.tv.data.MarkupChangedException) { }
        assertEquals(listOf("https://seasonvar.ru/?mod=history&page=2"), transport.calls)
    }

    @Test fun progress_snapshot_requires_verified_authentication_and_contains_server_marks() = runBlocking {
        val transport = Transport().apply { page = javaClass.getResource("/account-resume-current.html")!!.readText() }
        val repository = AccountRepository(SessionManager(MemorySessionStore()), transport)
        assertNull(repository.progressSnapshot()); assertTrue(transport.calls.isEmpty())
        repository.login("example", "dummy-password")
        val snapshot = repository.progressSnapshot()!!
        assertEquals(setOf("456", "999"), snapshot.completedSeasonIds)
        transport.expired = true
        try { repository.progressSnapshot(); fail() } catch (_: SessionExpiredException) { }
        assertNull(repository.session.value.user)
    }

    @Test fun storage_read_failure_preserves_the_session_and_retry_restores_without_login() = runBlocking {
        val saved = listOf(Cookie.Builder().name("svid1").value("dummy-session").hostOnlyDomain("seasonvar.ru").secure().build())
        var unreadable = true
        var cleared = 0
        var written = 0
        val store = object : SessionStore {
            override fun read(): List<Cookie> { if (unreadable) throw IOException("Temporary read failure"); return saved }
            override fun save(cookies: List<Cookie>) { written++ }
            override fun clear() { cleared++ }
        }
        val transport = Transport()
        val repository = AccountRepository(SessionManager(store), transport)
        try { repository.restore(); fail() } catch (_: SessionStorageException) { }
        assertNull(repository.session.value.user); assertFalse(repository.session.value.expired)
        assertTrue(transport.calls.isEmpty()); assertEquals(0, cleared); assertEquals(0, written)
        unreadable = false
        repository.restore()
        assertEquals("12", repository.session.value.user!!.id)
        assertEquals(listOf("https://seasonvar.ru/resume"), transport.calls)
        assertEquals(0, cleared); assertEquals(0, written)
    }

}
