# NUVIO MAX for TV and desktop

One Rust app for Android TV, macOS, Linux and Windows, on top of the engine in `crates/core`. It follows [Nuvio](https://github.com/NuvioMedia): it brings no films, series or add-ons. You add your own.

| Part | Where |
| --- | --- |
| Screens, in [Slint](https://slint.dev) | `ui/` |
| State, focus, keys and remote | `src/app.rs`, `src/input.rs` |
| Player | `src/mpv.rs` on desktop (libmpv drawn with OpenGL), `src/media3.rs` and `PlayerActivity.kt` on Android TV (ExoPlayer) |
| Panels in the player | `src/panels.rs` on desktop, `Controls.kt` and `Choices.kt` on Android TV |
| Volume normalization | mpv's `dynaudnorm` filter in `src/mpv.rs` on desktop, `LoudnessLeveler.kt` on Android TV |
| Window on Android TV | `src/tv_window.rs` |
| Nuvio account | `src/nuvio.rs` talks to it, `src/sync.rs` merges, with the keys for other services in `src/sync/keys.rs` and the Live TV logins in `src/sync/live.rs`, `src/account.rs` is the screen. `dev/account.py` pretends to be the service |
| Watching together, with the phone app too | `src/party.rs` keeps the player in step, `src/together.rs` is the screen and the player's panel. `dev/party.py`, part of `dev/account.py`, pretends to be the service and a friend named Sam: open `/sam?do=pause` and the like there |
| Friends, the same as in the phone app | `src/friends.rs` talks to the friends service and decides what may be shared, `src/people.rs` is the screen. `dev/friends.py` pretends to be the service; build with `NUVIO_MAX_FRIENDS=http://127.0.0.1:7021` to use it |
| Sorting, searching and narrowing the list of streams | `Order` and `mentions` in `src/ranking.rs`, the buttons are `Chip` in `src/playback.rs` |
| A backup of settings, library and history | `src/backup.rs`. A computer asks for a file with its own dialog. A TV gives it to the phone through the page in `src/setup.rs` |
| A similar film during the credits | `suggestion` in `src/playback.rs` |
| The watch history and its chart | `src/history.rs` works both out from the marks of what was watched. A TV shows them beside the posters, a computer above them |
| "Where was I?" after a long break | `src/recap.rs` picks the last episodes that were seen and says where the next one was left |
| Picking something to watch | `src/picker.rs` holds what can be offered, the wishes and the chance. Its page is the last one of the library |
| Colours that suit the screen | `src/screen.rs` finds out what the screen can show and who converts to it, `src/tint.rs` and `src/tint.glsl` convert the app's own picture, mpv the film's |
| Ray tracing and global illumination | `src/light.rs`, `src/light.glsl`, `ui/solid.slint` |
| Videos that neither ExoPlayer nor the TV can decode | `EnginePlayer.kt`, a second player on Android TV: mpv from [mpv-android-lib](https://github.com/abdallahmehiz/mpv-android) with FFmpeg's decoders. `turnTo` in `PlayerActivity.kt` picks it |
| Another way to play what a decoder fails on | `src/repairs.rs` on desktop, `Repairs.kt` on Android TV |
| Surround sound as Dolby Digital, for receivers that take it in no other form | `DolbySink.kt` and `Ac3Encoder.kt` on Android TV, `set_sound_filters` in `src/mpv.rs` on desktop, where it is a setting |
| Subtitles in languages a title has none in, translated on the device | `crates/translate` has the languages, their files at Mozilla and what runs them. `src/translation.rs` picks what to translate from and reads ahead of the picture, `Words.kt` shows it on Android TV |
| Playing on a TV with Google Cast, from a computer | `src/cast.rs` steers it, `src/cast/find.rs` finds the TVs, `link.rs` speaks to one, and `relay.rs` hands it what only this computer can reach |
| AI search, on computers | `crates/ask` runs Google's Gemma 4 with [llama.cpp](https://github.com/ggml-org/llama.cpp), built by CMake as `.cargo/config.toml` says. `src/asking.rs` is the page, `src/asking/model.rs` downloads the model once the viewer asks for it (3.3 GB, it needs 8 GB of memory), and `src/asking/titles.rs` has the questions and finds the titles in the add-ons |
| Plugins | `crates/plug` runs Nuvio's plugins, which are JavaScript, with [QuickJS](https://github.com/DelSkayn/rquickjs). `src/plugins.rs` reads repositories and answers like an add-on, `src/plugins/page.rs` and `rows.rs` are their settings. `dev/plugins.py` pretends to be a repository. Building for Android needs libclang |
| Usenet, off until the user adds a news server and an indexer | `crates/usenet` starts [Nuvio's Usenet engine](https://github.com/NuvioMedia/nuvio-usenet-engine), a program of its own that `pack/usenet.sh` gets, and asks the indexers. `src/usenet.rs` adds what they find to the streams, `src/usenet/page.rs` and `rows.rs` are the settings. `dev/usenet.py` pretends to be both; `NUVIO_MAX_USENET=/file` names the engine |
| What a word of the subtitles means | `src/dictionary.rs` asks the free dictionary at en.wiktionary.org, which explains the words of every language in English. `Dictionary.kt` shows it on Android TV |
| Subtitle files that don't fit the film | `src/hearing.rs` finds the speech in the sound, `crates/core/src/sync/fit.rs` where the lines belong |
| Music, podcasts, radio, and lyrics from the file or lrclib.net | `src/music.rs` and `src/music/`, played by mpv on desktop and by `MusicService.kt` on Android TV. `dev/music.py` pretends to be the services |
| Trakt and Simkl | `src/trackers.rs` and `src/trackers/`. `dev/trackers.py` pretends to be them |
| Rows of the home screen that are made for the viewer | `src/personal.rs`, with [TMDB](https://www.themoviedb.org) when the viewer adds a key. `dev/tmdb.py` pretends to be it |
| Pictures on the collections, a still and a logo from TMDB for each | `src/covers.rs` |
| Posters with ratings on them | `src/posters.rs`, from BTTTR |
| What a paused film shows | `PauseScene` in `ui/player.slint`, `PauseScene.kt` on Android TV |
| The resting screen | `src/resting.rs` |
| Backgrounds that follow the title in front, and its silent trailer | `src/wallpaper.rs`, `src/preview.rs`, `src/trailers.rs` |
| From the logo to Home, which gets ready behind it | `src/boot.rs`, `src/arrival.rs`, `ui/arrival.slint` |
| Menus that fade away, and the window without a frame | `src/immersion.rs`, `src/placement.rs` |
| Fingers on a computer's touchscreen | `src/touch.rs`. `NUVIO_MAX_FINGER=1` makes the mouse a finger in a debug build |
| Less work while nobody looks | `src/pace.rs` |
| Loading screen | `src/loading.rs`, `src/loading.glsl`, `Loading.kt` |
| AI upscaling, off until the user turns it on | `src/upscale.rs` on desktop, `android/.../upscale/` on Android TV, the models in `models/`, and newer ones by themselves in `src/models.rs` |
| Smooth motion: pictures filled in between the frames, up to 60, 120, 240 or a number of the viewer's own | `src/motion.rs` has the choices. On desktop `src/motion/fill.rs` decides when each picture is due and gives a slow card less to do, `src/motion/draw.rs` and `motion.glsl` draw. On Android TV `android/.../motion/` does it all, with `models/motion.glsl` |
| YouTube, Twitch and Kick, as the sites make them | `src/sites.rs` has the addresses and the page of Music. The system's web view shows them on Windows and Mac (`src/sites/window.rs`), `SiteActivity.kt` on Android TV with a pointer for the remote, and the user's browser on Linux |
| Songs, podcasts and books to hear offline | `src/music/offline.rs` |
| What parents may mind in a title, from IMDb's viewers | `src/parents.rs` |
| Hands a video over to VLC, mpv or IINA, or on a TV to any player | `src/outside.rs`, `openOutside` in `PlayerActivity.kt` |
| The app in 30 languages | `lang/*.tsv` has the words, English first, and `src/tongues.rs` looks them up as they are drawn: labels in Slint go through `Ui.say`, and Kotlin screens through `Tongue.say`. `NUVIO_MAX_WORDS=1` names what has no words yet in a debug build |
| The episodes of a series in no order | `src/shuffle.rs` |
| Up to four channels side by side | `src/wall.rs`, drawn with `src/canvas.rs` on desktop, `WallActivity.kt` on Android TV |
| Live TV and its guide | `src/channels.rs`, `src/portal.rs` |
| Ratings of several sites | `src/mdblist.rs` |
| Debrid services for torrents, and what their clouds hold | `src/debrid.rs`, `src/cloud.rs`. `dev/debrid.py` pretends to be them |
| Jellyfin, Emby and Plex, as add-ons | `src/servers.rs`. `dev/servers.py` pretends to be them |
| The TV guide and reminders | `src/guide.rs`, `ui/guide.slint` |
| Downloads | `src/downloads.rs`, `src/pieces.rs` for streams made of many small files, `src/torrents.rs` for torrents |
| Order of the streams | `src/ranking.rs` |
| Themes, and the viewer's own | `src/look.rs`, `src/own_theme.rs`, `ui/themes.json` |
| New versions, from the project's website | `src/updates.rs` |
| Media keys and the desktop's player controls | `src/media_keys.rs` |
| Torrents, off until the user turns them on | `src/torrents.rs`, with [librqbit](https://github.com/ikatson/rqbit) |
| Page for adding an add-on from a phone | `src/setup.rs` |

## Run it

```sh
cargo run -p nuvio-max            # needs libmpv 2 (Ubuntu: libmpv2, Homebrew: mpv)
cargo run -p nuvio-max -- --tv    # the way it looks on a TV
cargo run -p nuvio-max -- https://example.org/video.mp4    # plays a link
python3 dev/addon.py ART_FOLDER VIDEO    # an add-on with invented titles, for testing
```

- `NUVIO_MAX_HOME=/folder` keeps settings and cache in one folder.
- `NUVIO_MAX_PLAYER_LOG=/file` writes mpv's log.
- `.glsl` files in the data folder's `shaders` folder are given to mpv, in the order of their names.

## Build the packages

Each script takes the output folder. `.github/workflows/nuvio-max.yml` runs all of them.

| Script | Makes | Runs on |
| --- | --- | --- |
| `pack/linux.sh` | AppImage, for systems with glibc 2.39 or newer when built on Ubuntu 24.04 | Linux |
| `pack/windows.sh` | Installer and portable zip | Linux |
| `pack/macos.sh` | One disk image for Apple silicon and Intel, macOS 11 and newer | macOS |
| `pack/engine-mac.sh` | The video engine for that, mpv and FFmpeg for both kinds of Mac | macOS |
| `pack/usenet.sh SYSTEM FILE` | The Usenet engine, which the scripts above and below take along. It needs macOS 12 on a Mac | Linux or macOS, with Go 1.27 |
| `pack/android.sh [abi...]` | APK for Android TV 8 and newer, in `android/app/build/outputs/apk/release` | Linux or macOS |

The Android key comes from `NUVIO_MAX_KEYSTORE`, `NUVIO_MAX_KEYSTORE_PASSWORD` and `NUVIO_MAX_KEY_ALIAS`. Without them the APK gets a test key. An update only installs over an app with the same key.

`dev/icons.js` and then `dev/icons.py` draw every icon and the TV banner from `ui/icons/logo.png` and `dev/logo/`. `src/boot.glsl` draws the same logo while the app starts.

## Not there yet

- Torrents on a system with IPv6 switched off in the kernel.

## Licence

GPL-3.0, like the rest of the project. libmpv, FFmpeg, Slint, librqbit and ExoPlayer have their own licences, and so have the [fonts](ui/fonts/LICENSES.txt). Subtitles are translated with the models of [Firefox Translations](https://github.com/mozilla/translations) (MPL-2.0, Mozilla), which are downloaded when a language is needed, and speech is found with [Silero VAD](https://github.com/snakers4/silero-vad) (MIT). `CertificateVerifier.kt` is from [rustls-platform-verifier](https://github.com/rustls/rustls-platform-verifier) (MIT or Apache-2.0).
