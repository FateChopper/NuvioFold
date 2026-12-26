//! What plays sound without a picture: mpv on computers, Media3 on Android.

#[cfg(target_os = "android")]
mod android;
#[cfg(not(target_os = "android"))]
mod computer;

#[cfg(target_os = "android")]
pub use android::Speaker;
#[cfg(not(target_os = "android"))]
pub use computer::Speaker;

#[derive(Debug, Clone, Default)]
pub struct Order {
    pub url: String,
    pub start: f64,
    pub speed: f64,
    /// In percent. Android has a volume of its own.
    pub volume: u32,
    #[cfg_attr(not(target_os = "android"), allow(dead_code))]
    pub live: bool,
    // What Android's own controls show.
    #[cfg_attr(not(target_os = "android"), allow(dead_code))]
    pub title: String,
    #[cfg_attr(not(target_os = "android"), allow(dead_code))]
    pub artist: String,
    #[cfg_attr(not(target_os = "android"), allow(dead_code))]
    pub art: String,
}

/// What was asked for outside the app, such as with the buttons of a headset.
#[derive(Debug, Clone, Copy, PartialEq)]
#[cfg_attr(not(target_os = "android"), allow(dead_code))]
pub enum Command {
    Next,
    Previous,
    Paused(bool),
    Stop,
}
