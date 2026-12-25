package com.nuvio.app.foldable.motion

import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedDispatcher

/** Real back events, as the system sends them for a swipe from the left edge. */
internal fun OnBackPressedDispatcher.startSwipe() = dispatchOnBackStarted(backEvent(0f))
internal fun OnBackPressedDispatcher.moveSwipe(progress: Float) = dispatchOnBackProgressed(backEvent(progress))
internal fun OnBackPressedDispatcher.cancelSwipe() = dispatchOnBackCancelled()
internal fun OnBackPressedDispatcher.commitSwipe() = onBackPressed()

private fun backEvent(progress: Float) =
    BackEventCompat(touchX = 0f, touchY = 0f, progress = progress, swipeEdge = BackEventCompat.EDGE_LEFT)
