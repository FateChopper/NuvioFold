# Developing Nuvio Fold

## One Android app

The [Android guide](android/README.md) covers the official **Nuvio Fold** package `com.nuviofold.mobile`. Alpha 3 starts at version `1.2.0-alpha.3`, code 170. Keep this identity for alphas, betas and stable releases. The old standalone previews have different app IDs and signing keys. Users must install Alpha 3 once and check their data before removing an older app.

The [motion checks](https://github.com/FateChopper/NuvioFold/actions/runs/50684303595) include the new navigation effect controller. On supported devices it counts missed frame deadlines while browsing. Two consecutive groups of 60 frames with at least 15 misses each qualify. It waits until fingers are up and input has stopped for 1.4 seconds before changing the bar. Battery saver can select the solid bar immediately. Playback keeps control of its own refresh rate.

## Alpha 3 research priorities

Reviewed on December 20, 2026. These are proposed experiments. The acceptance checks describe what a future build should demonstrate.

| Priority | Evidence and decision | Acceptance check |
| --- | --- | --- |
| 1. Subtitle sync and quick toggle | [Mobile #2969](https://github.com/NuvioMedia/NuvioMobile/pull/2969) merged after our base. Port the long press on the track button and the sync panel together. Keep the placement switch separate so turning text off preserves its location. | Restore the same track and delay on both engines. Exercise pause, episode change, unfolding and a tap during fade. No duplicate cues. |
| 2. Faster collection revisits | [Report #3015](https://github.com/NuvioMedia/NuvioMobile/issues/3015) came from iPad. Our [shared route cleanup](https://github.com/NuvioMedia/NuvioMobile/blob/451f164b350b9d0151ae31ec078661b47876b1e6/composeApp/src/commonMain/kotlin/com/nuvio/app/AppNavigationSupport.kt#L80) also clears [folder state](https://github.com/NuvioMedia/NuvioMobile/blob/451f164b350b9d0151ae31ec078661b47876b1e6/composeApp/src/commonMain/kotlin/com/nuvio/app/features/collection/FolderDetailRepository.kt#L237-L273). Try keeping just one recently opened folder in memory per active profile and invalidate it when sources change. | Count requests on open, back and immediate reopen. Reuse completed pages, retry failed tabs and restore scroll. Verify a profile switch cannot reveal the previous folder. |
| 3. Local subtitle import | [Request #3057](https://github.com/NuvioMedia/NuvioMobile/issues/3057) describes missing language tracks. Try Android’s [system document picker](https://developer.android.com/training/data-storage/shared/documents-files) and a bounded, session-only SRT or WebVTT import. | Open a user-selected file offline without broad storage permission. Verify timing, malformed files and cleanup on episode changes. |
| 4. Picture previews while seeking | [Reshaped on Android](https://github.com/DavidVamaiotu/NuvioMobile-Reshaped/blob/c191cdc093eb5433726855138e80d1a1c5595878/composeApp/src/androidMain/kotlin/com/nuvio/app/features/player/seekpreview/local/LocalPreviewTrack.kt#L41-L54) reuses keyframes already downloaded during playback. [Enhanced’s initial filmstrip](https://github.com/luqmanfadlli/NuvioMobile-Enhanced/commit/8ac51c4cebf55fdbe76cf0a2098260c5ece397ca) targets iOS. Start with one thumbnail during a drag on Android and keep Alpha 3’s text preview for missing frames. | No extra network requests or decoding during normal playback. Measure frame drops and peak memory with 4K video. Clear frames on source or profile change. |
| 5. Hide one episode | [Arc 1.2.0-arc.8](https://github.com/ysosrs123/NuvioTV-Fork/releases/tag/1.2.0-arc.8) distinguishes removing a single upcoming episode from hiding a series. Test a reversible, profile-specific action on mobile. | The next episode still appears and watch history stays intact. Verify Undo and episode numbering across seasons. |

Two further ideas from Arc deserve device tests. [Scheduled night audio](https://github.com/ysosrs123/NuvioTV-Fork/releases/tag/1.2.0-arc.6.1) could temporarily apply a per-profile level through [Mobile’s existing night mode](https://github.com/NuvioMedia/NuvioMobile/blob/451f164b350b9d0151ae31ec078661b47876b1e6/composeApp/src/commonMain/kotlin/com/nuvio/app/features/player/PlayerScreenRuntimeNightMode.kt). Check overnight schedules, manual overrides and switching profiles. [Arc’s player fixes](https://github.com/ysosrs123/NuvioTV-Fork/releases/tag/1.2.0-arc.8) also suggest more useful diagnostics when audio continues after a seek but video stalls. First distinguish buffering from a decoder stall on real phones before attempting automatic recovery.

## Alpha 3 verification

The [Android build and test](https://github.com/FateChopper/NuvioFold/actions/runs/50687437407) built ARM64 and x86_64 from the same Android sources. Android 15 replaced a lower-code fixture with the emulator client while retaining its UID and first install time. This tests replacement inside the new package with a test key. The separately signed ARM64 build is checked against the permanent certificate. The x86_64 app passed onboarding, guest profile creation, all six Fold setting checks, subtitle placement changes and wide navigation on Android 15. The public account endpoint responded. No credentials were submitted.

Standalone tests exercised subtitle routing, expansion and wake conditions, nine MPV codec cases and 1,012 pane heights. These are logic checks. Use the [tabletop playback checklist](android/README.md#check-tabletop-playback) to assess real video, the physical hinge and touch behavior. The 120 Hz checks simulate display modes. Actual frame pacing needs hardware measurements.

## Published Alpha 2

Follow the [Android build guide](android/README.md). The [build scripts](android/) apply Fold changes to [Nuvio Mobile at 451f164](https://github.com/NuvioMedia/NuvioMobile/tree/451f164b350b9d0151ae31ec078661b47876b1e6). Keep signing keys and account credentials private.

The [Android build and emulator run](https://github.com/FateChopper/NuvioFold/actions/runs/50682061517) produced an ARM64 installer for phones and an x86_64 installer for testing. They share the same source, version `1.2.0-alpha.2`, code `169` and package `com.nuviofold.alpha2`. The [Android source ZIP](https://github.com/FateChopper/NuvioFold/releases/download/1.2.0-alpha.2/NuvioFold-Mobile-source.zip) includes the applied changes. GitHub’s automatic archives contain the patch repository.

## Fork research

We compared [Nuvio Mobile forks by stars](https://github.com/NuvioMedia/NuvioMobile/forks?include=active%2Cinactive%2Cnetwork%2Carchived%2Cstarred&page=1&period=2y&sort_by=stargazer_counts) on December 20, 2026. Stars helped us find candidates. We chose changes for their fit on a folding phone, the work they add while scrolling, and whether they preserve the native player and existing account data. We excluded the desktop client from the Android comparison.

| Android project | Stars | What we took from the comparison |
| --- | ---: | --- |
| [luqmanfadlli / Enhanced](https://github.com/luqmanfadlli/NuvioMobile-Enhanced/tree/c3774c21185e222c2eec52aa79dd06f89f7d44f4) | 1,020 | Adapted the [episode navigator](https://github.com/luqmanfadlli/NuvioMobile-Enhanced/blob/c3774c21185e222c2eec52aa79dd06f89f7d44f4/composeApp/src/commonMain/kotlin/com/nuvio/app/features/details/components/DetailEpisodeNavigator.kt) idea into one search across seasons. Added buffered range to the legacy timeline using existing player data. |
| [yesnt10 / Enhanced](https://github.com/yesnt10/NuvioMobile-Enhanced) | 366 | Chose browsing responsiveness over adding more calendar and discovery screens. |
| [homelessbrian / Plus IPTV](https://github.com/homelessbrian/NuvioPlusIPTV-Mobile) | 126 | Reviewed [refresh behavior](https://github.com/homelessbrian/NuvioPlusIPTV-Mobile/commit/23df9aef8554355fe76d09b931be5c48a098e74c). Kept TV-specific logic separate from phone navigation. |
| [DavidVamaiotu / Reshaped](https://github.com/DavidVamaiotu/NuvioMobile-Reshaped) | 122 | Compared floating controls. Added a bottom position for wide screens and an opaque option that skips blur and glow. Subtitle alignment needs separate playback tests. |
| [AKRusso / Enhanced](https://github.com/AKRusso/NuvioMobile-Enhanced) | 111 | [Sharing metadata requests](https://github.com/AKRusso/NuvioMobile-Enhanced/commit/ac03c46a159e7e4bbbcd77ad4bdf6ea604b34107) is a future candidate. Confirm cancellation and profile boundaries first. |
| [Nuvio One M](https://github.com/zoga2o3-ops/Nuvio-One-M) | 100 | Kept refresh matching under player control. Adding a second playback pipeline would make fold transitions harder to verify. |

### Nuvio Arc on Android TV

[Arc 1.2.0-arc.8](https://github.com/ysosrs123/NuvioTV-Fork/releases/tag/1.2.0-arc.8) uses NuvioTV as its base. We reviewed it separately from the mobile ranking. When checked on December 20, 2026, the [repository](https://github.com/ysosrs123/NuvioTV-Fork) had over 500 stars. The [release assets](https://api.github.com/repos/ysosrs123/NuvioTV-Fork/releases/tags/1.2.0-arc.8) showed 819 ARM64 downloads and 3,518 ARMv7 downloads. Counts include repeat downloads. Two ideas stand out for Fold.

1. **Automatic blur fallback.** Arc’s [quality controller](https://github.com/ysosrs123/NuvioTV-Fork/blob/1.2.0-arc.8/app/src/main/java/com/nuvio/tv/ui/v2/quality/AutomaticQualityGovernor.kt) waits for repeated slow frames and a quiet moment to reduce visual effects. Alpha 2 provides a manual solid bar. A mobile adaptation should use actual frame deadlines and keep the selected tab and scroll position stable. Simply unfolding a high-resolution phone should never lower quality by itself.
2. **Seek previews near the playhead first.** Arc [prioritizes nearby thumbnails](https://github.com/ysosrs123/NuvioTV-Fork/blob/1.2.0-arc.8/app/src/main/java/com/nuvio/tv/core/player/thumbnail/SeekThumbnailEngine.kt), adds sparse coverage across the title, then fills gaps. For tabletop playback, reuse available server storyboards, limit memory and cancel stale work on episode changes. Alpha 2 shows buffered progress. It does not extract seek images.

[Scout](https://github.com/ysosrs123/NuvioTV-Fork#what-it-adds) also offers recommendations with a reason on each profile. This would need profile isolation and a clear history reset before adoption. The phone build retains the mobile account and playback code.

## What changes while browsing

- Android chooses the actual refresh rate. The app [requests a window preference](https://developer.android.com/reference/android/view/WindowManager.LayoutParams#preferredRefreshRate) for the highest available mode above 60 Hz and up to 120 Hz at the current resolution. It releases its preference after 1.4 seconds of inactivity, on lost focus, battery saver, playback or app backgrounding. It leaves an existing player preference alone.
- Tab changes move the incoming pane by 22 dp and fade it in over 220 ms. The animation uses the Compose frame clock. Only the selected pane is measured. Reversing the layout direction reverses the motion.
- Following [upstream’s selective state collection](https://github.com/NuvioMedia/NuvioMobile/pull/2652), Home observes just the active profile index, Continue Watching limit and rewatch data from three larger state streams. Unrelated changes to those streams no longer invalidate Home through those subscriptions.
- The finder builds its search index on opening, uses the loaded episode list and reuses tap and long-press actions. The buffer indicator paints the unplayed range from the existing player snapshot, including the locked legacy layout.

## Tabletop subtitles

Enable **Subtitles below the hinge** under **Appearance → Fold & motion**, or use the placement tile in the tabletop controls. Select a text track in the player. Both ExoPlayer and libmpv use the existing subtitle clock. The strip sits above the controls until their 700 ms fade completes. Then the lower pane shows centered text at up to 135% of the chosen size. The first tap wakes the controls and restores the strip. A missing cue leaves the pane black. The placement stays compact while scrubbing or with an open panel or locked controls.

Android’s [accessibility timeout](https://developer.android.com/reference/kotlin/androidx/compose/ui/platform/AccessibilityManager) can extend the default five seconds before dimming. Volume and brightness expose [adjustable progress](https://developer.android.com/reference/kotlin/androidx/compose/ui/semantics/package-summary) for assistive input.

With less than 190 dp below the hinge, outside tabletop mode or during picture-in-picture, the player uses the video overlay. Bitmap subtitles and native ASS rendering keep their original positioning. The app ships with the switch off.

## Alpha 2 baseline and hardware checks

The [automated motion and search checks](https://github.com/FateChopper/NuvioFold/actions/runs/50683099075) exercised 21 controller states, display selection, listener cleanup, repeated touch events and nine episode queries on the JVM. The caption checks cover ExoPlayer cue changes, nine MPV codec cases and 1,012 simulated lower-pane heights. The display tests substitute simulated Android APIs for hardware. Run `bash tools/check_motion.sh` and `python3 android/feature_check.py` with Kotlin and a JDK to repeat them.

The [Android 15 guest test](https://github.com/FateChopper/NuvioFold/actions/runs/50683099075) installed the x86_64 variant, opened onboarding, created a disposable local profile and found all five Fold settings and toggled the subtitle switch on and off at 720 × 1500. At 1840 × 1600, it verified the dock was in the lower half and navigated between Library, Home and Profile. The public authentication settings check sends no account credentials. Neither test measures hardware performance.

1. On a high-refresh phone, open **Appearance → Fold & motion**. Toggle Smooth browsing and swipe through Home. Compare with battery saver, idle and picture-in-picture. Measure actual frame intervals on the device before making a frame-rate claim.
2. Switch tabs rapidly, unfold and fold again. Check scroll position, the Profile menu, both bar positions and the solid background. Restart and verify preferences persist.
3. Try `S2E7`, `2x7`, a title and plot terms. Check the unwatched filter in two profiles. Verify tap and hold actions in both episode layouts.
4. With an SRT or WebVTT track, fold and unfold during an active cue, pause and seek. Check that the text appears once and time stays aligned. Repeat with large system text, a bitmap track and picture-in-picture.
5. With authorized media, check buffering before and after seeking, locking the controls, and crossing the hinge. Test sign-in and sync separately with a test account.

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

1. Verify installation and startup on Android. For experimental previews, disclose any missing device tests. Before promotion to production, verify playback and hinge behavior on hardware. For updates, install over the previous version and check that local data survives.
2. Use the version name as the Git tag for new releases. Mark alphas and betas as prereleases. Attach one `NuvioFold-<tag>-arm64-v8a.apk`, its SHA-256 checksum and the matching `NuvioFold-Mobile-source.zip`. Keep the ZIP beside the local APK for the production check.
3. Start the release notes with a direct Markdown APK link on its own line. Give installation requirements, the changes users will notice and known limitations. Use up to 72 characters for the title and 140 words for the notes.
4. Check the package, signing certificate, version, ABI and uploaded digest. After publication, download the public APK, verify the checksum again and check the links on the project page and in the README.

### Sign and publish

Keep an encrypted offline backup of the release keystore and protect its passphrase separately. Losing the key breaks Android update compatibility. Never put private key material, passwords or local settings in Git, build artifacts or issue reports. The repository contains only the public certificate and public APK signature.

1. Increment `CODE` and advance `VERSION` in [version.properties](android/version.properties). Update release notes, the README and the website. Keep the application ID, label, certificate and ABI unchanged.
2. Inspect the Android changes and run the [Android workflow](.github/workflows/android-alpha.yml). Require successful build, request and emulator jobs for one commit. Verify the source archive and unsigned APK hashes from the build match the request job. The Android SDK constructs the APK v2 signing payload.
3. On the offline signing machine, use a reviewed copy of [sign_request.py](tools/sign_request.py) with Python and the cryptography package. Pipe just the base64 value of `FOLD_SIGN_REQUEST` on standard input. Supply the path to the owner-only directory containing `fold-release.p12` and `keystore.pass` as the only argument. Check the repository, commit and run first. Never sign requests supplied by a third party.
4. Record the public signature in `tools/signed-build.json` with the run ID, commit, version, code, certificate SHA-256, unsigned APK SHA-256 and source ZIP SHA-256. Review the changes and merge to main. Any changed app inputs require a fresh build and signature.
5. Run [Publish verified Nuvio Fold update](.github/workflows/publish-alpha.yml) on main with that build ID. Publication is opt-in. Android apksig checks the public response, and apksigner validates the resulting APK. The workflow rejects a changed identity, mismatched source, reused version, lower version code or incorrect release assets.
6. After publication run [Release review](.github/workflows/release-review.yml) with the tag. Confirm the public installer, checksum, source and README agree. Keep all previous releases intact.

## Update channels

The app's Beta channel includes alpha, beta and stable updates. It is the default for prerelease installs. Stable receives final releases only. The Full app checks for newer versions and can stage an eligible download on unmetered networks. Android asks the user to confirm installation. The installer checks the package, release certificate and a strictly higher version code.

Builds made with the website updater look at the website first. `site/update.json` lists the hosted build with its app ID, version code, size and SHA-256, and each app only takes a build with its own app ID and signing key. The main app falls back to GitHub releases when the website has nothing for it. On Android 12 and later, once the user has allowed the app to install updates, a new version downloads on unmetered networks and installs while the app is out of use. Otherwise, or when Android refuses a silent install, the app shows a banner. **About → Update automatically** turns this off.

## Website

`index.html` and `site/` are served by GitHub Pages from main. The page offers the project's own newest build, whether or not it has been published as a GitHub release. The APK sits in `site/` and must stay under GitHub's 100 MB file limit. To swap it, add the new file under a new name, delete the old one, change the link, size, checksum and notes in `index.html`, and the name in `tools/check.cjs`. Then run `python3 tools/site_update.py site/<the APK> --notes "What's new"` and commit everything together. Run `node tools/check.cjs` after any change.

`site/chatgpt-handoff.txt` is the public project handoff behind the ChatGPT buttons. Update it when the project moves on, and never put keys, passwords or personal details in it.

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
