//! What can be listened to, and what is kept of it between runs.

use std::collections::BTreeMap;
use std::path::{Path, PathBuf};

use serde::{Deserialize, Serialize};

use crate::sites::Link;

const MAX_HISTORY: usize = 50;
const MAX_PLACES: usize = 300;

/// Where the sound of a song is.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub enum Sound {
    /// Only its name is known. It is looked for when it is due.
    #[default]
    Find,
    Link(String),
    /// A file in the user's own debrid account, such as "TorBox:torrents/7/3".
    Cloud(String),
    /// An add-on is asked for a link each time, because those run out.
    AddOn {
        addon: String,
        song: String,
    },
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
pub enum Kind {
    #[default]
    Song,
    /// An episode of a podcast or a chapter of a book. It is long, so its place is kept.
    Spoken,
    Station,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Song {
    pub id: String,
    pub kind: Kind,
    pub title: String,
    pub artist: String,
    pub album: String,
    pub art: Option<String>,
    /// Its length. 0 when nobody says.
    pub seconds: f64,
    pub sound: Sound,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
pub enum Group {
    #[default]
    Album,
    Artist,
    Podcast,
    Book,
    /// One the user made.
    Playlist,
}

/// Something that holds songs. Its id says who knows them: `apple:`, `archive:`, `cloud:`, `addon:` or `own:`.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Album {
    pub id: String,
    pub group: Group,
    pub title: String,
    pub artist: String,
    pub art: Option<String>,
}

#[derive(Debug, Clone, PartialEq)]
pub enum Entry {
    Song(Song),
    Album(Album),
    /// A page of a site, which opens instead of playing here.
    Link(Link),
}

impl Entry {
    pub fn art(&self) -> Option<&String> {
        match self {
            Self::Song(song) => song.art.as_ref(),
            Self::Album(album) => album.art.as_ref(),
            Self::Link(link) => link.art.as_ref(),
        }
    }
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct Playlist {
    pub id: String,
    pub name: String,
    pub songs: Vec<Song>,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Place {
    pub song: Song,
    pub seconds: f64,
    pub updated: u64,
}

/// Kept in a file of its own, `music.json`.
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct Kept {
    pub songs: Vec<Song>,
    pub albums: Vec<Album>,
    pub stations: Vec<Song>,
    pub playlists: Vec<Playlist>,
    /// Pages of YouTube, Twitch and Kick.
    pub sites: Vec<Link>,
    /// The latest songs that played, newest first.
    pub recent: Vec<Song>,
    /// How far podcasts and books were heard, by song.
    pub places: BTreeMap<String, Place>,
    pub addons: Vec<super::addons::AddOn>,
    /// The speed of podcasts and books, in percent.
    pub speed: u32,
    /// In percent. Only a computer has its own.
    pub volume: u32,
    /// The queue stands beside the cover instead of the lyrics.
    pub without_lyrics: bool,
    #[serde(skip)]
    file: PathBuf,
}

/// Adds something at the start, or takes it away. True when it is there now.
fn toggle<T: Clone>(list: &mut Vec<T>, item: &T, same: impl Fn(&T) -> bool) -> bool {
    let before = list.len();
    list.retain(|known| !same(known));
    if list.len() == before {
        list.insert(0, item.clone());
        return true;
    }
    false
}

impl Kept {
    pub fn open(folder: &Path) -> Self {
        let file = folder.join("music.json");
        let kept = std::fs::read(&file).ok().map(|bytes| {
            serde_json::from_slice(&bytes).unwrap_or_else(|_| {
                // Keep a damaged file for repair instead of writing over it.
                let _ = std::fs::rename(&file, folder.join("music.damaged.json"));
                Self::default()
            })
        });
        let mut kept: Self = kept.unwrap_or_default();
        if kept.speed == 0 {
            kept.speed = 100;
        }
        if kept.volume == 0 {
            kept.volume = 100;
        }
        kept.file = file;
        kept
    }

    pub fn save(&self) {
        if let Err(error) = crate::store::replace_private(&self.file, self) {
            eprintln!("Could not save the music: {error}");
        }
    }

    pub fn has(&self, song: &Song) -> bool {
        let list = if song.kind == Kind::Station { &self.stations } else { &self.songs };
        list.iter().any(|known| known.id == song.id)
    }

    pub fn toggle(&mut self, song: &Song) -> bool {
        let list = if song.kind == Kind::Station { &mut self.stations } else { &mut self.songs };
        toggle(list, song, |known| known.id == song.id)
    }

    pub fn has_album(&self, album: &Album) -> bool {
        self.albums.iter().any(|known| known.id == album.id)
    }

    pub fn toggle_album(&mut self, album: &Album) -> bool {
        toggle(&mut self.albums, album, |known| known.id == album.id)
    }

    pub fn has_site(&self, link: &Link) -> bool {
        self.sites.iter().any(|known| known.url == link.url)
    }

    pub fn toggle_site(&mut self, link: &Link) -> bool {
        toggle(&mut self.sites, link, |known| known.url == link.url)
    }

    pub fn heard(&mut self, song: &Song) {
        self.recent.retain(|known| known.id != song.id);
        self.recent.insert(0, song.clone());
        self.recent.truncate(MAX_HISTORY);
    }

    /// Keeps how far something spoken was heard, or forgets it at the end.
    pub fn mark(&mut self, song: &Song, seconds: f64, whole: f64) {
        if song.kind != Kind::Spoken {
            return;
        }
        if seconds < 5.0 || (whole > 0.0 && seconds > whole - 20.0) {
            self.places.remove(&song.id);
            return;
        }
        let song = Song { seconds: if whole > 0.0 { whole } else { song.seconds }, ..song.clone() };
        let updated = crate::store::now();
        self.places.insert(song.id.clone(), Place { song, seconds, updated });
        while self.places.len() > MAX_PLACES {
            let oldest = self.places.iter().min_by_key(|(_, place)| place.updated).map(|(id, _)| id.clone());
            self.places.remove(&oldest.expect("there are some"));
        }
    }

    /// What was begun and not finished, the latest first.
    pub fn begun(&self) -> Vec<Song> {
        let mut places: Vec<&Place> = self.places.values().collect();
        places.sort_by_key(|place| std::cmp::Reverse(place.updated));
        places.into_iter().map(|place| place.song.clone()).collect()
    }

    pub fn add_to_playlist(&mut self, id: &str, song: &Song) {
        if let Some(list) = self.playlists.iter_mut().find(|list| list.id == id) {
            list.songs.retain(|known| known.id != song.id);
            list.songs.push(song.clone());
        }
    }

    /// Makes an empty playlist with a name that isn't taken, and says its id.
    pub fn new_playlist(&mut self) -> String {
        let taken = |name: &String| self.playlists.iter().any(|list| list.name == *name);
        let name = (1..).map(|number| format!("My playlist {number}")).find(|name| !taken(name));
        let id = format!("own:{:x}", rand::random::<u64>());
        self.playlists.insert(0, Playlist { id: id.clone(), name: name.unwrap_or_default(), songs: Vec::new() });
        id
    }
}

/// "3:07", or "1:02:09".
pub fn clock(seconds: f64) -> String {
    let all = seconds.max(0.0) as u64;
    let (hours, minutes, seconds) = (all / 3600, all / 60 % 60, all % 60);
    if hours > 0 { format!("{hours}:{minutes:02}:{seconds:02}") } else { format!("{minutes}:{seconds:02}") }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn song(id: &str, kind: Kind) -> Song {
        Song { id: id.into(), kind, ..Song::default() }
    }

    #[test]
    fn stations_are_kept_apart_from_songs() {
        let mut kept = Kept::default();
        assert!(kept.toggle(&song("a", Kind::Song)) && kept.toggle(&song("b", Kind::Station)));
        assert_eq!((kept.songs.len(), kept.stations.len()), (1, 1));
        assert!(!kept.toggle(&song("a", Kind::Song)) && !kept.has(&song("a", Kind::Song)));
    }

    #[test]
    fn the_place_in_a_podcast_is_kept_until_its_end() {
        let mut kept = Kept::default();
        kept.mark(&song("a", Kind::Spoken), 60.0, 600.0);
        kept.mark(&song("b", Kind::Song), 60.0, 600.0);
        assert_eq!(kept.begun().len(), 1);
        assert_eq!(kept.begun()[0].seconds, 600.0);
        kept.mark(&song("a", Kind::Spoken), 590.0, 600.0);
        assert!(kept.begun().is_empty());
    }

    #[test]
    fn playlists_get_names_of_their_own() {
        let mut kept = Kept::default();
        let first = kept.new_playlist();
        kept.new_playlist();
        kept.add_to_playlist(&first, &song("a", Kind::Song));
        kept.add_to_playlist(&first, &song("a", Kind::Song));
        assert_eq!(kept.playlists[0].name, "My playlist 2");
        assert_eq!(kept.playlists[1].songs.len(), 1);
    }

    #[test]
    fn times_read_like_a_clock() {
        assert_eq!((clock(187.4).as_str(), clock(3729.0).as_str()), ("3:07", "1:02:09"));
    }
}
