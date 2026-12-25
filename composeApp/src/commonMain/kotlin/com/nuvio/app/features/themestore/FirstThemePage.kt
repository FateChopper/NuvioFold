package com.nuvio.app.features.themestore

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.settings.ThemeSettingsRepository
import com.nuvio.app.foldable.HingeSplit
import com.nuvio.app.foldable.HingeStack
import com.nuvio.app.foldable.glass.FoldPageGlass
import com.nuvio.app.foldable.motion.FoldMotion
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.first_theme_body
import nuvio.composeapp.generated.resources.first_theme_title
import nuvio.composeapp.generated.resources.first_theme_use
import org.jetbrains.compose.resources.stringResource
import kotlin.math.absoluteValue

/** Keeps what is under the first-launch theme page from being read out. */
@Composable
internal fun Modifier.underFirstTheme(covered: Boolean): Modifier {
    val asks by SkinRepository.asksFirst.collectAsStateWithLifecycle()
    return if (asks && covered) clearAndSetSemantics {} else this
}

/** Over Home at the first launch on a device: every theme large, and the page itself wears the one in front. */
@Composable
internal fun FirstThemePage() {
    val asks by SkinRepository.asksFirst.collectAsStateWithLifecycle()
    AnimatedVisibility(
        visible = asks,
        enter = EnterTransition.None,
        exit = fadeOut(FoldMotion.fade()) + scaleOut(FoldMotion.travel(), 1.08f),
    ) {
        val pager = rememberPagerState { Skins.all.size }
        val palettes = remember { mutableStateMapOf<String, SkinPalette>() }
        fun choiceOf(skin: Skin) = SkinChoice(skin, palettes[skin.id] ?: skin.palettes.firstOrNull())
        val choice = choiceOf(Skins.all[pager.targetPage])
        if (asks) SystemBarIcons(dark = choice.palette?.light == true)
        val theme by ThemeSettingsRepository.selectedTheme.collectAsStateWithLifecycle()
        val amoled by ThemeSettingsRepository.amoledEnabled.collectAsStateWithLifecycle()
        val custom by ThemeSettingsRepository.customThemeColors.collectAsStateWithLifecycle()
        NuvioTheme(choice, theme, amoled, custom) {
            val base by animateColorAsState(MaterialTheme.colorScheme.background, FoldMotion.fade())
            // Takes the touches that hit nothing, so that Home below gets none.
            Box(Modifier.fillMaxSize().background(base).pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }) {
                FoldPageGlass {
                    FirstThemeContent(pager, choice, ::choiceOf, onPalette = { palettes[choice.skin.id] = it })
                }
            }
        }
    }
}

@Composable
private fun FirstThemeContent(pager: PagerState, choice: SkinChoice, choiceOf: (Skin) -> SkinChoice, onPalette: (SkinPalette) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        when {
            LocalFold.current != null -> HingeStack(
                Modifier.fillMaxSize(),
                top = { Previews(pager, OpenScreen, choiceOf, Modifier.fillMaxSize().safeDrawingPadding().padding(vertical = 16.dp)) },
                bottom = {
                    Column(
                        Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Heading(center = true)
                        Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup(), Arrangement.spacedBy(8.dp)) { SkinNames(pager, Modifier) }
                        Versions(choice, onPalette)
                        UseButton(choice, Modifier.widthIn(max = 420.dp).fillMaxWidth())
                    }
                },
            )
            maxWidth >= 600.dp -> HingeSplit(
                Modifier.fillMaxSize(),
                start = {
                    // Half a screen is tall and narrow, as the cover is.
                    Previews(pager, CoverScreen, choiceOf, Modifier.fillMaxSize().safeDrawingPadding().padding(vertical = 24.dp))
                },
                end = {
                    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp), Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
                        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), Arrangement.spacedBy(18.dp)) {
                            Heading(center = false)
                            Column(Modifier.selectableGroup(), Arrangement.spacedBy(4.dp)) { SkinNames(pager, Modifier.fillMaxWidth(), taglines = true) }
                        }
                        Versions(choice, onPalette)
                        UseButton(choice, Modifier.fillMaxWidth())
                    }
                },
                fallbackStartWidth = maxWidth / 2,
            )
            else -> Column(
                Modifier.fillMaxSize().safeDrawingPadding().padding(vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Heading(center = true, Modifier.padding(horizontal = 24.dp))
                Previews(pager, CoverScreen, choiceOf, Modifier.fillMaxWidth().weight(1f))
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(choice.skin.name, Modifier.semantics { heading() }, color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.headlineLarge.copy(fontSize = 24.sp, lineHeight = 30.sp))
                    Text(stringResource(choice.skin.tagline), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                }
                // As high with one version as with two, so the previews keep their size.
                Box(Modifier.heightIn(min = 48.dp)) { Versions(choice, onPalette) }
                UseButton(choice, Modifier.padding(horizontal = 24.dp).fillMaxWidth())
            }
        }
    }
}

@Composable
private fun Heading(center: Boolean, modifier: Modifier = Modifier) {
    val align = if (center) TextAlign.Center else TextAlign.Start
    Column(modifier, Arrangement.spacedBy(6.dp), if (center) Alignment.CenterHorizontally else Alignment.Start) {
        Text(stringResource(Res.string.first_theme_title), Modifier.semantics { heading() }, color = MaterialTheme.colorScheme.onBackground, style = MaterialTheme.typography.displayLarge.copy(fontSize = 32.sp, lineHeight = 38.sp), textAlign = align)
        Text(stringResource(Res.string.first_theme_body), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, textAlign = align)
    }
}

/** The themes side by side, the one in front at full size. */
@Composable
private fun Previews(pager: PagerState, screen: DpSize, choiceOf: (Skin) -> SkinChoice, modifier: Modifier) {
    BoxWithConstraints(modifier) {
        val width = minOf(maxHeight * (screen.width / screen.height), maxWidth - 72.dp)
        HorizontalPager(
            pager,
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = (maxWidth - width) / 2),
            pageSize = PageSize.Fixed(width),
            pageSpacing = 4.dp,
            beyondViewportPageCount = 0,
            verticalAlignment = Alignment.CenterVertically,
            key = { Skins.all[it].id },
        ) { page ->
            val skin = Skins.all[page]
            val shape = RoundedCornerShape(24.dp)
            Box(
                Modifier.graphicsLayer {
                    val away = (pager.currentPage - page + pager.currentPageOffsetFraction).absoluteValue.coerceAtMost(1f)
                    scaleX = 1f - 0.12f * away
                    scaleY = 1f - 0.12f * away
                    alpha = 1f - 0.35f * away
                }.clip(shape).border(1.dp, MaterialTheme.colorScheme.outline, shape),
            ) {
                SkinPreview(choiceOf(skin), screen, SampleHome, Modifier.width(width))
            }
        }
    }
}

@Composable
private fun SkinNames(pager: PagerState, modifier: Modifier, taglines: Boolean = false) {
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(LocalSkin.current.skin.buttonCorner)
    Skins.all.forEachIndexed { index, skin ->
        val on = index == pager.targetPage
        val view = remember { BringIntoViewRequester() }
        LaunchedEffect(on) { if (on) view.bringIntoView() }
        Column(
            modifier.bringIntoViewRequester(view).clip(shape).background(if (on) colors.primary.copy(alpha = 0.18f) else Color.Transparent)
                .border(1.dp, if (on) colors.primary else Color.Transparent, shape)
                .selectable(on, role = Role.RadioButton) { scope.launch { pager.animateScrollToPage(index) } }
                .heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 6.dp),
            Arrangement.Center,
        ) {
            Text(skin.name, color = colors.onBackground, style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold), maxLines = 1)
            if (taglines) Text(stringResource(skin.tagline), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun Versions(choice: SkinChoice, onPalette: (SkinPalette) -> Unit) {
    if (choice.skin.palettes.size < 2) return
    Row(Modifier.selectableGroup(), Arrangement.spacedBy(10.dp)) {
        choice.skin.palettes.forEach { palette -> PaletteChip(palette, palette == choice.palette) { onPalette(palette) } }
    }
}

@Composable
private fun UseButton(choice: SkinChoice, modifier: Modifier) {
    val haptics = LocalHapticFeedback.current
    SkinButton(
        stringResource(Res.string.first_theme_use, choice.skin.name),
        onClick = {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            SkinRepository.pickFirst(choice)
        },
        modifier.heightIn(min = 54.dp),
    )
}
