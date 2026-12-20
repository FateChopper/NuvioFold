# Nuvio Fold Alpha 1

[Open the player](https://fatechopper.github.io/NuvioFold/) or open `index.html` from the source archive in a browser. Choose a local video and try Open, Tabletop or Book. The player keeps one video loaded across all three layouts. Tabletop and Book include a timeline, ten-second skips and playback speed controls.

This is a **browser preview with Android source patches**. There is no APK in this release. It does not sign in to Nuvio or change installed apps.

The Android work includes an isolated development package, an updater for GitHub Releases, and player components for rotation, video output and seek previews. The updater is designed to stage a matching build on an unmetered network and wait for approval before installation. The production package and signing checks exclude lab builds.

The patches applied to the referenced upstream files. JVM component tests, release selection tests and a simulated browser control test passed. Android compilation, real-device playback, sign-in and an end-to-end update are still pending.

Based on [Nuvio Mobile](https://github.com/NuvioMedia/NuvioMobile) under GPL-3.0.
