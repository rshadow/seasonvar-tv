package ru.seasonvar.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import coil.request.CachePolicy
import coil.request.ImageRequest
import ru.seasonvar.core.R
import ru.seasonvar.tv.data.account.AccountPremium
import ru.seasonvar.tv.data.account.AccountSession
import ru.seasonvar.tv.ui.account.AccountUiState
import ru.seasonvar.tv.ui.account.AccountViewModel
import ru.seasonvar.tv.ui.account.REGISTRATION_URL
import ru.seasonvar.tv.ui.account.canCheckSession
import ru.seasonvar.tv.ui.account.errorMessage
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
internal fun MobilePersonal(model: MobileBrowseModel, session: AccountSession, state: AccountUiState, account: AccountViewModel, pages: List<MobilePage>) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (session.user == null) MobileLogin(state, account, session.version)
        else MobileSignedIn(session, state, account, pages, model::openPage)
        state.errorMessage(session)?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
        if (state.canCheckSession) TextButton(onClick = account::restore, enabled = !state.busy) { Text(stringResource(R.string.account_check)) }
        state.storageFailureCode?.let { Text(stringResource(R.string.account_storage_failure_code, it)) }
    }
    if (state.awaitingSessionStorageChoice) AlertDialog(
        onDismissRequest = { account.chooseSessionStorage(false) },
        title = { Text(stringResource(R.string.account_storage_choice_title)) },
        text = { Text(stringResource(R.string.account_storage_choice_description)) },
        confirmButton = { TextButton(onClick = { account.chooseSessionStorage(true) }) { Text(stringResource(R.string.account_storage_remember)) } },
        dismissButton = { TextButton(onClick = { account.chooseSessionStorage(false) }) { Text(stringResource(R.string.account_storage_do_not_remember)) } },
    )
}

@Composable
private fun MobileLogin(state: AccountUiState, account: AccountViewModel, version: Long) {
    val keyboard = LocalSoftwareKeyboardController.current
    var login by remember(version) { mutableStateOf("") }
    var password by remember(version) { mutableStateOf("") }
    val canSubmit = login.isNotBlank() && password.isNotEmpty() && !state.busy && !state.awaitingSessionStorageChoice
    fun submit() {
        if (!canSubmit) return
        val submitted = password
        password = ""
        keyboard?.hide()
        account.login(login, submitted)
    }
    Text(stringResource(R.string.account_title), style = MaterialTheme.typography.headlineSmall)
    Text(stringResource(R.string.account_login_hint))
    OutlinedTextField(value = login, onValueChange = { login = it }, modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.account_login)) }, singleLine = true, enabled = !state.busy,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next))
    OutlinedTextField(value = password, onValueChange = { password = it }, modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(R.string.account_password)) }, singleLine = true, enabled = !state.busy,
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { submit() }))
    Button(onClick = ::submit, enabled = canSubmit, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(stringResource(if (state.busy) R.string.account_wait else R.string.account_sign_in))
    }
    MobileRegistration()
}

@Composable
private fun MobileRegistration() {
    val uri = LocalUriHandler.current
    var browserError by remember { mutableStateOf(false) }
    Text(stringResource(R.string.account_registration_title), style = MaterialTheme.typography.titleLarge)
    listOf(R.string.account_registration_step_form, R.string.account_registration_step_email, R.string.account_registration_step_sign_in)
        .forEachIndexed { index, step -> Text("${index + 1}. ${stringResource(step)}") }
    TextButton(onClick = { browserError = runCatching { uri.openUri(REGISTRATION_URL) }.isFailure }) {
        Text(stringResource(R.string.account_registration_open))
    }
    if (browserError) Text("Откройте seasonvar.ru в браузере и перейдите к регистрации.")
}

@Composable
private fun MobileSignedIn(session: AccountSession, state: AccountUiState, account: AccountViewModel,
    pages: List<MobilePage>, openPage: (MobilePage) -> Unit) {
    val user = checkNotNull(session.user)
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val avatar = remember(context, user.id, user.avatarUrl, session.version) {
                ImageRequest.Builder(context).data(user.avatarUrl).diskCachePolicy(CachePolicy.DISABLED)
                    .memoryCacheKey("account-pane-avatar-${user.id}-${session.version}-${user.avatarUrl}").build()
            }
            if (user.avatarUrl != null) AsyncImage(avatar, stringResource(R.string.account_avatar), contentScale = ContentScale.Crop,
                modifier = Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceVariant))
            Text(user.name, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall)
        }
        Text(when (val premium = user.premium) {
            is AccountPremium.Until -> stringResource(R.string.account_premium_until, premium.date.format(DateTimeFormatter.ofPattern("dd.MM.uuuu", Locale.ROOT)))
            AccountPremium.Inactive -> stringResource(R.string.account_premium_inactive)
            AccountPremium.Unknown -> stringResource(R.string.account_premium_unknown)
        })
        if (user.premium is AccountPremium.Until) Text(stringResource(R.string.account_premium_hd_hint))
        if (!state.canCheckSession) TextButton(onClick = account::restore, enabled = !state.busy) { Text(stringResource(R.string.account_check)) }
        for (page in pages) ListLink(page.title) { openPage(page) }
        var confirm by remember { mutableStateOf(false) }
        TextButton(onClick = { confirm = true }, enabled = !state.busy) { Text(stringResource(R.string.account_sign_out)) }
        if (confirm) AlertDialog(onDismissRequest = { confirm = false }, title = { Text("Выйти из аккаунта?") },
            confirmButton = { TextButton(onClick = { confirm = false; account.logout() }) { Text(stringResource(R.string.account_sign_out)) } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.proxy_cancel)) } })
    }
}
