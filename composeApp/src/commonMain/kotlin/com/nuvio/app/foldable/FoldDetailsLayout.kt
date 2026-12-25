package com.nuvio.app.foldable

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.LocalFold
import com.nuvio.app.core.ui.LocalOnBackdrop
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.foldable.hinge.FoldSettle
import com.nuvio.app.foldable.hinge.LocalFoldSettle
import com.nuvio.app.foldable.hinge.settles
import com.nuvio.app.foldable.motion.posterLanding

/**
 * True inside the details sections pane when its start edge is a vertical hinge. Rows there scroll under the
 * pane's start padding instead of bleeding up to the crease, so no partial card rests against it.
 */
internal val LocalSectionsStartAtHinge = compositionLocalOf { false }

/** Share of the width the details hero pane takes when no vertical hinge splits the window. */
internal const val DetailsHeroPaneFraction = 0.45f

/**
 * Whether the details hero gets a pane of its own: when a vertical hinge splits the window, in tabletop posture, or
 * when the window is Expanded. Narrower windows keep a single column, with the hero as its first item.
 */
@Composable
internal fun detailsHeroHasOwnPane(width: Dp): Boolean =
    hasVerticalHinge() || LocalFold.current != null || FoldWidthClass.of(width) == FoldWidthClass.Expanded

/**
 * Top gap of the sections list when the hero has its own pane. Beside the hero, the first heading lines up with the
 * back arrow below the status bar; under a tabletop hinge, it is a plain gap.
 */
@Composable
internal fun detailsSectionsTopGap(screenTopInset: Dp): Dp =
    if (LocalFold.current != null) SectionsTopGap else screenTopInset + SectionsTopGap

/**
 * The details screen body over its backdrop. With a [hero], the hero gets its own pane and [sections] scroll on
 * their own in the other: in tabletop posture the hero sits above the hinge and the sections below it; otherwise
 * they are split at a vertical hinge (or at [fallbackStartWidth]). The hero is given a modifier that makes it at
 * least as tall as its pane. Without a hero, [sections] fill the screen. [onBackdrop] is for a page over bright artwork:
 * it darkens the sections' pane.
 *
 * [settle] takes the title from its old place to its new one, and fades the sections in.
 *
 * The hero and the sections are movable content, so a posture flip moves them between the layouts above instead of
 * recreating them, and both keep their scroll.
 */
@Composable
internal fun FoldDetailsLayout(
    settle: FoldSettle? = null,
    onBackdrop: Boolean,
    hero: (@Composable (Modifier) -> Unit)?,
    fallbackStartWidth: Dp,
    sections: @Composable () -> Unit,
) {
    val currentHero by rememberUpdatedState(hero)
    val currentSections by rememberUpdatedState(sections)
    val movableHero = remember { movableContentOf { HeroPane { modifier -> currentHero?.invoke(modifier) } } }
    val movableSections = remember { movableContentOf { currentSections() } }
    CompositionLocalProvider(LocalOnBackdrop provides true, LocalFoldSettle provides settle) {
        if (hero == null) {
            movableSections()
        } else {
            val scrim = if (onBackdrop) sectionsScrimColor() else Color.Transparent
            val sectionsStartAtHinge = hasVerticalHinge()
            val stacked = LocalFold.current != null
            val sectionsPane = @Composable {
                CompositionLocalProvider(LocalSectionsStartAtHinge provides sectionsStartAtHinge) {
                    Box(Modifier.fillMaxSize().background(scrim).settles("sections, stacked: $stacked")) { movableSections() }
                }
            }
            if (stacked) {
                HingeStack(modifier = Modifier.fillMaxSize(), top = movableHero, bottom = sectionsPane)
            } else {
                HingeSplit(start = movableHero, end = sectionsPane, fallbackStartWidth = fallbackStartWidth)
            }
        }
    }
}

/** Scrolls [hero] on its own when it is taller than its pane. */
@Composable
private fun HeroPane(hero: @Composable (Modifier) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize().posterLanding()) {
        val paneHeight = maxHeight
        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { hero(Modifier.heightIn(min = paneHeight)) }
    }
}

/**
 * The end pane's scrim for a single column: fades in below [top] (px, read at draw time so scrolling never
 * recomposes), so sections that scroll up over the backdrop stay legible.
 */
@Composable
internal fun DetailsSectionsScrim(top: () -> Float, modifier: Modifier = Modifier) {
    val scrim = sectionsScrimColor()
    Box(
        modifier
            .fillMaxSize()
            .graphicsLayer { translationY = top() }
            .drawWithCache {
                val fade = Brush.verticalGradient(listOf(Color.Transparent, scrim), endY = ScrimFade.toPx())
                onDrawBehind { drawRect(fade) }
            },
    )
}

@Composable
private fun sectionsScrimColor() = MaterialTheme.colorScheme.background.copy(alpha = NuvioTokens.Opacity.strong)

private val ScrimFade = 96.dp
private val SectionsTopGap = 16.dp
