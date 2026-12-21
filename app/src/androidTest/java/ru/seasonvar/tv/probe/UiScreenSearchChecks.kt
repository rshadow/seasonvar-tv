package ru.seasonvar.tv.probe

import android.os.Bundle
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.compose.runtime.mutableStateOf
import ru.seasonvar.core.R as SharedR
import ru.seasonvar.tv.R
import ru.seasonvar.tv.data.PublicFeed
import ru.seasonvar.tv.ui.SeasonvarApp
import ru.seasonvar.tv.ui.catalog.CatalogLayout
import ru.seasonvar.tv.ui.catalog.CatalogUiState
import ru.seasonvar.tv.ui.catalog.LoadFailure
import ru.seasonvar.tv.ui.navigation.Section
import ru.seasonvar.tv.ui.search.SearchUiState

/** Ответы выдаём вручную, чтобы проверить нажатия до и после загрузки без сети. */
internal fun UiScreensProbeSession.searchNavigation(fixture: UiScreensFixtures) {
    val history = listOf("Комедия", "Сериал")
    val search = mutableStateOf(SearchUiState(recentQueries = history))
    val layout = mutableStateOf(CatalogLayout.STRIP)
    var submissions = 0
    fun key(code: Int) { sendKeyDownUpSync(code); settle() }
    fun focused(node: AccessibilityNodeInfo? = uiAutomation.rootInActiveWindow): AccessibilityNodeInfo? {
        node ?: return null
        if (node.isFocused) return node
        for (index in 0 until node.childCount) focused(node.getChild(index))?.let { return it }
        return null
    }
    fun expect(label: String) = waitFor { find(focused(), label) != null }
    fun field(): AccessibilityNodeInfo {
        waitFor { focused()?.isEditable == true }
        check(uiAutomation.windows.none { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD })
        return checkNotNull(focused())
    }
    fun type(query: String) {
        check(field().performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, query)
        }))
        waitFor { search.value.query == query }
    }
    fun respond(results: CatalogUiState) {
        main { search.value = search.value.copy(results = results) }
        settle()
    }

    stage("search_history_reentry")
    render {
        SeasonvarApp(PublicFeed.entries.associateWith { fixture.catalog }, {}, startPage = Section.TODAY,
            searchState = search.value,
            onSearchSelected = { selected ->
                if (selected) search.value = search.value.copy(showHistory = true, focusHistoryOnShow = true)
            },
            onSearchRecall = { search.value = SearchUiState(query = it, results = fixture.catalog) },
            onSearchQuery = { search.value = SearchUiState(query = it, results = CatalogUiState()) },
            onSearchSubmit = {
                submissions++
                search.value = search.value.copy(results = CatalogUiState())
                search.value.query
            },
            catalogLayouts = mapOf(Section.SEARCH to layout.value),
            onCatalogLayoutChange = { _, value -> layout.value = value })
    }
    key(KeyEvent.KEYCODE_DPAD_UP)
    key(KeyEvent.KEYCODE_DPAD_CENTER)
    expect(history.first())
    check(uiAutomation.windows.none { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD })
    centered(text(R.string.search_history_clear))
    capture("search-history")
    key(KeyEvent.KEYCODE_DPAD_DOWN)
    for (exit in listOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_DPAD_LEFT)) {
        key(exit)
        expect(text(R.string.search_title))
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        expect(history.last())
    }
    key(KeyEvent.KEYCODE_DPAD_CENTER)
    expect(fixture.entry.title)

    stage("search_submit")
    key(KeyEvent.KEYCODE_DPAD_UP)
    type("Тест")
    key(KeyEvent.KEYCODE_ENTER)
    check(submissions == 1)
    stage("search_response")
    respond(fixture.catalog)
    expect(fixture.entry.title)
    capture("search-result")
    stage("search_layout_button")
    key(KeyEvent.KEYCODE_DPAD_UP)
    field()
    key(KeyEvent.KEYCODE_DPAD_RIGHT)
    expect(text(R.string.catalog_show_grid))
    key(KeyEvent.KEYCODE_DPAD_CENTER)
    check(layout.value == CatalogLayout.GRID)
    stage("search_grid")
    key(KeyEvent.KEYCODE_DPAD_LEFT)
    field()
    key(KeyEvent.KEYCODE_DPAD_DOWN)
    expect(fixture.entry.title)
    key(KeyEvent.KEYCODE_DPAD_UP)
    field()

    stage("search_retry")
    type("Ошибка")
    respond(CatalogUiState(loading = false, failure = LoadFailure.NETWORK))
    key(KeyEvent.KEYCODE_DPAD_DOWN)
    expect(text(SharedR.string.retry))
    capture("search-retry")
    key(KeyEvent.KEYCODE_DPAD_UP)
    field()
    key(KeyEvent.KEYCODE_DPAD_LEFT)
    expect(text(R.string.search_voice))
    key(KeyEvent.KEYCODE_DPAD_DOWN)
    expect(text(SharedR.string.retry))
    key(KeyEvent.KEYCODE_DPAD_CENTER)
    check(submissions == 2)
    respond(fixture.catalog)
    expect(fixture.entry.title)

    stage("search_cancel_focus")
    key(KeyEvent.KEYCODE_DPAD_UP)
    type("Первый запрос")
    key(KeyEvent.KEYCODE_ENTER)
    check(submissions == 3)
    type("Другой запрос")
    respond(fixture.catalog)
    field()
    type("Поздний ответ")
    key(KeyEvent.KEYCODE_ENTER)
    check(submissions == 4)
    key(KeyEvent.KEYCODE_BACK)
    respond(fixture.catalog)
    expect(text(R.string.search_title))
    check(focused()?.isEditable == false)
}
