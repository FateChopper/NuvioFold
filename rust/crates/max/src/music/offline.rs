//! Songs, episodes and books kept on this device, to hear without a connection.
//!
//! Only what its maker or the listener may keep, as in the phone's `AudioDownloads.kt`: files in the listener's own
//! cloud, the free recordings of the Internet Archive, and podcasts.

use std::path::{Path, PathBuf};
use std::time::Duration;

use anyhow::{Result, bail};
use serde::{Deserialize, Serialize};
use tokio::task::JoinHandle;

use super::find::Finder;
use super::song::{Album, Entry, Group, Kind, Song, Sound};
use crate::app::{App, post};
use crate::downloads::{Final, LINK_GONE, bring};

/// What the id of an album starts with when only its kept songs are meant.
pub const HERE: &str = "offline:";
const TRIES: u32 = 3;

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
enum State {
    #[default]
    Waiting,
    Done,
    Failed,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(default)]
struct Item {
    song: Song,
    /// The podcast, book or album it was taken from.
    from: Option<Album>,
    state: State,
}

/// How a song stands here. The number is in percent.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Stand {
    Away,
    Coming(u8),
    Here,
}

#[derive(Default)]
pub struct Offline {
    list: Vec<Item>,
    folder: PathBuf,
    file: PathBuf,
    /// The song on its way, and how much of it is here.
    running: Option<(String, JoinHandle<()>)>,
    percent: u8,
}

/// Whether a song may be kept. One of the catalogue may when it is in the listener's cloud, which only a look there tells.
fn may_keep(song: &Song, has_cloud: bool) -> bool {
    if song.kind == Kind::Station {
        return false;
    }
    match song.sound {
        Sound::Cloud(_) => true,
        Sound::Find => has_cloud,
        Sound::Link(_) => song.id.starts_with("podcast:") || song.id.starts_with("archive:"),
        Sound::AddOn { .. } => false,
    }
}

impl Offline {
    pub fn open(data: &Path) -> Self {
        let file = data.join("music-offline.json");
        let list = std::fs::read(&file).ok().and_then(|bytes| serde_json::from_slice(&bytes).ok());
        let mut offline = Self { list: list.unwrap_or_default(), folder: data.join("music"), file, ..Self::default() };
        let folder = offline.folder.clone();
        for item in &mut offline.list {
            // A file that is gone is fetched again, and what failed gets another chance.
            if item.state != State::Done || !place(&folder, &item.song.id).is_file() {
                item.state = State::Waiting;
            }
        }
        offline
    }

    fn save(&self) {
        // Links can hold a login.
        if let Err(error) = crate::store::replace_private(&self.file, &self.list) {
            eprintln!("The list of songs kept offline can't be saved: {error}");
        }
    }

    fn done(&self) -> impl DoubleEndedIterator<Item = &Item> {
        self.list.iter().filter(|item| item.state == State::Done)
    }

    /// The address of a kept song, for the player.
    pub fn link(&self, song: &str) -> Option<String> {
        let item = self.done().find(|item| item.song.id == song)?;
        let file = place(&self.folder, &item.song.id);
        file.is_file().then(|| reqwest::Url::from_file_path(file).ok().map(String::from)).flatten()
    }

    pub fn stand(&self, song: &str) -> Stand {
        match self.list.iter().find(|item| item.song.id == song).map(|item| item.state) {
            Some(State::Done) => Stand::Here,
            Some(State::Waiting) => {
                let runs = self.running.as_ref().is_some_and(|(running, _)| running == song);
                Stand::Coming(if runs { self.percent } else { 0 })
            }
            _ => Stand::Away,
        }
    }

    /// How a whole list stands: what is still missing of it decides.
    pub fn stand_of(&self, songs: &[Song]) -> Stand {
        let known = songs.iter().map(|song| self.stand(&song.id));
        let known: Vec<Stand> = known.filter(|stand| *stand != Stand::Away).collect();
        let here = known.iter().filter(|stand| **stand == Stand::Here).count();
        if known.is_empty() {
            Stand::Away
        } else if here == known.len() {
            Stand::Here
        } else {
            Stand::Coming((here * 100 / known.len()) as u8)
        }
    }

    /// The kept songs of an album, in its order.
    pub fn songs_of(&self, album: &str) -> Vec<Song> {
        let album = album.strip_prefix(HERE).unwrap_or(album);
        let ours = self.done().filter(|item| item.from.as_ref().is_some_and(|from| from.id == album));
        ours.map(|item| item.song.clone()).collect()
    }

    /// The podcasts or books with something here.
    pub fn albums(&self, group: Group) -> Vec<Entry> {
        let mut albums: Vec<Album> = Vec::new();
        for album in self.done().rev().filter_map(|item| item.from.as_ref()).filter(|album| album.group == group) {
            let id = format!("{HERE}{}", album.id);
            if albums.iter().all(|known| known.id != id) {
                albums.push(Album { id, ..album.clone() });
            }
        }
        albums.into_iter().map(Entry::Album).collect()
    }

    /// The kept songs, the latest first.
    pub fn songs(&self) -> Vec<Entry> {
        let songs = self.done().rev().filter(|item| item.song.kind == Kind::Song);
        songs.map(|item| Entry::Song(item.song.clone())).collect()
    }

    fn add(&mut self, song: Song, from: Option<Album>) {
        match self.list.iter_mut().find(|item| item.song.id == song.id) {
            Some(known) if known.state == State::Failed => known.state = State::Waiting,
            Some(_) => {}
            None => self.list.push(Item { song, from, state: State::Waiting }),
        }
    }

    fn remove(&mut self, song: &str) {
        if self.running.as_ref().is_some_and(|(running, _)| running == song)
            && let Some((_, task)) = self.running.take()
        {
            task.abort();
        }
        self.list.retain(|item| item.song.id != song);
        let file = place(&self.folder, song);
        let _ = std::fs::remove_file(crate::downloads::part_of(&file));
        let _ = std::fs::remove_file(file);
    }
}

/// A file of its own for each song. Its id can hold what no file may be called.
fn place(folder: &Path, song: &str) -> PathBuf {
    folder.join(crate::live::fingerprint(song))
}

async fn fetch(finder: &Finder, song: &Song, file: &Path, tell: &impl Fn(u64, u64)) -> Result<()> {
    let mut result = Ok(());
    for attempt in 0..TRIES {
        if attempt > 0 {
            tokio::time::sleep(Duration::from_secs(4 * u64::from(attempt))).await;
        }
        result = async {
            // A link can run out, so each try asks for a new one.
            let link = match song.sound {
                Sound::Find => match finder.in_cloud(song).await {
                    Some(link) => link,
                    None => bail!(Final("Only songs that are in your cloud can be kept")),
                },
                _ => finder.link(song).await?,
            };
            bring(&finder.client, &super::play::safe(link)?, file, tell).await
        }
        .await;
        match &result {
            Ok(()) => break,
            Err(error) if error.downcast_ref::<Final>().is_some_and(|error| error.0 != LINK_GONE) => break,
            Err(_) => {}
        }
    }
    result
}

impl App {
    fn has_cloud(&self) -> bool {
        !crate::debrid::accounts(&self.store.data.settings).is_empty()
    }

    pub fn may_keep_offline(&self, song: &Song) -> bool {
        may_keep(song, self.has_cloud())
    }

    /// Keeps songs on this device, one after the other.
    pub fn keep_offline(&mut self, songs: &[Song], from: Option<Album>) {
        let from = from.filter(|album| album.group != Group::Playlist);
        let wanted: Vec<Song> = songs.iter().filter(|song| self.may_keep_offline(song)).cloned().collect();
        self.toast(match wanted.len() {
            0 => "This can't be kept offline",
            1 => "Downloading it",
            _ => "Downloading them",
        });
        for song in wanted {
            self.music.offline.add(song, from.clone());
        }
        self.music.offline.save();
        self.run_offline();
        self.offline_changed();
    }

    pub fn drop_offline(&mut self, songs: &[String]) {
        for song in songs {
            self.music.offline.remove(song);
        }
        self.music.offline.save();
        self.toast("Removed from this device");
        self.run_offline();
        self.music_changed();
        self.offline_changed();
    }

    /// Fetches the next song that waits.
    pub fn run_offline(&mut self) {
        if self.music.offline.running.is_some() {
            return;
        }
        let offline = &self.music.offline;
        let Some(song) = offline.list.iter().find(|item| item.state == State::Waiting).map(|item| item.song.clone())
        else {
            return;
        };
        let (id, file) = (song.id.clone(), place(&offline.folder, &song.id));
        let finder = self.finder();
        self.music.offline.percent = 0;
        let task = self.runtime.spawn(async move {
            let tell = |done: u64, size: u64| {
                let percent = (done * 100).checked_div(size).unwrap_or(0).min(99) as u8;
                let id = song.id.clone();
                post(move |app| app.offline_moved(&id, percent));
            };
            let result = fetch(&finder, &song, &file, &tell).await;
            post(move |app| app.offline_ended(&song, result));
        });
        self.music.offline.running = Some((id, task));
    }

    fn offline_moved(&mut self, song: &str, percent: u8) {
        let offline = &mut self.music.offline;
        if offline.running.as_ref().is_some_and(|(running, _)| running == song) && offline.percent != percent {
            offline.percent = percent;
            self.offline_changed();
        }
    }

    fn offline_ended(&mut self, song: &Song, result: Result<()>) {
        let offline = &mut self.music.offline;
        // It was removed at the same moment.
        if offline.running.as_ref().is_none_or(|(running, _)| *running != song.id) {
            return;
        }
        offline.running = None;
        if let Some(item) = offline.list.iter_mut().find(|item| item.song.id == song.id) {
            item.state = if result.is_ok() { State::Done } else { State::Failed };
        }
        offline.save();
        match result {
            Ok(()) if offline.list.iter().all(|item| item.state != State::Waiting) => {
                self.toast("Ready to hear offline");
            }
            Ok(()) => {}
            Err(error) => {
                let why = error.downcast_ref::<Final>().filter(|error| error.0 != LINK_GONE);
                let why = why.map_or("Try again later", |error| error.0);
                self.toast(&format!("\u{201c}{}\u{201d} couldn't be downloaded. {why}", song.title));
            }
        }
        self.run_offline();
        // The rows of what is here have one more now.
        self.music_changed();
        self.offline_changed();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn song(id: &str, sound: Sound) -> Song {
        Song { id: id.into(), sound, ..Song::default() }
    }

    fn kept(offline: &mut Offline, song: Song, from: Option<Album>) {
        std::fs::create_dir_all(&offline.folder).unwrap();
        std::fs::write(place(&offline.folder, &song.id), b"sound").unwrap();
        offline.add(song, from);
        offline.list.last_mut().unwrap().state = State::Done;
    }

    #[test]
    fn only_what_may_be_kept() {
        let link = || Sound::Link("https://host/a.mp3".into());
        assert!(may_keep(&song("podcast:1/a", link()), false));
        assert!(may_keep(&song("archive:item/a.mp3", link()), false));
        assert!(may_keep(&song("cloud:TorBox:a", Sound::Cloud("a".into())), true));
        assert!(!may_keep(&song("audius:1", link()), true));
        assert!(!may_keep(&song("addon:a/1", Sound::AddOn { addon: "a".into(), song: "1".into() }), true));
        assert!(
            !may_keep(&song("apple:song:1", Sound::Find), false) && may_keep(&song("apple:song:1", Sound::Find), true)
        );
        assert!(!may_keep(&Song { kind: Kind::Station, ..song("archive:a", link()) }, true));
    }

    #[test]
    fn a_book_opens_from_what_is_here() {
        let folder = tempfile::tempdir().unwrap();
        let mut offline = Offline::open(folder.path());
        let book = Album { id: "archive:book".into(), group: Group::Book, ..Album::default() };
        let chapter = |id: &str| Song { kind: Kind::Spoken, ..song(id, Sound::Link(String::new())) };
        kept(&mut offline, chapter("archive:book/1"), Some(book.clone()));
        kept(&mut offline, chapter("archive:book/2"), Some(book.clone()));
        offline.add(chapter("archive:book/3"), Some(book));
        let Entry::Album(shown) = offline.albums(Group::Book).remove(0) else { panic!("it is an album") };
        assert_eq!(offline.songs_of(&shown.id).len(), 2);
        assert_eq!(offline.songs_of("archive:book").len(), 2);
        assert!(offline.link("archive:book/1").unwrap().starts_with("file://"));
        assert_eq!(offline.link("archive:book/3"), None);
        assert!(offline.albums(Group::Podcast).is_empty() && offline.songs().is_empty());
        let all: Vec<Song> = offline.list.iter().map(|item| item.song.clone()).collect();
        assert_eq!((offline.stand_of(&all), offline.stand_of(&all[..2])), (Stand::Coming(66), Stand::Here));
    }

    #[test]
    fn a_file_that_is_gone_is_fetched_again() {
        let folder = tempfile::tempdir().unwrap();
        let mut offline = Offline::open(folder.path());
        kept(&mut offline, song("archive:a", Sound::default()), None);
        kept(&mut offline, song("archive:b", Sound::default()), None);
        offline.save();
        std::fs::remove_file(place(&offline.folder, "archive:a")).unwrap();
        let mut offline = Offline::open(folder.path());
        assert_eq!((offline.stand("archive:a"), offline.stand("archive:b")), (Stand::Coming(0), Stand::Here));
        offline.remove("archive:b");
        assert!(offline.stand("archive:b") == Stand::Away && !place(&offline.folder, "archive:b").exists());
    }
}
