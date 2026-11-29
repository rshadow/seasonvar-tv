package ru.seasonvar.mobile

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import ru.seasonvar.core.BuildConfig
import ru.seasonvar.core.R
import ru.seasonvar.tv.app.SeasonvarServices
import ru.seasonvar.tv.ui.account.HistoryClearController
import ru.seasonvar.tv.ui.reviews.ReviewsViewModel
import ru.seasonvar.tv.ui.update.*

@Composable
internal fun MobileHistoryClear(controller: HistoryClearController) {
    val state by controller.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    if (state.failure != null && !state.visible) {
        val message = stringResource(R.string.history_clear_error)
        LaunchedEffect(state.failure) { snackbar.showSnackbar(message); controller.dismiss() }
        SnackbarHost(snackbar)
    }
    if (state.visible) AlertDialog(
        onDismissRequest = controller::dismiss,
        title = { Text(stringResource(R.string.history_clear_question)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.history_clear_explanation))
                if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (state.failure != null) Text(stringResource(R.string.history_clear_error), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = controller::confirm, enabled = !state.busy) {
                Text(stringResource(if (state.busy) R.string.history_clearing else R.string.history_clear_action))
            }
        },
        dismissButton = { TextButton(onClick = controller::dismiss) {
            Text(stringResource(if (state.busy) R.string.history_clear_close else R.string.history_clear_cancel))
        } },
    )
}

@Composable
internal fun MobileReviews(model: ReviewsViewModel) {
    val state by model.state.collectAsStateWithLifecycle()
    var selected by rememberSaveable(model) { mutableStateOf<String?>(null) }
    val selectedReview = state.entries.firstOrNull { it.key == selected }
    Column(Modifier.fillMaxSize()) {
        TextButton(onClick = { model.refresh(force = true, preserveKey = selected) }, enabled = !state.loading) {
            Text(stringResource(R.string.reviews_refresh))
        }
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(state.entries, key = { it.key }) { review ->
                val metadata = listOfNotNull(review.author, review.date).joinToString(" · ")
                val heading = review.text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
                OutlinedCard(onClick = { selected = review.key }, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        if (metadata.isNotBlank()) Text(metadata, style = MaterialTheme.typography.labelLarge)
                        Text(heading, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            state.failure?.let { error -> item { Failure(error.message()) { model.refresh(force = true) } } }
            state.moreFailure?.let { error -> item { Failure(error.message()) { model.more(retry = true) } } }
            if (state.loading || state.loadingMore) item { Loading() }
            if (state.loaded && state.entries.isEmpty()) item { Text(stringResource(R.string.reviews_empty)) }
            if (state.nextCursor != null && state.moreFailure == null) item(key = "more") {
                LaunchedEffect(state.nextCursor, state.loading) { if (!state.loading) model.more() }
            }
        }
    }
    if (selectedReview != null) AlertDialog(onDismissRequest = { selected = null },
        title = { Text(listOfNotNull(selectedReview.author, selectedReview.date).joinToString(" · ")
            .ifBlank { stringResource(R.string.reviews_read) }) },
        text = {
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                item { Text(selectedReview.text) }
            }
        },
        confirmButton = { TextButton(onClick = { selected = null }) { Text("Закрыть") } })
}

@Composable
internal fun MobileAbout(services: SeasonvarServices, model: UpdateViewModel) {
    val state by model.state.collectAsStateWithLifecycle()
    val uri = LocalUriHandler.current
    val url = stringResource(R.string.about_github_url)
    var linkError by remember { mutableStateOf(false) }
    val installer = services.updateInstaller
    val install = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        model.installationReturned()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        model.installationPermissionReturned(installer) { install.launch(it) }
    }
    LaunchedEffect(model) { model.enter() }
    LaunchedEffect(state.installRequested) {
        if (state.installRequested) model.openInstallation(installer, { permission.launch(it) }, { install.launch(it) })
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item { Text(stringResource(R.string.about_version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.titleLarge) }
        item { Text(stringResource(R.string.about_description)) }
        item { Text(stringResource(R.string.about_source)) }
        item { TextButton(onClick = {
            linkError = try { uri.openUri(url); false }
            catch (_: ActivityNotFoundException) { true }
            catch (_: IllegalArgumentException) { true }
            catch (_: SecurityException) { true }
        }) { Text(stringResource(R.string.about_github)) } }
        if (linkError) item { Text(url) }
        if (state.checking) item { Text(stringResource(R.string.update_checking)); Loading() }
        state.release?.let { release -> item { Text(stringResource(R.string.update_latest, release.version)) } }
        if (state.checked && state.failure == null) item {
            Text(stringResource(when {
                state.available -> R.string.update_available
                state.release == null -> R.string.update_none
                else -> R.string.update_current
            }))
        }
        if (state.available && state.release?.asset == null) item { Text(stringResource(R.string.update_asset_missing)) }
        state.failure?.let { error -> item { Text(stringResource(updateFailureText(error)), color = MaterialTheme.colorScheme.error) } }
        if (state.available && state.release?.asset != null) item {
            if (state.downloading) LinearProgressIndicator(progress = { state.percent / 100f }, modifier = Modifier.fillMaxWidth())
            Button(onClick = model::install, enabled = !state.checking && !state.downloading && !state.installing) {
                Text(when {
                    state.downloading -> stringResource(R.string.update_downloading, state.percent)
                    state.ready != null -> stringResource(R.string.update_install)
                    else -> stringResource(R.string.update_download)
                })
            }
        }
        item { Text(stringResource(R.string.release_notes_title), style = MaterialTheme.typography.titleLarge) }
        if (state.notesLoading && state.notes.isEmpty()) item { Loading() }
        if (state.notesFailed) item {
            Text(stringResource(if (state.notes.isEmpty()) R.string.release_notes_error else R.string.release_notes_cached))
        } else if (!state.notesLoading && state.notes.isEmpty()) item { Text(stringResource(R.string.release_notes_empty)) }
        items(state.notes, key = { it.version }) { notes ->
            Column(Modifier.fillMaxWidth()) {
                Text(notes.version, style = MaterialTheme.typography.titleMedium)
                if (notes.isInstalled(BuildConfig.VERSION_NAME)) Text(stringResource(R.string.release_notes_installed))
                Text(notes.body.ifBlank { stringResource(R.string.release_notes_missing) })
            }
        }
    }
}
