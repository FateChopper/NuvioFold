# Developing Nuvio Fold

## Build Alpha 2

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

In **Appearance → Fold & motion**, enable **Subtitles below the hinge**. Select a text track in the player. Both ExoPlayer and libmpv use the existing subtitle clock. The strip sits below the lower hinge edge and stays visible when controls dim. It reserves a stable height as cues change. The controls scroll on short displays.

With less than 190 dp below the hinge, outside tabletop mode or during picture-in-picture, the player uses the video overlay. Bitmap subtitles and native ASS rendering keep their original positioning. The app ships with the switch off.

## Testing on a foldable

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

### Publish a verified preview

The manual [Android alpha workflow](.github/workflows/publish-alpha.yml) accepts a successful main-branch Android run ID and the ARM64 installer and signer SHA-256 values printed by that build. It verifies both Android jobs and retrieves the original artifact. With the publish option off, it only checks the files. With the option on, the script checks the three draft attachments before making the prerelease public, then downloads and verifies the published installer. It refuses to replace an existing tag.

The preview script is scoped to Alpha 2. Update its expected version, label, package, code and notes for a future preview. Record verified digests in `tools/review_release.py`, update the public links, and run Release review after Pages has deployed. Keep the signed production path separate.

### Production package checks

The production verifier targets `com.nuviofold.app` and requires its original release certificate. Alpha 1 and Alpha 2 each use a separate one-time certificate. Keep beta.9 installed to preserve its local data. Neither alpha can receive in-place updates.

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
