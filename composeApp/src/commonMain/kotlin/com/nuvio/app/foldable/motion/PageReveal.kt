package com.nuvio.app.foldable.motion

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection

/**
 * A back swipe between pages within a page: the page slides off with the finger and uncovers the one it came from. The
 * pages have no background of their own, so the one below is drawn only where the top one has left.
 */
@Stable
internal class PageReveal(private val swipe: BackSwipe, step: Modifier, rtl: Boolean) {
    /** Whether the page below is wanted. */
    val uncovers by derivedStateOf { swipe.progress > 0f }

    val page: Modifier = step.graphicsLayer {
        translationX = (if (rtl) -1 else 1) * size.width * swipe.progress
    }

    val below: Modifier = Modifier.clearAndSetSemantics {}.drawWithContent {
        val edge = size.width * swipe.progress
        clipRect(left = if (rtl) size.width - edge else 0f, right = if (rtl) size.width else edge) { this@drawWithContent.drawContent() }
    }
}

/** [order] says which side a page comes from when it is opened or left without a swipe. */
@Composable
internal fun rememberPageReveal(page: Any?, order: Int, backEnabled: Boolean, onBack: () -> Unit): PageReveal {
    val scope = rememberCoroutineScope()
    val swipe = remember(page) { BackSwipe(scope) }
    BackSwipeEvents(
        enabled = backEnabled,
        onStart = swipe::start,
        onMove = { swipe.follow(it.progress) },
        onCancel = { swipe.release(0f) },
        // Without a finger there is nothing to uncover: the page before steps in by itself.
        onBack = { if (swipe.progress > 0f) swipe.release(1f, onBack) else onBack() },
    )
    val step = rememberPageStep(page, order, swipe, follows = false)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    return remember(swipe, step, rtl) { PageReveal(swipe, step, rtl) }
}
