//! Add-ons for music, as made for the Eclipse music app: a web address that answers searches and says where a song plays.
//!
//! The user brings them. Their addresses can hold a key, so they are never shown.

use std::time::Duration;

use anyhow::{Context, Result, bail};
use reqwest::Client;
use serde::{Deserialize, Serialize};
use serde_json::Value;

use super::song::{Album, Group, Kind, Song, Sound};
use crate::debrid::form;
use crate::sources::body;

const LARGEST: usize = 4 * 1024 * 1024;
const TRIES: usize = 3;

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct AddOn {
    /// As its maker calls it. Adding the same one again replaces it.
    pub id: String,
    pub name: String,
    pub about: String,
    /// The address without "/manifest.json".
    base: String,
    /// What came after the question mark, which every request repeats.
    query: String,
    /// Whether it knows more of a song than the address its search gave.
    streams: bool,
    pub books: bool,
    pub enabled: bool,
}

pub struct Found {
    pub songs: Vec<Song>,
    pub albums: Vec<Album>,
}

fn text(value: &Value) -> Option<String> {
    let text = value.as_str().map(str::to_owned).or_else(|| value.is_number().then(|| value.to_string()))?;
    (!text.trim().is_empty()).then_some(text)
}

/// Only the web: an add-on must not name a file of this device.
fn web(value: &Value) -> Option<String> {
    text(value).filter(|url| url.starts_with("https://") || url.starts_with("http://"))
}

fn art(value: &Value) -> Option<String> {
    ["artworkURL", "artworkUrl", "image", "cover"].iter().find_map(|name| web(&value[*name]))
}

fn part(id: &str) -> String {
    percent_encoding::utf8_percent_encode(id, percent_encoding::NON_ALPHANUMERIC).to_string()
}

/// The address of the manifest that `typed` stands for, and what follows its question mark.
fn manifest_address(typed: &str) -> Option<(String, String)> {
    let typed =
        typed.trim().split('#').next().filter(|typed| !typed.is_empty() && !typed.contains(char::is_whitespace))?;
    let address = match typed.split_once("://") {
        Some(("http", _)) => typed.to_owned(),
        // Links that open another app, such as eclipse://host/manifest.json.
        Some((_, rest)) => format!("https://{rest}"),
        None => format!("https://{typed}"),
    };
    let (path, query) = address.split_once('?').unwrap_or((&address, ""));
    let base = path.trim_end_matches('/').trim_end_matches("/manifest.json");
    Some((base.to_owned(), query.to_owned()))
}

async fn ask(client: &Client, url: &str) -> Result<Value> {
    for turn in 1..=TRIES {
        let answer = client.get(url).header("Accept", "application/json").send().await;
        let answer = answer.map_err(|_| anyhow::anyhow!("The add-on can't be reached"))?;
        // It is still getting the song ready, and says so.
        if answer.status().as_u16() == 503 && turn < TRIES {
            let wait = answer.headers().get("Retry-After").and_then(|value| value.to_str().ok()?.trim().parse().ok());
            tokio::time::sleep(Duration::from_secs(wait.unwrap_or(1).clamp(1, 5))).await;
            continue;
        }
        if !answer.status().is_success() {
            bail!("The add-on answered {}", answer.status().as_u16());
        }
        return serde_json::from_slice(&body(answer, LARGEST).await?).context("The add-on's answer can't be read");
    }
    bail!("The add-on isn't ready")
}

/// Reads what is at an address that someone typed.
pub async fn read(client: &Client, typed: &str) -> Result<AddOn> {
    let (base, query) = manifest_address(typed).context("That link isn't an add-on")?;
    let address = format!("{base}/manifest.json{}{query}", if query.is_empty() { "" } else { "?" });
    let manifest = ask(client, &address).await?;
    parse(&manifest, base, query).context("That link isn't an add-on")
}

fn parse(manifest: &Value, base: String, query: String) -> Option<AddOn> {
    let list = |name: &str| manifest[name].as_array().cloned().unwrap_or_default();
    let resources: Vec<String> =
        list("resources").iter().filter_map(|entry| text(entry).or_else(|| text(&entry["name"]))).collect();
    let has = |name: &str| resources.iter().any(|known| known == name);
    let video = ["movie", "series", "tv", "channel"];
    let for_video = manifest.get("idPrefixes").is_some()
        || list("types").iter().any(|kind| kind.as_str().is_some_and(|kind| video.contains(&kind)));
    if for_video || !has("search") {
        return None;
    }
    Some(AddOn {
        id: text(&manifest["id"])?,
        name: text(&manifest["name"])?,
        about: text(&manifest["description"]).unwrap_or_default(),
        base,
        query,
        streams: has("stream"),
        books: manifest["contentType"] == "audiobook",
        enabled: true,
    })
}

impl AddOn {
    fn address(&self, path: &str, asked: &[(&'static str, String)]) -> String {
        let query = [form(asked), self.query.clone()].into_iter().filter(|part| !part.is_empty());
        let query = query.collect::<Vec<_>>().join("&");
        format!("{}/{path}{}{query}", self.base, if query.is_empty() { "" } else { "?" })
    }

    pub async fn search(&self, client: &Client, words: &str) -> Result<Found> {
        let answer = ask(client, &self.address("search", &[("q", words.to_owned())])).await?;
        let albums = |name: &str, kind: &str, group| {
            let rows = answer[name].as_array().cloned().unwrap_or_default();
            rows.iter().filter_map(|row| self.album(row, kind, group)).collect::<Vec<_>>()
        };
        let whole = if self.books { Group::Book } else { Group::Album };
        let mut found = albums("albums", "album", whole);
        found.extend(albums("artists", "artist", Group::Artist));
        found.extend(albums("playlists", "playlist", Group::Album));
        Ok(Found { songs: self.songs(&answer["tracks"], None), albums: found })
    }

    fn album(&self, row: &Value, kind: &str, group: Group) -> Option<Album> {
        Some(Album {
            id: format!("addon:{}/{kind}/{}", part(&self.id), part(&text(&row["id"])?)),
            group,
            title: text(&row["title"]).or_else(|| text(&row["name"]))?,
            artist: text(&row["artist"]).or_else(|| text(&row["creator"])).unwrap_or_default(),
            art: art(row),
        })
    }

    fn songs(&self, rows: &Value, album: Option<&Album>) -> Vec<Song> {
        let read = |row: &Value| {
            let id = text(&row["id"])?;
            let sound = if self.streams {
                Sound::AddOn { addon: self.id.clone(), song: id.clone() }
            } else {
                Sound::Link(web(&row["streamURL"])?)
            };
            let length = row["durationMs"].as_f64().map(|length| length / 1000.0);
            Some(Song {
                id: format!("addon:{}/{id}", self.id),
                kind: if self.books { Kind::Spoken } else { Kind::Song },
                title: text(&row["title"])?,
                artist: text(&row["artist"]).or_else(|| album.map(|album| album.artist.clone())).unwrap_or_default(),
                album: album.map(|album| album.title.clone()).or_else(|| text(&row["album"])).unwrap_or_default(),
                art: art(row).or_else(|| album.and_then(|album| album.art.clone())),
                seconds: length.or_else(|| row["duration"].as_f64()).unwrap_or(0.0),
                sound,
            })
        };
        rows.as_array().into_iter().flatten().filter_map(read).collect()
    }

    /// The songs of an album, an artist or a playlist of this add-on.
    pub async fn songs_of(&self, client: &Client, album: &Album) -> Result<Vec<Song>> {
        let mut parts = album.id.split('/').skip(1);
        let (Some(kind), Some(id)) = (parts.next(), parts.next()) else { bail!("This list is gone") };
        let answer = ask(client, &self.address(&format!("{kind}/{id}"), &[])).await?;
        Ok(self.songs(&answer[if kind == "artist" { "topTracks" } else { "tracks" }], Some(album)))
    }

    /// Where a song plays now.
    pub async fn link(&self, client: &Client, song: &str) -> Result<String> {
        let answer = ask(client, &self.address(&format!("stream/{}", part(song)), &[])).await?;
        if text(&answer["encrypted"]).is_some_and(|locked| locked == "true") || answer["encrypted"] == true {
            bail!("This song is locked");
        }
        web(&answer["url"]).context("The add-on doesn't have this song")
    }
}

/// The add-on that knows an album.
pub fn owner<'a>(addons: &'a [AddOn], album: &str) -> Option<&'a AddOn> {
    let name = album.strip_prefix("addon:")?.split('/').next()?;
    addons.iter().find(|addon| part(&addon.id) == name)
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn finds_the_manifest_behind_what_was_typed() {
        let at = |typed: &str| manifest_address(typed).unwrap();
        assert_eq!(at("host.com/music/manifest.json?key=1"), ("https://host.com/music".into(), "key=1".into()));
        assert_eq!(at("eclipse://host.com/manifest.json"), ("https://host.com".into(), String::new()));
        assert_eq!(at("http://192.168.1.2:80/"), ("http://192.168.1.2:80".into(), String::new()));
        assert!(manifest_address("two words").is_none());
    }

    #[test]
    fn an_add_on_for_films_is_not_one_for_music() {
        let read = |manifest: Value| parse(&manifest, "https://h".into(), "key=1".into());
        assert!(read(json!({ "id": "a", "name": "A", "resources": ["search"], "types": ["movie"] })).is_none());
        let addon = read(json!({ "id": "a b", "name": "A", "resources": ["search", { "name": "stream" }] })).unwrap();
        assert_eq!(addon.address("search", &[("q", "x y".into())]), "https://h/search?q=x+y&key=1");
        let album = addon.album(&json!({ "id": "1/2", "name": "N" }), "album", Group::Album).unwrap();
        assert_eq!(album.id, "addon:a%20b/album/1%2F2");
        assert!(owner(&[addon], &album.id).is_some());
    }
}
