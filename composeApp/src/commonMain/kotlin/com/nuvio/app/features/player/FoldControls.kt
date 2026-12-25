package com.nuvio.app.features.player

import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.FoldPosture
import com.nuvio.app.core.ui.LocalFoldPosture
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvioTypeScale
import com.nuvio.app.foldable.hinge.FoldBend
import com.nuvio.app.foldable.hinge.LocalFoldBend
import com.nuvio.app.foldable.hinge.rememberFoldBend
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.layout.Layout
import com.nuvio.app.foldable.end
import com.nuvio.app.foldable.rememberHingeSpan
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.util.lerp
import com.nuvio.app.core.ui.Fold
import kotlin.math.roundToInt
import com.nuvio.app.foldable.player.foldGlassOverLight
import com.nuvio.app.foldable.player.foldPlayerGlass
import com.nuvio.app.foldable.player.foldPlayerLit
import com.nuvio.app.foldable.motion.pressScale
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource

/** What stays of the tabletop controls while they are locked: the light and one button. */
@Composable
internal fun FoldLockedControls(
    onUnlock: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize().foldPlayerLit(), contentAlignment = Alignment.Center) {
        val press = remember { MutableInteractionSource() }
        Row(
            modifier = Modifier
                .pressScale(press)
                .foldPlayerGlass(foldGlassOverLight())
                .clickable(press, LocalIndication.current, role = Role.Button, onClick = onUnlock)
                .height(64.dp)
                .padding(horizontal = 28.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.LockOpen, null, tint = Color.White, modifier = Modifier.size(NuvioTokens.Icon.lg))
            Spacer(Modifier.width(12.dp))
            Text(
                text = stringResource(Res.string.compose_player_unlock_controls),
                style = MaterialTheme.nuvioTypeScale.bodyLg.copy(fontWeight = FontWeight.SemiBold),
                color = Color.White,
            )
        }
    }
}

/**
 * Centres [content] horizontally. In book posture, when the hinge crosses this layout, it is centred in the wider
 * side instead (the right one on a tie), so the controls never sit on the fold.
 */
@Composable
internal fun ClearOfBookHinge(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val hinge = rememberHingeSpan(halfOpenedOnly = true)
    Layout(content, modifier.fillMaxWidth().then(hinge.modifier)) { measurables, constraints ->
        val placeable = measurables.single().measure(constraints.copy(minWidth = 0))
        val width = constraints.maxWidth
        val span = with(hinge) { verticalIn(width) }
        val rightIsWider = span != null && width - span.end >= span.first
        val sideStart = if (span != null && rightIsWider) span.end else 0
        val sideEnd = if (span != null && !rightIsWider) span.first else width
        layout(width, placeable.height) {
            placeable.place(sideStart + ((sideEnd - sideStart - placeable.width) / 2f).roundToInt(), 0)
        }
    }
}

/**
 * Moves the player between flat and tabletop posture: [videoModifier] shrinks the video from the full screen to the
 * half above the hinge, and [controlsModifier] slides the fold controls up from the bottom edge into the half below
 * it, both as far as [FoldBend] has got.
 *
 * The bend is read only while laying out, so it relayouts the video without recomposing or recreating it.
 */
@Stable
internal class TabletopPostureSplit {
    private var fold by mutableStateOf<Fold?>(null)
    private var bend by mutableStateOf<FoldBend?>(null)

    // 0 = flat (the video fills the screen), 1 = tabletop.
    private val progress get() = bend?.amount ?: 0f

    /** Goes on the video and its overlays, which fill the screen when flat. */
    val videoModifier: Modifier = Modifier.layout { measurable, constraints ->
        val top = fold?.top?.roundToPx()?.coerceAtMost(constraints.maxHeight)
        val height = if (top == null) constraints.maxHeight else lerp(constraints.maxHeight, top, progress)
        val placeable = measurable.measure(Constraints.fixed(constraints.maxWidth, height))
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }

    /** Goes on the fold controls, which fill the screen and are laid out in the half below the hinge. */
    val controlsModifier: Modifier = Modifier.layout { measurable, constraints ->
        val top = fold?.bottom?.roundToPx()?.coerceAtMost(constraints.maxHeight) ?: 0
        val placeable = measurable.measure(Constraints.fixed(constraints.maxWidth, constraints.maxHeight - top))
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeable.place(0, lerp(constraints.maxHeight, top, progress))
        }
    }

    /** Whether the fold controls are on screen: in tabletop, and on their way in or out. */
    fun controlsShown(tabletop: Boolean): Boolean = tabletop || (fold != null && bend?.begun == true)

    /** Splits along [tabletopFold], or along the crease of the open screen when that is null, while it [canSplit]. */
    @Composable
    fun Follow(tabletopFold: Fold?, canSplit: Boolean = true) {
        val crease = LocalFoldPosture.current?.takeIf { it.orientation == FoldPosture.Orientation.Horizontal }?.hinge
        val split = tabletopFold ?: crease?.let { Fold(it.top, it.bottom) }
        val current = LocalFoldBend.current ?: rememberFoldBend(tabletopFold != null)
        SideEffect {
            fold = split?.takeIf { canSplit }
            bend = current
        }
    }
}
