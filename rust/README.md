# Nuvio Fold's engine in Rust

The app's screens, player and fold layouts stay in Kotlin. The logic behind them moves here one part at a time. The app doesn't use this code yet.

| Crate | What it holds |
| --- | --- |
| `crates/core` | The logic, without any Android code: addon manifests, catalogs, streams and automatic stream selection |
| `crates/bindings` | The functions Kotlin calls. [UniFFI](https://mozilla.github.io/uniffi-rs) generates the Kotlin side |
| [`crates/max`](crates/max) | NUVIO MAX, the app for Android TV, macOS, Linux and Windows |

## Build and test

```sh
cargo test
rustup target add aarch64-linux-android x86_64-linux-android
ANDROID_NDK_ROOT=/path/to/ndk ./build-android.sh
```

`build-android.sh` writes the libraries to `build/jniLibs` and the Kotlin side to `build/kotlin`. Use NDK r28 or newer, whose libraries load on phones with 16 KB memory pages. The Kotlin side needs [JNA](https://github.com/java-native-access/jna).

## Same behavior as the Kotlin app

The port was compared with the Kotlin code at `dcf0263` on a desktop JVM, using 180,000 rounds of random and damaged addon responses. Each round checked streams, a catalog, a manifest and automatic selection. Logo paths starting with `/` were left out, because they differ on purpose. Seven of the 720,000 checks differed. These are all the known differences:

- A logo path that starts with `/` resolves from the addon's host. The Kotlin code adds it to the manifest's folder, which breaks the logo of addons that keep their configuration in the path.
- Half of a broken emoji becomes `�`.
- ClearKey values with incomplete base64 padding are accepted.
- One kind of invalid JSON that the Kotlin library lets through (`[nul]l]`) is refused.

## Speed

Median time to read one stream response on a desktop JVM. Phones haven't been measured.

| Streams | Kotlin | Rust, called from Kotlin |
| ---: | ---: | ---: |
| 20 | 0.02 ms | 0.09 ms |
| 200 | 0.2 ms | 0.9 ms |
| 2,000 | 2.5 ms | 9 ms |

Rust alone reads 200 streams in about 0.2 ms, the same as Kotlin. The rest is copying each stream across to Kotlin. So replacing one parser at a time would slow the app down slightly. Two rules follow:

1. Connect a part only when Rust owns the whole step, such as fetching, reading, sorting and choosing streams, and hands Kotlin just what the screen shows.
2. Measure on a phone before switching the app over.

## Order for the rest

1. **Subtitle and audio sync** (`features/audiosync`, `features/autosync`, about 18,800 lines). It does the most number crunching and returns a small result, so it is the likeliest to get faster.
2. **Stream search from start to finish**: network, addons, debrid checks, badges and sorting, on top of the code here.
3. **Torrents.** The current engine is C++ (libtorrent) already. Compare [librqbit](https://crates.io/crates/librqbit) with it on start time, seeking and battery before replacing it.
4. **Library, watch progress, Trakt, Simkl, MDBList and account sync.** Mostly waiting on the network, so expect no speed gain. Moving stored data needs a tested migration.
5. **Usenet and media servers.**

Screens, hinge detection, ExoPlayer, libmpv, notifications and downloads in the background stay in Kotlin, because they are Android's own or depend on it.
