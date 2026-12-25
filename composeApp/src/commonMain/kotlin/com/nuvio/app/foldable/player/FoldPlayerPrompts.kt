package com.nuvio.app.foldable.player

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.nuvio.app.foldable.dock.FoldDockSide
import com.nuvio.app.foldable.motion.FoldMotion
import kotlin.math.roundToInt

/** Below this height the next-episode card shrinks, to leave the transport beside it free. */
internal val FoldPromptShortWindow = 480.dp

private val PromptGap = 12.dp

/**
 * Makes way for the next-episode [card], as far as [progress] has got: beside it when both are at the hand's side, above
 * it where the row is too narrow for the two. Read in the layout phase only.
 */
internal fun Modifier.foldClearOfCard(hand: FoldDockSide, card: () -> IntSize, progress: () -> Float): Modifier =
    layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val gap = PromptGap.roundToPx()
        val aside = card().width + gap
        val fits = placeable.width + aside <= constraints.maxWidth
        val x = when {
            !fits || hand == FoldDockSide.Bottom -> 0
            hand == FoldDockSide.Right -> -aside
            else -> aside
        }
        val y = if (fits) 0 else -(card().height + gap)
        layout(placeable.width, placeable.height) {
            placeable.place((x * progress()).roundToInt(), (y * progress()).roundToInt())
        }
    }

/** Skip Intro and the next-episode card grow into place and shrink away again. */
internal val foldPromptEnter = fadeIn(FoldMotion.fade()) + scaleIn(FoldMotion.settle(), initialScale = FoldMotion.RecedeScale)
internal val foldPromptExit = fadeOut(FoldMotion.fade()) + scaleOut(FoldMotion.settle(), targetScale = FoldMotion.RecedeScale)
