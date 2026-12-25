package ru.seasonvar.tv.ui.catalog

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import ru.seasonvar.tv.app.SeasonvarServices
import ru.seasonvar.tv.data.SeriesEntry
import ru.seasonvar.tv.data.account.PersonalListFilters
import ru.seasonvar.tv.data.playback.markOwnerId
import ru.seasonvar.tv.ui.navigation.Section

data class CachedPersonalPreview(val entries: List<SeriesEntry>, val filters: PersonalListFilters)

/** A read-only preview. Never create an authenticated AccountSession from cached data. */
suspend fun cachedPersonalPreview(services: SeasonvarServices, owner: String, section: Section): CachedPersonalPreview? =
    withContext(Dispatchers.IO) {
        val key = markOwnerId(owner) ?: return@withContext null
        if (!section.requiresAccount) return@withContext null
        try {
            if (services.account.startupOwner() != owner) return@withContext null
            val feed = section.personalFeed
            val filters = if (feed == null) PersonalListFilters()
                else PersonalListFilters.from(services.listFilterPreferences.read(key, feed.catalogKey))
            val entries = if (feed == null) services.smartContinueCache.read(key)
                else services.account.cachedStartupPage(owner, feed, filters)?.entries
            if (entries == null || services.account.startupOwner() != owner) null
            else CachedPersonalPreview(entries, filters)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null // Damaged or inaccessible local data cannot establish identity.
        }
    }

suspend fun cachedPersonalSection(services: SeasonvarServices, owner: String, section: Section): List<SeriesEntry>? =
    cachedPersonalPreview(services, owner, section)?.entries
