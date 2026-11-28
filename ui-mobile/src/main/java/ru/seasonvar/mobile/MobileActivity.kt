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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import ru.seasonvar.tv.app.AppearancePalette
import ru.seasonvar.tv.app.SeasonvarServices
import ru.seasonvar.tv.ui.account.AccountViewModel
import ru.seasonvar.tv.ui.settings.ConnectionCheckViewModel
import ru.seasonvar.tv.ui.settings.TranslationSettingsViewModel

class MobileActivity : ComponentActivity() {
    private val services get() = application as SeasonvarServices
    private val model: MobileBrowseModel by viewModels {
        viewModelFactory { initializer { MobileBrowseModel(services) } }
    }
    private val account: AccountViewModel by viewModels {
        AccountViewModel.Factory(services.account, applicationContext)
    }

    private val connections: ConnectionCheckViewModel by viewModels {
        ConnectionCheckViewModel.Factory(services.networkSettings.configuration, services.pac, services::prepareNetwork)
    }
    private val translations: TranslationSettingsViewModel by viewModels {
        TranslationSettingsViewModel.Factory(services.translationCatalog, services.appSettings)
    }

    private val playback = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        model.refreshResume(result.data?.getStringExtra("season"))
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
            val font by services.appSettings.fontSize.collectAsStateWithLifecycle()
            val density = LocalDensity.current
            LaunchedEffect(accountState.busy) {
                if (!accountState.busy) model.initialize(user.user != null)
            }
            CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale * font.scale)) {
                MobileTheme(services) {
                    MobileScreen(model, user, accountState, account, services,
                        settingsScreen = { MobileSettings(services, user.user != null, connections, translations) },
                        play = { episode -> model.playback(episode)?.let { playback.launch(MobilePlayerActivity.intent(this, it)) } })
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
internal fun MobileTheme(services: SeasonvarServices, content: @Composable () -> Unit) {
    val appearance = remember(services) { services.appearance }
    val initial = remember(services) { services.currentAppearance() }
    val palette by appearance.collectAsStateWithLifecycle(initialValue = initial)
    CompositionLocalProvider(LocalAppearance provides palette) {
        MaterialTheme(
            colorScheme = darkColorScheme(
                background = Color(palette.background), surface = Color(palette.surface),
                surfaceContainer = Color(palette.panel), surfaceVariant = Color(palette.inactiveSurface),
                primary = Color(palette.primary), onPrimary = Color(palette.onPrimary),
                secondaryContainer = Color(palette.inactiveSurface), onSecondaryContainer = Color(palette.text),
                onBackground = Color(palette.text), onSurface = Color(palette.text), onSurfaceVariant = Color(palette.secondaryText),
            ), content = content,
        )
    }
}

internal val LocalAppearance = androidx.compose.runtime.staticCompositionLocalOf<AppearancePalette> { error("Mobile theme is unavailable") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MobileScreen(model: MobileBrowseModel, session: ru.seasonvar.tv.data.account.AccountSession,
    accountState: ru.seasonvar.tv.ui.account.AccountUiState, account: AccountViewModel, services: SeasonvarServices, settingsScreen: @Composable () -> Unit, play: (String?) -> Unit) {
    val page = model.page
    val series = model.series
    val settings = model.settings
    val holder = rememberSaveableStateHolder()
    val order by services.appSettings.menuOrder.collectAsStateWithLifecycle()
    val hidden by services.appSettings.hiddenSections.collectAsStateWithLifecycle()
    val groups = ru.seasonvar.tv.ui.navigation.Section.menuGroups(session.user != null, hidden, order)
    val homeGroups = groups.filter { (group, _) -> group == ru.seasonvar.tv.ui.navigation.MenuGroup.CATALOG || group == ru.seasonvar.tv.ui.navigation.MenuGroup.SMART }
    val personalPages = groups.flatMap { it.second }.filter { it.requiresAccount }.mapNotNull { it.mobilePage() }
    val showActors by services.appSettings.showActors.collectAsStateWithLifecycle()
    val showComments by services.appSettings.showComments.collectAsStateWithLifecycle()
    val images by services.appSettings.imagePrefetchEnabled.collectAsStateWithLifecycle()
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
                settings -> settingsScreen()
                series != null -> holder.SaveableStateProvider("series-" + series.entry.id) {
                    MobileSeries(series, model, play, showActors, showComments)
                }
                page != null -> holder.SaveableStateProvider("page-" + page.toString()) {
                    MobileList(model, page, prefetchImages = images)
                }
                else -> holder.SaveableStateProvider(model.tab.name) {
                    when (model.tab) {
                        MobileTab.HOME -> MobileHome(model, homeGroups)
                        MobileTab.CATALOG -> MobileCatalog(model, images)
                        MobileTab.SEARCH -> MobileSearch(model, images)
                        MobileTab.PERSONAL -> MobilePersonal(model, session, accountState, account, personalPages)
                    }
                }
            }
        }
    }
}
