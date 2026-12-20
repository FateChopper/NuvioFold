# Nuvio Fold

## Alpha 1 · Nuvio Mobile for foldables

**[Download Nuvio Fold Lab for ARM64](https://github.com/FateChopper/NuvioFold/releases/download/alpha-1/NuvioFold-1.2.0-alpha.1-arm64-v8a.apk)** · [SHA-256](https://github.com/FateChopper/NuvioFold/releases/download/alpha-1/NuvioFold-1.2.0-alpha.1-arm64-v8a.apk.sha256) · [Android screenshot](https://github.com/FateChopper/NuvioFold/releases/download/alpha-1/NuvioFold-Android.png) · [Complete Android source](https://github.com/FateChopper/NuvioFold/releases/download/alpha-1/NuvioFold-Mobile-source.zip)

This independent build of [Nuvio Mobile](https://github.com/NuvioMedia/NuvioMobile/tree/451f164b350b9d0151ae31ec078661b47876b1e6) includes its home screen, accounts, add-ons, library and player. Nuvio's authentication service accepted the public client settings and reported that email sign-in is enabled. The test used no personal credentials. On supported devices, a horizontal half-open hinge activates the player's tabletop layout.

Open **Nuvio Fold Lab** after installing. The first screen says **Welcome Back** and offers **Sign In**, **Sign In with Link**, **Continue Without Account** and **Server options**. This ARM64 build runs on Android 7 or newer. Version `1.2.0-alpha.1` (168) uses the package `com.nuviofold.lab`. It installs separately from beta.9, the older demo and official Nuvio Mobile. Keep your existing app and data. Alpha 1 uses a one-time certificate, so future builds will require a separate installation.

The build verifies the APK signature, package, version, ARM64 libraries and Nuvio client settings. An [Android 15 emulator test](https://github.com/FateChopper/NuvioFold/actions/runs/50676783014) installed the x86_64 variant from the same source and verified the sign-in screen. Account sign-in, sync, playback and hinge detection on a physical foldable still need testing.

**Older files** — `NuvioFold-Alpha-1.apk` is the earlier local-video demo. GitHub's automatic tag archives contain the original web preview. Use the links above for Nuvio Mobile and its corresponding source.

[Project page](https://fatechopper.github.io/NuvioFold/) · [Releases](https://github.com/FateChopper/NuvioFold/releases) · [Report an issue](https://github.com/FateChopper/NuvioFold/issues)

## Build the Android app

The [Android workflow](.github/workflows/android-alpha.yml) fetches the pinned upstream revision, adds the Fold changes, builds both APKs and checks startup. The Alpha 1 release uses the signed ARM64 APK from [the original build](https://github.com/FateChopper/NuvioFold/actions/runs/50669154213). Ordinary builds do not overwrite public releases. See [the build guide](ANDROID-ALPHA.md) and [the exact changes](https://github.com/FateChopper/NuvioFold/releases/download/alpha-1/NuvioFold-changes.patch).

## Release checklist

Every new alpha, beta and stable release must include a signed, installable Android APK as a direct GitHub release asset. Keep the release in draft until the matching APK is ready. Source ZIPs and browser previews may accompany it. Use the Nuvio Mobile client for each release. Local-player demos are excluded. The following production checks apply to builds of the original app.

1. Test the exact build on Android. Check that it installs, opens and plays a video. For updates, test installation over the previous version.
2. Create a GitHub draft. Use the version name as the tag and mark alphas and betas as prereleases. Attach `NuvioFold-<tag>-arm64-v8a.apk` directly alongside the corresponding source.
3. With Python 3, GitHub CLI, `apksigner` and `apkanalyzer` on PATH, run the check below. Substitute the actual tag, path and last published version code.

```sh
python3 release_apk.py 1.2.0-alpha.2 NuvioFold-1.2.0-alpha.2-arm64-v8a.apk --previous-code 167
```

The check verifies the original production package, signer, version, ARM64 support and uploaded file digest. It leaves the release in draft by default. For an approved release, repeat with `--publish` to publish and verify the public download. Share the printed APK link. If the final download check fails, inspect the published release before retrying. The script cannot block manual publication through GitHub's web interface.

### Updates

The updater patch connects the Full variant to this repository. It uses the existing startup check, skips ignored releases, and stages newer matching packages on unmetered networks. Installation requires an explicit action and Android approval. The production guard requires the original package, release certificate and a higher version code. Lab builds only accept their own package and current signer. Alpha 1 has a one-time signing key, so there is no in-place upgrade path for this build. Debug builds do not auto-update. The lab cannot replace the original app.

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
