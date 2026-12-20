# Nuvio Fold Alpha 1 for Android

This standalone native edition of the Alpha 1 local player runs on Android 7 or later. It has a separate package name, `com.nuviofold.lab.alpha1`, so it can coexist with Nuvio Fold beta.9. Its Android version name is `1.2.0-alpha.1`.

Choose Open, Tabletop or Book, then tap **Open a video**. Android grants access to the selected file. The app requests no network or library permissions. You can switch layouts during playback, seek, skip ten seconds and change speed. Supported files depend on the device's media codecs.

This isolated preview does not include Nuvio sign-in, streaming, library sync or in-app updates. It uses a one-time test certificate and is outside the production update channels. Keep your existing installation. Rebuilding this preview creates a different certificate.

## Build from source

Use a Linux host with JDK 17 or newer, Android SDK Platform 35, current Android Build Tools, zip, unzip and OpenSSL. Set ANDROID_HOME to the SDK directory and run `bash build-alpha.sh`. The script builds the two Java activities, links the manifest and icon, signs the preview in a temporary directory, and verifies the resulting APK. It writes the installer and SHA-256 checksum to `dist/`.

The build script generates a temporary signing identity only for this standalone preview. The production package, signer checks and release rules are unchanged. The source in this directory is GPL-3.0. See the repository LICENSE.
