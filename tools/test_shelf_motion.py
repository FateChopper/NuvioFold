# SPDX-License-Identifier: GPL-3.0-only
"""Guard poster loading, fallback and profile isolation in the Home transformation."""
import importlib.util
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / "android/shelf_motion.py"
spec = importlib.util.spec_from_file_location("shelf_motion", SCRIPT)
patch = importlib.util.module_from_spec(spec)
spec.loader.exec_module(patch)

SHELF = """import coil3.compose.AsyncImage
    Column {
        LazyRow(
            state = state,
        ) { items(entries) { itemContent(it) } }
    }
}

@Composable
fun NuvioPosterCard(
                val platformContext = coil3.compose.LocalPlatformContext.current
                val imageModel = remember(url) { FALLBACK_URL_KEY }
                AsyncImage(
                    model = imageModel,
                    contentScale = ContentScale.Crop,
                )
                AsyncImage(
                    model = bottomLeftLogoUrl,
                    contentScale = ContentScale.Fit,
                )
"""

HOME = """                                    HomeCatalogRowSection(
                                        entries = section.items.take(HOME_CATALOG_PREVIEW_LIMIT),
                                        onPosterLongClick = onPosterLongClick,
                                    )
"""


class ShelfMotionTests(unittest.TestCase):
    def test_each_image_keeps_its_loader_constraints_and_fallback_policy(self):
        code = patch.shelf(SHELF)
        self.assertEqual(code.count("AsyncImage("), 2)
        self.assertIn("model = foldShelfImage(imageUrl, fallbackImageUrl)", code)
        self.assertIn("model = foldShelfImage(bottomLeftLogoUrl)", code)
        self.assertIn("ContentScale.Crop", code)
        self.assertIn("ContentScale.Fit", code)
        self.assertIn("it.isNotBlank() && it != url", code)
        self.assertEqual(code.count("FALLBACK_URL_KEY to backup"), 1)
        for extra in (".enqueue(", ".execute(", ".size(", ".memoryCacheKey("):
            self.assertNotIn(extra, code)

    def test_scroll_never_becomes_a_request_key(self):
        code = patch.shelf(SHELF)
        self.assertIn("LocalFoldShelf provides state", code)
        self.assertIn("remember(url, fallback, context)", code)
        self.assertIn("feed != null && androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation", code)
        self.assertIn("feed.isScrollInProgress || row?.isScrollInProgress == true", code)
        self.assertIn("if (moving) request.crossfade(false)", code)
        self.assertIn("if (!moving && backup == null) return@remember url", code)

    def test_limit_and_profile_scoped_reuse(self):
        code = patch.home(HOME)
        self.assertIn("remember(activeProfileId, section.items)", code)
        self.assertIn("if (section.items.size <= HOME_CATALOG_PREVIEW_LIMIT) section.items", code)
        self.assertIn("else section.items.take(HOME_CATALOG_PREVIEW_LIMIT)", code)
        self.assertIn("LocalFoldFeed provides homeListState", code)
        self.assertIn("entries = preview,", code)
        self.assertIn("onPosterLongClick = onPosterLongClick,", code)
        self.assertEqual(code.count("{"), code.count("}"))

    def test_drift_does_not_partially_patch_checkout(self):
        with TemporaryDirectory() as tmp:
            home, shelf = Path(tmp) / patch.HOME, Path(tmp) / patch.SHELF
            for file in [home, shelf]:
                file.parent.mkdir(parents=True)
            home.write_text("unsupported layout")
            shelf.write_text(SHELF)
            with self.assertRaises(ValueError):
                patch.apply(tmp)
            self.assertEqual(shelf.read_text(), SHELF)
            home.write_text(HOME)
            patch.apply(tmp)
            with self.assertRaises(ValueError):
                patch.apply(tmp)
            with self.assertRaises(ValueError):
                patch.shelf(SHELF.replace("FALLBACK_URL_KEY", "OTHER"))


if __name__ == "__main__":
    unittest.main()
