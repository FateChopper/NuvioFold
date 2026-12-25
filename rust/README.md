# Nuvio Fold's engine in Rust

The app's screens, player and fold layouts stay in Kotlin. The logic behind them moves here one part at a time, and only where that makes the app faster or shares code with the TV and desktop apps.

| Crate | What it holds |
| --- | --- |
| `crates/core` | The logic, without any Android code: addon manifests, catalogs, streams, automatic stream selection, stream badges, the Live TV guide and subtitle sync |
| `crates/android` | The functions the phone app calls, as plain JNI: stream badges, the Live TV guide and subtitle sync |
| `crates/bindings` | The rest for Kotlin, not connected yet. [UniFFI](https://mozilla.github.io/uniffi-rs) generates the Kotlin side, which needs [JNA](https://github.com/java-native-access/jna) |

## Build and test

```sh
cargo test
rustup target add aarch64-linux-android x86_64-linux-android
ANDROID_NDK_ROOT=/path/to/ndk ./build-android.sh
```

`build-android.sh` writes the phone app's library to `build/jniLibs`. Use NDK r28 or newer, whose libraries load on phones with 16 KB memory pages.

In the app, `AndroidRustEngine` loads the library and `RustEngine` describes its functions. Without the library, as on iOS, the app's Kotlin code does the same work. `AndroidRustEngineTest` compares the two.

## Same behavior as the Kotlin app

The port was compared with the Kotlin code at `dcf0263` on a desktop JVM, using 180,000 rounds of random and damaged addon responses. Each round checked streams, a catalog, a manifest and automatic selection. Logo paths starting with `/` were left out, because they differ on purpose. Seven of the 720,000 checks differed. These are all the known differences:

- A logo path that starts with `/` resolves from the addon's host. The Kotlin code adds it to the manifest's folder, which breaks the logo of addons that keep their configuration in the path.
- Half of a broken emoji becomes `�`.
- ClearKey values with incomplete base64 padding are accepted.
- One kind of invalid JSON that the Kotlin library lets through (`[nul]l]`) is refused.

Badges, the guide and subtitle sync were compared with the app's Kotlin code on generated data, with the same results. For the speech network that means probabilities within 0.000004.

## Speed

Times on a desktop JVM, both called from Kotlin. Phones haven't been measured.

| Part | Kotlin | Rust |
| --- | ---: | ---: |
| Stream badges: 286 patterns, 200 streams | 780 ms | 48 ms |
| TV guide: 158 MB, 3,000 channels, 1,200 in the playlist | 1,590 ms | 253 ms |
| The same guide as a 25 MB gzip file | 1,890 ms | 446 ms |
| Subtitle sync: comparing a film's lines with all its speech | 129 ms | 22 ms |
| Subtitle sync: finding speech in 32 ms of sound | 0.146 ms | 0.051 ms |
| Reading 200 streams | 0.2 ms | 0.9 ms |

Rust alone reads 200 streams as fast as Kotlin. The rest is copying each stream across. So connect a part only when Rust does a lot of work and hands back little, and measure it first.

Live TV playlists stay in Kotlin: 50,000 channels take 82 ms, most of it for making the channels that Kotlin shows.

## Order for the rest

1. **The rest of subtitle and audio sync** (`features/audiosync`, `features/autosync`), as far as measuring shows a gain.
2. **Stream search from start to finish**: network, addons, debrid checks and sorting, on top of the code here.
3. **Torrents.** The current engine is C++ (libtorrent) already. Compare [librqbit](https://crates.io/crates/librqbit) with it on start time, seeking and battery before replacing it.
4. **Library, watch progress, Trakt, Simkl, MDBList and account sync.** Mostly waiting on the network, so expect no speed gain. Moving stored data needs a tested migration.
5. **Usenet and media servers.**

Screens, hinge detection, ExoPlayer, libmpv, notifications and downloads in the background stay in Kotlin, because they are Android's own or depend on it.
