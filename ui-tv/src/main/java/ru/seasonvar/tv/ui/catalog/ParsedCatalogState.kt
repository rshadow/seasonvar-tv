package ru.seasonvar.tv.ui.catalog

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.seasonvar.tv.data.SeriesEntry

@Composable
internal fun parsedCatalogState(
    base: CatalogUiState,
    selectedKey: String?,
    identity: Any,
    onEntriesChanged: (List<SeriesEntry>, String?) -> Unit,
): CatalogUiState {
    val window = base.window
    val parsed = window?.state?.collectAsStateWithLifecycle()?.value
    val rows = CatalogRows(base, parsed)
    var displayed by remember(identity) { mutableStateOf(rows.entries, referentialEqualityPolicy()) }
    val latestSelectedKey by rememberUpdatedState(selectedKey)
    val latestOnEntriesChanged by rememberUpdatedState(onEntriesChanged)
    LaunchedEffect(identity, rows.updateKey) {
        val previous = displayed
        val reconciled = rows.reconcile(previous)
        if (reconciled !== previous) {
            latestOnEntriesChanged(reconciled, selectedKeyAfterRefresh(previous, reconciled, latestSelectedKey))
            displayed = reconciled
        }
    }
    LaunchedEffect(window, selectedKey, rows.entries.size, rows.parsing) {
        rows.select(selectedKey, displayed)
    }
    return rows.displayed(displayed)
}
