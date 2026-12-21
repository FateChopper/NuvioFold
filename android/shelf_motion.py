# SPDX-License-Identifier: GPL-3.0-only
"""Limit poster fades to stationary Home rows. Keep Coil's existing loader and keys."""
from pathlib import Path
import sys
from textwrap import indent

BASE = Path("composeApp/src/commonMain/kotlin/com/nuvio/app")
SHELF = BASE / "core/ui/ShelfComponents.kt"
HOME = BASE / "features/home/HomeScreen.kt"

# Compose already schedules cancellable lazy precomposition ahead of the viewport.
# Use each actual card's constraints and interceptor chain. A parallel URL queue
# would lose custom poster fallback keys and fetch art users might never see.
MODEL = """internal val LocalFoldFeed = androidx.compose.runtime.staticCompositionLocalOf<LazyListState?> { null }
private val LocalFoldShelf = androidx.compose.runtime.staticCompositionLocalOf<LazyListState?> { null }

@Composable
private fun foldShelfImage(url: String, fallback: String? = null): Any {
    val context = coil3.compose.LocalPlatformContext.current
    val feed = LocalFoldFeed.current
    val row = LocalFoldShelf.current
    return remember(url, fallback, context) {
        // Sample once per image. Scroll transitions must never invalidate
        // existing cards or restart an in-flight download or decode.
        val moving = feed != null && androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation {
            feed.isScrollInProgress || row?.isScrollInProgress == true
        }
        val backup = fallback?.takeIf { it.isNotBlank() && it != url }
        if (!moving && backup == null) return@remember url
        val request = coil3.request.ImageRequest.Builder(context).data(url)
        if (moving) request.crossfade(false)
        if (backup != null) {
            request.memoryCacheKeyExtras(
                mapOf(com.nuvio.app.core.poster.CustomPosterFallbackInterceptor.FALLBACK_URL_KEY to backup)
            )
        }
        request.build()
    }
}

"""

PREVIEW = """                                    val preview = remember(activeProfileId, section.items) {
                                        if (section.items.size <= HOME_CATALOG_PREVIEW_LIMIT) section.items
                                        else section.items.take(HOME_CATALOG_PREVIEW_LIMIT)
                                    }
"""


def once(source, old, new):
    if source.count(old) != 1:
        raise ValueError("Unexpected Nuvio shelf anchor: " + old[:70])
    return source.replace(old, new)


def wrap(source, start, stop, provider, include_stop=False):
    if source.count(start) != 1 or source.count(stop) != 1:
        raise ValueError("Unexpected Nuvio shelf scope: " + start)
    left = source.index(start)
    right = source.index(stop, left) + (len(stop) if include_stop else 0)
    prefix = start[:len(start) - len(start.lstrip())]
    return (source[:left] + prefix + "androidx.compose.runtime.CompositionLocalProvider(" +
            provider + ") {\n" + indent(source[left:right], "    ") + prefix + "}\n" + source[right:])


def shelf(source):
    if "LocalFoldShelf" in source:
        raise ValueError("Shelf motion already applied")
    source = once(source, "import coil3.compose.AsyncImage\n",
                  "import coil3.compose.AsyncImage\nimport coil3.request.crossfade\n")
    source = wrap(source, "        LazyRow(\n", "    }\n}\n\n@Composable\nfun NuvioPosterCard(",
                  "LocalFoldShelf provides state")
    source = once(source, "@Composable\nfun NuvioPosterCard(", MODEL + "@Composable\nfun NuvioPosterCard(")
    beginning = "                val platformContext = coil3.compose.LocalPlatformContext.current\n"
    end = "                AsyncImage(\n                    model = imageModel,"
    left = source.index(beginning)
    right = source.index(end, left)
    block = source[left:right]
    if block.count("FALLBACK_URL_KEY") != 1 or block.count("val imageModel = remember(") != 1:
        raise ValueError("Unexpected poster fallback handling")
    source = once(source, block + end, "                AsyncImage(\n                    model = foldShelfImage(imageUrl, fallbackImageUrl),")
    return once(source, "model = bottomLeftLogoUrl,", "model = foldShelfImage(bottomLeftLogoUrl),")


def home(source):
    start = "                                    HomeCatalogRowSection(\n"
    stop = "                                        onPosterLongClick = onPosterLongClick,\n                                    )\n"
    source = once(source, "entries = section.items.take(HOME_CATALOG_PREVIEW_LIMIT),", "entries = preview,")
    source = once(source, start, PREVIEW + start)
    return wrap(source, start, stop, "com.nuvio.app.core.ui.LocalFoldFeed provides homeListState", include_stop=True)


def apply(root):
    shelf_path, home_path = Path(root) / SHELF, Path(root) / HOME
    shelf_code = shelf(shelf_path.read_text())
    home_code = home(home_path.read_text())
    shelf_path.write_text(shelf_code)
    home_path.write_text(home_code)


if __name__ == "__main__":
    apply(sys.argv[1])
