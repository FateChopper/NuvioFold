# SPDX-License-Identifier: GPL-3.0-only
from hashlib import sha256
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest import TestCase
from unittest.mock import patch
from zipfile import ZipFile
import publish_alpha as release


class PreviewTests(TestCase):
    def test_source_job(self):
        repo = {"full_name": release.REPO}
        build = dict(repository=repo, head_repository=repo, path=".github/workflows/android-alpha.yml",
                     event="push", head_branch="main", status="completed", conclusion="success", head_sha="3"*40)
        jobs = {"jobs": [{"name": name, "conclusion": "success"} for name in ("build", "verify", "request")]}
        with patch.dict("os.environ", BUILD_RUN="1234"):
            with patch.object(release, "api", side_effect=[build, jobs]):
                self.assertEqual(release.origin(), build["head_sha"])
            for diff in (dict(event="pull_request"), dict(head_branch="other"), dict(conclusion="failure"),
                         dict(head_repository={"full_name": "other/repo"}), dict(path="tool.yml")):
                with patch.object(release, "api", side_effect=[dict(build, **diff), jobs]), self.assertRaises(ValueError):
                    release.origin()
            jobs["jobs"].pop()
            with patch.object(release, "api", side_effect=[build, jobs]), self.assertRaises(ValueError):
                release.origin()

    def test_draft_inputs(self):
        with TemporaryDirectory() as temp:
            folder = Path(temp)
            with ZipFile(folder / release.APK, "w") as z:
                z.writestr("lib/arm64-v8a/library.so", b"test")
            with ZipFile(folder / release.SOURCE, "w") as z:
                for name in ("androidApp/build.gradle.kts", "MainActivity.kt", "FoldPosture.kt",
                             "AdaptiveRefresh.kt", "FoldOptions.kt", "FoldEpisodeFinder.kt", "TabletopSubtitles.kt"):
                    z.writestr("project/" + name, b"test")
            checksum = sha256((folder / release.APK).read_bytes()).hexdigest()
            sidecar = folder / (release.APK + ".sha256")
            sidecar.write_text(f"{checksum}  {release.APK}\n")
            validated = ((folder / release.APK).stat().st_size, 'sha256:' + checksum)
            with patch.object(release, 'verify', return_value=validated) as check, patch.object(
                    release, 'run', return_value=f"package: versionCode='{release.CODE}'"):
                self.assertEqual(set(release.inspect(folder, 169)), {release.APK, release.SOURCE, sidecar.name})
                check.assert_called_once_with(folder / release.APK, release.TAG, 169)
                with ZipFile(folder / release.SOURCE, "a") as z:
                    z.writestr("project/local.properties", b"test")
                with self.assertRaisesRegex(ValueError, "local files"):
                    release.inspect(folder, 169)
                sidecar.write_bytes(b"bad")
                with self.assertRaisesRegex(ValueError, "Checksum"):
                    release.inspect(folder, 169)

    def test_version_progression(self):
        tags = ["1.2.0-alpha.2", "1.2.0-alpha.9", "1.2.0-alpha.10", "1.2.0-beta.1", "1.2.0", "1.2.1-alpha.1"]
        self.assertEqual(tags, sorted(reversed(tags), key=release.version_key))
        for latest in (release.TAG, '3.0.0'):
            with patch.object(release, 'run', return_value='[[{"draft": false,"tag_name":"'+latest+'"}]]'):
                with self.assertRaisesRegex(ValueError, 'advance'):
                    release.prior()

    def test_reject_existing_tag(self):
        with patch.object(release, "run", return_value="some tag") as execute, self.assertRaisesRegex(ValueError, "exists"):
            release.publish("4"*40, Path("."), {})
        execute.assert_called_once()

    def test_accept_only_identical_build_inputs(self):
        head = "7"*40
        def tree(sha):
            return {"truncated": False, "tree": [
                dict(path="android/build-nuvio.sh", mode="100644", type="blob", sha=sha)]}
        tip = {"object": {"sha": head}}
        with patch.dict("os.environ", GITHUB_SHA=head):
            with patch.object(release, "api", side_effect=[tip, tree("a"), tree("a")]):
                self.assertEqual(release.release_commit("1"*40), head)
            with patch.object(release, "api", side_effect=[tip, tree("a"), tree("b")]), self.assertRaisesRegex(ValueError, "source changed"):
                release.release_commit("1"*40)
