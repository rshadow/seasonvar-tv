package ru.seasonvar.tv.ui.account

import ru.seasonvar.core.R as SharedR
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import ru.seasonvar.tv.data.account.AccountListStatus
import ru.seasonvar.tv.R
import ru.seasonvar.tv.ui.ThemeButton
import ru.seasonvar.tv.ui.ShortMessageEffect
import ru.seasonvar.tv.ui.details.SeriesDetailsViewModel
import ru.seasonvar.tv.ui.navigation.backNavigationKeys
import ru.seasonvar.tv.ui.theme.SeasonvarTheme

@Composable
internal fun MarkRemovalDialog(state: MarkRemovalUiState, onDismiss: () -> Unit, onAsk: () -> Unit,
    onConfirm: () -> Unit, onInteraction: () -> Unit, onRefresh: () -> Unit = {},
    onSelectStatus: (AccountListStatus) -> Unit = {}, onMarkEpisode: () -> Unit = {},
    detailsModel: SeriesDetailsViewModel? = null) {
    val dialog = state.presentation(androidx.compose.ui.platform.LocalContext.current) ?: return
    ShortMessageEffect(dialog.error?.let { stringResource(it) })
    val entry = checkNotNull(state.entry)
    val d = SeasonvarTheme.dimensions
    val c = MaterialTheme.colorScheme
    val first = remember { FocusRequester() }
    val second = remember { FocusRequester() }
    val refresh = remember { FocusRequester() }
    val delete = remember { FocusRequester() }
    val clearCache = remember { FocusRequester() }
    val episodeFocus = remember { FocusRequester() }
    val choices = remember { AccountListStatus.entries.map { FocusRequester() } }
    var lastChoice by remember { mutableStateOf<FocusRequester?>(null) }
    var initialFocusPlaced by remember(entry.key) { mutableStateOf(false) }
    val openedAt = remember { android.os.SystemClock.uptimeMillis() }
    val confirm = state.stage != RemovalStage.ACTIONS
    val series = detailsModel?.takeIf { !confirm && state.origin == MenuOrigin.SERIES }
    if (!state.accountActions && series == null) return
    val details = series?.state?.collectAsStateWithLifecycle()?.value
    val episodeAction = dialog.episodeAction
    val pending = dialog.pending
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BackHandler(onBack = onDismiss)
        Column(Modifier.width(d.dialogWidth)
            .then(if (!confirm) Modifier.heightIn(max = d.dialogHeight) else Modifier)
            .onPreviewKeyEvent { event ->
                val openingPress = event.nativeKeyEvent.keyCode in setOf(android.view.KeyEvent.KEYCODE_DPAD_CENTER,
                    android.view.KeyEvent.KEYCODE_ENTER, android.view.KeyEvent.KEYCODE_NUMPAD_ENTER) &&
                    event.nativeKeyEvent.downTime < openedAt
                if (!openingPress && !confirm && event.type == KeyEventType.KeyDown && event.key !in setOf(Key.Back, Key.Escape)) {
                    initialFocusPlaced = true
                }
                openingPress
            }
            .pointerInput(entry.key) {
                awaitPointerEventScope {
                    while (true) {
                        if (awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }) initialFocusPlaced = true
                    }
                }
            }
            .backNavigationKeys(onDismiss, onInteraction)
            .background(c.background, RoundedCornerShape(d.cardCornerRadius)).padding(d.spacingLarge),
            verticalArrangement = Arrangement.spacedBy(if (confirm) d.spacingMedium else d.spacingSmall)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(d.spacingSmall)) {
                Text(stringResource(dialog.heading),
                    modifier = Modifier.weight(1f), color = c.onBackground, style = MaterialTheme.typography.headlineSmall)
                if (!confirm && state.accountActions) ThemeButton(stringResource(SharedR.string.mark_list_refresh), onRefresh,
                    Modifier.focusRequester(refresh).focusProperties {
                        val target = lastChoice ?: choices[state.status?.ordinal ?: 0]
                        left = target; down = target; up = FocusRequester.Cancel; right = FocusRequester.Cancel
                    }, icon = R.drawable.ic_reload, loading = pending, actionEnabled = !pending,
                    loadingLabel = stringResource(dialog.loadingAction))
            }
            Text(dialog.season, color = c.onBackground, style = MaterialTheme.typography.titleMedium)
            if (confirm) {
                Text(dialog.explanation.orEmpty(), color = c.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(d.spacingSmall)) {
                    ThemeButton(stringResource(SharedR.string.mark_remove_cancel), onDismiss,
                        Modifier.height(d.headerButtonSize).focusRequester(first).focusProperties { left = FocusRequester.Cancel; right = second })
                    ThemeButton(stringResource(dialog.confirmAction), onConfirm,
                        Modifier.height(d.headerButtonSize).focusRequester(second).focusProperties { left = first; right = FocusRequester.Cancel },
                        loading = state.busy, actionEnabled = !state.busy,
                        loadingLabel = stringResource(dialog.loadingAction))
                }
            } else {
                if (state.accountActions) Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(d.spacingSmall)) {
                    AccountListStatus.entries.forEachIndexed { index, option ->
                        ThemeButton(stringResource(listStatusLabel(option)), { onSelectStatus(option) },
                            Modifier.fillMaxWidth().height(d.headerButtonSize).focusRequester(choices[index])
                                .onFocusChanged { if (it.isFocused) { lastChoice = choices[index] } }
                                .focusProperties {
                                    up = choices.getOrNull(index - 1) ?: refresh
                                    down = choices.getOrNull(index + 1) ?: if (episodeAction == null) delete else episodeFocus
                                    left = FocusRequester.Cancel; right = refresh
                                }, active = state.status == option, actionEnabled = !pending, checked = state.status == option)
                    }
                    if (episodeAction != null) ThemeButton(episodeAction, onMarkEpisode,
                        Modifier.fillMaxWidth().height(d.headerButtonSize).focusRequester(episodeFocus)
                            .onFocusChanged { if (it.isFocused) lastChoice = episodeFocus }
                            .focusProperties {
                                up = choices.last(); down = delete; left = FocusRequester.Cancel; right = refresh
                            }, actionEnabled = !pending, reserveCheckSpace = true)
                    ThemeButton(stringResource(SharedR.string.mark_remove_from_list), onAsk,
                        Modifier.fillMaxWidth().height(d.headerButtonSize).focusRequester(delete)
                            .onFocusChanged { if (it.isFocused) { lastChoice = delete } }
                            .focusProperties {
                                up = if (episodeAction == null) choices.last() else episodeFocus
                                down = if (series != null) clearCache else FocusRequester.Cancel
                                left = FocusRequester.Cancel; right = refresh
                            }, actionEnabled = dialog.canRemove, reserveCheckSpace = true)
                }
                if (series != null) {
                    if (state.accountActions) Spacer(Modifier.fillMaxWidth().height(d.focusBorderWidth).background(c.surfaceVariant))
                    ThemeButton(stringResource(SharedR.string.series_clear_cache), {
                        onDismiss()
                        series.clearCacheAndReload()
                    }, Modifier.fillMaxWidth().height(d.headerButtonSize).focusRequester(clearCache)
                        .onFocusChanged { if (it.isFocused) lastChoice = clearCache }
                        .focusProperties {
                            up = if (state.accountActions) delete else FocusRequester.Cancel
                            right = if (state.accountActions) refresh else FocusRequester.Cancel
                            left = FocusRequester.Cancel; down = FocusRequester.Cancel
                        }, actionEnabled = state.canClearCache(details),
                        loading = details?.refreshing == true, loadingLabel = stringResource(SharedR.string.series_refresh_busy))
                }
            }
        }
        LaunchedEffect(state.stage, state.loadingStatus, state.episodeConflict) {
            if (confirm) {
                repeat(2) { withFrameNanos { } }
                first.requestFocus()
            } else if (!initialFocusPlaced) {
                repeat(2) { withFrameNanos { } }
                if (!initialFocusPlaced) {
                    if (!state.accountActions && series != null) clearCache.requestFocus()
                    else if (state.loadingStatus) refresh.requestFocus()
                    else {
                        initialFocusPlaced = true
                        choices[state.status?.ordinal ?: 0].requestFocus()
                    }
                }
            }
        }
    }
}
