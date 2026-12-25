package com.nuvio.app.foldable.glass

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.toSize
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.features.themestore.LocalSkin
import com.nuvio.app.features.themestore.LocalSkinPreview
import com.nuvio.app.foldable.HingeClearance
import com.nuvio.app.foldable.endBeforeVerticalHinge
import com.nuvio.app.foldable.home.FoldAmbientFromArt
import com.nuvio.app.foldable.home.FoldAmbientState
import com.nuvio.app.foldable.home.rememberFoldCalmLight
import com.nuvio.app.foldable.home.rememberFoldLightStyle

/** True where [FoldPageGlass] draws the backdrop, so screens leave theirs out and cards turn to glass. */
internal val LocalFoldAmbience = staticCompositionLocalOf { false }

/** The light of the page's own art over the calm one, lit by [FoldPageArt]. Null where there is no [FoldPageGlass]. */
internal val LocalFoldPageLight = staticCompositionLocalOf<FoldAmbientState?> { null }

/** One of the lights a theme brings for its pages; [center] and [radius] are fractions of the window and its longer side. */
internal class FoldAmbienceLight(val color: Color, val center: Offset, val radius: Float)

/** The theme's danger colour, lighter, for text on the ambience. */
internal val FoldAmbienceDanger = Color(0xFFFFD0DA)

/**
 * A page on glass: a still light behind [content], that of its art or else the calm one ([rememberFoldLightStyle]), whose
 * cards, fields and chips are tinted panels over it. The light is smooth already, so none of them needs a blur. Solid glass
 * and reduced transparency keep the plain look. A page over a backdrop that is there already draws none ([backdrop]). One of
 * wide rows ([rows]) stays in the start half of a bent book, clear of the hinge.
 */
@Composable
internal fun FoldPageGlass(backdrop: Boolean = true, rows: Boolean = false, content: @Composable () -> Unit) {
    val glass = rememberFoldGlassPolicyTier() != FoldGlassTier.Solid
    // A skin with lights of its own keeps them, whatever art the page shows.
    val light = if (glass && backdrop && LocalSkin.current.skin.lights == null) rememberPageLight() else null
    CompositionLocalProvider(LocalFoldAmbience provides glass, LocalFoldPageLight provides light) {
        FoldOnGlass(glass, panels = true) {
            val lit = if (glass && backdrop) Modifier.foldPageLight() else Modifier
            Box(if (rows) lit.endBeforeVerticalHinge(halfOpenedOnly = true) else lit) { content() }
        }
    }
}

@Composable
private fun rememberPageLight(): FoldAmbientState {
    val calm = rememberFoldCalmLight(rememberFoldLightStyle())
    val light = remember { FoldAmbientState(calm) }
    SideEffect { light.calm = calm }
    LaunchedEffect(light) { light.follow() }
    return light
}

/** Lights the page with the art at [url], read as state. Without any, the page has its calm light. */
@Composable
internal fun FoldPageArt(url: () -> String?) {
    FoldAmbientFromArt(LocalFoldPageLight.current ?: return, url)
}

private val GroupGlass = FoldGlassTokens.E1.copy(cornerRadius = NuvioTokens.Radius.card)

/** A group of settings as a panel over the ambience. */
internal fun Modifier.foldSettingsGroupPanel(): Modifier =
    foldGlassPanel(GroupGlass, solid = false, alpha = FoldGlassTokens.AmbientPanelAlpha)

private val SidebarGlass = FoldGlassTokens.E1.copy(rimTopAlpha = 0.46f, rimBottomAlpha = 0.08f, specular = 0.42f)

/** The category sidebar as one floating panel from [top] down, clear of the hinge at its end. */
@Composable
internal fun Modifier.foldSettingsSidebarPanel(top: Dp): Modifier = this
    .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
    .padding(start = NuvioTokens.Space.s8, top = top, end = HingeClearance, bottom = NuvioTokens.Space.s12)
    .foldGlassPanel(SidebarGlass, solid = false, alpha = 0.40f)

/** A screen's own [color] background, left out over the ambience. */
@Composable
internal fun Modifier.foldScreenBackground(color: Color): Modifier = if (LocalFoldAmbience.current) this else background(color)

/** The [color] behind a pinned header; over the page's light, the same light, so rows still disappear under the header. */
@Composable
internal fun Modifier.foldHeaderBackground(color: Color): Modifier =
    if (LocalFoldAmbience.current) clipToBounds().foldPageLight() else background(color)

/** A field, chip or bar on the page's light: tint and rim, opaque where the page is not on glass. */
@Composable
internal fun Modifier.foldPanel(cornerRadius: Dp = NuvioTokens.Radius.full): Modifier {
    val style = remember(cornerRadius) { FoldGlassTokens.Button.copy(cornerRadius = cornerRadius) }
    if (!LocalSkin.current.skin.glass) {
        return clip(RoundedCornerShape(cornerRadius)).background(MaterialTheme.nuvio.colors.surfaceCard)
    }
    return foldGlassPanel(style, solid = !LocalFoldAmbience.current, alpha = style.alphaFloor).foldPressLight()
}

/** The title of a page: as large on every one, and smaller on a phone. */
@Composable
internal fun foldPageTitleStyle(): TextStyle {
    val large = LocalWindowInfo.current.containerDpSize.width >= 600.dp
    return MaterialTheme.typography.displayLarge.copy(
        fontSize = if (large) 44.sp else 34.sp,
        lineHeight = if (large) 48.sp else 38.sp,
        letterSpacing = (-0.028).em,
    )
}

/** A short message that floats over a page: tint and rim, dark enough for any page under it. */
@Composable
internal fun FoldFloatingPanel(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val solid = rememberFoldGlassPolicyTier() == FoldGlassTier.Solid
    val style = if (LocalSkin.current.skin.glass) FloatingGlass else FloatingGlass.copy(tint = MaterialTheme.nuvio.colors.surfaceCard)
    Box(modifier.foldGlassPanel(style, solid, FloatingGlass.alphaFloor), content = content)
}

private val FloatingGlass = FoldGlassTokens.E4.copy(alphaFloor = 0.82f, cornerRadius = NuvioTokens.Radius.xl)

/**
 * The page's light in window coordinates, so every place that draws it shows the same picture. Not clipped: a page starts
 * beside the nav rail, and the glass rail needs something to show too.
 */
@Composable
private fun Modifier.foldPageLight(): Modifier {
    val base = MaterialTheme.colorScheme.background
    val light = LocalFoldPageLight.current
    val skinLights = LocalSkin.current.skin.lights.orEmpty()
    val preview = LocalSkinPreview.current
    val screen = LocalWindowInfo.current.containerSize.toSize()
    var origin by remember { mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { origin = it.positionInRoot() }.drawWithCache {
        val window = if (preview) size else screen
        val spots = if (base == Color.Black) emptyList() else skinLights.map { spot ->
            val radius = spot.radius * window.maxDimension
            val center = Offset(spot.center.x * window.width, spot.center.y * window.height)
            Triple(Brush.radialGradient(listOf(spot.color, spot.color.copy(alpha = 0f)), center, radius), center, radius)
        }
        onDrawBehind {
            translate(if (preview) 0f else -origin.x, if (preview) 0f else -origin.y) {
                if (light?.lit != true) {
                    drawRect(base, size = window)
                    for ((brush, center, radius) in spots) {
                        drawRect(brush, center - Offset(radius, radius), Size(radius * 2, radius * 2))
                    }
                }
                if (light != null) with(light) { draw(window) }
            }
        }
    }
}
