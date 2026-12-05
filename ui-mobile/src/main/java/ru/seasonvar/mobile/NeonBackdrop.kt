package ru.seasonvar.mobile

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import ru.seasonvar.tv.ui.settings.CityPosition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import ru.seasonvar.core.R
import ru.seasonvar.tv.ui.settings.NeonCity

internal val LocalNeonTheme = androidx.compose.runtime.staticCompositionLocalOf { false }

private class CameraOwner {
    val active = mutableStateOf<(() -> CityPosition)?>(null)
}
private val LocalCamera = staticCompositionLocalOf<CameraOwner?> { null }

@Composable
internal fun NeonPage(modifier: Modifier, content: @Composable BoxScope.() -> Unit) {
    if (!(LocalNeonTheme.current)) {
        Box(modifier, content = content)
        return
    }
    val owner = remember { CameraOwner() }
    CompositionLocalProvider(LocalCamera provides owner) {
        Box(modifier) {
            CityBackground(owner, Modifier.matchParentSize())
            content()
        }
    }
}

@Composable
private fun CityBackground(owner: CameraOwner, modifier: Modifier) {
    val camera = remember { NeonCity() }
    val position = owner.active.value?.invoke() ?: CityPosition.Origin
    val target = Offset(camera.horizontal(position), camera.vertical(position))
    val offset = animateOffsetAsState(target, spring(dampingRatio = 1f, stiffness = 50f,
        visibilityThreshold = Offset(0.00005f, 0.00005f)), label = "neonCamera")
    Box(modifier.clipToBounds()) {
        Image(painterResource(R.drawable.neon_city), null, contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().graphicsLayer {
                scaleX = 1.10f
                scaleY = 1.10f
                alpha = 172f / 255f
                translationX = size.width * (.05f - offset.value.x)
                translationY = size.height * (.05f - offset.value.y)
            })
    }
}

@Composable
internal fun Modifier.neonBackdrop(key: Any?, position: () -> CityPosition): Modifier {
    val owner = LocalCamera.current ?: return this
    val current = rememberUpdatedState(position)
    DisposableEffect(owner, key) {
        val camera = { current.value() }
        owner.active.value = camera
        onDispose { if (owner.active.value === camera) owner.active.value = null }
    }
    return this
}

@Composable
internal fun Modifier.neonListBackdrop(key: Any?, list: LazyListState): Modifier =
    neonBackdrop(key) {
        val info = list.layoutInfo
        val first = info.visibleItemsInfo.firstOrNull { it.index == list.firstVisibleItemIndex }
        val index = list.firstVisibleItemIndex + list.firstVisibleItemScrollOffset.toFloat() / (first?.size ?: 1).coerceAtLeast(1)
        CityPosition(0f, 0, index, (info.totalItemsCount - 1).coerceAtLeast(0))
    }
