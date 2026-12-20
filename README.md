# Nuvio Fold

An independent [Nuvio Mobile](https://github.com/NuvioMedia/NuvioMobile) fork for foldable phones. Watch above the hinge with playback controls below it.

## Alpha 3 in development

- **Tabletop reading.** Choose **Subtitles → Below hinge** in the player. When the controls finish fading, larger text centers in the full lower screen. Tap once anywhere below the hinge to bring the controls back.
- **Seek preview.** Drag the timeline to see the target time, distance from your starting point and time left in the chapter. Without chapter data, the preview shows progress as a percentage.
- **Adaptive navigation effects.** If browsing repeatedly misses frame deadlines, the navigation bar switches to a solid background after you finish interacting. Change this in **Appearance → Fold & motion**.

[Build and test Alpha 3](android/README.md) · [Research priorities](DEVELOPMENT.md#alpha-3-research-priorities) · [Android checks](https://github.com/FateChopper/NuvioFold/actions/workflows/android-alpha.yml?query=branch%3Aalpha-3)

## Current release

**[Download Android APK · Alpha 2 · 87 MB](https://github.com/FateChopper/NuvioFold/releases/download/1.2.0-alpha.2/NuvioFold-1.2.0-alpha.2-arm64-v8a.apk)**

Android 7+ · ARM64 · `1.2.0-alpha.2` · [Release notes](https://github.com/FateChopper/NuvioFold/releases/tag/1.2.0-alpha.2) · [SHA-256](https://github.com/FateChopper/NuvioFold/releases/download/1.2.0-alpha.2/NuvioFold-1.2.0-alpha.2-arm64-v8a.apk.sha256)

Open **Nuvio Fold Alpha 2** after installation. Keep your existing app and data. Alpha 2 installs separately with a one-time signing certificate and cannot receive in-place upgrades.

To try the app locally, tap **Continue Without Account**. If the profile list is empty, choose **Manage Profiles → Add Profile**, enter a name and tap **Create Profile**.

## Try Alpha 2

- **Subtitles below the hinge** puts text subtitles above the lower controls in tabletop mode. Enable it in **Appearance → Fold & motion**. Unfold to move them back onto the video. Image-based subtitles and native ASS stay on the video.
- **Smooth browsing** requests up to 120 Hz on supported screens. Tabs slide and fade into view. Playback, battery saver and idle time release the refresh request.
- **Fold & motion** in Appearance lets you move the navigation bar to the bottom on wide screens, disable blur or turn off tab animations.
- **Episode finder** searches across seasons. Tap the magnifier beside the season heading and try a title, a plot detail or `S2E7`. Filter unwatched episodes or reverse the results.
- **Buffered progress** shows how much video is ready ahead of your playhead in the legacy player.

We [tested guest setup, the Fold settings and wide-screen navigation](https://github.com/FateChopper/NuvioFold/actions/runs/50683099075) on an Android 15 emulator. Live sign-in, sync, playback, hinge detection and sustained frame rate still need testing on hardware.

[Project page](https://fatechopper.github.io/NuvioFold/) · [Android source](https://github.com/FateChopper/NuvioFold/releases/download/1.2.0-alpha.2/NuvioFold-Mobile-source.zip) · [Research and development](DEVELOPMENT.md) · [GPL-3.0](LICENSE)
