# Developing Nuvio Fold

## Build Alpha 1

Start with the [Android build guide](android/README.md) and the [matching build scripts](android/). The scripts apply Fold changes to [Nuvio Mobile at 451f164](https://github.com/NuvioMedia/NuvioMobile/tree/451f164b350b9d0151ae31ec078661b47876b1e6). Use a clean checkout and keep signing keys and account credentials private.

For the code compiled into Alpha 1, use [NuvioFold-Mobile-source.zip](https://github.com/FateChopper/NuvioFold/releases/download/alpha-1/NuvioFold-Mobile-source.zip). GitHub’s automatic tag archives contain the original web preview.

The [Android build](https://github.com/FateChopper/NuvioFold/actions/runs/50669154213) produced an ARM64 APK for phones and an x86_64 APK for the emulator. Both use `com.nuviofold.lab`, version `1.2.0-alpha.1`, code `168`. The [verification run](https://github.com/FateChopper/NuvioFold/actions/runs/50676783014) opened the sign-in screen on Android 15 and matched the public ARM64 download to its checksum. Nuvio’s public authentication endpoint responded without account credentials. Live sign-in, sync, playback and hinge behavior still need device testing.

## Publishing team

Three automated roles share the [Release review workflow](https://github.com/FateChopper/NuvioFold/actions/workflows/release-review.yml). The workflow runs on GitHub publication and edits, and can also review a public tag on demand. It has read-only access. On a pull request that changes the public page or release tools, the editor runs the local tests.

| Role | Responsibility |
| --- | --- |
| Release editor | Check the title, a single APK link on the first line, concise notes, the README and the download page. |
| Android package verification | Download all three files and verify the APK, certificate, package, native libraries, source layout and checksums. |
| Publishing lead | After both checks pass, confirm the live site points to the same APK as the README and release. |

The [Alpha 1 notes](docs/alpha-1/README.md) include the [sign-in screenshot](docs/alpha-1/welcome.png) and [source changes](docs/alpha-1/changes.patch). Store supporting files in the docs so the release has just three uploads.

## Prepare a release

Every alpha, beta and stable release needs a signed, installable APK built from the Nuvio Mobile client. Keep the release in draft until the matching APK passes verification.

1. Test installation, startup and playback on the target Android device. For updates, install over the previous version and check that local data survives.
2. Use the version name as the Git tag for new releases. Mark alphas and betas as prereleases. Attach one `NuvioFold-<tag>-arm64-v8a.apk`, its SHA-256 checksum and the matching `NuvioFold-Mobile-source.zip`. Keep the ZIP beside the local APK for the production check.
3. Start the release notes with a direct Markdown APK link on its own line. Give installation requirements, the changes users will notice and known limitations. Use up to 72 characters for the title and 140 words for the notes.
4. Check the package, signing certificate, version, ABI and uploaded digest. After publication, download the public APK, verify the checksum again and check the links on the project page and in the README.

### Production package checks

The production verifier targets `com.nuviofold.app` and requires its original release certificate. Alpha 1 uses a separate, one-time Lab identity. It cannot replace beta.9 or accept a future in-place update.

Use Python 3 with GitHub CLI, `apksigner` and `apkanalyzer` on your path. Substitute the actual tag, APK path and previous production version code in this example.

```sh
sha256sum NuvioFold-1.2.0-beta.1-arm64-v8a.apk > NuvioFold-1.2.0-beta.1-arm64-v8a.apk.sha256
python3 tools/release_apk.py 1.2.0-beta.1 NuvioFold-1.2.0-beta.1-arm64-v8a.apk --previous-code 167
```

The script leaves the release in draft by default. For an approved production release, repeat with `--publish` to publish and verify the public download. If that last check fails, inspect the published release before retrying. Manual GitHub publication bypasses the script.

## Update channels

Stable accepts tags such as `1.2.0`. Beta also accepts tags such as `1.2.0-beta.1`. Neither channel offers alphas. The Full app checks at startup, skips ignored releases and can stage eligible downloads on unmetered networks. Installation requires user approval. Debug builds do not auto-update. Run `node tools/check.cjs` to test release selection.

## Experimental player components

[`NuvioFold-player.patch`](android/experimental/NuvioFold-player.patch) contains separate work on orientation, Media3 surface transfers, seek previews and storyboards. These components still need integration with the player lifecycle. To run their standalone tests, apply the patch with Git in an empty directory and use a JDK.

```sh
pkg=com/nuvio/app/features/player
mkdir -p classes
javac --release 8 -d classes composeApp/src/androidMain/java/$pkg/Fold*.java tools/jvm/$pkg/Fold*Test.java
for name in FoldRotationTest FoldVideoTargetsTest FoldSeekPreviewTest FoldStoryboardTest
do
  java -cp classes com.nuvio.app.features.player.$name
done
```

This independent project is unaffiliated with Nuvio Media. The modifications to Nuvio Mobile are distributed under [GPL-3.0](LICENSE).
