# SPDX-License-Identifier: GPL-3.0-only
"""Exercise the Kotlin injected by browse_performance.py without a device or network."""
import importlib.util
from pathlib import Path
import shutil
from subprocess import run
from tempfile import TemporaryDirectory
import unittest

SCRIPT = Path(__file__).resolve().parents[1] / 'android/browse_performance.py'
spec = importlib.util.spec_from_file_location('browse_performance', SCRIPT)
patch = importlib.util.module_from_spec(spec)
spec.loader.exec_module(patch)


class BrowseTests(unittest.TestCase):
    def test_upstream_drift_aborts_before_writing(self):
        with TemporaryDirectory() as tmp:
            base = Path(tmp) / patch.HOME
            (base / 'components').mkdir(parents=True)
            hero = base / 'components/HomeHeroSection.kt'
            home = base / 'HomeScreen.kt'
            hero.write_text('unknown pager')
            home.write_text('old screen')
            with self.assertRaises(ValueError):
                patch.apply(tmp)
            self.assertEqual(hero.read_text(), 'unknown pager')
            self.assertEqual(home.read_text(), 'old screen')
        with self.assertRaises(ValueError):
            patch.section('aaa', 'a', 'a', 'new')
        with self.assertRaises(ValueError):
            patch.once('two two', 'two', 'new')

    def test_home_collects_only_library_presence_and_indexes_once(self):
        fixture = """import com.nuvio.app.core.ui.collectMappedAsState
    val activeNextUpSeedContentIds = remember(allNextUpSeedCandidates) { oldKeys() }
    val currentNextUpSeedByContentId = remember(allNextUpSeedCandidates) { oldMap() }
    val visibleContinueWatchingEntries = remember(entries) { visible() }
    val latestCompletedAtBySeries = remember(allNextUpSeedCandidates) { oldGroups() }
    val nextUpSuppressedSeriesIds = remember(entries) { suppress() }
    val serversUiState by remember { oldConnectionState() }
    val addonManifestsLoading = addonSignals.manifestsLoading
internal data class CompletedSeriesCandidate(
"""
        result = patch.home(fixture)
        self.assertNotIn('old', result)
        self.assertIn('it.enabled && it.selectedLibraries.isNotEmpty()', result)
        self.assertIn('currentNextUpSeedByContentId.keys', result)
        self.assertEqual(result.count('indexHomeSeeds(allNextUpSeedCandidates)'), 1)
        self.assertIn('visible()', result)
        self.assertIn('suppress()', result)
        with self.assertRaises(ValueError):
            patch.home(result)

    @unittest.skipUnless(shutil.which('kotlinc') and shutil.which('java'), 'Kotlin/JDK required')
    def test_kotlin_layer_boundaries_and_continue_watching(self):
        with TemporaryDirectory() as tmp:
            src = Path(tmp) / 'Browse.kt'
            jar = Path(tmp) / 'browse.jar'
            src.write_text('import kotlin.math.abs\n' + patch.LAYERS + patch.INDEX + TESTS)
            run(['kotlinc', str(src), '-include-runtime', '-d', str(jar)], check=True)
            run(['java', '-jar', str(jar)], check=True)


TESTS = """
private data class Title(val id: String)
private data class CompletedSeriesCandidate(
    val content: Title, val seasonNumber: Int, val episodeNumber: Int, val markedAtEpochMs: Long,
)

fun main() {
    var samples = 0
    for (size in listOf(1, 2, 3, 16)) {
        val count = if (size == 1) 1 else Int.MAX_VALUE
        for (current in listOf(0, 1, 2, 15, Int.MAX_VALUE / 2, count - 2, count - 1)
                .filter { it in 0 until count }.distinct()) {
            for (tick in -60..60) {
                val fraction = tick / 120f
                val actual = heroLayers(current, heroTransition(current, count, fraction), size)
                val expected = listOf(current, current - 1, current + 1)
                    .filter { it in 0 until count }
                    .filter { abs((current - it) + fraction) < 1f }
                    .sortedBy { 1f - abs((current - it) + fraction) }
                check(actual.map { it.page } == expected)
                check(actual.map { it.itemIndex } == expected.map { it % size })
                check(actual.map { it.itemIndex }.distinct().size == actual.size)
                for (layer in actual) {
                    val offset = (current - layer.page) + fraction
                    check(heroVisibility(offset) == (1f - abs(offset)).coerceIn(0f, 1f))
                }
                samples++
            }
        }
    }
    // One forward swipe. Membership/order should change only at boundaries.
    val states = (0..120).map {
        val page = if (it <= 60) 10 else 11
        page to heroTransition(page, 100, it / 120f - (page - 10))
    }
    check(states.zipWithNext().count { (a,b) -> a != b } == 4)
    for (n in listOf(0, 1, 12, 4000)) {
        val candidates = List(n) {
            CompletedSeriesCandidate(Title("series" + (it % 79)), it % 9, it, 10000L - it)
        }
        val (episodes, latest) = indexHomeSeeds(candidates)
        check(episodes == candidates.associate { it.content.id to (it.seasonNumber to it.episodeNumber) })
        check(episodes.keys.toList() == candidates.map { it.content.id }.distinct())
        check(latest == candidates.groupBy { it.content.id }.mapValues { pair ->
            pair.value.maxOf { it.markedAtEpochMs }
        })
    }
    println("Verified $samples hero states, swipe transitions and Continue Watching index")
}
"""

if __name__ == '__main__':
    unittest.main()
