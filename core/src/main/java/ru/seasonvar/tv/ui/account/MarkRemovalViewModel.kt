package ru.seasonvar.tv.ui.account

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import ru.seasonvar.tv.data.SeriesEntry
import ru.seasonvar.tv.data.account.*
import ru.seasonvar.tv.data.playback.AccountMarkWriter
import ru.seasonvar.tv.ui.catalog.LoadFailure

enum class RemovalStage { ACTIONS, CONFIRM, EPISODE_CONFIRM }
enum class MenuOrigin { LIST, SERIES, EPISODE }

data class MarkRemovalUiState(
    val entry: SeriesEntry? = null,
    val stage: RemovalStage = RemovalStage.ACTIONS,
    val visible: Boolean = false,
    val busy: Boolean = false,
    val failure: LoadFailure? = null,
    val status: AccountListStatus? = null,
    val loadingStatus: Boolean = false,
    val episodeMark: PlaybackMark? = null,
    val episodeConflict: PlaybackMarkSnapshot? = null,
    val origin: MenuOrigin = MenuOrigin.LIST,
    val accountActions: Boolean = true,
)

class MarkRemovalViewModel internal constructor(
    private val session: StateFlow<AccountSession>,
    private val remove: suspend (AccountListMark, Long) -> Unit,
    private val onRemoved: (AccountListMark) -> Unit,
    private val loadStatus: suspend (AccountListMark) -> AccountListStatus? = { null },
    private val changeStatus: suspend (SeriesEntry, AccountListStatus, Long) -> PlaybackMarkSnapshot = { _, _, _ -> throw UnsupportedOperationException() },
    private val onChanged: (AccountListMark, AccountListStatus) -> Unit = { _, _ -> },
    private val completeEpisode: suspend (PlaybackMark, Long, PlaybackMarkSnapshot?) -> Unit = { _, _, _ -> throw UnsupportedOperationException() },
) : ViewModel() {
    private val mutableState = MutableStateFlow(MarkRemovalUiState())
    val state = mutableState.asStateFlow()
    private var ownerVersion = -1L
    private var job: Job? = null
    init { viewModelScope.launch { session.collect { current ->
        if (state.value.entry != null && current.version != ownerVersion) {
            job?.cancel()
            mutableState.value = MarkRemovalUiState()
        }
    } } }

    fun show(entry: SeriesEntry, stage: RemovalStage = RemovalStage.ACTIONS, fromDetails: Boolean = false) =
        open(entry, stage, if (fromDetails) MenuOrigin.SERIES else MenuOrigin.LIST)

    fun showEpisodeActions(entry: SeriesEntry) = open(entry, RemovalStage.ACTIONS, MenuOrigin.EPISODE)

    private fun open(entry: SeriesEntry, stage: RemovalStage, origin: MenuOrigin) {
        val account = session.value
        val signedIn = account.user != null
        if (state.value.busy || stage == RemovalStage.CONFIRM && entry.accountListMark == null) return
        if (!signedIn && (origin != MenuOrigin.SERIES || stage != RemovalStage.ACTIONS)) return
        job?.cancel()
        ownerVersion = account.version
        val selection = entry.initialSelection
        val episodeLabel = selection.episodeLabel
        val translationId = selection.translationId
        val episodeMark = if (signedIn && origin != MenuOrigin.LIST && episodeLabel != null && translationId != null) {
            runCatching { PlaybackMark(entry.id, entry.url, episodeLabel, translationId, 0) }.getOrNull()
        } else null
        mutableState.value = MarkRemovalUiState(entry, stage, visible = true, episodeMark = episodeMark,
            origin = origin, accountActions = signedIn)
        if (signedIn && stage == RemovalStage.ACTIONS) loadCurrentStatus()
    }
    fun refreshStatus() {
        val current = state.value
        if (!current.accountActions || !current.visible || current.entry == null || current.loadingStatus || current.busy ||
            current.stage != RemovalStage.ACTIONS || session.value.version != ownerVersion) return
        loadCurrentStatus()
    }

    private fun loadCurrentStatus() {
        val current = state.value
        val entry = current.entry ?: return
        if (current.busy || session.value.version != ownerVersion) return
        job?.cancel()
        mutableState.value = current.copy(loadingStatus = true, failure = null)
        val version = ownerVersion
        job = viewModelScope.launch {
            try {
                val status = loadStatus(AccountListMark(entry.id, entry.url))
                ensureActive()
                if (session.value.version == version) mutableState.value = state.value.copy(
                    status = status, loadingStatus = false,
                    entry = entry.copy(accountListMark = if (status != null) AccountListMark(entry.id, entry.url) else null),
                )
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                ensureActive()
                if (session.value.version == version) mutableState.value = state.value.copy(loadingStatus = false, failure = LoadFailure.from(error, fallback = LoadFailure.MARKUP))
            }
        }
    }
    fun selectStatus(status: AccountListStatus) {
        val current = state.value
        val entry = current.entry ?: return
        if (!current.accountActions || current.busy || current.loadingStatus || current.stage != RemovalStage.ACTIONS || session.value.version != ownerVersion) return
        mutableState.value = current.copy(busy = true, failure = null)
        val version = ownerVersion
        job = viewModelScope.launch {
            try {
                changeStatus(entry, status, version)
                ensureActive()
                if (session.value.version != version) return@launch
                onChanged(AccountListMark(entry.id, entry.url), status)
                mutableState.value = MarkRemovalUiState()
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                ensureActive()
                if (session.value.version == version) mutableState.value = state.value.copy(busy = false, failure = LoadFailure.from(error, fallback = LoadFailure.MARKUP))
            }
        }
    }
    fun markEpisode() {
        if (state.value.stage == RemovalStage.ACTIONS) saveEpisode(confirmed = null)
    }

    private fun saveEpisode(confirmed: PlaybackMarkSnapshot?) {
        val current = state.value
        val mark = current.episodeMark ?: return
        if (!current.visible || current.busy || current.loadingStatus || session.value.version != ownerVersion) return
        mutableState.value = current.copy(busy = true, failure = null)
        val version = ownerVersion
        job = viewModelScope.launch {
            try {
                completeEpisode(mark, version, confirmed)
                ensureActive()
                if (session.value.version == version) mutableState.value = MarkRemovalUiState()
            } catch (error: EpisodeMarkConflict) {
                ensureActive()
                if (session.value.version == version) mutableState.value = state.value.copy(
                    stage = RemovalStage.EPISODE_CONFIRM, episodeConflict = error.current, busy = false,
                )
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                ensureActive()
                if (session.value.version == version) mutableState.value = state.value.copy(busy = false, failure = LoadFailure.from(error, fallback = LoadFailure.MARKUP))
            }
        }
    }

    fun ask() {
        val current = state.value
        if (!current.accountActions || current.busy || current.entry?.accountListMark == null || session.value.version != ownerVersion) return
        job?.cancel()
        mutableState.value = current.copy(stage = RemovalStage.CONFIRM, loadingStatus = false, failure = null)
    }
    fun dismiss() {
        if (!state.value.busy) job?.cancel()
        mutableState.value = if (state.value.busy) state.value.copy(visible = false) else MarkRemovalUiState()
    }
    fun confirm() {
        val current = state.value
        if (current.stage == RemovalStage.EPISODE_CONFIRM) {
            saveEpisode(confirmed = current.episodeConflict ?: return)
            return
        }
        val target = current.entry?.accountListMark ?: return
        if (current.busy || current.stage != RemovalStage.CONFIRM || session.value.version != ownerVersion) return
        mutableState.value = current.copy(busy = true, failure = null)
        val version = ownerVersion
        job = viewModelScope.launch {
            try {
                remove(target, version)
                ensureActive()
                if (session.value.version != version) return@launch
                onRemoved(target)
                mutableState.value = MarkRemovalUiState()
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                ensureActive()
                if (session.value.version == version) mutableState.value = state.value.copy(busy = false, failure = LoadFailure.from(error, fallback = LoadFailure.MARKUP))
            }
        }
    }
    class Factory(private val account: AccountRepository, private val writer: AccountMarkWriter,
        private val onRemoved: (AccountListMark) -> Unit, private val onChanged: (AccountListMark, AccountListStatus) -> Unit = { _, _ -> }) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(MarkRemovalViewModel::class.java))
            @Suppress("UNCHECKED_CAST")
            return MarkRemovalViewModel(account.session, writer::removeMark, onRemoved, account::listStatus,
                writer::setListStatus, onChanged, writer::completeEpisode) as T
        }
    }
}
