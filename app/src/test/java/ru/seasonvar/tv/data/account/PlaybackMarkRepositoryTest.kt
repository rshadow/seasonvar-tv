package ru.seasonvar.tv.data.account

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import ru.seasonvar.tv.data.MarkupChangedException
import java.io.IOException

class PlaybackMarkRepositoryTest {
    private val page = "https://seasonvar.ru/serial-123-Test.html"
    private val point = PlaybackMark("123", page, "7", "298", 754)
    private val site = "https://seasonvar.ru/".toHttpUrl()
    private val guest = """<div class="headblock-menu"><a href="/?mod=login">Вход</a></div>"""
    private inner class Transport : AccountTransport {
        var saved: PlaybackMark? = null
        var status: Int? = null
        var response = """{"msg":"success","id":999}"""
        var persist = true
        var expired = false
        var guestSeasonOnly = false
        var expireAfterWrite = false
        var invalidPage = false
        var offline = false
        val calls = mutableListOf<String>()
        val writes = mutableListOf<PlaybackMark>()
        override suspend fun get(url: String, jar: SessionCookies): String {
            calls += "GET $url"
            if (offline) throw IOException()
            if (expired || jar.loadForRequest(site).isEmpty()) return guest
            if (url != page) return javaClass.getResource("/account-resume.html")!!.readText()
            if (guestSeasonOnly) return guest
            if (invalidPage) return "<html>changed markup</html>"
            val mark = saved
            val href = if (status != null) page + "#rewind=" + status + "_seriya" else mark?.let { page + "#rewind=" + it.episode + "_seriya_na_" +
                (it.positionSeconds / 60) + "_minute_" + (it.positionSeconds % 60) + "_sekunde" }.orEmpty()
            val json = JSONObject().put("href", href).put("trans", mark?.translationId ?: "0")
            return """<div class="headblock-menu"><a href="/profile/12">Профиль</a></div>""" +
                javaClass.getResource("/series-details.html")!!.readText().replace("2219", "123") + "<script>var mark=$json;</script>"
        }
        override suspend fun login(login: String, password: String, jar: SessionCookies): String {
            jar.saveFromResponse(site, listOf(Cookie.Builder().name("svid1").value("dummy-session")
                .hostOnlyDomain("seasonvar.ru").secure().build()))
            return ""
        }
        override suspend fun removeMark(mark: AccountListMark, jar: SessionCookies): String {
            calls += "POST remove"
            if (persist) { saved = null; status = null }
            if (expireAfterWrite) expired = true
            return response
        }
        override suspend fun saveStatus(change: AccountStatusChange, jar: SessionCookies): String {
            calls += "POST status"
            if (persist) { saved = change.watchingMark; status = change.status.code }
            if (expireAfterWrite) expired = true
            return response
        }
        override suspend fun saveMark(mark: PlaybackMark, jar: SessionCookies): String {
            calls += "POST mark"
            writes += mark
            if (persist) saved = mark
            if (expireAfterWrite) expired = true
            return response
        }
    }
    private suspend fun loggedIn(transport: Transport): AccountRepository {
        val repository = AccountRepository(SessionManager(MemorySessionStore()), transport)
        repository.login("example", "dummy-password")
        transport.calls.clear()
        return repository
    }

    @Test fun saving_publishes_after_success_without_an_additional_page_read() = runBlocking {
        val transport = Transport()
        val repository = loggedIn(transport)
        assertEquals(point, repository.savePlaybackMark(point))
        assertEquals(listOf("GET $page", "POST mark"), transport.calls)
        assertEquals(listOf(point), transport.writes)
    }

    @Test fun manual_completion_saves_zero_time_for_the_exact_episode_and_voice() = runBlocking {
        val transport = Transport().apply { saved = point }
        val repository = loggedIn(transport)
        val desired = point.copy(episode = "8", translationId = "0", positionSeconds = 0)
        repository.completeEpisode(desired, repository.session.value.version, confirmed = null)
        assertEquals(listOf("GET $page", "POST mark"), transport.calls)
        assertEquals(desired, transport.writes.single())
        assertEquals(1L, repository.marksRevision.value)
    }

    @Test fun rollback_requires_confirmation_of_the_current_server_mark() = runBlocking {
        val transport = Transport().apply { saved = point }
        val repository = loggedIn(transport)
        val version = repository.session.value.version
        val desired = point.copy(episode = "5", positionSeconds = 0)
        val first = runCatching { repository.completeEpisode(desired, version, confirmed = null) }
        assertEquals(PlaybackMarkSnapshot(mark = point), (first.exceptionOrNull() as EpisodeMarkConflict).current)
        assertTrue(transport.writes.isEmpty())
        val latest = point.copy(episode = "9")
        transport.saved = latest
        val changed = runCatching { repository.completeEpisode(desired, version, PlaybackMarkSnapshot(mark = point)) }
        assertEquals(PlaybackMarkSnapshot(mark = latest), (changed.exceptionOrNull() as EpisodeMarkConflict).current)
        assertTrue(transport.writes.isEmpty())
        repository.completeEpisode(desired, version, PlaybackMarkSnapshot(mark = latest))
        assertEquals(listOf(desired), transport.writes)
    }

    @Test fun manual_completion_requires_consent_to_replace_a_watched_season_status() = runBlocking {
        val transport = Transport().apply { status = -2 }
        val repository = loggedIn(transport)
        val desired = point.copy(positionSeconds = 0)
        val response = runCatching { repository.completeEpisode(desired, repository.session.value.version, confirmed = null) }
        assertEquals(PlaybackMarkSnapshot(status = -2), (response.exceptionOrNull() as EpisodeMarkConflict).current)
        assertTrue(transport.writes.isEmpty())
    }

    @Test fun success_response_is_authoritative_without_readback() = runBlocking {
        val transport = Transport().apply { persist = false }
        val repository = loggedIn(transport)
        assertEquals(point, repository.savePlaybackMark(point))
        assertEquals(1L, repository.marksRevision.value)
        assertEquals(listOf("GET $page", "POST mark"), transport.calls)
    }

    @Test fun rejected_response_does_not_report_success_even_if_the_page_changed() = runBlocking {
        val transport = Transport().apply { response = """{"success":true}""" }
        val repository = loggedIn(transport)
        try { repository.savePlaybackMark(point); fail() } catch (_: MarkSaveRejectedException) { }
        assertNotNull(repository.session.value.user)
    }
    @Test fun a_guest_season_page_blocks_the_write_but_a_confirmed_profile_keeps_the_session() = runBlocking {
        val transport = Transport()
        val repository = loggedIn(transport)
        val current = repository.session.value
        transport.guestSeasonOnly = true
        assertTrue(runCatching { repository.savePlaybackMark(point) }.exceptionOrNull() is MarkupChangedException)
        assertEquals(listOf("GET $page", "GET ${PersonalFeed.RESUME.url}"), transport.calls)
        assertTrue(transport.writes.isEmpty())
        assertEquals(current, repository.session.value)
    }

    @Test fun confirmation_after_a_rejected_write_never_replays_the_post() = runBlocking {
        val transport = Transport().apply { expireAfterWrite = true; response = """{"msg":"error"}""" }
        val repository = loggedIn(transport)
        assertTrue(runCatching { repository.savePlaybackMark(point) }.exceptionOrNull() is SessionExpiredException)
        assertEquals(listOf("GET $page", "POST mark", "GET $page", "GET ${PersonalFeed.RESUME.url}"), transport.calls)
        assertEquals(listOf(point), transport.writes)
        assertTrue(repository.session.value.expired)
    }

    @Test fun guest_and_stale_account_actions_never_reach_the_write_transport() = runBlocking {
        val transport = Transport()
        val guestRepository = AccountRepository(SessionManager(MemorySessionStore()), transport)
        try { guestRepository.savePlaybackMark(point); fail() } catch (_: SessionExpiredException) { }
        val repository = loggedIn(transport)
        val version = repository.session.value.version
        repository.logout()
        repository.login("other", "dummy-password")
        transport.calls.clear()
        try { repository.savePlaybackMark(point, version); fail() } catch (_: CancellationException) { }
        assertTrue(transport.writes.isEmpty())
        assertTrue(transport.calls.isEmpty())
    }

    @Test fun expiry_after_success_is_detected_on_the_next_authenticated_read() = runBlocking {
        val transport = Transport().apply { expireAfterWrite = true }
        val repository = loggedIn(transport)
        assertEquals(point, repository.savePlaybackMark(point))
        assertEquals(1L, repository.marksRevision.value)
        try { repository.listStatus(AccountListMark("123", page)); fail() } catch (_: SessionExpiredException) { }
        assertNull(repository.session.value.user)
        assertTrue(repository.session.value.expired)
    }

    @Test fun automatic_updates_do_not_downgrade_later_episodes_or_completed_marks() = runBlocking {
        for (existing in listOf(point.copy(episode = "8"), point.copy(positionSeconds = 0), point)) {
            val transport = Transport().apply { saved = existing }
            val repository = loggedIn(transport)
            assertNull(repository.savePlaybackMark(point, automatic = true))
            assertTrue(transport.writes.isEmpty())
            assertEquals(listOf("GET $page"), transport.calls)
        }
        for (status in listOf(-2, -3)) {
            val transport = Transport().apply { this.status = status }
            val repository = loggedIn(transport)
            assertNull(repository.savePlaybackMark(point, automatic = true))
            assertTrue(transport.writes.isEmpty())
        }
    }

    @Test fun automatic_completion_replaces_timed_point_and_notifies_after_success() = runBlocking {
        val transport = Transport().apply { saved = point }
        val repository = loggedIn(transport)
        assertEquals(0L, repository.marksRevision.value)
        assertEquals(point.copy(positionSeconds = 0), repository.savePlaybackMark(point.copy(positionSeconds = 0), automatic = true))
        assertEquals(1L, repository.marksRevision.value)
    }

    @Test fun invalid_page_or_network_failure_prevents_writes_and_preserves_existing_session() = runBlocking {
        for (offline in listOf(false, true)) {
            val transport = Transport()
            val repository = loggedIn(transport)
            transport.invalidPage = !offline
            transport.offline = offline
            try { repository.savePlaybackMark(point); fail() }
            catch (error: Exception) { assertTrue(error is MarkupChangedException || error is IOException) }
            assertTrue(transport.writes.isEmpty())
            assertNotNull(repository.session.value.user)
        }
    }

    @Test fun removing_a_mark_requires_post_success_without_readback() = runBlocking {
        val transport = Transport().apply { saved = point }
        val repository = loggedIn(transport)
        repository.removeListMark(AccountListMark("123", page), repository.session.value.version)
        assertEquals(listOf("GET $page", "POST remove"), transport.calls)
        assertNull(transport.saved)
        assertEquals(1L, repository.marksRevision.value)
    }

    @Test fun removing_an_absent_mark_is_idempotent_and_sends_no_post() = runBlocking {
        val transport = Transport()
        val repository = loggedIn(transport)
        repository.removeListMark(AccountListMark("123", page), repository.session.value.version)
        assertEquals(listOf("GET $page"), transport.calls)
    }

    @Test fun removing_wishlist_watched_and_blacklist_marks_is_supported() = runBlocking {
        for (status in listOf(-1, -2, -3)) {
            val transport = Transport().apply { this.status = status }
            val repository = loggedIn(transport)
            repository.removeListMark(AccountListMark("123", page), repository.session.value.version)
            assertNull(transport.status)
            assertTrue(transport.calls.contains("POST remove"))
        }
    }

    @Test fun deletion_uses_the_success_response_and_rejects_errors() = runBlocking {
        for (accepted in listOf(false, true)) {
            val transport = Transport().apply {
                saved = point; persist = false
                if (!accepted) response = "{\"msg\":\"error\"}"
            }
            val repository = loggedIn(transport)
            if (accepted) repository.removeListMark(AccountListMark("123", page), repository.session.value.version)
            else try { repository.removeListMark(AccountListMark("123", page), repository.session.value.version); fail() }
                catch (_: MarkSaveRejectedException) { }
            assertEquals(if (accepted) 1L else 0L, repository.marksRevision.value)
        }
    }

    @Test fun deletion_rejects_stale_owner_and_expired_authorization_before_write() = runBlocking {
        val transport = Transport().apply { saved = point }
        val repository = loggedIn(transport)
        val owner = repository.session.value.version
        repository.logout(); repository.login("other", "dummy-password")
        transport.calls.clear()
        try { repository.removeListMark(AccountListMark("123", page), owner); fail() } catch (_: CancellationException) { }
        assertTrue(transport.calls.isEmpty())
        transport.expired = true
        try { repository.removeListMark(AccountListMark("123", page), repository.session.value.version); fail() }
        catch (_: SessionExpiredException) { }
        assertTrue(repository.session.value.expired)
    }

    @Test fun deletion_form_contains_only_the_validated_season_identifier() {
        val request = ru.seasonvar.tv.data.SiteClient.removeMarkRequest(AccountListMark("123", page))
        val body = request.body as okhttp3.FormBody
        assertEquals("POST", request.method)
        assertEquals("https://seasonvar.ru/jsonMark.php", request.url.toString())
        assertEquals(page, request.header("Referer"))
        assertEquals(1, body.size)
        assertEquals("delId", body.name(0))
        assertEquals("123", body.value(0))
        for (url in listOf("https://foreign.test/serial-123-test.html", page.replace("123", "124"))) {
            try { AccountListMark("123", url); fail() } catch (_: IllegalArgumentException) { }
        }
    }
    private val entry get() = ru.seasonvar.tv.data.SeriesEntry("123", page, "Тест", 1, "", "")
    @Test fun each_status_publishes_after_success_and_same_status_is_idempotent() = runBlocking {
        val transport = Transport(); val repository = loggedIn(transport)
        for (status in AccountListStatus.entries) {
            transport.calls.clear()
            val saved = repository.setListStatus(entry, status, repository.session.value.version)
            assertEquals(status, AccountListStatus.from(saved))
            assertEquals(listOf("GET $page", "POST status"), transport.calls)
            transport.calls.clear(); repository.setListStatus(entry, status, repository.session.value.version)
            assertEquals(listOf("GET $page"), transport.calls)
        }
        assertEquals(4, repository.marksRevision.value.toInt())
    }
    @Test fun watching_keeps_an_existing_episode_translation_and_time() = runBlocking {
        val transport = Transport().apply { saved = point }; val repository = loggedIn(transport)
        val result = repository.setListStatus(entry, AccountListStatus.WATCHING, repository.session.value.version)
        assertEquals(point, result.mark); assertEquals(listOf("GET $page"), transport.calls)
    }
    @Test fun watching_a_new_entry_uses_known_selection_and_standard_fallback() = runBlocking {
        val transport = Transport().apply { status = -1 }; val repository = loggedIn(transport)
        val selected = entry.copy(initialSelection = ru.seasonvar.tv.data.EntrySelection(episodeLabel = "3", translationId = "1"))
        val result = repository.setListStatus(selected, AccountListStatus.WATCHING, repository.session.value.version)
        assertEquals("3", result.mark!!.episode); assertEquals("1", result.mark.translationId)
        transport.status = -1; transport.saved = null
        val fallback = repository.setListStatus(entry.copy(initialSelection = selected.initialSelection.copy(translationId = "999")),
            AccountListStatus.WATCHING, repository.session.value.version)
        assertEquals("0", fallback.mark!!.translationId); assertEquals("3", fallback.mark.episode)
    }
    @Test fun status_write_uses_success_response_and_requires_a_matching_owner() = runBlocking {
        val transport = Transport().apply { persist = false }; val repository = loggedIn(transport)
        val result = repository.setListStatus(entry, AccountListStatus.WATCHED, repository.session.value.version)
        assertEquals(AccountListStatus.WATCHED, AccountListStatus.from(result))
        assertEquals(1L, repository.marksRevision.value)
        transport.calls.clear()
        try { repository.setListStatus(entry, AccountListStatus.WATCHED, repository.session.value.version + 1); fail() }
        catch (_: CancellationException) { }
        assertTrue(transport.calls.isEmpty())
    }
    @Test fun expired_status_write_cannot_claim_success_or_change_revision() = runBlocking {
        val transport = Transport(); val repository = loggedIn(transport); transport.expired = true
        try { repository.setListStatus(entry, AccountListStatus.WATCHED, repository.session.value.version); fail() }
        catch (_: SessionExpiredException) { }
        assertTrue(repository.session.value.expired); assertEquals(0L, repository.marksRevision.value)
    }

}
