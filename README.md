# Nuvio Fold

Watch above the hinge and read subtitles below it. Nuvio Fold is an independent [Nuvio Mobile](https://github.com/NuvioMedia/NuvioMobile) fork for foldable Android phones.

**[Download APK](https://github.com/FateChopper/NuvioFold/releases/download/1.2.0-alpha.4/NuvioFold-1.2.0-alpha.4-arm64-v8a.apk)** · Alpha 4 · Android 7+ · ARM64

[Release notes](https://github.com/FateChopper/NuvioFold/releases/tag/1.2.0-alpha.4) · [SHA-256](https://github.com/FateChopper/NuvioFold/releases/download/1.2.0-alpha.4/NuvioFold-1.2.0-alpha.4-arm64-v8a.apk.sha256) · [Android source](https://github.com/FateChopper/NuvioFold/releases/download/1.2.0-alpha.4/NuvioFold-Mobile-source.zip)

## Installation and updates

Already on Alpha 3? Install Alpha 4 over it. Android will ask you to confirm the update.

Coming from Alpha 1, Alpha 2 or beta.9? Install **Nuvio Fold** once alongside your old app. Keep the old app until you’ve checked your library and local data.

Starting with Alpha 3, releases share the Android package `com.nuviofold.mobile` and signing identity. Android asks for confirmation before installing updates in place. The app’s **Beta** channel includes alpha, beta and stable releases. On the website this is called **Previews**. Choose **Stable** for final releases only.

## What’s new in Alpha 4

- **Tabletop playback** · Tap **Placement → Below hinge** for text subtitles. Use **Text size** and **Position** to adjust them. When the controls fade, captions use the lower pane. Tap to bring back the controls. Image subtitles and native ASS stay on the video.
- **Browsing** · Poster grids adapt to the available space and font size. Shelf titles can wrap, recent searches are easier to read, and library filters have larger touch targets. Search and Catalog send fewer updates while scrolling.
- **Motion and glass** · **Smooth browsing** requests up to 120 Hz on compatible displays. Video keeps its own frame rate. Try **Profile → Appearance → Glass & contrast** for the new rim effect on Android 13+ or switch to a solid bar.
- **Continue Watching** · Progress bars and time remaining use the same playback position across all three layouts.

[Alpha 4 test notes](docs/alpha-4.md)

Physical foldable testing is still needed for playback, hinge detection and performance. Live account sign-in and sync remain unverified.

[Project page](https://fatechopper.github.io/NuvioFold/) · [Build guide](android/README.md) · [Development](DEVELOPMENT.md) · [GPL-3.0](LICENSE)
