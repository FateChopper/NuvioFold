package com.nuvio.app.features.themestore

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.NuvioPosterWatchedOverlay
import com.nuvio.app.core.ui.posterCardClickable
import com.nuvio.app.features.library.LocalLibraryMembershipLookup
import com.nuvio.app.features.watching.application.WatchingState
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_settings_page_continue_watching
import nuvio.composeapp.generated.resources.home_view_details
import nuvio.composeapp.generated.resources.home_view_all
import nuvio.composeapp.generated.resources.action_resume
import nuvio.composeapp.generated.resources.skin_next_row
import nuvio.composeapp.generated.resources.skin_previous_row
import nuvio.composeapp.generated.resources.upcoming_section_title
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

@Composable
private fun rememberTileGroups(state: SkinHomeState): List<SkinTileGroup> {
    val resume = stringResource(Res.string.compose_settings_page_continue_watching)
    val upcoming = stringResource(Res.string.upcoming_section_title)
    val all = stringResource(Res.string.home_view_all)
    return remember(state, resume, upcoming, all) { state.tileGroups(resume, upcoming, all) }
}

/** The art, marks and clicks of a tile; its frame is the skin's own. */
@Composable
private fun TileFace(tile: SkinTile, state: SkinHomeState, modifier: Modifier, corner: Dp) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier.clip(RoundedCornerShape(corner)).background(colors.surfaceVariant)
            .posterCardClickable(tile.open, tile.menu, zoomImageUrl = tile.art, zoomCornerRadius = corner),
    ) {
        if (tile.opensAll) {
            Column(
                Modifier.fillMaxSize().padding(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterVertically),
            ) {
                Icon(Icons.Rounded.Apps, null, Modifier.size(30.dp), colors.primary)
                Text(tile.title, color = colors.onSurface, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 2)
            }
        } else {
            SkinArt(
                tile.art,
                tile.title,
                Modifier.fillMaxSize().then(if (tile.blurred) Modifier.blur(18.dp) else Modifier),
                tile.fallbackArt,
                BiasAlignment(0f, -0.45f),
            )
        }
        tile.progress?.let { SkinProgress(it, Modifier.align(Alignment.BottomStart).fillMaxWidth()) }
        tile.meta?.let { meta ->
            NuvioPosterWatchedOverlay(
                isWatched = WatchingState.isPosterWatched(state.watchedKeys, meta, state.fullyWatchedKeys),
                isInLibrary = LocalLibraryMembershipLookup.current.contains(meta.id, meta.type),
            )
        }
    }
}

// Plaza

/** One screen of the grid: the tiles of [group] from [from] on. */
private class GridPage(val group: SkinTileGroup, val groupIndex: Int, val from: Int)

/** A plaza where titles gather and one of them speaks, above pages of framed tiles. */
@Composable
internal fun TileGridHome(state: SkinHomeState, posture: SkinPosture, scroll: SkinHomeScroll) {
    val palette = LocalSkin.current.palette ?: return
    val groups = rememberTileGroups(state)
    val crowd = remember(state, groups) {
        (state.heroes.map(state::tile) + groups.flatMap { it.tiles }).filter { !it.opensAll && it.art != null }.distinctBy { it.title }.take(7)
    }
    BoxWithConstraints(
        Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(palette.background, palette.background, palette.backgroundEnd))),
    ) {
        val width = maxWidth
        val height = maxHeight
        val top = skinTopInset()
        val bottom = skinBottomInset() - 24.dp
        val stage: @Composable (Modifier) -> Unit = { Stage(crowd, it.padding(top = top)) }
        val grid: @Composable (Modifier) -> Unit = { TileGrid(groups, state, scroll, it.padding(bottom = bottom)) }
        when {
            posture == SkinPosture.Book -> SkinPanes(posture, maxWidth / 2, { stage(Modifier.fillMaxSize()) }, { grid(Modifier.fillMaxSize().padding(top = top)) })
            posture == SkinPosture.Tabletop -> SkinPanes(posture, maxWidth / 2, { stage(Modifier.fillMaxSize()) }, { grid(Modifier.fillMaxSize()) })
            maxHeight < 480.dp -> Row {
                stage(Modifier.weight(1f).fillMaxHeight())
                grid(Modifier.weight(1.3f).fillMaxHeight().padding(top = top))
            }
            else -> Column {
                stage(Modifier.fillMaxWidth().height(height * if (width < 600.dp) 0.36f else 0.40f))
                grid(Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
}

/** How far each figure of the crowd stands back, so it does not look like a row. */
private val CrowdSteps = listOf(6, 26, 0, 20, 4, 28, 10)

@Composable
private fun Stage(crowd: List<SkinTile>, modifier: Modifier) {
    val palette = LocalSkin.current.palette ?: return
    var speaking by rememberSaveable { mutableIntStateOf(0) }
    Column(modifier) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp), horizontalArrangement = Arrangement.End) {
            SkinClock(MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), palette.inkSoft)
        }
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val height = maxHeight
            // As many figures as fit side by side and can still be tapped.
            val shown = crowd.take(((maxWidth - 24.dp) / 62.dp).toInt().coerceIn(1, 7))
            if (shown.isEmpty()) return@BoxWithConstraints
            val current = speaking.coerceIn(0, shown.lastIndex)
            val place = (maxWidth - 24.dp) / shown.size
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(86.dp).drawBehind {
                    drawOval(
                        Brush.verticalGradient(listOf(palette.accentAlt.copy(alpha = 0.55f), palette.accentAlt.copy(alpha = 0.05f))),
                        Offset(-size.width * 0.1f, 14.dp.toPx()),
                        Size(size.width * 1.2f, size.height * 1.6f),
                    )
                },
            )
            Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                Bubble(shown[current], place * current + place / 2, tall = height > 440.dp, Modifier.weight(1f).fillMaxWidth())
                Row(Modifier.fillMaxWidth().height(100.dp).selectableGroup(), verticalAlignment = Alignment.Bottom) {
                    shown.forEachIndexed { index, tile ->
                        val on = index == current
                        val size by animateDpAsState(if (on) 66.dp else 50.dp, spring(0.55f, 380f), label = "figure")
                        Box(
                            Modifier.weight(1f).fillMaxHeight().selectable(on, role = Role.RadioButton) { speaking = index }
                                .semantics { contentDescription = tile.title }
                                .padding(bottom = CrowdSteps[index % CrowdSteps.size].dp + 4.dp),
                            Alignment.BottomCenter,
                        ) {
                            Box(Modifier.offset(y = 4.dp).size(size * 0.8f, 8.dp).background(Color.Black.copy(alpha = 0.16f), CircleShape))
                            Box(
                                Modifier.size(size).shadow(3.dp, CircleShape).background(if (on) palette.accent else palette.surface, CircleShape)
                                    .padding(if (on) 4.dp else 3.dp).shine(CircleShape, 0.35f),
                            ) { SkinArt(tile.art, tile.title, Modifier.fillMaxSize().clip(CircleShape), tile.fallbackArt, BiasAlignment(0f, -0.5f), describe = false) }
                        }
                    }
                }
            }
        }
    }
}

/** What the title at [pointer] has to say. A tap opens it. */
@Composable
private fun Bubble(tile: SkinTile, pointer: Dp, tall: Boolean, modifier: Modifier) {
    val palette = LocalSkin.current.palette ?: return
    BoxWithConstraints(modifier, Alignment.BottomStart) {
        // On a wide stage the bubble goes to stand over whoever speaks.
        val width = minOf(maxWidth, 520.dp)
        val start by animateDpAsState((pointer - width / 2).coerceIn(0.dp, maxWidth - width), spring(0.8f, 380f), label = "bubble")
        Column(
            Modifier.offset(x = start).padding(bottom = 14.dp).width(width)
                .shadow(4.dp, RoundedCornerShape(24.dp)).background(palette.surface, RoundedCornerShape(24.dp))
                .border(2.dp, palette.border, RoundedCornerShape(24.dp)).clip(RoundedCornerShape(24.dp))
                .clickable(enabled = tile.open != null, role = Role.Button, onClickLabel = stringResource(Res.string.home_view_details)) { tile.open?.invoke() }
                .padding(horizontal = 18.dp, vertical = 12.dp).animateContentSize(),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (tall && tile.wideArt != null) {
                SkinArt(tile.wideArt, tile.title, Modifier.padding(top = 6.dp, bottom = 8.dp).fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp)), tile.art, describe = false)
            }
            Text(tile.title, color = palette.ink, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
            tile.detail?.let { Text(it, color = palette.accent, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            tile.about?.let { Text(it, color = palette.inkSoft, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        Box(
            Modifier.fillMaxWidth().height(16.dp).drawBehind {
                val across = pointer.toPx()
                val x = if (layoutDirection == LayoutDirection.Ltr) across else size.width - across
                val foot = x.coerceIn(34.dp.toPx(), size.width - 34.dp.toPx())
                val tail = Path().apply {
                    moveTo(foot - 12.dp.toPx(), 0f)
                    lineTo(x, size.height)
                    lineTo(foot + 12.dp.toPx(), 0f)
                    close()
                }
                drawPath(tail, palette.surface)
            },
        )
    }
}

@Composable
private fun TileGrid(groups: List<SkinTileGroup>, state: SkinHomeState, scroll: SkinHomeScroll, modifier: Modifier) {
    val palette = LocalSkin.current.palette ?: return
    val scope = rememberCoroutineScope()
    BoxWithConstraints(modifier) {
        val gap = if (maxWidth < 400.dp) 10.dp else 14.dp
        val margin = 16.dp
        val gridHeight = maxHeight - 52.dp - 30.dp
        val target = if (maxWidth < 400.dp) 92.dp else 116.dp
        // An even number of columns on a wide page keeps the crease between two of them.
        val fit = ((maxWidth - margin * 2 + gap) / (target + gap)).toInt().coerceAtLeast(3)
        val columns = if (maxWidth >= 600.dp) (fit / 2 * 2).coerceAtLeast(4) else fit
        val byWidth = (maxWidth - margin * 2 - gap * (columns - 1)) / columns
        val rows = ((gridHeight + gap) / (byWidth * 0.8f + gap)).toInt().coerceAtLeast(1)
        val side = minOf(byWidth, (gridHeight - gap * (rows - 1)) / rows).coerceAtLeast(48.dp)
        val perPage = columns * rows
        val pages = remember(groups, perPage) {
            groups.flatMapIndexed { index, group -> (group.tiles.indices step perPage).map { GridPage(group, index, it) } }
        }
        if (pages.isEmpty()) return@BoxWithConstraints
        val pager = rememberPagerState { pages.size }
        SideEffect { scroll.toTop = { pager.animateScrollToPage(0) } }
        val current = pages[pager.currentPage.coerceAtMost(pages.lastIndex)]
        fun go(by: Int) {
            val target = pages.indexOfFirst { it.groupIndex == current.groupIndex + by }
            if (target >= 0) scope.launch { pager.animateScrollToPage(target) }
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Arrow(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(Res.string.skin_previous_row), current.groupIndex > 0) { go(-1) }
                Text(
                    shelfTitle(current.group.title, palette.inkSoft),
                    Modifier.weight(1f).padding(horizontal = 8.dp).semantics { heading() },
                    color = palette.ink,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Arrow(Icons.AutoMirrored.Rounded.KeyboardArrowRight, stringResource(Res.string.skin_next_row), current.groupIndex < groups.lastIndex) { go(1) }
            }
            HorizontalPager(pager, Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically) { index ->
                val page = pages.getOrNull(index) ?: return@HorizontalPager
                Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(gap), Alignment.CenterHorizontally) {
                    repeat(rows) { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                            repeat(columns) { column ->
                                val tile = page.group.tiles.getOrNull(page.from + row * columns + column)
                                if (tile == null) EmptySlot(side) else FramedTile(tile, state, side)
                            }
                        }
                    }
                }
            }
            Box(Modifier.height(30.dp), Alignment.Center) { SkinDots(pager) }
        }
    }
}

@Composable
private fun Arrow(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    val palette = LocalSkin.current.palette ?: return
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(enabled, role = Role.Button, onClick = onClick), Alignment.Center) {
        Icon(icon, label, Modifier.size(34.dp), if (enabled) palette.accent else palette.border)
    }
}

@Composable
private fun FramedTile(tile: SkinTile, state: SkinHomeState, side: Dp) {
    val palette = LocalSkin.current.palette ?: return
    val shape = RoundedCornerShape(side * 0.2f)
    val frame = if (palette.light) listOf(Color.White, Color(0xFFDCE7EE)) else listOf(Color(0xFF5B7382), palette.surface)
    Box(
        Modifier.size(side).shadow(3.dp, shape).background(Brush.verticalGradient(frame), shape).border(1.dp, palette.border, shape).padding(side * 0.055f),
    ) { TileFace(tile, state, Modifier.fillMaxSize(), side * 0.155f) }
}

@Composable
private fun EmptySlot(side: Dp) {
    val palette = LocalSkin.current.palette ?: return
    val shape = RoundedCornerShape(side * 0.2f)
    Box(Modifier.size(side).background(palette.border.copy(alpha = 0.16f), shape).border(1.5.dp, palette.border.copy(alpha = 0.5f), shape))
}

// Handheld

/** One row of big squares. The one at the start is chosen: named above, outlined, and described below. */
@Composable
internal fun TileRowHome(state: SkinHomeState, posture: SkinPosture, scroll: SkinHomeScroll) {
    val palette = LocalSkin.current.palette ?: return
    val groups = rememberTileGroups(state)
    if (groups.isEmpty()) return
    var chosenGroup by rememberSaveable { mutableIntStateOf(0) }
    val groupIndex = chosenGroup.coerceIn(0, groups.lastIndex)
    val group = groups[groupIndex]
    val pager = key(group.key) { rememberPagerState { group.tiles.size } }
    SideEffect {
        scroll.toTop = { if (pager.currentPage == 0) chosenGroup = 0 else pager.animateScrollToPage(0) }
    }
    val current = group.tiles[pager.currentPage.coerceAtMost(group.tiles.lastIndex)]
    BoxWithConstraints(Modifier.fillMaxSize().background(palette.background)) {
        val width = maxWidth
        val height = maxHeight
        val top = skinTopInset()
        val bottom = skinBottomInset() - 24.dp
        val margin = if (width < 600.dp) 20.dp else 32.dp
        val clock: @Composable () -> Unit = {
            Row(Modifier.fillMaxWidth().padding(start = margin, end = margin, top = 10.dp), horizontalArrangement = Arrangement.End) {
                SkinClock(MaterialTheme.typography.titleLarge, palette.ink)
            }
        }
        val tabs: @Composable () -> Unit = { GroupTabs(groups, groupIndex, margin) { chosenGroup = it } }
        when {
            posture == SkinPosture.Tabletop -> SkinPanes(
                posture,
                width / 2,
                lead = {
                    BoxWithConstraints(Modifier.fillMaxSize().padding(top = top), Alignment.BottomStart) {
                        val side = minOf(maxHeight - 70.dp, maxWidth * 0.4f)
                        Column(Modifier.padding(bottom = 10.dp)) { TileRow(group, pager, state, side, margin) }
                    }
                },
                rest = {
                    Column(Modifier.fillMaxSize().padding(bottom = bottom)) {
                        tabs()
                        About(current, Modifier.weight(1f).padding(horizontal = margin), wide = true)
                    }
                },
            )
            posture == SkinPosture.Book -> SkinPanes(
                posture,
                width / 2,
                lead = {
                    Column(Modifier.fillMaxSize().padding(top = top, bottom = bottom)) {
                        clock()
                        About(current, Modifier.weight(1f).padding(horizontal = margin), wide = false, art = true)
                    }
                },
                rest = {
                    Column(Modifier.fillMaxSize().padding(top = top + 10.dp, bottom = bottom), verticalArrangement = Arrangement.Center) {
                        tabs()
                        TileRow(group, pager, state, minOf(width / 2 - margin * 2 - 30.dp, height * 0.5f), margin)
                    }
                },
            )
            else -> Column(Modifier.fillMaxSize().padding(top = top, bottom = bottom)) {
                val short = height < 480.dp
                if (!short) clock()
                tabs()
                TileRow(group, pager, state, rowTile(width, margin, if (short) height - top - bottom - 110.dp else height * if (width < 600.dp) 0.44f else 0.5f), margin)
                if (!short) About(current, Modifier.weight(1f).padding(horizontal = margin), wide = width >= 600.dp)
            }
        }
    }
}

/** The side of a tile no higher than [most]. On a wide page a whole number of them fills half of it, so none lies on the crease. */
private fun rowTile(width: Dp, margin: Dp, most: Dp): Dp {
    if (width < 600.dp) return minOf(width * 0.76f, most)
    val half = width / 2 - margin + TileGap / 2
    val count = generateSequence(1) { it + 1 }.first { half / it - TileGap <= most.coerceAtLeast(48.dp) }
    return half / count - TileGap
}

private val TileGap = 14.dp

@Composable
private fun GroupTabs(groups: List<SkinTileGroup>, chosen: Int, margin: Dp, onChoose: (Int) -> Unit) {
    val palette = LocalSkin.current.palette ?: return
    val list = rememberLazyListState()
    LaunchedEffect(chosen) {
        val shown = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == chosen }
        if (shown == null) list.animateScrollToItem(chosen) else list.animateScrollBy(shown.offset.toFloat())
    }
    LazyRow(Modifier.fillMaxWidth().selectableGroup(), list, PaddingValues(horizontal = margin - 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        itemsIndexed(groups, key = { _, group -> group.key }) { index, group ->
            val on = index == chosen
            Box(
                Modifier.heightIn(min = 48.dp).selectable(on, role = Role.Tab) { onChoose(index) }.padding(horizontal = 6.dp).drawBehind {
                    if (on) drawRect(palette.accent, Offset(0f, size.height - 9.dp.toPx()), Size(size.width, 3.dp.toPx()))
                },
                Alignment.Center,
            ) {
                Text(
                    shelfTitle(group.title, if (on) palette.accent else palette.inkSoft),
                    color = if (on) palette.accent else palette.inkSoft,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = if (on) FontWeight.Bold else FontWeight.Normal),
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun TileRow(group: SkinTileGroup, pager: androidx.compose.foundation.pager.PagerState, state: SkinHomeState, side: Dp, margin: Dp) {
    val palette = LocalSkin.current.palette ?: return
    val current = group.tiles[pager.currentPage.coerceAtMost(group.tiles.lastIndex)]
    BoxWithConstraints {
        val width = maxWidth
        Column {
            Text(
                current.title,
                Modifier.padding(horizontal = margin).height(44.dp).padding(top = 8.dp),
                color = palette.accent,
                style = MaterialTheme.typography.titleLarge.copy(fontSize = 22.sp, lineHeight = 28.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            HorizontalPager(
                pager,
                Modifier.fillMaxWidth().height(side + 12.dp),
                contentPadding = PaddingValues(start = margin - 6.dp, end = (width - side - margin - 6.dp).coerceAtLeast(margin)),
                pageSize = PageSize.Fixed(side + 12.dp),
                pageSpacing = TileGap - 12.dp,
                beyondViewportPageCount = 2,
                flingBehavior = androidx.compose.foundation.pager.PagerDefaults.flingBehavior(pager, androidx.compose.foundation.pager.PagerSnapDistance.atMost(8)),
            ) { page ->
                val tile = group.tiles.getOrNull(page) ?: return@HorizontalPager
                val on by animateFloatAsState(if (page == pager.currentPage) 1f else 0f, spring(0.7f, 600f), label = "chosen")
                Box(
                    Modifier.size(side + 12.dp).border(4.dp, palette.accentAlt.copy(alpha = on.coerceIn(0f, 1f)), RoundedCornerShape(6.dp)).padding(6.dp),
                ) { TileFace(tile, state, Modifier.fillMaxSize().shadow(1.dp), LocalSkin.current.skin.posterCorner) }
            }
        }
    }
}

/** The chosen title in words, with its button. */
@Composable
private fun About(tile: SkinTile, modifier: Modifier, wide: Boolean, art: Boolean = false) {
    val palette = LocalSkin.current.palette ?: return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (art) {
            Text(tile.title, Modifier.padding(top = 8.dp), color = palette.ink, style = MaterialTheme.typography.headlineLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            SkinArt(tile.wideArt ?: tile.art, tile.title, Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(max = 260.dp).clip(RoundedCornerShape(2.dp)), tile.art, describe = false)
        } else {
            Spacer(Modifier.height(2.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(20.dp), verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                tile.detail?.let { Text(it, color = palette.inkSoft, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                tile.about?.let { Text(it, color = palette.ink, style = MaterialTheme.typography.bodyLarge, maxLines = 4, overflow = TextOverflow.Ellipsis) }
            }
            if (wide) OpenButton(tile)
        }
        if (!wide) OpenButton(tile, Modifier.fillMaxWidth())
    }
}

@Composable
private fun OpenButton(tile: SkinTile, modifier: Modifier = Modifier) {
    val open = tile.open ?: return
    val label = when {
        tile.opensAll -> Res.string.home_view_all
        tile.meta == null && tile.progress != null -> Res.string.action_resume
        else -> Res.string.home_view_details
    }
    SkinButton(stringResource(label), open, modifier)
}
