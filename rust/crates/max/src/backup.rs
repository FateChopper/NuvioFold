//! A backup of the settings, the library and the watch history as one file.
//!
//! Sign-ins and keys never go in. Links can hold a key of their own, so add-ons and TV playlists only go in when the
//! viewer asks for them, as in the phone app's `SettingsBackup.kt`.

use std::collections::BTreeMap;

use serde::{Deserialize, Serialize};
use serde_json::Value;

use crate::app::App;
use crate::live::Playlist;
use crate::store::{Addon, Data, Progress, Settings};
use crate::titles::Title;

const FORMAT: &str = "nuvio_max_tv_pc";
/// The phone app's own file. Only its add-on links mean something here.
const PHONE: &str = "nuvio_max_settings";
const VERSION: u32 = 1;
pub const LARGEST: usize = 16 * 1024 * 1024;
/// What the page on the phone asks the app for.
pub const SAVE: &str = "backup:save";
pub const SAVE_WITH_LINKS: &str = "backup:save-links";
pub const BRING: &str = "backup:bring:";

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct Backup {
    format: String,
    version: u32,
    settings: Settings,
    saved: Vec<Title>,
    progress: Vec<Progress>,
    marks: BTreeMap<String, u64>,
    names: Vec<Title>,
    recent: Vec<String>,
    favourite_channels: Vec<String>,
    wall: Vec<String>,
    live_guide: bool,
    addons: Vec<Addon>,
    playlists: Vec<Playlist>,
    /// From the phone's file.
    #[serde(skip_serializing)]
    addon_links: Vec<String>,
}

/// Whether an address can't hold a key or a login. Pictures of a media server and of some poster services do.
fn harmless(address: &str) -> bool {
    const HOSTS: [&str; 6] =
        ["metahub.space", "tmdb.org", "media-amazon.com", "strem.io", "thetvdb.com", "wikimedia.org"];
    reqwest::Url::parse(address).is_ok_and(|url| {
        url.query().is_none()
            && url.host_str().is_some_and(|host| {
                HOSTS
                    .iter()
                    .any(|known| host.strip_suffix(known).is_some_and(|rest| rest.is_empty() || rest.ends_with('.')))
            })
    })
}

fn plain(mut title: Title) -> Title {
    for picture in [&mut title.poster, &mut title.backdrop, &mut title.logo] {
        *picture = picture.take().filter(|address| harmless(address));
    }
    if title.poster.is_none() && title.id.starts_with("tt") && !title.id.contains(':') {
        title.poster = Some(crate::sources::imdb_poster(&title.id));
    }
    title
}

/// A copy of the settings with every key taken out.
fn without_keys(settings: &Settings) -> Settings {
    let mut settings = settings.clone();
    for key in keys(&mut settings) {
        key.clear();
    }
    settings
}

fn keys(settings: &mut Settings) -> [&mut String; 5] {
    [
        &mut settings.tmdb_key,
        &mut settings.mdblist_key,
        &mut settings.torbox_key,
        &mut settings.premiumize_key,
        &mut settings.real_debrid_key,
    ]
}

impl Backup {
    pub fn of(data: &Data, links: bool) -> Self {
        let link = |address: &str| links && !crate::servers::is_server(address);
        let mut settings = without_keys(&data.settings);
        // The key of a catalog's row starts with the address of its add-on.
        settings.hidden_rows.retain(|row| !row.contains("://") || link(row));
        Self {
            format: FORMAT.into(),
            version: VERSION,
            settings,
            saved: data.saved.iter().cloned().map(plain).collect(),
            progress: data
                .progress
                .iter()
                // Those ids hold the links to the user's own files.
                .filter(|progress| links || progress.title.kind != crate::cloud::KIND)
                .cloned()
                .map(|progress| Progress {
                    title: plain(progress.title),
                    still: progress.still.filter(|address| harmless(address)),
                    ..progress
                })
                .collect(),
            marks: data.marks.clone(),
            names: data.names.iter().cloned().map(plain).collect(),
            recent: data.recent.clone(),
            favourite_channels: data.favourite_channels.clone(),
            wall: data.wall.clone(),
            live_guide: data.live_guide,
            addons: data.addons.iter().filter(|addon| link(&addon.url)).cloned().collect(),
            playlists: if links { data.playlists.clone() } else { Vec::new() },
            addon_links: Vec::new(),
        }
    }

    pub fn text(&self) -> String {
        serde_json::to_string_pretty(self).unwrap_or_default()
    }

    pub fn read(text: &str) -> Result<Self, &'static str> {
        const STRANGE: &str = "That isn't a NUVIO MAX backup";
        let text = text.trim_start_matches('\u{feff}').trim();
        let whole: Value = serde_json::from_str(text).map_err(|_| STRANGE)?;
        let version = whole["version"].as_u64().unwrap_or(0);
        match whole["format"].as_str() {
            Some(FORMAT) if version > u64::from(VERSION) => Err("That backup is from a newer version of the app"),
            Some(FORMAT) => serde_json::from_value(whole).map_err(|_| "That backup is damaged"),
            // Its settings have other names, so only the links are taken.
            Some(PHONE) => {
                let links: Vec<String> = serde_json::from_value(whole["addon_links"].clone()).unwrap_or_default();
                if links.is_empty() {
                    return Err("A backup from the phone app only brings add-on links, and this one has none");
                }
                Ok(Self { format: PHONE.into(), addon_links: links, ..Self::default() })
            }
            _ => Err(STRANGE),
        }
    }

    /// Adds what the backup holds to what is there. Only the settings are replaced. Keys stay as they are.
    fn put(self, data: &mut Data) {
        if self.format != FORMAT {
            return;
        }
        let mut settings = self.settings;
        for (key, mine) in keys(&mut settings).into_iter().zip(keys(&mut data.settings)) {
            *key = std::mem::take(mine);
        }
        data.settings = settings;
        for title in self.saved {
            if !data.is_saved(&title) {
                data.saved.push(title);
            }
        }
        for progress in self.progress {
            match data.progress.iter_mut().find(|mine| mine.video == progress.video) {
                Some(mine) if mine.updated >= progress.updated => {}
                Some(mine) => *mine = progress,
                None => data.progress.push(progress),
            }
        }
        data.progress.sort_by_key(|progress| std::cmp::Reverse(progress.updated));
        for (mark, time) in self.marks {
            data.marks.entry(mark).or_insert(time);
        }
        for title in &self.names {
            data.know(title);
        }
        let add = |mine: &mut Vec<String>, more: Vec<String>| {
            for one in more {
                if !mine.contains(&one) {
                    mine.push(one);
                }
            }
        };
        add(&mut data.recent, self.recent);
        add(&mut data.favourite_channels, self.favourite_channels);
        if data.wall.is_empty() {
            data.wall = self.wall;
        }
        data.live_guide = self.live_guide;
        for addon in self.addons {
            if !data.addons.iter().any(|mine| mine.url == addon.url) {
                data.addons.push(addon);
            }
        }
        for playlist in self.playlists {
            if !data.playlists.iter().any(|mine| mine.link == playlist.link) {
                data.playlists.push(playlist);
            }
        }
    }
}

impl App {
    pub fn backup_text(&self, links: bool) -> String {
        Backup::of(&self.store.data, links).text()
    }

    /// Puts a backup in place and says how that went.
    pub fn bring_backup(&mut self, text: &str) -> String {
        let backup = match Backup::read(text) {
            Ok(backup) => backup,
            Err(why) => return why.to_owned(),
        };
        let links = backup.addon_links.clone();
        backup.put(&mut self.store.data);
        self.store.save();
        let still = self.store.data.settings.reduce_motion;
        self.ui(|ui| ui.set_reduce_motion(still));
        self.wear();
        self.apply_zoom();
        self.apply_light();
        self.live();
        self.reload_sources();
        match self.screen {
            crate::Screen::Settings => self.show_setting_rows(),
            crate::Screen::Addons => self.show_addon_rows(),
            _ => {}
        }
        self.show_focus();
        if links.is_empty() {
            return "Your backup is back in place".to_owned();
        }
        let many = links.len();
        for link in links {
            self.install(link, None);
        }
        format!("Adding {many} add-on{} from your phone's backup…", if many == 1 { "" } else { "s" })
    }

    /// Asks where the file should go, and writes it there.
    #[cfg(not(target_os = "android"))]
    pub fn save_backup(&mut self) {
        let text = self.backup_text(self.store.data.settings.backup_links);
        let name = format!("nuvio-max-backup-{}.json", chrono::Local::now().format("%Y-%m-%d"));
        let asked = rfd::AsyncFileDialog::new()
            .set_title("Save a backup")
            .set_file_name(name)
            .add_filter("NUVIO MAX backup", &["json"])
            .save_file();
        self.spawn(async move {
            let Some(file) = asked.await else { return };
            let written =
                tokio::task::spawn_blocking(move || crate::store::write_private(file.path(), text.as_bytes()));
            let done = matches!(written.await, Ok(Ok(())));
            crate::app::post(move |app| {
                app.toast(if done { "The backup is saved" } else { "The backup couldn't be written there" });
            });
        });
    }

    /// Asks for the file, and puts it in place.
    #[cfg(not(target_os = "android"))]
    pub fn open_backup(&mut self) {
        let asked = rfd::AsyncFileDialog::new()
            .set_title("Bring back a backup")
            .add_filter("NUVIO MAX backup", &["json"])
            .pick_file();
        self.spawn(async move {
            let Some(file) = asked.await else { return };
            let read = tokio::task::spawn_blocking(move || {
                let small = std::fs::metadata(file.path()).is_ok_and(|about| about.len() <= LARGEST as u64);
                std::fs::read_to_string(file.path()).ok().filter(|_| small)
            });
            let text = read.await.ok().flatten().unwrap_or_default();
            crate::app::post(move |app| {
                let said = app.bring_backup(&text);
                app.toast(&said);
            });
        });
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn title(id: &str, poster: &str) -> Title {
        Title { id: id.into(), name: id.into(), kind: "movie".into(), poster: Some(poster.into()), ..Title::default() }
    }

    #[test]
    fn a_backup_holds_no_keys_and_comes_back() {
        let mut data = Data::default();
        data.settings.tmdb_key = "SECRET1".into();
        data.settings.torbox_key = "SECRET2".into();
        data.settings.seek = 30;
        data.saved = vec![
            title("tt1", "http://home:32400/photo?X-Plex-Token=SECRET3"),
            title("x", "https://posters.example/SECRET4/x.jpg"),
            title("y", "https://image.tmdb.org/t/p/w500/y.jpg"),
        ];
        data.names = data.saved.clone();
        data.marks.insert("tt1".into(), 5);
        data.addons.push(Addon { url: "https://addon.example/SECRET5/manifest.json".into(), ..Addon::default() });
        data.settings.hidden_rows = vec!["coming".into(), "https://addon.example/SECRET5|movie|top".into()];
        data.playlists.push(Playlist { link: "http://tv.example/SECRET6".into(), ..Playlist::default() });
        let mut cloud = title("cloud:RealDebrid:SECRET7", "");
        cloud.kind = crate::cloud::KIND.into();
        data.progress.push(Progress { title: cloud, ..Progress::default() });
        let text = Backup::of(&data, false).text();
        assert!(!text.contains("SECRET"), "{text}");
        assert!(text.contains("\"coming\""), "{text}");
        assert!(text.contains("w500/y.jpg") && text.contains("poster/medium/tt1/"));
        let linked = Backup::of(&data, true).text();
        assert!(linked.contains("SECRET5") && linked.contains("SECRET6") && linked.contains("SECRET7"));
        assert!((1..5).all(|n| !linked.contains(&format!("SECRET{n}"))), "{linked}");

        let mut other = Data::default();
        other.settings.tmdb_key = "MINE".into();
        other.saved = vec![title("y", "https://image.tmdb.org/t/p/w500/y.jpg")];
        other.marks.insert("tt1".into(), 9);
        Backup::read(&linked).unwrap().put(&mut other);
        assert_eq!((other.settings.tmdb_key.as_str(), other.settings.seek), ("MINE", 30));
        assert_eq!((other.saved.len(), other.marks["tt1"], other.addons.len(), other.playlists.len()), (3, 9, 1, 1));
    }

    #[test]
    fn strange_files_are_refused() {
        for text in ["", "[]", "{}", r#"{"format":"else"}"#, r#"{"format":"nuvio_max_tv_pc","version":2}"#] {
            assert!(Backup::read(text).is_err(), "{text}");
        }
        let phone = r#"{"format":"nuvio_max_settings","version":1,"settings":{"a":1},"addon_links":["https://a.example/manifest.json"]}"#;
        let backup = Backup::read(phone).unwrap();
        assert_eq!(backup.addon_links.len(), 1);
        let mut data = Data::default();
        data.settings.seek = 30;
        backup.put(&mut data);
        assert_eq!(data.settings.seek, 30);
    }
}
