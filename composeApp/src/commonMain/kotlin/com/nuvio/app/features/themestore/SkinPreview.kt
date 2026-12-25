package com.nuvio.app.features.themestore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.FloatingNavigationItem
import com.nuvio.app.core.ui.LocalBottomInsetsConsumed
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.core.ui.LocalFoldPosture
import com.nuvio.app.core.ui.LocalPosterCardStyle
import com.nuvio.app.core.ui.LocalPosterSources
import com.nuvio.app.core.ui.LocalVerticalBarPadding
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.home.HomeRepository
import com.nuvio.app.features.home.canOpenCatalog
import com.nuvio.app.features.settings.ThemeSettingsRepository
import com.nuvio.app.foldable.glass.FoldGlassSurface
import com.nuvio.app.foldable.glass.FoldGlassTokens
import com.nuvio.app.foldable.glass.FoldPageGlass

/** The two screens of a foldable, as the store shows them. */
internal val CoverScreen = DpSize(360.dp, 760.dp)
internal val OpenScreen = DpSize(840.dp, 900.dp)

/** The user's own rows for the previews, or made-up ones while there are none. */
@Composable
internal fun rememberPreviewHome(): SkinHomeState {
    val home by HomeRepository.uiState.collectAsStateWithLifecycle()
    return remember(home) {
        if (home.sections.all { it.items.isEmpty() }) return@remember SampleHome
        previewState(
            heroes = home.heroItems.ifEmpty { home.sections.firstOrNull()?.items.orEmpty() }.take(5),
            shelves = home.sections.filter { it.items.isNotEmpty() }.take(6).map { section ->
                SkinTitles(section.key, section, section.items.take(12), section.canOpenCatalog(12))
            },
        )
    }
}

/** [choice] on a small [screen]: the theme's real Home and navigation, drawn small. Nothing in it can be tapped or read out. */
@Composable
internal fun SkinPreview(choice: SkinChoice, screen: DpSize, state: SkinHomeState, modifier: Modifier = Modifier) {
    val theme by ThemeSettingsRepository.selectedTheme.collectAsStateWithLifecycle()
    val amoled by ThemeSettingsRepository.amoledEnabled.collectAsStateWithLifecycle()
    val custom by ThemeSettingsRepository.customThemeColors.collectAsStateWithLifecycle()
    BoxWithConstraints(
        modifier.aspectRatio(screen.width / screen.height).clearAndSetSemantics {}.focusProperties { canFocus = false },
    ) {
        val density = LocalDensity.current.density * (maxWidth / screen.width)
        CompositionLocalProvider(
            LocalDensity provides Density(density, 1f),
            LocalSkinPreview provides true,
            LocalBottomInsetsConsumed provides true,
            LocalFold provides null,
            LocalFoldPosture provides null,
            LocalPosterSources provides null,
            LocalPosterCardStyle provides null,
            LocalVerticalBarPadding provides PaddingValues(),
        ) {
            NuvioTheme(choice, theme, amoled, custom) {
                // The screen's own size, whatever rounding the frame had.
                Box(Modifier.size(screen).background(MaterialTheme.colorScheme.background)) { PreviewScreen(choice.skin, screen.width >= 600.dp, state) }
            }
        }
        // Taps go to the card, not to what is in the picture.
        Box(Modifier.fillMaxSize().pointerInput(Unit) {
            awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial) }
        })
    }
}

@Composable
private fun PreviewScreen(skin: Skin, wide: Boolean, state: SkinHomeState) {
    val items = remember {
        listOf(Icons.Filled.Home to "Home", Icons.Rounded.Search to "Search", Icons.Rounded.VideoLibrary to "Library", Icons.Rounded.Person to "Profile")
            .mapIndexed { index, (icon, label) -> FloatingNavigationItem(label, index == 0, {}, icon) }
    }
    val place = skin.navigation.place(wide)
    val list = rememberLazyListState()
    val scroll = remember(list) { SkinHomeScroll(list) }
    CompositionLocalProvider(LocalSkinTopBar provides if (place == SkinNavigationPlace.Top) SkinTopBarHeight else 0.dp) {
        Column {
            Box(Modifier.weight(1f)) {
                FoldPageGlass {
                    if (skin.home == SkinHomeKind.Nuvio) {
                        NuvioPreviewHome(state, wide)
                    } else {
                        SkinHome(state, scroll, Modifier.padding(start = if (place == SkinNavigationPlace.Start) skinRailWidth() else 0.dp), SkinPosture.Flat)
                    }
                }
                val floating = when (place) {
                    null -> null
                    SkinNavigationPlace.Top -> Alignment.TopCenter
                    SkinNavigationPlace.Start -> Alignment.CenterStart
                    SkinNavigationPlace.FloatingBottom -> Alignment.BottomCenter
                    SkinNavigationPlace.Bottom -> null
                }
                if (floating != null) SkinNavigation(skin.navigation, items, wide, null, Modifier.align(floating))
                if (place == null) PreviewDock(items, wide, Modifier.align(if (wide) Alignment.CenterStart else Alignment.BottomCenter))
            }
            if (place == SkinNavigationPlace.Bottom) SkinNavigation(skin.navigation, items, wide, null)
        }
    }
}

/** The app's own Home in outline: its hero, then its shelves. */
@Composable
private fun NuvioPreviewHome(state: SkinHomeState, wide: Boolean) {
    val base = MaterialTheme.colorScheme.background
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        state.heroes.firstOrNull()?.let { hero ->
            Box(Modifier.fillMaxWidth().height(if (wide) 420.dp else 440.dp)) {
                SkinArt(hero.banner, hero.name, Modifier.fillMaxSize(), hero.poster)
                Box(Modifier.fillMaxSize().skinScrim(base, 0.4f))
                Column(
                    Modifier.align(Alignment.BottomStart).padding(start = if (wide) 110.dp else 20.dp, end = 20.dp).widthIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SkinTitleArt(hero, MaterialTheme.typography.displayLarge)
                    SkinDetailsButton(hero, state, fill = Color.White, ink = Color(0xFF0C0A12))
                }
            }
        }
        val margin = if (wide) 110.dp else 20.dp
        state.shelves.take(3).forEach { shelf ->
            Column {
                SkinHeading(shelf.title, Modifier.padding(horizontal = margin))
                SkinShelfRow(shelf, state, rememberSkinPosters(if (wide) 130.dp else 116.dp), margin)
            }
        }
    }
}

@Composable
private fun PreviewDock(items: List<FloatingNavigationItem>, wide: Boolean, modifier: Modifier) {
    FoldGlassSurface(FoldGlassTokens.E2, null, modifier.padding(if (wide) 18.dp else 22.dp)) {
        val icons: @Composable () -> Unit = {
            items.forEach { item ->
                Box(Modifier.size(54.dp).clip(CircleShape).background(if (item.selected) Color.White.copy(alpha = 0.22f) else Color.Transparent), Alignment.Center) {
                    item.icon?.let { Icon(it, null, tint = Color.White) }
                }
            }
        }
        if (wide) Column(Modifier.padding(5.dp), Arrangement.spacedBy(6.dp)) { icons() } else Row(Modifier.padding(5.dp), Arrangement.spacedBy(6.dp)) { icons() }
    }
}
