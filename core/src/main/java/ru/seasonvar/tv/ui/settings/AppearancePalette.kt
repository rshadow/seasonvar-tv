package ru.seasonvar.tv.ui.settings

import android.content.Context
import ru.seasonvar.core.R

data class AppearancePalette(
    val background: Int,
    val surface: Int,
    val inactiveSurface: Int,
    val panel: Int,
    val primary: Int,
    val onPrimary: Int,
    val text: Int,
    val secondaryText: Int,
)

fun resolveAppearancePalette(context: Context, theme: InterfaceTheme): AppearancePalette {
    val values = context.obtainStyledAttributes(theme.styleRes, R.styleable.SeasonvarInterfacePalette)
    return try {
        val background = context.getColor(R.color.seasonvar_background)
        AppearancePalette(
            background = values.getColor(R.styleable.SeasonvarInterfacePalette_seasonvarPageBackgroundColor, background),
            surface = values.getColor(R.styleable.SeasonvarInterfacePalette_seasonvarSurfaceColor, context.getColor(R.color.seasonvar_surface)),
            inactiveSurface = values.getColor(R.styleable.SeasonvarInterfacePalette_seasonvarInactiveSurfaceColor, background),
            panel = values.getColor(R.styleable.SeasonvarInterfacePalette_seasonvarDialogBackgroundColor, background),
            primary = values.getColor(R.styleable.SeasonvarInterfacePalette_seasonvarAccentColor, context.getColor(R.color.seasonvar_accent)),
            onPrimary = values.getColor(R.styleable.SeasonvarInterfacePalette_seasonvarOnAccentColor, context.getColor(R.color.seasonvar_on_accent)),
            text = values.getColor(R.styleable.SeasonvarInterfacePalette_seasonvarTextColor, context.getColor(R.color.seasonvar_text)),
            secondaryText = values.getColor(R.styleable.SeasonvarInterfacePalette_seasonvarSecondaryTextColor, context.getColor(R.color.seasonvar_secondary_text)),
        )
    } finally { values.recycle() }
}
