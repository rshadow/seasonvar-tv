package ru.seasonvar.tv.app

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import ru.seasonvar.tv.data.TranslationPriorities
import ru.seasonvar.tv.data.playback.PlaybackSpeedPreferences
import ru.seasonvar.tv.ui.navigation.MenuOrder
import ru.seasonvar.tv.ui.navigation.Section
import ru.seasonvar.tv.ui.player.PlayerClockPosition
import ru.seasonvar.tv.ui.settings.InterfaceFontSize
import ru.seasonvar.tv.ui.settings.MenuVisibilityPreferences

/** Behavioral settings shared by the television and mobile interfaces. */
class AppSettings(context: Context) {
    private val preferences = context.getSharedPreferences("interface", Context.MODE_PRIVATE)

    private val preferredPlayer = MutableStateFlow(preferences.getString("external_player", null))
    val externalPlayer = preferredPlayer.asStateFlow()

    fun setExternalPlayer(component: String?) {
        preferences.edit().putString("external_player", component).apply()
        preferredPlayer.value = component
    }

    val playbackSpeeds = PlaybackSpeedPreferences(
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
