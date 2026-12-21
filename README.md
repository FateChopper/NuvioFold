# Nuvio Fold

Watch above the hinge and read subtitles below it. Nuvio Fold is an independent [Nuvio Mobile](https://github.com/NuvioMedia/NuvioMobile) fork for foldable Android phones.

**[Download APK](https://github.com/FateChopper/NuvioFold/releases/download/1.2.0-alpha.6/NuvioFold-1.2.0-alpha.6-arm64-v8a.apk)** · Alpha 6 · Android 7+ · ARM64

[Release notes](https://github.com/FateChopper/NuvioFold/releases/tag/1.2.0-alpha.6) · [SHA-256](https://github.com/FateChopper/NuvioFold/releases/download/1.2.0-alpha.6/NuvioFold-1.2.0-alpha.6-arm64-v8a.apk.sha256) · [Android source](https://github.com/FateChopper/NuvioFold/releases/download/1.2.0-alpha.6/NuvioFold-Mobile-source.zip)

## Installation and updates

Already on Alpha 3, 4 or 5? Install Alpha 6 over it. Android will ask you to confirm the update.

Coming from Alpha 1, Alpha 2 or beta.9? Install **Nuvio Fold** once alongside your old app. Keep the old app until you’ve checked your library and local data.

Starting with Alpha 3, releases share the Android package `com.nuviofold.mobile` and signing identity. Android asks for confirmation before installing updates in place. The app’s **Beta** channel includes alpha, beta and stable releases. On the website this is called **Previews**. Choose **Stable** for final releases only.

## What’s new in Alpha 6

In tabletop mode, tap **Moments → Save** to mark a scene. Tap its time to replay it, then **Return** to jump back. You can keep four marks during playback. Changing episodes or layouts can clear them.

Home adapts artwork to your screen. Search uses two columns when space allows. Under **Profile → Appearance → Browsing**, you can pause featured rotation, make posters roomier or keep tab labels visible.

**Performance** — The app requests up to 120 Hz on supported screens. A 60 Hz emulator missed 35 of 37 frames during wide tab switches. Sustained 120 fps on hardware remains unverified.

[Alpha 6 test notes](docs/alpha-6.md)

## Tabletop playback

Choose **Placement → Below hinge** during playback. Adjust **Text size** and **Position**. Once controls fade, text subtitles use the lower pane. Tap to restore controls. Bitmap and native ASS subtitles stay on the video.

Physical foldable testing is still needed for playback, hinge detection and performance. Live account sign-in and sync remain unverified.

[Project page](https://fatechopper.github.io/NuvioFold/) · [Build guide](android/README.md) · [Development](DEVELOPMENT.md) · [GPL-3.0](LICENSE)
