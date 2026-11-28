package ru.seasonvar.mobile

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import ru.seasonvar.tv.app.InterfaceMode
import ru.seasonvar.tv.app.InterfaceModeSettings
import ru.seasonvar.tv.data.account.AccountSession
import ru.seasonvar.tv.data.account.PersonalFeed
import ru.seasonvar.tv.ui.account.AccountFailure
import ru.seasonvar.tv.ui.account.AccountUiState
import ru.seasonvar.tv.ui.account.AccountViewModel

@Composable
internal fun MobilePersonal(model: MobileBrowseModel, session: AccountSession, state: AccountUiState, account: AccountViewModel) {
    val user = session.user
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        if (user != null) {
            Text(user.name, Modifier.padding(12.dp), style = MaterialTheme.typography.headlineSmall)
            ListLink("Продолжить") { model.openPage(MobilePage.Continue) }
            for (feed in PersonalFeed.entries) {
                val page = MobilePage.Personal(feed)
                ListLink(page.title) { model.openPage(page) }
            }
            var confirm by remember { mutableStateOf(false) }
            TextButton(onClick = { confirm = true }, enabled = !state.busy) { Text("Выйти из аккаунта") }
            if (confirm) AlertDialog(onDismissRequest = { confirm = false },
                title = { Text("Выйти из аккаунта?") },
                confirmButton = { TextButton(onClick = { confirm = false; account.logout() }) { Text("Выйти") } },
                dismissButton = { TextButton(onClick = { confirm = false }) { Text("Отмена") } })
        } else {
            val uri = LocalUriHandler.current
            var login by rememberSaveable { mutableStateOf("") }
            var password by remember { mutableStateOf("") }
            var browserError by remember { mutableStateOf(false) }
            if (state.busy) Loading()
            Text("Вход в Seasonvar", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(value = login, onValueChange = { login = it }, modifier = Modifier.fillMaxWidth(),
                label = { Text("Почта или логин") }, singleLine = true, enabled = !state.busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
            OutlinedTextField(value = password, onValueChange = { password = it }, modifier = Modifier.fillMaxWidth(),
                label = { Text("Пароль") }, singleLine = true, enabled = !state.busy,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            val failure = when (state.failure) {
                AccountFailure.CREDENTIALS -> "Проверьте логин и пароль."
                AccountFailure.EXPIRED -> "Сессия истекла. Войдите снова."
                AccountFailure.NETWORK, AccountFailure.HTTP -> "Не удалось подключиться к сайту."
                AccountFailure.MARKUP -> "Не удалось прочитать ответ сайта."
                AccountFailure.STORAGE -> "Не удалось восстановить или сохранить вход на устройстве."
                null -> null
            }
            failure?.let { Text(it, Modifier.padding(top = 10.dp), color = MaterialTheme.colorScheme.error) }
            Button(onClick = { account.login(login, password); password = "" },
                enabled = login.isNotBlank() && password.isNotEmpty() && !state.busy && !state.awaitingSessionStorageChoice,
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)) { Text("Войти") }
            Text("Нет аккаунта?", style = MaterialTheme.typography.titleLarge)
            Text("Заполните форму регистрации на сайте, откройте ссылку из письма и вернитесь в приложение.")
            TextButton(onClick = {
                browserError = runCatching { uri.openUri("https://seasonvar.ru/?mod=reg") }.isFailure
            }) { Text("Открыть seasonvar.ru") }
            if (browserError) Text("Откройте seasonvar.ru в браузере.")
            if (state.awaitingSessionStorageChoice) AlertDialog(
                onDismissRequest = { account.chooseSessionStorage(false) },
                title = { Text("Запомнить вход?") },
                text = { Text("Шифрование недоступно. Можно войти до закрытия приложения или сохранить вход на устройстве без шифрования.") },
                confirmButton = { TextButton(onClick = { account.chooseSessionStorage(true) }) { Text("Запомнить вход") } },
                dismissButton = { TextButton(onClick = { account.chooseSessionStorage(false) }) { Text("Только сейчас") } },
            )
        }
    }
}

@Composable
internal fun MobileSettings() {
    val context = LocalContext.current
    var mode by remember { mutableStateOf(InterfaceModeSettings.read(context)) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text("Интерфейс", style = MaterialTheme.typography.titleLarge)
        Text("Выберите интерфейс для этого устройства.", Modifier.padding(bottom = 8.dp))
        for ((choice, label) in listOf(InterfaceMode.AUTOMATIC to "Автоматически", InterfaceMode.TELEVISION to "Телевизор",
            InterfaceMode.MOBILE to "Телефон и планшет")) {
            Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).selectable(
                selected = mode == choice, role = Role.RadioButton,
                onClick = { mode = choice; InterfaceModeSettings.change(context, choice) }
            ), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = mode == choice, onClick = null, modifier = Modifier.padding(horizontal = 12.dp))
                Text(label)
            }
        }
    }
}
