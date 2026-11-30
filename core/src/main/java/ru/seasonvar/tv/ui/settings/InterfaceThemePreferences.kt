package ru.seasonvar.tv.ui.settings

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

class InterfaceThemePreferences(context: Context) {
    private val preferences = context.getSharedPreferences("interface", Context.MODE_PRIVATE)
    val catalog = loadInterfaceThemes(context)
    private val selection = MutableStateFlow(catalog.restore(preferences.getString("details_appearance", null)))
    val selected = selection.asStateFlow()

    fun select(theme: InterfaceTheme) {
        require(theme in catalog.entries)
        preferences.edit().putString("details_appearance", theme.storageId).apply()
        selection.value = theme
    }
}
