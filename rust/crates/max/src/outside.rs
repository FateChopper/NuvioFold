//! Hands a video over to another player on this computer: VLC, mpv or IINA. On a TV `PlayerActivity.kt` does it.

use std::path::PathBuf;
use std::process::Command;
use std::sync::OnceLock;

use crate::app::App;
use crate::player::PlayRequest;

#[derive(Debug, Clone, Copy, PartialEq)]
enum Kind {
    Vlc,
    Mpv,
    #[cfg_attr(not(target_os = "macos"), allow(dead_code))]
    Iina,
}

impl Kind {
    fn name(self) -> &'static str {
        match self {
            Kind::Vlc => "VLC",
            Kind::Mpv => "mpv",
            Kind::Iina => "IINA",
        }
    }
}

/// Where players usually are, the best known first.
fn places() -> Vec<(Kind, PathBuf)> {
    let mut places = Vec::new();
    #[cfg(target_os = "macos")]
    for folder in [PathBuf::from("/Applications"), std::env::home_dir().unwrap_or_default().join("Applications")] {
        places.push((Kind::Vlc, folder.join("VLC.app/Contents/MacOS/VLC")));
        places.push((Kind::Iina, folder.join("IINA.app/Contents/MacOS/iina-cli")));
    }
    #[cfg(windows)]
    for folder in ["ProgramFiles", "ProgramFiles(x86)"].iter().filter_map(std::env::var_os).map(PathBuf::from) {
        places.push((Kind::Vlc, folder.join("VideoLAN/VLC/vlc.exe")));
        places.push((Kind::Mpv, folder.join("mpv/mpv.exe")));
    }
    for folder in std::env::var_os("PATH").iter().flat_map(std::env::split_paths).filter(|path| path.is_absolute()) {
        let end = std::env::consts::EXE_SUFFIX;
        places.push((Kind::Vlc, folder.join(format!("vlc{end}"))));
        places.push((Kind::Mpv, folder.join(format!("mpv{end}"))));
    }
    #[cfg(target_os = "linux")]
    for folder in [
        PathBuf::from("/var/lib/flatpak/exports/bin"),
        std::env::home_dir().unwrap_or_default().join(".local/share/flatpak/exports/bin"),
    ] {
        places.push((Kind::Vlc, folder.join("org.videolan.VLC")));
        places.push((Kind::Mpv, folder.join("io.mpv.Mpv")));
    }
    places
}

fn player() -> Option<&'static (Kind, PathBuf)> {
    static FOUND: OnceLock<Option<(Kind, PathBuf)>> = OnceLock::new();
    FOUND.get_or_init(|| places().into_iter().find(|(_, path)| path.is_file())).as_ref()
}

/// The words the player is started with.
fn words(kind: Kind, request: &PlayRequest, position: f64) -> Vec<String> {
    let mut words = Vec::new();
    let title = [request.title.as_str(), request.subtitle.as_str()];
    let title = title.into_iter().filter(|part| !part.is_empty()).collect::<Vec<_>>().join(" · ");
    match kind {
        Kind::Vlc => {
            words.push(format!("--start-time={position:.0}"));
            words.push(format!("--meta-title={title}"));
            // It can only be told these two.
            for (name, value) in &request.headers {
                match name.to_ascii_lowercase().as_str() {
                    "referer" => words.push(format!("--http-referrer={value}")),
                    "user-agent" => words.push(format!("--http-user-agent={value}")),
                    _ => {}
                }
            }
        }
        Kind::Mpv | Kind::Iina => {
            let dash = if kind == Kind::Iina { "--mpv-" } else { "--" };
            words.push(format!("{dash}start={position:.0}"));
            words.push(format!("{dash}force-media-title={title}"));
            for (name, value) in &request.headers {
                words.push(format!("{dash}http-header-fields-append={name}: {value}"));
            }
        }
    }
    words.push(request.url.clone());
    words
}

fn open(request: &PlayRequest, position: f64) -> Result<&'static str, String> {
    let (kind, path) = player().ok_or("There is no other player")?;
    let started = Command::new(path).args(words(*kind, request, position)).spawn();
    let mut child = started.map_err(|error| format!("{} doesn't open: {error}", kind.name()))?;
    // Lets go of it once it was closed.
    std::thread::spawn(move || child.wait());
    Ok(kind.name())
}

/// Only what is clearly an address. Anything else could be taken for an option of the player.
fn is_address(url: &str) -> bool {
    ["http://", "https://", "file://"].iter().any(|start| url.starts_with(start))
}

impl App {
    /// The player that can take over what is playing.
    pub fn other_player(&self) -> Option<&'static str> {
        let playing = self.playing.as_ref()?;
        player().filter(|_| is_address(&playing.request.url)).map(|(kind, _)| kind.name())
    }

    /// Opens what is playing there from the same moment, and pauses it here.
    pub fn play_outside(&mut self) {
        let Some(playing) = self.playing.as_ref().filter(|playing| is_address(&playing.request.url)) else { return };
        let position = if self.is_live() { 0.0 } else { playing.state.position.max(0.0) };
        match open(&playing.request, position) {
            Ok(name) => {
                if let Some(player) = &self.player {
                    player.set_paused(true);
                }
                self.toast(&format!("Playing in {name}"));
            }
            Err(text) => self.toast(&text),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_player_gets_the_address_the_moment_and_the_headers() {
        let request = PlayRequest {
            url: "https://example.com/a.mkv".into(),
            headers: vec![("Referer".into(), "https://example.com".into()), ("X-Key".into(), "a,b".into())],
            title: "Hinge".into(),
            subtitle: "S1 E4".into(),
            ..PlayRequest::default()
        };
        let vlc =
            ["--start-time=62", "--meta-title=Hinge · S1 E4", "--http-referrer=https://example.com", &request.url];
        assert_eq!(words(Kind::Vlc, &request, 61.7), vlc);
        assert_eq!(words(Kind::Mpv, &request, 0.0)[3], "--http-header-fields-append=X-Key: a,b");
        assert!(words(Kind::Iina, &request, 0.0)[0].starts_with("--mpv-start="));
        assert!(!is_address("--script=/tmp/a.lua") && !is_address("magnet:?xt=1"));
    }
}
