//! What is kept between runs: add-ons, the library, watch progress and settings.

use std::collections::BTreeMap;
use std::fs;
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

use serde::{Deserialize, Serialize};

use crate::titles::Title;
use crate::upscale::{Mode, Sharpness};

pub const MAX_HISTORY: usize = 400;
const MAX_RECENT: usize = 10;

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct Data {
    pub addons: Vec<Addon>,
    pub saved: Vec<Title>,
    /// Newest first.
    pub progress: Vec<Progress>,
    /// Films and episodes marked as watched, with when. See [`mark`].
    pub marks: BTreeMap<String, u64>,
    /// The latest searches, newest first.
    pub recent: Vec<String>,
    /// The TV playlists, and the viewer's own channels in them.
    pub playlists: Vec<crate::live::Playlist>,
    /// The titles behind the marks, for the history.
    pub names: Vec<Title>,
    /// The media servers. Each also has an entry in `addons`.
    pub servers: Vec<crate::servers::Server>,
    pub favourite_channels: Vec<String>,
    /// The channels that are watched side by side.
    pub wall: Vec<String>,
    /// Live TV opens with the guide.
    pub live_guide: bool,
    pub reminders: Vec<crate::guide::Reminder>,
    pub recent_channels: Vec<String>,
    pub settings: Settings,
    /// How fast streams came in lately, in bytes each second.
    pub speed: f64,
    /// What this computer's graphics card doesn't decode well. See `repairs.rs`.
    #[cfg(not(target_os = "android"))]
    pub repairs: crate::repairs::Known,
    /// What was the same in the Nuvio account last time.
    pub synced: Option<crate::sync::Common>,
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
    /// Go on with the next best stream when one that the app chose fails.
    pub try_others: bool,
    pub auto_next: bool,
    /// The highest quality to prefer, as lines. 0 means the best there is.
    pub max_quality: u32,
    pub torrents: bool,
    pub audio_language: String,
    pub subtitle_language: String,
    pub subtitle_size: u32,
    pub skip_intros: bool,
    /// Look up where intros are when the video doesn't say.
    pub find_intros: bool,
    pub tell_updates: bool,
    pub upscaling: Mode,
    pub sharpness: Sharpness,
    pub reduce_motion: bool,
    pub fullscreen: bool,
    /// No frame around the window, and menus that fade away.
    pub immersive: bool,
    /// The look and its colours, such as "mixtape/Dark".
    pub theme: String,
    pub own_theme: crate::own_theme::Own,
    /// The lights behind the screens. On by default except on a TV, which has less power.
    pub moving: Option<bool>,
    /// A silent piece of the trailer behind a title, on a computer.
    pub previews: bool,
    pub clock: bool,
    /// The language of the app, or empty for the device's.
    pub app_language: String,
    /// Glass that bends and reflects what lies behind it, traced ray by ray.
    pub rays: bool,
    /// Posters and lights colour what is around them.
    pub bounce: bool,
    /// How large the desktop shows everything, in percent.
    pub zoom: u32,
    /// What moves while a video loads.
    pub loading: crate::loading::Kind,
    pub ratings: bool,
    /// Home fills rows from what was watched and saved.
    pub personal_rows: bool,
    /// Posters of BTTTR.
    pub rated_posters: bool,
    /// Rows of Home that are switched off.
    pub hidden_rows: Vec<String>,
    pub hide_poor: bool,
    /// The largest stream to offer, in GB. 0 means any size.
    pub max_size: u32,
    pub sort_by_size: bool,
    /// Prefer streams that this connection can carry.
    pub fit_speed: bool,
    /// How far the arrows jump, in seconds.
    pub seek: u32,
    /// The share of a video, in percent, after which it counts as watched.
    pub watched_at: u32,
    pub still_watching: bool,
    /// Offer a similar film during the credits of one.
    pub suggest_film: bool,
    pub audio_language_2: String,
    pub subtitle_language_2: String,
    /// The language of a second line of subtitles, at the top.
    pub subtitle_top: String,
    /// Show what is said after going back a little.
    pub rewind_subtitles: bool,
    /// Translate subtitles on this device when a video has none in the preferred language.
    pub translate: bool,
    /// Move an add-on's subtitles to where the speech is.
    pub fit_subtitles: bool,
    pub subtitle_colour: String,
    pub subtitle_box: bool,
    /// How far subtitles are lifted from the bottom, in percent of the height.
    pub subtitle_lift: u32,
    /// Films and channels at about the same loudness.
    pub even_volume: bool,
    pub night_mode: bool,
    /// Dolby and DTS go to a receiver as they are, and other surround sound as Dolby Digital. Computers only, because
    /// Android TV finds out by itself what the receiver takes.
    pub receiver: bool,
    /// Films keep an even pace on screens whose own pace doesn't fit theirs, or get pictures filled in.
    pub smooth_motion: bool,
    /// How many pictures a second to fill a film up to. 0 leaves its frames as they are.
    pub motion_rate: u32,
    /// The viewer's own number for that, kept while another is chosen.
    pub own_rate: u32,
    /// The finest scaling and smooth colour gradients the graphics card can manage. Computers only.
    pub fine_picture: bool,
    /// Suits films and the app to what the screen can show.
    pub screen_colours: bool,
    /// Large art and a clock after some minutes without a button.
    pub resting: bool,
    /// A paused video tells what it is, in place of the controls.
    pub pause_scene: bool,
    pub loudest: u32,
    pub private: bool,
    /// Backups hold the links of add-ons and playlists too.
    pub backup_links: bool,
    /// The Nuvio account keeps the keys below, for the viewer's other devices.
    pub sync_keys: bool,
    pub tmdb_key: String,
    pub mdblist_key: String,
    pub torbox_key: String,
    pub premiumize_key: String,
    pub real_debrid_key: String,
}

impl Default for Settings {
    fn default() -> Self {
        Self {
            auto_pick: false,
            try_others: true,
            auto_next: true,
            max_quality: 0,
            torrents: false,
            audio_language: String::new(),
            subtitle_language: String::new(),
            subtitle_size: 100,
            skip_intros: false,
            find_intros: true,
            tell_updates: true,
            fit_speed: true,
            // Computers have the power for it, and it goes only as far as the graphics card keeps up.
            upscaling: if cfg!(target_os = "android") { Mode::Off } else { Mode::Maximum },
            sharpness: Sharpness::Auto,
            reduce_motion: false,
            fullscreen: false,
            immersive: true,
            theme: String::new(),
            moving: None,
            previews: true,
            clock: true,
            app_language: String::new(),
            rays: true,
            bounce: true,
            zoom: 100,
            own_theme: crate::own_theme::Own::default(),
            loading: crate::loading::Kind::Theme,
            ratings: true,
            personal_rows: true,
            rated_posters: true,
            hidden_rows: Vec::new(),
            hide_poor: false,
            max_size: 0,
            sort_by_size: false,
            seek: 10,
            watched_at: 90,
            still_watching: true,
            suggest_film: true,
            audio_language_2: String::new(),
            subtitle_language_2: String::new(),
            subtitle_top: String::new(),
            rewind_subtitles: false,
            translate: true,
            fit_subtitles: true,
            subtitle_colour: "White".into(),
            subtitle_box: false,
            subtitle_lift: 0,
            even_volume: false,
            night_mode: false,
            receiver: false,
            smooth_motion: false,
            motion_rate: 0,
            own_rate: crate::motion::FIRST_OWN,
            fine_picture: true,
            screen_colours: true,
            resting: true,
            pause_scene: true,
            loudest: 130,
            private: false,
            backup_links: false,
            sync_keys: true,
            tmdb_key: String::new(),
            mdblist_key: String::new(),
            torbox_key: String::new(),
            premiumize_key: String::new(),
            real_debrid_key: String::new(),
        }
    }
}

pub fn now() -> u64 {
    SystemTime::now().duration_since(UNIX_EPOCH).map_or(0, |time| time.as_secs())
}

/// The name of a film or episode among the marks: the title's id, then the season and number.
pub fn mark(title: &str, place: Option<(i64, i64)>) -> String {
    match place {
        Some((season, number)) => format!("{title}|{season}|{number}"),
        None => title.to_owned(),
    }
}

/// Reads a code such as "S1 E3".
pub fn place_in(code: &str) -> Option<(i64, i64)> {
    let (season, number) = code.strip_prefix('S')?.split_once(" E")?;
    Some((season.parse().ok()?, number.parse().ok()?))
}

impl Progress {
    pub fn mark(&self) -> String {
        mark(&self.title.id, place_in(&self.code))
    }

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
        let enough = f64::from(self.settings.watched_at) / 100.0;
        progress.watched = progress.duration > 0.0 && progress.position / progress.duration >= enough;
        progress.updated = now();
        // The history is of films and episodes, and goes to the account. A cloud is this user's own.
        if progress.watched && progress.title.kind != crate::cloud::KIND {
            self.marks.insert(progress.mark(), progress.updated);
            self.know(&progress.title);
        }
        self.progress.retain(|old| old.video != progress.video);
        self.progress.insert(0, progress);
        self.progress.truncate(MAX_HISTORY);
    }

    /// Keeps what the history shows of a title.
    pub fn know(&mut self, title: &Title) {
        if title.id.is_empty() || title.name.is_empty() {
            return;
        }
        let known = Title { overview: String::new(), genres: Vec::new(), ..title.clone() };
        match self.names.iter_mut().find(|old| old.id == title.id) {
            Some(old) if title.poster.is_some() || old.poster.is_none() => *old = known,
            Some(_) => {}
            None => self.names.push(known),
        }
    }

    /// Puts the episode after a finished one in Continue Watching.
    pub fn up_next(&mut self, next: Progress) {
        match self.progress.iter().position(|old| old.video == next.video) {
            Some(at) if self.progress[at].watched => {}
            Some(at) => self.progress[..=at].rotate_right(1),
            None => self.progress.insert(0, next),
        }
    }

    pub fn is_watched(&self, title: &str, place: Option<(i64, i64)>) -> bool {
        self.marks.contains_key(&mark(title, place))
    }

    /// Marks a film or episode as watched, or as not watched, which also forgets how far it was.
    pub fn set_watched(&mut self, title: &str, place: Option<(i64, i64)>, watched: bool) {
        let key = mark(title, place);
        if watched {
            self.marks.entry(key.clone()).or_insert_with(now);
            for progress in self.progress.iter_mut().filter(|progress| progress.mark() == key) {
                progress.watched = true;
            }
        } else {
            self.marks.remove(&key);
            self.progress.retain(|progress| progress.mark() != key);
        }
    }

    pub fn remember_search(&mut self, query: &str) {
        let query = query.trim();
        if query.chars().count() < 3 {
            return;
        }
        // Typing on makes the same search longer, not a new one.
        self.recent.retain(|old| !query.to_lowercase().starts_with(&old.to_lowercase()));
        self.recent.insert(0, query.to_owned());
        self.recent.truncate(MAX_RECENT);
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
    /// Counts the changes, so a sync knows whether there is something to do.
    pub saves: std::cell::Cell<u64>,
    pub data: Data,
}

impl Store {
    pub fn open(folder: &Path) -> Self {
        let file = folder.join("nuvio-max.json");
        let mut data = match fs::read(&file) {
            Ok(bytes) => serde_json::from_slice(&bytes).unwrap_or_else(|_| {
                // Keep a damaged file for repair instead of writing over it.
                let _ = fs::rename(&file, folder.join("nuvio-max.damaged.json"));
                Data::default()
            }),
            Err(_) => Data::default(),
        };
        // Versions before 0.2 kept no marks.
        for progress in data.progress.iter().filter(|progress| progress.watched) {
            data.marks.entry(progress.mark()).or_insert(progress.updated);
        }
        Self { file, saves: Default::default(), data }
    }

    pub fn save(&self) {
        self.saves.set(self.saves.get() + 1);
        if let Err(error) = replace_private(&self.file, &self.data) {
            eprintln!("Could not save: {error}");
        }
    }
}

/// Puts something in the place of a JSON file in one step, so a crash or power cut can't leave half of it.
pub fn replace_private(file: &Path, what: &impl Serialize) -> std::io::Result<()> {
    if let Some(folder) = file.parent() {
        fs::create_dir_all(folder)?;
    }
    let next = file.with_extension("json.new");
    write_private(&next, &serde_json::to_vec(what)?)?;
    fs::rename(&next, file)
}

/// Writes a file that only this user can read, because links and accounts can hold a login.
pub fn write_private(path: &Path, bytes: &[u8]) -> std::io::Result<()> {
    use std::io::Write;
    let mut options = fs::OpenOptions::new();
    options.write(true).create(true).truncate(true);
    #[cfg(unix)]
    std::os::unix::fs::OpenOptionsExt::mode(&mut options, 0o600);
    options.open(path)?.write_all(bytes)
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
    fn marks_cover_films_and_episodes() {
        let mut data = Data::default();
        data.record(Progress { code: "S1 E2".into(), ..progress("a", "a:1:2", 95.0) });
        assert!(
            data.is_watched("a", Some((1, 2))) && !data.is_watched("a", Some((1, 3))) && !data.is_watched("a", None)
        );
        data.set_watched("a", Some((1, 2)), false);
        assert!(data.progress.is_empty() && data.marks.is_empty());
        data.set_watched("b", None, true);
        assert!(data.is_watched("b", None));
    }

    #[test]
    fn a_longer_search_replaces_its_beginning() {
        let mut data = Data::default();
        for query in ["du", "dun", "dune", "alien", "Dune part"] {
            data.remember_search(query);
        }
        assert_eq!(data.recent, ["Dune part", "alien"]);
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
