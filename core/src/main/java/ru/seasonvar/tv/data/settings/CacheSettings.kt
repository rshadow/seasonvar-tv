package ru.seasonvar.tv.data.settings

object CacheSettings {
    const val DETAILS_REFRESH_MILLIS = 5 * 60_000L
    const val CARD_DATA_CAPACITY = 5000
    const val LIST_PARSE_BATCH_SIZE = 250
    const val LIST_PARSE_AHEAD = 50
    const val CONTINUE_RESOURCE_CONCURRENCY = 4
    const val CONTINUE_BACKGROUND_CONCURRENCY = 2
    fun cpuParallelism(availableProcessors: Int): Int = availableProcessors.coerceAtLeast(1)
}
