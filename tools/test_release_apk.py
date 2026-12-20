# SPDX-License-Identifier: GPL-3.0-only
from copy import deepcopy
from hashlib import sha256
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile, BadZipFile

import release_apk as app


class ReleaseTest(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.tag = "1.2.0-alpha.3"
        self.apk = Path(work.name) / f"NuvioFold-{self.tag}-arm64-v8a.apk"
        self.source = self.apk.with_name("NuvioFold-Mobile-source.zip")
        with ZipFile(self.apk, "w") as archive:
            archive.writestr("lib/arm64-v8a/libplayer.so", b"android")
        with ZipFile(self.source, "w") as archive:
            archive.writestr("client/MainActivity.kt", b"source")
        self.url = f"https://github.com/{app.REPO}/releases/download/{self.tag}/{self.apk.name}"
        self.body = f"**[Download Android APK]({self.url})**\n\n[Checksum]({self.url}.sha256)"
        binary = self.apk.read_bytes()
        checksum = f"{sha256(binary).hexdigest()}  {self.apk.name}\n".encode()
        self.data = dict(draft=True, tag_name=self.tag, prerelease=True, body=self.body, assets=[
            self.asset(self.apk.name, binary),
            self.asset(self.apk.name + ".sha256", checksum),
            self.asset(self.source.name, self.source.read_bytes()),
        ])
        self.fields = {"application-id": "com.nuviofold.mobile", "version-code": "170",
                       "version-name": self.tag, "debuggable": "false", "label": "Nuvio Fold"}
        self.extra_activity = ""
        self.signer = f"Number of signers: 1\nV2 Signer: certificate SHA-256 digest: {app.CERT}"
        self.commands = []
        self.server = io.BytesIO(binary)
        self.published = dict(self.data, draft=False)
        runner = patch.object(app, "run", self.run_command)
        download = patch.object(app, "urlopen", return_value=self.server)
        quiet = patch("builtins.print")
        runner.start()
        self.download = download.start()
        quiet.start()
        for mocked in (runner, download, quiet):
            self.addCleanup(mocked.stop)

    def asset(self, name, contents):
        return dict(name=name, size=len(contents), state="uploaded",
                    digest="sha256:" + sha256(contents).hexdigest(),
                    browser_download_url=f"{app.DOWNLOAD}/{self.tag}/{name}")

    def run_command(self, *cmd):
        self.commands.append(cmd)
        if cmd[0] == "apksigner":
            return self.signer
        if cmd[0] == "aapt":
            self.assertEqual(cmd[1:3], ("dump", "badging"))
            f = self.fields
            return (f"package: name='{f['application-id']}' versionCode='{f['version-code']}' "
                    f"versionName='{f['version-name']}' platformBuildVersionName='17'\n"
                    f"launchable-activity: name='Main'  label='{f['label']}' icon='res/icon.xml'\n"
                    + self.extra_activity
                    + ("application-debuggable\n" if f["debuggable"] == "true" else ""))
        self.assertEqual(cmd[0], "gh")
        if cmd[1] == "release":
            return "14"
        self.assertEqual(cmd[1:3], ("api", f"repos/{app.REPO}/releases/14"))
        return json.dumps(self.published if "PATCH" in cmd else self.data)

    def reject_draft(self):
        with self.assertRaises((ValueError, BadZipFile)):
            app.release(self.apk, self.tag, 169, publish=True)
        self.assertFalse(any("PATCH" in cmd for cmd in self.commands))
        self.download.assert_not_called()

    def test_draft_by_default_and_explicit_publish(self):
        app.release(self.apk, self.tag, 169)
        self.assertFalse(any("PATCH" in cmd for cmd in self.commands))
        self.download.assert_not_called()
        app.release(self.apk, self.tag, 169, publish=True)
        self.assertEqual(sum("PATCH" in cmd for cmd in self.commands), 1)
        self.download.assert_called_once_with(self.url, timeout=60)

    def test_exactly_three_uploaded_assets(self):
        assets = self.data["assets"]
        for bad in ([], assets[:2], assets[1:], assets[::2], [assets[0]] * 3,
                    assets + [assets[0]], assets + [self.asset("demo.apk", b"demo")],
                    assets + [self.asset("preview.png", b"image")],
                    assets[:2] + [self.asset("source.zip", self.source.read_bytes())]):
            with self.subTest(names=[a["name"] for a in bad]):
                self.data["assets"] = bad
                self.reject_draft()

    def test_all_asset_hashes_sizes_and_states_must_match(self):
        original = deepcopy(self.data)
        for index in range(3):
            for prop, value in (("digest", "sha256:" + "0" * 64), ("size", 1), ("state", "new")):
                with self.subTest(index=index, prop=prop):
                    self.data = deepcopy(original)
                    self.data["assets"][index][prop] = value
                    self.reject_draft()

    def test_reject_noncanonical_checksum_even_if_remote_hash_is_consistent(self):
        for separator, end in ((" ", "\n"), ("  ", ""), ("  ", "\r\n")):
            with self.subTest(separator=separator, end=end):
                contents = sha256(self.apk.read_bytes()).hexdigest() + separator + self.apk.name + end
                self.data["assets"][1] = self.asset(self.apk.name + ".sha256", contents.encode())
                self.reject_draft()

    def test_missing_bad_or_different_local_source(self):
        self.source.unlink()
        self.reject_draft()
        self.source.write_bytes(b"bad zip")
        self.reject_draft()
        with ZipFile(self.source, "w") as archive:
            archive.writestr("client/MainActivity.kt", b"edited")
        self.reject_draft()

    def test_only_one_direct_apk_link_first(self):
        first = f"[Download APK]({self.url})"
        app.check_notes(first, self.url)
        app.check_notes("\r\n" + self.body, self.url)
        for body in ("", None, "Install me\n" + first, "    " + first,
                     first.replace("github.com", "example.org"), first.replace("arm64", "arm32"),
                     first + "?new", self.body + "\n" + first,
                     self.body + "\n[Old](https://example.org/demo.APK?download=1)",
                     self.body + "\nhttps://example.org/another.apk", "!" + first):
            with self.subTest(body=body):
                self.data["body"] = body
                self.reject_draft()

    def test_release_metadata(self):
        for change in (dict(tag_name="1.2.0"), dict(prerelease=False), dict(draft=False)):
            with self.subTest(change=change), patch.dict(self.data, change):
                self.reject_draft()

    def test_legacy_and_new_tool_output(self):
        app.check_signer(f"Signer #1 certificate SHA-256 digest: {app.CERT.upper()}")
        app.check_signer(self.signer + "\nV2 Signer: public key SHA-256 digest: " + "a" * 64)
        for signer in ("", self.signer.replace(app.CERT, "0" * 64), self.signer.replace(": 1", ": 2"),
                       self.signer + "\n" + self.signer.splitlines()[1],
                       f"Signer #2 certificate SHA-256 digest: {app.CERT}",
                       self.signer + "\nSigner #2 certificate SHA-256 digest: " + "0" * 64):
            with self.subTest(signer=signer), self.assertRaises(ValueError):
                app.check_signer(signer)

    def test_reject_lab_debug_old_or_incorrect_version(self):
        for field, value in (("application-id", "com.nuviofold.lab"), ("debuggable", "true"),
                             ("application-id", "com.nuviofold.alpha2"),
                             ("application-id", "com.nuviofold.app"),
                             ("application-id", "com.nuviofold.alpha3"),
                             ("label", "Nuvio Fold Alpha 3"), ("label", "Nuvio Fold Lab"),
                             ("version-code", "169"), ("version-name", "1.2.0")):
            with self.subTest(field=field), patch.dict(self.fields, {field: value}):
                self.reject_draft()

    def test_every_launcher_uses_permanent_label(self):
        self.extra_activity = "launchable-activity: name='Other' label='Nuvio Fold'\n"
        app.verify(self.apk, self.tag, 169)
        for text in ("label='Other'", "icon='missing-label'"):
            self.extra_activity = f"launchable-activity: name='Other' {text}\n"
            self.reject_draft()

    def test_permanent_code_floor_and_strict_increase(self):
        with patch.dict(self.fields, {"version-code": "169"}):
            with self.assertRaisesRegex(ValueError, "at least 170"):
                app.verify(self.apk, self.tag, 1)
        for previous in (170, 171):
            with self.assertRaisesRegex(ValueError, "increase"):
                app.verify(self.apk, self.tag, previous)
        with patch.dict(self.fields, {"version-code": "171"}):
            app.verify(self.apk, self.tag, 170)

    def test_release_identity_is_fixed(self):
        self.assertEqual(app.CERT, "65e979169e9a6d64379266b73f30324066d112dd3ad6a6800f36d8dfe61bcacb")
        self.assertEqual(app.PACKAGE, "com.nuviofold.mobile")
        self.assertEqual(app.LABEL, "Nuvio Fold")

    def test_local_name_abi_and_size(self):
        with self.assertRaises(ValueError):
            app.verify(Path("NuvioFold-latest.apk"), self.tag, 167)
        with ZipFile(self.apk, "w") as archive:
            archive.writestr("lib/x86_64/libplayer.so", b"emulator")
        with self.assertRaisesRegex(ValueError, "No ARM64"):
            app.verify(self.apk, self.tag, 168)
        for size in (1, 4):
            with self.assertRaises(ValueError):
                app.digest(io.BytesIO(b"abc"), size)

    def test_recheck_public_links_and_download(self):
        self.published = deepcopy(self.published)
        with patch.dict(self.published["assets"][0], browser_download_url="https://example.org"):
            with self.assertRaisesRegex(ValueError, "Unexpected public URL"):
                app.release(self.apk, self.tag, 168, publish=True)
            self.download.assert_not_called()
        self.server.write(b"X")
        self.server.seek(0)
        with self.assertRaisesRegex(ValueError, "Public download differs"):
            app.release(self.apk, self.tag, 168, publish=True)


if __name__ == "__main__":
    unittest.main()
