package ru.seasonvar.tv.ui.account

import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.*
import okhttp3.Cookie
import org.junit.Assert.*
import org.junit.Test
import ru.seasonvar.tv.data.SiteHttpException
import ru.seasonvar.tv.data.account.*
import java.net.SocketTimeoutException

@OptIn(ExperimentalCoroutinesApi::class)
class AccountRecoveryTest {
    private val saved = MemorySessionStore().apply {
        saveSession(StoredSession(listOf(Cookie.Builder().name("svid1").value("fixture")
            .hostOnlyDomain("seasonvar.ru").secure().build()), "12"))
    }
    private val authenticated = javaClass.getResource("/account-resume.html")!!.readText()
    private var response: suspend () -> String = { throw SocketTimeoutException() }
    private var attempts = 0
    private val online = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    private val transport = object : AccountTransport {
        override suspend fun get(url: String, jar: SessionCookies): String {
            if (url.endsWith("mod=logout")) return ""
            check(url == PersonalFeed.RESUME.url)
            attempts++
            return response()
        }
        override suspend fun login(login: String, password: String, jar: SessionCookies) = error("No login expected")
        override suspend fun saveMark(mark: PlaybackMark, jar: SessionCookies) = error("No marks expected")
    }

    private fun exercise(action: suspend TestScope.(AccountViewModel, AccountRepository) -> Unit) = runTest {
        val main = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(main)
        val models = ViewModelStore()
        try {
            val repo = AccountRepository(SessionManager(saved), transport, dispatcher = main, cpuDispatcher = main)
            val model = AccountViewModel(repo, retrySignals = online)
            models.put("account", model)
            assertTrue(model.state.value.checkingSavedSession)
            runCurrent()
            action(model, repo)
        } finally {
            models.clear()
            Dispatchers.resetMain()
        }
    }

    @Test fun cold_start_only_retries_while_visible_and_recovers_without_credentials() = exercise { model, repo ->
        assertNull(repo.session.value.user)
        assertEquals(AccountFailure.NETWORK, model.state.value.failure)
        assertTrue(model.state.value.recovering)
        assertEquals("12", model.state.value.cachedOwner)
        assertTrue(model.state.value.canCheckSession)
        assertEquals(0, online.subscriptionCount.value)
        val observer = backgroundScope.launch { model.state.collect() }
        runCurrent()
        assertEquals(1, online.subscriptionCount.value)
        response = { throw SiteHttpException(503) }
        online.emit(Unit)
        runCurrent()
        assertEquals(AccountFailure.HTTP, model.state.value.failure)
        assertEquals("12", model.state.value.cachedOwner)
        observer.cancel()
        runCurrent()
        assertEquals(0, online.subscriptionCount.value)
        online.emit(Unit)
        runCurrent()
        assertEquals(2, attempts)
        backgroundScope.launch { model.state.collect() }
        runCurrent()
        response = { authenticated }
        online.emit(Unit)
        runCurrent()
        assertEquals("12", repo.session.value.user?.id)
        assertEquals(AccountUiState(busy = false), model.state.value)
        assertEquals(0, online.subscriptionCount.value)
        assertEquals(3, attempts)
    }

    @Test fun manual_logout_stops_inflight_recovery_and_drops_the_preview() = exercise { model, repo ->
        backgroundScope.launch { model.state.collect() }
        runCurrent()
        response = { awaitCancellation() }
        online.emit(Unit)
        runCurrent()
        assertEquals(2, attempts)
        model.logout()
        assertNull(model.state.value.cachedOwner)
        runCurrent()
        assertTrue(saved.cookies.isEmpty())
        assertNull(repo.session.value.user)
        assertFalse(model.state.value.recovering)
        assertEquals(0, online.subscriptionCount.value)
        online.emit(Unit)
        runCurrent()
        assertEquals(2, attempts)
    }

    @Test fun manual_check_keeps_preview_until_confirmed_expiry() = exercise { model, repo ->
        response = { """<div class="headblock-menu"><a href="/?mod=login">Вход</a></div>""" }
        model.restore()
        assertTrue(model.state.value.recovering)
        assertEquals("12", model.state.value.cachedOwner)
        runCurrent()
        assertEquals(3, attempts)
        assertTrue(repo.session.value.expired)
        assertEquals(AccountFailure.EXPIRED, model.state.value.failure)
        assertFalse(model.state.value.recovering)
        assertTrue(saved.cookies.isEmpty())
    }

    @Test fun anonymous_start_does_not_initiate_recovery() {
        saved.clear()
        exercise { model, _ ->
            assertEquals(0, attempts)
            assertEquals(AccountUiState(busy = false), model.state.value)
        }
    }

    @Test fun timer_backs_off_even_when_android_reports_no_network_changes() = runTest {
        val times = mutableListOf<Long>()
        recoverySignals(null).take(7).collect { times += currentTime }
        assertEquals(listOf(5000L, 15000L, 35000L, 75000L, 155000L, 275000L, 395000L), times)
    }
}
