package com.nuvio.app.foldable

/**
 * The floor for every window scale, PiP or not: r011's scale for a 135 dp PiP window (135 / 360), about 6.75 sp
 * at 18 sp. Below it text is barely legible, so smaller windows keep it too: PiP from the inner screen
 * (135 / 840 ≈ 0.16) and a short split-screen strip alike.
 */
internal const val MinSubtitleWindowScale = 0.375f

/** The scale when the full-size height is unknown, for the styled overlay and the Exo subtitle view alike. */
internal const val UnknownSizeSubtitleWindowScale = 0.4f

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
