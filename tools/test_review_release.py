# SPDX-License-Identifier: GPL-3.0-only
from pathlib import Path
import io
import tempfile
import unittest
from unittest.mock import patch
import review_release as review


class ReviewTests(unittest.TestCase):
    def setUp(self):
        self.filename = f"NuvioFold-{review.LAB_VERSION}-arm64-v8a.apk"
        self.base = f"{review.DOWNLOAD}/alpha-1/"
        self.url = self.base + self.filename
        self.data = dict(name="Nuvio Fold · Alpha 1", tag_name="alpha-1",
                         draft=False, prerelease=True,
                         body=f"**[Download Android APK]({self.url})**",
                         assets=[dict(name=name, state='uploaded', size=42,
                                      digest="sha256:" + "b"*64, browser_download_url=self.base + name)
                                 for name in (self.filename, self.filename+".sha256", review.SOURCE)])

    def test_legacy_tag_maps_to_exactly_one_installer(self):
        self.assertEqual(review.inventory(self.data, "alpha-1"), (self.filename, self.url))
        self.data["assets"].append(dict(name="NuvioFold-Alpha-1.apk"))
        with self.assertRaises(ValueError):
            review.inventory(self.data, "alpha-1")

    def test_no_wrong_or_duplicate_downloads(self):
        link = f'<a href="{self.url}">Download</a>'
        review.check_site(link, self.url)
        for html in ("", link * 2, link.replace("alpha-1/", "beta-1/")):
            with self.assertRaises(ValueError):
                review.check_site(html, self.url)

    def test_reject_other_asset_hosts(self):
        self.data["assets"][0]["browser_download_url"] = "https://example.net/demo.apk"
        with self.assertRaises(ValueError):
            review.inventory(self.data, "alpha-1")

    def test_corrupt_file_fails(self):
        with tempfile.TemporaryDirectory() as folder, patch.object(review, "urlopen", return_value=io.BytesIO(b"x"*42)):
            with self.assertRaisesRegex(ValueError, "digest"):
                review.download(self.data["assets"][0], Path(folder)/"file")

    def test_long_notes_fail(self):
        self.data["body"] += "\n" + "word " * 141
        with self.assertRaisesRegex(ValueError, "technical detail"):
            review.check_copy(self.data, self.url)
