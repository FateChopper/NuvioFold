# Nuvio Fold

**[Try Alpha 1](https://fatechopper.github.io/NuvioFold/)** · [Releases](https://github.com/FateChopper/NuvioFold/releases) · [Report an issue](https://github.com/FateChopper/NuvioFold/issues)

An independent foldable player project based on [Nuvio Mobile](https://github.com/NuvioMedia/NuvioMobile).

## Alpha 1

Open a video on your device, then switch layouts while it plays. Open uses the full display. Tabletop moves playback controls below the video. Book puts them on the right. The player uses a single browser video element across all three layouts. Your video stays on your device. The page fetches public release metadata from GitHub.

This release includes the browser player and Android source patches. It has no APK, account sync or live sign-in. Keep any existing installation. The Android work starts from the public upstream base and does not restore all earlier Fold features.

## Release checklist

Every new alpha, beta and stable release must include a signed, installable Android APK as a direct GitHub release asset. Keep the release in draft until the matching APK is ready. Source ZIPs and browser previews may accompany it. Alpha 1 predates this rule.

1. Test the exact build on Android. Check that it installs, opens and plays a video. For updates, test installation over the previous version.
2. Create a GitHub draft. Use the version name as the tag and mark alphas and betas as prereleases. Attach `NuvioFold-<tag>-arm64-v8a.apk` directly alongside the corresponding source.
3. With Python 3, GitHub CLI, `apksigner` and `apkanalyzer` on PATH, run the check below. Substitute the actual tag, path and last published version code.

```sh
python3 release_apk.py 1.2.0-alpha.2 NuvioFold-1.2.0-alpha.2-arm64-v8a.apk --previous-code 167
```

The check verifies the original production package, signer, version, ARM64 support and uploaded file digest. It leaves the release in draft by default. For an approved release, repeat with `--publish` to publish and verify the public download. Share the printed APK link. If the final download check fails, inspect the published release before retrying. The script cannot block manual publication through GitHub's web interface.

## Android development

The patches target [NuvioMedia/NuvioMobile at 451f164](https://github.com/NuvioMedia/NuvioMobile/tree/451f164b350b9d0151ae31ec078661b47876b1e6). Use a clean checkout. The lab patch gives the debug app the separate ID `com.nuviofold.lab.debug`. Keep the lab build separate from production.

```sh
git clone https://github.com/FateChopper/NuvioFold.git
git clone https://github.com/NuvioMedia/NuvioMobile.git NuvioFoldLab
cd NuvioFoldLab
git switch --detach 451f164b350b9d0151ae31ec078661b47876b1e6
git apply --check ../NuvioFold/NuvioFold-lab.patch ../NuvioFold/NuvioFold-updater.patch
git apply ../NuvioFold/NuvioFold-lab.patch ../NuvioFold/NuvioFold-updater.patch
./gradlew :androidApp:assembleFullDebug -Pnuvio.android.distribution=full -Pnuvio.app.versionName=1.2.0-alpha.1
```

Use upstream Android build prerequisites and [client settings](https://github.com/NuvioMedia/self-host/blob/main/docs/client-configuration.md#mobile). Never commit local settings or signing keys. The patches apply to the listed upstream files. Android compilation, sign-in, installation and device playback still need testing.

### Updates

The updater patch connects the Full variant to this repository. It uses the existing startup check, skips ignored releases, and stages newer matching packages on unmetered networks. Installation requires an explicit action and Android approval. The production guard requires the original package, release certificate and a higher version code. Debug builds do not auto-update. The lab cannot replace the original app.

Stable uses tags like `1.2.0`. Beta also accepts prereleases like `1.2.0-beta.1`. Android releases need an uploaded `NuvioFold-<tag>-arm64-v8a.apk` with the matching tag and version name. Alpha builds stay out of both in-app update channels. Check selection rules with `node check.cjs`.

### Player components

`NuvioFold-player.patch` contains separate Android integration candidates for orientation, Media3 surface transfer, scrub previews and storyboard lookup. The patch adds components and tests only. It requires Java support in the Android target and wiring to the player lifecycle. For a standalone check, apply it in an empty directory with Git, then run the following using a JDK.

```sh
pkg=com/nuvio/app/features/player
mkdir -p classes
javac --release 8 -d classes composeApp/src/androidMain/java/$pkg/Fold*.java tools/jvm/$pkg/Fold*Test.java
for name in FoldRotationTest FoldVideoTargetsTest FoldSeekPreviewTest FoldStoryboardTest
do
  java -cp classes com.nuvio.app.features.player.$name
done
```

## License

The project and modifications to Nuvio Mobile are distributed under [GPL-3.0](LICENSE). This independent project is unaffiliated with Nuvio Media. Android changes in Alpha 1 were prepared on December 20, 2026.
