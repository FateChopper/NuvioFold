package com.nuvio.app.foldable.dock

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.nuvio.app.foldable.motion.FoldMotion

/**
 * [foldDockContentPadding] that slides over when [side] changes. It changes only as it is read, so a page that reads it in
 * the layout phase moves without recomposing.
 */
@Composable
internal fun rememberFoldDockSlidingPadding(side: FoldDockSide, animated: Boolean): PaddingValues {
    val left = foldDockContentPadding(FoldDockSide.Left).calculateLeftPadding(LayoutDirection.Ltr)
    val right = foldDockContentPadding(FoldDockSide.Right).calculateRightPadding(LayoutDirection.Ltr)
    val target = if (side == FoldDockSide.Left) 1f else 0f
    val leftShare = remember { Animatable(target) }
    LaunchedEffect(target, animated) {
        if (animated) leftShare.animateTo(target, FoldMotion.travel()) else leftShare.snapTo(target)
    }
    return remember(left, right) { SlidingPadding(left, right, leftShare::value) }
}

private class SlidingPadding(private val left: Dp, private val right: Dp, private val leftShare: () -> Float) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection) = left * leftShare()
    override fun calculateRightPadding(layoutDirection: LayoutDirection) = right * (1f - leftShare())
    override fun calculateTopPadding() = 0.dp
    override fun calculateBottomPadding() = 0.dp
}
