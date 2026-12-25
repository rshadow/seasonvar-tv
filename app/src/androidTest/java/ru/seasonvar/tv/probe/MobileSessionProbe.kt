package ru.seasonvar.tv.probe

import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableSharedFlow
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import ru.seasonvar.core.R
import ru.seasonvar.mobile.*
import ru.seasonvar.tv.app.SeasonvarServices
import ru.seasonvar.tv.data.account.*
import ru.seasonvar.tv.data.cache.CacheScope
import ru.seasonvar.tv.data.cache.HtmlResponseCache
import ru.seasonvar.tv.ui.account.AccountViewModel
import ru.seasonvar.tv.ui.filters.ListFilterPreferences
import java.net.SocketTimeoutException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

internal object MobileSessionProbe {
    fun run(ui: UiScreensProbeSession, app: SeasonvarServices) {
        ui.stage("mobile_session_startup")
        val directory = Files.createTempDirectory(ui.targetContext.cacheDir.toPath(), "mobile-account-").toFile()
        val models = ViewModelStore()
        try {
            val page = MobilePage.Personal(PersonalFeed.RESUME)
            val rows = (1..30).joinToString("") { """<a href="/serial-${100 + it}-test.html">Тестовый сериал $it</a>""" }
            val html = """<div class="headblock-menu"><a href="/profile/12">Тестовый пользователь</a></div>
                <div class="pgs-marks"><div class="pgs-marks-bn">$rows</div></div>"""
            val disk = HtmlResponseCache(directory, { CacheScope(true, 1, "12") })
            disk.selectPrivateOwner("12")
            disk.save(HtmlResponseCache.requestKey("personal-", "GET", page.feed.url), html, disk.capture())
            val saved = object : SessionStore {
                override fun read() = listOf(Cookie.Builder().name("svid1").value("fixture").domain("seasonvar.ru").secure().build())
                override fun readSession() = StoredSession(read(), "12")
                override fun save(cookies: List<Cookie>) = Unit
                override fun clear() = error("No sign-out expected")
            }
            val network = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
            val online = AtomicBoolean()
            val requests = AtomicInteger()
            val sessions = SessionManager(saved)
            val syntheticAccount = AccountRepository(sessions, object : AccountTransport {
                override suspend fun get(url: String, jar: SessionCookies): String {
                    requests.incrementAndGet()
                    check(url == page.feed.url)
                    if (!online.get()) throw SocketTimeoutException()
                    return html
                }
                override suspend fun login(login: String, password: String, jar: SessionCookies) = error("Unexpected login")
                override suspend fun saveMark(mark: PlaybackMark, jar: SessionCookies) = error("No marks allowed")
            }, disk)
            val services = object : SeasonvarServices by app {
                override val account = syntheticAccount
                override val listFilterPreferences = ListFilterPreferences()
            }
            lateinit var account: AccountViewModel
            lateinit var browse: MobileBrowseModel
            ui.main {
                account = AccountViewModel(syntheticAccount, retrySignals = network).also { models.put("account", it) }
                browse = MobileBrowseModel(services).also { models.put("browse", it) }
            }
            fun present(label: String) = ui.find(ui.uiAutomation.rootInActiveWindow, label) != null
            ui.render {
                val owner = syntheticAccount.personalCacheOwner.collectAsStateWithLifecycle().value
                val state = account.state.collectAsStateWithLifecycle().value.withCurrentOwner(owner)
                val access = MobileAccountAccess(syntheticAccount.session.collectAsStateWithLifecycle().value, state)
                MobileTheme(services) {
                    Surface(Modifier.fillMaxSize()) {
                        if (browse.page == null || !access.canBrowse) {
                            MobilePersonal(listOf(page), access, state.busy, account::restore, browse::openPage)
                        } else key(access.owner) {
                            MobileFeed(browse, page, images = true, onMarks = null, cachedOwner = access.cachedOwner)
                        }
                    }
                }
            }
            ui.waitFor { present(ui.text(R.string.account_recovering)) && ui.control(page.title) != null }
            ui.capture("mobile-session-personal")
            ui.stage("mobile_session_cache")
            tap(ui, page.title)
            ui.waitFor { present("Тестовый сериал") }
            check(ui.control("Тестовый сериал") == null)
            check(!present("Фильтры") && !present(ui.text(R.string.series_actions_menu)))
            check(requests.get() == 1)
            ui.capture("mobile-session-cache")
            ui.stage("mobile_session_scroll")
            val beforeScroll = lastVisibleRow(ui)
            val area = Rect().also { ui.uiAutomation.rootInActiveWindow.getBoundsInScreen(it) }
            repeat(5) { scroll(ui, area) }
            ui.settle()
            val afterScroll = lastVisibleRow(ui)
            check(afterScroll > beforeScroll)
            ui.stage("mobile_session_keyboard")
            // Wait between focus moves so LazyColumn can compose the next row on slower devices.
            for (step in 1..20) {
                ui.sendKeyDownUpSync(KeyEvent.KEYCODE_TAB)
                Thread.sleep(150)
                if (step % 4 == 0) {
                    ui.settle()
                    if (lastVisibleRow(ui) > afterScroll) break
                }
            }
            check(lastVisibleRow(ui) > afterScroll)
            check(requests.get() == 1 && browse.details.state.value.entry == null)

            ui.stage("mobile_session_owner")
            sessions.current().saveFromResponse(page.feed.url.toHttpUrl(), listOf(
                Cookie.Builder().name("svid1").value("replacement").domain("seasonvar.ru").secure().build()))
            ui.waitFor { !present("Тестовый сериал") && !present(page.title) && present(ui.text(R.string.account_recovering)) }

            ui.stage("mobile_session_retry")
            ui.render {
                val state = account.state.collectAsStateWithLifecycle().value
                val session = syntheticAccount.session.collectAsStateWithLifecycle().value
                MobileTheme(services) { Surface(Modifier.fillMaxSize()) { MobileAccount(session, state, account) } }
            }
            ui.waitFor { ui.control(ui.text(R.string.account_check)) != null }
            check(!present(ui.text(R.string.account_login_hint)) && ui.control(ui.text(R.string.account_sign_out)) != null)
            ui.capture("mobile-session-retry")
            ui.click(ui.text(R.string.account_check))
            ui.waitFor { requests.get() == 2 && account.state.value.recovering && network.subscriptionCount.value > 0 }
            ui.stage("mobile_session_online")
            online.set(true)
            check(network.tryEmit(Unit))
            ui.waitFor { present("Тестовый пользователь") }
            check(requests.get() == 3 && !present(ui.text(R.string.account_recovering)))
            ui.capture("mobile-session-restored")
            ui.result.putBoolean("session_recovery_verified", true)
        } finally {
            ui.main { models.clear() }
            directory.deleteRecursively()
        }
    }

    private fun lastVisibleRow(ui: UiScreensProbeSession): Int {
        val root = ui.uiAutomation.rootInActiveWindow
        return (1..30).last { index ->
            ui.find(root, "Тестовый сериал $index", exact = true)?.isVisibleToUser == true
        }
    }

    private fun tap(ui: UiScreensProbeSession, title: String) {
        val bounds = Rect().also { checkNotNull(ui.control(title)).getBoundsInScreen(it) }
        val now = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(now, SystemClock.uptimeMillis(), action, bounds.exactCenterX(), bounds.exactCenterY(), 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { check(ui.uiAutomation.injectInputEvent(event, true)) } finally { event.recycle() }
        }
        ui.settle()
    }

    private fun scroll(ui: UiScreensProbeSession, area: Rect) {
        val time = SystemClock.uptimeMillis()
        val pointer = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE }
        val position = MotionEvent.PointerCoords().apply {
            x = area.exactCenterX()
            y = area.exactCenterY()
            setAxisValue(MotionEvent.AXIS_VSCROLL, -1f)
        }
        val event = MotionEvent.obtain(time, time, MotionEvent.ACTION_SCROLL, 1, arrayOf(pointer), arrayOf(position),
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
        try { check(ui.uiAutomation.injectInputEvent(event, true)) } finally { event.recycle() }
        Thread.sleep(60)
    }
}
