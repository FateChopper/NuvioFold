# Nuvio Fold Alpha 6 · Build 178

[Signed ARM64 APK](https://github.com/FateChopper/NuvioFold/actions/runs/50855918518/artifacts/17461267364) · [SHA-256](https://github.com/FateChopper/NuvioFold/actions/runs/50855918518/artifacts/17461059346) · [Matching source](https://github.com/FateChopper/NuvioFold/actions/runs/50855918518/artifacts/17461267374) · Expires March 21, 2027 UTC

Sign in to GitHub for these temporary test downloads. Install the ARM64 APK over Alpha 5 or build 177. The package remains `com.nuviofold.mobile`. Android usually blocks downgrading to Alpha 5 in place.

## What's changed since build 177

- **Home** chooses a poster for the tall featured area and a backdrop for wide layouts. If the image fails, it tries the alternate artwork. Tap **More** to reach the long-press menu.
- **Shelves** reserve two lines for titles, keep covers aligned and give headings a larger tap target. A shaded placeholder fills gaps when artwork is missing.
- **Search** can show recent searches in two columns when space permits. Screen readers identify the query each remove button affects.
- **Playback** shows progress within the current chapter while scrubbing. If chapter bounds are unavailable, the bar follows the full video. The indicator also follows right-to-left reading order.
- **Motion** requests up to 120 Hz after two closely spaced frames and briefly requests a higher rate when changing displays. Battery Saver, system animation settings and display support take priority. Video keeps its own timing.

Design references included [Netflix mobile browsing](https://about.netflix.com/en/news/introducing-exciting-new-ways-to-find-and-enjoy-your-next-favorite-on-mobile) and [YouTube chapter seeking](https://support.google.com/youtube/answer/12825599?co=GENIE.Platform%3DAndroid&hl=en).

## Find a scene, then return

Half-fold the phone horizontally during playback and tap the lower pane. Choose **Moments → Save**. Tap a scene time to revisit it. **Return** takes you to the position before the last jump. **Replay** moves back five seconds and **Skip** moves forward thirty. The remaining time accounts for playback speed.

| Tabletop controls | One saved moment |
| --- | --- |
| ![Controls below the hinge during playback](alpha-6/controls.webp) | ![Open Moments panel with a saved scene and replay controls](alpha-6/moments.webp) |

These captures show a local test video on Android 15 with a simulated hinge. Tap **Edit → scene time** to remove a mark. Swipe the row horizontally on smaller screens. The arrow on the left restores the normal tools.

Up to four marks stay in time order. Positions less than a second apart count as one. Marks live only in the active tabletop controls and may disappear when the controls are recreated, including on layout or episode changes. Moments is hidden in active watch parties and when the duration is unknown.

## Make browsing quieter

Under **Profile → Appearance → Browsing**, the three new preferences are off by default.

- **Pause featured rotation** keeps the current Home banner in place until you swipe.
- **Roomier posters** reduces the number of covers per row in Search, Library and Catalog when there is more than one column.
- **Keep tab labels visible** keeps the floating dock at its expanded size when you scroll.

## Verification

- [Android 15](https://github.com/FateChopper/NuvioFold/actions/runs/50852098491) kept the UID and original install time during a 177 → 178 fixture upgrade. Guest navigation, the wide dock and thirteen Fold options passed on a fresh emulator after a launcher freeze.
- [Motion and episode checks](https://github.com/FateChopper/NuvioFold/actions/runs/50852098566) passed 63 tests. [Signed package verification](https://github.com/FateChopper/NuvioFold/actions/runs/50855918518) checked the signing certificate, update path, 50 artwork combinations, 2,003 timeline positions, 125 seek bounds, 1,476 poster layouts, 320 filter cases and 5,151 feed states.
- The 60 Hz emulator marked 35 of 37 frames as janky across Library, Home and Profile. This is a performance concern. It does not establish how a physical 120 Hz device performs. Repeat the same sequence on a warmed-up device using [the frame measurement tool](../tools/measure_motion.py) on both displays. Check the 8.33 ms frame budget and deadline misses separately for each transition.
- Physical hinge behavior, populated Home feeds and account sync remain unverified.
- [Local playback on Android 15](https://github.com/FateChopper/NuvioFold/actions/runs/50855794548) verified decoded frames, caption expansion, reading controls, scene editing and paused seeks. With the video running, the clock went from 1:52 to the saved scene at 1:24 and read 1:58 after Return. This test uses the emulator preview with a simulated hinge.
