package ru.seasonvar.mobile

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import android.graphics.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.res.imageResource
import ru.seasonvar.core.R
import ru.seasonvar.tv.ui.settings.NeonCity

internal val LocalNeonTheme = androidx.compose.runtime.staticCompositionLocalOf { false }

private typealias CityPosition = NeonCity.(Canvas, Float, Float) -> Unit
private class CameraOwner {
    val active = mutableStateOf<CityPosition?>(null)
}
private val LocalCamera = staticCompositionLocalOf<CameraOwner?> { null }

@Composable
internal fun NeonPage(modifier: Modifier, content: @Composable BoxScope.() -> Unit) {
    if (!(LocalNeonTheme.current)) {
        Box(modifier, content = content)
        return
    }
    val owner = remember { CameraOwner() }
    val image = ImageBitmap.imageResource(R.drawable.neon_city)
    val city = remember(image) { NeonCity(image.asAndroidBitmap()) }
    CompositionLocalProvider(LocalCamera provides owner) {
        Box(modifier.drawBehind {
            val camera = owner.active.value
            val canvas = drawContext.canvas.nativeCanvas
            if (camera == null) city.draw(canvas, size.width, size.height, 0f, 0, 0f, 0)
            else camera(city, canvas, size.width, size.height)
        }, content = content)
    }
}

@Composable
internal fun Modifier.neonBackdrop(key: Any?, position: CityPosition): Modifier {
    val owner = LocalCamera.current ?: return this
    val current = rememberUpdatedState(position)
    DisposableEffect(owner, key) {
        val camera: CityPosition = { canvas, width, height -> current.value(this, canvas, width, height) }
        owner.active.value = camera
        onDispose { if (owner.active.value === camera) owner.active.value = null }
    }
    return this
}

@Composable
internal fun Modifier.neonListBackdrop(key: Any?, list: LazyListState): Modifier =
    neonBackdrop(key) { canvas, width, height ->
        val info = list.layoutInfo
        val first = info.visibleItemsInfo.firstOrNull { it.index == list.firstVisibleItemIndex }
        val index = list.firstVisibleItemIndex + list.firstVisibleItemScrollOffset.toFloat() / (first?.size ?: 1).coerceAtLeast(1)
        draw(canvas, width, height, 0f, 0, index, (info.totalItemsCount - 1).coerceAtLeast(0))
    }
