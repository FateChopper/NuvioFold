# Nuvio Fold · Alpha 4

This Android candidate uses the existing Nuvio Fold app ID, `com.nuviofold.mobile`. Its version is `1.2.0-alpha.4` (171). Alpha 3 used code 170.

### Try it

In **Profile → Appearance**, turn on **Smooth browsing** and **Animate tab changes**. Slide between tabs over a poster or a line of text. On supported Android 13+ devices the lens magnifies the live backdrop and bends the image near its edge. The highlight follows your touch. Use **Solid navigation bar** for higher contrast.

With **Subtitles below the hinge** enabled, play a subtitled video in tabletop mode. The captions should sit above the controls when you tap, then move into the center of the lower panel once the controls fade. The player buttons refract a light gradient over that black panel. The effect never reads the video surface.

Try a long swipe on Home, then scroll a few rows as the banner would normally rotate. The carousel holds its position during vertical scrolls. Only the pages involved in a swipe need to move. The app also indexes Continue Watching in one pass. Catalog, Library and Discover use the same poster sizing rules. At 720 dp with regular text, try compact, default and large poster sizes for six, five and four columns respectively.

### What informed the changes

We screened 100 recently active Kotlin repository search results for Nuvio and reviewed selected changes in detail. This sample includes the upstream projects and forks. It doesn't rank them by speed. The Android build stays on [the same upstream source](https://github.com/NuvioMedia/NuvioMobile/tree/451f164b350b9d0151ae31ec078661b47876b1e6) as Alpha 3 so the changes can be tested in isolation.

| Reference | How it applies to Fold |
| --- | --- |
| [Nuvio Mobile Enhanced carousel](https://github.com/luqmanfadlli/NuvioMobile-Enhanced/blob/e8ad78851853757cc3e4b3f98f354d7327ad221e/composeApp/src/commonMain/kotlin/com/nuvio/app/features/home/components/HomeHeroSection.kt) and [upstream Home work](https://github.com/NuvioMedia/NuvioMobile/pull/2652) | Keep high-frequency position updates in the drawing layer. Pause rotation while the user scrolls. |
| [Nuvio Arc glass](https://github.com/ysosrs123/NuvioTV-Fork/commit/c0c9278c2f0a819c8f4ba78aa880b32b8028b9ce) and [playback timing](https://github.com/ysosrs123/NuvioTV-Fork/commit/b8ae530fc7153e29e70702bef41bc9a83a464bc8) | Constrain distortion to the dock and selected tab. Keep the playback surface independent of the animation refresh request. |
| [Plus IPTV Mobile list work](https://github.com/homelessbrian/NuvioPlusIPTV-Mobile/commit/10a5caef6b4bf8e2abef76386402fa18a3f4a5e0) | Avoid repeated sorting and copying during browsing. |
| [Enhanced profile fit](https://github.com/luqmanfadlli/NuvioMobile-Enhanced/commit/2126f9c5c154894bf7ff84290fec93bbe26760ce) and [dialog fit](https://github.com/luqmanfadlli/NuvioMobile-Enhanced/commit/a8213d6d9f4a146924981fe780e9ef2e74dc4f97) | Keep profile and PIN controls reachable in short windows, including with a keyboard open. |
| [Enhanced 2 fallback](https://github.com/rajaji20047/NuvioMobile-Enhanced-2/commit/c7a09f56a007a50bc92f87db5e3a6070a70c30af) | Preserve legibility when the GPU effect is unavailable. |

### Validation

- [49 automated tests](https://github.com/FateChopper/NuvioFold/actions/runs/50734566502) passed, along with refresh-controller and episode finder checks. These exercise software behavior and synthetic timing samples.
- [Android 15](https://github.com/FateChopper/NuvioFold/actions/runs/50732848512) verified guest onboarding, six Fold options, toggling subtitles, wide navigation and a version 170 → 171 update with a retained UID and installation timestamp. The update used a minimal x86 test package and temporary test identity. Android's launcher hung on the first attempt. The same build passed on a fresh emulator.
- The **60 Hz emulator had GPU emulation turned off**. Android reported 36 of 36 janky frames on the three wide tab switches and 250 ms p95. The test verified navigation, but the timing result is poor. We have no matched physical-device comparison with Alpha 3 yet.
- [Package verification](https://github.com/FateChopper/NuvioFold/actions/runs/50734957227) checked the ARM64 package ID, app label, signing certificate, version increase over the public Alpha 3 APK, updater selection and matching source archive. The APK is 91,231,713 bytes. Its SHA-256 is `3ea20cc7b0d845e581d49cf9d3cf6422975954325b6d31c3a5eae5054dda8692`.
- [The separate playback build](https://github.com/FateChopper/NuvioFold/actions/runs/50733086253) decoded a local test video on an Android 15 emulator with a simulated horizontal hinge. The dock shader compiled. The player lens drew on Android’s hardware canvas path. Pixel checks and inspection of the original 1280 × 1304 frames confirmed that captions moved from above the controls to the center of the lower pane, then returned when tapped. No demo video or special entry point ships in the signed app.

### Nuviofy 2.1.6 comparison

[Nuviofy’s December 19 release](https://github.com/jyan1992/nuviofy/releases/tag/v2.1.6) is an Android TV reference. Its [glass renderer](https://github.com/jyan1992/nuviofy/blob/v2.1.6/src/gfx.c#L1518) keeps the middle of the surface clear, with directional highlights and bending at the rim. Fold’s Android build uses a moving lens over the selected tab. The separate interactive preview includes a **Clear rim** experiment, which takes a single color sample without separating channels. This alternate treatment is outside the signed build.

The [Home lookahead](https://github.com/jyan1992/nuviofy/blob/v2.1.6/src/home.c#L9936) and [per-frame texture upload budget](https://github.com/jyan1992/nuviofy/blob/v2.1.6/src/tex_cache.c#L4825) are useful for fast flings. Fold uses [Compose lazy rows and Coil](https://github.com/NuvioMedia/NuvioMobile/blob/451f164b350b9d0151ae31ec078661b47876b1e6/composeApp/src/commonMain/kotlin/com/nuvio/app/core/ui/ShelfComponents.kt#L92) with existing memory and disk caching. A future comparison should measure a small, cancellable poster prefetch against the default lazy row with the same artwork, accounting for data use and duplicate downloads. The TV texture queue and expanding remote-focus cards are not part of this APK.

### What still needs a foldable

Android chooses the actual refresh rate. The app requests up to 120 Hz at the current resolution while the UI is moving, including long flings and automatic transitions. Playback controls request their own animation rate. The movie retains its own timing.

For a meaningful comparison, use the same phone, brightness, media and library on Alpha 3 and 4. Capture three Android FrameTimeline traces per build for the same Home fling, tab drags and controls transition. Compare missed deadlines and the 95th percentile frame time on both displays. A 120 Hz display allows about 8.33 ms per refresh. Also check battery saver, reduced motion, picture-in-picture, folding during playback, and a real profile upgrade. Emulator timings cannot establish sustained device frame rates.

To check a short interaction locally, open Nuvio Fold on a connected Android phone. Run `python3 tools/measure_motion.py --reset` to clear only the app’s graphics counters. Scroll or switch tabs for a few seconds and run `python3 tools/measure_motion.py`. The [measurement script](../tools/measure_motion.py) reads Android's rolling window of UI frames over ADB. It reports per-frame budget and deadline misses only where Android provides them. The display snapshot at the end can show an idle rate. No screenshots or account data are collected or uploaded.
