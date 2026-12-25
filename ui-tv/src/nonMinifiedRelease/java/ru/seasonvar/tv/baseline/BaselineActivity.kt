package ru.seasonvar.tv.baseline

import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.ViewModelProvider
import ru.seasonvar.tv.data.*
import ru.seasonvar.tv.data.account.AccountSession
import ru.seasonvar.tv.data.account.AccountUser
import ru.seasonvar.tv.data.account.PersonalFeed
import ru.seasonvar.tv.ui.SeasonvarApp
import ru.seasonvar.tv.ui.catalog.CatalogLayout
import ru.seasonvar.tv.ui.catalog.CatalogUiState
import ru.seasonvar.tv.ui.details.SeriesDetailsViewModel
import ru.seasonvar.tv.ui.account.AccountUiState
import ru.seasonvar.tv.ui.navigation.PersonalStartPreview
import ru.seasonvar.tv.ui.navigation.Section
import ru.seasonvar.tv.ui.search.SearchUiState
import ru.seasonvar.tv.ui.settings.InterfaceTheme
import java.time.LocalDate
import java.util.Locale

class BaselineActivity : ComponentActivity() {
    private var accountConfirmed by mutableStateOf(false)
    private var connectionLost by mutableStateOf(false)

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if ((event.keyCode == KeyEvent.KEYCODE_F7 || event.keyCode == KeyEvent.KEYCODE_F8) &&
            intent.getBooleanExtra("cached_personal_start", false)) {
            if (event.action == KeyEvent.ACTION_UP) {
                if (event.keyCode == KeyEvent.KEYCODE_F7) connectionLost = true else accountConfirmed = true
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        check(
            android.os.Build.MODEL.contains("sdk", true) ||
                android.os.Build.HARDWARE.contains("ranchu", true),
        )
        check(packageName.endsWith(".baseline"))
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
        val theme = if (intent.getBooleanExtra("glass", false)) InterfaceTheme.GLASS else InterfaceTheme.CLASSIC
        val layout = if (intent.getBooleanExtra("grid", false)) CatalogLayout.GRID else CatalogLayout.STRIP
        val cachedStart = intent.getBooleanExtra("cached_personal_start", false)
        val startPage = if (intent.getBooleanExtra("search", false)) Section.TODAY else Section.TOP
        val rows = (1..250).map { index ->
            SeriesEntry(index.toString(), "https://seasonvar.ru/serial-$index-Fixture.html",
                "Карточка " + String.format(Locale.ROOT, "%03d", index), 1, "",
                "android.resource://$packageName/drawable/poster_placeholder?card=$index",
                previewDescription = "Описание для навигации Baseline Profile.")
        }
        val page = CatalogUiState(date = LocalDate.of(2026, 11, 16), entries = rows, loaded = true, loading = false)
        val details = ViewModelProvider(this, object : ViewModelProvider.Factory {
            override fun <T : androidx.lifecycle.ViewModel> create(modelClass: Class<T>): T {
                require(modelClass.isAssignableFrom(SeriesDetailsViewModel::class.java))
                @Suppress("UNCHECKED_CAST")
                return SeriesDetailsViewModel { entry ->
                    SeriesDetails(entry, entry.id, listOf("Описание карточки Baseline Profile."),
                        listOf("Год" to "2026"), emptyList(),
                        listOf(SeasonOption(entry.id, entry.url, "Сезон 1", 1)),
                        listOf(Translation("0", "Стандартный", (1..12).map { Episode(it.toString(), it.toString()) })), "0")
                } as T
            }
        })[SeriesDetailsViewModel::class.java]
        val preview = if (cachedStart) PersonalStartPreview(Section.RESUME, "12", page.copy(cached = true)) else null
        setContent {
            var layouts by remember { mutableStateOf(Section.entries.associateWith { layout }) }
            var search by remember {
                mutableStateOf(SearchUiState(recentQueries = listOf("Тестовый запрос"), showHistory = true, focusHistoryOnShow = true))
            }
            val waitingForAccount = cachedStart && !accountConfirmed
            val personalPages = when {
                waitingForAccount -> emptyMap()
                cachedStart -> remember {
                    mapOf(PersonalFeed.RESUME to page.copy(entries = rows.map {
                        it.copy(previewDescription = "Свежее описание для навигации Baseline Profile.")
                    }))
                }
                else -> remember { PersonalFeed.entries.associateWith { page } }
            }
            SeasonvarApp(PublicFeed.entries.associateWith { page }, {}, startPage = preview?.section ?: startPage,
                interfaceTheme = theme, imagePrefetchEnabled = true,
                searchState = search,
                onSearchRecall = { search = search.copy(query = it, results = page, showHistory = false, focusHistoryOnShow = false) },
                onSearchQuery = { search = search.copy(query = it, results = CatalogUiState(loading = false), showHistory = it.isBlank()) },
                catalogLayouts = layouts, onCatalogLayoutChange = { section, value -> layouts = layouts + (section to value) },
                accountSession = if (waitingForAccount) AccountSession()
                    else AccountSession(AccountUser(if (cachedStart) "12" else "fixture", "Проверка", null), 1),
                accountState = if (waitingForAccount && connectionLost)
                    AccountUiState(busy = false, recovering = true, cachedOwner = "12")
                else AccountUiState(busy = waitingForAccount, checkingSavedSession = waitingForAccount),
                personalStartPreview = preview,
                personalStates = personalPages, smartState = page,
                detailsModel = details, loadDescription = { SeriesDescription(listOf("Описание для навигации Baseline Profile.")) })
        }
    }
}
