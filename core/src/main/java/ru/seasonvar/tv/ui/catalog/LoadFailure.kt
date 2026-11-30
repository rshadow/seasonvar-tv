package ru.seasonvar.tv.ui.catalog

import java.io.IOException
import kotlinx.coroutines.CancellationException
import ru.seasonvar.tv.data.MarkupChangedException
import ru.seasonvar.tv.data.SiteHttpException

enum class LoadFailure {
    NETWORK, HTTP, MARKUP;

    companion object {
        fun from(error: Exception, fallback: LoadFailure): LoadFailure = when (error) {
            is CancellationException -> throw error
            is SiteHttpException -> HTTP
            is MarkupChangedException -> MARKUP
            is IOException -> NETWORK
            else -> fallback
        }
    }
}
