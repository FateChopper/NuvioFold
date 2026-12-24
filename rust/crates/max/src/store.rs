//! What is kept between runs: add-ons, the library, watch progress and settings.

use std::fs;
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

use serde::{Deserialize, Serialize};

use crate::titles::Title;
use crate::upscale::Mode;

const MAX_HISTORY: usize = 400;
/// Past this share of a video the credits are running, so it counts as watched.
const WATCHED: f64 = 0.92;

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct Data {
    pub addons: Vec<Addon>,
    pub saved: Vec<Title>,
    /// Newest first.
    pub progress: Vec<Progress>,
    pub settings: Settings,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct Addon {
    pub url: String,
    pub manifest: String,
    pub enabled: bool,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct Progress {
    pub title: Title,
    pub video: String,
    /// Such as "S1 E3". Empty for films.
    pub code: String,
    pub episode: String,
    pub still: Option<String>,
    pub position: f64,
    pub duration: f64,
    pub watched: bool,
    pub updated: u64,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct Settings {
    pub auto_pick: bool,
    pub auto_next: bool,
    /// The highest quality to prefer, as lines. 0 means the best there is.
    pub max_quality: u32,
    pub torrents: bool,
    pub audio_language: String,
    pub subtitle_language: String,
    pub subtitle_size: u32,
    pub skip_intros: bool,
    pub upscaling: Mode,
    pub reduce_motion: bool,
    pub fullscreen: bool,
}

impl Default for Settings {
    fn default() -> Self {
        Self {
            auto_pick: false,
            auto_next: true,
            max_quality: 0,
            torrents: false,
            audio_language: String::new(),
            subtitle_language: String::new(),
            subtitle_size: 100,
            skip_intros: false,
            upscaling: Mode::Off,
            reduce_motion: false,
            fullscreen: false,
        }
    }
}

impl Progress {
    pub fn share(&self) -> f32 {
        if self.duration > 0.0 { (self.position / self.duration).clamp(0.0, 1.0) as f32 } else { 0.0 }
    }
}

impl Data {
    pub fn is_saved(&self, title: &Title) -> bool {
        self.saved.iter().any(|saved| saved.id == title.id && saved.kind == title.kind)
    }

    pub fn toggle_saved(&mut self, title: &Title) {
        if self.is_saved(title) {
            self.saved.retain(|saved| saved.id != title.id || saved.kind != title.kind);
        } else {
            self.saved.insert(0, title.clone());
        }
    }

    pub fn progress_of(&self, video: &str) -> Option<&Progress> {
        self.progress.iter().find(|progress| progress.video == video)
    }

    pub fn record(&mut self, mut progress: Progress) {
        progress.watched = progress.duration > 0.0 && progress.position / progress.duration >= WATCHED;
        progress.updated = SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |time| time.as_secs());
        self.progress.retain(|old| old.video != progress.video);
        self.progress.insert(0, progress);
        self.progress.truncate(MAX_HISTORY);
    }

    /// Puts the episode after a finished one in Continue Watching.
    pub fn up_next(&mut self, next: Progress) {
        match self.progress.iter().position(|old| old.video == next.video) {
            Some(at) if self.progress[at].watched => {}
            Some(at) => self.progress[..=at].rotate_right(1),
            None => self.progress.insert(0, next),
        }
    }

    /// The latest unfinished video of each title.
    pub fn continue_watching(&self) -> Vec<&Progress> {
        let mut titles = Vec::new();
        let mut rows = Vec::new();
        for progress in &self.progress {
            if !titles.contains(&&progress.title.id) {
                titles.push(&progress.title.id);
                if !progress.watched {
                    rows.push(progress);
                }
            }
        }
        rows
    }
}

pub struct Store {
    file: PathBuf,
    pub data: Data,
}

impl Store {
    pub fn open(folder: &Path) -> Self {
        let file = folder.join("nuvio-max.json");
        let data = match fs::read(&file) {
            Ok(bytes) => serde_json::from_slice(&bytes).unwrap_or_else(|_| {
                // Keep a damaged file for repair instead of writing over it.
                let _ = fs::rename(&file, folder.join("nuvio-max.damaged.json"));
                Data::default()
            }),
            Err(_) => Data::default(),
        };
        Self { file, data }
    }

    /// Replaces the file in one step, so a crash or power cut can't leave half of it.
    pub fn save(&self) {
        let write = || -> std::io::Result<()> {
            if let Some(folder) = self.file.parent() {
                fs::create_dir_all(folder)?;
            }
            let next = self.file.with_extension("json.new");
            fs::write(&next, serde_json::to_vec(&self.data)?)?;
            fs::rename(&next, &self.file)
        };
        if let Err(error) = write() {
            eprintln!("Could not save: {error}");
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn progress(title: &str, video: &str, position: f64) -> Progress {
        Progress {
            title: Title { id: title.into(), ..Title::default() },
            video: video.into(),
            position,
            duration: 100.0,
            ..Progress::default()
        }
    }

    #[test]
    fn continue_watching_follows_the_latest_video_of_a_title() {
        let mut data = Data::default();
        data.record(progress("a", "a:1", 40.0));
        data.record(progress("b", "b", 10.0));
        data.record(progress("a", "a:2", 95.0));
        let rows: Vec<_> = data.continue_watching().iter().map(|row| row.video.clone()).collect();
        assert_eq!(rows, ["b"]);
        data.record(progress("a", "a:3", 5.0));
        let rows: Vec<_> = data.continue_watching().iter().map(|row| row.video.clone()).collect();
        assert_eq!(rows, ["a:3", "b"]);
    }

    #[test]
    fn a_finished_episode_brings_up_the_next() {
        let mut data = Data::default();
        data.record(progress("a", "a:1", 99.0));
        data.up_next(progress("a", "a:2", 0.0));
        assert_eq!(data.continue_watching()[0].video, "a:2");
        // A next episode that was seen before does not come back.
        data.record(progress("a", "a:2", 99.0));
        data.record(progress("a", "a:1", 99.0));
        data.up_next(progress("a", "a:2", 0.0));
        assert!(data.continue_watching().is_empty());
    }

    #[test]
    fn a_damaged_file_is_kept_aside() {
        let folder = std::env::temp_dir().join(format!("nuvio-max-store-{}", std::process::id()));
        fs::create_dir_all(&folder).unwrap();
        fs::write(folder.join("nuvio-max.json"), "{oops").unwrap();
        let mut store = Store::open(&folder);
        assert!(store.data.addons.is_empty() && folder.join("nuvio-max.damaged.json").exists());
        store.data.toggle_saved(&Title { id: "x".into(), ..Title::default() });
        store.save();
        assert_eq!(Store::open(&folder).data.saved[0].id, "x");
        fs::remove_dir_all(folder).unwrap();
    }
}
