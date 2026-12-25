package com.nuvio.app.foldable.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.toSize
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import com.nuvio.app.foldable.HingeSpan
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/** Keeps the poster that opened a title page on it while the page loads, for a while, and then dissolves into it. */
@Composable
internal fun LoadingPoster(url: String, landing: PosterLanding, hinge: HingeSpan) {
    var shown by remember { mutableStateOf(!landing.ready) }
    if (!shown) return
    val alpha = remember { Animatable(1f) }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    LaunchedEffect(landing) {
        withTimeoutOrNull(MaxHoldMillis) { snapshotFlow { landing.ready }.first { it } }
        alpha.animateTo(0f, FoldMotion.fade())
        shown = false
    }
    AsyncImage(
        model = ImageRequest.Builder(LocalPlatformContext.current).data(url).placeholderMemoryCacheKey(url).build(),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier
            .testTag(LOADING_POSTER_TAG)
            .layout { measurable, constraints ->
                val page = IntSize(constraints.maxWidth, constraints.maxHeight)
                val bounds = fallbackLanding(page.toSize(), hinge, rtl)
                val image = measurable.measure(Constraints.fixed(bounds.width.roundToInt(), bounds.height.roundToInt()))
                layout(page.width, page.height) { image.place(bounds.left.roundToInt(), bounds.top.roundToInt()) }
            }
            .graphicsLayer { this.alpha = alpha.value },
    )
}

internal const val LOADING_POSTER_TAG = "loading-poster"
private const val MaxHoldMillis = 1_500L
