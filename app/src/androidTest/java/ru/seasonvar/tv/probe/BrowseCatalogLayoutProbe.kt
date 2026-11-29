package ru.seasonvar.tv.probe

import ru.seasonvar.core.R as SharedR

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityEvent
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModelStore
import kotlinx.coroutines.flow.MutableStateFlow
import ru.seasonvar.tv.R
import ru.seasonvar.tv.data.*
import ru.seasonvar.tv.data.account.FilterOption
import ru.seasonvar.tv.ui.SeasonvarApp
import ru.seasonvar.tv.ui.catalog.*
import ru.seasonvar.tv.ui.details.SeriesDetailsViewModel
import ru.seasonvar.tv.ui.navigation.Section
import ru.seasonvar.tv.ui.settings.InterfaceTheme
import java.io.File

internal object BrowseCatalogLayoutProbe {
    fun run(probe: Instrumentation, theme: InterfaceTheme) = with(probe) {
        val result = Bundle()
        val resetLabel = targetContext.getString(SharedR.string.catalog_reset_filters)
        var phase = "start"
        var activity: MarkMenuPreviewActivity? = null
        val store = ViewModelStore()
        val detailsModel = SeriesDetailsViewModel { entry ->
            SeriesDetails(entry, entry.id, listOf("Синтетическая карточка для проверки возврата фокуса."), emptyList(), emptyList(),
                listOf(SeasonOption(entry.id, entry.url, "Сезон 1", 1)),
                listOf(Translation("0", "Оригинал", listOf(Episode("1", "1")))), "0")
        }.also { store.put("details", it) }
        val artifacts = File(checkNotNull(targetContext.getExternalFilesDir("catalog-layout-probe")), "run-" + System.currentTimeMillis())
        val allEntries = (1..600).map {
            SeriesEntry(it.toString(), "https://seasonvar.ru/serial-$it-Test.html", "Сериал $it", 1, "",
                "android.resource://ru.seasonvar.tv/drawable/poster_placeholder")
        }
        var entries = ListParsingWindow.open(allEntries.asSequence())
        val options = CatalogFilterOptions(mapOf(
            "country" to listOf(FilterOption("all", "Любая страна"), FilterOption("Япония", "Япония")),
            "genres" to listOf(FilterOption("all", "Любой жанр"), FilterOption("1", "Комедия")),
            "year" to listOf(FilterOption("all", "Любой год"), FilterOption("2025", "2025")),
            "seasons" to listOf(FilterOption("all", "Любое число сезонов"), FilterOption("1", "1")),
            "rating" to listOf(FilterOption("all", "Любой рейтинг"), FilterOption("8", "8")),
            "voice" to listOf(FilterOption("all", "Любая озвучка"), FilterOption("Тест", "Тест")),
            "sort" to listOf(FilterOption("newest", "По добавлению"), FilterOption("name", "По названию")),
            "origin" to listOf(FilterOption("", "Все"), FilterOption("rus", "Отечественные"), FilterOption("eng", "Зарубежные")),
            "ratingSource" to listOf(FilterOption("kp", "КиноПоиск"), FilterOption("imdb", "IMDb")),
        ) + listOf("yearOp", "seasonsOp", "ratingOp").associateWith { listOf(FilterOption("=", "Равно"), FilterOption(">", "Больше"), FilterOption("<", "Меньше")) })
        val controller = object : BrowseCatalogController {
            override val state = MutableStateFlow(BrowseCatalogState(CatalogUiState(entries = entries, loaded = true, loading = false), options))
            var applied = 0; var resets = 0
            var fail = false
            override fun activate() = Unit
            private fun replace(filters: CatalogFilters) {
                val filtered = allEntries.filter { filters["country"] == "all" || it.id.toInt() <= 500 }
                val ordered = if (filters["sort"] == "name") filtered.sortedBy { it.title } else filtered
                entries.window?.close()
                entries = ListParsingWindow.open(ordered.asSequence())
                state.value = state.value.copy(page = CatalogUiState(entries = entries, loaded = true, loading = false),
                    applied = filters)
            }
            override fun refresh() = replace(state.value.applied)
            override fun choose(key: String, value: String) { state.value = state.value.copy(draft = state.value.draft.with(key, value)) }
            override fun apply() {
                applied++
                if (fail) state.value = state.value.copy(page = state.value.page.copy(failure = LoadFailure.NETWORK))
                else replace(state.value.draft)
            }
            override fun reset() { resets++; state.value = state.value.copy(draft = CatalogFilters()); replace(CatalogFilters()) }
        }
        fun main(block: () -> Unit) = runOnMainSync(block)
        fun settle() { waitForIdleSync(); if (android.os.Build.VERSION.SDK_INT >= 33) uiAutomation.clearCache() }
        fun find(node: AccessibilityNodeInfo?, text: String): AccessibilityNodeInfo? {
            node ?: return null
            if (node.text?.toString()?.lineSequence()?.any { it == text } == true || node.contentDescription?.toString() == text) return node
            for (i in 0 until node.childCount) find(node.getChild(i), text)?.let { return it }
            return null
        }
        fun control(text: String): AccessibilityNodeInfo? {
            fun search(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                node ?: return null
                if (node.text?.toString()?.lineSequence()?.any { it == text } == true || node.contentDescription?.toString() == text) {
                    var candidate: AccessibilityNodeInfo = node
                    while (!candidate.isClickable && !candidate.isFocusable) candidate = candidate.parent ?: break
                    if (candidate.isClickable || candidate.isFocusable) return candidate
                }
                for (i in 0 until node.childCount) search(node.getChild(i))?.let { return it }
                return null
            }
            return search(uiAutomation.rootInActiveWindow)
        }
        fun waitFor(predicate: () -> Boolean) {
            val deadline = SystemClock.elapsedRealtime() + 10000
            while (!predicate()) {
                check(SystemClock.elapsedRealtime() < deadline) { "Timed out" }
                Thread.sleep(25)
                if (android.os.Build.VERSION.SDK_INT >= 33) uiAutomation.clearCache()
            }
        }
        fun key(code: Int) { sendKeyDownUpSync(code); settle() }
        fun focused(text: String) = control(text)?.isFocused == true
        fun capture(name: String) {
            check(artifacts.isDirectory || artifacts.mkdirs())
            val image = checkNotNull(uiAutomation.takeScreenshot())
            File(artifacts, "$name.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }; image.recycle()
        }
        fun stage(name: String) { phase = name; sendStatus(Activity.RESULT_OK, Bundle().apply { putString("phase", name) }) }
        try {
            check(android.os.Build.MODEL.contains("sdk", true) || android.os.Build.FINGERPRINT.contains("generic"))
            activity = startActivitySync(Intent(targetContext, MarkMenuPreviewActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MarkMenuPreviewActivity
            main { activity.setContent { SeasonvarApp(PublicFeed.entries.associateWith {
                CatalogUiState(entries = entries.take(1), loaded = true, loading = false)
            }, {}, browseCatalog = controller, detailsModel = detailsModel, hiddenSections = Section.catalogPages.toSet() - Section.TODAY,
                interfaceTheme = theme,
                loadDescription = { SeriesDescription(listOf("Описание выделенного сериала остаётся под фильтрами и над общим списком карточек.")) }) } }
            stage("open_catalog")
            waitFor { focused(targetContext.getString(R.string.today_title)) }
            key(KeyEvent.KEYCODE_DPAD_UP); key(KeyEvent.KEYCODE_DPAD_RIGHT); key(KeyEvent.KEYCODE_DPAD_CENTER)
            waitFor { focused("Страна") }; capture("catalog")
            ButtonAlignmentChecks.centered(this, "Страна"); ButtonAlignmentChecks.centered(this, "Применить")
            fun bounds(label: String) = Rect().also { checkNotNull(control(label)).getBoundsInScreen(it) }
            val rating = bounds("Рейтинг")
            val apply = bounds("Применить")
            val reset = bounds(resetLabel)
            check(rating.centerX() == apply.centerX() && rating.bottom <= apply.top)
            check(apply.top == reset.top && apply.bottom == reset.bottom && apply.right <= reset.left)
            check(reset.width() == reset.height() && reset.width() < apply.width())
            waitFor { find(uiAutomation.rootInActiveWindow, "Описание выделенного сериала остаётся под фильтрами и над общим списком карточек.") != null }
            stage("country_dialog")
            key(KeyEvent.KEYCODE_DPAD_CENTER); waitFor { control("Назад") != null && focused("Страна") }
            stage("country_options")
            key(KeyEvent.KEYCODE_DPAD_CENTER); waitFor { focused("Любая страна") }
            key(KeyEvent.KEYCODE_DPAD_DOWN); waitFor { focused("Япония") }
            key(KeyEvent.KEYCODE_DPAD_CENTER); waitFor { focused("Страна") }
            key(KeyEvent.KEYCODE_BACK); waitFor { focused("Страна: Япония") }; capture("country_selected")
            check(controller.state.value.applied["country"] == "all")
            key(KeyEvent.KEYCODE_DPAD_DOWN); waitFor { focused("Озвучка") }
            repeat(4) { key(KeyEvent.KEYCODE_DPAD_RIGHT) }; waitFor { focused("Применить") }
            key(KeyEvent.KEYCODE_DPAD_CENTER); check(controller.applied == 1)
            key(KeyEvent.KEYCODE_DPAD_RIGHT); waitFor { focused(resetLabel) }; capture("reset_focused")
            key(KeyEvent.KEYCODE_DPAD_CENTER); check(controller.resets == 1); check(controller.state.value.applied["country"] == "all")
            stage("filter_dialogs")
            key(KeyEvent.KEYCODE_DPAD_UP)
            for ((index, name) in listOf("Рейтинг", "Сезоны", "Год", "Жанр").withIndex()) {
                stage(listOf("rating", "seasons", "year", "genres")[index])
                waitFor { focused(name) }; key(KeyEvent.KEYCODE_DPAD_CENTER);
                waitFor { focused(if (index == 0) "Источник рейтинга" else if (index == 3) "Комедия" else name) }
                capture("dialog_" + index)
                key(KeyEvent.KEYCODE_BACK); waitFor { control("Назад") == null && focused(name) }; key(KeyEvent.KEYCODE_DPAD_LEFT)
            }
            stage("window_navigation")
            key(KeyEvent.KEYCODE_DPAD_DOWN); key(KeyEvent.KEYCODE_DPAD_DOWN)
            stage("first_card")
            waitFor { focused("Сериал 1") }
            val headerBounds = Rect().also { checkNotNull(control("Применить")).getBoundsInScreen(it) }
            val originalBounds = Rect().also { checkNotNull(control("Сериал 1")).getBoundsInScreen(it) }
            repeat(199) { key(KeyEvent.KEYCODE_DPAD_RIGHT) }
            stage("next_batch")
            waitFor { entries.window!!.state.value.entries.size == 500 }; capture("second_batch")
            val newHeaderBounds = Rect().also { checkNotNull(control("Применить")).getBoundsInScreen(it) }
            val nextCardBounds = Rect().also { checkNotNull(control("Сериал 200")).getBoundsInScreen(it) }
            check(headerBounds == newHeaderBounds && originalBounds.height() == nextCardBounds.height())
            key(KeyEvent.KEYCODE_DPAD_UP); waitFor { focused("Озвучка") }
            stage("return_card")
            key(KeyEvent.KEYCODE_DPAD_DOWN); waitFor { focused("Сериал 200") }
            stage("details_return")
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            waitFor {
                val details = detailsModel.state.value
                details.entry?.id == "200" && details.canPlay && focused(targetContext.getString(R.string.details_watch))
            }
            val searchFocusEvents = java.util.concurrent.atomic.AtomicInteger()
            uiAutomation.setOnAccessibilityEventListener { event ->
                if (event.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED &&
                    find(event.source, targetContext.getString(R.string.search_title)) != null) searchFocusEvents.incrementAndGet()
            }
            key(KeyEvent.KEYCODE_BACK); waitFor { focused("Сериал 200") }
            uiAutomation.setOnAccessibilityEventListener(null)
            check(searchFocusEvents.get() == 0) { "Search focused during details return" }
            capture("details_return")
            key(KeyEvent.KEYCODE_BACK); waitFor { focused("Каталог") }
            stage("return_catalog")
            key(KeyEvent.KEYCODE_DPAD_CENTER); waitFor { focused("Страна") }
            key(KeyEvent.KEYCODE_DPAD_DOWN); key(KeyEvent.KEYCODE_DPAD_DOWN); waitFor { focused("Сериал 200") }
            stage("sort_resets_selection")
            key(KeyEvent.KEYCODE_DPAD_UP); waitFor { focused("Озвучка") }
            repeat(3) { key(KeyEvent.KEYCODE_DPAD_RIGHT) }; waitFor { focused("По добавлению") }
            key(KeyEvent.KEYCODE_DPAD_CENTER); waitFor { control("Назад") != null && focused("По добавлению") }
            key(KeyEvent.KEYCODE_DPAD_DOWN); waitFor { focused("По названию") }
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            waitFor { control("Назад") == null && focused("По названию") }
            stage("return_from_sort_dialog")
            key(KeyEvent.KEYCODE_DPAD_DOWN); waitFor { focused("Сериал 200") }
            key(KeyEvent.KEYCODE_DPAD_UP); waitFor { focused("По названию") }
            key(KeyEvent.KEYCODE_DPAD_RIGHT)
            waitFor { focused("Применить") }; key(KeyEvent.KEYCODE_DPAD_CENTER)
            waitFor { controller.state.value.applied["sort"] == "name" && control("Сериал 1") != null }
            check(entries.window!!.state.value.entries.size == 250)
            key(KeyEvent.KEYCODE_DPAD_DOWN); waitFor { focused("Сериал 1") }; capture("sort_reset")
            key(KeyEvent.KEYCODE_DPAD_RIGHT); waitFor { focused("Сериал 10") }

            stage("filter_resets_selection")
            key(KeyEvent.KEYCODE_DPAD_UP); waitFor { focused("Применить") }
            key(KeyEvent.KEYCODE_DPAD_UP); waitFor { focused("Рейтинг") }
            repeat(4) { key(KeyEvent.KEYCODE_DPAD_LEFT) }; waitFor { focused("Страна") }
            key(KeyEvent.KEYCODE_DPAD_CENTER); waitFor { control("Назад") != null && focused("Страна") }
            key(KeyEvent.KEYCODE_DPAD_CENTER); waitFor { focused("Любая страна") }
            key(KeyEvent.KEYCODE_DPAD_DOWN); key(KeyEvent.KEYCODE_DPAD_CENTER); key(KeyEvent.KEYCODE_BACK)
            waitFor { control("Назад") == null && focused("Страна: Япония") }
            key(KeyEvent.KEYCODE_DPAD_DOWN); key(KeyEvent.KEYCODE_DPAD_DOWN); waitFor { focused("Сериал 10") }
            key(KeyEvent.KEYCODE_DPAD_UP); waitFor { focused("Озвучка") }
            repeat(4) { key(KeyEvent.KEYCODE_DPAD_RIGHT) }; waitFor { focused("Применить") }
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            waitFor { controller.state.value.applied["country"] == "Япония" }
            key(KeyEvent.KEYCODE_DPAD_DOWN); waitFor { focused("Сериал 1") }; capture("filter_reset")
            key(KeyEvent.KEYCODE_DPAD_RIGHT); waitFor { focused("Сериал 10") }

            stage("reset_resets_selection")
            key(KeyEvent.KEYCODE_DPAD_UP); waitFor { focused("Применить") }
            key(KeyEvent.KEYCODE_DPAD_RIGHT); waitFor { focused(resetLabel) }; key(KeyEvent.KEYCODE_DPAD_CENTER)
            key(KeyEvent.KEYCODE_DPAD_DOWN); waitFor { focused("Сериал 1") }; capture("defaults_reset")
            key(KeyEvent.KEYCODE_DPAD_RIGHT); waitFor { focused("Сериал 2") }

            stage("refresh_and_failure_preserve_selection")
            main { controller.refresh() }; waitFor { focused("Сериал 2") }
            key(KeyEvent.KEYCODE_DPAD_UP); waitFor { focused(resetLabel) }
            key(KeyEvent.KEYCODE_DPAD_LEFT); waitFor { focused("Применить") }
            main { controller.choose("year", "2025"); controller.fail = true }
            settle()
            waitFor { control("Год: =2025") != null && control("Применить")?.isEnabled == true }
            stage("apply_failure")
            key(KeyEvent.KEYCODE_DPAD_CENTER)
            waitFor { controller.state.value.page.failure == LoadFailure.NETWORK }
            stage("return_after_failure")
            key(KeyEvent.KEYCODE_DPAD_DOWN); waitFor { focused("Сериал 2") }
            result.putBoolean("sort_reset", true); result.putBoolean("filter_reset", true)
            result.putBoolean("defaults_reset", true); result.putBoolean("refresh_failure_preserved", true)
            result.putBoolean("window_bounded", true); result.putBoolean("focus_preserved", true)
            result.putBoolean("geometry_stable", true); result.putBoolean("text_centered", true)
            result.putBoolean("fixture_only", true); result.putBoolean("script_success", true)
            result.putString("artifacts", artifacts.absolutePath); finish(Activity.RESULT_OK, result)
        } catch (error: Throwable) {
            result.putBoolean("script_success", false); result.putString("failure_type", error.javaClass.simpleName)
            result.putString("failure_phase", phase)
            result.putString("failure_detail", "applied:${controller.applied}/failure:${controller.state.value.page.failure}/changed:${controller.state.value.changed}")
            result.putString("failure_line", error.stackTrace.firstOrNull { it.fileName == "BrowseCatalogLayoutProbe.kt" }?.lineNumber?.toString())
            fun describe(node: AccessibilityNodeInfo?): String = if (node == null) "" else
                "${node.className}|${node.text}|click=${node.isClickable}|focus=${node.isFocused}\n" +
                    (0 until node.childCount).joinToString("") { describe(node.getChild(it)) }
            check(artifacts.isDirectory || artifacts.mkdirs())
            File(artifacts, "tree.txt").writeText(describe(uiAutomation.rootInActiveWindow))
            capture("failure"); result.putString("artifacts", artifacts.absolutePath); finish(Activity.RESULT_CANCELED, result)
        } finally {
            uiAutomation.setOnAccessibilityEventListener(null)
            entries.window?.close(); activity?.let { main { it.finish() } }; main { store.clear() }
        }
    }
}
