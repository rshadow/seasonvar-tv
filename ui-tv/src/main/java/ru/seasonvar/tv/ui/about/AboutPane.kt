package ru.seasonvar.tv.ui.about

import ru.seasonvar.core.R as SharedR

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.animation.core.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.tv.material3.Icon
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import ru.seasonvar.tv.BuildConfig
import ru.seasonvar.tv.R
import ru.seasonvar.tv.ui.ThemeButton
import ru.seasonvar.tv.ui.openBrowser
import ru.seasonvar.tv.ui.ShortMessageEffect
import ru.seasonvar.tv.ui.showShortMessage
import ru.seasonvar.tv.ui.theme.SeasonvarTheme
import ru.seasonvar.tv.ui.update.*

@OptIn(ExperimentalFoundationApi::class)
private object AboutControlsScrollSpec : BringIntoViewSpec

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun AboutPane(
    contentFocus: FocusRequester,
    menuFocus: FocusRequester,
    onInteraction: () -> Unit,
    model: UpdateViewModel?,
) {
    val emptyState = remember { MutableStateFlow(UpdateUiState()) }
    val update by (model?.state ?: emptyState).collectAsStateWithLifecycle()
    LaunchedEffect(model) { model?.enter() }
    if (model != null) UpdateInstallationEffect(model, update)
    val d = SeasonvarTheme.dimensions
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    val presentation = update.presentation(context)
    val notesToShow = remember(update.notes) { update.notes.map { it.presentation(BuildConfig.VERSION_NAME) } }
    val githubUrl = stringResource(SharedR.string.about_github_url)
    ShortMessageEffect(update.failure?.let { stringResource(updateFailureText(it)) })
    ShortMessageEffect(presentation.notesStatus?.takeIf { update.notes.isNotEmpty() }?.let { stringResource(it) })
    val updateFocus = remember { FocusRequester() }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    var installFocused by remember { mutableStateOf(false) }
    var readingAnchor by remember { mutableStateOf<Int?>(null) }
    val installVisible = presentation.installText != null
    CompositionLocalProvider(LocalBringIntoViewSpec provides AboutControlsScrollSpec) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val step = with(density) { (maxHeight - d.spacingSection).coerceAtLeast(d.navigationButtonHeight).toPx() }
            Column(Modifier.fillMaxSize().onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) false else when {
                    event.key == Key.PageDown || (event.key == Key.DirectionDown && (!installVisible || installFocused)) -> {
                        onInteraction()
                        if (readingAnchor == null) readingAnchor = scroll.value
                        scope.launch { scroll.scrollBy(step) }
                        true
                    }
                    event.key == Key.PageUp || (event.key == Key.DirectionUp && (readingAnchor?.let { scroll.value > it } == true || (!installFocused && scroll.value > 0))) -> {
                        onInteraction()
                        val distance = minOf(step, (scroll.value - (if (installFocused) readingAnchor ?: 0 else 0)).coerceAtLeast(0).toFloat())
                        scope.launch { scroll.scrollBy(-distance) }
                        true
                    }
                    else -> false
                }
            }.verticalScroll(scroll).padding(d.focusBorderWidth)) {
                Text(stringResource(SharedR.string.about_title), style = MaterialTheme.typography.headlineLarge, color = c.onBackground)
                Spacer(Modifier.height(d.spacingLarge))
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, color = c.onBackground)
                Text(stringResource(SharedR.string.about_version, BuildConfig.VERSION_NAME),
                    style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant)
                Spacer(Modifier.height(d.spacingMedium))
                Text(stringResource(SharedR.string.about_description), color = c.onBackground)
                Text(stringResource(SharedR.string.about_source), color = c.onSurfaceVariant)
                Spacer(Modifier.height(d.spacingLarge))
                ThemeButton(stringResource(SharedR.string.about_github), onClick = {
                    onInteraction()
                    if (!openBrowser(context, githubUrl)) showShortMessage(context, R.string.about_github_unavailable)
                }, modifier = Modifier.focusRequester(contentFocus).onFocusChanged {
                    if (it.isFocused) { installFocused = false; readingAnchor = null }
                }.focusProperties {
                    left = menuFocus
                    right = FocusRequester.Cancel
                    up = FocusRequester.Cancel
                    down = if (installVisible) updateFocus else FocusRequester.Cancel
                })
                Spacer(Modifier.height(d.spacingSmall))
                Text(githubUrl, style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant)
                Spacer(Modifier.height(d.spacingLarge))
                if (update.checking) {
                    UpdateSpinner()
                    Spacer(Modifier.height(d.spacingSmall))
                    Text(stringResource(SharedR.string.update_checking), color = c.onSurfaceVariant)
                }
                presentation.releaseVersion?.let { Text(stringResource(SharedR.string.update_latest, it), color = c.onBackground) }
                presentation.releaseStatus?.let { Text(stringResource(it), color = c.onSurfaceVariant) }
                if (presentation.assetMissing) Text(stringResource(SharedR.string.update_asset_missing), color = c.onSurfaceVariant)
                presentation.installText?.let { label ->
                    Spacer(Modifier.height(d.spacingMedium))
                    if (update.downloading) UpdateSpinner()
                    ThemeButton(label, onClick = { onInteraction(); model?.install() },
                        loading = presentation.installBusy, actionEnabled = presentation.canInstall,
                        loadingLabel = label,
                        modifier = Modifier.focusRequester(updateFocus).onFocusChanged {
                            if (it.isFocused) { installFocused = true; readingAnchor = null }
                        }.focusProperties {
                            left = menuFocus
                            right = FocusRequester.Cancel
                            up = contentFocus
                            down = FocusRequester.Cancel
                        })
                }
                Spacer(Modifier.height(d.spacingSection))
                Text(stringResource(SharedR.string.release_notes_title), style = MaterialTheme.typography.titleLarge, color = c.onBackground)
                if (presentation.notesChecking) {
                    Spacer(Modifier.height(d.spacingSmall))
                    UpdateSpinner()
                }
                presentation.notesStatus?.takeIf { notesToShow.isEmpty() }?.let {
                    Text(stringResource(it), color = c.onSurfaceVariant)
                }
                notesToShow.forEach { notes ->
                    Spacer(Modifier.height(d.spacingLarge))
                    Row(horizontalArrangement = Arrangement.spacedBy(d.spacingMedium)) {
                        Text(notes.version, style = MaterialTheme.typography.titleLarge, color = c.onBackground,
                            modifier = Modifier.alignByBaseline())
                        if (notes.installed) Text(stringResource(SharedR.string.release_notes_installed),
                            style = MaterialTheme.typography.bodyLarge, color = c.primary, modifier = Modifier.alignByBaseline())
                        Text(notes.date, style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant,
                            modifier = Modifier.alignByBaseline())
                    }
                    Spacer(Modifier.height(d.spacingSmall))
                    Text(notes.body.ifBlank { stringResource(SharedR.string.release_notes_missing) },
                        style = MaterialTheme.typography.bodyLarge, color = c.onBackground)
                }
                Spacer(Modifier.height(d.spacingLarge))
            }
        }
    }
}



@Composable
private fun UpdateSpinner() {
    val transition = rememberInfiniteTransition(label = "update")
    val angle by transition.animateFloat(0f, 360f,
        infiniteRepeatable(tween(SeasonvarTheme.refreshRotationDurationMillis, easing = LinearEasing)),
        label = "updateRotation")
    Icon(painterResource(R.drawable.ic_reload), contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(SeasonvarTheme.dimensions.headerButtonIconSize)
            .graphicsLayer { rotationZ = angle }
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate })
}

@Composable
private fun UpdateInstallationEffect(model: UpdateViewModel, state: UpdateUiState) {
    val context = LocalContext.current
    val installer = (context.applicationContext as ru.seasonvar.tv.app.SeasonvarServices).updateInstaller
    val install = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        model.installationReturned()
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        model.installationPermissionReturned(installer) { install.launch(it) }
    }
    LaunchedEffect(state.installRequested) {
        if (state.installRequested) model.openInstallation(installer, { permission.launch(it) }, { install.launch(it) })
    }
}
