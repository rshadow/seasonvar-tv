package ru.seasonvar.tv.ui.account

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.seasonvar.tv.data.SiteHttpException
import ru.seasonvar.tv.data.account.*
import java.io.IOException

enum class AccountFailure { CREDENTIALS, EXPIRED, NETWORK, HTTP, MARKUP, STORAGE }
data class AccountUiState(val busy: Boolean = true, val failure: AccountFailure? = null, val storageFailureCode: String? = null,
    val awaitingSessionStorageChoice: Boolean = false, val checkingSavedSession: Boolean = false,
    val recovering: Boolean = false, val cachedOwner: String? = null) {
    fun withCurrentOwner(owner: String?) =
        if (cachedOwner != null && cachedOwner != owner) copy(cachedOwner = null) else this

    fun previewOwner(account: AccountSession): String? =
        cachedOwner?.takeIf { recovering && !account.expired && account.user == null && account.version == 0L }
}

class AccountViewModel(private val repository: AccountRepository, private val context: Context? = null,
    private val retrySignals: Flow<Unit> = recoverySignals(context)) : ViewModel() {
    private val mutableState = MutableStateFlow(AccountUiState())
    val state = mutableState.asStateFlow()
    private var job: Job? = null
    private var pendingLogin: AccountRepository.PendingLogin? = null
    init { restore() }
    fun restore() = work(SessionOperation.RESTORE) { repository.restore(); null }
    fun login(login: String, password: String) = work(SessionOperation.SAVE) { repository.login(login, password) }
    fun logout() = work { repository.logout(); null }

    fun chooseSessionStorage(remember: Boolean) {
        val login = pendingLogin ?: return
        work(SessionOperation.SAVE) { repository.finishLogin(login, remember); null }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun work(sessionOperation: SessionOperation? = null, action: suspend () -> AccountRepository.PendingLogin?) {
        job?.cancel()
        pendingLogin = null
        val restoring = sessionOperation == SessionOperation.RESTORE
        mutableState.value = if (restoring) mutableState.value.copy(busy = true, checkingSavedSession = true,
            awaitingSessionStorageChoice = false) else AccountUiState()
        job = viewModelScope.launch {
            attempt(sessionOperation, action)
            if (!mutableState.value.recovering) return@launch
            // Both interfaces collect state with lifecycle. Only retry GET /resume while visible.
            mutableState.subscriptionCount.map { it > 0 }.distinctUntilChanged()
                .flatMapLatest { visible -> if (visible) retrySignals else emptyFlow() }
                .conflate().first {
                    if (mutableState.subscriptionCount.value > 0) attempt(SessionOperation.RESTORE) { repository.restore(); null }
                    !mutableState.value.recovering
                }
        }
    }

    private suspend fun attempt(operation: SessionOperation?, action: suspend () -> AccountRepository.PendingLogin?) {
        try {
            val pending = action()
            currentCoroutineContext().ensureActive()
            recordFailure(operation, pending?.failure)
            pendingLogin = pending
            mutableState.value = AccountUiState(busy = false, awaitingSessionStorageChoice = pending != null)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            val storageError = e as? SessionStorageException
            recordFailure(operation, storageError)
            val failure = when (e) {
                is LoginRejectedException -> AccountFailure.CREDENTIALS
                is SessionExpiredException -> AccountFailure.EXPIRED
                is SiteHttpException -> AccountFailure.HTTP
                is IOException -> AccountFailure.NETWORK
                is SessionStorageException -> AccountFailure.STORAGE
                else -> AccountFailure.MARKUP
            }
            val recover = operation == SessionOperation.RESTORE &&
                failure in setOf(AccountFailure.NETWORK, AccountFailure.HTTP, AccountFailure.MARKUP) &&
                repository.hasSavedSession()
            mutableState.value = AccountUiState(false, failure, storageError?.diagnostic?.code,
                recovering = recover, cachedOwner = if (recover) repository.startupOwner() else null)
        }
    }

    private suspend fun recordFailure(operation: SessionOperation?, error: SessionStorageException?) {
        val failure = error?.diagnostic ?: return
        if (context != null && operation != null) withContext(Dispatchers.IO) {
            SessionDiagnosticHistory.record(context, SessionDiagnosticRecord(operation, failure))
        }
    }
    class Factory(private val repository: AccountRepository, private val context: Context) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(AccountViewModel::class.java))
            @Suppress("UNCHECKED_CAST") return AccountViewModel(repository, context.applicationContext) as T
        }
    }
}
