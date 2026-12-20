"""Check the finder patch, and run its actual Kotlin filter when kotlinc is available.

Pass a clean upstream checkout to also run git apply --check.
"""
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
from xml.etree import ElementTree as ET

patch = Path(__file__).with_name("research-feature.patch").resolve()
diff = patch.read_text()
pieces = {part.splitlines()[0].split(" b/")[-1].split("/")[-1]: part
          for part in diff.split("diff --git ")[1:]}
assert len(pieces) == 4

def added(name):
    return "\n".join(l[1:] for l in pieces[name].splitlines()
                     if l.startswith("+") and not l.startswith("+++"))

finder = added("FoldEpisodeFinder.kt")
assert "FoldEpisodeFinder(" in added("MetaDetailsScreen.kt")
assert "FoldEpisodeFinder(" in added("DetailSeriesContent.kt")
assert added("DetailSeriesContent.kt").count("finder()") == 2
assert "if (!open) return" in finder and "remember(rows, query, unwatched, reverse)" in finder
assert "onPlay(video)" in finder and "action(video)" in finder
resources = ET.fromstring(added("fold_finder.xml"))
assert set(re.findall(r"Res.string.(fold_\w+)", finder)) == {s.attrib["name"] for s in resources}

if len(sys.argv) > 1:
    subprocess.run(["git","apply","--check",str(patch)],cwd=sys.argv[1],check=True)

print("Verified both episode layouts, action routing and finder resources.")
if not shutil.which("kotlinc") or not shutil.which("java"):
    print("Kotlin filter test skipped. Requires kotlinc and java.")
    sys.exit(0)

body = finder[finder.index("private data class FinderRow("):finder.index("@OptIn(")]
test = """
private data class MetaVideo(val episode: Int?)
fun main() {
    val rows = listOf(
        FinderRow(0, 1, MetaVideo(7), true, "a storm at sea"),
        FinderRow(1, 2, MetaVideo(7), false, "mountain storm"),
        FinderRow(2, 2, MetaVideo(70), false, "the journey"),
        FinderRow(3, 0, MetaVideo(1), false, "special"),
    )
    fun run(q: String, hide: Boolean = false, reverse: Boolean = false) =
        findEpisodes(rows, q, hide, reverse).map { it.index }
    check(run("S02 E07") == listOf(1))
    check(run("2x7") == listOf(1))
    check(run("7") == listOf(0, 1))
    check(run("E07", true) == listOf(1))
    check(run("S0E1") == listOf(3))
    check(run("  STORM  sea ") == listOf(0))
    check(run("storm", reverse = true) == listOf(1, 0))
    check(run("", true, true) == listOf(3, 2, 1))
    check(run("S3E1").isEmpty())
    println("9 finder query checks passed.")
}
"""
with tempfile.TemporaryDirectory() as folder:
    source = Path(folder) / "Finder.kt"
    jar = Path(folder) / "finder.jar"
    source.write_text(body + "\n" + test)
    subprocess.run(["kotlinc", str(source), "-include-runtime", "-d", str(jar)], check=True)
    subprocess.run(["java", "-jar", str(jar)], check=True)
