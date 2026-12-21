# SPDX-License-Identifier: GPL-3.0-only
"""Regression tests for the profile layout patch, with no Android SDK needed."""
from pathlib import Path
import runpy
from tempfile import TemporaryDirectory
import unittest


patch = runpy.run_path(str(Path(__file__).resolve().parents[1] / "android" / "compact_popups.py"))
PIN = """import androidx.compose.foundation.shape.CircleShape
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            PinKeypad(onDigit = { digit -> checkDigit(digit) })
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center)
"""
SWITCHER = """import androidx.compose.foundation.rememberScrollState
    ProfilePopupContent(onProfileSelected = ::chooseProfile)
    fun NativeProfileSwitcherPopup() {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                            ) { profiles() }
                            InlinePinEntry(verifyPin = verify)
                        }
    }
"""
SELECT = """import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
                .padding(top = statusBarTop)
                .then(
                    if (isTabletLayout) {
                        Modifier
                    } else {
                        Modifier.verticalScroll(rememberScrollState())
                    },
                )
                .padding(horizontal = 24.dp)
        if (isTabletLayout) { Row(Modifier.horizontalScroll(rememberScrollState())) {} }
"""


class ProfileLayoutTest(unittest.TestCase):
    def test_pin_scroll_is_outside_the_keypad(self):
        edited = patch["pin_dialog"](PIN)
        self.assertEqual(edited.count(".verticalScroll(rememberScrollState())"), 1)
        self.assertEqual(edited.partition("PinKeypad")[2], PIN.partition("PinKeypad")[2])
        self.assertIn("Modifier.fillMaxWidth().verticalScroll(", edited)

    def test_two_scroll_axes_keep_separate_states(self):
        edited = patch["switcher"](SWITCHER)
        self.assertEqual(edited.count(".verticalScroll(rememberScrollState())"), 1)
        self.assertIn("Modifier.horizontalScroll(rememberScrollState())", edited)
        self.assertLess(edited.index("NativeProfileSwitcherPopup"), edited.index("Modifier.verticalScroll"))
        self.assertEqual(edited.partition("Row(")[2], SWITCHER.partition("Row(")[2])

    def test_selector_scrolls_at_both_widths(self):
        edited = patch["selection"](SELECT)
        self.assertIn("import androidx.compose.foundation.layout.navigationBarsPadding", edited)
        self.assertLess(edited.index(".navigationBarsPadding()"), edited.index(".verticalScroll("))
        self.assertLess(edited.index(".verticalScroll("), edited.index("if (isTabletLayout)"))
        self.assertEqual(edited.count(".verticalScroll("), 1)
        self.assertEqual(edited.count(".horizontalScroll("), 1)

    def test_upstream_drift_does_not_partially_patch_checkout(self):
        with TemporaryDirectory() as root:
            folder = Path(root) / patch["PROFILES"]
            folder.mkdir(parents=True)
            pin = folder / "PinEntryDialog.kt"
            pin.write_text(PIN)
            (folder / "ProfileSwitcherTab.kt").write_text(SWITCHER)
            broken = folder / "ProfileSelectionScreen.kt"
            for sample in (SELECT + SELECT, SELECT.replace("statusBarTop", "statusHeight")):
                broken.write_text(sample)
                with self.assertRaises(ValueError):
                    patch["apply"](root)
                self.assertEqual(pin.read_text(), PIN)


if __name__ == "__main__":
    unittest.main()
