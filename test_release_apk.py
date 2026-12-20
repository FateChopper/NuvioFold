# SPDX-License-Identifier: GPL-3.0-only
import io
import json
from pathlib import Path
import unittest
from unittest.mock import patch
import release_apk as app


class ReleaseTest(unittest.TestCase):
    def setUp(self):
        self.tag = "1.2.0-alpha.2"
        self.apk = Path(f"NuvioFold-{self.tag}-arm64-v8a.apk")
        self.digest = app.digest(io.BytesIO(b"apk"), 3)
        self.url = f"https://github.com/{app.REPO}/releases/download/{self.tag}/{self.apk.name}"
        self.asset = dict(name=self.apk.name, size=3, state="uploaded", digest=self.digest,
                          browser_download_url=self.url)
        self.data = dict(draft=True, tag_name=self.tag, prerelease=True, assets=[self.asset])

    def exercise(self, publish=True, data=None):
        calls = []
        def gh(*args):
            calls.append(args)
            if args[1] == "release":
                return "14"
            if "PATCH" in args:
                return json.dumps(dict(self.data, draft=False))
            return json.dumps(data or self.data)
        with patch("builtins.print"), patch.object(app, "verify", return_value=(3,self.digest)), patch.object(app, "run", gh), \
                patch.object(app, "urlopen", return_value=io.BytesIO(b"apk")) as download:
            try:
                app.release(self.apk, self.tag, 168, publish)
            except ValueError:
                self.assertFalse(any("PATCH" in cmd for cmd in calls))
                raise
            self.assertEqual(any("PATCH" in cmd for cmd in calls), publish)
            self.assertEqual(download.called, publish)

    def test_valid(self):
        self.exercise(False)
        self.exercise(True)

    def test_reject(self):
        for change in [dict(assets=[]),dict(assets=[dict(self.asset, name="source.zip")]),
                       dict(tag_name="1.2.0"),dict(prerelease=False),dict(draft=False),
                       dict(assets=[self.asset]*2),dict(assets=[dict(self.asset, digest="mismatch")]),
                       dict(assets=[dict(self.asset, state="new")]),dict(assets=[dict(self.asset, size=1)])]:
            with self.subTest(change=change), self.assertRaises(ValueError):
                self.exercise(data=dict(self.data, **change))

    def test_local(self):
        with self.assertRaises(ValueError):
            app.verify(Path("NuvioFold-latest.apk"), self.tag, 167)
        for n in (1,4):
            with self.assertRaises(ValueError):
                app.digest(io.BytesIO(b"abc"), n)


if __name__ == "__main__":
    unittest.main()
