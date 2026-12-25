package com.nuvio.app.foldable

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.unit.width
import com.nuvio.app.core.ui.FoldPosture
import com.nuvio.app.core.ui.LocalFoldPosture
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.PosterZoomOverlayAction
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.foldable.glass.FoldSheetGlass
import com.nuvio.app.foldable.glass.FoldSheetHandle
import com.nuvio.app.foldable.motion.arriving
import com.nuvio.app.foldable.motion.pressScale
import com.nuvio.app.foldable.motion.rememberArrival
import dev.chrisbanes.haze.HazeState

private val SheetWidth = 388.dp
private val BesideWidth = 600.dp
private val SheetMargin = 16.dp
private val ShortPane = 480.dp
private val RowHeight = 52.dp

private const val FirstRowDelay = 60
private const val RowStagger = 45

/** Where the poster menu may stand in the window, and whether its poster goes beside the rows because the pane is short. */
@Immutable
internal class PosterMenuPane(val bounds: DpRect, val short: Boolean, val underHinge: Boolean)

/** The end half of a wide window or of one with an upright hinge, the lower pane in tabletop, else the whole window. */
@Composable
internal fun posterMenuPane(width: Dp, height: Dp): PosterMenuPane {
    val posture = LocalFoldPosture.current
    val ltr = LocalLayoutDirection.current == LayoutDirection.Ltr
    val window = DpRect(0.dp, 0.dp, width, height)
    val fold = posture?.toFold()
    val hinge = posture?.takeIf { it.orientation == FoldPosture.Orientation.Vertical }?.hinge
    val bounds = when {
        fold != null -> window.copy(top = fold.bottom)
        hinge != null -> if (ltr) window.copy(left = hinge.right) else window.copy(right = hinge.left)
        width >= 600.dp && height >= 600.dp -> if (ltr) window.copy(left = width / 2) else window.copy(right = width / 2)
        else -> window
    }
    return PosterMenuPane(bounds, short = bounds.height < ShortPane || fold != null, underHinge = fold != null)
}

/** The poster at rest in the menu's header. */
internal fun posterMenuPosterSize(aspect: Float): DpSize {
    val width = if (aspect > 1f) 160.dp else 104.dp
    return DpSize(width, width / aspect)
}

/** Where the menu's parts rest, in root px, whatever its current translation. */
internal class PosterZoomSheetPlace {
    var slot by mutableStateOf<Rect?>(null)
    var root = Offset.Zero

    /** How far the sheet moves to be out of the window. */
    var travel = 0f
    var sheet: LayoutCoordinates? = null
    var content: LayoutCoordinates? = null
}

/** The glass sheet of a poster's long-press menu, with room for the poster in its header. */
@Composable
internal fun BoxScope.FoldPosterMenu(
    pane: PosterMenuPane,
    aspect: Float,
    title: String,
    subtitle: String?,
    actions: List<PosterZoomOverlayAction>,
    enabled: Boolean,
    hazeState: HazeState,
    place: PosterZoomSheetPlace,
    open: () -> Float,
    presence: () -> Float,
    onSelected: (PosterZoomOverlayAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val insets = WindowInsets.safeDrawing.asPaddingValues()
    val bottom = maxOf(SheetMargin, insets.calculateBottomPadding())
    val top = if (pane.underHinge) HingeClearance else maxOf(SheetMargin, insets.calculateTopPadding())
    val density = LocalDensity.current
    val poster: @Composable () -> Unit = {
        Box(
            Modifier.size(posterMenuPosterSize(aspect)).onGloballyPositioned { slot ->
                val sheet = place.sheet ?: return@onGloballyPositioned
                val content = place.content ?: return@onGloballyPositioned
                val rest = sheet.positionInRoot() + content.localPositionOf(slot, Offset.Zero)
                place.slot = Rect(rest, slot.size.toSize())
            },
        )
    }
    Box(
        Modifier
            .align(AbsoluteAlignment.TopLeft)
            .absoluteOffset(pane.bounds.left, pane.bounds.top)
            .size(pane.bounds.width, pane.bounds.height)
            .padding(start = SheetMargin, top = top, end = SheetMargin, bottom = bottom),
        contentAlignment = if (pane.underHinge) Alignment.TopCenter else Alignment.BottomCenter,
    ) {
        Box(
            modifier
                .widthIn(max = if (pane.short) BesideWidth else SheetWidth)
                .onPlaced {
                    place.sheet = it
                    place.travel = with(density) {
                        if (pane.underHinge) pane.bounds.height.toPx() else it.size.height + bottom.toPx()
                    }
                }
                .graphicsLayer {
                    translationY = (1f - open()) * place.travel
                    alpha = presence()
                }
                .onPlaced { place.content = it },
        ) {
            FoldSheetGlass(
                hazeState,
                Modifier
                    .pointerInput(Unit) { detectTapGestures {} }
                    .semantics { paneTitle = title },
            ) {
                if (pane.short) {
                    Row(Modifier.padding(SheetMargin), horizontalArrangement = Arrangement.spacedBy(SheetMargin)) {
                        Column(
                            Modifier.width(if (pane.bounds.width >= BesideWidth) 180.dp else posterMenuPosterSize(aspect).width),
                            verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
                        ) {
                            poster()
                            PosterMenuTitle(title, subtitle, MaterialTheme.typography.titleMedium)
                        }
                        PosterMenuRows(actions, enabled, onSelected, Modifier.weight(1f))
                    }
                } else {
                    Column(Modifier.padding(bottom = NuvioTokens.Space.s12)) {
                        FoldSheetHandle(Modifier.align(Alignment.CenterHorizontally))
                        Row(
                            Modifier.padding(horizontal = NuvioTokens.Space.s20, vertical = NuvioTokens.Space.s12),
                            horizontalArrangement = Arrangement.spacedBy(SheetMargin),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            poster()
                            PosterMenuTitle(title, subtitle, MaterialTheme.typography.titleLarge)
                        }
                        PosterMenuRows(actions, enabled, onSelected, Modifier.padding(horizontal = NuvioTokens.Space.s8))
                    }
                }
            }
        }
    }
}

@Composable
private fun PosterMenuTitle(title: String, subtitle: String?, style: TextStyle) {
    val colors = MaterialTheme.nuvio.colors
    Column(verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4)) {
        Text(title, color = colors.textPrimary, style = style, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
        if (!subtitle.isNullOrBlank()) {
            Text(subtitle, color = colors.textSecondary, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The actions, each rising into place a little after the one above it. */
@Composable
private fun PosterMenuRows(
    actions: List<PosterZoomOverlayAction>,
    enabled: Boolean,
    onSelected: (PosterZoomOverlayAction) -> Unit,
    modifier: Modifier = Modifier,
) = Column(modifier.verticalScroll(rememberScrollState())) {
    val colors = MaterialTheme.nuvio.colors
    actions.forEachIndexed { index, action ->
        val ink = if (action.isDestructive) colors.danger else colors.textPrimary
        val press = remember { MutableInteractionSource() }
        Row(
            modifier = Modifier
                .arriving(rememberArrival(FirstRowDelay + index * RowStagger))
                .pressScale(press)
                .fillMaxWidth()
                .clip(MaterialTheme.nuvio.shapes.compactCard)
                .clickable(press, LocalIndication.current, enabled, role = Role.Button) { onSelected(action) }
                .heightIn(min = RowHeight)
                .padding(horizontal = NuvioTokens.Space.s14),
            horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s16),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(action.icon, contentDescription = null, Modifier.size(24.dp), ink)
            Text(
                action.label,
                color = ink,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
