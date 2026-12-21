# SPDX-License-Identifier: GPL-3.0-only
"""Reduce Home composition and indexing work in the pinned mobile checkout."""
from pathlib import Path
import sys

HOME = Path('composeApp/src/commonMain/kotlin/com/nuvio/app/features/home')

# Enhanced keeps hero layers across swipe frames. Only keep the visible pair
# here, without eagerly fetching neighbouring banners, logos or metadata.
# https://github.com/luqmanfadlli/NuvioMobile-Enhanced/blob/e8ad78851853757cc3e4b3f98f354d7327ad221e/composeApp/src/commonMain/kotlin/com/nuvio/app/features/home/components/HomeHeroSection.kt
LAYERS = '''private data class HeroPageLayer(val page: Int, val itemIndex: Int)

// These are density-independent composition boundaries. The continuously
// varying fraction is read by the graphics layers and the two dot measurements.
private enum class HeroTransition(val step: Int, val neighborOnTop: Boolean = false) {
    Still(0), Previous(-1), Next(1), PreviousOnTop(-1, true), NextOnTop(1, true),
}

private fun heroTransition(current: Int, count: Int, fraction: Float): HeroTransition = when {
    fraction > 0f && current < count - 1 ->
        if (fraction >= 0.5f) HeroTransition.NextOnTop else HeroTransition.Next
    fraction < 0f && current > 0 ->
        if (fraction <= -0.5f) HeroTransition.PreviousOnTop else HeroTransition.Previous
    else -> HeroTransition.Still
}

private fun heroLayers(current: Int, phase: HeroTransition, itemCount: Int): List<HeroPageLayer> {
    val center = HeroPageLayer(current, current % itemCount)
    if (phase == HeroTransition.Still || itemCount == 1) return listOf(center)
    val page = current + phase.step
    val other = HeroPageLayer(page, page % itemCount)
    return if (phase.neighborOnTop) listOf(center, other) else listOf(other, center)
}

private fun heroVisibility(offset: Float) = (1f - abs(offset)).coerceIn(0f, 1f)
'''

DOT = '''private fun Modifier.heroDot(pager: PagerState, layer: HeroPageLayer?): Modifier {
    // Keep the hit target, rounded ends, row alignment and RTL layout in sync.
    // Static dots never subscribe to the animated pager offset.
    fun fraction() = if (layer == null) 0f else heroVisibility(heroPageOffset(pager, layer.page))
    return this
        .graphicsLayer { alpha = 0.35f + 0.57f * fraction() }
        .layout { measurable, constraints ->
            val width = (8.dp + 24.dp * fraction()).roundToPx()
                .coerceIn(constraints.minWidth, constraints.maxWidth)
            val dot = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
            layout(dot.width, dot.height) { dot.placeRelative(0, 0) }
        }
}
'''

INDEX = '''private fun indexHomeSeeds(candidates: List<CompletedSeriesCandidate>):
    Pair<Map<String, Pair<Int, Int>>, Map<String, Long>> {
    val episodes = mutableMapOf<String, Pair<Int, Int>>()
    val latest = mutableMapOf<String, Long>()
    for (candidate in candidates) {
        val key = candidate.content.id
        // Preserve associate's last value and the maximum timestamp independently.
        episodes[key] = candidate.seasonNumber to candidate.episodeNumber
        latest[key] = maxOf(latest[key] ?: Long.MIN_VALUE, candidate.markedAtEpochMs)
    }
    return episodes to latest
}
'''


def once(code, old, new):
    if code.count(old) != 1:
        raise ValueError('Unexpected Nuvio Mobile anchor: ' + old[:90])
    return code.replace(old, new)


def section(code, start, end, replacement):
    if code.count(start) != 1 or code.count(end) != 1:
        raise ValueError('Unexpected Nuvio Mobile section: ' + start)
    a = code.index(start)
    b = code.index(end, a)
    return code[:a] + replacement + code[b:]


def hero(code):
    code = once(code, 'import androidx.compose.ui.layout.ContentScale',
                '''import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.runtime.structuralEqualityPolicy''')
    code = once(code, '    ScreenActivityEffect(autoScrollPage, items.size) { active ->\n        if (!active || items.size <= 1)',
                '''    val atTop by remember(listState) {
        derivedStateOf(structuralEqualityPolicy<Boolean>()) {
            listState == null || (listState.firstVisibleItemIndex == 0 && !listState.isScrollInProgress)
        }
    }
    ScreenActivityEffect(autoScrollPage, items.size, atTop) { active ->
        if (!active || !atTop || items.size <= 1)''')
    code = section(code, '        val visiblePages = listOf(', '        Box(\n            modifier = Modifier\n                .fillMaxWidth()\n                .heroStretchHeight',
                   '''        val phase by remember(pagerState) {
            derivedStateOf(structuralEqualityPolicy<HeroTransition>()) {
                heroTransition(pagerState.currentPage, pagerState.pageCount, pagerState.currentPageOffsetFraction)
            }
        }
        val visiblePages = remember(currentPage, phase, items.size) {
            heroLayers(currentPage, phase, items.size)
        }
        val currentItem = items[visiblePages.last().itemIndex]

''')
    code = once(code, '''alpha = layer.visibility * backdropFocus.revealAlpha
                                        translationX = -layer.offset * heroWidthPx''',
                '''val pageOffset = heroPageOffset(pagerState, layer.page)
                                        alpha = heroVisibility(pageOffset) * backdropFocus.revealAlpha
                                        translationX = -pageOffset * heroWidthPx''')
    code = once(code, '''alpha = layer.visibility
                                        translationX = -layer.offset * heroWidthPx''',
                '''val pageOffset = heroPageOffset(pagerState, layer.page)
                                        alpha = heroVisibility(pageOffset)
                                        translationX = -pageOffset * heroWidthPx''')
    code = once(code, '''val activeFraction = visiblePages
                                    .firstOrNull { it.itemIndex == index }
                                    ?.visibility ?: 0f''',
                'val dotLayer = visiblePages.firstOrNull { it.itemIndex == index }')
    code = once(code, '''.clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.onBackground)
                                        .graphicsLayer {
                                            alpha = 0.35f + (0.57f * activeFraction)
                                        }
                                        .width(8.dp + (24.dp * activeFraction))''',
                '''.heroDot(pagerState, dotLayer)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.onBackground)''')
    # Blank pager cells drive gestures and measurement but draw no pixels.
    code = once(code, '''modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = 0.01f },''', 'modifier = Modifier.fillMaxSize(),')
    return section(code, 'private data class HeroPageLayer(', 'private fun heroPageOffset(',
                   LAYERS + '\n' + DOT + '\n')


def home(code):
    if 'import com.nuvio.app.core.ui.collectMappedAsState' not in code:
        raise ValueError('Missing mapped state helper')
    code = section(code, '    val activeNextUpSeedContentIds = remember(',
                   '    val visibleContinueWatchingEntries = remember(',
                   '''    val (currentNextUpSeedByContentId, latestCompletedAtBySeries) = remember(allNextUpSeedCandidates) {
        indexHomeSeeds(allNextUpSeedCandidates)
    }
    val activeNextUpSeedContentIds = currentNextUpSeedByContentId.keys

''')
    code = section(code, '    val latestCompletedAtBySeries = remember(',
                   '    val nextUpSuppressedSeriesIds = remember(', '')
    # Same selective subscription pattern as upstream PR #2652. Failure/status
    # changes do not change the empty-state decision and need not rebuild Home.
    code = section(code, '    val serversUiState by remember {',
                   '    val addonManifestsLoading = addonSignals.manifestsLoading',
                   '''    val hasServerLibraries by remember {
        ServerRepository.ensureLoaded()
        ServerRepository.uiState
    }.collectMappedAsState { state ->
        state.connections.any { it.enabled && it.selectedLibraries.isNotEmpty() }
    }
''')
    anchor = 'internal data class CompletedSeriesCandidate('
    return once(code, anchor, INDEX + '\n' + anchor)


def apply(root):
    base = Path(root) / HOME
    h = base / 'components/HomeHeroSection.kt'
    s = base / 'HomeScreen.kt'
    patched_hero = hero(h.read_text())
    patched_home = home(s.read_text())
    h.write_text(patched_hero)
    s.write_text(patched_home)


if __name__ == '__main__':
    apply(sys.argv[1])
