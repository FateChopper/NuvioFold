package com.nuvio.app.foldable.glass

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioTokens

/** The clear, refractive looks of design/glass-r024/spec.md (direction A), one per kind of surface. */
internal object FoldGlassTokens {
    /** The tint and the opaque colour of every look. */
    val Tint = Color(0xFF1C1C1E)

    /** The luminance a finished pixel may reach behind white (≥ 6:1) and white α [SecondaryContentAlpha] text (≥ 4.5:1). */
    const val TextLuminance = 0.12f

    /** As [TextLuminance] where accent-coloured text sits. */
    const val AccentTextLuminance = 0.10f

    /** The tint α where the shader can't adapt it to each pixel: [TextLuminance] and the [Sheen] hold over pure white. */
    const val FallbackAlpha = 0.73f

    /** The white at the top of glass drawn without the shader, fading out downwards. */
    const val Sheen = 0.05f

    /** Panels over still, already blurred art: rating chips, settings groups. */
    val E1 = FoldGlassStyle(
        alphaFloor = 0.30f,
        blurRadius = 32.dp,
        rimTopAlpha = 0.42f,
        rimBottomAlpha = 0.06f,
        specular = 0.36f,
        cornerRadius = 28.dp,
    )

    /** The tint α of [E1] panels over the Settings ambience, which is dark enough for text on its own. */
    const val AmbientPanelAlpha = 0.30f

    /** Floating bars: nav rail, cover bar, mini player. */
    val E2 = FoldGlassStyle(
        alphaFloor = 0.16f,
        blurRadius = 8.dp,
        lens = 12.dp,
        lensBand = 18.dp,
        magnification = 0.035f,
        saturation = 1.25f,
        rimTopAlpha = 0.46f,
        rimBottomAlpha = 0.10f,
        specular = 0.46f,
        shadowRadius = 14.dp,
        shadowAlpha = 0.34f,
        cornerRadius = NuvioTokens.Radius.full,
    )

    /** The selected item inside another surface ([FoldGlassPill]). A little brighter than it, so only full white goes on top. */
    val Pill = FoldGlassStyle(
        alphaFloor = 0f,
        blurRadius = 8.dp,
        lens = 12.dp,
        lensBand = 14.dp,
        magnification = 0.05f,
        lift = 0.10f,
        lumTarget = 0.16f,
        rimTopAlpha = 0.60f,
        rimBottomAlpha = 0.12f,
        specular = 0.50f,
        shadowRadius = 4.dp,
        shadowAlpha = 0.18f,
        cornerRadius = NuvioTokens.Radius.full,
    )

    /** Round buttons and small bars over the ambient image, which is already blurred, so they have no blur of their own. */
    val Button = FoldGlassStyle(
        alphaFloor = 0.10f,
        blurRadius = 0.dp,
        lift = 0.10f,
        rimTopAlpha = 0.60f,
        rimBottomAlpha = 0.12f,
        specular = 0.68f,
        cornerRadius = NuvioTokens.Radius.full,
    )

    /** The selected item on a [Button] panel; white text on it keeps 4.5:1. */
    val Bead = Pill.copy(lift = 0.12f, rimTopAlpha = 0.85f, rimBottomAlpha = 0.20f, specular = 0.70f)

    /** Sheets, dialogs and menus. Bright enough to show the page behind, dark enough for accent-coloured text. */
    val E3 = FoldGlassStyle(
        alphaFloor = 0.24f,
        lumTarget = AccentTextLuminance,
        blurRadius = 24.dp,
        lens = 12.dp,
        lensBand = 18.dp,
        lift = 0.07f,
        saturation = 1.7f,
        rimTopAlpha = 0.60f,
        rimBottomAlpha = 0.50f,
        specular = 0.50f,
        shadowRadius = 44.dp,
        shadowAlpha = 0.50f,
        cornerRadius = 36.dp,
        tint = Color(0xFF0E0D13),
    )

    /** Player controls over video. Tint and rim only: the video under them is never sampled, bent or blurred. */
    val E4 = FoldGlassStyle(
        alphaFloor = FallbackAlpha,
        blurRadius = 0.dp,
        rimTopAlpha = 0.55f,
        rimBottomAlpha = 0.12f,
        specular = 0.50f,
        cornerRadius = NuvioTokens.Radius.full,
        tint = Color(0xFF0E0D13),
    )

    /** Text and icons on glass stay this far inside the edge, clear of the rim and specular band. */
    val TextEdgeInset: Dp = 12.dp

    /** Secondary text and idle icons on glass: white at this α keeps ≥ 4.5:1 at [TextLuminance]. */
    const val SecondaryContentAlpha = 0.85f
}
