package com.nuvio.app.features.themestore

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import com.nuvio.app.core.ui.LocalAppTheme
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.core.ui.NuvioThemeTokens
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.ThemeColorPalette
import com.nuvio.app.core.ui.formatHexColor
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.skin_commissioner_bold
import nuvio.composeapp.generated.resources.skin_commissioner_regular
import nuvio.composeapp.generated.resources.skin_condensed_bold
import nuvio.composeapp.generated.resources.skin_condensed_regular
import nuvio.composeapp.generated.resources.skin_glass_bold
import nuvio.composeapp.generated.resources.skin_glass_regular
import nuvio.composeapp.generated.resources.skin_plain_bold
import nuvio.composeapp.generated.resources.skin_plain_regular
import nuvio.composeapp.generated.resources.skin_rounded_bold
import nuvio.composeapp.generated.resources.skin_rounded_regular
import nuvio.composeapp.generated.resources.skin_source_bold
import nuvio.composeapp.generated.resources.skin_source_regular
import org.jetbrains.compose.resources.Font
import org.jetbrains.compose.resources.FontResource

/** The skin's own fonts, or null for the app's. */
@Composable
internal fun SkinTypeface.fontFamily(): FontFamily? = when (this) {
    SkinTypeface.App -> null
    SkinTypeface.Glass -> family(Res.font.skin_glass_regular, Res.font.skin_glass_bold)
    SkinTypeface.Rounded -> family(Res.font.skin_rounded_regular, Res.font.skin_rounded_bold)
    SkinTypeface.Plain -> family(Res.font.skin_plain_regular, Res.font.skin_plain_bold)
    SkinTypeface.Condensed -> family(Res.font.skin_condensed_regular, Res.font.skin_condensed_bold)
    SkinTypeface.Source -> family(Res.font.skin_source_regular, Res.font.skin_source_bold)
    SkinTypeface.Commissioner -> family(Res.font.skin_commissioner_regular, Res.font.skin_commissioner_bold)
}

/** Two weights each: semibold text takes the bold one. */
@Composable
private fun family(regular: FontResource, bold: FontResource) = FontFamily(
    Font(regular, FontWeight.Normal),
    Font(bold, FontWeight.SemiBold),
    Font(bold, FontWeight.Bold),
)

internal fun SkinPalette.toThemePalette() = ThemeColorPalette(
    secondary = accent,
    secondaryVariant = accentAlt,
    nativeAccentHex = formatHexColor(accent.toArgb() and 0xFFFFFF),
    onSecondary = onAccent,
    onSecondaryVariant = ink,
    focusRing = accent,
    focusBackground = accent.copy(alpha = 0.18f).compositeOver(surface),
    background = background,
    backgroundElevated = surface,
    backgroundCard = card,
)

internal fun SkinPalette.toColorScheme(): ColorScheme {
    val base = if (light) lightColorScheme() else darkColorScheme()
    val container = accent.copy(alpha = 0.18f).compositeOver(surface)
    return base.copy(
        primary = accent,
        onPrimary = onAccent,
        primaryContainer = container,
        onPrimaryContainer = ink,
        secondary = accentAlt,
        onSecondary = ink,
        secondaryContainer = container,
        onSecondaryContainer = ink,
        tertiary = accentAlt,
        background = background,
        onBackground = ink,
        surface = surface,
        onSurface = ink,
        surfaceVariant = card,
        onSurfaceVariant = inkSoft,
        surfaceTint = Color.Transparent,
        surfaceContainerLowest = background,
        surfaceContainerLow = surface,
        surfaceContainer = surface,
        surfaceContainerHigh = card,
        surfaceContainerHighest = card,
        outline = border,
        outlineVariant = border,
        error = if (light) Color(0xFFB3261E) else Color(0xFFFF8A9A),
        onError = if (light) Color.White else Color(0xFF3B0710),
    )
}

/** [tokens] in the skin's shapes and, if it has them, its colours. */
internal fun SkinChoice.applyTo(tokens: NuvioThemeTokens): NuvioThemeTokens {
    if (skin == Skins.Nuvio) return tokens
    val card = RoundedCornerShape(skin.cardCorner)
    val compact = RoundedCornerShape(skin.cardCorner / 2)
    val button = RoundedCornerShape(skin.buttonCorner)
    val shaped = tokens.copy(
        shapes = tokens.shapes.copy(
            card = card,
            compactCard = compact,
            sheet = card,
            dialog = card,
            button = button,
            chip = if (skin.buttonCorner < NuvioTokens.Radius.lg) button else tokens.shapes.chip,
            poster = RoundedCornerShape(skin.posterCorner),
        ),
        components = tokens.components.copy(navItemShape = button, posterRadius = skin.posterCorner),
    )
    val colors = palette ?: return shaped
    val veil = if (colors.light) Color.Black else Color.White
    return shaped.copy(
        colors = tokens.colors.copy(
            textPrimary = colors.ink,
            textSecondary = colors.inkSoft,
            textMuted = colors.inkSoft,
            textDisabled = colors.inkSoft.copy(alpha = 0.5f),
            textInverse = if (colors.light) Color.White else Color(0xFF111111),
            borderSubtle = colors.border.copy(alpha = colors.border.alpha * 0.6f),
            borderDefault = colors.border,
            borderStrong = colors.border,
            overlayHover = veil.copy(alpha = NuvioTokens.Opacity.hover),
            overlayPressed = veil.copy(alpha = NuvioTokens.Opacity.pressed),
            overlaySelected = veil.copy(alpha = NuvioTokens.Opacity.selected),
            shimmer = veil.copy(alpha = 0.10f),
            skeleton = veil.copy(alpha = 0.06f),
        ),
    )
}

internal class SkinPlayButton(val shape: Shape, val fill: Color, val ink: Color)

/** The Play button of a title page, as on the skin's own Home; null for the app's white capsule. */
internal fun SkinChoice.playButton(): SkinPlayButton? {
    val colors = palette ?: return null
    val shape = RoundedCornerShape(skin.buttonCorner)
    return when (skin.home) {
        SkinHomeKind.Nuvio, SkinHomeKind.Panes -> null
        SkinHomeKind.Billboard, SkinHomeKind.Worlds -> SkinPlayButton(shape, colors.ink, colors.background)
        SkinHomeKind.Wide, SkinHomeKind.TileGrid, SkinHomeKind.TileRow -> SkinPlayButton(shape, colors.accent, colors.onAccent)
    }
}

/** How many always-dark pages are showing over a light skin; the system bars follow them. */
private var darkPages by mutableIntStateOf(0)

/** Dark status and navigation bar icons on a light skin, light ones elsewhere. */
@Composable
internal fun SkinSystemBars(choice: SkinChoice) = SystemBarIcons(dark = choice.palette?.light == true && darkPages == 0)

@Composable
internal expect fun SystemBarIcons(dark: Boolean)

/** The time of day the way the device writes it, such as 21:05. */
internal expect fun skinClockText(): String

/**
 * A page with artwork or video behind white text: it stays dark in a light skin, in that skin's own dark palette. In a dark
 * skin [content] is left as it is. What comes before Home stays dark too: the launch logo is white.
 */
@Composable
internal fun SkinDarkPage(content: @Composable () -> Unit) {
    val choice = LocalSkin.current
    // The page keeps its state when the skin changes under it, as it does while a profile is picked.
    val page = remember { movableContentOf { inner: @Composable () -> Unit -> inner() } }
    if (choice.palette?.light != true) return page(content)
    DisposableEffect(Unit) {
        darkPages++
        onDispose { darkPages-- }
    }
    NuvioTheme(choice.dark(), LocalAppTheme.current) { page(content) }
}
