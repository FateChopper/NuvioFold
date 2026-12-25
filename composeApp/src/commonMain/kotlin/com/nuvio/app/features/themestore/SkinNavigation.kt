package com.nuvio.app.features.themestore

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.FloatingNavigationItem
import com.nuvio.app.core.ui.floatingNavigationBarPadding
import com.nuvio.app.core.ui.nuvioBottomNavigationBarInsets
import com.nuvio.app.foldable.glass.FoldGlassSurface
import com.nuvio.app.foldable.glass.FoldGlassTokens
import dev.chrisbanes.haze.HazeState
import org.jetbrains.compose.resources.painterResource

/** Where a skin's navigation goes in the window. */
internal enum class SkinNavigationPlace { FloatingBottom, Bottom, Top, Start }

internal fun SkinNavigationKind.place(wide: Boolean): SkinNavigationPlace? = when (this) {
    SkinNavigationKind.Dock -> null
    SkinNavigationKind.SplitCapsule -> SkinNavigationPlace.FloatingBottom
    SkinNavigationKind.HeaderTabs, SkinNavigationKind.PillTabs -> if (wide) SkinNavigationPlace.Top else SkinNavigationPlace.Bottom
    SkinNavigationKind.Rail -> if (wide) SkinNavigationPlace.Start else SkinNavigationPlace.Bottom
    SkinNavigationKind.GlossyButtons, SkinNavigationKind.RoundButtons -> SkinNavigationPlace.Bottom
}

/** The height of a top bar below the status bar, and the width of a rail beside the cutout. */
internal val SkinTopBarHeight = 64.dp
private val SkinRailWidth = 88.dp

/** How far a top bar reaches over a Home that draws under it, status bar left out. */
internal val LocalSkinTopBar = staticCompositionLocalOf { 0.dp }

@Composable
internal fun skinRailWidth(): Dp {
    val direction = androidx.compose.ui.platform.LocalLayoutDirection.current
    return SkinRailWidth + with(railInsets().asPaddingValues()) { calculateLeftPadding(direction) + calculateRightPadding(direction) }
}

@Composable
private fun railInsets() = skinInsets(WindowInsets.displayCutout.union(WindowInsets.navigationBars).only(WindowInsetsSides.Start))

@Composable
private fun topBarInsets() = skinInsets(WindowInsets.statusBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))

/** Moves a centred bar into the end pane of a book, so no tab lies in the fold. */
@Composable
private fun Modifier.besideHinge(): Modifier =
    if (SkinPosture.current() != SkinPosture.Book) this
    else fillMaxWidth().wrapContentWidth(Alignment.End).fillMaxWidth(0.5f).wrapContentWidth(Alignment.CenterHorizontally)

/** The tabs of the app as [kind] shows them. [items] are the dock's; [hazeState] is what a glass bar floats over. */
@Composable
internal fun SkinNavigation(
    kind: SkinNavigationKind,
    items: List<FloatingNavigationItem>,
    wide: Boolean,
    hazeState: HazeState?,
    modifier: Modifier = Modifier,
) = when (kind) {
    SkinNavigationKind.Dock -> Unit
    SkinNavigationKind.SplitCapsule -> SplitCapsule(items, hazeState, modifier)
    SkinNavigationKind.HeaderTabs -> if (wide) HeaderTabs(items, modifier) else LabelledBar(items, marker = false, modifier)
    SkinNavigationKind.PillTabs -> if (wide) PillTabs(items, modifier) else LabelledBar(items, marker = true, modifier)
    SkinNavigationKind.Rail -> if (wide) Rail(items, modifier) else IconBar(items, modifier)
    SkinNavigationKind.GlossyButtons -> GlossyButtons(items, wide, modifier)
    SkinNavigationKind.RoundButtons -> RoundButtons(items, wide, modifier)
}

@Composable
private fun Modifier.tab(item: FloatingNavigationItem): Modifier =
    if (item.content != null) this // The profile picture is a tab of its own, with its long press.
    else selectable(item.selected, role = Role.Tab, onClick = item.onClick).semantics { contentDescription = item.label }

@Composable
private fun TabIcon(item: FloatingNavigationItem, tint: Color, size: Dp = 24.dp) {
    val content = item.content
    when {
        content != null -> CompositionLocalProvider(LocalContentColor provides tint) { content(item.onClick) }
        item.icon != null -> Icon(item.icon, null, Modifier.size(size), tint)
        item.drawable != null -> Icon(painterResource(item.drawable), null, Modifier.size(size), tint)
    }
}

@Composable
private fun TabLabel(item: FloatingNavigationItem, color: Color) = Text(
    item.label,
    color = color,
    fontSize = 11.sp,
    lineHeight = 14.sp,
    fontWeight = if (item.selected) FontWeight.Bold else FontWeight.Normal,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    style = MaterialTheme.typography.labelMedium,
)

@Composable
private fun tabInk(selected: Boolean, on: Color, off: Color): Color = animateColorAsState(if (selected) on else off, label = "skin_tab").value

/** Liquid Glass: a floating capsule, with search in a bubble of its own. */
@Composable
private fun SplitCapsule(items: List<FloatingNavigationItem>, hazeState: HazeState?, modifier: Modifier) {
    val search = items.getOrNull(1)
    val rest = items.filter { it !== search }
    Row(
        modifier.besideHinge().padding(if (LocalSkinPreview.current) androidx.compose.foundation.layout.PaddingValues(12.dp) else floatingNavigationBarPadding()).widthIn(max = 460.dp).fillMaxWidth().padding(horizontal = 4.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        FoldGlassSurface(FoldGlassTokens.E2, hazeState, Modifier.weight(1f).height(64.dp)) {
            Row(Modifier.fillMaxSize().padding(5.dp)) {
                rest.forEach { item ->
                    val fill = tabInk(item.selected, Color.White.copy(alpha = 0.24f), Color.Transparent)
                    Column(
                        Modifier.weight(1f).fillMaxHeight().clip(CircleShape).background(fill).tab(item),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        TabIcon(item, Color.White)
                        if (item.content == null) TabLabel(item, Color.White)
                    }
                }
            }
        }
        if (search != null) {
            FoldGlassSurface(FoldGlassTokens.E2, hazeState, Modifier.size(64.dp)) {
                val fill = tabInk(search.selected, Color.White.copy(alpha = 0.24f), Color.Transparent)
                Box(Modifier.fillMaxSize().padding(5.dp).clip(CircleShape).background(fill).tab(search), Alignment.Center) {
                    TabIcon(search, Color.White, 26.dp)
                }
            }
        }
    }
}

@Composable
private fun Modifier.bottomBarInsets() = padding(skinInsets(nuvioBottomNavigationBarInsets()).asPaddingValues())

/** A plain bar of icons over their names; the streaming skins' cover screen. */
@Composable
private fun LabelledBar(items: List<FloatingNavigationItem>, marker: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().background(if (marker) colors.surface else colors.background).bottomBarInsets().height(62.dp).selectableGroup(),
    ) {
        items.forEach { item ->
            val ink = tabInk(item.selected, colors.onBackground, colors.onSurfaceVariant)
            Column(
                Modifier.weight(1f).fillMaxHeight().tab(item).drawBehind {
                    if (marker && item.selected) {
                        val width = 36.dp.toPx()
                        drawRect(colors.primary, Offset((size.width - width) / 2, 0f), Size(width, 3.dp.toPx()))
                    }
                },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically),
            ) {
                TabIcon(item, ink)
                if (item.content == null) TabLabel(item, ink)
            }
        }
    }
}

/** Storybook's cover screen: icons alone, a glowing dot under the current one. */
@Composable
private fun IconBar(items: List<FloatingNavigationItem>, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)).background(colors.surface)
            .bottomBarInsets().height(64.dp).selectableGroup(),
    ) {
        items.forEach { item ->
            Column(
                Modifier.weight(1f).fillMaxHeight().tab(item),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterVertically),
            ) {
                TabIcon(item, tabInk(item.selected, colors.onBackground, colors.onSurfaceVariant), 26.dp)
                Box(Modifier.size(5.dp).background(if (item.selected) colors.primary else Color.Transparent, CircleShape))
            }
        }
    }
}

/** Binge Night unfolded: words across the top, fading into the billboard behind them. */
@Composable
private fun HeaderTabs(items: List<FloatingNavigationItem>, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth()
            .background(Brush.verticalGradient(0f to colors.background.copy(alpha = 0.92f), 0.6f to colors.background.copy(alpha = 0.62f), 1f to Color.Transparent))
            .windowInsetsPadding(topBarInsets())
            .height(SkinTopBarHeight).padding(horizontal = 20.dp).selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { item ->
            if (item.content != null) Spacer(Modifier.weight(1f))
            Box(Modifier.heightIn(min = 48.dp).tab(item).padding(horizontal = 14.dp), Alignment.Center) {
                if (item.content != null) TabIcon(item, colors.onBackground)
                else Text(
                    item.label,
                    color = tabInk(item.selected, colors.onBackground, colors.onSurfaceVariant),
                    fontSize = 18.sp,
                    fontWeight = if (item.selected) FontWeight.Bold else FontWeight.Normal,
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}

/** Blue Hour unfolded: a centred pill of words, the current one filled. */
@Composable
private fun PillTabs(items: List<FloatingNavigationItem>, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier.fillMaxWidth().background(colors.background)
            .windowInsetsPadding(topBarInsets())
            .height(SkinTopBarHeight),
        Alignment.Center,
    ) {
        Row(
            Modifier.besideHinge().clip(CircleShape).background(colors.surface).padding(4.dp).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.forEach { item ->
                Row(
                    Modifier.clip(CircleShape).background(tabInk(item.selected, colors.onBackground, Color.Transparent))
                        .heightIn(min = 48.dp).tab(item).padding(horizontal = if (item.content == null) 18.dp else 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val ink = tabInk(item.selected, colors.background, colors.onBackground)
                    TabIcon(item, ink, 20.dp)
                    if (item.content == null) Text(item.label, color = ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}

/** Storybook unfolded: a column of icons at the start. */
@Composable
private fun Rail(items: List<FloatingNavigationItem>, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    Column(
        modifier.fillMaxHeight().background(colors.surface.copy(alpha = 0.55f)).windowInsetsPadding(railInsets())
            .width(SkinRailWidth).selectableGroup(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
    ) {
        items.forEach { item ->
            Column(
                Modifier.size(72.dp, 64.dp).clip(RoundedCornerShape(20.dp))
                    .background(tabInk(item.selected && item.content == null, colors.primary.copy(alpha = 0.20f), Color.Transparent)).tab(item),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
            ) {
                val ink = tabInk(item.selected, colors.onBackground, colors.onSurfaceVariant)
                TabIcon(item, ink, 26.dp)
                if (item.content == null) TabLabel(item, ink)
            }
        }
    }
}

/** Plaza: big round buttons with a shine, on a shelf along the bottom. */
@Composable
private fun GlossyButtons(items: List<FloatingNavigationItem>, wide: Boolean, modifier: Modifier) {
    val palette = LocalSkin.current.palette ?: return
    ButtonRow(items, wide, modifier.background(palette.backgroundEnd)) { item ->
        val face = if (palette.light) listOf(Color.White, Color(0xFFDDE8EF)) else listOf(Color(0xFF3B5363), palette.surface)
        Box(
            Modifier.size(56.dp).shadow(if (item.selected) 2.dp else 5.dp, CircleShape).background(Brush.verticalGradient(face), CircleShape)
                .border(if (item.selected) 3.dp else 1.dp, if (item.selected) palette.accent else palette.border, CircleShape)
                .shine(CircleShape, if (palette.light) 0.9f else 0.16f).clip(CircleShape).tab(item),
            Alignment.Center,
        ) { TabIcon(item, if (item.selected) palette.accent else palette.inkSoft, 26.dp) }
    }
}

/** Handheld: flat circles under a hairline, the current one named below it. */
@Composable
private fun RoundButtons(items: List<FloatingNavigationItem>, wide: Boolean, modifier: Modifier) {
    val palette = LocalSkin.current.palette ?: return
    ButtonRow(
        items,
        wide,
        modifier.background(palette.background).drawBehind {
            drawRect(palette.inkSoft, Offset(20.dp.toPx(), 0f), Size(size.width - 40.dp.toPx(), 1.dp.toPx()))
        },
        spacing = 6.dp,
    ) { item ->
        val hue = HandheldHues[items.indexOf(item) % HandheldHues.size].let { if (palette.light) it.first else it.second }
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Box(
                Modifier.size(52.dp).border(3.dp, if (item.selected) palette.accentAlt else Color.Transparent, CircleShape).padding(4.dp)
                    .background(palette.card, CircleShape).clip(CircleShape).tab(item),
                Alignment.Center,
            ) { TabIcon(item, hue, 22.dp) }
            Text(
                if (item.selected) item.label else "",
                color = palette.accent,
                fontSize = 12.sp,
                lineHeight = 15.sp,
                maxLines = 1,
                softWrap = false,
                style = MaterialTheme.typography.labelMedium,
            )
        }
    }
}

/** An icon colour per button, for the white and for the black version. */
private val HandheldHues = listOf(
    Color(0xFFC8102E) to Color(0xFFFF7A85),
    Color(0xFF1F7A36) to Color(0xFF7FDB95),
    Color(0xFFB35300) to Color(0xFFFFB067),
    Color(0xFF2B50D8) to Color(0xFF9DB4FF),
    Color(0xFF5E5E5E) to Color(0xFFD6D6D6),
)

@Composable
private fun ButtonRow(
    items: List<FloatingNavigationItem>,
    wide: Boolean,
    modifier: Modifier,
    spacing: Dp = 0.dp,
    button: @Composable (FloatingNavigationItem) -> Unit,
) = Row(
    modifier.fillMaxWidth().bottomBarInsets().padding(top = 8.dp + spacing, bottom = 8.dp).selectableGroup(),
    horizontalArrangement = Arrangement.spacedBy(if (wide) 26.dp else 8.dp, Alignment.CenterHorizontally),
) { items.forEach { button(it) } }

/** A highlight across the top half, as on a polished button. */
internal fun Modifier.shine(shape: Shape, alpha: Float): Modifier = clip(shape).drawBehind {
    drawOval(
        Brush.verticalGradient(listOf(Color.White.copy(alpha = alpha), Color.White.copy(alpha = 0f)), endY = size.height * 0.55f),
        Offset(size.width * 0.06f, -size.height * 0.28f),
        Size(size.width * 0.88f, size.height * 0.80f),
    )
}
