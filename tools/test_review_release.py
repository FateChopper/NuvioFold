# SPDX-License-Identifier: GPL-3.0-only
from hashlib import sha256
from zipfile import ZipFile
from pathlib import Path
import io
import json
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


def archive(paths):
    buffer = io.BytesIO()
    with ZipFile(buffer, "w") as z:
        for path in paths:
            z.writestr(path, b"fixture")
    return buffer.getvalue()


class Alpha2Tests(unittest.TestCase):
    def setUp(self):
        self.tag = "1.2.0-alpha.2"
        self.name = "NuvioFold-1.2.0-alpha.2-arm64-v8a.apk"
        base = f"{review.DOWNLOAD}/{self.tag}/"
        self.url = base + self.name
        apk = archive(["lib/arm64-v8a/client.so"])
        source = archive(["androidApp/build.gradle.kts", "com/nuvio/app/MainActivity.kt"])
        signer = sha256(b"fixture signer").hexdigest()
        binary = sha256(apk).hexdigest()
        pins = patch.multiple(review, ALPHA2_APK=binary, ALPHA2_SIGNER=signer,
                              ALPHA2_SOURCE=sha256(source).hexdigest())
        pins.start()
        self.addCleanup(pins.stop)
        self.files = {self.name: apk, review.SOURCE: source,
                      self.name + ".sha256": f"{binary}  {self.name}\n".encode()}
        self.data = dict(name="Nuvio Fold Alpha 2", tag_name=self.tag, draft=False, prerelease=True,
                         body=f"**[Download APK]({self.url})**",
                         assets=[dict(name=name, state="uploaded", size=len(value),
                                      digest="sha256:" + sha256(value).hexdigest(),
                                      browser_download_url=base + name)
                                 for name, value in self.files.items()])
        self.signer = "V2 Signer: certificate SHA-256 digest: " + signer
        self.manifest = ("package: name='com.nuviofold.alpha2' versionCode='169' "
                         "versionName='1.2.0-alpha.2'\nnative-code: 'arm64-v8a'\n"
                         "launchable-activity: name='Main'  label='Nuvio Fold Alpha 2' icon='icon'")

    def verify(self):
        name, url = review.inventory(self.data, self.tag)
        self.assertEqual((name, url), (self.name, self.url))

        def download(url, timeout):
            return io.BytesIO(self.files[url.rsplit("/", 1)[-1]])

        with patch.object(review, "urlopen", download), \
                patch.object(review, "run", side_effect=[self.signer, self.manifest]), \
                patch.object(review, "verify", side_effect=AssertionError("Production path")):
            review.check_mobile(self.data, self.tag, name, url)

    def test_valid_three_assets(self):
        self.verify()

    def test_placeholder_and_wrong_pins_fail_closed(self):
        for field, char in (("ALPHA2_APK", "a"), ("ALPHA2_SIGNER", "b"), ("ALPHA2_SOURCE", "c")):
            for value in (char * 64, sha256(b"wrong").hexdigest()):
                with self.subTest(field=field, value=value), patch.object(review, field, value):
                    with self.assertRaises(ValueError):
                        self.verify()

    def test_wrong_package_code_label_abi_and_debug_flag(self):
        original = self.manifest
        for old, new in (("alpha2", "lab"), ("169", "168"), ("1.2.0-alpha.2", "1.2.0-alpha.1"),
                         ("Nuvio Fold Alpha 2", "Nuvio Fold Lab"), ("arm64-v8a", "x86_64"),
                         ("native-code", "application-debuggable\nnative-code")):
            with self.subTest(old=old), self.assertRaises(ValueError):
                self.manifest = original.replace(old, new)
                self.verify()

    def test_button_text(self):
        link = f'<a href="{self.url}">Download APK · 87 MB ↓</a>'
        review.check_site(link, self.url)
        with self.assertRaisesRegex(ValueError, "Download APK"):
            review.check_site(link.replace("Download APK", "View demo"), self.url)

    def test_production_still_requires_production_verifier(self):
        with patch.object(review, "download"), patch.object(review, "verify",
                side_effect=ValueError("Production certificate")) as production:
            with self.assertRaisesRegex(ValueError, "Production certificate"):
                review.check_mobile(self.data, review.ALPHA3, self.name, self.url)
            production.assert_called_once()
            self.assertEqual(production.call_args.args[1:], ("1.2.0-alpha.3", 169))


class ReleaseHistoryTests(unittest.TestCase):
    def sample(self, tag, release_id, draft=False):
        base = f"{review.DOWNLOAD}/{tag}/"
        apk = f"NuvioFold-{tag}-arm64-v8a.apk"
        return dict(id=release_id, published_at=f"2026-12-20T00:00:{release_id:02d}Z",
                    tag_name=tag, draft=draft, prerelease="-" in tag,
                    body=f"**[Download APK]({base}{apk})**",
                    assets=[dict(name=name, state="uploaded", digest="sha256:" + "b"*64,
                                 size=123, browser_download_url=base+name)
                            for name in (apk, apk+".sha256", review.SOURCE)])

    def test_alpha3_has_known_baseline(self):
        with patch.object(review, "run") as runner:
            self.assertEqual(review.previous_code({}, "1.2.0-alpha.3"), 169)
            runner.assert_not_called()

    def test_previous_signed_release_including_prereleases(self):
        current = self.sample("1.2.0", 7)
        previous = self.sample("1.2.0-beta.2", 5)
        pages = [[self.sample("1.2.1", 8), current, self.sample("1.2.0-beta.3", 6, True)],
                 [previous, self.sample(review.ALPHA3, 3), self.sample(review.ALPHA2, 2)]]
        with patch.object(review, "run", return_value=json.dumps(pages)), \
                patch.object(review, "download") as download, \
                patch.object(review, "signed_version_code", return_value=174) as signed:
            self.assertEqual(review.previous_code(current, "1.2.0"), 174)
            self.assertEqual(download.call_args.args[0], previous["assets"][0])
            self.assertEqual(signed.call_args.args[1], previous["tag_name"])
            signed.side_effect = ValueError("Unexpected signing certificate")
            with self.assertRaisesRegex(ValueError, "certificate"):
                review.previous_code(current, "1.2.0")

    def test_missing_or_stale_history_cannot_reset_version_counter(self):
        data = self.sample("1.2.0", 7)
        with patch.object(review, "run", return_value=json.dumps([[self.sample(review.ALPHA2, 2)]])):
            with self.assertRaisesRegex(ValueError, "No prior permanent"):
                review.previous_code(data, data["tag_name"])


if __name__ == "__main__":
    unittest.main()
