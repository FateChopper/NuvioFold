# SPDX-License-Identifier: GPL-3.0-only
import json
from pathlib import Path
import unittest

import site_update

SITE = Path(__file__).resolve().parents[1] / "site"


class SiteUpdateTest(unittest.TestCase):
    def build(self, **changes):
        return {"app": "com.nuviofold.mobile.test8", "code": 206, "sha256": "a", **changes}

    def test_published_feed_matches_the_hosted_apk(self):
        feed = json.loads((SITE / "update.json").read_text(encoding="utf-8"))
        self.assertEqual(feed["schema"], site_update.SCHEMA)
        apk, = SITE.glob("*.apk")
        build, = feed["builds"]
        self.assertEqual(build, site_update.describe(apk, build["notes"]))
        self.assertTrue(build["notes"])

    def test_replaces_only_the_same_app(self):
        main = self.build(app="com.nuviofold.mobile", code=300)
        feed = site_update.update({"builds": [main, self.build()]}, self.build(code=207, sha256="b"))
        self.assertEqual([main, self.build(code=207, sha256="b")], feed["builds"])

    def test_a_new_file_needs_a_higher_code(self):
        for code in (205, 206):
            with self.assertRaises(ValueError):
                site_update.update({"builds": [self.build()]}, self.build(code=code, sha256="b"))
        site_update.update({"builds": [self.build()]}, self.build(notes="Reworded"))


if __name__ == "__main__":
    unittest.main()
