# SPDX-License-Identifier: GPL-3.0-only
"""Exercise the browsing logic from the exact mobile source ZIP, without a user account."""
from pathlib import Path
from subprocess import run
from tempfile import TemporaryDirectory
from zipfile import ZipFile
import sys


def harness(load):
    def between(text, start, end):
        pos = text.index(start)
        return text[pos:text.index(end, pos)]

    library = between(load("library/LibraryScreen.kt"), "val providerItems = if (selectedProviderId", "if (selectedItem != null)")
    parts = []
    for file, state in [("search/SearchScreen.kt", "listState"), ("catalog/CatalogScreen.kt", "gridState")]:
        source = load(file)
        anchor = "snapshotFlow {\n                val layoutInfo = " + state + ".layoutInfo"
        parts.append(between(source, anchor, "\n            }\n            .filter").split(".layoutInfo\n", 1)[1])
    panel = load("player/FoldControls.kt")
    moments = between(panel, "private data class FoldMoments(", "@Composable")
    assert "duration > 0L && !partyActive" in panel
    assert "remember(title, seasonNumber, episodeNumber, episodeTitle)" in panel
    grid = load("home/components/PosterGrid.kt")
    actual = between(grid, "internal fun foldPosterColumns(", "@Composable")
    roomy = between(grid, "return if (com.nuvio.app.FoldOptions.roomy)", "\n}").replace("com.nuvio.app.FoldOptions.roomy", "enabled")
    hero = load("home/components/HomeHeroSection.kt")
    art = between(hero, 'val banner = art.banner?', 'var failed by remember')
    assert 'onItemActions = onPosterLongClick' in load("home/HomeScreen.kt")
    assert 'val portrait = layout.heroHeight > heroWindowWidth' in hero
    assert 'val layerImageUrl = if (failed) second else first' in hero
    assert 'More actions for' in hero
    preview = between(panel.split('private fun ScrubPreviewTile(',1)[1], 'val chapter = chapters.getOrNull(index)', 'val progress =')
    suggestions = between(load("search/SearchScreen.kt"), "private fun foldCompletions(", "@Composable")
    chapter_steps = between(panel, "val start = chapters.getOrNull(current)?.startMs", "if (previous != null")
    samples = suggestions + """
private data class Stops(val back: Long?, val forward: Long?)
private fun stops(chapters: List<TestChapter>, current: Int, position: Long): Stops {
""" + chapter_steps + """
    return Stops(previous, next)
}

private data class HeroArt(val banner: String?, val poster: String?)
private fun artwork(art: HeroArt, portrait: Boolean): Pair<String?,String?> {
""" + art + """
    return first to second
}
private data class TestChapter(val startMs: Long)
private fun previewMeter(chapters: List<TestChapter>, index: Int, target: Long, duration: Long): Float {
""" + preview + """
    return fraction
}
"""
    return samples + moments + actual + "private fun columns(normal: Int, enabled: Boolean): Int { " + roomy + " }\n" + """
private enum class Kind { Movie, Show, Music }
private data class FileEntry(val name: String)
private data class Entry(val stableKey: String, val name: String, val type: Kind,
    val providerId: String, val files: List<FileEntry>)
private data class State(val items: List<Entry>)
private data class Cell(val index: Int)
private data class Layout(val totalItemsCount: Int, val visibleItemsInfo: List<Cell>)
private fun search(layoutInfo: Layout) = run {
""" + parts[0] + """
}
private fun catalog(layoutInfo: Layout) = run {
""" + parts[1] + """
}
private fun applyFilters(uiState: State, selectedProviderId: String?, selectedType: Kind?,
                         searchQuery: String, selectedCloudItemKey: String?): Pair<List<Entry>, Entry?> {
""" + library + """
    return filteredItems to selectedItem
}
fun main() {
    val history = listOf("Night train", "Train", "A TRAIN", "Trainspotting", "Train to Busan", "Train 4", "Last train")
    check(foldCompletions("train", history) == listOf("Trainspotting", "Train to Busan", "Train 4", "Night train", "A TRAIN"))
    check(foldCompletions("train", emptyList()).isEmpty())
    check(foldCompletions("", history).isEmpty())
    check(foldCompletions("νύ", listOf("Νύχτα")) == listOf("Νύχτα"))
    check(foldCompletions("a", (1..20).map { "A$it" }) == (1..5).map { "A$it" })
    val markers = listOf(TestChapter(0L),TestChapter(12000L),TestChapter(24000L))
    check(stops(markers, 0, 0L) == Stops(null, 12000L))
    check(stops(markers, 1, 14999L) == Stops(0L, 24000L))
    check(stops(markers, 1, 15000L) == Stops(12000L, 24000L))
    check(stops(markers, 2, 24000L) == Stops(12000L, null))
    check(stops(markers, 2, 27000L) == Stops(24000L, null))
    println("Passed history ranking, isolation by input and chapter restart boundaries")
    for (banner in listOf(null, "", "  ", "wide", "tall"))
        for (poster in listOf(null, "", " ", "tall", "wide"))
            for (portrait in listOf(true,false)) {
                val (a,b) = artwork(HeroArt(banner,poster),portrait)
                val options = (if (portrait) listOf(poster,banner) else listOf(banner,poster))
                    .filterNotNull().filter { it.isNotBlank() }.distinct()
                check(listOfNotNull(a,b) == options)
            }
    val chapters = listOf(TestChapter(0L),TestChapter(500L))
    for (t in 0L..1000L) {
        val slot = if (t < 500) 0 else 1
        check(previewMeter(chapters, slot, t, 1000L) == (t - slot*500)/500f)
        check(previewMeter(emptyList(), -1, t, 1000L) == t/1000f)
    }
    check(previewMeter(listOf(TestChapter(1000)),0,1000L,1000L)==1f)
    println("Passed 50 artwork combinations and 2003 chapter and timeline positions")
    val initial = FoldMoments()
    check(initial.save(1000L, 0L) === initial)
    val saved = initial.save(9000L, 20000L).save(1000L, 20000L)
    check(saved.save(1999L, 20000L) === saved)
    val full = saved.save(2000L, 20000L).save(999999L, 20000L)
    check(full.marks == listOf(1000L, 2000L, 9000L, 19999L))
    check(full.save(12000L, 20000L) === full)
    check(full.remove(9000L).save(-5L,20000L).marks == listOf(0L,1000L,2000L,19999L))
    for (duration in listOf(1L, 999L, 5000L, 3600000L, Long.MAX_VALUE))
        for (position in listOf(-1L, 0L, 1L, duration/2, duration))
            for (delta in listOf(Long.MIN_VALUE, -5000L, 0L, 30000L, Long.MAX_VALUE))
                check(saved.target(position, delta, duration) in 0L until duration)
    check(saved.target(20000L, -5000L, 50000L) == 15000L)
    check(saved.target(20000L, 30000L, 40000L) == 39999L)
    for (width in 240..2200 step 8) for (font in listOf(1f,1.5f,2f)) for (hidden in listOf(true,false)) {
        val normal = foldPosterColumns(width.toFloat(),120,font,!hidden)
        check(columns(normal,false)==normal)
        check(columns(normal,true) in 1..normal)
        if (normal>1) check(columns(normal,true)<normal)
    }
    println("Passed moment ordering, limits, removal, 125 seek bounds and 1476 poster layouts")
    val entries = List(2000) { n ->
        Entry("$n", "Title $n", if (n % 2 == 0) Kind.Movie else Kind.Show,
              if (n % 3 == 0) "A" else "B", listOf(FileEntry("clip-$n.mkv")))
    }
    val state = State(entries)
    check(applyFilters(state, null, null, "", null).first === entries)
    var cases = 0
    for (provider in listOf(null, "A", "B", "C"))
        for (kind in listOf(null, Kind.Movie, Kind.Show, Kind.Music))
            for (query in listOf("", "  ", " TiTle 19 ", "CLIP-42.", "missing"))
                for (key in listOf(null, "42", "19", "9999")) {
                    val available = entries.filter { provider == null || it.providerId == provider }
                    val valid = available.any { it.type == kind }
                    val expected = available.filter {
                        (!valid || it.type == kind) && (it.name.contains(query.trim(), true) ||
                            it.files.any { file -> file.name.contains(query.trim(), true) })
                    }
                    val result = applyFilters(state, provider, kind, query, key)
                    check(result.first == expected && result.second == expected.find { it.stableKey == key })
                    cases++
                }
    for (total in 0..100) for (index in -1 until total) {
        val layout = Layout(total, if (index < 0) emptyList() else listOf(Cell(index)))
        check(search(layout) == (index >= total - 4))
        check(catalog(layout) == (index >= total - 6))
    }
    println("Passed $cases filter and selection cases and 5151 layout states across both feeds")
}
"""


if __name__ == "__main__":
    with ZipFile(sys.argv[1]) as archive, TemporaryDirectory() as tmp:
        def load(filename):
            path, = [n for n in archive.namelist() if n.endswith("/commonMain/kotlin/com/nuvio/app/features/" + filename)]
            return archive.read(path).decode()

        src = Path(tmp) / "Browse.kt"
        jar = Path(tmp) / "browse.jar"
        src.write_text(harness(load))
        run(["kotlinc", str(src), "-include-runtime", "-d", str(jar)], check=True)
        run(["java", "-jar", str(jar)], check=True)
