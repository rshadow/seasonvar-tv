package ru.seasonvar.tv.ui.catalog

import ru.seasonvar.core.R

data class CatalogCondition(val id: String, val title: Int, val fields: List<Pair<String, Int>>)

val catalogConditions = listOf(
    CatalogCondition("country", R.string.filter_country, listOf("country" to R.string.filter_country,
        "countryNot" to R.string.catalog_country_exclude, "origin" to R.string.catalog_origin)),
    CatalogCondition("genres", R.string.filter_genre, emptyList()),
    CatalogCondition("year", R.string.catalog_year, listOf("year" to R.string.catalog_year, "yearOp" to R.string.catalog_comparison)),
    CatalogCondition("seasons", R.string.catalog_seasons, listOf("seasons" to R.string.catalog_seasons, "seasonsOp" to R.string.catalog_comparison)),
    CatalogCondition("rating", R.string.catalog_rating, listOf("ratingSource" to R.string.catalog_rating_source,
        "rating" to R.string.catalog_rating_group, "ratingOp" to R.string.catalog_comparison)),
    CatalogCondition("voice", R.string.catalog_voice, listOf("voice" to R.string.catalog_voice)),
    CatalogCondition("quality", R.string.catalog_quality, listOf("fhd" to R.string.best_filter_fhd,
        "hd" to R.string.best_filter_hd, "sub" to R.string.best_filter_subtitles)),
    CatalogCondition("personal", R.string.catalog_personal, listOf("mark" to R.string.best_filter_watching,
        "history" to R.string.best_filter_history, "nw" to R.string.best_filter_blacklist)),
    CatalogCondition("sort", R.string.catalog_sort, listOf("sort" to R.string.catalog_sort)),
)

fun BrowseCatalogController.chooseGenre(draft: ru.seasonvar.tv.data.CatalogFilters, id: String, mode: String) {
    for ((name, choice) in listOf("genres" to "include", "excludedGenres" to "exclude")) {
        val values = draft.genres(name) - id
        choose(name, (if (choice == mode) values + id else values).sorted().joinToString(","))
    }
}
