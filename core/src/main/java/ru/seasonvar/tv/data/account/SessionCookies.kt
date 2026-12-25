package ru.seasonvar.tv.data.account

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

class StoredSession(val cookies: List<Cookie>, val owner: String? = null, val unencrypted: Boolean = false)

internal enum class SessionPersistence { ENCRYPTED, UNENCRYPTED, MEMORY }

internal fun siteOrigin(url: HttpUrl) = url.scheme == "https" && url.host in setOf("seasonvar.ru", "www.seasonvar.ru") && url.port == 443

interface SessionStore {
    fun read(): List<Cookie>
    fun save(cookies: List<Cookie>)
    fun clear()
    fun readSession(): StoredSession = StoredSession(read())
    fun saveSession(session: StoredSession) = save(session.cookies)
    fun saveRestoredOwner(session: StoredSession) {}
}

class SessionCookies(initial: List<Cookie> = emptyList(), private val changed: (List<Cookie>) -> Unit = {}) : CookieJar {
    private val cookies = initial.filter { it.domain in setOf("seasonvar.ru", "www.seasonvar.ru") }.toMutableList()
    @Volatile internal var authRevision = 0L
        private set
    internal val readOnly = object : CookieJar {
        override fun loadForRequest(url: HttpUrl) = this@SessionCookies.loadForRequest(url)
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = Unit
    }

    fun snapshot(): List<Cookie> = synchronized(this) { cookies.toList() }
    fun scriptCookieNameIndex(url: HttpUrl, name: String): Int = loadForRequest(url)
        .filterNot { it.httpOnly }.joinToString("; ") { it.name + "=" + it.value }.indexOf(name)
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (!siteOrigin(url)) return
        changed(applyChanges(cookies))
    }

    @Synchronized internal fun applyChanges(changes: List<Cookie>): List<Cookie> {
        for (cookie in changes.filter { it.domain in setOf("seasonvar.ru", "www.seasonvar.ru") }) {
            val previous = cookies.firstOrNull { it.sameKey(cookie) }
            val next = cookie.takeIf { it.expiresAt > System.currentTimeMillis() }
            if (previous == next) continue
            if (cookie.name == "svid1" && previous?.value != next?.value) authRevision++
            cookies.removeAll { it.sameKey(cookie) }
            if (next != null) cookies += next
        }
        return cookies.toList()
    }
    override fun loadForRequest(url: HttpUrl): List<Cookie> = synchronized(this) {
        if (!siteOrigin(url)) emptyList() else cookies.filter { it.expiresAt > System.currentTimeMillis() && it.matches(url) }
    }
}

private fun Cookie.sameKey(other: Cookie) = name == other.name && domain == other.domain && path == other.path

// OkHttp receives Set-Cookie before it knows whether the response body can be read.
// Redirects see their own cookies, but no other request sees them until the final response succeeds.
internal class SessionExchange(private val initial: List<Cookie>) : CookieJar {
    private val staged = SessionCookies(initial)
    private val changes = mutableListOf<Cookie>()

    override fun loadForRequest(url: HttpUrl) = staged.loadForRequest(url)
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (!siteOrigin(url)) return
        staged.saveFromResponse(url, cookies)
        changes += cookies
    }

    fun accepts(html: String, owner: String?): Boolean {
        if (changes.isEmpty()) return false
        if (changes.any { it.name == "svid1" }) {
            val resume = PersonalFeed.RESUME.url.toHttpUrl()
            if (staged.loadForRequest(resume).none { it.name == "svid1" && it.value.isNotEmpty() }) return false
            val user = try { AccountParser.user(html) } catch (_: ru.seasonvar.tv.data.MarkupChangedException) { null }
            if (user == null || owner != null && user.id != owner) return false
        }
        return true
    }

    fun updates(current: List<Cookie>) = changes.filter { update ->
        initial.firstOrNull { it.sameKey(update) } == current.firstOrNull { it.sameKey(update) }
    }
}

class SessionManager(private val store: SessionStore, private val onChanged: () -> Unit = {}) {
    private val resume = PersonalFeed.RESUME.url.toHttpUrl()
    private var current: SessionCookies? = null
    private var privateSession = false
    private var persistence = SessionPersistence.ENCRYPTED
    private val savedOwner = MutableStateFlow<String?>(null)
    val personalCacheOwner = savedOwner.asStateFlow()
    private var ownerCookies = emptySet<Triple<String, String, String>>()
    private var generation = 0L
    @Volatile private var cacheScope: ru.seasonvar.tv.data.cache.CacheScope? = null
    private fun create(initial: List<Cookie> = emptyList()): SessionCookies {
        lateinit var jar: SessionCookies
        jar = SessionCookies(initial) { synchronized(this) {
            if (current === jar && privateSession) {
                val cookies = jar.snapshot()
                if (authCookies(cookies) != ownerCookies) bindOwner(cookies, null)
                persist(cookies)
            }
        } }
        return jar
    }

    private fun persist(cookies: List<Cookie>) {
        if (persistence != SessionPersistence.MEMORY) runCatching {
            store.saveSession(StoredSession(cookies, savedOwner.value, persistence == SessionPersistence.UNENCRYPTED))
        }
    }

    @Synchronized internal fun beginExchange(jar: SessionCookies): SessionExchange? =
        if (current === jar && privateSession) SessionExchange(jar.snapshot()) else null

    internal fun finishExchange(jar: SessionCookies, exchange: SessionExchange, html: String) {
        val owner = savedOwner.value
        if (!exchange.accepts(html, owner)) return
        synchronized(this) {
            if (current !== jar || !privateSession || owner != savedOwner.value) return
            val before = jar.snapshot()
            val changes = exchange.updates(before)
            if (changes.isEmpty()) return
            val after = jar.applyChanges(changes)
            if (before == after) return
            // The profile in this response verifies the submitted cookie, not its replacement.
            if (authCookies(after) != ownerCookies) bindOwner(after, null)
            persist(after)
        }
    }
    @Synchronized fun current(): SessionCookies {
        if (current == null) {
            val saved = try {
                store.readSession()
            } catch (error: CancellationException) {
                throw error
            } catch (error: SessionStorageException) {
                throw error
            } catch (error: Exception) {
                throw SessionStorageException(error)
            }
            privateSession = saved.cookies.isNotEmpty()
            persistence = if (saved.unencrypted) SessionPersistence.UNENCRYPTED else SessionPersistence.ENCRYPTED
            current = create(saved.cookies).also { bindOwner(it.snapshot(), saved.owner) }
            cacheScope = ru.seasonvar.tv.data.cache.CacheScope(privateSession, generation)
            if (!privateSession) onChanged()
        }
        return current!!
    }
    @Synchronized fun hasSession(): Boolean { current(); return privateSession }
    @Synchronized fun cacheToken(): Long? {
        try { current() } catch (_: SessionStorageException) { return null }
        return if (privateSession) null else generation
    }
    fun cacheScope(): ru.seasonvar.tv.data.cache.CacheScope? {
        try { current() } catch (_: SessionStorageException) { return null }
        return cacheScope
    }
    fun currentCacheScope(): ru.seasonvar.tv.data.cache.CacheScope? = cacheScope
    fun candidate() = create()
    private fun authCookies(cookies: List<Cookie>) = cookies.asSequence().filter {
        it.name == "svid1" && it.expiresAt > System.currentTimeMillis() && it.matches(resume)
    }.map { Triple(it.domain, it.path, it.value) }.toSet()
    private fun bindOwner(cookies: List<Cookie>, owner: String?) {
        ownerCookies = authCookies(cookies)
        savedOwner.value = owner?.takeIf { ownerCookies.isNotEmpty() && it.matches(Regex("[1-9][0-9]*")) }
    }
    @Synchronized internal fun startupOwner(): String? {
        val jar = current()
        return savedOwner.value?.takeIf { privateSession && authCookies(jar.snapshot()) == ownerCookies }
    }
    @Synchronized fun confirmAccount(owner: String, requestRevision: Long = current().authRevision) {
        val identity = owner.takeUnless { it == "session" }
        if (privateSession) {
            val cookies = current!!.snapshot()
            val previous = savedOwner.value
            if (current!!.authRevision == requestRevision) bindOwner(cookies, identity)
            if (persistence == SessionPersistence.UNENCRYPTED) {
                val migrated = runCatching { store.saveSession(StoredSession(cookies, savedOwner.value)) }.isSuccess
                if (migrated) persistence = SessionPersistence.ENCRYPTED
            } else if (persistence == SessionPersistence.ENCRYPTED && previous != savedOwner.value) {
                runCatching { store.saveRestoredOwner(StoredSession(cookies, savedOwner.value)) }
            }
        }
        if (privateSession && cacheScope?.owner != identity) {
            generation++
            cacheScope = ru.seasonvar.tv.data.cache.CacheScope(true, generation, identity)
            onChanged()
        }
    }
    @Synchronized internal fun commit(jar: SessionCookies, owner: String? = null, mode: SessionPersistence = SessionPersistence.ENCRYPTED) {
        val cookies = jar.snapshot()
        val verifiedOwner = owner?.takeIf { authCookies(cookies).isNotEmpty() && it.matches(Regex("[1-9][0-9]*")) }
        if (mode == SessionPersistence.MEMORY) store.clear()
        else store.saveSession(StoredSession(cookies, verifiedOwner, mode == SessionPersistence.UNENCRYPTED))
        bindOwner(cookies, verifiedOwner)
        current = jar
        privateSession = true
        persistence = mode
        generation++
        cacheScope = ru.seasonvar.tv.data.cache.CacheScope(true, generation, owner?.takeUnless { it == "session" })
        onChanged()
    }
    @Synchronized fun clear() {
        store.clear()
        current = create()
        savedOwner.value = null
        ownerCookies = emptySet()
        privateSession = false
        persistence = SessionPersistence.ENCRYPTED
        generation++
        cacheScope = ru.seasonvar.tv.data.cache.CacheScope(false, generation)
        onChanged()
    }
}
