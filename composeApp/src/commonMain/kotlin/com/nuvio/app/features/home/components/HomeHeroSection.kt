package com.nuvio.app.features.home.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.Image as LoadedImage
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.LocalPosterSources
import com.nuvio.app.core.ui.PosterLiftSource
import com.nuvio.app.core.ui.ScreenActivityEffect
import com.nuvio.app.core.ui.anchor
import com.nuvio.app.core.ui.focusedAlignment
import com.nuvio.app.core.ui.heroStretchHeight
import com.nuvio.app.core.ui.heroStretchZoom
import com.nuvio.app.core.ui.posterLiftSource
import com.nuvio.app.core.ui.rememberBackdropFocusState
import com.nuvio.app.core.ui.rememberPosterLiftSource
import com.nuvio.app.core.ui.revealAlpha
import com.nuvio.app.core.ui.withVerticalBar
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.foldable.endBeforeVerticalHinge
import com.nuvio.app.foldable.glass.FoldGlassTier
import com.nuvio.app.foldable.glass.rememberFoldGlassPolicyTier
import com.nuvio.app.foldable.hinge.settles
import com.nuvio.app.foldable.art.FoldArtBox
import com.nuvio.app.foldable.home.FoldAmbientState
import com.nuvio.app.foldable.home.FoldHeroControls
import com.nuvio.app.foldable.home.FoldHeroSteps
import com.nuvio.app.foldable.home.FoldHeroTitle
import com.nuvio.app.foldable.home.foldArtMelt
import com.nuvio.app.foldable.home.foldHomeMargin
import com.nuvio.app.foldable.home.rememberFoldArtLight
import com.nuvio.app.foldable.home.rememberFoldLightStyle
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val HERO_BACKGROUND_PARALLAX = 0.055f
private const val HERO_BACKGROUND_SCALE = 1.14f
private const val HERO_CONTENT_PARALLAX = 0.18f
private const val HERO_SCROLL_PARALLAX = 0.3f
private const val HERO_SCROLL_DOWN_SCALE_MULTIPLIER = 0.0001f
private const val HERO_SCROLL_UP_SCALE_MULTIPLIER = 0.002f
private const val HERO_SCROLL_MAX_SCALE = 1.3f
private const val HERO_SWIPE_THRESHOLD_FRACTION = 0.16f
private const val HERO_SWIPE_VELOCITY_THRESHOLD = 300f
private const val HERO_AUTO_SCROLL_INTERVAL_MS = 8_000L
private const val MOBILE_HERO_VIEWPORT_RATIO = 0.82f
/** The hero's share of the height when a shelf of posters follows it. */
private const val MOBILE_HERO_SHELF_RATIO = 0.62f
private const val WIDE_HERO_SHELF_HEIGHT_DP = 346f
private const val MOBILE_HERO_MIN_HEIGHT_DP = 360f
private const val MOBILE_HERO_MAX_HEIGHT_DP = 760f
private const val HeroArtRevealMillis = 220

internal data class HomeHeroLayout(
    val isTablet: Boolean,
    val heroHeight: Dp,
    val contentMaxWidth: Dp,
    /** In sp; a longer title gets smaller. */
    val titleSize: Int,
) {
    val titleMaxHeight: Dp get() = (heroHeight * 0.32f).coerceIn(48.dp, 130.dp)
}

@Composable
internal fun HomeHeroSection(
    items: List<MetaPreview>,
    modifier: Modifier = Modifier,
    viewportHeight: Dp? = null,
    mobileBelowSectionHeightHint: Dp? = null,
    fillPane: Boolean = false,
    listState: LazyListState? = null,
    stretchPx: () -> Float = { 0f },
    showImdbRating: Boolean = true,
    showMdbListRatings: Boolean = false,
    ratingOrder: List<String> = emptyList(),
    ambient: FoldAmbientState? = null,
    onItemActions: ((MetaPreview) -> Unit)? = null,
    onItemClick: ((MetaPreview) -> Unit)? = null,
) {
    if (items.isEmpty()) return

    val posterSources = LocalPosterSources.current
    val artSources = remember(posterSources) { mutableMapOf<String, PosterLiftSource>() }
    val openItem: ((MetaPreview) -> Unit)? = onItemClick?.let { open ->
        { item ->
            artSources[item.stableKey()]?.anchor()?.let { posterSources?.tapped(it) }
            open(item)
        }
    }

    val pagerState = key(items.size) {
        rememberPagerState(
            initialPage = if (items.size > 1) {
                Int.MAX_VALUE / 2 - (Int.MAX_VALUE / 2) % items.size
            } else {
                0
            },
            pageCount = { if (items.size > 1) Int.MAX_VALUE else 1 },
        )
    }
    val coroutineScope = rememberCoroutineScope()
    val autoScrollPage = pagerState.settledPage

    LaunchedEffect(pagerState) {
        pagerState.scrollToPage(pagerState.currentPage)
    }

    ScreenActivityEffect(pagerState) { active ->
        if (!active) {
            pagerState.stopScroll(MutatePriority.PreventUserInput)
            pagerState.scrollToPage(pagerState.currentPage)
        }
    }

    val atTop by remember(listState) {
        derivedStateOf(structuralEqualityPolicy<Boolean>()) {
            listState == null || (listState.firstVisibleItemIndex == 0 && !listState.isScrollInProgress)
        }
    }
    val rotate = atTop && !com.nuvio.app.FoldOptions.stillHome
    ScreenActivityEffect(autoScrollPage, items.size, rotate) { active ->
        if (!active || !rotate || items.size <= 1) return@ScreenActivityEffect
        delay(HERO_AUTO_SCROLL_INTERVAL_MS)
        while (pagerState.isScrollInProgress) {
            delay(100L)
        }

        val nextPage = pagerState.currentPage + 1
        pagerState.animateScrollToPage(nextPage)
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .homeHeroPagerGesture(
                pagerState = pagerState,
                itemCount = items.size,
                coroutineScope = coroutineScope,
            )
            .clipToBounds(),
    ) {
        val layout = homeHeroLayout(
            maxWidthDp = maxWidth.value,
            viewportHeightDp = viewportHeight?.value,
            mobileBelowSectionHeightHintDp = mobileBelowSectionHeightHint?.value,
        ).fillPane(maxHeight.takeIf { fillPane })
        val heroWindowWidth = maxWidth
        val heroWidthPx = with(LocalDensity.current) { maxWidth.toPx() }
        val heroHeightPx = with(LocalDensity.current) { layout.heroHeight.toPx() }
        val scrollOffsetPx by remember(listState, heroHeightPx) {
            derivedStateOf {
                when {
                    listState == null -> 0f
                    listState.firstVisibleItemIndex > 0 -> heroHeightPx
                    else -> listState.firstVisibleItemScrollOffset.toFloat()
                }
            }
        }
        val currentPage = pagerState.currentPage
        val phase by remember(pagerState) {
            derivedStateOf(structuralEqualityPolicy<HeroTransition>()) {
                heroTransition(pagerState.currentPage, pagerState.pageCount, pagerState.currentPageOffsetFraction)
            }
        }
        val visiblePages = remember(currentPage, phase, items.size) {
            heroLayers(currentPage, phase, items.size)
        }
        val currentItem = items[visiblePages.last().itemIndex]
        val currentOpen by rememberUpdatedState { openItem?.invoke(currentItem) ?: Unit }
        var area by remember { mutableStateOf<LayoutCoordinates?>(null) }
        var textBounds by remember { mutableStateOf(Rect.Zero) }
        val lightStyle = rememberFoldLightStyle()
        val solidGlass = rememberFoldGlassPolicyTier() == FoldGlassTier.Solid

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heroStretchHeight(layout.heroHeight, stretchPx),
        ) {
            HorizontalPager(
                state = pagerState,
                userScrollEnabled = false,
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(modifier = Modifier.fillMaxSize())
            }

            Box(
                // The whole banner opens its title. The title and the details button say so to screen readers.
                modifier = Modifier.fillMaxSize().onPlaced { area = it }
                    .pointerInput(openItem != null) { if (openItem != null) detectTapGestures { currentOpen() } },
            ) {
                visiblePages.forEach { layer ->
                    key(layer.itemIndex) {
                        val art = items[layer.itemIndex]
                        val banner = art.banner?.takeIf { it.isNotBlank() }
                        val poster = art.poster?.takeIf { it.isNotBlank() }
                        // Posters carry a printed title, which would show behind the hero's own.
                        val first = banner ?: poster
                        val second = poster?.takeIf { it != first }
                        var failed by remember(first, second) { mutableStateOf(false) }
                        val layerImageUrl = if (failed) second else first
                        val backdropFocus = rememberBackdropFocusState(layerImageUrl)
                        val artSource = rememberPosterLiftSource("hero:${art.stableKey()}", artwork = layerImageUrl)
                        SideEffect { artSources[art.stableKey()] = artSource }
                        var loaded by remember(layerImageUrl) { mutableStateOf<LoadedImage?>(null) }
                        val light = rememberFoldArtLight(layerImageUrl, loaded, lightStyle)
                        // Held back until its light is known, so it never flashes brighter behind the text.
                        val reveal by animateFloatAsState(if (light == null) 0f else backdropFocus.revealAlpha, tween(HeroArtRevealMillis))
                        val front = layer.page == visiblePages.last().page
                        LaunchedEffect(light, front) { if (front && light != null) ambient?.show(light.ambient) }
                        val artAlignment = backdropFocus.focusedAlignment(
                            if (layout.isTablet) Alignment.TopCenter else Alignment.Center,
                        )
                        val artPlacement = Modifier
                            .fillMaxWidth()
                            .height(layout.heroHeight)
                            .heroStretchZoom(stretchPx)
                            .graphicsLayer {
                                val offset = scrollOffsetPx
                                val scrollScale = heroBackgroundScrollScale(offset)
                                translationX = -heroPageOffset(pagerState, layer.page) * heroWidthPx * HERO_BACKGROUND_PARALLAX
                                translationY = heroBackgroundScrollTranslationY(offset)
                                scaleX = HERO_BACKGROUND_SCALE * scrollScale
                                scaleY = HERO_BACKGROUND_SCALE * scrollScale
                            }
                        Box(
                            Modifier.fillMaxSize().graphicsLayer {
                                // The rear image stays opaque under the incoming layer,
                                // avoiding a dark flash halfway through each swipe.
                                alpha = if (front && visiblePages.size > 1) heroVisibility(heroPageOffset(pagerState, layer.page)) else 1f
                            },
                        ) {
                            val artBox = remember { FoldArtBox(HERO_BACKGROUND_SCALE) }
                            AsyncImage(
                                model = artBox.request(layerImageUrl),
                                contentDescription = art.name,
                                modifier = Modifier.fillMaxSize()
                                    .posterLiftSource(artSource)
                                    .foldArtMelt(light, artAlignment, HERO_BACKGROUND_SCALE) { textBounds }
                                    .then(artPlacement)
                                    .then(with(artBox) { Modifier.measured() })
                                    .graphicsLayer { alpha = reveal },
                                alignment = artAlignment,
                                contentScale = ContentScale.Crop,
                                onSuccess = { state ->
                                    backdropFocus.onImageLoaded(state.result.image)
                                    loaded = state.result.image
                                    artSource.artLoaded = true
                                },
                                onError = {
                                    if (!failed && second != null) failed = true
                                    else backdropFocus.onImageFailed()
                                },
                            )
                        }
                    }
                }

                val margins = PaddingValues(horizontal = foldHomeMargin(heroWindowWidth)).withVerticalBar()
                Column(
                    modifier = Modifier.align(Alignment.BottomStart).settles("hero").fillMaxWidth().padding(margins).padding(vertical = HeroBottomGap),
                ) {
                    val index = visiblePages.last().itemIndex
                    Box(
                        modifier = Modifier
                            .endBeforeVerticalHinge()
                            .widthIn(max = layout.contentMaxWidth)
                            .fillMaxWidth()
                            .onGloballyPositioned { text -> area?.takeIf { it.isAttached }?.let { textBounds = it.localBoundingBoxOf(text, clipBounds = false) } },
                        contentAlignment = Alignment.BottomStart,
                    ) {
                        visiblePages.forEach { layer ->
                            val item = items[layer.itemIndex]
                            key(item.stableKey()) {
                                Box(
                                    modifier = Modifier.graphicsLayer {
                                        val pageOffset = heroPageOffset(pagerState, layer.page)
                                        alpha = heroVisibility(pageOffset)
                                        translationX = -pageOffset * heroWidthPx * HERO_CONTENT_PARALLAX
                                    },
                                ) {
                                    HeroContentBlock(
                                        item = item,
                                        layout = layout,
                                        showImdbRating = showImdbRating,
                                        showMdbListRatings = showMdbListRatings,
                                        ratingOrder = ratingOrder,
                                        onItemClick = openItem,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(HeroControlsGap))
                    FoldHeroControls(
                        title = currentItem.name,
                        pager = pagerState,
                        count = items.size,
                        steps = if (items.size < 2) null else FoldHeroSteps(
                            previous = items[(index + items.size - 1) % items.size].name,
                            next = items[(index + 1) % items.size].name,
                        ) { delta ->
                            val target = pagerState.currentPage + delta
                            if (!pagerState.isScrollInProgress && target in 0 until pagerState.pageCount) {
                                coroutineScope.launch { pagerState.animateScrollToPage(target) }
                            }
                        },
                        wide = layout.isTablet,
                        solid = solidGlass,
                        onDetails = openItem?.let { { it(currentItem) } },
                        onMore = onItemActions?.let { { it(currentItem) } },
                    )
                }
            }
            StatusBarShade()
        }
    }
}

private val HeroBottomGap = 14.dp
private val HeroControlsGap = 22.dp

/** Keeps the status bar readable over bright art. */
@Composable
private fun StatusBarShade() {
    val height = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() * 1.6f
    Spacer(Modifier.fillMaxWidth().height(height).background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.45f), Color.Transparent))))
}

private data class HeroPageLayer(val page: Int, val itemIndex: Int)

// These are density-independent composition boundaries. The continuously
// varying fraction is read by the graphics layers.
private enum class HeroTransition(val step: Int, val neighborOnTop: Boolean = false) {
    Still(0), Previous(-1), Next(1), PreviousOnTop(-1, true), NextOnTop(1, true),
}

private fun heroTransition(current: Int, count: Int, fraction: Float): HeroTransition = when {
    fraction > 0f && current < count - 1 ->
        if (fraction >= 0.5f) HeroTransition.NextOnTop else HeroTransition.Next
    fraction < 0f && current > 0 ->
        if (fraction <= -0.5f) HeroTransition.PreviousOnTop else HeroTransition.Previous
    else -> HeroTransition.Still
}

private fun heroLayers(current: Int, phase: HeroTransition, itemCount: Int): List<HeroPageLayer> {
    val center = HeroPageLayer(current, current % itemCount)
    if (phase == HeroTransition.Still || itemCount == 1) return listOf(center)
    val page = current + phase.step
    val other = HeroPageLayer(page, page % itemCount)
    return if (phase.neighborOnTop) listOf(center, other) else listOf(other, center)
}

private fun heroVisibility(offset: Float) = (1f - abs(offset)).coerceIn(0f, 1f)

private fun heroPageOffset(
    pagerState: PagerState,
    page: Int,
): Float = (pagerState.currentPage - page) + pagerState.currentPageOffsetFraction

internal fun heroPageForItem(currentPage: Int, itemIndex: Int, itemCount: Int): Int {
    val page = currentPage.toLong() - currentPage % itemCount + itemIndex
    return listOf(page - itemCount, page, page + itemCount)
        .filter { it in 0L until Int.MAX_VALUE.toLong() }
        .minBy { abs(it - currentPage) }
        .toInt()
}

@Composable
fun HomeHeroReservedSpace(
    modifier: Modifier = Modifier,
    viewportHeight: Dp? = null,
    mobileBelowSectionHeightHint: Dp? = null,
    fillPane: Boolean = false,
) {
    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp)),
    ) {
        val layout = homeHeroLayout(
            maxWidthDp = maxWidth.value,
            viewportHeightDp = viewportHeight?.value,
            mobileBelowSectionHeightHintDp = mobileBelowSectionHeightHint?.value,
        ).fillPane(maxHeight.takeIf { fillPane })

        Spacer(
            modifier = Modifier
                .fillMaxWidth()
                .height(layout.heroHeight),
        )
    }
}

@Composable
private fun HeroContentBlock(
    item: MetaPreview,
    layout: HomeHeroLayout,
    showImdbRating: Boolean,
    showMdbListRatings: Boolean,
    ratingOrder: List<String>,
    onItemClick: ((MetaPreview) -> Unit)?,
) {
    var logoLoadError by remember(item.type, item.id, item.logo) {
        mutableStateOf(false)
    }
    val logoUrl = item.logo?.takeIf { it.isNotBlank() }

    Column(Modifier.fillMaxWidth()) {
        val open = Modifier.clickable(enabled = onItemClick != null) { onItemClick?.invoke(item) }
        if (logoUrl != null && !logoLoadError) {
            AsyncImage(
                model = logoUrl,
                contentDescription = item.name,
                modifier = Modifier
                    .fillMaxWidth(HeroLogoWidth)
                    .heightIn(max = layout.titleMaxHeight)
                    .aspectRatio(2.2f)
                    .then(open),
                alignment = Alignment.BottomStart,
                contentScale = ContentScale.Fit,
                onError = { logoLoadError = true },
            )
        } else {
            FoldHeroTitle(item.name, layout.titleSize, layout.titleMaxHeight, open)
        }

        Spacer(modifier = Modifier.height(12.dp))
        HomeHeroMetaRows(
            item = item,
            showImdbRating = showImdbRating,
            showMdbListRatings = showMdbListRatings,
            ratingOrder = ratingOrder,
        )
    }
}

private const val HeroLogoWidth = 0.7f

internal fun homeHeroLayout(
    maxWidthDp: Float,
    viewportHeightDp: Float? = null,
    mobileBelowSectionHeightHintDp: Float? = null,
): HomeHeroLayout =
    if (maxWidthDp >= 600f) {
        HomeHeroLayout(
            isTablet = true,
            heroHeight = wideHeroHeight(maxWidthDp, viewportHeightDp),
            contentMaxWidth = 372.dp,
            titleSize = 68,
        )
    } else {
        HomeHeroLayout(
            isTablet = false,
            heroHeight = mobileHeroHeight(
                maxWidthDp = maxWidthDp,
                viewportHeightDp = viewportHeightDp,
                mobileBelowSectionHeightHintDp = mobileBelowSectionHeightHintDp,
            ),
            contentMaxWidth = 480.dp,
            titleSize = 54,
        )
    }

/** Leaves room for one shelf of large posters under the hero. */
private fun wideHeroHeight(maxWidthDp: Float, viewportHeightDp: Float?): Dp =
    (viewportHeightDp?.minus(WIDE_HERO_SHELF_HEIGHT_DP) ?: (maxWidthDp * 0.6f)).coerceIn(300f, 640f).dp

/** This layout with a hero exactly [paneHeight] tall, when the hero fills a pane of its own (tabletop). */
internal fun HomeHeroLayout.fillPane(paneHeight: Dp?): HomeHeroLayout =
    if (paneHeight == null) this else copy(heroHeight = paneHeight)

private fun mobileHeroHeight(
    maxWidthDp: Float,
    viewportHeightDp: Float?,
    mobileBelowSectionHeightHintDp: Float?,
): Dp {
    val viewportDrivenHeight = viewportHeightDp?.let { it.dp * if (mobileBelowSectionHeightHintDp == null) MOBILE_HERO_SHELF_RATIO else MOBILE_HERO_VIEWPORT_RATIO }
    val baseHeight = viewportDrivenHeight ?: (maxWidthDp * 1.16f).dp

    val maxAllowedFromViewportDp = if (viewportHeightDp != null && mobileBelowSectionHeightHintDp != null) {
        viewportHeightDp - mobileBelowSectionHeightHintDp
    } else {
        null
    }
    val cappedHeight = if (maxAllowedFromViewportDp != null) {
        val maxAllowedFromViewport = maxAllowedFromViewportDp.dp
        baseHeight.coerceAtMost(maxAllowedFromViewport)
    } else {
        baseHeight
    }
    val minHeight = if (maxAllowedFromViewportDp != null) {
        minOf(MOBILE_HERO_MIN_HEIGHT_DP, maxAllowedFromViewportDp.coerceAtLeast(0f)).dp
    } else {
        MOBILE_HERO_MIN_HEIGHT_DP.dp
    }

    return cappedHeight.coerceIn(minHeight, MOBILE_HERO_MAX_HEIGHT_DP.dp)
}

private fun heroBackgroundScrollScale(scrollOffsetPx: Float): Float {
    val scaleIncrease = if (scrollOffsetPx < 0f) {
        abs(scrollOffsetPx) * HERO_SCROLL_UP_SCALE_MULTIPLIER
    } else {
        scrollOffsetPx * HERO_SCROLL_DOWN_SCALE_MULTIPLIER
    }
    return (1f + scaleIncrease).coerceAtMost(HERO_SCROLL_MAX_SCALE)
}

private fun heroBackgroundScrollTranslationY(scrollOffsetPx: Float): Float {
    return scrollOffsetPx * HERO_SCROLL_PARALLAX
}

private fun Modifier.homeHeroPagerGesture(
    pagerState: PagerState,
    itemCount: Int,
    coroutineScope: CoroutineScope,
): Modifier {
    if (itemCount <= 1) return this

    return pointerInput(pagerState, itemCount) {
        awaitEachGesture {
            val down = awaitFirstDown(pass = PointerEventPass.Initial)
            val widthPx = size.width.toFloat().takeIf { it > 0f } ?: return@awaitEachGesture
            val velocityTracker = VelocityTracker().apply {
                addPosition(down.uptimeMillis, down.position)
            }
            val startPage = pagerState.currentPage
            var totalDx = 0f
            var totalDy = 0f
            var dragging = false

            while (true) {
                val event = awaitPointerEvent(pass = PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                velocityTracker.addPosition(change.uptimeMillis, change.position)

                if (!change.pressed) {
                    if (dragging) {
                        val targetPage = resolveHeroTargetPage(
                            startPage = startPage,
                            pageCount = pagerState.pageCount,
                            totalDx = totalDx,
                            velocityX = velocityTracker.calculateVelocity().x,
                            widthPx = widthPx,
                        )
                        coroutineScope.launch {
                            pagerState.animateScrollToPage(targetPage)
                        }
                    }
                    break
                }

                val delta = change.position - change.previousPosition
                totalDx += delta.x
                totalDy += delta.y

                if (!dragging) {
                    val horizontalDrag =
                        abs(totalDx) > viewConfiguration.touchSlop && abs(totalDx) > abs(totalDy)
                    val verticalDrag =
                        abs(totalDy) > viewConfiguration.touchSlop && abs(totalDy) > abs(totalDx)

                    when {
                        verticalDrag -> break
                        horizontalDrag -> dragging = true
                        else -> continue
                    }
                }

                pagerState.dispatchRawDelta(-delta.x)
                change.consume()
            }
        }
    }
}

private fun resolveHeroTargetPage(
    startPage: Int,
    pageCount: Int,
    totalDx: Float,
    velocityX: Float,
    widthPx: Float,
): Int {
    val thresholdPassed = abs(totalDx) > widthPx * HERO_SWIPE_THRESHOLD_FRACTION ||
        abs(velocityX) > HERO_SWIPE_VELOCITY_THRESHOLD
    if (!thresholdPassed) return startPage

    val currentPage = startPage.coerceIn(0, pageCount - 1)
    return when {
        totalDx > 0f -> (currentPage - 1).coerceAtLeast(0)
        totalDx < 0f -> (currentPage + 1).coerceAtMost(pageCount - 1)
        else -> currentPage
    }
}
