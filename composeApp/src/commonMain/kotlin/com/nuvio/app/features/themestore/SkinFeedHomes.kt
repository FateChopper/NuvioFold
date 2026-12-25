package com.nuvio.app.features.themestore

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.LocalPosterCardStyle
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.components.HomePosterCard
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.watching.application.WatchingState
import com.nuvio.app.foldable.HingeSplit
import com.nuvio.app.foldable.HingeStack
import com.nuvio.app.foldable.glass.FoldGlassSurface
import com.nuvio.app.foldable.glass.FoldGlassTokens
import com.nuvio.app.foldable.glass.LocalFoldAmbience
import com.nuvio.app.foldable.glass.foldGlassPanel
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlin.math.absoluteValue
import kotlin.random.Random
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.collections_tab_all
import nuvio.composeapp.generated.resources.compose_settings_page_continue_watching
import nuvio.composeapp.generated.resources.fold_hero_more
import nuvio.composeapp.generated.resources.home_view_all
import nuvio.composeapp.generated.resources.media_movies
import nuvio.composeapp.generated.resources.media_series
import nuvio.composeapp.generated.resources.upcoming_section_title
import org.jetbrains.compose.resources.stringResource

/** The Home of the skin in use. [posture] is given by a preview, which is always flat. */
@Composable
internal fun SkinHome(state: SkinHomeState, scroll: SkinHomeScroll, modifier: Modifier = Modifier, posture: SkinPosture = SkinPosture.current()) {
    Box(modifier.fillMaxSize()) {
        when (LocalSkin.current.skin.home) {
            SkinHomeKind.Nuvio -> Unit
            SkinHomeKind.Panes -> PanesHome(state, posture, scroll.list)
            SkinHomeKind.Billboard -> BillboardHome(state, posture, scroll.list)
            SkinHomeKind.Wide -> WideHome(state, posture, scroll.list)
            SkinHomeKind.Worlds -> WorldsHome(state, posture, scroll.list)
            SkinHomeKind.TileGrid -> TileGridHome(state, posture, scroll)
            SkinHomeKind.TileRow -> TileRowHome(state, posture, scroll)
        }
    }
}

/** [lead] and [rest] on the two halves of a bent screen; [lead] is above or at the start. */
@Composable
internal fun SkinPanes(posture: SkinPosture, startWidth: Dp, lead: @Composable () -> Unit, rest: @Composable () -> Unit) = when (posture) {
    SkinPosture.Tabletop -> HingeStack(Modifier.fillMaxSize(), top = lead, bottom = rest)
    else -> HingeSplit(Modifier.fillMaxSize(), start = lead, end = rest, fallbackStartWidth = startWidth)
}

/** The size of a hero: [height] on a flat page, the whole pane ([pane]) on a bent one. */
private class HeroRoom(val pane: Boolean, val width: Dp, val height: Dp) {
    val wide get() = width >= 600.dp
    val modifier: Modifier get() = if (pane) Modifier.fillMaxSize() else Modifier.fillMaxWidth().height(height)
}

/** A list of rows below a hero, or beside it on a bent screen. */
@Composable
private fun SkinFeed(
    posture: SkinPosture,
    list: LazyListState,
    gap: Dp,
    heroHeight: (width: Dp, height: Dp) -> Dp,
    hero: (@Composable (HeroRoom) -> Unit)?,
    rows: LazyListScope.(width: Dp) -> Unit,
) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val top = skinTopInset()
    val bottom = skinBottomInset()
    val width = maxWidth
    val height = maxHeight
    val split = hero != null && posture != SkinPosture.Flat
    val feed: @Composable (Dp) -> Unit = { rowsWidth ->
        LazyColumn(
            Modifier.fillMaxSize(),
            state = list,
            contentPadding = PaddingValues(
                top = when {
                    posture == SkinPosture.Tabletop && split -> 16.dp
                    split || hero == null -> top + 12.dp
                    else -> 0.dp
                },
                bottom = bottom,
            ),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            if (hero != null && !split) item("hero", "hero") { hero(HeroRoom(false, width, heroHeight(width, height))) }
            rows(rowsWidth)
        }
    }
    if (split) {
        val room = HeroRoom(true, if (posture == SkinPosture.Book) width / 2 else width, height)
        SkinPanes(posture, width / 2, lead = { hero?.invoke(room) }, rest = { feed(room.width) })
    } else {
        feed(width)
    }
}

@Composable
private fun resumeTitles() =
    stringResource(Res.string.compose_settings_page_continue_watching) to stringResource(Res.string.upcoming_section_title)

/** The backdrop, also where the hero is tall: a poster has the title in it already. */
private fun MetaPreview.heroArt(): Pair<String?, String?> = (banner ?: landscapePoster) to poster

@Composable
private fun rememberHeroPager(state: SkinHomeState): PagerState = rememberPagerState { state.heroes.size }

private fun SkinHomeState.heroClick(item: MetaPreview): Modifier =
    onTitle?.let { open -> Modifier.clickable(role = Role.Button) { open(item) } } ?: Modifier

// Liquid Glass

private val PaneGlass = FoldGlassTokens.E1.copy(cornerRadius = 32.dp, rimTopAlpha = 0.46f, rimBottomAlpha = 0.10f, specular = 0.42f)
private val SlabGlass = FoldGlassTokens.E2.copy(cornerRadius = 28.dp, blurRadius = 14.dp)

/** Every row is a pane of glass over the aurora; the hero floats too, inset on all sides. */
@Composable
private fun PanesHome(state: SkinHomeState, posture: SkinPosture, list: LazyListState) {
    val titles = resumeTitles()
    val viewAll = stringResource(Res.string.home_view_all)
    val solid = !LocalFoldAmbience.current
    val pager = rememberHeroPager(state)
    // On a wide flat page the first row goes beside the hero.
    val beside = posture == SkinPosture.Flat && state.heroes.isNotEmpty() && state.resume.isNotEmpty()
    SkinFeed(
        posture,
        list,
        gap = 14.dp,
        heroHeight = { width, height -> if (width >= 600.dp) minOf(height * 0.50f, 440.dp) else minOf(height * 0.60f, 500.dp) },
        hero = if (state.heroes.isEmpty()) null else { room ->
            Row(
                room.modifier.padding(start = 12.dp, end = 12.dp, top = skinTopInset() + 8.dp, bottom = if (room.pane) 12.dp else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                GlassHero(state, pager, Modifier.weight(1.5f).fillMaxHeight())
                if (beside && room.wide) {
                    Column(
                        Modifier.weight(1f).fillMaxHeight().foldGlassPanel(PaneGlass, solid, FoldGlassTokens.AmbientPanelAlpha).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        SkinHeading(titles.first)
                        state.resume.take(3).forEach { item ->
                            Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                SkinResumeArt(item, state, Modifier.weight(1f).fillMaxHeight(), 16.dp)
                                Column(Modifier.weight(1f)) {
                                    Text(item.title, color = Color.White, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(item.subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        repeat(3 - state.resume.take(3).size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        },
    ) { width ->
        val pane: @Composable (String, (() -> Unit)?, @Composable () -> Unit) -> Unit = { title, open, content ->
            Column(
                Modifier.padding(horizontal = 12.dp).fillMaxWidth().foldGlassPanel(PaneGlass, solid, FoldGlassTokens.AmbientPanelAlpha).padding(top = 8.dp, bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                SkinHeading(title, Modifier.padding(horizontal = 18.dp), action = viewAll, onClick = open)
                content()
            }
        }
        val shown = if (beside && width >= 600.dp) state.resume.drop(3) else state.resume
        for ((title, items) in listOf(titles.first to shown, titles.second to state.upcoming)) {
            if (items.isNotEmpty()) item("resume_$title", "resume") {
                pane(title, null) { SkinResumeRow(items, state, 18.dp, if (width < 600.dp) 220.dp else 250.dp) }
            }
        }
        state.shelves.forEach { shelf ->
            item(shelf.key, "shelf") {
                pane(shelf.title, state.openAll(shelf)) {
                    SkinShelfRow(shelf, state, rememberSkinPosters(if (width < 600.dp) 112.dp else 132.dp), 18.dp)
                }
            }
        }
    }
}

@Composable
private fun GlassHero(state: SkinHomeState, pager: PagerState, modifier: Modifier) {
    val haze = rememberHazeState()
    val current = state.heroes[pager.currentPage.coerceAtMost(state.heroes.lastIndex)]
    Box(modifier.clip(RoundedCornerShape(36.dp)).background(MaterialTheme.colorScheme.surface)) {
        HorizontalPager(pager, Modifier.fillMaxSize().hazeSource(haze), key = { state.heroes[it].stableKey() }) { page ->
            val item = state.heroes[page]
            val (art, backup) = item.heroArt()
            SkinArt(art, item.name, Modifier.fillMaxSize().then(state.heroClick(item)), backup, BiasAlignment(0f, -0.5f))
        }
        FoldGlassSurface(SlabGlass, haze, Modifier.align(Alignment.BottomStart).padding(10.dp).widthIn(max = 460.dp).fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SkinTitleArt(current, MaterialTheme.typography.headlineLarge.copy(fontSize = 26.sp, lineHeight = 30.sp), height = 54.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(current.factLine().orEmpty(), Modifier.weight(1f), Color.White, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    SkinDots(pager, on = Color.White, off = Color.White.copy(alpha = 0.4f))
                }
                SkinDetailsButton(current, state, icon = Icons.Rounded.PlayArrow, fill = Color.White, ink = Color(0xFF14245C))
            }
        }
    }
}

// Binge Night

private enum class Kind { All, Series, Movies }

private fun MetaPreview.kind() = if (type.lowercase() in setOf("series", "show", "tv", "tvshow", "anime")) Kind.Series else Kind.Movies

private fun SkinHomeState.only(kind: Kind): SkinHomeState {
    if (kind == Kind.All) return this
    return SkinHomeState(
        heroes = heroes.filter { it.kind() == kind },
        resume = resume.filter { (it.seasonNumber != null || it.parentMetaType.lowercase() in setOf("series", "show", "tv")) == (kind == Kind.Series) },
        upcoming = upcoming.takeIf { kind == Kind.Series }.orEmpty(),
        shelves = shelves.mapNotNull { shelf ->
            when (shelf) {
                is SkinFolders -> shelf
                is SkinTitles -> shelf.items.filter { it.kind() == kind }.takeIf { it.isNotEmpty() }
                    ?.let { SkinTitles(shelf.key, shelf.section, it, shelf.opensAll) }
            }
        },
        blurUnwatched, showRatings, animateGifs, watchedKeys, fullyWatchedKeys, onTitle, onTitleMenu, onResume, onResumeMenu, onFolder, onShelf,
    )
}

/** A billboard, the first row with giant numbers, then posters set tight. */
@Composable
private fun BillboardHome(everything: SkinHomeState, posture: SkinPosture, list: LazyListState) {
    var kind by rememberSaveable { mutableStateOf(Kind.All) }
    val hasBoth = remember(everything) {
        everything.shelves.filterIsInstance<SkinTitles>().flatMap { it.items }.map { it.kind() }.distinct().size == 2
    }
    val state = remember(everything, kind, hasBoth) { everything.only(if (hasBoth) kind else Kind.All) }
    val titles = resumeTitles()
    val viewAll = stringResource(Res.string.home_view_all)
    val pager = rememberHeroPager(state)
    val filters: @Composable (Modifier) -> Unit = { modifier -> if (hasBoth) KindChips(kind, { kind = it }, modifier) }
    SkinFeed(
        posture,
        list,
        gap = 14.dp,
        heroHeight = { width, height -> if (width >= 600.dp) height * 0.64f else minOf(height * 0.84f, width * 1.78f) },
        hero = if (state.heroes.isEmpty()) null else { room ->
            if (room.wide) WideBillboard(state, pager, room, filters) else CardBillboard(state, pager, room, filters)
        },
    ) { width ->
        val margin = skinMargin(width)
        val posters = if (width < 600.dp) 108.dp else 128.dp
        if (state.heroes.isEmpty()) item("filters", "filters") { filters(Modifier.padding(horizontal = margin)) }
        skinResume(state, margin, if (width < 600.dp) 200.dp else 240.dp, titles) { SkinHeading(it, Modifier.padding(horizontal = margin)) }
        val numbered = state.shelves.firstOrNull { it is SkinTitles && it.items.size >= 3 }
        state.shelves.forEach { shelf ->
            item(shelf.key, if (shelf === numbered) "numbered" else "shelf") {
                Column {
                    SkinHeading(shelf.title, Modifier.padding(horizontal = margin), action = viewAll, onClick = state.openAll(shelf))
                    if (shelf === numbered && shelf is SkinTitles) NumberedRow(shelf, state, margin, posters + 6.dp)
                    else SkinShelfRow(shelf, state, rememberSkinPosters(posters), margin)
                }
            }
        }
    }
}

@Composable
private fun KindChips(kind: Kind, onKind: (Kind) -> Unit, modifier: Modifier) {
    Row(modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Kind.entries.forEach { entry ->
            val on = entry == kind
            Box(
                Modifier.padding(vertical = 6.dp).height(36.dp).clip(CircleShape).background(if (on) Color.White else Color.Black.copy(alpha = 0.45f))
                    .border(1.dp, if (on) Color.White else Color(0xFF9A9A9A), CircleShape)
                    .selectable(on, role = Role.Tab) { onKind(entry) }.padding(horizontal = 18.dp),
                Alignment.Center,
            ) {
                Text(
                    stringResource(
                        when (entry) {
                            Kind.All -> Res.string.collections_tab_all
                            Kind.Series -> Res.string.media_series
                            Kind.Movies -> Res.string.media_movies
                        },
                    ),
                    color = if (on) Color.Black else Color.White,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        }
    }
}

@Composable
private fun CardBillboard(state: SkinHomeState, pager: PagerState, room: HeroRoom, filters: @Composable (Modifier) -> Unit) {
    val glow = MaterialTheme.colorScheme.secondary
    Column(
        room.modifier.background(Brush.verticalGradient(listOf(glow.copy(alpha = 0.75f), Color.Black))).padding(top = skinTopInset() + 6.dp, bottom = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        filters(Modifier.padding(horizontal = 16.dp))
        HorizontalPager(
            pager,
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 20.dp),
            pageSpacing = 12.dp,
            key = { state.heroes[it].stableKey() },
        ) { page ->
            val item = state.heroes[page]
            // The poster is shown whole, with its own title, so the words below do not repeat it.
            Column(
                Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, Color.White.copy(alpha = 0.35f), RoundedCornerShape(12.dp)).then(state.heroClick(item)),
            ) {
                SkinArt(item.poster ?: item.banner, item.name, Modifier.weight(1f).fillMaxWidth(), item.rawPosterUrl)
                Column(
                    Modifier.fillMaxWidth().padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (item.poster.isNullOrBlank()) SkinTitleArt(item, MaterialTheme.typography.displayLarge.copy(fontSize = 38.sp, lineHeight = 40.sp), center = true)
                    Text(item.genres.take(3).joinToString("  •  "), color = Color.White, style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SkinDetailsButton(item, state, Modifier.weight(1f), Icons.Rounded.PlayArrow, Color.White, Color.Black)
                        MoreButton(item, state)
                    }
                }
            }
        }
    }
}

@Composable
private fun MoreButton(item: MetaPreview, state: SkinHomeState) {
    val more = state.onTitleMenu ?: return
    Box(
        Modifier.size(48.dp).clip(RoundedCornerShape(LocalSkin.current.skin.buttonCorner)).background(Color(0xCC4A4A4A)).clickable(role = Role.Button) { more(item) },
        Alignment.Center,
    ) { Icon(Icons.Rounded.MoreVert, stringResource(Res.string.fold_hero_more, item.name), tint = Color.White) }
}

@Composable
private fun WideBillboard(state: SkinHomeState, pager: PagerState, room: HeroRoom, filters: @Composable (Modifier) -> Unit) {
    val base = MaterialTheme.colorScheme.background
    Box(room.modifier) {
        HorizontalPager(pager, Modifier.fillMaxSize(), key = { state.heroes[it].stableKey() }) { page ->
            val item = state.heroes[page]
            val (art, backup) = item.heroArt()
            Box(Modifier.fillMaxSize().then(state.heroClick(item))) {
                SkinArt(art, item.name, Modifier.fillMaxSize(), backup, BiasAlignment(0f, -0.4f))
                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to base.copy(alpha = 0.88f), 0.62f to base.copy(alpha = 0f))).skinScrim(base, 0.45f))
                Column(
                    Modifier.align(Alignment.BottomStart).padding(start = 28.dp, end = 28.dp, bottom = 26.dp).widthIn(max = 440.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SkinTitleArt(item, MaterialTheme.typography.displayLarge.copy(fontSize = 54.sp, lineHeight = 54.sp), height = 110.dp)
                    item.factLine()?.let { Text(it, color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    item.description?.let { Text(it, color = Color.White, style = MaterialTheme.typography.bodyLarge, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        SkinDetailsButton(item, state, icon = Icons.Rounded.PlayArrow, fill = Color.White, ink = Color.Black)
                        MoreButton(item, state)
                    }
                }
            }
        }
        filters(Modifier.align(Alignment.TopStart).padding(start = 28.dp, top = skinTopInset() + 4.dp))
        SkinDots(pager, Modifier.align(Alignment.BottomEnd).padding(28.dp))
    }
}

/** Posters that stand in front of their place in the row. */
@Composable
private fun NumberedRow(shelf: SkinTitles, state: SkinHomeState, margin: Dp, width: Dp) {
    val posters = rememberSkinPosters(width)
    val card = posters.widthDp.dp
    val colors = MaterialTheme.colorScheme
    val digits = with(LocalDensity.current) { (card * 1.36f).toSp() }
    val stroke = with(LocalDensity.current) { 3.dp.toPx() }
    LazyRow(contentPadding = PaddingValues(horizontal = margin), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        itemsIndexed(shelf.items.distinctBy { it.stableKey() }.take(10), key = { _, item -> item.stableKey() }) { index, item ->
            Row(verticalAlignment = Alignment.Bottom) {
                val number = (index + 1).toString()
                val style = MaterialTheme.typography.displayLarge.copy(fontSize = digits, lineHeight = digits, fontWeight = FontWeight.Black, letterSpacing = (-0.08f * digits.value).sp)
                Box(Modifier.offset(x = 10.dp).clearAndSetSemantics {}) {
                    Text(number, color = colors.background, style = style, maxLines = 1, softWrap = false)
                    Text(number, color = Color(0xFF8C8C8C), style = style.copy(drawStyle = Stroke(stroke)), maxLines = 1, softWrap = false)
                }
                CompositionLocalProvider(LocalPosterCardStyle provides posters) {
                    HomePosterCard(
                        item,
                        isWatched = WatchingState.isPosterWatched(state.watchedKeys, item, state.fullyWatchedKeys),
                        showRating = state.showRatings,
                        onClick = state.onTitle?.let { { it(item) } },
                        onLongClick = state.onTitleMenu?.let { { it(item) } },
                    )
                }
            }
        }
    }
}

// Blue Hour

/** A wide carousel that melts into the page, then rows of wide cards. */
@Composable
private fun WideHome(state: SkinHomeState, posture: SkinPosture, list: LazyListState) {
    val titles = resumeTitles()
    val viewAll = stringResource(Res.string.home_view_all)
    val pager = rememberHeroPager(state)
    val base = MaterialTheme.colorScheme.background
    SkinFeed(
        posture,
        list,
        gap = 16.dp,
        heroHeight = { width, height -> if (width >= 600.dp) minOf(height * 0.52f, width * 0.56f) else width * 1.02f + 24.dp },
        hero = if (state.heroes.isEmpty()) null else { room ->
            Column(room.modifier) {
                val start = if (room.wide) 28.dp else 16.dp
                HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth(), key = { state.heroes[it].stableKey() }) { page ->
                    val item = state.heroes[page]
                    val (art, backup) = item.heroArt()
                    Box(Modifier.fillMaxSize().padding(top = LocalSkinTopBar.current).then(state.heroClick(item))) {
                        SkinArt(art, item.name, Modifier.fillMaxSize(), backup, BiasAlignment(0.3f, -0.3f))
                        Box(Modifier.fillMaxSize().skinScrim(base, 0.4f))
                        Column(
                            Modifier.align(Alignment.BottomStart).padding(horizontal = start, vertical = 6.dp).widthIn(max = 460.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            SkinTitleArt(item, MaterialTheme.typography.headlineLarge.copy(fontSize = 32.sp, lineHeight = 36.sp), height = 80.dp)
                            item.factLine()?.let { Text(it, color = Color.White, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            if (room.wide) item.description?.let { Text(it, color = Color.White, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                SkinDetailsButton(item, state, icon = Icons.Rounded.Info)
                                MoreButton(item, state)
                            }
                        }
                    }
                }
                SkinDots(pager, Modifier.align(Alignment.CenterHorizontally).padding(top = 14.dp, bottom = 4.dp), on = Color.White)
            }
        },
    ) { width ->
        val margin = skinMargin(width)
        skinResume(state, margin, if (width < 600.dp) 230.dp else 270.dp, titles) { SkinHeading(it, Modifier.padding(horizontal = margin), 21) }
        state.shelves.forEach { shelf ->
            item(shelf.key, "shelf") {
                Column {
                    SkinHeading(shelf.title, Modifier.padding(horizontal = margin), 21, viewAll, state.openAll(shelf))
                    SkinShelfRow(shelf, state, rememberSkinPosters(if (width < 600.dp) 116.dp else 132.dp, landscape = true), margin)
                }
            }
        }
    }
}

// Storybook

private val WorldGlows = listOf(
    Color(0xFF3568E0) to Color(0xFF1B2A7A),
    Color(0xFF8A46C8) to Color(0xFF3A1A6E),
    Color(0xFF0E8A8C) to Color(0xFF0C3A63),
    Color(0xFFB0467E) to Color(0xFF4A1A5C),
    Color(0xFFA85A2A) to Color(0xFF4F1F4A),
    Color(0xFF4A6A8E) to Color(0xFF1E2A55),
)

/** A night sky of gradient and stars. It stands still, and is drawn once. */
private fun Modifier.nightSky(palette: SkinPalette): Modifier = drawWithCache {
    val random = Random(7)
    val stars = List(90) { Triple(Offset(random.nextFloat() * size.width, random.nextFloat() * size.height * 0.8f), random.nextFloat(), random.nextFloat()) }
    val sky = Brush.verticalGradient(listOf(palette.background, palette.background, palette.backgroundEnd))
    onDrawBehind {
        drawRect(sky)
        stars.forEach { (at, big, bright) -> drawCircle(Color.White, (0.5f + big * 1.1f).dp.toPx(), at, alpha = 0.15f + bright * 0.5f) }
    }
}

/** A carousel whose neighbours peek in, tiles that open whole catalogs, then soft posters. */
@Composable
private fun WorldsHome(state: SkinHomeState, posture: SkinPosture, list: LazyListState) {
    val palette = LocalSkin.current.palette ?: return
    val titles = resumeTitles()
    val viewAll = stringResource(Res.string.home_view_all)
    val pager = rememberHeroPager(state)
    val worlds = remember(state) { if (state.onShelf == null) emptyList() else state.shelves.filterIsInstance<SkinTitles>().take(6) }
    Box(Modifier.fillMaxSize().nightSky(palette)) {
        SkinFeed(
            posture,
            list,
            gap = 18.dp,
            heroHeight = { width, height -> if (width >= 600.dp) minOf(height * 0.52f, 460.dp) else minOf(height * 0.62f, width * 1.36f) },
            hero = if (state.heroes.isEmpty()) null else { room ->
                val peek = if (room.wide) 64.dp else 34.dp
                Column(room.modifier.padding(top = skinTopInset() + 14.dp, bottom = if (room.pane) 20.dp else 0.dp)) {
                    HorizontalPager(
                        pager,
                        Modifier.weight(1f).fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = peek),
                        pageSpacing = 4.dp,
                        beyondViewportPageCount = 1,
                        key = { state.heroes[it].stableKey() },
                    ) { page ->
                        StoryCard(state.heroes[page], state, room.wide, Modifier.graphicsLayer {
                            val away = ((pager.currentPage - page) + pager.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                            scaleX = 1f - 0.08f * away
                            scaleY = 1f - 0.08f * away
                            alpha = 1f - 0.45f * away
                        })
                    }
                    SkinDots(pager, Modifier.align(Alignment.CenterHorizontally).padding(top = 14.dp), on = palette.accentAlt)
                }
            },
        ) { width ->
            val margin = skinMargin(width) + 4.dp
            if (worlds.size > 1) item("worlds", "worlds") {
                val columns = if (width >= 600.dp) 3 else 2
                Column(Modifier.padding(horizontal = margin), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    worlds.chunked(columns).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            row.forEach { shelf -> WorldTile(shelf, WorldGlows[worlds.indexOf(shelf)], { state.onShelf?.invoke(shelf.section) }, Modifier.weight(1f)) }
                            repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
            }
            skinResume(state, margin, if (width < 600.dp) 220.dp else 260.dp, titles) { SkinHeading(it, Modifier.padding(horizontal = margin), 21) }
            state.shelves.forEach { shelf ->
                item(shelf.key, "shelf") {
                    Column {
                        SkinHeading(shelf.title, Modifier.padding(horizontal = margin), 21, viewAll, state.openAll(shelf))
                        SkinShelfRow(shelf, state, rememberSkinPosters(if (width < 600.dp) 124.dp else 142.dp), margin)
                    }
                }
            }
        }
    }
}

@Composable
private fun StoryCard(item: MetaPreview, state: SkinHomeState, wide: Boolean, modifier: Modifier) {
    val palette = LocalSkin.current.palette ?: return
    val shape = RoundedCornerShape(28.dp)
    val (art, backup) = item.heroArt()
    Box(
        modifier.fillMaxSize().clip(shape).border(2.dp, Brush.verticalGradient(listOf(palette.accent, palette.accentAlt.copy(alpha = 0.35f))), shape)
            .then(state.heroClick(item)),
    ) {
        SkinArt(art, item.name, Modifier.fillMaxSize(), backup, BiasAlignment(0f, -0.5f))
        Column(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().skinScrim(palette.background, 0f).padding(start = 20.dp, end = 20.dp, top = 80.dp, bottom = 18.dp),
            horizontalAlignment = if (wide) Alignment.Start else Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SkinTitleArt(item, MaterialTheme.typography.headlineLarge.copy(fontSize = 30.sp, lineHeight = 34.sp), center = !wide)
            item.factLine()?.let { Text(it, color = palette.ink, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            SkinDetailsButton(item, state, fill = palette.ink, ink = palette.background)
        }
    }
}

/** The way into one catalog: a glow of its own, with the first poster leaning in. */
@Composable
private fun WorldTile(shelf: SkinTitles, glow: Pair<Color, Color>, open: () -> Unit, modifier: Modifier) {
    val shape = RoundedCornerShape(18.dp)
    Row(
        modifier.height(92.dp).clip(shape).background(Brush.linearGradient(listOf(glow.first, glow.second)))
            .border(1.dp, Color.White.copy(alpha = 0.28f), shape).clickable(role = Role.Button, onClick = open),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            shelfTitle(shelf.title, Color.White),
            Modifier.weight(1f).padding(start = 14.dp, end = 4.dp),
            color = Color.White,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp, lineHeight = 19.sp),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Start,
        )
        shelf.items.firstOrNull()?.let { first ->
            SkinArt(
                first.poster,
                first.name,
                Modifier.padding(end = 8.dp).width(58.dp).height(84.dp).offset(y = 12.dp).graphicsLayer { rotationZ = 8f }.clip(RoundedCornerShape(8.dp)),
                describe = false,
            )
        }
    }
}
