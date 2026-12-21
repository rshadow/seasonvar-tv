package ru.seasonvar.tv.probe

import android.graphics.Rect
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
    val clearQuery = text(SharedR.string.search_clear_query)
    val search = mutableStateOf(SearchUiState(query = "Прежний текст", recentQueries = history))
    val layout = mutableStateOf(CatalogLayout.STRIP)
    var submissions = 0
    fun key(code: Int) { sendKeyDownUpSync(code); settle() }
    fun first(node: AccessibilityNodeInfo?, matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        node ?: return null
        if (matches(node)) return node
        for (index in 0 until node.childCount) first(node.getChild(index), matches)?.let { return it }
        return null
    }
    fun focused() = first(uiAutomation.rootInActiveWindow) { it.isFocused }
    var toolbarBounds: List<Rect>? = null
    fun checkToolbar() {
        val root = checkNotNull(uiAutomation.rootInActiveWindow)
        val input = checkNotNull(first(root) { it.isEditable })
        val layoutAction = if (layout.value == CatalogLayout.STRIP) R.string.catalog_show_grid else R.string.catalog_show_strip
        val labels = listOf(text(R.string.search_voice), clearQuery, text(layoutAction), text(R.string.refresh))
        val buttons = labels.map { label ->
            val icon = checkNotNull(find(root, label)) { "Missing search action: $label" }
            check(icon.isVisibleToUser) { "Hidden search action: $label" }
            // Сравниваем границы кнопки, так как значок обновления вращается при загрузке.
            checkNotNull(icon.parent)
        }
        val bounds = (listOf(input) + buttons).map { node -> Rect().also { node.getBoundsInScreen(it) } }
        check(toolbarBounds == null || toolbarBounds == bounds) { "Search controls moved: $toolbarBounds -> $bounds" }
        toolbarBounds = bounds
    }
    fun expect(label: String) = waitFor { find(focused(), label) != null }
    fun keyboardVisible() = uiAutomation.windows.any { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
    fun field(): AccessibilityNodeInfo {
        waitFor { focused()?.isEditable == true }
        check(!keyboardVisible())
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
    fun clearFromField() {
        val before = submissions
        key(KeyEvent.KEYCODE_DPAD_RIGHT)
        expect(clearQuery)
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        waitFor { search.value.query.isEmpty() && focused()?.isEditable == true }
        check(find(uiAutomation.rootInActiveWindow, history.first()) != null)
        check(search.value.recentQueries == history && submissions == before)
        if (keyboardVisible()) key(KeyEvent.KEYCODE_BACK)
        field()
        checkToolbar()
    }

    stage("search_history_reentry")
    render {
        SeasonvarApp(PublicFeed.entries.associateWith { fixture.catalog }, {}, startPage = Section.TODAY,
            searchState = search.value,
            onSearchSelected = { selected ->
                if (selected) search.value = search.value.copy(showHistory = true, focusHistoryOnShow = true)
            },
            onSearchRecall = { search.value = SearchUiState(query = it, results = fixture.catalog, recentQueries = history) },
            onSearchQuery = { search.value = SearchUiState(query = it, results = CatalogUiState(loading = it.isNotBlank()),
                recentQueries = history, showHistory = it.isBlank()) },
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
    check(!keyboardVisible())
    checkToolbar()
    centered(text(R.string.search_history_clear))
    capture("search-history")
    key(KeyEvent.KEYCODE_DPAD_DOWN)
    for (exit in listOf(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_DPAD_LEFT)) {
        key(exit)
        expect(text(R.string.search_title))
        key(KeyEvent.KEYCODE_DPAD_CENTER)
        expect(history.last())
    }
    stage("search_clear_in_history")
    key(KeyEvent.KEYCODE_DPAD_UP)
    key(KeyEvent.KEYCODE_DPAD_UP)
    field()
    clearFromField()
    stage("search_empty_controls")
    capture("search-empty")
    key(KeyEvent.KEYCODE_DPAD_RIGHT)
    expect(text(R.string.catalog_show_grid))
    key(KeyEvent.KEYCODE_DPAD_RIGHT)
    expect(text(R.string.catalog_show_grid))
    key(KeyEvent.KEYCODE_DPAD_DOWN)
    expect(history.first())
    key(KeyEvent.KEYCODE_DPAD_CENTER)
    expect(fixture.entry.title)

    stage("search_submit")
    key(KeyEvent.KEYCODE_DPAD_UP)
    type("Тест")
    key(KeyEvent.KEYCODE_ENTER)
    check(submissions == 1)
    checkToolbar()
    stage("search_response")
    respond(fixture.catalog)
    expect(fixture.entry.title)
    checkToolbar()
    capture("search-result")
    stage("search_rapid_focus")
    sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP)
    sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN)
    sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP)
    key(KeyEvent.KEYCODE_DPAD_RIGHT)
    expect(clearQuery)
    capture("search-clear")
    stage("search_layout_button")
    key(KeyEvent.KEYCODE_DPAD_RIGHT)
    expect(text(R.string.catalog_show_grid))
    key(KeyEvent.KEYCODE_DPAD_CENTER)
    check(layout.value == CatalogLayout.GRID)
    stage("search_grid")
    checkToolbar()
    key(KeyEvent.KEYCODE_DPAD_LEFT)
    expect(clearQuery)
    key(KeyEvent.KEYCODE_DPAD_LEFT)
    field()
    key(KeyEvent.KEYCODE_DPAD_DOWN)
    expect(fixture.entry.title)
    key(KeyEvent.KEYCODE_DPAD_UP)
    field()

    stage("search_cursor_end")
    key(KeyEvent.KEYCODE_MOVE_HOME)
    key(KeyEvent.KEYCODE_DEL)
    check(search.value.query == "Тест")
    key(KeyEvent.KEYCODE_DPAD_CENTER)
    key(KeyEvent.KEYCODE_DEL)
    check(search.value.query == "Тес")
    if (keyboardVisible()) key(KeyEvent.KEYCODE_BACK)
    field()

    stage("search_clear_query")
    clearFromField()

    stage("search_retry")
    type("Ошибка")
    respond(CatalogUiState(loading = false, failure = LoadFailure.NETWORK))
    checkToolbar()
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
