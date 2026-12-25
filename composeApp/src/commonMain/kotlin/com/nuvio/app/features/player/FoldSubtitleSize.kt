package com.nuvio.app.features.player

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.nuvio.app.foldable.SubtitleSizeByClass
import com.nuvio.app.foldable.rememberSubtitleSizeClass

/**
 * The user's "Size on this screen" multiplier for the current window (#10, E2b), PIP when [inPip].
 * Snapshot-observable: a player reading it recomposes when the user steps the size.
 */
@Composable
internal fun subtitleClassScale(inPip: Boolean): Float = SubtitleSizeByClass.scale(rememberSubtitleSizeClass(inPip))

/** The subtitle size the player draws: the user's font size [baseSp] times the window's [classScale]. */
internal fun effectiveSubtitleSizeSp(baseSp: Int, classScale: Float): Float = baseSp * classScale

/**
 * Remembers what was last applied to a subtitle view, so the style is set again only when the view, the style,
 * the PiP video height or the window's size multiplier changes.
 */
internal class SubtitleStyleGuard {
    private var view: Any? = null
    private var applied: Triple<SubtitleStyleState, Float?, Float>? = null

    fun shouldApply(view: Any, style: SubtitleStyleState, pipVideoHeightPx: Float?, classScale: Float): Boolean {
        val next = Triple(style, pipVideoHeightPx, classScale)
        if (this.view === view && applied == next) return false
        this.view = view
        applied = next
        return true
    }
}

/**
 * [StyledSubtitleOverlay] with the user's "Size on this screen" for the current window: userScale = subtitleClassScale(inPip).
 * [scale] is the engine's PiP/short-window scale, capped as before; the user's scale applies after the cap.
 */
@Composable
internal fun FoldStyledSubtitleOverlay(
    cues: StyledSubtitleCues,
    style: SubtitleStyleState,
    scale: Float = 1f,
    inPip: Boolean = false,
    modifier: Modifier = Modifier,
) = StyledSubtitleOverlay(cues, style, modifier, scale = scale, userScale = subtitleClassScale(inPip))

/** The libass font scale ExoPlayer applies: the ASS style's own scale times the window's size multiplier. */
internal fun assFontScale(assScale: Double, classScale: Float): Float = (assScale * classScale).toFloat()
