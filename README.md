<div align="center">

  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="branding/nuvio_fold_wordmark.png" />
    <img src="branding/nuvio_fold_wordmark_light.png" alt="Nuvio Fold" width="360" />
  </picture>

  <p>
    Nuvio, built for foldables.
    <br />
    A foldable-first fork of Nuvio Mobile, built to adapt to how you hold your device:
    hinge-aware layouts, tabletop and tent postures, and a big-screen experience on the inner display.
  </p>

</div>

## About this fork

Nuvio Fold is an unofficial fork of [Nuvio Mobile](https://github.com/NuvioMedia/NuvioMobile)
by [NuvioMedia](https://github.com/NuvioMedia). All credit for the original app goes to the
Nuvio team; this fork adds foldable-specific layouts and features on top of their work.
It is not affiliated with or endorsed by NuvioMedia, so please don't report issues with this
fork to the upstream project.

Brand sources live in [`branding/`](./branding). `nuvio_fold_mark.svg` is the master mark;
`python3 branding/render_assets.py` regenerates the other SVGs, the launcher icons and in-app
assets for every colourway, and the launch animations (`splash*.json`).

## Build from source

Clone this repository and open it in Android Studio, or build from the command line.

### Android

Android development requires Android Studio and the Android SDK.

```bash
./gradlew :androidApp:assembleFullDebug
```

### iOS

iOS development requires macOS and Xcode.

```bash
env NUVIO_IOS_DISTRIBUTION=full xcodebuild \
  -project iosApp/iosApp.xcodeproj \
  -scheme iosApp \
  -configuration Debug \
  -sdk iphonesimulator \
  -derivedDataPath build/ios-derived-full-simulator \
  CODE_SIGNING_ALLOWED=NO \
  build
```

The shared app is built with Kotlin Multiplatform and Compose Multiplatform.

## License

Nuvio Fold is free software, licensed under the [GNU General Public License v3.0](./LICENSE),
the same license as upstream Nuvio Mobile. You may redistribute and modify it under the terms
of that license; it comes with no warranty.
