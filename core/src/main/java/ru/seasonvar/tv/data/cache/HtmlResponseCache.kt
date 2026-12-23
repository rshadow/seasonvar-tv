package ru.seasonvar.tv.data.cache

import java.io.File
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

data class CacheScope(val private: Boolean, val generation: Long, val owner: String? = null)
data class CacheLease(val scope: CacheScope?, val revision: Long, val seriesRevision: Long = 0)
data class CachedHtml(val html: String, val savedAt: Long, val fromDisk: Boolean = false)

class HtmlResponseCache(
    private val directory: File,
    private val scope: () -> CacheScope? = { CacheScope(false, 0) },
    private val currentScope: () -> CacheScope? = scope,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val monitor = Any()
    private var revision = 0L
    private var seriesRevision = 0L
    private val clearedSeasons = java.util.concurrent.ConcurrentHashMap<String, Long>()

    internal fun isSeasonCurrent(id: String, lease: CacheLease): Boolean =
        isCurrent(lease) && lease.seriesRevision >= (clearedSeasons[id] ?: 0L)

    // Clearing another show must not prevent sharing a request for this season.
    internal fun forSeason(id: String, lease: CacheLease): CacheLease =
        lease.copy(seriesRevision = minOf(lease.seriesRevision, clearedSeasons[id] ?: 0L))

    private fun seasonId(name: String): String? = when {
        name.startsWith("series-") && name.endsWith(".html") -> name.removePrefix("series-").removeSuffix(".html")
        name.startsWith("reviews-more-") -> name.removePrefix("reviews-more-").substringBefore('-')
        else -> null
    }

    private fun canUse(name: String, lease: CacheLease): Boolean {
        if (lease.revision != revision) return false
        val id = seasonId(name) ?: return isCurrent(lease)
        return isSeasonCurrent(id, lease)
    }

    // Include expired files when looking up image URLs. Never open another account's HTML.
    internal fun seasonPages(id: String, lease: CacheLease): List<String> = synchronized(monitor) {
        if (!isCurrent(lease)) return@synchronized emptyList()
        val name = "series-$id.html"
        val public = File(directory, name)
        listOfNotNull(public, file(name, lease)).distinct().mapNotNull { page ->
            if (page.isFile) runCatching { page.readText() }.getOrNull() else null
        }
    }

    internal fun clearSeries(ids: Set<String>, lease: CacheLease, keepFresh: String?, savedAt: Long?) = synchronized(monitor) {
        if (!isCurrent(lease)) throw kotlinx.coroutines.CancellationException("Account changed")
        val keep = keepFresh?.let { file("series-$it.html", lease) }?.takeIf { it.lastModified() == savedAt }
        seriesRevision++
        for (id in ids) clearedSeasons[id] = seriesRevision
        val private = file("series.html", lease)?.parentFile?.takeIf { lease.scope?.private == true }
        for (parent in listOfNotNull(directory, private)) {
            for (file in parent.listFiles().orEmpty()) {
                if (file == keep) continue
                val id = seasonId(file.name) ?: continue
                if (id in ids && file.isFile && !file.delete() && file.exists()) {
                    throw java.io.IOException("Cannot remove cached season")
                }
            }
        }
    }

    fun capture(): CacheLease {
        val captured = scope()
        return synchronized(monitor) { CacheLease(captured, revision, seriesRevision) }
    }

    fun isCurrent(lease: CacheLease): Boolean = currentScope() == lease.scope

    fun read(name: String, lease: CacheLease, lifetime: Long = DAY,
        fresh: ((Long) -> Boolean)? = null): CachedHtml? = readCached(name, lease, lifetime, fresh)

    internal fun readForStartup(name: String, lease: CacheLease, owner: String): CachedHtml? {
        val scope = lease.scope ?: return null
        if (!scope.private || scope.owner != null && scope.owner != owner) return null
        return readCached(name, lease, DAY, null, owner)
    }

    private fun readCached(name: String, lease: CacheLease, lifetime: Long, fresh: ((Long) -> Boolean)?,
        startupOwner: String? = null): CachedHtml? = synchronized(monitor) {
        val file = file(name, lease, startupOwner) ?: return@synchronized null
        if (!canUse(name, lease) || !file.isFile) return@synchronized null
        val timestamp = file.lastModified()
        if (!(fresh?.invoke(timestamp) ?: (now() - timestamp in 0 until lifetime))) return@synchronized null
        runCatching { CachedHtml(file.readText(), timestamp, fromDisk = true) }.getOrNull()
            ?.takeIf { canUse(name, lease) }
    }

    fun save(name: String, html: String, lease: CacheLease, savedAt: Long = now()) = synchronized(monitor) {
        val destination = file(name, lease) ?: return@synchronized
        if (!canUse(name, lease)) return@synchronized
        runCatching {
            check(destination.parentFile!!.isDirectory || destination.parentFile!!.mkdirs())
            val temporary = File.createTempFile("response-", ".html", destination.parentFile)
            try {
                temporary.writeText(html)
                if (canUse(name, lease)) {
                    check(temporary.renameTo(destination))
                    destination.setLastModified(savedAt)
                }
            } finally { temporary.delete() }
        }
        Unit
    }

    fun openReader(name: String, lease: CacheLease, lifetime: Long = DAY): java.io.Reader? = synchronized(monitor) {
        val file = file(name, lease) ?: return@synchronized null
        if (!canUse(name, lease) || !file.isFile ||
            now() - file.lastModified() !in 0 until lifetime) return@synchronized null
        runCatching { file.reader(Charsets.UTF_8) }.getOrNull()
    }

    fun invalidate(prefix: String, lease: CacheLease = capture()) = synchronized(monitor) {
        if (!isCurrent(lease)) return@synchronized
        revision++
        val parent = if (lease.scope?.private == true) File(directory, "private") else directory
        parent.listFiles()?.filter { it.isFile && it.name.startsWith(prefix) }?.forEach { it.delete() }
    }

    fun clearPrivate() = synchronized(monitor) {
        revision++
        File(directory, "private").deleteRecursively()
        Unit
    }

    fun selectPrivateOwner(owner: String) = synchronized(monitor) {
        revision++
        val parent = File(directory, "private")
        val marker = File(parent, "owner")
        val previous = runCatching { marker.takeIf { it.isFile }?.readText() }.getOrNull()
        if (previous != owner) {
            parent.deleteRecursively()
            check(parent.isDirectory || parent.mkdirs())
            marker.writeText(owner)
        }
    }

    private fun file(name: String, lease: CacheLease, startupOwner: String? = null): File? {
        require(name.matches(Regex("[A-Za-z0-9._-]+")))
        val selected = lease.scope ?: return null
        val owner = startupOwner ?: selected.owner
        if (selected.private && (owner == null || runCatching { File(directory, "private/owner").readText() }.getOrNull() != owner)) return null
        return File(if (selected.private) File(directory, "private") else directory, name)
    }

    companion object {
        const val DAY = 86_400_000L
        fun requestKey(prefix: String, method: String, url: String, values: Map<String, String> = emptyMap()): String {
            val fields = listOf(method, url) + values.toSortedMap().flatMap { listOf(it.key, it.value) }
            val digest = MessageDigest.getInstance("SHA-256")
            for (value in fields) {
                val bytes = value.toByteArray(StandardCharsets.UTF_8)
                digest.update(bytes.size.toString().toByteArray(StandardCharsets.US_ASCII))
                digest.update(':'.code.toByte()); digest.update(bytes)
            }
            return prefix + digest.digest().joinToString("") { "%02x".format(it) } + ".html"
        }
    }
}
