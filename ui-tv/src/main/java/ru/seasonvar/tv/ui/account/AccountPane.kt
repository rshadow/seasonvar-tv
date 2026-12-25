package ru.seasonvar.tv.ui.account

import ru.seasonvar.core.R as SharedR
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.painterResource
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import ru.seasonvar.tv.R
import ru.seasonvar.tv.data.account.AccountSession
import ru.seasonvar.tv.data.account.AccountPremium
import ru.seasonvar.tv.ui.RemoteTextField
import ru.seasonvar.tv.ui.ThemeButton
import ru.seasonvar.tv.ui.ShortMessageEffect
import ru.seasonvar.tv.ui.showShortMessage
import ru.seasonvar.tv.ui.theme.SeasonvarTheme

@Composable
internal fun AccountPane(session: AccountSession, state: AccountUiState, menuFocus: FocusRequester,
    actionFocus: FocusRequester, onLogin: (String, String) -> Unit, onLogout: () -> Unit, onCheck: () -> Unit) {
    val d = SeasonvarTheme.dimensions
    val c = MaterialTheme.colorScheme
    val keyboard = LocalSoftwareKeyboardController.current
    val scope = rememberCoroutineScope()
    val loginFocus = remember { FocusRequester() }
    val passwordFocus = remember { FocusRequester() }
    val submitFocus = remember { FocusRequester() }
    val registrationFocus = remember { FocusRequester() }
    var login by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val context = LocalContext.current
    fun submit() {
        if (state.busy) return
        if (login.isBlank() || password.isEmpty()) { showShortMessage(context, SharedR.string.account_required); return }
        val submitted = password
        password = ""
        keyboard?.hide()
        submitFocus.requestFocus()
        onLogin(login, submitted)
    }
    LaunchedEffect(session.version) { login = ""; password = "" }
    LaunchedEffect(session.user?.id, state.busy, state.recovering, state.awaitingSessionStorageChoice) {
        if (session.user == null && !state.busy && !state.awaitingSessionStorageChoice && !state.recovering) {
            repeat(2) { withFrameNanos { } }
            loginFocus.requestFocus()
        }
    }
    DisposableEffect(Unit) { onDispose { password = ""; login = "" } }
    LaunchedEffect(Unit) { if (session.user != null && !state.busy && !state.recovering) onCheck() }
    Column(
        Modifier.fillMaxWidth().widthIn(max = d.dialogWidth).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(d.spacingMedium),
    ) {
        val user = session.user
        if (user == null && (state.recovering || state.checkingSavedSession)) {
            Text(stringResource(SharedR.string.account_title), style = MaterialTheme.typography.headlineSmall, color = c.onBackground)
            if (state.recovering) {
                Text(stringResource(SharedR.string.account_recovering), style = MaterialTheme.typography.titleLarge, color = c.onBackground)
                Text(stringResource(SharedR.string.account_recovering_hint), style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant)
                ThemeButton(stringResource(SharedR.string.account_check), onCheck,
                    Modifier.height(d.headerButtonSize).focusRequester(actionFocus).focusProperties { left = menuFocus },
                    loading = state.busy, loadingLabel = stringResource(SharedR.string.account_wait))
                ThemeButton(stringResource(SharedR.string.account_sign_out), onLogout,
                    Modifier.height(d.headerButtonSize).focusProperties { left = menuFocus })
            } else {
                Text(stringResource(SharedR.string.account_wait), style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant)
            }
            return@Column
        } else if (user == null) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(d.spacingExtraLarge),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(d.spacingMedium)) {
                    Text(stringResource(SharedR.string.account_title),
                        style = MaterialTheme.typography.headlineSmall, color = c.onBackground)
                    Text(stringResource(SharedR.string.account_login_hint),
                        style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant)
                    RemoteTextField(login, { login = it }, SharedR.string.account_login, false,
                        loginFocus, passwordFocus, menuFocus, state.busy, onNext = {
                            passwordFocus.requestFocus(); scope.launch { withFrameNanos { }; keyboard?.show() }
                        })
                    RemoteTextField(password, { password = it }, SharedR.string.account_password, true,
                        passwordFocus, submitFocus, menuFocus, state.busy, previous = loginFocus, onNext = ::submit)
                    ThemeButton(stringResource(if (state.busy) SharedR.string.account_wait else SharedR.string.account_sign_in), ::submit,
                        Modifier.height(d.headerButtonSize).focusRequester(submitFocus).focusProperties {
                            left = menuFocus
                            up = passwordFocus
                            right = registrationFocus
                        },
                        loading = state.busy, loadingLabel = stringResource(SharedR.string.account_wait))
                }
                RegistrationGuide(registrationFocus, submitFocus, Modifier.weight(1f))
            }
        } else {
            Text(stringResource(SharedR.string.account_title), style = MaterialTheme.typography.headlineSmall, color = c.onBackground)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(d.spacingLarge)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(d.spacingMedium)) {
                    Text(user.name, style = MaterialTheme.typography.titleLarge, color = c.onBackground)
                    Text(stringResource(R.string.account_signed_in_hint), style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant)
                    ThemeButton(stringResource(SharedR.string.account_sign_out), onLogout,
                        Modifier.height(d.headerButtonSize).focusRequester(actionFocus).focusProperties { left = menuFocus },
                        loading = state.busy, loadingLabel = stringResource(SharedR.string.account_wait))
                }
                val fallback = painterResource(R.drawable.ic_person)
                AsyncImage(
                    model = accountAvatarRequest(context, user, session.version),
                    contentDescription = stringResource(SharedR.string.account_avatar), contentScale = ContentScale.Crop,
                    placeholder = fallback, error = fallback, fallback = fallback,
                    modifier = Modifier.size(d.accountAvatarSize).clip(RoundedCornerShape(d.cardCornerRadius))
                        .background(c.surfaceVariant))
            }
            Column(Modifier.padding(top = d.spacingLarge), verticalArrangement = Arrangement.spacedBy(d.spacingMedium)) {
                val premiumText = accountPremiumText(context, user.premium)
                Text(premiumText, style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant)
                Text(if (user.premium is AccountPremium.Until) stringResource(SharedR.string.account_premium_hd_hint) else "",
                    style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant,
                    minLines = 1, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        }
        if (state.recovering) {
            Text(stringResource(SharedR.string.account_recovering), style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant)
        } else ShortMessageEffect(state.errorMessage(session)?.let { stringResource(it) })
        if (state.recovering || state.canCheckSession) {
            ThemeButton(stringResource(SharedR.string.account_check), onCheck,
                Modifier.height(d.headerButtonSize).focusProperties { left = menuFocus }, loading = state.busy)
        }
        state.storageFailureCode?.let {
            Text(stringResource(SharedR.string.account_storage_failure_code, it),
                style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant)
        }
    }
}

@Composable
private fun RegistrationGuide(focus: FocusRequester, signInFocus: FocusRequester, modifier: Modifier) {
    val d = SeasonvarTheme.dimensions
    val c = MaterialTheme.colorScheme
    val context = LocalContext.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(d.spacingMedium)) {
        Text(stringResource(SharedR.string.account_registration_title),
            style = MaterialTheme.typography.headlineSmall, color = c.onBackground)
        Column(verticalArrangement = Arrangement.spacedBy(d.spacingSmall)) {
            accountRegistrationSteps.forEachIndexed { index, step ->
                Row(horizontalArrangement = Arrangement.spacedBy(d.spacingSmall)) {
                    Text("${index + 1}.", style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant)
                    Text(stringResource(step), style = MaterialTheme.typography.bodyLarge, color = c.onSurfaceVariant)
                }
            }
        }
        ThemeButton(
            stringResource(SharedR.string.account_registration_open),
            onClick = {
                if (!openAccountRegistration(context)) showShortMessage(context, SharedR.string.account_registration_no_browser)
            },
            modifier = Modifier.height(d.headerButtonSize).focusRequester(focus)
                .focusProperties { left = signInFocus },
        )
    }
}
