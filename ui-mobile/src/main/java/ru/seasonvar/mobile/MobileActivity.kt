package ru.seasonvar.mobile

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import ru.seasonvar.tv.app.SeasonvarServices
import ru.seasonvar.tv.ui.account.AccountViewModel

class MobileActivity : ComponentActivity() {
    private val services get() = application as SeasonvarServices
    private val model: MobileBrowseModel by viewModels {
        viewModelFactory { initializer { MobileBrowseModel(services) } }
    }
    private val account: AccountViewModel by viewModels {
        AccountViewModel.Factory(services.account, applicationContext)
    }

    private val playback = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        model.refreshResume()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            val user by services.account.session.collectAsStateWithLifecycle()
            val accountState by account.state.collectAsStateWithLifecycle()
            MobileTheme {
                MobileScreen(model, user, accountState, account) { episode ->
                    model.playback(episode)?.let { playback.launch(MobilePlayerActivity.intent(this, it)) }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        services.accountMarks.retry()
    }
}

@Composable
internal fun MobileTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            background = Color(0xFF12151B), surface = Color(0xFF181D26),
            surfaceContainer = Color(0xFF212834), surfaceVariant = Color(0xFF293241),
            primary = Color(0xFFAFC6FF), onPrimary = Color(0xFF14274A),
            secondaryContainer = Color(0xFF253959), onSecondaryContainer = Color(0xFFDDE8FF),
            onSurface = Color(0xFFE8EDF6), onSurfaceVariant = Color(0xFFBDC9DB),
        ),
        content = content,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MobileScreen(model: MobileBrowseModel, session: ru.seasonvar.tv.data.account.AccountSession,
    accountState: ru.seasonvar.tv.ui.account.AccountUiState, account: AccountViewModel, play: (String?) -> Unit) {
    val page = model.page
    val series = model.series
    val settings = model.settings
    val holder = rememberSaveableStateHolder()
    val hasBack = settings || series != null || page != null
    BackHandler(hasBack || model.tab != MobileTab.HOME) { model.back() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(when {
                    settings -> "Настройки"
                    series != null -> series.entry.title
                    page != null -> page.title
                    model.tab == MobileTab.HOME -> "Seasonvar"
                    else -> model.tab.label
                }, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                navigationIcon = {
                    if (hasBack) TextButton(onClick = { model.back() }) { Text("‹ Назад") }
                },
                actions = {
                    if (!hasBack) TextButton(onClick = model::openSettings) { Text("Настройки") }
                },
            )
        },
        bottomBar = {
            if (!settings && series == null) NavigationBar {
                MobileTab.entries.forEach { tab ->
                    NavigationBarItem(selected = model.tab == tab, onClick = { model.selectTab(tab) },
                        icon = { Text(tab.icon, style = MaterialTheme.typography.titleLarge) }, label = { Text(tab.label) })
                }
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                settings -> MobileSettings()
                series != null -> holder.SaveableStateProvider("series-" + series.entry.id) {
                    MobileSeries(series, model, play)
                }
                page != null -> holder.SaveableStateProvider("page-" + page.toString()) {
                    MobileList(model, page)
                }
                else -> holder.SaveableStateProvider(model.tab.name) {
                    when (model.tab) {
                        MobileTab.HOME -> MobileHome(model, session.user != null)
                        MobileTab.CATALOG -> MobileCatalog(model)
                        MobileTab.SEARCH -> MobileSearch(model)
                        MobileTab.PERSONAL -> MobilePersonal(model, session, accountState, account)
                    }
                }
            }
        }
    }
}
