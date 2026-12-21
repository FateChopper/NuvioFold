# SPDX-License-Identifier: GPL-3.0-only
"""Adapt the shared grids and home banner to the available Compose window."""
from pathlib import Path
import sys

BASE = Path("composeApp/src/commonMain/kotlin/com/nuvio/app/features")
GRID = "home/components/PosterGrid.kt"
HOME = "home/components/HomeHeroSection.kt"
LIBRARY = "library/LibraryScreen.kt"
SEARCH = "search/SearchScreen.kt"
CATALOG = "catalog/CatalogScreen.kt"

OLD_SIZES = """(screenWidth: Dp): Int =
    when {
        screenWidth >= 1400.dp -> 7
        screenWidth >= 1200.dp -> 6
        screenWidth >= 1000.dp -> 5
        screenWidth >= 840.dp -> 4
        else -> 3
    }"""

# This section is pure Kotlin so it can also run in the JVM test without Compose.
COLUMNS = """internal fun foldPosterColumns(
    windowDp: Float, posterDp: Int, fontScale: Float, labelsVisible: Boolean,
): Int {
    // All three grids have 16 dp outer margins and 12 dp between tiles.
    // A compact phone keeps three columns if its labels still fit.
    val budget = (windowDp - 32f + 12f).coerceAtLeast(0f)
    val extra = if (labelsVisible) (fontScale - 1f).coerceIn(0f, 1f) * 64f else 0f
    val compact = (budget / (92f + extra + 12f)).toInt().coerceIn(1, 3)
    val desired = posterDp.coerceIn(104, 140) + extra
    return (budget / (desired + 12f)).toInt().coerceIn(compact, 10)
}"""

SIZES = COLUMNS + """

@Composable
internal fun foldPosterGridColumns(
    width: Dp,
    style: com.nuvio.app.core.ui.PosterCardStyleUiState = rememberPosterCardStyleUiState(),
): Int = foldPosterColumns(
    width.value,
    style.widthDp,
    androidx.compose.ui.platform.LocalDensity.current.fontScale,
    !style.hideLabelsEnabled,
)"""

FALLBACK = """            } else {
                // A missing poster must remain identifiable even with labels hidden.
                Text(
                    text = item.name,
                    modifier = Modifier.align(Alignment.Center).padding(10.dp),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            NuvioPosterWatchedOverlay("""

OLD_GRADIENT = """                            Brush.verticalGradient(
                                colors = listOf(
                                    MaterialTheme.colorScheme.background.copy(alpha = 0.02f),
                                    MaterialTheme.colorScheme.background.copy(alpha = 0.12f),
                                    MaterialTheme.colorScheme.background.copy(alpha = 0.34f),
                                    MaterialTheme.colorScheme.background.copy(alpha = 0.78f),
                                ),
                            ),"""

# Replace the existing wash, rather than painting a third translucent layer.
GRADIENT = """                            foldHeroScrim(layout.isTablet),"""
HERO_HELPERS = """
@Composable
private fun foldHeroScrim(wide: Boolean): Brush {
    val background = MaterialTheme.colorScheme.background
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current ==
        androidx.compose.ui.unit.LayoutDirection.Rtl
    return remember(background, wide, rtl) {
        if (wide) {
            val colors = listOf(0.76f, 0.51f, 0.12f, 0.03f).map { background.copy(alpha = it) }
            Brush.horizontalGradient(if (rtl) colors.reversed() else colors)
        } else {
            Brush.verticalGradient(listOf(0.02f, 0.12f, 0.34f, 0.78f).map { background.copy(alpha = it) })
        }
    }
}

"""
# Anchor on the head of the content column, away from the pager internals.
HERO_ANCHOR = """                Column(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()"""

DETAILS = """                if (layout.isTablet && onItemClick != null) {
                    // The wide layout used to expose details only on the title.
                    // Keep this target opposite the title and above the indicators.
                    Surface(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(PaddingValues(horizontal = layout.contentHorizontalPadding).withVerticalBar())
                            .padding(bottom = layout.contentVerticalPadding + 38.dp)
                            .widthIn(max = heroWindowWidth * 0.20f)
                            .clip(CircleShape)
                            .clickable(role = androidx.compose.ui.semantics.Role.Button) {
                                onItemClick(currentItem)
                            },
                        color = MaterialTheme.colorScheme.onBackground,
                        contentColor = MaterialTheme.colorScheme.background,
                        shape = CircleShape,
                    ) {
                        val label = stringResource(Res.string.home_view_details)
                        if (heroWindowWidth >= 840.dp && LocalDensity.current.fontScale <= 1.2f) {
                            Text(
                                text = label,
                                modifier = Modifier.heightIn(min = 48.dp)
                                    .wrapContentHeight().padding(horizontal = 18.dp, vertical = 10.dp),
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Info,
                                contentDescription = label,
                                modifier = Modifier.size(48.dp).padding(12.dp),
                            )
                        }
                    }
                }

"""

IMPORTS = """import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.Icon"""

OLD_LIB = "val gridColumns = remember(maxWidth) { posterGridColumnCountForWidth(maxWidth) }"
OLD_SEARCH = """val discoverColumns = remember(maxWidth) {
            posterGridColumnCountForWidth(maxWidth)
        }"""
OLD_CATALOG = "val columns = remember(maxWidth) { catalogGridColumnsForWidth(maxWidth) }"
OLD_IMPORT = "import com.nuvio.app.features.home.components.posterGridColumnCountForWidth"
NEW_IMPORT = "import com.nuvio.app.features.home.components.foldPosterGridColumns"
WATCHED = "            }\n            NuvioPosterWatchedOverlay("


def apply(root):
    folder = Path(root) / BASE
    sources = {name: (folder / name).read_text() for name in (GRID, HOME, LIBRARY, SEARCH, CATALOG)}

    def change(name, old, new):
        if sources[name].count(old) != 1:
            raise ValueError(f"{name}: expected one anchor {old[:55]}")
        sources[name] = sources[name].replace(old, new)

    change(GRID, "internal fun posterGridColumnCountForWidth" + OLD_SIZES, SIZES)
    change(GRID, "import androidx.compose.foundation.layout.aspectRatio",
           "import androidx.compose.foundation.layout.aspectRatio\nimport androidx.compose.foundation.layout.padding")
    change(CATALOG, "private fun catalogGridColumnsForWidth" + OLD_SIZES, "")
    change(CATALOG, "import androidx.compose.ui.unit.Dp\n", NEW_IMPORT + "\n")
    change(CATALOG, OLD_CATALOG, "val columns = foldPosterGridColumns(maxWidth, posterCardStyle)")
    for name in (LIBRARY, SEARCH):
        change(name, OLD_IMPORT, NEW_IMPORT)
    change(LIBRARY, OLD_LIB, "val gridColumns = foldPosterGridColumns(maxWidth)")
    change(SEARCH, OLD_SEARCH, "val discoverColumns = foldPosterGridColumns(maxWidth)")
    for name in (GRID, CATALOG):
        change(name, WATCHED, FALLBACK)
    change(HOME, "import androidx.compose.foundation.layout.widthIn",
           "import androidx.compose.foundation.layout.widthIn\n" + IMPORTS)
    change(HOME, OLD_GRADIENT, GRADIENT)
    change(HOME, HERO_ANCHOR, DETAILS + HERO_ANCHOR)
    change(HOME, "internal fun homeHeroLayout(", HERO_HELPERS + "internal fun homeHeroLayout(")
    change(HOME, "        val heroWidthPx = with(LocalDensity.current)",
           "        val heroWindowWidth = maxWidth\n        val heroWidthPx = with(LocalDensity.current)")
    for name, text in sources.items():
        (folder / name).write_text(text.rstrip() + "\n")


if __name__ == "__main__":
    apply(sys.argv[1])
