# Nuvio Fold

Watch above the hinge and read subtitles below it. Nuvio Fold is an independent [Nuvio Mobile](https://github.com/NuvioMedia/NuvioMobile) fork for foldable Android phones.

**[Download APK](https://github.com/FateChopper/NuvioFold/releases/download/1.2.0-alpha.5/NuvioFold-1.2.0-alpha.5-arm64-v8a.apk)** · Alpha 5 · Android 7+ · ARM64

[Release notes](https://github.com/FateChopper/NuvioFold/releases/tag/1.2.0-alpha.5) · [SHA-256](https://github.com/FateChopper/NuvioFold/releases/download/1.2.0-alpha.5/NuvioFold-1.2.0-alpha.5-arm64-v8a.apk.sha256) · [Android source](https://github.com/FateChopper/NuvioFold/releases/download/1.2.0-alpha.5/NuvioFold-Mobile-source.zip)

## Installation and updates

Already on Alpha 3 or 4? Install Alpha 5 over it. Android will ask you to confirm the update.

Coming from Alpha 1, Alpha 2 or beta.9? Install **Nuvio Fold** once alongside your old app. Keep the old app until you’ve checked your library and local data.

Starting with Alpha 3, releases share the Android package `com.nuviofold.mobile` and signing identity. Android asks for confirmation before installing updates in place. The app’s **Beta** channel includes alpha, beta and stable releases. On the website this is called **Previews**. Choose **Stable** for final releases only.

## What’s new in Alpha 5

**Lightweight navigation** keeps the floating bar steady, labels visible and tab changes instant. A short line and a tinted background mark the active tab. Tap or slide between tabs as usual. Turn it on in **Profile → Appearance → Fold & motion**. The manual switch leaves player effects alone.

Glass remains the default. **Adaptive navigation effects** can switch to the simpler dock in battery saver or after sustained stuttering. The automatic switch waits for a pause in touch input when it detects slow frames.

[Alpha 5 test notes](docs/alpha-5.md)

## Tabletop playback

Choose **Placement → Below hinge** during playback. Adjust **Text size** and **Position**. Once controls fade, text subtitles use the lower pane. Tap to restore controls. Bitmap and native ASS subtitles stay on the video.

Physical foldable testing is still needed for playback, hinge detection and performance. Live account sign-in and sync remain unverified.

[Project page](https://fatechopper.github.io/NuvioFold/) · [Build guide](android/README.md) · [Development](DEVELOPMENT.md) · [GPL-3.0](LICENSE)
