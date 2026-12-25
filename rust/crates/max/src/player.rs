//! What the app asks of a player and what it learns back. Desktop plays with mpv, Android with Media3.

#[cfg(not(target_os = "android"))]
#[path = "mpv.rs"]
mod backend;
#[cfg(target_os = "android")]
#[path = "media3.rs"]
mod backend;

pub use backend::Player;

use crate::upscale::Mode;

#[derive(Debug, Clone, Default)]
pub struct Subtitle {
    pub url: String,
    pub language: String,
    pub name: String,
}

#[derive(Debug, Clone, Default)]
pub struct PlayRequest {
    pub url: String,
    pub headers: Vec<(String, String)>,
    pub start: f64,
    pub title: String,
    pub subtitle: String,
    pub subtitles: Vec<Subtitle>,
    /// Android's own controls show a button for it. The desktop controls read it from the app.
    #[cfg_attr(not(target_os = "android"), allow(dead_code))]
    pub has_next: bool,
    pub audio_language: String,
    pub subtitle_language: String,
    pub subtitle_size: u32,
    /// Android's player chooses the model itself. On desktop the app does.
    #[cfg_attr(not(target_os = "android"), allow(dead_code))]
    pub upscaling: Mode,
    #[cfg_attr(not(target_os = "android"), allow(dead_code))]
    pub anime: bool,
    /// How Android's player shows the same loading screen.
    #[cfg(target_os = "android")]
    pub loading: crate::loading::Page,
}

#[derive(Debug, Clone, Default, PartialEq)]
pub struct Track {
    pub id: i64,
    pub audio: bool,
    pub title: String,
    pub selected: bool,
}

#[derive(Debug, Clone, Default, PartialEq)]
pub struct Chapter {
    pub title: String,
    pub start: f64,
}

#[derive(Debug, Clone, Default)]
pub struct State {
    pub position: f64,
    pub duration: f64,
    /// Seconds from the start that are already loaded.
    pub buffered: f64,
    pub paused: bool,
    pub waiting: bool,
    pub ended: bool,
    /// The user left a player that has its own controls.
    pub closed: bool,
    /// The user asked such a player for the next episode.
    pub next: bool,
    pub error: Option<String>,
}

const INTRO: &[&str] = &["intro", "opening", "opening credits", "op", "title sequence", "main title"];

/// The end of the intro that is playing, when the video's own chapters name one.
pub fn intro_end(chapters: &[Chapter], position: f64) -> Option<f64> {
    let index = chapters.iter().rposition(|chapter| chapter.start <= position + 0.2)?;
    let name = chapters[index].title.trim().to_lowercase();
    let end = chapters.get(index + 1)?.start;
    // The last seconds aren't worth a button.
    (INTRO.contains(&name.as_str()) && end - position > 3.0).then_some(end)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn finds_a_named_intro() {
        let chapter = |title: &str, start| Chapter { title: title.into(), start };
        let chapters = [chapter("Cold open", 0.0), chapter("Intro", 60.0), chapter("Part 1", 150.0)];
        assert_eq!(intro_end(&chapters, 30.0), None);
        assert_eq!(intro_end(&chapters, 60.0), Some(150.0));
        assert_eq!(intro_end(&chapters, 149.0), None);
        assert_eq!(intro_end(&chapters, 200.0), None);
        assert_eq!(intro_end(&[], 5.0), None);
    }
}
