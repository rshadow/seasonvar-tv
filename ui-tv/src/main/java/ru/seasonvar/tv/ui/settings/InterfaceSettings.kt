package ru.seasonvar.tv.ui.settings

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import ru.seasonvar.tv.ui.navigation.Section
import ru.seasonvar.tv.ui.catalog.CatalogLayout
import ru.seasonvar.tv.ui.catalog.CatalogLayoutPreferences

internal class InterfaceSettings(context: Context) {
    private val preferences = context.getSharedPreferences("interface", Context.MODE_PRIVATE)
    private val layoutPreferences = CatalogLayoutPreferences(
        read = { preferences.getString(it, null) },
        write = { key, value -> preferences.edit().putString(key, value).apply() },
    )
    val catalogLayouts = layoutPreferences.layouts

    fun setCatalogLayout(section: Section, layout: CatalogLayout) = layoutPreferences.set(section, layout)

    val actorCatalogLayout = layoutPreferences.actorLayout

    fun setActorCatalogLayout(layout: CatalogLayout) = layoutPreferences.setActorLayout(layout)

    val themes = loadInterfaceThemes(context)
    private val mutableInterfaceTheme = MutableStateFlow(themes.restore(preferences.getString("details_appearance", null)))
    val interfaceTheme = mutableInterfaceTheme.asStateFlow()

    fun setInterfaceTheme(value: InterfaceTheme) {
        require(value in themes.entries)
        preferences.edit().putString("details_appearance", value.storageId).apply()
        mutableInterfaceTheme.value = value
    }
}
