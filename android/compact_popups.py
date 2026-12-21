# SPDX-License-Identifier: GPL-3.0-only
"""Keep profile selection and PIN controls reachable in short Android windows.

Inspired by luqmanfadlli/NuvioMobile-Enhanced 2126f9c and a8213d6.
Scope the scroll containers to these three layouts. A generic DialogSurface
or bottom sheet may already contain a vertically scrolling list.
"""
from pathlib import Path
import sys


PROFILES = Path("composeApp/src/commonMain/kotlin/com/nuvio/app/features/profiles")
SCROLL = "import androidx.compose.foundation.verticalScroll"
STATE = "import androidx.compose.foundation.rememberScrollState"


def replace_once(source, old, new):
    if source.count(old) != 1:
        raise ValueError("Unexpected profile layout at " + old.strip().splitlines()[0])
    return source.replace(old, new)


def pin_dialog(source):
    anchor = "import androidx.compose.foundation.shape.CircleShape"
    source = replace_once(source, anchor, f"{STATE}\n{SCROLL}\n{anchor}")
    # The keypad also uses fillMaxWidth for each row. Only the wrapping
    # column should scroll, keeping all key sizes and verification intact.
    return replace_once(source, """        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,""", """        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,""")


def switcher(source):
    source = replace_once(source, STATE, f"{STATE}\n{SCROLL}")
    # The regular ProfilePopupContent has its own scroll container already.
    # NativeProfileSwitcherPopup places the PIN pad under a horizontal row.
    return replace_once(source, """                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),""", """                        Column(
                            modifier = Modifier.verticalScroll(rememberScrollState()),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),""")


def selection(source):
    # A wide window can have very little height in landscape or split screen.
    # Keep the same scroll state across the tablet breakpoint.
    anchor = "import androidx.compose.foundation.layout.statusBars"
    source = replace_once(source, anchor, f"import androidx.compose.foundation.layout.navigationBarsPadding\n{anchor}")
    return replace_once(source, """                .padding(top = statusBarTop)
                .then(
                    if (isTabletLayout) {
                        Modifier
                    } else {
                        Modifier.verticalScroll(rememberScrollState())
                    },
                )""", """                .padding(top = statusBarTop)
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())""")


def apply(root):
    folder = Path(root) / PROFILES
    changes = {
        folder / "PinEntryDialog.kt": pin_dialog,
        folder / "ProfileSwitcherTab.kt": switcher,
        folder / "ProfileSelectionScreen.kt": selection,
    }
    # Validate every anchor before modifying any file in the checkout.
    edits = {path: transform(path.read_text()) for path, transform in changes.items()}
    for path, source in edits.items():
        path.write_text(source)


if __name__ == "__main__":
    apply(sys.argv[1])
