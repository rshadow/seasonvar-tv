package ru.seasonvar.tv.app

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import ru.seasonvar.tv.data.TranslationPriorities
import ru.seasonvar.tv.data.playback.PlaybackScalePreferences
import ru.seasonvar.tv.data.playback.PlaybackSpeedPreferences
import ru.seasonvar.tv.ui.navigation.MenuOrder
import ru.seasonvar.tv.ui.navigation.Section
import ru.seasonvar.tv.ui.player.PlayerClockPosition
import ru.seasonvar.tv.ui.settings.InterfaceFontSize
import ru.seasonvar.tv.ui.settings.MenuVisibilityPreferences

/** Behavioral settings shared by the television and mobile interfaces. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class AppSettings(private val context: Context) {
    private val preferences = context.getSharedPreferences("interface", Context.MODE_PRIVATE)

    private val mib = 1024L * 1024
    private val playerDefault = androidx.media3.exoplayer.DefaultLoadControl.DEFAULT_TARGET_BUFFER_BYTES.toLong()
    private val manualLimits = listOf(32, 64, 128, 256, 512, 768, 1024).map { it * mib }
    val episodeLimits = listOf(playerDefault, 0L) + manualLimits

    private fun normalizeLimit(bytes: Long): Long = when {
        bytes in episodeLimits -> bytes
        bytes < 0 -> playerDefault
        else -> manualLimits.lastOrNull { it <= bytes } ?: manualLimits.first()
    }

    private val mutableEpisodeLimit = MutableStateFlow(normalizeLimit(preferences.getLong("episode_memory_bytes", playerDefault)))
    val episodeLimit = mutableEpisodeLimit.asStateFlow()

    /** Null leaves Media3's size, duration and startup thresholds at their native defaults. */
    fun episodeLimitBytes(): Int? {
        val selected = episodeLimit.value
        if (selected == playerDefault) return null
        val info = android.app.ActivityManager.MemoryInfo()
        context.getSystemService(android.app.ActivityManager::class.java).getMemoryInfo(info)
        val heap = Runtime.getRuntime()
        val freeHeap = heap.maxMemory() - (heap.totalMemory() - heap.freeMemory())
        val available = minOf(info.availMem - info.threshold, freeHeap).coerceAtLeast(0)
        val budget = available * 3 / 4
        val target = if (selected == 0L) budget else minOf(selected, budget)
        return target.coerceIn(1, Int.MAX_VALUE.toLong() - mib).toInt()
    }

    fun episodeLimitLabel(bytes: Long): String = when (bytes) {
        playerDefault -> context.getString(ru.seasonvar.core.R.string.episode_ram_default)
        0L -> context.getString(ru.seasonvar.core.R.string.episode_ram_auto)
        1024 * mib -> context.getString(ru.seasonvar.core.R.string.episode_ram_gib)
        else -> context.getString(ru.seasonvar.core.R.string.episode_ram_amount, bytes / mib)
    }

    fun setEpisodeLimit(bytes: Long) {
        val limit = normalizeLimit(bytes)
        mutableEpisodeLimit.value = limit
        preferences.edit().putLong("episode_memory_bytes", limit).apply()
    }

    val playbackSpeeds = PlaybackSpeedPreferences(
        read = { preferences.getString(it, null) },
        write = { key, value -> preferences.edit().putString(key, value).apply() },
    )

    val playbackScales = PlaybackScalePreferences(
        read = { preferences.getString(it, null) },
        write = { key, value -> preferences.edit().putString(key, value).apply() },
    )

    private val mutableShowComments = MutableStateFlow(preferences.getBoolean("show_season_comments", true))
    val showComments = mutableShowComments.asStateFlow()

    fun setShowComments(visible: Boolean) {
        preferences.edit().putBoolean("show_season_comments", visible).apply()
        mutableShowComments.value = visible
    }

    private val mutableFontSize = MutableStateFlow(
        if (preferences.getBoolean("large_interface_font", false)) InterfaceFontSize.LARGE else InterfaceFontSize.NORMAL,
    )
    val fontSize = mutableFontSize.asStateFlow()

    fun setFontSize(size: InterfaceFontSize) {
        preferences.edit().putBoolean("large_interface_font", size == InterfaceFontSize.LARGE).apply()
        mutableFontSize.value = size
    }

    private val mutableStartPage = MutableStateFlow(preferences.getString("start_page", null)?.let(Section::fromStorage))
    val startPage = mutableStartPage.asStateFlow()

    private val mutablePlayerClockPosition = MutableStateFlow(PlayerClockPosition.fromStorage(
        preferences.getString("player_clock_position", null)))
    val playerClockPosition = mutablePlayerClockPosition.asStateFlow()

    private val mutableShowPlayerControls = MutableStateFlow(preferences.getBoolean("show_player_controls", true))
    val showPlayerControls = mutableShowPlayerControls.asStateFlow()

    fun setShowPlayerControls(show: Boolean) {
        preferences.edit().putBoolean("show_player_controls", show).apply()
        mutableShowPlayerControls.value = show
    }

    fun setPlayerClockPosition(position: PlayerClockPosition) {
        preferences.edit().putString("player_clock_position", position.storageId).apply()
        mutablePlayerClockPosition.value = position
    }

    private val menuVisibility = MenuVisibilityPreferences(
        read = { preferences.getStringSet("hidden_sections", null) },
        write = { preferences.edit().putStringSet("hidden_sections", it).apply() },
    )
    val hiddenSections = menuVisibility.hiddenSections
    private val mutableMenuOrder = MutableStateFlow(MenuOrder(
        preferences.getString("menu_order", null)?.split(',').orEmpty()))
    val menuOrder = mutableMenuOrder.asStateFlow()

    fun setSectionVisible(section: Section, visible: Boolean) = menuVisibility.setVisible(section, visible)

    fun setMenuOrder(order: MenuOrder) {
        preferences.edit().putString("menu_order", order.keys.joinToString(",")).apply()
        mutableMenuOrder.value = order
    }

    private val mutablePreferredTranslations = MutableStateFlow(TranslationPriorities.decode(
        preferences.getString("preferred_translations", null)))
    val preferredTranslations = mutablePreferredTranslations.asStateFlow()

    fun setPreferredTranslations(values: List<String>) {
        val selected = TranslationPriorities.clean(values)
        preferences.edit().putString("preferred_translations", TranslationPriorities.encode(selected)).apply()
        mutablePreferredTranslations.value = selected
    }

    private val mutableAutoNextEnabled = MutableStateFlow(preferences.getBoolean("auto_next_episode", true))
    val autoNextEnabled = mutableAutoNextEnabled.asStateFlow()

    fun setAutoNextEnabled(enabled: Boolean) {
        preferences.edit().putBoolean("auto_next_episode", enabled).apply()
        mutableAutoNextEnabled.value = enabled
    }

    private val mutableAutoNextSeasonEnabled = MutableStateFlow(preferences.getBoolean("auto_next_season", true))
    val autoNextSeasonEnabled = mutableAutoNextSeasonEnabled.asStateFlow()

    fun setAutoNextSeasonEnabled(enabled: Boolean) {
        preferences.edit().putBoolean("auto_next_season", enabled).apply()
        mutableAutoNextSeasonEnabled.value = enabled
    }

    private val mutableImagePrefetchEnabled = MutableStateFlow(preferences.getBoolean("image_prefetch", true))
    val imagePrefetchEnabled = mutableImagePrefetchEnabled.asStateFlow()

    fun setImagePrefetchEnabled(enabled: Boolean) {
        preferences.edit().putBoolean("image_prefetch", enabled).apply()
        mutableImagePrefetchEnabled.value = enabled
    }

    private val mutableListPrefetchEnabled = MutableStateFlow(preferences.getBoolean("list_prefetch", false))
    val listPrefetchEnabled = mutableListPrefetchEnabled.asStateFlow()

    fun setListPrefetchEnabled(enabled: Boolean) {
        preferences.edit().putBoolean("list_prefetch", enabled).apply()
        mutableListPrefetchEnabled.value = enabled
    }

    private val mutableShowActors = MutableStateFlow(preferences.getBoolean("show_actors", true))
    val showActors = mutableShowActors.asStateFlow()

    fun setShowActors(enabled: Boolean) {
        preferences.edit().putBoolean("show_actors", enabled).apply()
        mutableShowActors.value = enabled
    }

    fun clearStartPage() {
        preferences.edit().remove("start_page").apply()
        mutableStartPage.value = null
    }

    fun setStartPage(section: Section) {
        require(section in Section.startPages(true))
        preferences.edit().putString("start_page", section.storageId).apply()
        mutableStartPage.value = section
    }
}
