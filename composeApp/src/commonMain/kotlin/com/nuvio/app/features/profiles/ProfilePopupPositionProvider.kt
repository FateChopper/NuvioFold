package com.nuvio.app.features.profiles

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.PopupPositionProvider

internal class ProfilePopupPositionProvider(
    private val margin: Int,
    private val gap: Int,
    private val preferBelow: Boolean,
    /** Opens towards the middle of the window, its bottom level with the anchor's: for an anchor in a side dock. */
    private val beside: Boolean = false,
    private val onPositioned: (opensBelow: Boolean, availableHeight: Int) -> Unit,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        if (beside) {
            onPositioned(false, windowSize.height - margin * 2)
            val x = if (anchorBounds.center.x > windowSize.width / 2) {
                anchorBounds.left - gap - popupContentSize.width
            } else {
                anchorBounds.right + gap
            }
            return IntOffset(
                x.coerceIn(margin, (windowSize.width - popupContentSize.width - margin).coerceAtLeast(margin)),
                (anchorBounds.bottom - popupContentSize.height)
                    .coerceIn(margin, (windowSize.height - popupContentSize.height - margin).coerceAtLeast(margin)),
            )
        }
        val spaceAbove = anchorBounds.top - gap - margin
        val spaceBelow = windowSize.height - anchorBounds.bottom - gap - margin
        val opensBelow = when {
            spaceBelow > spaceAbove -> true
            spaceAbove > spaceBelow -> false
            else -> preferBelow
        }
        onPositioned(opensBelow, (if (opensBelow) spaceBelow else spaceAbove).coerceAtLeast(0))
        val y = if (opensBelow) {
            anchorBounds.bottom + gap
        } else {
            anchorBounds.top - gap - popupContentSize.height
        }
        val x = if (layoutDirection == LayoutDirection.Ltr) {
            anchorBounds.right - popupContentSize.width
        } else {
            anchorBounds.left
        }
        return IntOffset(
            x.coerceIn(margin, (windowSize.width - popupContentSize.width - margin).coerceAtLeast(margin)),
            y.coerceIn(margin, (windowSize.height - popupContentSize.height - margin).coerceAtLeast(margin)),
        )
    }
}
