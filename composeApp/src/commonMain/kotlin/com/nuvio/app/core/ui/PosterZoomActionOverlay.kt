package com.nuvio.app.core.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import coil3.compose.AsyncImage
import com.nuvio.app.foldable.FoldPosterMenu
import com.nuvio.app.foldable.PosterZoomSheetPlace
import com.nuvio.app.foldable.glass.FoldSheetDim
import com.nuvio.app.foldable.motion.BackSwipe
import com.nuvio.app.foldable.motion.BackSwipeEvents
import com.nuvio.app.foldable.motion.FoldMotion
import com.nuvio.app.foldable.posterMenuPane
import com.nuvio.app.foldable.posterMenuPosterSize
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch

/**
 * Geometry of the shelf card that was long-pressed, captured in root coordinates
 * right before the long-press callback fires. Used as the start frame of the
 * shared-element zoom in [NuvioPosterZoomActionOverlay].
 */
data class PosterZoomAnchor(
    val boundsInRoot: Rect,
    val imageUrl: String?,
    val cornerRadius: Dp,
) {
    internal var source: PosterLiftSource? = null
}

/**
 * Hand-off slot between the pressed card and the overlay host. The card stashes
 * its anchor synchronously inside the long-press callback; the host consumes it
 * in the same call stack, so the value can never go stale.
 */
object PosterZoomAnchorHolder {
    private var pending: PosterZoomAnchor? = null

    fun stash(anchor: PosterZoomAnchor) {
        pending = anchor
    }

    fun consume(): PosterZoomAnchor? = pending.also { pending = null }
}

enum class PosterZoomOverlayExitAnimation {
    COLLAPSE,
    DISINTEGRATE,
}

class PosterZoomOverlayAction(
    val icon: ImageVector,
    val label: String,
    val isDestructive: Boolean = false,
    val exitAnimation: PosterZoomOverlayExitAnimation = if (isDestructive) {
        PosterZoomOverlayExitAnimation.DISINTEGRATE
    } else {
        PosterZoomOverlayExitAnimation.COLLAPSE
    },
    val onSelected: () -> Unit,
)

private enum class PosterZoomPhase {
    Open,
    Closing,
    Disintegrating,
}

/**
 * Long-press menu: the pressed poster lifts off its shelf and settles in the header of a glass sheet that rises under it,
 * leaving a faint copy behind. The sheet keeps to one pane of a fold. Dragging it down takes the poster back. Destructive
 * actions burn the poster away with [DisintegratingContainer] instead.
 */
@Composable
fun NuvioPosterZoomActionOverlay(
    imageUrl: String?,
    title: String,
    subtitle: String?,
    isWatched: Boolean = false,
    isInLibrary: Boolean = false,
    blurred: Boolean = false,
    depthSurface: NuvioCardDepthSurface = NuvioCardDepthSurface.Posters,
    anchor: PosterZoomAnchor?,
    actions: List<PosterZoomOverlayAction>,
    hazeState: HazeState,
    onDismissed: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = MaterialTheme.nuvio
    val hapticFeedback = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val source = remember(anchor) { anchor?.source }
    val currentOnDismissed by rememberUpdatedState(onDismissed)

    // A context menu shows a snapshot of the moment it was invoked; don't let
    // repository updates mid-animation relabel or reorder the rows.
    val frozenActions = remember { actions }

    // 0 = the poster on its shelf and the sheet below the window, 1 = both at rest.
    val open = remember { Animatable(0f) }
    val presence = remember { Animatable(1f) }
    var phase by remember { mutableStateOf(PosterZoomPhase.Open) }
    var destructiveAction by remember { mutableStateOf<PosterZoomOverlayAction?>(null) }
    var returnBounds by remember { mutableStateOf<Rect?>(null) }
    var lifted by remember { mutableStateOf(false) }
    var showFallback by remember { mutableStateOf(source == null) }

    val sheetPlace = remember { PosterZoomSheetPlace() }
    val slotBounds = sheetPlace.slot

    DisposableEffect(source) {
        onDispose { source?.land() }
    }

    LaunchedEffect(slotBounds != null) {
        if (slotBounds == null) return@LaunchedEffect
        lifted = source?.lift(leaving = LiftedPosterGhost) == true
        showFallback = !lifted
        open.animateTo(1f, FoldMotion.arrive())
    }

    fun close(velocity: Float = 0f, afterClose: (() -> Unit)? = null) {
        if (phase != PosterZoomPhase.Open) return
        returnBounds = source?.bounds
        phase = PosterZoomPhase.Closing
        scope.launch {
            open.animateTo(0f, FoldMotion.back(), velocity)
            currentOnDismissed()
            afterClose?.invoke()
        }
    }

    fun select(action: PosterZoomOverlayAction) {
        if (phase != PosterZoomPhase.Open) return
        if (action.exitAnimation == PosterZoomOverlayExitAnimation.DISINTEGRATE) {
            phase = PosterZoomPhase.Disintegrating
            destructiveAction = action
            hapticFeedback.performHapticFeedback(HapticFeedbackType.LongPress)
            scope.launch { presence.animateTo(0f, FoldMotion.fade()) }
        } else {
            close(afterClose = action.onSelected)
        }
    }

    // Back takes the poster home as a drag down does.
    val backSwipe = remember { BackSwipe(scope) }
    var openBefore by remember { mutableFloatStateOf(1f) }
    BackSwipeEvents(
        enabled = phase != PosterZoomPhase.Closing,
        onStart = {
            openBefore = open.value
            backSwipe.start()
        },
        onMove = {
            if (phase == PosterZoomPhase.Open) open.snapTo(openBefore * (1f - it.progress))
            backSwipe.follow(it.progress)
        },
        onCancel = { scope.launch { open.animateTo(1f, FoldMotion.arrive(), -backSwipe.releaseSpeed()) } },
        onBack = { scope.launch { close(-backSwipe.releaseSpeed()) } },
    )

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .onGloballyPositioned { sheetPlace.root = it.positionInRoot() }
            .pointerInput(Unit) {
                detectTapGestures { close() }
            }
            .drawBehind { drawRect(Color.Black, alpha = FoldSheetDim * open.value.coerceIn(0f, 1f) * presence.value) },
    ) {
        val pane = posterMenuPane(maxWidth, maxHeight)
        val aspect = anchor
            ?.boundsInRoot
            ?.takeIf { it.height > 0f }
            ?.let { it.width / it.height }
            ?.coerceIn(0.35f, 2.4f)
            ?: 0.675f

        FoldPosterMenu(
            pane = pane,
            aspect = aspect,
            title = title,
            subtitle = subtitle,
            actions = frozenActions,
            enabled = phase == PosterZoomPhase.Open,
            hazeState = hazeState,
            place = sheetPlace,
            open = { open.value },
            presence = { presence.value },
            onSelected = ::select,
            modifier = Modifier.draggable(
                rememberDraggableState { delta ->
                    val height = sheetPlace.travel
                    if (height > 0f) scope.launch { open.snapTo((open.value - delta / height).coerceIn(0f, 1f)) }
                },
                Orientation.Vertical,
                enabled = phase == PosterZoomPhase.Open,
                onDragStopped = { velocity ->
                    val speed = -velocity / sheetPlace.travel.coerceAtLeast(1f)
                    if (open.value < 0.75f || speed < -1.5f) {
                        close(speed)
                    } else {
                        scope.launch { open.animateTo(1f, FoldMotion.arrive(), speed) }
                    }
                },
            ),
        )

        // The travelling poster itself, drawn above its place in the sheet.
        val posterSize = posterMenuPosterSize(aspect)
        Box(
            modifier = Modifier
                .align(AbsoluteAlignment.TopLeft)
                .size(posterSize)
                .graphicsLayer {
                    val slot = slotBounds
                    if (slot == null || slot.width <= 0f) {
                        alpha = 0f
                        return@graphicsLayer
                    }
                    val progress = open.value
                    val clamped = progress.coerceIn(0f, 1f)
                    val start = returnBounds ?: posterStartBounds(anchor = anchor, slot = slot)
                    val scale = lerp(start.width / slot.width, 1f, progress)
                    scaleX = scale
                    scaleY = lerp(start.height / slot.height, 1f, progress)
                    transformOrigin = TransformOrigin(0f, 0f)
                    translationX = lerp(start.left, slot.left, progress) - sheetPlace.root.x
                    translationY = lerp(start.top, slot.top, progress) - sheetPlace.root.y
                    alpha = when {
                        lifted -> 1f
                        !showFallback -> 0f
                        anchor == null -> clamped
                        else -> (clamped / 0.08f).coerceIn(0f, 1f)
                    }
                    shape = RoundedCornerShape(
                        if (lifted && anchor != null) {
                            anchor.cornerRadius.toPx() * slot.width / anchor.boundsInRoot.width
                        } else {
                            posterCornerRadiusPx(anchor, clamped, scale)
                        },
                    )
                    clip = false
                    shadowElevation = NuvioTokens.Space.s24.toPx() * clamped * presence.value
                },
        ) {
            DisintegratingContainer(
                disintegrating = phase == PosterZoomPhase.Disintegrating,
                onDisintegrationStarted = {
                    destructiveAction?.onSelected?.invoke()
                    destructiveAction = null
                },
                onDisintegrated = {
                    currentOnDismissed()
                },
                modifier = Modifier.fillMaxSize(),
            ) {
                if (!showFallback && source != null) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .drawBehind { drawLiftedPoster(source) },
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val clamped = open.value.coerceIn(0f, 1f)
                                val slot = slotBounds
                                val scale = if (slot != null && slot.width > 0f) {
                                    posterScale(anchor = anchor, slot = slot, progress = open.value)
                                } else {
                                    1f
                                }
                                shape = RoundedCornerShape(posterCornerRadiusPx(anchor, clamped, scale))
                                clip = true
                            }
                            .background(tokens.colors.surfaceCard)
                            .nuvioCardDepth(
                                shape = RoundedCornerShape(PosterZoomFinalCornerRadius),
                                surface = depthSurface,
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (imageUrl != null) {
                            AsyncImage(
                                model = imageUrl,
                                contentDescription = title,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .then(if (blurred) Modifier.blur(NuvioTokens.Space.s18) else Modifier),
                                contentScale = ContentScale.Crop,
                            )
                        } else {
                            Text(
                                text = title,
                                modifier = Modifier.padding(NuvioTokens.Space.s14),
                                style = MaterialTheme.typography.titleMedium,
                                color = tokens.colors.textMuted,
                                textAlign = TextAlign.Center,
                                maxLines = 4,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        NuvioPosterWatchedOverlay(
                            isWatched = isWatched,
                            isInLibrary = isInLibrary,
                            modifier = Modifier.graphicsLayer {
                                val slot = slotBounds
                                if (slot != null && slot.width > 0f) {
                                    val scale = posterScale(
                                        anchor = anchor,
                                        slot = slot,
                                        progress = open.value,
                                    ).coerceAtLeast(0.001f)
                                    scaleX = 1f / scale
                                    scaleY = 1f / scale
                                    transformOrigin = TransformOrigin(1f, 0f)
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

private fun lerp(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction

private fun posterStartBounds(anchor: PosterZoomAnchor?, slot: Rect): Rect =
    anchor?.boundsInRoot ?: slot.scaleAboutCenter(0.85f)

private fun posterScale(anchor: PosterZoomAnchor?, slot: Rect, progress: Float): Float =
    lerp(posterStartBounds(anchor = anchor, slot = slot).width / slot.width, 1f, progress)

private fun Rect.scaleAboutCenter(factor: Float): Rect {
    val newWidth = width * factor
    val newHeight = height * factor
    return Rect(
        offset = Offset(center.x - newWidth / 2f, center.y - newHeight / 2f),
        size = androidx.compose.ui.geometry.Size(newWidth, newHeight),
    )
}

private fun androidx.compose.ui.unit.Density.posterCornerRadiusPx(
    anchor: PosterZoomAnchor?,
    clampedProgress: Float,
    scale: Float,
): Float {
    val finalRadius = PosterZoomFinalCornerRadius.toPx()
    val startRadius = anchor?.cornerRadius?.toPx() ?: finalRadius
    val apparent = lerp(startRadius, finalRadius, clampedProgress)
    return if (scale > 0f) apparent / scale else apparent
}

private val PosterZoomFinalCornerRadius = NuvioTokens.Space.s16
