package com.nuvio.app.foldable

/** The kinds of window whose subtitle size the user sets apart (#10). */
internal enum class SubtitleSizeClass { COVER, INNER, TABLETOP_PANE, PIP }

/** Below this smallest width the window is the cover screen or a phone. */
private const val InnerMinSmallestWidthDp = 600f

/** PIP if [inPip]; else TABLETOP_PANE if [tabletop]; else COVER below 600 dp smallest width; else INNER. */
internal fun subtitleSizeClass(widthDp: Float, heightDp: Float, tabletop: Boolean, inPip: Boolean): SubtitleSizeClass =
    when {
        inPip -> SubtitleSizeClass.PIP
        tabletop -> SubtitleSizeClass.TABLETOP_PANE
        minOf(widthDp, heightDp) < InnerMinSmallestWidthDp -> SubtitleSizeClass.COVER
        else -> SubtitleSizeClass.INNER
    }

/**
 * The user's subtitle size per [SubtitleSizeClass]. Held in memory for now: persisting it in the player settings
 * storage needs files outside this round's grant (r015).
 */
internal object SubtitleSizeByClass {
    private val scales = mutableMapOf<SubtitleSizeClass, Float>()

    /** The device-local size multiplier for [sizeClass]; 1f when unset. Never synced or backed up. */
    fun scale(sizeClass: SubtitleSizeClass): Float = scales[sizeClass] ?: 1f

    /** Stores [scale] clamped to 0.5f..2f. */
    fun setScale(sizeClass: SubtitleSizeClass, scale: Float) {
        scales[sizeClass] = scale.coerceIn(0.5f, 2f)
    }
}
