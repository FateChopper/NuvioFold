# Building Nuvio Fold

Every release starting with Alpha 3 uses `com.nuviofold.mobile`, the launcher name **Nuvio Fold** and the certificate in [fold-release.pem](fold-release.pem). Keep the private signing identity outside this repository.

Use the [Nuvio Mobile Android workflow](../.github/workflows/android-alpha.yml) as the reference. The Full distribution ships with Nuvio's account, catalog, add-on, library and player screens. The Fold integration is maintained as patches to a fixed Nuvio Mobile revision.

## Build locally

Use Linux, JDK 21, Git LFS, Python 3, OpenSSL, zip tools and the Android SDK. Install the Kotlin CLI to run the standalone motion and search checks. Set `ANDROID_HOME` and install the Android 37.1 platform and Android build tools. Work in a fresh checkout.

```sh
git clone https://github.com/FateChopper/NuvioFold.git
cd NuvioFold/android
git init -q mobile
git -C mobile remote add origin https://github.com/NuvioMedia/NuvioMobile.git
git -C mobile fetch --no-recurse-submodules --depth=1 origin 451f164b350b9d0151ae31ec078661b47876b1e6
git -C mobile checkout --detach FETCH_HEAD
git -C mobile lfs pull
bash build-nuvio.sh
```

The build needs a clean mobile checkout. It applies the patches, adds Jetpack WindowManager and connects the existing Nuvio player to the hinge position. It reads [the documented public client configuration](https://nuvio.tv/docs/server-api) from the project. Never commit a keystore, account credentials or local settings.

`collections.patch` is applied last. It adds the built-in collections (trending, the season, genres, moods, decades, studios, franchises) as a layer over a person's own: they are not saved, synced or exported until someone changes one. Their covers are drawn in code, with no logos or stills. The list is in `BuiltInCollectionCatalog.kt`. `BuiltInCollectionSource.kt` keeps them current: it asks TMDB or the installed addons what is trending when the app opens and every six hours, and changes seasons by date.

The script writes an aligned unsigned ARM64 package, the source archive and a patch to `output/`. The two files under `test/` use a disposable emulator-only key. A manifest fixture at the preceding version code lets Android verify replacement with the x86_64 client. Keep these test files off release pages.

For local development, use your own signing identity and an isolated emulator. Only the retained release key can sign official Nuvio Fold updates. See the [release procedure](../DEVELOPMENT.md#sign-and-publish) for offline signing and verification.

## Check tabletop playback

1. Start a video with a text track. Half-fold horizontally and choose **Subtitles → Below hinge** in the controls. Confirm the text appears above the controls.
2. Leave playback running. After the controls finish fading, text should center in the entire lower pane. Check that cues stay in sync and that gaps between cues leave the bottom black. A longer Android accessibility timeout should delay the fade.
3. Tap over the position of the hidden pause or seek button. The tap should restore controls and the compact strip without affecting playback. Try a second tap to use the button.
4. Repeat during a scrub, with a panel open, with locked controls and with a larger font. Check both playback engines. Unfold and enter picture-in-picture to verify captions return to the video. Native ASS and image subtitles should remain on the video throughout.

## Verification

The workflow checks the Android package, label, version, native libraries, client configuration and release feed. It installs the test fixture on Android 15, replaces it with the x86_64 build, compares install time and UID, and checks onboarding and guest navigation. The publication step verifies the final ARM64 signature separately. It requests the public authentication settings from Nuvio without providing an email or password. The server check tests reachability only. Test live account sync, playback, folding, unfolding and rotation on hardware before promoting an alpha to production. Verify the public APK against its SHA-256 file.


## Motion and navigation

From the repository root, run `bash tools/check_motion.sh` and `python3 android/feature_check.py` to check simulated refresh modes and episode queries. The [motion workflow](../.github/workflows/android-checks.yml) can also reuse the emulator APK from a completed Android run. Supply its numeric run ID to test the local guest profile on a disposable device. The APK stays unchanged.

For the research behind the changes and a list of physical-device checks, see [Developing Nuvio Fold](../DEVELOPMENT.md).
