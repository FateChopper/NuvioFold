package com.nuvio.app.foldable

/**
 * The smallest scale: r011's scale for a 135 dp PiP window (135 / 360), about 6.75 sp at 18 sp. Below it PiP text is
 * barely legible, so PiP from the inner screen (135 / 840 ≈ 0.16) keeps it too.
 */
internal const val MinSubtitleWindowScale = 0.375f

/** The scale when the full-size height is unknown. */
private const val UnknownSizeSubtitleWindowScale = 0.4f

/**
 * Subtitle scale for a window [windowHeightPx] tall showing a video drawn [fullHeightPx] tall at full size.
 * 1 at full size; ≤ 0 full → 0.4.
 */
internal fun subtitleWindowScale(windowHeightPx: Float, fullHeightPx: Float): Float =
    if (fullHeightPx <= 0f) {
        UnknownSizeSubtitleWindowScale
    } else {
        (windowHeightPx / fullHeightPx).coerceIn(MinSubtitleWindowScale, 1f)
    }
