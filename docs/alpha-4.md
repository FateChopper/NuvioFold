# Nuvio Fold · Alpha 4

Build 175 keeps the name **Nuvio Fold** and app ID `com.nuviofold.mobile`. Install [Alpha 4](https://github.com/FateChopper/NuvioFold/releases/tag/1.2.0-alpha.4) over Alpha 3. If you installed an earlier Alpha 4 candidate, download the APK manually because the version name is unchanged.

### Try it on a foldable

1. **Read below the hinge.** Start a video with text subtitles and half-fold the phone horizontally. In the lower panel choose **Placement → Below hinge**. Choose **Text size → Large** for text up to one third larger or **Position → Lower** to move it closer to the bottom. You can combine them. The controls stay clear of the subtitle strip while visible. Once they fade, the text moves into the lower pane. Long cues shift up or shrink to fit. A tap brings back the controls. These choices persist on the device. Bitmap subtitles and native ASS remain on the video.
2. **Compare the glass.** Open **Profile → Appearance → Glass & contrast**. On Android 13 and later, with glass and glow available, **Clear rim** bends the image at the edge of the floating dock. Turn it off for the moving magnifying lens. **Solid navigation bar** overrides both. The controls on the black lower screen reflect a gradient without copying video frames.
3. **Resume an episode.** Compare Card, Wide and Poster in Continue Watching. The progress bar and time remaining now use the same playback point. When the duration is unknown, the row can show a percentage. A next-up episode has no invented playback progress.
4. **Scroll Home.** The banner waits while you scroll. Newly composed posters skip their fade during a fling. Existing requests and fallback artwork keep their cache keys. At 720 dp with regular text, compact, default and large posters give six, five and four columns respectively.

### What changed after build 171

Build 172 added Clear rim, removed the full-screen fade from tab switches and reused shader settings across animation frames. Adaptive effects can now switch to a solid surface after eight consecutive frames that take at least three times their rendering budget. The switch waits until the user finishes interacting. **Smooth browsing** still requests up to 120 Hz on compatible displays. Video timing stays independent.

Build 173 adds reading controls to both the player and Appearance and updates the three Continue Watching layouts.

Build 174 gives play and pause a central high-contrast button. The title and time strip use the black background directly. The time toggle has a 48 dp minimum target. Action labels scale with the system font. Choose **Placement** to move captions and **Subtitles** to pick a track. A vertical swipe reaches controls even in a shallow pane with below-hinge text turned off.

Appearance groups the nine switches under **Fold & motion**, **Tabletop subtitles** and **Glass & contrast**. Turning off tab animation also stops the dock label and glow transitions. The new slide travels 12 dp over 180 ms. Continue Watching uses a darker progress panel and a 12 sp minimum for the time left and episode badge on posters.

### Build 175

Poster titles can wrap to a second line. Poster overlays keep white labels on a darker gradient in both themes. Recent searches use rounded surfaces and allow two lines. View All, the catalog back button, library filters and Manage Profiles have 48 dp targets. Library filters report selection to accessibility services.

Search and Catalog observe the pagination threshold as a Boolean, so scroll changes inside the same region no longer emit a layout object downstream. Series views cache season order and avoid a temporary list when locating an episode. Unfiltered cloud libraries reuse the loaded collection.

- [Android 15 and build checks](https://github.com/FateChopper/NuvioFold/actions/runs/50754292740) and [63 automated checks](https://github.com/FateChopper/NuvioFold/actions/runs/50754292754).
- [Signed candidate checks](https://github.com/FateChopper/NuvioFold/actions/runs/50755810910) include Kotlin extracted from the matching source archive. They exercise 320 library combinations with 2,000 synthetic items and 5,151 layout states for Search and Catalog. These checks verify behavior. They do not measure physical frame rates or live account sync.

### Build 174 verification

- [63 automated checks](https://github.com/FateChopper/NuvioFold/actions/runs/50751317109) passed. The [Android 15 run](https://github.com/FateChopper/NuvioFold/actions/runs/50751317174) verified the upgrade from a disposable code 173 fixture, onboarding, the nine Fold options and wide navigation.
- [Local playback](https://github.com/FateChopper/NuvioFold/actions/runs/50751317080) verified video frame changes, wake and dim, placement, text size, dock shader compilation and a draw of the player lens. The play glyph and center disc have a calculated contrast of 17.4 to 1.
- The [Android layout test](https://github.com/FateChopper/NuvioFold/actions/runs/50753066976) measured clickable seek and pause targets with animations disabled. At 375 × 812 dp with the system font setting at 200%, seek measured 49 × 64 dp and pause 57 × 74 dp. At 840 × 450 dp in dark mode, seek measured 96 × 53 dp and pause 116 × 59 dp. Both layouts kept 8 dp gaps.
- [Verified ARM64 candidate](https://github.com/FateChopper/NuvioFold/actions/runs/50753126927) with the existing release certificate. The [cloud guide](cloud.md) includes the APK, checksum and source.

### Build 173 verification

- [Automated tests](https://github.com/FateChopper/NuvioFold/actions/runs/50742170133) passed all 63 cases. Additional checks exercised the refresh controller, effect lifecycle, signing fixture and episode filters.
- The [Android 15 run](https://github.com/FateChopper/NuvioFold/actions/runs/50742170190) preserved the package UID and first install time when upgrading a temporary code 172 fixture to the code 173 emulator build. Guest navigation, phone and wide settings, and the Clear rim switch passed. The server reported email sign-in enabled. No account credentials were used.
- The [playback test](https://github.com/FateChopper/NuvioFold/actions/runs/50742170046) decoded a local movie on a simulated horizontal hinge. The title and controls reappeared and faded twice. Selecting both reading options moved the text lower and increased the measured caption height from 30 to 40 pixels. The live dock shader compiled and the player lens drew on a hardware canvas.
- [Signed candidate verification](https://github.com/FateChopper/NuvioFold/actions/runs/50746156163) checked the ARM64 APK, original release certificate, version code, mobile source and checksum. The [cloud handoff](cloud.md) lists the archive and remaining device checks.

### Tab timing

The [build 174 and 175 comparison](https://github.com/FateChopper/NuvioFold/actions/runs/50755893650) ran on a single 60 Hz Android 15 emulator with hardware graphics disabled. Each build had one warm-up followed by three rounds of Library, Home and Profile switches. The median of the three p50 values was 150 ms for each build. The median p95 was 200 ms for both. Android flagged 101 of 106 frames on build 174 and 101 of 104 on build 175. This test shows heavy jank on the emulator and no measured improvement in tab timing. It used empty guest accounts in a fixed order. It cannot establish frame pacing on a physical foldable.

#### Earlier tab comparison

The [comparison run](https://github.com/FateChopper/NuvioFold/actions/runs/50741671476) used one 60 Hz Android 15 emulator with GPU emulation off, 1840 × 1600 pixels at 300 dpi. Each empty guest profile went through one warm-up followed by three identical Library → Home → Profile sequences. The table shows Android’s janky frame count and the median of the three percentile readings.

| Build | Janky frames | Median frame time | 95th percentile |
| --- | --- | --- | --- |
| 171 | 115 / 118 (97.5%) | 113 ms | 150 ms |
| 172 | 105 / 117 (89.7%) | 101 ms | 150 ms |

The median improved by 12 ms in this run. Both builds missed most frame deadlines. The order was fixed, host scheduling may vary, and the guests had no poster library. This comparison covers navigation on the emulator. It does not measure builds 173 through 175 or establish 120 fps on a phone.

### What informed the changes

We screened 100 recently active Kotlin repository search results for Nuvio and reviewed selected changes in detail. This sample includes the upstream projects and forks. It doesn't rank them by speed. The Android build stays on [the same upstream source](https://github.com/NuvioMedia/NuvioMobile/tree/451f164b350b9d0151ae31ec078661b47876b1e6) as Alpha 3 so the changes can be tested in isolation.

| Reference | How it applies to Fold |
| --- | --- |
| [Nuvio Mobile Enhanced carousel](https://github.com/luqmanfadlli/NuvioMobile-Enhanced/blob/e8ad78851853757cc3e4b3f98f354d7327ad221e/composeApp/src/commonMain/kotlin/com/nuvio/app/features/home/components/HomeHeroSection.kt) and [upstream Home work](https://github.com/NuvioMedia/NuvioMobile/pull/2652) | Keep high-frequency position updates in the drawing layer. Pause rotation while the user scrolls. |
| [Nuvio Arc glass](https://github.com/ysosrs123/NuvioTV-Fork/commit/c0c9278c2f0a819c8f4ba78aa880b32b8028b9ce) and [playback timing](https://github.com/ysosrs123/NuvioTV-Fork/commit/b8ae530fc7153e29e70702bef41bc9a83a464bc8) | Constrain distortion to the dock and selected tab. Keep the playback surface independent of the animation refresh request. |
| [Plus IPTV Mobile list work](https://github.com/homelessbrian/NuvioPlusIPTV-Mobile/commit/10a5caef6b4bf8e2abef76386402fa18a3f4a5e0) | Avoid repeated sorting and copying during browsing. |
| [Enhanced profile fit](https://github.com/luqmanfadlli/NuvioMobile-Enhanced/commit/2126f9c5c154894bf7ff84290fec93bbe26760ce) and [dialog fit](https://github.com/luqmanfadlli/NuvioMobile-Enhanced/commit/a8213d6d9f4a146924981fe780e9ef2e74dc4f97) | Keep profile and PIN controls reachable in short windows, including with a keyboard open. |
| [Enhanced 2 fallback](https://github.com/rajaji20047/NuvioMobile-Enhanced-2/commit/c7a09f56a007a50bc92f87db5e3a6070a70c30af) | Preserve legibility when the GPU effect is unavailable. |

### Nuviofy 2.1.6

[Nuviofy’s December 19 release](https://github.com/jyan1992/nuviofy/releases/tag/v2.1.6) informed the edge treatment and episode details. Its [TV renderer](https://github.com/jyan1992/nuviofy/blob/v2.1.6/src/gfx.c#L1518) uses a blurred backdrop with directional highlights. Fold’s Clear rim draws from the live Android backdrop in one unsplit color sample, refracting only the outer 7.5 dp.

We also reviewed [Home lookahead](https://github.com/jyan1992/nuviofy/blob/v2.1.6/src/home.c#L9936) and [per-frame texture upload limits](https://github.com/jyan1992/nuviofy/blob/v2.1.6/src/tex_cache.c#L4825). Fold keeps [Compose lazy rows and Coil](https://github.com/NuvioMedia/NuvioMobile/blob/451f164b350b9d0151ae31ec078661b47876b1e6/composeApp/src/commonMain/kotlin/com/nuvio/app/core/ui/ShelfComponents.kt#L92). Keeping one request path avoids duplicated downloads, while caching each profile’s preview lists reduces repeated copying.

### What still needs a foldable

Android chooses the actual refresh rate. The app requests up to 120 Hz at the current resolution while the UI is moving, including long flings and automatic transitions. Playback controls request their own animation rate. The movie retains its own timing.

For a meaningful comparison, use the same phone, brightness, media and library on Alpha 3 and 4. Capture three Android FrameTimeline traces per build for the same Home fling, tab drags and controls transition. Compare missed deadlines and the 95th percentile frame time on both displays. A 120 Hz display allows about 8.33 ms per refresh. Also check battery saver, reduced motion, picture-in-picture, folding during playback, and a real profile upgrade. Emulator timings cannot establish sustained device frame rates.

To check a short interaction locally, open Nuvio Fold on a connected Android phone. Run `python3 tools/measure_motion.py --reset` to clear only the app’s graphics counters. Scroll or switch tabs for a few seconds and run `python3 tools/measure_motion.py`. The [measurement script](../tools/measure_motion.py) reads Android's rolling window of UI frames over ADB. It reports per-frame budget and deadline misses only where Android provides them. The display snapshot at the end can show an idle rate. No screenshots or account data are collected or uploaded.
