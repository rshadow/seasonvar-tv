package ru.seasonvar.tv.ui.details

import android.graphics.Bitmap
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.background
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.DisposableHandle
import ru.seasonvar.tv.R
import ru.seasonvar.tv.SeasonvarApplication
import ru.seasonvar.tv.ui.theme.SeasonvarTheme
import ru.seasonvar.tv.ui.theme.WinterTreeLights
import ru.seasonvar.tv.data.images.PosterBackdropSpec
import ru.seasonvar.tv.data.images.PosterBackdropCache
import ru.seasonvar.tv.data.images.SeriesImageRequests
import kotlin.math.roundToInt

@Composable
internal fun imageRevision(url: String): Long = SeriesImageRequests.revisions.collectAsState().value[url] ?: 0L

internal data class PosterBackdropSource(val url: String, val bitmap: State<Bitmap?>, val revision: Long = 0)

internal typealias PosterBackdropPublisher = (PosterBackdropSource) -> DisposableHandle

internal class PosterBackdropState : State<PosterBackdropSource?> {
    private val current = mutableStateOf<PosterBackdropSource?>(null)
    private var owner: Any? = null
    override val value: PosterBackdropSource? get() = current.value

    fun attach(source: PosterBackdropSource): DisposableHandle {
        val token = Any()
        owner = token
        current.value = source
        return DisposableHandle { if (owner === token) { owner = null; current.value = null } }
    }
}

@Composable
internal fun PosterBackdropPage(content: @Composable BoxScope.() -> Unit) {
    if (SeasonvarTheme.interfaceTheme.storageId == "neon") {
        ru.seasonvar.tv.ui.theme.NeonPage(Modifier.fillMaxSize().background(SeasonvarTheme.pageBackground), content)
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(SeasonvarTheme.pageBackground)) {
        val density = LocalDensity.current
        val source = remember { PosterBackdropState() }
        PosterBackdropLayer(source, with(density) { IntSize(maxWidth.roundToPx(), maxHeight.roundToPx()) },
            useFallbackImage = true)
        content()
    }
}

@Composable
internal fun PosterBackdropLayer(source: State<PosterBackdropSource?>, bounds: IntSize, menuEnd: Float = 0f,
    useFallbackImage: Boolean = false) {
    if (!SeasonvarTheme.posterBackdropEnabled) return
    val poster = if (SeasonvarTheme.appearance.poster.staticImage == 0) source.value else null
    val empty = remember { mutableStateOf<Bitmap?>(null) }
    PosterBackdrop(poster?.url, poster?.bitmap ?: empty, bounds, menuEnd, useFallbackImage, poster?.revision ?: 0L)
}

@Composable
internal fun PosterBackdrop(posterUrl: String?, source: State<Bitmap?>, bounds: IntSize, menuEnd: Float = 0f,
    useFallbackImage: Boolean = false, revision: Long = 0L) {
    if (!SeasonvarTheme.posterBackdropEnabled) return
    val context = LocalContext.current.applicationContext
    val cache = (context as SeasonvarApplication).posterBackdrops
    val staticImage = SeasonvarTheme.appearance.poster.staticImage.takeIf { it != 0 }
    val input = if (staticImage == null) source.value else null
    val fallback = SeasonvarTheme.posterBackdropFallbackImage.takeIf { useFallbackImage && input == null && it != 0 && staticImage == null }
    val resource = staticImage ?: fallback
    val imageScale = if (fallback != null) SeasonvarTheme.posterBackdropFallbackScale else 1f
    val imageKey = resource?.let { PosterBackdropCache.resourceKey(context, it) } ?: posterUrl
    val background = SeasonvarTheme.pageBackground
    val radius = SeasonvarTheme.posterBackdropBlurRadius
    val dim = SeasonvarTheme.posterBackdropDimFraction
    val edge = SeasonvarTheme.posterBackdropEdgeFraction
    val fadeEdge = SeasonvarTheme.posterBackdropFadeEdgeFraction
    val maxEdge = if (staticImage == null) PosterBackdropCache.MAX_EDGE else PosterBackdropCache.STATIC_MAX_EDGE
    val posterRevision = if (resource == null) revision else 0L
    val spec = remember(bounds, background, dim, edge, fadeEdge, menuEnd, radius, imageScale, maxEdge, posterRevision) {
        bounds.takeIf { it.width > 0 && it.height > 0 }?.let {
            PosterBackdropSpec(it.width, it.height, background.toArgb(), dim, edge, fadeEdge, menuEnd, radius, imageScale, maxEdge, posterRevision)
        }
    }
    val bitmapState = remember(imageKey, spec) {
        mutableStateOf(if (imageKey != null && spec != null) cache.get(imageKey, spec) else null)
    }
    LaunchedEffect(imageKey, input, spec) {
        bitmapState.value = if (imageKey != null && spec != null) cache.get(imageKey, spec) else null
        if (imageKey != null && spec != null && bitmapState.value == null) {
            try { bitmapState.value = when {
                resource != null -> cache.prepareResource(context, resource, spec)
                input != null -> cache.prepare(imageKey, input, spec)
                else -> null
            } }
            catch (error: CancellationException) { throw error }
            catch (_: Exception) { bitmapState.value = null }
        }
    }
    val bitmap by bitmapState
    val image = remember(bitmap) { bitmap?.asImageBitmap() }
    val opacity = key(imageKey) {
        animateFloatAsState(if (image == null) 0f else 1f,
            tween(SeasonvarTheme.posterBackdropFadeMillis), label = "posterBackdrop")
    }
    Box(Modifier.fillMaxSize().clearAndSetSemantics {}.drawWithCache {
        val target = IntSize(size.width.roundToInt().coerceAtLeast(1), size.height.roundToInt().coerceAtLeast(1))
        onDrawBehind {
            if (image != null) {
                drawImage(image, srcOffset = IntOffset.Zero, srcSize = IntSize(image.width, image.height),
                    dstSize = target, alpha = opacity.value, filterQuality = FilterQuality.Low)
            }
        }
    }) {
        if (staticImage == R.drawable.theme_winter_tree && image != null) {
            WinterTreeLights(Modifier.matchParentSize(), opacity)
        }
    }
}
