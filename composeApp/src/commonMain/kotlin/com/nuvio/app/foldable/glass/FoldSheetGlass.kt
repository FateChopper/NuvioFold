package com.nuvio.app.foldable.glass

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import com.nuvio.app.core.ui.LocalNuvioThemeTokens
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.foldable.motion.FoldMotion
import com.nuvio.app.foldable.motion.dialogFrameRate
import com.nuvio.app.foldable.motion.recedeWithBack
import com.nuvio.app.foldable.motion.rememberArrival
import com.nuvio.app.foldable.motion.rememberWindowBackSwipe
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource

/** How much the page behind a sheet or menu is dimmed. */
internal const val FoldSheetDim = 0.34f

/** The app itself, as glass in a window above it sees it. Recorded only while such glass is open. */
internal class FoldSheetBackdrop {
    val state = HazeState()
    var readers by mutableIntStateOf(0)
}

private val LocalFoldSheetBackdrop = staticCompositionLocalOf<FoldSheetBackdrop?> { null }

/** Makes [content] the backdrop of every sheet, dialog and dropdown menu opened from it. */
@Composable
internal fun FoldSheetBackdropHost(content: @Composable () -> Unit) {
    val backdrop = remember { FoldSheetBackdrop() }
    CompositionLocalProvider(LocalFoldSheetBackdrop provides backdrop) {
        Box(
            Modifier.fillMaxSize().then(if (backdrop.readers > 0) Modifier.hazeSource(backdrop.state) else Modifier),
            propagateMinConstraints = true,
        ) { content() }
    }
}

/** Keeps [content] out of every backdrop: sheets opened from it are tinted instead, so none records the video in it. */
@Composable
internal fun FoldSheetsWithoutBackdrop(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalFoldSheetBackdrop provides null, content)

/** The glass pane of every sheet, dialog and menu. [content] gets colours that stay readable on it. */
@Composable
internal fun FoldSheetGlass(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = FoldGlassTokens.E3.cornerRadius,
    content: @Composable BoxScope.() -> Unit,
) {
    val backdrop = LocalFoldSheetBackdrop.current
    if (backdrop != null) {
        DisposableEffect(backdrop) {
            backdrop.readers++
            onDispose { backdrop.readers-- }
        }
    }
    FoldSheetGlass(backdrop?.state, modifier, cornerRadius, content)
}

/** As above, over [hazeState]. */
@Composable
internal fun FoldSheetGlass(
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = FoldGlassTokens.E3.cornerRadius,
    content: @Composable BoxScope.() -> Unit,
) {
    val solid = rememberFoldGlassPolicyTier() == FoldGlassTier.Solid
    val sheetColor = MaterialTheme.nuvio.colors.surfaceSheet
    val style = remember(cornerRadius, solid, sheetColor) {
        FoldGlassTokens.E3.copy(cornerRadius = cornerRadius, tint = if (solid) sheetColor else FoldGlassTokens.E3.tint)
    }
    FoldGlassSurface(style, hazeState, modifier) {
        FoldOnGlass(enabled = !solid, wells = true) { this@FoldGlassSurface.content() }
    }
}

/** The grip at the top of a sheet that can be dragged down. */
@Composable
internal fun FoldSheetHandle(modifier: Modifier = Modifier) = Box(
    modifier
        .padding(top = NuvioTokens.Space.s10, bottom = NuvioTokens.Space.s4)
        .size(NuvioTokens.Space.s40, NuvioTokens.Space.s4)
        .background(MaterialTheme.nuvio.colors.textPrimary.copy(alpha = 0.34f), CircleShape),
)

/** A dialog's pane grows into place; its window fades it out again ([FoldDialogExit]). */
@Composable
internal fun FoldDialogGlass(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val arrival = rememberArrival(0, FoldMotion.settle())
    FoldDialogExit()
    val backSwipe = rememberWindowBackSwipe()
    FoldSheetGlass(
        modifier.dialogFrameRate().recedeWithBack(backSwipe).graphicsLayer {
            alpha = arrival.value.coerceIn(0f, 1f)
            scaleX = FoldMotion.RecedeScale + (1f - FoldMotion.RecedeScale) * arrival.value
            scaleY = scaleX
        },
        content = content,
    )
}

/** Gives the dialog window this is called in the app's exit animation, where the platform closes it. */
@Composable
internal expect fun FoldDialogExit()

/**
 * Theme colours for [content] on glass: secondary text and errors light enough to read. Cards and fields become sunken
 * [wells] in a sheet, or raised [panels] on a page.
 */
@Composable
internal fun FoldOnGlass(enabled: Boolean, wells: Boolean = false, panels: Boolean = false, content: @Composable () -> Unit) {
    val tokens = MaterialTheme.nuvio
    val scheme = MaterialTheme.colorScheme
    val secondary = Color.White.copy(alpha = FoldGlassTokens.SecondaryContentAlpha)
    val card = if (wells) GlassWell else GlassPanel
    val themeTokens = remember(tokens, enabled, wells, panels) {
        val text = tokens.colors.copy(textMuted = secondary, danger = FoldAmbienceDanger)
        when {
            !enabled -> tokens
            wells -> tokens.copy(colors = text.copy(textSecondary = secondary, surfaceCard = card, surfaceElevated = card))
            panels -> tokens.copy(colors = text.copy(textSecondary = secondary, surface = card, surfaceCard = card, surfaceElevated = card))
            else -> tokens.copy(colors = text)
        }
    }
    val themeScheme = remember(scheme, enabled, wells, panels) {
        val text = scheme.copy(onSurfaceVariant = secondary, error = FoldAmbienceDanger)
        val cards = text.copy(
            surfaceVariant = card,
            surfaceContainerLow = card,
            surfaceContainer = card,
            surfaceContainerHigh = card,
            surfaceContainerHighest = card,
        )
        when {
            !enabled -> scheme
            wells -> cards
            panels -> cards.copy(surface = card)
            else -> text
        }
    }
    CompositionLocalProvider(LocalNuvioThemeTokens provides themeTokens) {
        MaterialTheme(colorScheme = themeScheme) {
            if (wells) CompositionLocalProvider(LocalContentColor provides themeTokens.colors.textPrimary, content) else content()
        }
    }
}

private val GlassWell = Color.Black.copy(alpha = 0.24f)

/** A shade of light grey: also where a screen makes it more opaque, white text stays readable on it. */
internal val GlassPanel = Color(0xFF5A5A64).copy(alpha = 0.28f)
