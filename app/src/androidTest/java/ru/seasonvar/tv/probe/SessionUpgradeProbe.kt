package ru.seasonvar.tv.probe

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.ContextWrapper
import android.os.Bundle
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import ru.seasonvar.tv.data.account.*
import ru.seasonvar.tv.ui.account.AccountViewModel
import java.net.SocketTimeoutException

/** Separate preferences and Keystore alias, including when the emulator already has a login. */
internal object SessionUpgradeProbe {
    private const val fixture = "session-upgrade-fixture"

    fun run(probe: Instrumentation, prepare: Boolean) {
        val context = object : ContextWrapper(probe.targetContext) {
            override fun getSharedPreferences(name: String, mode: Int) =
                baseContext.getSharedPreferences(fixture, Context.MODE_PRIVATE)
        }
        val result = Bundle()
        try {
            val store = DeviceSessionStore(context, alias = fixture)
            if (prepare) {
                val cookie = Cookie.Builder().name("svid1").value("fixture").secure().hostOnlyDomain("seasonvar.ru").build()
                store.saveSession(StoredSession(listOf(cookie), "12"))
                check(store.readSession().owner == "12")
            } else {
                verify(context, store)
                store.clear()
            }
            result.putBoolean("session_probe_success", true)
            probe.finish(Activity.RESULT_OK, result)
        } catch (error: Exception) {
            result.putString("failure_type", error.javaClass.simpleName)
            probe.finish(Activity.RESULT_CANCELED, result)
        }
    }

    private fun verify(context: Context, store: SessionStore) = runBlocking {
        val models = ViewModelStore()
        val transport = object : AccountTransport {
            var requests = 0
            override suspend fun get(url: String, jar: SessionCookies): String {
                check(url == PersonalFeed.RESUME.url)
                check(jar.loadForRequest(url.toHttpUrl()).single().value == "fixture")
                if (++requests == 1) throw SocketTimeoutException()
                return """<div class="headblock-menu"><a href="/profile/12">Тест</a></div>"""
            }
            override suspend fun login(login: String, password: String, jar: SessionCookies) = error("No login expected")
            override suspend fun saveMark(mark: PlaybackMark, jar: SessionCookies) = error("No writes expected")
        }
        try {
            val account = AccountRepository(SessionManager(store), transport)
            check(account.startupOwner() == "12")
            val model = withContext(Dispatchers.Main) {
                AccountViewModel(account, context.applicationContext).also { models.put("account", it) }
            }
            withTimeout(20_000) {
                check(model.state.first { !it.busy }.recovering)
                model.state.first { !it.busy && !it.recovering }
            }
            check(transport.requests == 2 && account.session.value.user?.id == "12")
        } finally {
            withContext(Dispatchers.Main) { models.clear() }
        }
    }
}
