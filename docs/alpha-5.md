# Nuvio Fold · Alpha 5

Build 176 updates Alpha 4 in place. The Android app name remains **Nuvio Fold** and its package remains `com.nuviofold.mobile`.

## Try lightweight navigation

1. Open **Profile → Appearance → Fold & motion** and enable **Lightweight navigation**.
2. Switch between Home, Library and Profile. The floating dock holds its labels in place. A short line marks the selected tab. The page switches immediately.
3. Drag across the dock, then turn the switch off to return to your usual effects. The manual switch leaves player effects and subtitle preferences alone.

Lightweight mode uses one icon row and draws the selection behind it. It skips the masked second row, backdrop capture, glass shader, spring loop and full-page slide. The dock keeps its last measured dimensions so turning animation on or off does not require a resize to restore drag geometry.

Adaptive navigation also uses the simplified dock during battery saver or when it detects sustained slow rendering. In the latter case it waits for touch to finish and for 1.4 seconds of inactivity. The slow-frame fallback resets after more than a minute in the background. The manual switch persists.

## Verification

- [Android build and installation](https://github.com/FateChopper/NuvioFold/actions/runs/50758097387) used a disposable version 175 fixture on Android 15. The upgrade retained the installation timestamp and UID. Guest onboarding, ten Fold options, wide navigation and the new switch passed.
- [Automated checks](https://github.com/FateChopper/NuvioFold/actions/runs/50758097392) covered motion, display requests, browsing and release policy.
- [Local playback](https://github.com/FateChopper/NuvioFold/actions/runs/50758391712) used a simulated horizontal hinge and a test video.
- [Signed Android candidate](https://github.com/FateChopper/NuvioFold/actions/runs/50760511598) checks the release identity, updater and browsing logic against the matching source.

## Tab timing

The [comparison run](https://github.com/FateChopper/NuvioFold/actions/runs/50759933725) used one 60 Hz Android 15 emulator with GPU acceleration off, a 1840 × 1600 window at 300 dpi, and separate empty guests. Each build ran one warm-up and three rounds of Library, Home and Profile switches.

| Build and mode | Median p50 | Median p95 | Frames marked late |
| --- | ---: | ---: | ---: |
| 175 · Alpha 4 defaults | 101 ms | 150 ms | 113 of 120 |
| 176 · Alpha 5 lightweight | 30 ms | 48 ms | 12 of 12 |

The simplified mode removes animation frames. Each round drew four frames, so the sample is small and the two modes do different work. Every remaining lightweight frame missed the emulator deadline. The fixed order, empty library and software rendering limit the comparison. These results cannot establish tap latency, real device performance or sustained 120 Hz. Retest with a populated library on physical hardware.
