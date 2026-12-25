package com.nuvio.app.foldable.motion

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.PosterLiftSource
import com.nuvio.app.foldable.end
import com.nuvio.app.foldable.rememberHingeSpan
import com.nuvio.app.foldable.motion.ContainerTransform.ramp
import kotlin.math.roundToInt

/**
 * What the launch screen and the profile picker pass each other: the launch logo travels to the picker's wordmark, and
 * the chosen avatar travels out of the picker and grows into Home. All progress is read while drawing.
 */
internal class LaunchHandoff(
    /** From the launch logo (0) to the picker (1). */
    val arrival: () -> Float,
    /** From the picker (0) to the chosen avatar on its own (1). */
    val departure: () -> Float,
) {
    var avatar by mutableStateOf<PosterLiftSource?>(null)
    var wordmark: LayoutCoordinates? = null

    /** Where the chosen avatar sets off if that is not its card, as from the dock's profile switcher. */
    var origin by mutableStateOf<Rect?>(null)

    /** Where the chosen avatar waits for Home. */
    var rest: LayoutCoordinates? = null

    /** The opacity of the picker's wordmark: it takes over from the launch logo as that lands on it. */
    fun wordmarkAlpha() = ramp(arrival(), 0.93f, 1f) * staying()

    /** The opacity of everything on the picker that is not chosen. */
    fun staying() = 1f - ramp(departure(), 0f, 0.5f)
}

/** Whether the launch screen still covers any of the tabs, for what should only show once they are open. */
internal val LocalLaunchCovers = staticCompositionLocalOf<() -> Boolean> { { false } }

/** The avatar chosen in the dock's profile switcher, on screen, on its way to the launch screen. */
internal class ProfileSwitch {
    var chosenAt: Rect? = null
}

internal val LocalProfileSwitch = staticCompositionLocalOf<ProfileSwitch?> { null }

internal val LocalLaunchHandoff = staticCompositionLocalOf<LaunchHandoff?> { null }

/** Where a logo has its mark: its centre from the start and the top, and its height, as shares of the logo's height. */
internal class MarkFrame(private val centerX: Float, private val centerY: Float, private val height: Float) {
    fun centerIn(logo: Rect) = logo.topLeft + Offset(centerX, centerY) * logo.height
    fun heightIn(logo: Rect) = logo.height * height

    companion object {
        /** `launch_symbol.png`, the launch animations' last frame: the mark in the middle of a square. */
        val Symbol = MarkFrame(0.5f, 0.5f, 0.677f)

        /** `app_logo_wordmark*.png`: the mark, then the name. */
        val Wordmark = MarkFrame(0.33f, 0.5f, 0.82f)
    }
}

/**
 * The launch logo's way to the picker's wordmark, and its last growth over Home as [leaving] goes to 1. Without a
 * wordmark to land on it only fades.
 */
@Composable
internal fun Modifier.launchLogoFlight(handoff: LaunchHandoff, mark: MarkFrame, leaving: () -> Float): Modifier {
    val placed = remember { arrayOfNulls<LayoutCoordinates>(1) }
    return onPlaced { placed[0] = it }.graphicsLayer {
        val arrival = handoff.arrival()
        val growth = 1f + LogoGrowth * leaving()
        scaleX = growth
        scaleY = growth
        if (arrival == 0f) return@graphicsLayer
        val logo = placed[0]?.takeIf { it.isAttached }?.let { Rect(it.positionInRoot(), size) }
        val wordmark = handoff.wordmark?.takeIf { it.isAttached }?.boundsInRoot()?.takeIf { it.height > 0f }
        if (logo == null || wordmark == null) {
            alpha = 1f - ramp(arrival, 0f, 0.4f)
            return@graphicsLayer
        }
        val scale = 1f + (MarkFrame.Wordmark.heightIn(wordmark) / mark.heightIn(logo) - 1f) * arrival
        val shift = (MarkFrame.Wordmark.centerIn(wordmark) - mark.centerIn(logo)) * arrival
        // The layer scales about the logo's centre, which only the symbol shares with its mark.
        val offCentre = (mark.centerIn(logo) - logo.center) * (1f - scale)
        scaleX = scale
        scaleY = scale
        translationX = shift.x + offCentre.x
        translationY = shift.y + offCentre.y
        alpha = 1f - ramp(arrival, 0.96f, 1f)
    }
}

/**
 * Opens Home, which is under this, in a circle that grows from the waiting avatar as [leaving] goes to 1. Without an
 * avatar this fades instead.
 */
@Composable
internal fun Modifier.homeOpening(handoff: LaunchHandoff, leaving: () -> Float): Modifier {
    val opening = remember { Path() }
    return graphicsLayer { if (handoff.avatar == null) alpha = 1f - ramp(leaving(), 0f, 0.6f) }.drawWithContent {
        val progress = leaving()
        val avatar = handoff.rest?.takeIf { handoff.avatar != null && it.isAttached }?.boundsInRoot()
        if (progress == 0f || avatar == null) return@drawWithContent drawContent()
        val farthest = Offset(
            maxOf(avatar.center.x, size.width - avatar.center.x),
            maxOf(avatar.center.y, size.height - avatar.center.y),
        ).getDistance()
        val radius = avatar.width / 2 + (farthest - avatar.width / 2) * progress
        opening.rewind()
        opening.addOval(Rect(avatar.center, radius))
        clipPath(opening, ClipOp.Difference) { this@drawWithContent.drawContent() }
        drawCircle(Color.White, radius, avatar.center, alpha = 1f - progress, style = Stroke(RimWidth.toPx()))
    }
}

/**
 * The chosen avatar over the picker: it moves to the exact middle of the window, or of the half it is in while the
 * screen is bent, waits there for Home with a spinner if that takes a while, and fades over Home as [leaving] goes to 1.
 */
@Composable
internal fun LaunchAvatarStage(handoff: LaunchHandoff, chosen: Boolean, leaving: () -> Float, modifier: Modifier = Modifier) {
    Box(
        // Always here, so that it can draw the avatar in the same frame that the picker lets go of it.
        modifier.fillMaxSize().drawWithContent {
            drawContent()
            val avatar = handoff.avatar?.takeIf { it.isLifted && it.canDraw && it.isAttached } ?: return@drawWithContent
            val start = handoff.origin ?: avatar.bounds ?: return@drawWithContent
            val end = handoff.rest?.takeIf { it.isAttached }?.let { Rect(it.positionInRoot(), it.size.toSize()) }
                ?: return@drawWithContent
            val layer = avatar.layer
            val at = lerp(start, end, handoff.departure())
            val scale = at.width / layer.size.width
            layer.alpha = 1f - ramp(leaving(), 0.1f, 0.6f)
            withTransform({
                translate(at.center.x - layer.size.width * scale / 2, at.center.y - layer.size.height * scale / 2)
                scale(scale, scale, Offset.Zero)
            }) { drawLayer(layer) }
        },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.centeredInHalfOf(handoff), contentAlignment = Alignment.Center) {
            Box(Modifier.size(AvatarSize * AvatarRestScale).onPlaced { handoff.rest = it })
            if (chosen) {
                val spinner = rememberArrival(delayMillis = NuvioTokens.Motion.cinematicMillis)
                NuvioLoadingIndicator(
                    size = SpinnerSize,
                    modifier = Modifier.offset(y = AvatarSize * AvatarRestScale / 2 + SpinnerSize)
                        .graphicsLayer { alpha = spinner.value * (1f - ramp(leaving(), 0f, 0.3f)) },
                )
            }
        }
    }
}

/** In the middle of the window; of the half that has the chosen avatar while the screen is bent. */
@Composable
private fun Modifier.centeredInHalfOf(handoff: LaunchHandoff): Modifier {
    val hinge = rememberHingeSpan(halfOpenedOnly = true)
    return then(hinge.modifier).layout { measurable, constraints ->
        val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
        val (width, height) = constraints.maxWidth to constraints.maxHeight
        val avatar = (handoff.origin ?: handoff.avatar?.bounds)?.center
        fun middle(crease: IntRange?, length: Int, at: Float?) = when {
            crease == null -> length / 2f
            at != null && at < crease.first -> crease.first / 2f
            else -> (crease.end + length) / 2f
        }
        val x = middle(with(hinge) { verticalIn(width) }, width, avatar?.x)
        val y = middle(with(hinge) { horizontalIn(height) }, height, avatar?.y)
        layout(width, height) {
            placeable.place((x - placeable.width / 2f).roundToInt(), (y - placeable.height / 2f).roundToInt())
        }
    }
}

/** Hands [avatar] over while it is [chosen]. A card that is new since the choice, as after folding, does so once it is drawn. */
@Composable
internal fun AvatarHandover(avatar: PosterLiftSource, chosen: Boolean) {
    val handoff = LocalLaunchHandoff.current
    fun lift(): Boolean = avatar.lift().also { if (it) handoff?.avatar = avatar }
    DisposableEffect(handoff, avatar, chosen) {
        if (chosen) lift()
        onDispose {
            avatar.land()
            if (handoff?.avatar === avatar) handoff.avatar = null
        }
    }
    LaunchedEffect(handoff, avatar, chosen) {
        while (chosen && !avatar.isLifted && !lift()) withFrameNanos { }
    }
}

/** The picker's avatar with its ring. */
internal val AvatarSize: Dp = 110.dp
private val SpinnerSize = NuvioTokens.Space.s40
private const val AvatarRestScale = 1.3f
private val RimWidth = 2.dp
private const val LogoGrowth = 0.35f
