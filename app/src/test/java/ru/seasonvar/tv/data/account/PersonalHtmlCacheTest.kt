package ru.seasonvar.tv.data.account

import kotlinx.coroutines.*
import okhttp3.Cookie
import org.jsoup.Jsoup
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import ru.seasonvar.tv.data.*
import ru.seasonvar.tv.data.cache.*
import java.io.File
import java.io.IOException

class PersonalHtmlCacheTest {
    @get:Rule val folder = TemporaryFolder()
    private val page get() = javaClass.getResource("/account-resume-current.html")!!.readText() +
        javaClass.getResource("/account-filter-options.html")!!.readText()
    private inner class Fixture(val directory: File = folder.newFolder(), val store: MemorySessionStore = MemorySessionStore().apply {
        cookies = listOf(Cookie.Builder().name("svid1").value("dummy").domain("seasonvar.ru").secure().build())
    }) {
        val sessions: SessionManager
        val disk: HtmlResponseCache
        val cards: CardDataCache
        var calls = 0; var posts = 0; var offline = false; var expired = false
        var afterGet: suspend () -> Unit = {}
        var overridePage: String? = null
        val account: AccountRepository
        init {
            sessions = SessionManager(store) {
                val current = sessions.currentCacheScope()
                if (current?.private == true && current.owner != null) disk.selectPrivateOwner(current.owner)
                else if (current?.private == false) disk.clearPrivate()
                cards.clearPrivate()
            }
            disk = HtmlResponseCache(directory, sessions::cacheScope, sessions::currentCacheScope)
            cards = CardDataCache(disk)
            account = AccountRepository(sessions, object : AccountTransport {
                override suspend fun get(url: String, jar: SessionCookies): String {
                    calls++; if (offline) throw IOException()
                    val reply = if (expired) "<div class='headblock-menu'><a href='/?mod=login'>Вход</a></div>" else page
                    afterGet(); return overridePage ?: reply
                }
                override suspend fun filters(filters: PersonalListFilters, jar: SessionCookies): String {
                    posts++; return Jsoup.parse(page).select("[data-tabr]").outerHtml()
                }
                override suspend fun login(login: String, password: String, jar: SessionCookies) = ""
                override suspend fun saveMark(mark: PlaybackMark, jar: SessionCookies): String = error("No write")
            }, disk, cards)
        }
    }
    @Test fun personal_preview_reads_matching_disk_data_while_restore_is_still_blocked() = runBlocking {
        val warm = Fixture(); warm.account.restore()
        val filters = PersonalListFilters("17", "Япония")
        val expected = warm.account.filteredPersonalList(PersonalFeed.RESUME, filters).page
        val cold = Fixture(warm.directory, warm.store)
        val entered = CompletableDeferred<Unit>()
        val reply = CompletableDeferred<Unit>()
        cold.afterGet = { entered.complete(Unit); reply.await() }
        val restore = async { cold.account.restore() }
        try {
            withTimeout(5_000) { entered.await() }
            assertEquals("12", cold.account.startupOwner())
            assertEquals(expected, cold.account.cachedStartupPage("12", PersonalFeed.RESUME, filters))
            assertNull(cold.account.cachedStartupPage("34", PersonalFeed.RESUME, filters))
            assertNull(cold.account.cachedStartupPage("12", PersonalFeed.RESUME, filters.copy(genre = "18")))
            assertNull(cold.account.session.value.user)
            assertEquals(1, cold.calls)
            assertEquals(0, cold.posts)
        } finally { reply.complete(Unit) }
        restore.await()
        assertEquals("12", cold.account.session.value.user?.id)
    }

    @Test fun personal_preview_rejects_the_previous_accounts_disk_cache() = runBlocking {
        val warm = Fixture(); warm.account.restore()
        warm.store.owner = "34"
        val cold = Fixture(warm.directory, warm.store)
        assertEquals("34", cold.account.startupOwner())
        assertNull(cold.account.cachedStartupPage("34", PersonalFeed.RESUME, PersonalListFilters()))
        assertEquals(0, cold.calls)
    }
    @Test fun validated_resume_html_is_shared_by_personal_tabs_and_survives_a_new_cache_instance() = runBlocking {
        val f = Fixture(); f.account.restore(); f.account.personalList(PersonalFeed.RESUME)
        val count = f.calls
        for (feed in PersonalFeed.entries.filter { it != PersonalFeed.HISTORY }) {
            assertEquals(AccountParser.personalList(page, feed), f.account.cachedPersonalList(feed))
        }
        assertEquals(count, f.calls)
        assertEquals(1, File(f.directory, "private").listFiles()!!.count { it.name.startsWith("personal-") })
        val restarted = HtmlResponseCache(f.directory, f.sessions::cacheScope, f.sessions::currentCacheScope)
        restarted.selectPrivateOwner("12")
        assertTrue(File(f.directory, "private").listFiles()!!.any { it.name.startsWith("personal-") })
    }
    @Test fun filtered_snapshot_keeps_exact_conditions_and_does_not_replace_default_tabs() = runBlocking {
        val f = Fixture(); f.account.restore()
        val filters = PersonalListFilters("17", "Япония")
        val response = f.account.filteredPersonalList(PersonalFeed.WANT, filters)
        val count = f.calls; val posts = f.posts
        assertEquals(response, f.account.cachedFilteredPersonalList(PersonalFeed.WANT, filters))
        assertNull(f.account.cachedFilteredPersonalList(PersonalFeed.WANT, filters.copy(genre = "18")))
        assertNotNull(f.account.cachedPersonalList(PersonalFeed.WANT))
        assertEquals(count, f.calls); assertEquals(posts, f.posts)
    }
    @Test fun logout_removes_private_html_and_native_fields_but_keeps_public_html_and_common_description() = runBlocking {
        val f = Fixture(); f.account.restore(); f.account.personalList(PersonalFeed.RESUME)
        val entry = SeriesEntry("1", "https://seasonvar.ru/serial-1-Test.html", "Тест", 1, "", "",
            accountMark = AccountMark("5", "Смотрю"))
        f.cards.load(entry, f.disk.capture(), false, { CachedHtml(
            "<div class='pgs-sinfo' data-id-season='1' data-id-serial='2'><div class='pgs-sinfo-info'><p>Описание</p></div></div>", System.currentTimeMillis()) })
        File(f.directory, "today.html").writeText("public")
        assertNotNull(f.cards.details(entry, f.disk.capture()))
        f.account.logout()
        assertFalse(File(f.directory, "private").exists()); assertNotNull(f.cards.description("1"))
        assertNull(f.cards.details(entry.copy(accountMark = null), f.disk.capture()))
        assertEquals("public", File(f.directory, "today.html").readText())
        assertNull(f.account.cachedPersonalList(PersonalFeed.RESUME))
    }
    @Test fun expired_session_cannot_save_guest_or_empty_markup_as_a_personal_snapshot() = runBlocking {
        val f = Fixture(); f.account.restore(); f.account.personalList(PersonalFeed.RESUME); f.expired = true
        assertTrue(runCatching { f.account.personalList(PersonalFeed.RESUME) }.exceptionOrNull() is SessionExpiredException)
        assertFalse(File(f.directory, "private").exists()); assertTrue(f.account.session.value.expired)
    }
    @Test fun a_profile_without_complete_tabs_does_not_replace_the_last_usable_list() = runBlocking {
        val warm = Fixture()
        warm.account.restore()
        val previous = warm.account.personalList(PersonalFeed.WANT)
        val cold = Fixture(warm.directory, warm.store)
        for (incomplete in listOf(page.substringBefore("<div class=\"pgs-marks\">"), page.substringBefore("marks-want"))) {
            cold.overridePage = incomplete
            cold.account.restore()
            assertEquals("12", cold.account.session.value.user?.id)
            assertEquals(previous, cold.account.cachedPersonalList(PersonalFeed.WANT))
        }
    }

    @Test fun failed_guest_confirmation_keeps_the_owners_cached_personal_list_on_disk() = runBlocking {
        val warm = Fixture()
        warm.account.restore()
        val previous = warm.account.personalList(PersonalFeed.WANT)
        val cold = Fixture(warm.directory, warm.store)
        cold.expired = true
        cold.afterGet = { cold.offline = true }
        assertTrue(runCatching { cold.account.restore() }.exceptionOrNull() is IOException)
        assertEquals(2, cold.calls)
        assertEquals("12", cold.account.startupOwner())
        assertEquals(previous, cold.account.cachedStartupPage("12", PersonalFeed.WANT, PersonalListFilters()))
        assertNull(cold.account.cachedStartupPage("34", PersonalFeed.WANT, PersonalListFilters()))
    }
    @Test fun a_late_list_response_after_logout_cannot_recreate_deleted_private_files() = runBlocking {
        val f = Fixture(); f.account.restore()
        f.afterGet = { f.sessions.clear() }
        f.account.personalList(PersonalFeed.RESUME)
        assertFalse(File(f.directory, "private").exists())
        assertNull(f.disk.read(HtmlResponseCache.requestKey("personal-", "GET", PersonalFeed.RESUME.url), f.disk.capture()))
    }
}
