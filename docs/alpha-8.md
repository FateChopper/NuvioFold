# Nuvio Fold Alpha 8 · Build 181

[Public release and downloads](https://github.com/FateChopper/NuvioFold/releases/tag/1.2.0-alpha.8)

Install the ARM64 APK over Alpha 6 or 7. The package remains `com.nuviofold.mobile`, signed with the same release key. Android usually blocks downgrading in place.

## What's new since Alpha 7

Alpha 8 brings the foldable work from the Nuvio Fold rounds on top of Alpha 7. It is applied as one patch, `android/NuvioFold-foldable.patch`, after the Alpha 7 patches.

- **Hinge-aware layouts.** Home, Details, Library, Search and Settings keep cards, dialogs and sheets off the hinge in book posture. On the inner screen the bottom bar becomes a side dock.
- **Tabletop and tent.** In tabletop, video sits above the fold and controls below. Alpha 7's below-hinge captions, Moments and scrub tile stay. Tent posture keeps the video full screen.
- **Mini player.** A mini player keeps playing while you browse. It closes when you sign out or switch profiles.
- **Captions.** Each screen class (cover, inner, tabletop pane, picture-in-picture) remembers its own caption size. It multiplies with Alpha's Text size once. Subtitles return when you rewind into them.
- **A dock for your hand.** Unfolded, a glass dock sits on the right, near your thumb, or on the left if you are left-handed. The app asks once, and **Settings → Look → Appearance → Dock when unfolded** changes it or keeps the bar at the bottom. Tap a tab or slide along the dock.
- **Liquid Glass.** A new glass navigation bar and dock. **Settings → Layout → Glass effect** offers Liquid, Frosted or Solid. Alpha's "Solid navigation bar" switch becomes the Solid choice. Battery Saver falls back to a tinted bar, sustained stutter to frosted glass, and bar text keeps at least 4.5:1 contrast.
- **Playback.** Seek thumbnails, a sleep timer, and first-run add-on help. Alpha's episode finder replaces our "Jump to episode", and the "Unwatched first" filter stays.
- **Performance.** The release is built with R8 code shrinking: 70.0 MB instead of 91.6 MB. `density` was added to the activity `configChanges`, so moving between screens doesn't restart the app.

## Checks

Host tests on the applied tree: 4,271 run, 0 failures, 277 skipped (device-window conditions in the screen matrices). `build-nuvio.sh` applies every patch on a clean 451f164 and verifies the package, label, version, and dex markers on both ABIs.

Before publishing, a device smoke run covers what code shrinking could affect: torrent and Usenet playback, libmpv, ASS captions, plugins, sign-in, Trakt, and the updater.
