# Nuvio Fold Alpha 1 for Android

**[Download Nuvio Fold Lab for ARM64](https://github.com/FateChopper/NuvioFold/releases/download/alpha-1/NuvioFold-1.2.0-alpha.1-arm64-v8a.apk)** · [SHA-256](https://github.com/FateChopper/NuvioFold/releases/download/alpha-1/NuvioFold-1.2.0-alpha.1-arm64-v8a.apk.sha256) · [Android screenshot](https://github.com/FateChopper/NuvioFold/releases/download/alpha-1/NuvioFold-Android.png) · [Complete Android source](https://github.com/FateChopper/NuvioFold/releases/download/alpha-1/NuvioFold-Mobile-source.zip)

This independent build of [Nuvio Mobile](https://github.com/NuvioMedia/NuvioMobile/tree/451f164b350b9d0151ae31ec078661b47876b1e6) includes its home screen, accounts, add-ons, library and player. Nuvio's authentication service accepted the public client settings and reported that email sign-in is enabled. The test used no personal credentials. On supported devices, a horizontal half-open hinge activates the player's tabletop layout.

Open **Nuvio Fold Lab** after installing. The first screen says **Welcome Back** and offers **Sign In**, **Sign In with Link**, **Continue Without Account** and **Server options**. This ARM64 build runs on Android 7 or newer. Version `1.2.0-alpha.1` (168) uses the package `com.nuviofold.lab`. It installs separately from beta.9, the older demo and official Nuvio Mobile. Keep your existing app and data. Alpha 1 uses a one-time certificate, so future builds will require a separate installation.

The build verifies the APK signature, package, version, ARM64 libraries and Nuvio client settings. An [Android 15 emulator test](https://github.com/FateChopper/NuvioFold/actions/runs/50676783014) installed the x86_64 variant from the same source and verified the sign-in screen. Account sign-in, sync, playback and hinge detection on a physical foldable still need testing.

**Older files** — `NuvioFold-Alpha-1.apk` is the earlier local-video demo. GitHub's automatic tag archives contain the original web preview. Use the links above for Nuvio Mobile and its corresponding source.
