package ru.seasonvar.tv.ui.catalog

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import ru.seasonvar.tv.data.ListParsingWindow
import ru.seasonvar.tv.data.ParsedSeriesEntries
import ru.seasonvar.tv.data.SeriesEntry

fun <T> manageListParsing(scope: CoroutineScope, states: StateFlow<T>, entries: (T) -> List<SeriesEntry>) {
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
        var previous: ListParsingWindow? = null
        try {
            states.collect { state ->
                val current = (entries(state) as? ParsedSeriesEntries)?.window
                if (current !== previous) { previous?.close(); previous = current }
            }
        } finally { previous?.close() }
    }
}
