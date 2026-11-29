package ru.seasonvar.tv.ui.catalog

import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import ru.seasonvar.tv.data.ListParseState
import ru.seasonvar.tv.data.SeriesEntry

class CatalogRowsTest {
    private fun card(id: String) = SeriesEntry(id, "https://seasonvar.ru/serial-$id-test.html", "Сериал $id", 1, "", "")
    private val first = card("1")
    private val next = card("2")
    private val removed = card("3")

    @Test fun partial_fresh_page_retains_unparsed_cards_but_drops_confirmed_removals() = runTest {
        val old = listOf(first, next, removed)
        val fresh = first.copy()
        val rows = CatalogRows(CatalogUiState(entries = listOf(fresh), loaded = true),
            ListParseState(listOf(fresh), hasMore = true, excludedSeasons = setOf(removed.id)))

        val displayed = rows.reconcile(old)

        assertEquals(listOf(first, next), displayed)
        assertSame(first, displayed.first())
        assertTrue(rows.displayed(displayed).hasMore)
        assertEquals(next.key, selectedKeyAfterRefresh(old, displayed, removed.key))
    }

    @Test fun parse_failure_keeps_prepared_cards_and_reports_a_retryable_more_error() = runTest {
        val old = listOf(first, next)
        val rows = CatalogRows(CatalogUiState(entries = listOf(first.copy()), loaded = true),
            ListParseState(listOf(first.copy()), hasMore = false, failed = true))

        assertSame(old, rows.reconcile(old))
        assertEquals(LoadFailure.MARKUP, rows.displayed(old).moreFailure)
        var loaded = false
        rows.approachedEnd(1) { loaded = true }
        assertFalse(loaded)
    }

    @Test fun an_unloaded_source_cannot_show_rows_from_a_previous_scope() = runTest {
        val rows = CatalogRows(CatalogUiState(loaded = false), null)
        assertEquals(emptyList<SeriesEntry>(), rows.reconcile(listOf(first)))
    }
}
