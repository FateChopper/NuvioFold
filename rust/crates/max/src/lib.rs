//! NUVIO MAX for TV and desktop. One app: the screens are Slint, the state and everything behind
//! them is Rust, and only the video player differs per platform.

mod account;
mod addons;
mod app;
mod arrival;
mod art;
#[cfg(not(target_os = "android"))]
mod asking;
mod backup;
mod boot;
mod browse;
#[cfg(not(target_os = "android"))]
mod canvas;
#[cfg(not(target_os = "android"))]
mod cast;
mod channels;
#[cfg(any(target_os = "android", test))]
#[cfg_attr(not(target_os = "android"), allow(dead_code))]
mod chapters;
mod choice;
mod clock;
mod cloud;
mod collections;
mod coming;
mod covers;
mod debrid;
mod desktop;
mod dictionary;
mod downloads;
#[cfg(not(target_os = "android"))]
mod film_glass;
mod frames;
mod friends;
mod guide;
mod hearing;
mod history;
mod home;
mod ideas;
mod immersion;
mod input;
mod intros;
mod light;
mod live;
mod loading;
mod look;
mod manage;
mod mdblist;
#[cfg(not(target_os = "android"))]
mod media_keys;
mod models;
mod motion;
mod music;
mod nuvio;
#[cfg(not(target_os = "android"))]
mod outside;
mod own_theme;
mod pace;
mod page;
mod panels;
mod parents;
mod party;
mod people;
mod personal;
mod picker;
mod pictures;
mod pieces;
#[cfg(not(target_os = "android"))]
mod placement;
mod playback;
mod player;
mod plugins;
mod portal;
mod posters;
#[cfg(not(target_os = "android"))]
mod preview;
mod ranking;
mod recap;
mod remote;
#[cfg(not(target_os = "android"))]
mod repairs;
mod resting;
#[cfg(not(target_os = "android"))]
mod scaling;
mod screen;
mod servers;
mod settings;
mod setup;
mod shuffle;
mod sites;
mod sources;
#[cfg(not(target_os = "android"))]
mod speakers;
mod store;
#[cfg(not(target_os = "android"))]
mod subtitles;
mod sync;
#[cfg(not(target_os = "android"))]
mod tint;
mod titles;
mod tmdb;
mod together;
mod tongues;
mod torrents;
#[cfg(not(target_os = "android"))]
mod touch;
mod trackers;
#[cfg(not(target_os = "android"))]
mod trailers;
mod translation;
mod updates;
mod upscale;
mod usenet;

#[cfg(target_os = "android")]
mod android;
#[cfg(target_os = "android")]
mod tv_window;
mod wall;
mod wallpaper;

use std::path::PathBuf;

slint::include_modules!();

pub struct Platform {
    /// Used from across the room with a remote.
    pub tv: bool,
    pub data: PathBuf,
    pub cache: PathBuf,
    /// A video link to play first.
    #[cfg(not(target_os = "android"))]
    pub link: Option<String>,
}

#[cfg(all(target_os = "linux", target_env = "gnu"))]
pub use pace::memory::share as share_memory;

pub fn run(platform: Platform) -> Result<(), slint::PlatformError> {
    #[cfg(target_os = "macos")]
    immersion::frame::prepare()?;
    let window = MainWindow::new()?;
    #[cfg(not(target_os = "android"))]
    let placement = (!platform.tv).then(|| placement::Placement::restore(&window, &platform.data));
    #[cfg(not(target_os = "android"))]
    if placement.is_none() {
        input::listen(&window);
    }
    app::start(&window, platform);
    window.run()?;
    // Closing waits for what is being worked on.
    #[cfg(not(target_os = "android"))]
    asking::end();
    #[cfg(not(target_os = "android"))]
    if let Some(placement) = placement {
        placement.keep();
    }
    app::finish();
    Ok(())
}
