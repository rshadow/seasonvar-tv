package ru.seasonvar.tv.ui.settings

import android.content.Context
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
}
