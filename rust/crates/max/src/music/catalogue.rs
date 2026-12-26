//! Lists of music that need no account: Apple's charts and search, Audius, the Internet Archive and Radio Browser.
//!
//! Apple only says what exists, so its songs have to be found elsewhere. The other three play what they list.

use anyhow::{Context, Result, bail};
use reqwest::Client;
use serde_json::Value;

use super::song::{Album, Entry, Group, Kind, Song, Sound};
use crate::debrid::{form, number};
use crate::sources::fetch;

const LARGEST: usize = 8 * 1024 * 1024;
/// The name Audius and the stations see.
const NAME: &str = "NuvioMax";
/// Volunteers run these, so one of them can be away.
const RADIO: [&str; 3] = ["all.api.radio-browser.info", "de1.api.radio-browser.info", "fi1.api.radio-browser.info"];
/// Apple's numbers for the genres.
pub const GENRES: [(&str, u32); 8] = [
    ("Pop", 14),
    ("Hip-hop", 18),
    ("Rock", 21),
    ("R&B", 15),
    ("Electronic", 7),
    ("House", 1048),
    ("Jazz", 11),
    ("Classical", 5),
];
pub const STATIONS: [&str; 7] = ["news", "jazz", "classical", "rock", "electronic", "80s", "lofi"];

/// A list on a page of Music.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum List {
    TopSongs,
    TopAlbums,
    /// The place in [`GENRES`].
    Genre(usize),
    /// Free to hear: the songs of the week, albums and recordings of concerts.
    FreeSongs,
    FreeAlbums,
    Concerts,
    Podcasts,
    Books,
    FreeBooks,
    Stations,
    /// The place in [`STATIONS`].
    StationsOf(usize),
}

/// An address, or the same one at the pretend services of a test build.
fn address(host: &str, path: &str) -> String {
    match option_env!("NUVIO_MAX_MUSIC") {
        Some(base) => format!("{base}/{host}/{path}"),
        None => format!("https://{host}/{path}"),
    }
}

async fn ask(client: &Client, host: &str, path: &str) -> Result<Value> {
    let body = fetch(client, &address(host, path), LARGEST).await?;
    serde_json::from_slice(&body).context("The list can't be read")
}

fn text(value: &Value) -> Option<String> {
    let text = value.as_str().map(str::to_owned).or_else(|| number(value).map(|number| number.to_string()))?;
    let text = text.trim();
    (!text.is_empty()).then(|| text.to_owned())
}

fn rows(value: &Value) -> impl Iterator<Item = &Value> {
    value.as_array().into_iter().flatten()
}

/// Apple's covers come in any size.
fn cover(url: &Value) -> Option<String> {
    let url = url.as_str().filter(|url| url.starts_with("http"))?;
    let (folder, name) = url.rsplit_once('/')?;
    let sized = name.split_once('x').is_some_and(|(width, _)| width.parse::<u32>().is_ok());
    let end = name.rsplit('.').next().unwrap_or("jpg");
    Some(if sized { format!("{folder}/600x600bb.{end}") } else { url.to_owned() })
}

fn apple_song(id: String, title: String, artist: String, art: Option<String>) -> Song {
    Song { id: format!("apple:song:{id}"), title, artist, art, ..Song::default() }
}

fn apple_album(group: Group, id: &str, title: String, artist: String, art: Option<String>) -> Album {
    let kind = match group {
        Group::Artist => "artist",
        Group::Podcast => "podcast",
        Group::Book => "book",
        Group::Album | Group::Playlist => "album",
    };
    Album { id: format!("apple:{kind}:{id}"), group, title, artist, art }
}

/// `most-played` and `top`.
fn chart(answer: &Value, group: Option<Group>) -> Vec<Entry> {
    let read = |row: &Value| {
        let (id, title) = (text(&row["id"])?, text(&row["name"])?);
        let (artist, art) = (text(&row["artistName"]).unwrap_or_default(), cover(&row["artworkUrl100"]));
        Some(match group {
            None => Entry::Song(apple_song(id, title, artist, art)),
            Some(group) => Entry::Album(apple_album(group, &id, title, artist, art)),
        })
    };
    rows(&answer["feed"]["results"]).filter_map(read).collect()
}

/// The chart of a genre, an older feed with everything in labels.
fn genre(answer: &Value) -> Vec<Entry> {
    let entry = &answer["feed"]["entry"];
    // A single song is no list.
    let list =
        if entry.is_object() { std::slice::from_ref(entry) } else { entry.as_array().map_or(&[][..], |list| list) };
    let read = |row: &Value| {
        let art = rows(&row["im:image"]).last().and_then(|image| cover(&image["label"]));
        Some(Entry::Song(apple_song(
            text(&row["id"]["attributes"]["im:id"])?,
            text(&row["im:name"]["label"])?,
            text(&row["im:artist"]["label"]).unwrap_or_default(),
            art,
        )))
    };
    list.iter().filter_map(read).collect()
}

/// Any of the rows that Apple's search and look-up send.
fn found(row: &Value) -> Option<Entry> {
    let field = |name: &str| text(&row[name]);
    let art = cover(&row["artworkUrl100"]).or_else(|| cover(&row["artworkUrl600"]));
    let artist = field("artistName").unwrap_or_default();
    let album = |group, id: &str, name: &str| {
        Some(Entry::Album(apple_album(group, &field(id)?, field(name)?, artist.clone(), art.clone())))
    };
    match (row["wrapperType"].as_str().unwrap_or_default(), row["kind"].as_str().unwrap_or_default()) {
        ("track", "podcast") => album(Group::Podcast, "collectionId", "collectionName"),
        ("track", "song") => {
            let mut song = apple_song(field("trackId")?, field("trackName")?, artist, art);
            song.album = field("collectionName").unwrap_or_default();
            song.seconds = row["trackTimeMillis"].as_f64().unwrap_or(0.0) / 1000.0;
            Some(Entry::Song(song))
        }
        ("collection", _) => album(Group::Album, "collectionId", "collectionName"),
        ("audiobook", _) => album(Group::Book, "collectionId", "collectionName"),
        ("artist", _) => album(Group::Artist, "artistId", "artistName"),
        _ => None,
    }
}

fn audius(answer: &Value) -> Vec<Entry> {
    let read = |row: &Value| {
        if row["is_streamable"] == false || row["access"]["stream"] == false {
            return None;
        }
        let id = text(&row["id"])?;
        let sound = address("api.audius.co", &format!("v1/tracks/{id}/stream?app_name={NAME}"));
        Some(Entry::Song(Song {
            id: format!("audius:{id}"),
            title: text(&row["title"])?,
            artist: text(&row["user"]["name"]).unwrap_or_default(),
            art: text(&row["artwork"]["480x480"]).or_else(|| text(&row["artwork"]["150x150"])),
            seconds: row["duration"].as_f64().unwrap_or(0.0),
            sound: Sound::Link(sound),
            ..Song::default()
        }))
    };
    rows(&answer["data"]).filter_map(read).collect()
}

fn archive(answer: &Value, group: Group) -> Vec<Entry> {
    let first = |value: &Value| text(value).or_else(|| text(&value[0]));
    let read = |row: &Value| {
        let id = text(&row["identifier"])?;
        let artist = first(&row["creator"]).unwrap_or_default();
        let title = first(&row["title"])?;
        // "Artist - Album" says the artist twice.
        let short = title.strip_prefix(&artist).map(|rest| rest.trim_start_matches([' ', '-', ':'])).unwrap_or(&title);
        let title = if short.is_empty() || artist.is_empty() { title.clone() } else { short.to_owned() };
        let art = Some(address("archive.org", &format!("services/img/{id}")));
        Some(Entry::Album(Album { id: format!("archive:{id}"), group, title, artist, art }))
    };
    rows(&answer["response"]["docs"]).filter_map(read).collect()
}

/// The recordings of an item, each in the format that plays everywhere.
fn recordings(answer: &Value, album: &Album) -> Vec<Song> {
    const FORMATS: [&str; 5] = ["VBR MP3", "128Kbps MP3", "MP3", "64Kbps MP3", "Ogg Vorbis"];
    let item = album.id.trim_start_matches("archive:");
    let files: Vec<&Value> = rows(&answer["result"]).chain(rows(&answer["files"])).collect();
    let Some(format) = FORMATS.iter().find(|format| files.iter().any(|file| file["format"] == **format)) else {
        return Vec::new();
    };
    let mut songs: Vec<(u64, String, Song)> = Vec::new();
    for file in files.iter().filter(|file| file["format"] == *format) {
        let Some(name) = text(&file["name"]) else { continue };
        // "3", "03/12" or nothing.
        let digits: String =
            text(&file["track"]).unwrap_or_default().chars().take_while(char::is_ascii_digit).collect();
        let path = percent_encoding::utf8_percent_encode(&name, percent_encoding::NON_ALPHANUMERIC).to_string();
        let path = path.replace("%2F", "/").replace("%2E", ".");
        let length = text(&file["length"]).unwrap_or_default();
        let seconds = length.split(':').try_fold(0.0, |sum, part| Some(sum * 60.0 + part.parse::<f64>().ok()?));
        let plain = name.rsplit('/').next().unwrap_or(&name);
        let title = text(&file["title"]).unwrap_or_else(|| super::cloud::track(plain).1);
        let song = Song {
            id: format!("{}/{name}", album.id),
            kind: if album.group == Group::Book { Kind::Spoken } else { Kind::Song },
            title,
            artist: album.artist.clone(),
            album: album.title.clone(),
            art: album.art.clone(),
            seconds: seconds.unwrap_or(0.0),
            sound: Sound::Link(address("archive.org", &format!("download/{item}/{path}"))),
        };
        songs.push((digits.parse().unwrap_or(u64::MAX), name, song));
    }
    songs.sort_by(|a, b| (a.0, &a.1).cmp(&(b.0, &b.1)));
    songs.into_iter().map(|(_, _, song)| song).collect()
}

fn stations(answer: &Value) -> Vec<Entry> {
    let read = |row: &Value| {
        let link = text(&row["url_resolved"]).filter(|url| url.starts_with("https://"))?;
        let quality = number(&row["bitrate"]).filter(|rate| *rate > 0).map(|rate| format!("{rate} kbps"));
        let place = text(&row["country"]);
        Some(Entry::Song(Song {
            id: format!("radio:{}", text(&row["stationuuid"])?),
            kind: Kind::Station,
            title: text(&row["name"])?,
            artist: place.into_iter().chain(quality).collect::<Vec<_>>().join(" · "),
            art: text(&row["favicon"]).filter(|url| url.starts_with("https://")),
            sound: Sound::Link(link),
            ..Song::default()
        }))
    };
    let mut seen = std::collections::HashSet::new();
    let name = |entry: &Entry| match entry {
        Entry::Song(song) => song.title.to_lowercase(),
        Entry::Link(link) => link.title.to_lowercase(),
        _ => String::new(),
    };
    rows(answer).filter_map(read).filter(|entry| seen.insert(name(entry))).collect()
}

async fn radio(client: &Client, wanted: &[(&'static str, String)]) -> Result<Vec<Entry>> {
    let mut query = vec![
        ("limit", "60".to_owned()),
        ("hidebroken", "true".to_owned()),
        ("is_https", "true".to_owned()),
        ("order", "clickcount".to_owned()),
        ("reverse", "true".to_owned()),
    ];
    query.extend(wanted.iter().cloned());
    let path = format!("json/stations/search?{}", form(&query));
    for host in RADIO {
        if let Ok(answer) = ask(client, host, &path).await {
            return Ok(stations(&answer));
        }
    }
    bail!("The list of stations can't be reached")
}

async fn search_archive(client: &Client, query: &str, sort: &str, group: Group) -> Result<Vec<Entry>> {
    let query = form(&[
        ("q", query.to_owned()),
        ("fl[]", "identifier,title,creator".to_owned()),
        ("sort[]", sort.to_owned()),
        ("rows", "40".to_owned()),
        ("output", "json".to_owned()),
    ]);
    Ok(archive(&ask(client, "archive.org", &format!("advancedsearch.php?{query}")).await?, group))
}

pub async fn list(client: &Client, list: List) -> Result<Vec<Entry>> {
    const CHARTS: &str = "rss.marketingtools.apple.com";
    let chart_of =
        async |path: &str, group| Ok(chart(&ask(client, CHARTS, &format!("api/v2/us/{path}")).await?, group));
    match list {
        List::TopSongs => chart_of("music/most-played/50/songs.json", None).await,
        List::TopAlbums => chart_of("music/most-played/50/albums.json", Some(Group::Album)).await,
        List::Podcasts => chart_of("podcasts/top/50/podcasts.json", Some(Group::Podcast)).await,
        List::Books => chart_of("audio-books/top/50/audio-books.json", Some(Group::Book)).await,
        List::Genre(at) => {
            let path = format!("us/rss/topsongs/limit=50/genre={}/json", GENRES[at].1);
            Ok(genre(&ask(client, "itunes.apple.com", &path).await?))
        }
        List::FreeSongs => {
            Ok(audius(&ask(client, "api.audius.co", &format!("v1/tracks/trending?time=week&app_name={NAME}")).await?))
        }
        List::FreeAlbums => {
            let query = "collection:netlabels AND mediatype:audio AND licenseurl:*creativecommons*";
            search_archive(client, query, "week desc", Group::Album).await
        }
        List::Concerts => {
            search_archive(client, "collection:etree AND mediatype:etree", "week desc", Group::Album).await
        }
        List::FreeBooks => {
            search_archive(client, "collection:librivoxaudio AND mediatype:audio", "week desc", Group::Book).await
        }
        List::Stations => radio(client, &[]).await,
        List::StationsOf(at) => radio(client, &[("tag", STATIONS[at].to_owned())]).await,
    }
}

#[derive(Debug, Clone, Default)]
pub struct Found {
    pub songs: Vec<Entry>,
    pub artists: Vec<Entry>,
    pub albums: Vec<Entry>,
    pub podcasts: Vec<Entry>,
    pub books: Vec<Entry>,
    pub stations: Vec<Entry>,
    pub free: Vec<Entry>,
    /// Not one of them answered.
    pub failed: bool,
}

/// Asks everyone at once. Whoever doesn't answer is left out.
pub async fn search(client: &Client, words: &str) -> Found {
    let apple = async |name: &'static str, kind: &str, limit: u32| {
        let query = form(&[
            ("term", words.to_owned()),
            ("country", "us".to_owned()),
            (name, kind.to_owned()),
            ("limit", limit.to_string()),
        ]);
        let answer = ask(client, "itunes.apple.com", &format!("search?{query}")).await.ok()?;
        Some(rows(&answer["results"]).filter_map(found).collect::<Vec<_>>())
    };
    let free = async {
        let query = form(&[("query", words.to_owned()), ("app_name", NAME.to_owned())]);
        Some(audius(&ask(client, "api.audius.co", &format!("v1/tracks/search?{query}")).await.ok()?))
    };
    let name = [("name", words.to_owned())];
    let (songs, albums, artists, podcasts, books, free, stations) = tokio::join!(
        apple("entity", "song", 40),
        apple("entity", "album", 30),
        apple("entity", "musicArtist", 12),
        apple("entity", "podcast", 25),
        apple("media", "audiobook", 25),
        free,
        async { radio(client, &name).await.ok() },
    );
    let failed = [&songs, &albums, &artists, &podcasts, &books, &free, &stations].iter().all(|list| list.is_none());
    Found {
        songs: songs.unwrap_or_default(),
        artists: artists.unwrap_or_default(),
        albums: albums.unwrap_or_default(),
        podcasts: podcasts.unwrap_or_default(),
        books: books.unwrap_or_default(),
        stations: stations.unwrap_or_default(),
        free: free.unwrap_or_default(),
        failed,
    }
}

async fn look_up(client: &Client, id: &str, entity: &str, limit: u32) -> Result<Value> {
    let query = form(&[
        ("id", id.to_owned()),
        ("country", "us".to_owned()),
        ("entity", entity.to_owned()),
        ("limit", limit.to_string()),
    ]);
    ask(client, "itunes.apple.com", &format!("lookup?{query}")).await
}

/// The songs, episodes or chapters of something from these lists.
pub async fn songs(client: &Client, album: &Album) -> Result<Vec<Song>> {
    if let Some(id) = album.id.strip_prefix("archive:") {
        let answer = ask(client, "archive.org", &format!("metadata/{id}/files")).await?;
        return Ok(recordings(&answer, album));
    }
    let Some((kind, id)) = album.id.strip_prefix("apple:").and_then(|id| id.split_once(':')) else {
        bail!("Nobody knows this list any more")
    };
    if kind == "podcast" {
        let answer = look_up(client, id, "podcast", 1).await?;
        let feed = text(&answer["results"][0]["feedUrl"]).context("This podcast has no public feed")?;
        let feed = fetch(client, &super::feed::secure(&feed), 24 * 1024 * 1024).await?;
        let show = album.clone();
        return Ok(
            tokio::task::spawn_blocking(move || super::feed::episodes(&String::from_utf8_lossy(&feed), &show)).await?
        );
    }
    let answer = look_up(client, id, "song", 200).await?;
    let mut tracks: Vec<&Value> = rows(&answer["results"]).filter(|row| row["wrapperType"] == "track").collect();
    if kind == "album" {
        tracks.sort_by_key(|row| (number(&row["discNumber"]), number(&row["trackNumber"])));
    }
    let songs = tracks.into_iter().filter_map(found);
    Ok(songs.filter_map(|entry| if let Entry::Song(song) = entry { Some(song) } else { None }).collect())
}

/// The albums of an artist, the newest first.
pub async fn albums(client: &Client, artist: &Album) -> Vec<Entry> {
    let Some(id) = artist.id.strip_prefix("apple:artist:") else { return Vec::new() };
    let Ok(answer) = look_up(client, id, "album", 60).await else { return Vec::new() };
    let mut albums: Vec<&Value> = rows(&answer["results"]).filter(|row| row["wrapperType"] == "collection").collect();
    albums.sort_by_key(|row| std::cmp::Reverse(row["releaseDate"].as_str()));
    albums.into_iter().filter_map(found).collect()
}

/// A free reading of a book, if there is one.
pub async fn free_reading(client: &Client, book: &Album) -> Option<Vec<Song>> {
    let title = super::find::without_subtitle(&book.title).replace(['"', '(', ')', ':'], " ");
    let query = format!("collection:librivoxaudio AND mediatype:audio AND title:({title})");
    let found = search_archive(client, &query, "downloads desc", Group::Book).await.ok()?;
    let same = found.into_iter().find_map(|entry| match entry {
        Entry::Album(album) if super::find::same_book(book, &album) => Some(album),
        _ => None,
    })?;
    songs(client, &same).await.ok().filter(|songs| !songs.is_empty())
}

/// Where a song plays for free, if its artist gives it away on Audius.
pub async fn free_song(client: &Client, song: &Song) -> Option<String> {
    let query = form(&[("query", format!("{} {}", song.artist, song.title)), ("app_name", NAME.to_owned())]);
    let answer = ask(client, "api.audius.co", &format!("v1/tracks/search?{query}")).await.ok()?;
    audius(&answer).into_iter().find_map(|entry| match entry {
        Entry::Song(Song { sound: Sound::Link(link), ref title, ref artist, seconds, .. })
            if !artist.is_empty()
                && super::find::same_song(
                    song,
                    &Song { title: title.clone(), artist: artist.clone(), seconds, ..Song::default() },
                ) =>
        {
            Some(link)
        }
        _ => None,
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn covers_are_asked_for_in_a_useful_size() {
        let url = |url: &str| cover(&json!(url)).unwrap();
        assert_eq!(url("https://a.mzstatic.com/x/100x100bb.jpg"), "https://a.mzstatic.com/x/600x600bb.jpg");
        assert_eq!(url("https://a.mzstatic.com/x/170x170bb.png"), "https://a.mzstatic.com/x/600x600bb.png");
        assert_eq!(url("https://host/cover.jpg"), "https://host/cover.jpg");
    }

    #[test]
    fn reads_the_chart_of_a_genre() {
        let one = json!({ "im:name": { "label": "Song" }, "im:artist": { "label": "Someone" },
            "im:image": [{ "label": "https://h/55x55bb.png" }, { "label": "https://h/170x170bb.png" }],
            "id": { "attributes": { "im:id": "7" } } });
        assert_eq!(genre(&json!({ "feed": { "entry": one } })).len(), 1);
        let Entry::Song(song) = &genre(&json!({ "feed": { "entry": [one] } }))[0] else { panic!() };
        assert_eq!((song.id.as_str(), song.artist.as_str(), &song.sound), ("apple:song:7", "Someone", &Sound::Find));
    }

    #[test]
    fn takes_one_format_of_a_recording_and_keeps_its_order() {
        let album = Album { id: "archive:item".into(), title: "Album".into(), ..Album::default() };
        let answer = json!({ "result": [
            { "name": "b two.mp3", "format": "VBR MP3", "title": "Two", "track": "2/9", "length": "3:07" },
            { "name": "a.flac", "format": "Flac", "title": "One" },
            { "name": "10 last.mp3", "format": "VBR MP3", "track": "10" },
            { "name": "a.mp3", "format": "VBR MP3", "title": "One", "track": "1", "length": "61.5" },
        ] });
        let songs = recordings(&answer, &album);
        assert_eq!(songs.iter().map(|song| song.title.as_str()).collect::<Vec<_>>(), ["One", "Two", "last"]);
        assert_eq!((songs[0].seconds, songs[1].seconds), (61.5, 187.0));
        assert_eq!(songs[1].sound, Sound::Link("https://archive.org/download/item/b%20two.mp3".into()));
    }

    #[test]
    fn knows_what_the_search_found() {
        let podcast = json!({ "wrapperType": "track", "kind": "podcast", "collectionId": 3, "collectionName": "Show" });
        let Some(Entry::Album(album)) = found(&podcast) else { panic!() };
        assert_eq!((album.id.as_str(), album.group), ("apple:podcast:3", Group::Podcast));
        assert!(found(&json!({ "wrapperType": "track", "kind": "music-video", "trackId": 1 })).is_none());
    }

    #[test]
    fn leaves_out_songs_that_audius_does_not_play() {
        let row = |id: &str, plays: bool| json!({ "id": id, "title": id, "is_streamable": plays, "duration": 5 });
        assert_eq!(audius(&json!({ "data": [row("a", true), row("b", false)] })).len(), 1);
    }
}
