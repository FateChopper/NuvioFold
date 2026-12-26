//! Music and audiobooks in the user's own debrid accounts.

use std::collections::BTreeMap;

use anyhow::Result;
use futures_util::future::join_all;
use reqwest::{Client, Method};
use serde_json::Value;

use super::song::{Album, Group, Kind, Song, Sound};
use crate::cloud::{LINKS, TORBOX};
use crate::debrid::{Account, Body, Service, number};
use crate::torrents::is_video;

const AUDIO: [&str; 9] = ["mp3", "flac", "m4a", "m4b", "aac", "ogg", "oga", "opus", "wav"];
/// Real-Debrid names the files of a torrent only when asked for that one.
const MOST_ASKED: usize = 25;

/// A download with something to listen to, and its songs in their order.
pub type Held = (Album, Vec<Song>);

struct File {
    name: String,
    place: String,
    size: u64,
}

fn extension(name: &str) -> String {
    name.rsplit_once('.').map(|(_, end)| end.to_ascii_lowercase()).unwrap_or_default()
}

fn is_audio(name: &str) -> bool {
    AUDIO.contains(&extension(name).as_str())
}

/// Cuts out what stands in brackets when `gone` says so.
fn without_notes(name: &str, gone: impl Fn(&str) -> bool) -> String {
    let mut out = String::new();
    let mut rest = name;
    while let Some(start) = rest.find(['[', '(', '{']) {
        let close = match rest.as_bytes()[start] {
            b'[' => ']',
            b'(' => ')',
            _ => '}',
        };
        let Some(end) = rest[start..].find(close).map(|end| start + end) else { break };
        out.push_str(&rest[..start]);
        if !gone(&rest[start..=end]) {
            out.push_str(&rest[start..=end]);
        }
        rest = &rest[end + 1..];
    }
    out.push_str(rest);
    out.split_whitespace().collect::<Vec<_>>().join(" ")
}

/// A name without what only says how it was made.
fn tidy(name: &str) -> String {
    const MADE: [&str; 11] = ["flac", "mp3", "aac", "web", "cd", "vinyl", "320", "v0", "kbps", "lossless", "24bit"];
    let spaced = if name.contains(' ') { name.to_owned() } else { name.replace('_', " ") };
    let made = |note: &str| {
        let small = note.to_lowercase();
        !note.starts_with('(') || small.split(|letter: char| !letter.is_alphanumeric()).any(|word| MADE.contains(&word))
    };
    let tidied = without_notes(&spaced, made);
    if tidied.is_empty() { name.to_owned() } else { tidied }
}

/// "1-03. Artist - Title.mp3" is number 103 and "Artist - Title".
pub fn track(file: &str) -> (Option<u32>, String) {
    let bare = if is_audio(file) { file.rsplit_once('.').map_or(file, |(bare, _)| bare) } else { file };
    let name = tidy(bare);
    let digits = |text: &str| text.bytes().take_while(u8::is_ascii_digit).count();
    let first = digits(&name);
    if first == 0 || first > 3 {
        return (None, name);
    }
    let mut value: u32 = name[..first].parse().unwrap_or(0);
    let mut rest = &name[first..];
    let second = rest.strip_prefix(['-', '.']).map(digits).filter(|length| (1..=3).contains(length));
    if let Some(length) = second.filter(|_| first <= 2) {
        value = value * 100 + rest[1..=length].parse::<u32>().unwrap_or(0);
        rest = &rest[length + 1..];
    }
    let title = rest.trim_start_matches([' ', '-', '.', ')', '_']);
    // "99 Problems" and "7 rings" are names, but nobody can tell. A number with nothing after it stays.
    if title.is_empty() || title.len() == rest.len() { (None, name) } else { (Some(value), title.to_owned()) }
}

/// Null when this is nothing to listen to: a film with its theme tune is still a film.
fn held(service: Service, id: &str, name: &str, files: Vec<File>) -> Option<Held> {
    if files.iter().any(|file| is_video(&file.name)) {
        return None;
    }
    let mut files: Vec<File> = files.into_iter().filter(|file| is_audio(&file.name)).collect();
    // Of a song that is there as MP3 and as FLAC, only the larger.
    let bare = |file: &File| file.name.rsplit_once('.').map_or(file.name.clone(), |(bare, _)| bare.to_owned());
    files.sort_by_key(|file| std::cmp::Reverse(file.size));
    let mut seen = std::collections::HashSet::new();
    files.retain(|file| seen.insert(bare(file)));
    if files.is_empty() {
        return None;
    }
    let small = name.to_lowercase();
    let book = ["audiobook", "audio book", "unabridged", "librivox"].iter().any(|word| small.contains(word))
        || files.iter().any(|file| extension(&file.name) == "m4b");
    let whole = tidy(if is_audio(name) { name.rsplit_once('.').map_or(name, |(bare, _)| bare) } else { name });
    let (artist, title) = match whole.split_once(" - ") {
        Some((artist, title)) => (artist.trim().to_owned(), title.trim().to_owned()),
        None => (String::new(), whole),
    };
    let group = if book { Group::Book } else { Group::Album };
    let album = Album { id: format!("cloud:{service:?}:{id}"), group, title, artist, art: None };
    let mut songs: Vec<(String, u32, Song)> = files
        .into_iter()
        .map(|file| {
            let (folder, base) = file.name.rsplit_once(['/', '\\']).unwrap_or(("", &file.name));
            let (number, name) = track(base);
            let (artist, title) = match name.split_once(" - ") {
                Some((artist, title)) if !book => (artist.trim().to_owned(), title.trim().to_owned()),
                _ => (album.artist.clone(), name),
            };
            let song = Song {
                id: format!("cloud:{service:?}:{}", file.place),
                kind: if book { Kind::Spoken } else { Kind::Song },
                title,
                artist,
                album: album.title.clone(),
                sound: Sound::Cloud(format!("{service:?}:{}", file.place)),
                ..Song::default()
            };
            (folder.to_lowercase(), number.unwrap_or(u32::MAX), song)
        })
        .collect();
    songs.sort_by(|a, b| (&a.0, a.1, &a.2.title).cmp(&(&b.0, b.1, &b.2.title)));
    Some((album, songs.into_iter().map(|(_, _, song)| song).collect()))
}

fn rows(value: &Value) -> impl Iterator<Item = &Value> {
    value.as_array().into_iter().flatten()
}

fn torbox(kind: &str, list: &Value) -> Vec<Held> {
    let read = |item: &Value| {
        let id = number(&item["id"])?;
        if item["download_finished"] == false {
            return None;
        }
        let files = rows(&item["files"]).filter_map(|file| {
            let name = file["name"].as_str().or_else(|| file["short_name"].as_str())?.to_owned();
            let size = number(&file["size"]).unwrap_or(0);
            Some(File { name, place: format!("{kind}/{id}/{}", number(&file["id"])?), size })
        });
        held(Service::TorBox, &format!("{kind}/{id}"), item["name"].as_str()?, files.collect())
    };
    rows(&list["data"]).filter_map(read).collect()
}

fn premiumize(list: &Value) -> Vec<Held> {
    let mut groups: BTreeMap<String, Vec<File>> = BTreeMap::new();
    for file in rows(&list["files"]) {
        let (Some(id), Some(name)) = (file["id"].as_str(), file["name"].as_str()) else { continue };
        let path = file["path"].as_str().unwrap_or(name).trim_matches('/');
        let group = path.split('/').next().unwrap_or(name).to_owned();
        let size = number(&file["size"]).unwrap_or(0);
        groups.entry(group).or_default().push(File { name: path.to_owned(), place: id.to_owned(), size });
    }
    groups.into_iter().filter_map(|(name, files)| held(Service::Premiumize, &name, &name, files)).collect()
}

fn real_debrid(torrent: &Value) -> Option<Held> {
    let chosen: Vec<&Value> = rows(&torrent["files"]).filter(|file| number(&file["selected"]) == Some(1)).collect();
    let links: Vec<&str> = rows(&torrent["links"]).filter_map(Value::as_str).collect();
    // Packed into one archive, none of them can be played.
    if chosen.len() != links.len() {
        return None;
    }
    let files = chosen.iter().zip(links).filter_map(|(file, link)| {
        let name = file["path"].as_str()?.trim_start_matches('/').to_owned();
        let size = number(&file["bytes"]).unwrap_or(0);
        Some(File { name, place: link.trim_start_matches(LINKS).to_owned(), size })
    });
    held(Service::RealDebrid, torrent["id"].as_str()?, torrent["filename"].as_str()?, files.collect())
}

async fn of_account(client: &Client, account: &Account) -> Result<Vec<Held>> {
    let get = async |path: String| account.call(client, Method::GET, &path, Body::None).await;
    match account.service {
        Service::TorBox => {
            let lists = TORBOX.map(async |kind| (kind, get(format!("{kind}/mylist?limit=1000")).await));
            let lists = join_all(lists).await;
            Ok(lists.into_iter().flat_map(|(kind, list)| torbox(kind, &list.unwrap_or_default())).collect())
        }
        Service::Premiumize => Ok(premiumize(&get("item/listall".to_owned()).await?)),
        Service::RealDebrid => {
            let list = get("torrents?limit=1000".to_owned()).await?;
            // Names of films end most of this list. What is left is asked for its files.
            let maybe = rows(&list).filter(|torrent| {
                let name = torrent["filename"].as_str().unwrap_or_default().to_lowercase();
                let film = ["1080p", "2160p", "720p", "480p", "x264", "x265", "hevc", "bluray"];
                torrent["status"] == "downloaded" && !is_video(&name) && !film.iter().any(|word| name.contains(word))
            });
            let ids: Vec<&str> = maybe.filter_map(|torrent| torrent["id"].as_str()).take(MOST_ASKED).collect();
            let mut found = Vec::new();
            for id in ids {
                found.extend(get(format!("torrents/info/{id}")).await.ok().as_ref().and_then(real_debrid));
            }
            Ok(found)
        }
    }
}

/// Everything to listen to in all accounts. One that doesn't answer is left out.
pub async fn everything(client: &Client, accounts: &[Account]) -> Vec<Held> {
    let lists = join_all(accounts.iter().map(|account| of_account(client, account))).await;
    lists.into_iter().flat_map(Result::unwrap_or_default).collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn reads_the_names_of_files() {
        let read = |name: &str| {
            let (number, title) = track(name);
            (number, title)
        };
        assert_eq!(read("03 - Slow Tide.mp3"), (Some(3), "Slow Tide".into()));
        assert_eq!(read("1-04. Mira Vale - Copper Sky [FLAC].flac"), (Some(104), "Mira Vale - Copper Sky".into()));
        assert_eq!(read("Glasshouse (Live).ogg"), (None, "Glasshouse (Live)".into()));
        assert_eq!(read("1979.mp3"), (None, "1979".into()));
        assert_eq!(read("02_night_tram.mp3"), (Some(2), "night tram".into()));
    }

    #[test]
    fn a_film_with_its_music_is_no_album() {
        let file = |name: &str, id: u64, size: u64| json!({ "id": id, "name": name, "size": size });
        let list = json!({ "data": [
            { "id": 1, "name": "A Film", "files": [file("film.mkv", 1, 9), file("theme.mp3", 2, 1)] },
            { "id": 2, "name": "Mira Vale - Night Harbour (2019) [FLAC]", "files": [
                file("A/02 Two.flac", 1, 9), file("A/01 One.flac", 2, 9), file("A/01 One.mp3", 3, 1), file("A/a.jpg", 4, 1)
            ] },
        ] });
        let held = torbox("torrents", &list);
        assert_eq!(held.len(), 1);
        let (album, songs) = &held[0];
        assert_eq!((album.artist.as_str(), album.title.as_str()), ("Mira Vale", "Night Harbour (2019)"));
        assert_eq!(songs.iter().map(|song| song.title.as_str()).collect::<Vec<_>>(), ["One", "Two"]);
        assert_eq!(songs[0].sound, Sound::Cloud("TorBox:torrents/2/2".into()));
    }
}
