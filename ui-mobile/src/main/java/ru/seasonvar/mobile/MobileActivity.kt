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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Density
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import ru.seasonvar.tv.ui.settings.resolveAppearancePalette
import ru.seasonvar.tv.app.SeasonvarServices
import ru.seasonvar.tv.ui.account.AccountViewModel
import ru.seasonvar.tv.ui.account.MarkRemovalViewModel
import ru.seasonvar.tv.data.SeriesEntry
import ru.seasonvar.tv.data.playback.PlaybackResult
import ru.seasonvar.tv.ui.update.UpdateViewModel
import ru.seasonvar.tv.ui.settings.ConnectionCheckViewModel
import ru.seasonvar.tv.ui.settings.TranslationSettingsViewModel

class MobileActivity : ComponentActivity() {
    private val screen = MobileRoot(this)
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); screen.show() }
    override fun onResume() { super.onResume(); screen.resume() }
    override fun onPause() { screen.pause(); super.onPause() }
}

class MobileRoot(private val host: ComponentActivity) {
    private val services get() = host.application as SeasonvarServices
    private val model: MobileBrowseModel by host.viewModels {
        viewModelFactory { initializer { MobileBrowseModel(services) } }
    }
    private val account: AccountViewModel by host.viewModels {
        AccountViewModel.Factory(services.account, host.applicationContext)
    }

    private val connections: ConnectionCheckViewModel by host.viewModels {
        ConnectionCheckViewModel.Factory(services.networkSettings.configuration, services.pac, services::prepareNetwork)
    }
    private val translations: TranslationSettingsViewModel by host.viewModels {
        TranslationSettingsViewModel.Factory(services.translationCatalog, services.appSettings)
    }

    private val marks: MarkRemovalViewModel by host.viewModels {
        MarkRemovalViewModel.Factory(services.account, services.accountMarks, onRemoved = {})
    }

    private val update: UpdateViewModel by host.viewModels {
        UpdateViewModel.Factory(services.updates, ru.seasonvar.core.BuildConfig.VERSION_NAME)
    }

    private val playback = host.registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        model.onPlaybackFinished(PlaybackResult.read(result.data))
    }

    fun show() = with(host) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        setContent {
            val user by services.account.session.collectAsStateWithLifecycle()
            val accountState by account.state.collectAsStateWithLifecycle()
            val font by services.appSettings.fontSize.collectAsStateWithLifecycle()
            val density = LocalDensity.current
            val hidden by services.appSettings.hiddenSections.collectAsStateWithLifecycle()
            val details by model.details.state.collectAsStateWithLifecycle()
            LaunchedEffect(accountState.busy, user.version, model.tab, model.page, model.settings, details.entry?.id, hidden) {
                model.activate(user.user != null, accountState.busy)
            }
            CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale * font.scale)) {
                MobileTheme(services) {
                    val markState by marks.state.collectAsStateWithLifecycle()
                    MobileScreen(model, details, user, accountState, account, services, update,
                        onMarks = if (user.user != null) { entry, fromDetails -> marks.show(entry, fromDetails = fromDetails) } else null,
                        settingsScreen = { MobileSettings(services, user.user != null, connections, translations, model::openAccountSettings, model::openAbout) },
                        play = { episode -> model.playback(episode)?.let { playback.launch(MobilePlayerActivity.intent(this, it)) } })
                    MobileMarksDialog(markState, marks)
                    MobileHistoryClear(model.historyClear)
                }
            }
        }
    }

    fun pause() {
        model.search.rememberPendingQuery()
    }

    fun resume() {
        model.resume()
    }
}

@Composable
internal fun MobileTheme(services: SeasonvarServices, content: @Composable () -> Unit) {
    val theme by services.interfaceThemes.selected.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val palette = remember(context, configuration, theme) { resolveAppearancePalette(context, theme) }
    MaterialTheme(
        colorScheme = darkColorScheme(
            background = Color(palette.background), surface = Color(palette.surface),
            surfaceContainer = Color(palette.panel), surfaceVariant = Color(palette.inactiveSurface),
            primary = Color(palette.primary), onPrimary = Color(palette.onPrimary),
            secondaryContainer = Color(palette.inactiveSurface), onSecondaryContainer = Color(palette.text),
            onBackground = Color(palette.text), onSurface = Color(palette.text), onSurfaceVariant = Color(palette.secondaryText),
        ), content = { CompositionLocalProvider(LocalNeonTheme provides (theme.storageId == "neon"), content = content) },
    )
}

@Composable
private fun RefreshButton(enabled: Boolean, onClick: () -> Unit) {
    androidx.compose.material3.IconButton(onClick = onClick, enabled = enabled) {
        androidx.compose.material3.Icon(
            androidx.compose.ui.res.painterResource(R.drawable.ic_refresh), contentDescription = "Обновить"
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MobileScreen(model: MobileBrowseModel, details: ru.seasonvar.tv.ui.details.DetailsUiState, session: ru.seasonvar.tv.data.account.AccountSession,
    accountState: ru.seasonvar.tv.ui.account.AccountUiState, account: AccountViewModel, services: SeasonvarServices, update: UpdateViewModel, onMarks: ((SeriesEntry, Boolean) -> Unit)?, settingsScreen: @Composable () -> Unit, play: (String?) -> Unit) {
    val page = model.page
    val series = details.entry
    val reviews = model.reviews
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
    val listMarks: ((SeriesEntry) -> Unit)? = onMarks?.let { show -> { entry -> show(entry, false) } }
    val hasBack = settings || series != null || page != null
    BackHandler(hasBack || model.tab != MobileTab.HOME) { model.back() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(when {
                    model.settingsPage == MobileBrowseModel.SettingsPage.ACCOUNT -> androidx.compose.ui.res.stringResource(ru.seasonvar.core.R.string.account_title)
                    settings -> "Настройки"
                    reviews != null && series != null -> "Рецензии · " + series.title
                    series != null -> series.title
                    page != null -> page.title
                    model.tab == MobileTab.HOME -> "Seasonvar"
                    else -> model.tab.label
                }, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) },
                navigationIcon = {
                    if (hasBack) TextButton(onClick = { model.back() }) { Text("‹ Назад") }
                },
                actions = {
                    if (series != null && reviews == null && onMarks != null) {
                        MoreActionsButton(androidx.compose.ui.res.stringResource(ru.seasonvar.core.R.string.series_actions_menu)) {
                            model.markEntry()?.let { onMarks(it, true) }
                        }
                    }
                    if (!settings && series == null && reviews == null) {
                        if (page == null && model.tab == MobileTab.CATALOG) {
                            val catalog by model.catalog.state.collectAsStateWithLifecycle()
                            RefreshButton(!catalog.page.loading, model.catalog::refresh)
                        } else if (page != null && page != MobilePage.About) {
                            val feed by model.rows(page).collectAsStateWithLifecycle()
                            RefreshButton(!feed.loading) { model.reload(page) }
                        }
                    }
                    if (!hasBack) MoreActionsButton("Настройки", model::openSettings)
                },
            )
        },
        bottomBar = {
            if (!settings && page != MobilePage.About && series == null) NavigationBar {
                MobileTab.entries.forEach { tab ->
                    NavigationBarItem(selected = model.tab == tab, onClick = { model.selectTab(tab) },
                        icon = { Text(tab.icon, style = MaterialTheme.typography.titleLarge) }, label = { Text(tab.label) })
                }
            }
        },
    ) { padding ->
        NeonPage(Modifier.fillMaxSize().padding(padding)) {
            when {
                model.settingsPage == MobileBrowseModel.SettingsPage.ACCOUNT -> MobileAccount(session, accountState, account)
                settings -> settingsScreen()
                reviews != null -> MobileReviews(reviews)
                series != null -> holder.SaveableStateProvider("series-" + series.id) {
                    MobileSeries(details, model, play, showActors, showComments,
                        onEpisodeMarks = onMarks?.let { show -> { episode -> model.markEntry(episode)?.let { show(it, true) } } })
                }
                page == MobilePage.About -> MobileAbout(services, update)
                page != null -> holder.SaveableStateProvider("page-${model.actorDepth}-$page") {
                    MobileFeed(model, page, images, listMarks)
                }
                else -> holder.SaveableStateProvider(model.tab.name) {
                    when (model.tab) {
                        MobileTab.HOME -> MobileHome(model, homeGroups, listMarks)
                        MobileTab.CATALOG -> MobileCatalog(model, images, listMarks, session.user != null)
                        MobileTab.SEARCH -> MobileSearch(model, images, listMarks)
                        MobileTab.PERSONAL -> MobilePersonal(personalPages, session.user != null, model::openPage)
                    }
                }
            }
        }
    }
}
