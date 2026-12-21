# SPDX-License-Identifier: GPL-3.0-only
from contextlib import redirect_stderr, redirect_stdout
from io import StringIO
from subprocess import TimeoutExpired
from unittest import TestCase
from unittest.mock import patch

import measure_motion as motion


SAMPLE = """---PROFILEDATA---
FrameInterval,Flags,FrameCompleted,IntendedVsync,FrameDeadline,
8333333,0,108000000,100000000,107000000,
16666667,0,220000000,200000000,221000000,
8333333,1,399000000,300000000,308000000,
8333333,0,0,400000000,408000000,
8333333,0,9223372036854775807,500000000,508000000,
---PROFILEDATA---
---PROFILEDATA---
Flags,IntendedVsync,FrameCompleted,
0,600000000,609000000,
---PROFILEDATA---
"""


class MotionTests(TestCase):
    def test_measures_only_valid_rows_with_independent_budgets(self):
        result = motion.summarize(SAMPLE)
        for expected in ("3 unflagged", "p95 20.00 ms", "120 Hz × 1", "60 Hz × 1",
                         "interval: 1/2", "deadline: 1/2", "(8.33 ms): 1/3"):
            self.assertIn(expected, result)

    def test_nearest_rank_and_missing_fields(self):
        result = motion.summarize("Flags,IntendedVsync,FrameCompleted\n" +
                                  "".join(f"0,1,{i*1000000+1}\n" for i in range(1, 21)))
        self.assertIn("p95 19.00 ms", result)
        self.assertIn("interval: unavailable", result)
        self.assertIn("deadline: unavailable", result)

    def test_unknown_deadlines_are_excluded(self):
        report = "Flags,IntendedVsync,FrameCompleted,FrameDeadline,FrameInterval\n"
        result = motion.summarize(report + f"0,10,50,{motion.UNKNOWN},0\n0,10,55,0,-1")
        self.assertIn("deadline: unavailable", result)
        self.assertIn("interval: unavailable", result)

    def test_unusable_rows(self):
        for report in ("", "Flags,Other\n0,12", "Flags,IntendedVsync,FrameCompleted\n"
                       "1,1,2\n0,broken,2\n0,9,7\n0,22\n0,9,9"):
            with self.assertRaises(ValueError):
                motion.summarize(report)

    @patch.object(motion, "adb")
    def test_default_never_resets(self, adb):
        adb.side_effect = [SAMPLE, 'DisplayInfo{"Built-in", displayId 0, mode 2, renderFrameRate 90.0, '
                           'supportedModes [{id=1, fps=60.0}, {id=2, width=1800, fps=120.0}]}']
        with redirect_stdout(StringIO()) as output:
            self.assertEqual(motion.main(["--serial", "device"]), 0)
        self.assertIn("query time: 90.0 Hz", output.getvalue())
        self.assertIn("refresh can vary): 120.0 Hz", output.getvalue())
        self.assertEqual(adb.call_args_list[0].args, ("device", "gfxinfo", motion.PACKAGE, "framestats"))
        self.assertEqual(adb.call_args_list[1].args, ("device", "display"))

    @patch.object(motion, "adb")
    def test_reset_only_when_requested(self, adb):
        with redirect_stdout(StringIO()):
            self.assertEqual(motion.main(["--reset"]), 0)
        adb.assert_called_once_with(None, "gfxinfo", motion.PACKAGE, "reset")

    @patch.object(motion, "adb")
    def test_optional_display_failure_and_missing_adb(self, adb):
        adb.side_effect = [SAMPLE, TimeoutExpired("adb", 15), FileNotFoundError()]
        with redirect_stdout(StringIO()) as output, redirect_stderr(StringIO()) as errors:
            self.assertEqual(motion.main([]), 0)
            self.assertEqual(motion.main([]), 1)
        self.assertIn("query time: unavailable", output.getvalue())
        self.assertIn("adb not found", errors.getvalue())
