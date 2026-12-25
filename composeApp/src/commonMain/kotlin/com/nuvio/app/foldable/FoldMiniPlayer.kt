package com.nuvio.app.foldable

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.ObserverModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.observeReads
import androidx.compose.ui.node.requireLayoutDirection
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.nuvio.app.core.auth.AuthRepository
import com.nuvio.app.core.auth.AuthState
import com.nuvio.app.core.auth.userId
import com.nuvio.app.core.ui.LocalPosterSources
import com.nuvio.app.core.ui.LocalScreenActive
import com.nuvio.app.core.ui.anchor
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioBottomNavigationBarInsets
import com.nuvio.app.core.ui.posterLiftSource
import com.nuvio.app.core.ui.rememberPosterLiftSource
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.foldable.glass.FoldGlassBackdrop
import com.nuvio.app.foldable.glass.FoldGlassSurface
import com.nuvio.app.foldable.glass.FoldGlassTier
import com.nuvio.app.foldable.glass.FoldGlassTokens
import com.nuvio.app.foldable.glass.foldGlassPanel
import com.nuvio.app.foldable.glass.foldPressLight
import com.nuvio.app.navigation.PlayerRoute
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_close
import nuvio.composeapp.generated.resources.compose_player_episode_code_full
import nuvio.composeapp.generated.resources.resume_prompt_action
import org.jetbrains.compose.resources.stringResource

internal val FoldMiniPlayerMaxWidth = 360.dp

/** The narrowest the card gets to stay in a [foldMiniPlayerEndPane]. */
internal val FoldMiniPlayerMinWidth = 280.dp

/** The docked card's test tag (on the card itself, not the window-filling host). */
internal const val FoldMiniPlayerTag = "fold-mini-player"

/** Space between the card and whatever is below it: the bottom bar, or the window's (safe) bottom edge. */
internal val FoldMiniPlayerGap = 8.dp

/**
 * How far the bottom tab bar reaches up from the window's bottom edge, safe-area inset included; 0 dp when no bottom bar
 * shows (a side dock, a top bar, or a route outside the tabs). The tabs destination writes it; the mini player reads it.
 */
internal val LocalFoldBottomBarHeight = staticCompositionLocalOf<MutableState<Dp>> { mutableStateOf(0.dp) }

/** Publishes [height] to [LocalFoldBottomBarHeight] while this is composed; 0 dp once it leaves. */
@Composable
internal fun ReportFoldBottomBarHeight(height: Dp) {
    val target = LocalFoldBottomBarHeight.current
    DisposableEffect(target, height) {
        target.value = height
        onDispose { target.value = 0.dp }
    }
}

/** What the side dock takes from the window's left or right edge, safe inset included; none without a side dock. */
internal val LocalFoldDockInset = staticCompositionLocalOf<MutableState<PaddingValues>> { mutableStateOf(PaddingValues()) }

/** Publishes [inset] to [LocalFoldDockInset] while this is composed. */
@Composable
internal fun ReportFoldDockInset(inset: PaddingValues) {
    val target = LocalFoldDockInset.current
    DisposableEffect(target, inset) {
        target.value = inset
        onDispose { target.value = PaddingValues() }
    }
}

/** The shown card's measured height; 0 dp while no card shows. Only [FoldMiniPlayerHost] writes it. */
private val shownCardHeight = mutableStateOf(0.dp)

/** The bottom space the docked card takes while it shows on a non-playback route: its measured height + FoldMiniPlayerGap. 0 dp when no card shows. */
@Composable
internal fun foldMiniPlayerContentInset(): Dp = shownCardHeight.value.let { if (it > 0.dp) it + FoldMiniPlayerGap else 0.dp }

/** The card's bottom padding: [FoldMiniPlayerGap] above the bottom bar, or above the safe bottom inset without one. */
internal fun foldMiniPlayerBottomPadding(bottomBarHeight: Dp, safeBottomInset: Dp): Dp =
    maxOf(bottomBarHeight, safeBottomInset) + FoldMiniPlayerGap

/**
 * The app's mini player: [MiniPlayerSession]'s item, docked bottom-end [FoldMiniPlayerGap] above the bottom bar (or the
 * window's safe bottom edge when there is none), where the resume prompt sits. Hidden while [hidden] (a playback route
 * or the resume prompt is showing). ▶ opens the route [onRestore] gets. A switch to another profile or account dismisses
 * the card, and the card eases to a new bottom bar height instead of jumping.
 */
@Composable
internal fun FoldMiniPlayerHost(
    hidden: Boolean,
    onRestore: (PlayerRoute) -> Unit,
    modifier: Modifier = Modifier,
    bottomBarHeight: Dp = 0.dp,
    dockInset: PaddingValues = PaddingValues(),
) {
    LaunchedEffect(Unit) {
        ProfileRepository.state.mapNotNull { it.activeProfile?.profileIndex }.distinctUntilChanged()
            .collect(MiniPlayerSession::onActiveProfile)
    }
    LaunchedEffect(Unit) {
        AuthRepository.state.filterNot { it is AuthState.Loading }.map { it.userId }.distinctUntilChanged()
            .collect(MiniPlayerSession::onAccount)
    }
    val item by MiniPlayerSession.item.collectAsStateWithLifecycle()
    val shown = item?.takeUnless { hidden } ?: return
    DisposableEffect(Unit) { onDispose { shownCardHeight.value = 0.dp } }
    val density = LocalDensity.current
    val bottom = animateDpAsState(
        targetValue = foldMiniPlayerBottomPadding(
            bottomBarHeight = bottomBarHeight,
            safeBottomInset = nuvioBottomNavigationBarInsets().asPaddingValues().calculateBottomPadding(),
        ),
        animationSpec = tween(MaterialTheme.nuvio.motion.normalMillis, easing = MaterialTheme.nuvio.motion.standard),
    )
    val slide = tween<Dp>(MaterialTheme.nuvio.motion.normalMillis, easing = MaterialTheme.nuvio.motion.standard)
    val dockLeft = animateDpAsState(dockInset.calculateLeftPadding(LayoutDirection.Ltr), slide)
    val dockRight = animateDpAsState(dockInset.calculateRightPadding(LayoutDirection.Ltr), slide)
    FoldMiniPlayer(
        item = shown,
        onRestore = { MiniPlayerSession.restore()?.let(onRestore) },
        onDismiss = MiniPlayerSession::dismiss,
        modifier = modifier
            .sidePadding({ dockLeft.value }, { dockRight.value })
            .padding(horizontal = MaterialTheme.nuvio.spacing.screenHorizontal)
            .bottomPadding { bottom.value }
            .foldMiniPlayerPane()
            .onSizeChanged { shownCardHeight.value = with(density) { it.height.toDp() } }
            .testTag(FoldMiniPlayerTag),
    )
}

/** Physical side padding read while measuring, as [bottomPadding] is. */
private fun Modifier.sidePadding(left: () -> Dp, right: () -> Dp): Modifier = layout { measurable, constraints ->
    val start = left().roundToPx().coerceAtLeast(0)
    val sides = start + right().roundToPx().coerceAtLeast(0)
    val placeable = measurable.measure(constraints.offset(horizontal = -sides))
    layout(constraints.constrainWidth(placeable.width + sides), placeable.height) { placeable.place(start, 0) }
}

/** Bottom padding read while measuring, so animating it relayouts the card without recomposing it. */
private fun Modifier.bottomPadding(bottom: () -> Dp): Modifier = layout { measurable, constraints ->
    val padding = bottom().roundToPx().coerceAtLeast(0)
    val placeable = measurable.measure(constraints.offset(vertical = -padding))
    layout(placeable.width, constraints.constrainHeight(placeable.height + padding)) { placeable.place(0, 0) }
}

/**
 * The docked resume capsule: round artwork, title (+ SxEy) over a progress line, ▶ (restore) and ×. Every target is
 * ≥ 48 dp. Glass over the [FoldGlassBackdrop] of the tabs or a title page; other routes have none, so it turns solid there.
 */
@Composable
internal fun FoldMiniPlayer(item: MiniPlayerItem, onRestore: () -> Unit, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val tokens = MaterialTheme.nuvio
    val launch = item.launch
    val backdrop by FoldGlassBackdrop.current
    val sources = LocalPosterSources.current
    // Without a key, as it lies over the pages: there is no poster on them to look for on the way back.
    val art = rememberPosterLiftSource(key = null, cornerRadius = 22.dp, artwork = launch.background ?: launch.poster)
    FoldGlassSurface(
        style = FoldGlassTokens.E2,
        hazeState = backdrop,
        modifier = modifier.widthIn(max = FoldMiniPlayerMaxWidth).fillMaxWidth(),
        requested = if (backdrop == null) FoldGlassTier.Solid else FoldGlassTier.Liquid,
    ) {
        Row(
            modifier = Modifier.padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.posterLiftSource(art).size(44.dp).clip(CircleShape).background(tokens.colors.surfaceCard)) {
                (launch.poster ?: launch.background)?.let {
                    AsyncImage(model = it, contentDescription = null, modifier = Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                }
            }
            Column(Modifier.weight(1f).padding(horizontal = FoldGlassTokens.TextEdgeInset)) {
                Text(
                    text = launch.title,
                    style = MaterialTheme.typography.labelLarge,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (launch.seasonNumber != null && launch.episodeNumber != null) {
                    Text(
                        text = stringResource(Res.string.compose_player_episode_code_full, launch.seasonNumber, launch.episodeNumber),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = FoldGlassTokens.SecondaryContentAlpha),
                        maxLines = 1,
                    )
                }
                item.durationMs?.let { durationMs ->
                    val played = (item.positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
                    Box(
                        Modifier.padding(top = 4.dp).fillMaxWidth().height(2.dp).clip(CircleShape)
                            .background(tokens.colors.playerTimelineTrack),
                    ) {
                        Box(Modifier.fillMaxWidth(played).fillMaxHeight().background(tokens.colors.accent))
                    }
                }
            }
            IconButton(
                onClick = {
                    art.anchor()?.let { sources?.tapped(it) }
                    onRestore()
                },
                modifier = Modifier.size(48.dp).foldGlassPanel(FoldGlassTokens.Pill, solid = false, alpha = 0f).foldPressLight(),
            ) {
                Icon(Icons.Rounded.PlayArrow, stringResource(Res.string.resume_prompt_action), tint = Color.White)
            }
            IconButton(onDismiss, Modifier.size(48.dp)) {
                Icon(
                    Icons.Rounded.Close,
                    stringResource(Res.string.action_close),
                    tint = Color.White.copy(alpha = FoldGlassTokens.SecondaryContentAlpha),
                )
            }
        }
    }
}

/**
 * Bottom-end of the host. Book: inside the end pane. Tabletop: wholly below the hinge. Each is [HingeClearance] clear.
 * Flat/cover: no change. With a [foldMiniPlayerEndPane] in composition, the card also starts at or after that pane's
 * start (never narrower than [FoldMiniPlayerMinWidth]). The layout takes the host's whole size (it takes no touches)
 * to see where the hinge crosses it.
 */
@Composable
internal fun Modifier.foldMiniPlayerPane(): Modifier {
    val hinge = rememberHingeSpan(halfOpenedOnly = true)
    val hostX = remember { mutableFloatStateOf(0f) }
    return then(hinge.modifier).onPlaced { hostX.floatValue = it.positionInRoot().x }.layout { measurable, constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val clearance = HingeClearance.roundToPx()
        val vertical = with(hinge) { verticalIn(width) }
        val horizontal = with(hinge) { horizontalIn(height) }
        val paneWidth = when {
            vertical == null -> width
            layoutDirection == LayoutDirection.Ltr -> width - vertical.end - clearance
            else -> vertical.first - clearance
        }
        val paneHeight = if (horizontal == null) height else height - horizontal.end - clearance
        val endPaneWidth = endPaneStart.floatValue.takeUnless { it.isNaN() }?.let { start ->
            val room = if (layoutDirection == LayoutDirection.Ltr) hostX.floatValue + width - start else start - hostX.floatValue
            maxOf(room.roundToInt(), FoldMiniPlayerMinWidth.roundToPx())
        } ?: width
        val placeable = measurable.measure(
            Constraints(maxWidth = minOf(paneWidth, endPaneWidth).coerceAtLeast(0), maxHeight = paneHeight.coerceAtLeast(0)),
        )
        layout(width, height) { placeable.placeRelative(width - placeable.width, height - placeable.height) }
    }
}

/** The window (root) px of the start edge of the pane [foldMiniPlayerEndPane] marks; NaN while none is shown. */
private val endPaneStart = mutableFloatStateOf(Float.NaN)

/** The pane that last published [endPaneStart]; only it clears the start, so a pane leaving late keeps a newer one's. */
private var endPaneOwner: EndPaneNode? = null

/**
 * Marks the pane the docked card belongs to. While a pane carrying this modifier is in composition, the card's start
 * stays at or after that pane's start (window coordinates), and its width shrinks to fit (never below 280 dp).
 * A pane on a tab kept composed in the background ([LocalScreenActive] false) does not count.
 */
internal fun Modifier.foldMiniPlayerEndPane(): Modifier = this then EndPaneElement

private data object EndPaneElement : ModifierNodeElement<EndPaneNode>() {
    override fun create() = EndPaneNode()
    override fun update(node: EndPaneNode) = Unit
}

private class EndPaneNode :
    Modifier.Node(), LayoutAwareModifierNode, CompositionLocalConsumerModifierNode, ObserverModifierNode {
    private var start = Float.NaN
    private var screenActive = true

    override fun onAttach() = onObservedReadsChanged()

    override fun onObservedReadsChanged() {
        observeReads { screenActive = currentValueOf(LocalScreenActive) }
        publish()
    }

    override fun onPlaced(coordinates: LayoutCoordinates) {
        val left = coordinates.positionInRoot().x
        start = if (requireLayoutDirection() == LayoutDirection.Ltr) left else left + coordinates.size.width
        publish()
    }

    override fun onDetach() = clear()

    private fun publish() {
        if (!screenActive) return clear()
        endPaneOwner = this
        endPaneStart.floatValue = start
    }

    private fun clear() {
        if (endPaneOwner !== this) return
        endPaneOwner = null
        endPaneStart.floatValue = Float.NaN
    }
}
