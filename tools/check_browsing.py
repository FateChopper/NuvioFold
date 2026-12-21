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
    return """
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
