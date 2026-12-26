//! The episodes of a podcast, from its maker's own feed.

use quick_xml::Reader;
use quick_xml::events::{BytesStart, Event};

use super::song::{Album, Kind, Song, Sound};

const MOST: usize = 500;

/// The hosts of podcasts all answer on encrypted addresses too.
pub fn secure(url: &str) -> String {
    let url = url.trim();
    // The pretend services of a test build have no certificate.
    if option_env!("NUVIO_MAX_MUSIC").is_some_and(|base| url.starts_with(base)) {
        return url.to_owned();
    }
    url.strip_prefix("http://").map_or_else(|| url.to_owned(), |rest| format!("https://{rest}"))
}

/// "1:02:09", "62:09" or "3729".
fn length(text: &str) -> f64 {
    text.trim().split(':').try_fold(0.0, |sum, part| Some(sum * 60.0 + part.parse::<f64>().ok()?)).unwrap_or(0.0)
}

/// "Tue, 22 Dec 2026 10:00:00 GMT" is "22 Dec 2026".
fn day(text: &str) -> String {
    let words: Vec<&str> = text.split_whitespace().collect();
    let first = words.iter().position(|word| word.bytes().all(|byte| byte.is_ascii_digit())).unwrap_or(0);
    words.get(first..first + 3).map(|words| words.join(" ")).unwrap_or_default()
}

fn attribute(tag: &BytesStart, name: &str) -> Option<String> {
    let found = tag.try_get_attribute(name).ok()??;
    Some(found.normalized_value(quick_xml::XmlVersion::Implicit1_0).ok()?.into_owned())
}

#[derive(Default)]
struct Item {
    id: String,
    title: String,
    day: String,
    seconds: f64,
    art: Option<String>,
    link: Option<String>,
}

/// The newest episodes, in the order of the feed.
pub fn episodes(feed: &str, show: &Album) -> Vec<Song> {
    let mut reader = Reader::from_str(feed);
    reader.config_mut().check_end_names = false;
    let mut songs = Vec::new();
    let mut item: Option<Item> = None;
    let mut text = String::new();
    // A feed that breaks off still has the episodes before that.
    while let Ok(event) = reader.read_event() {
        match event {
            Event::Eof => break,
            Event::Start(tag) if tag.name().as_ref() == b"item" => item = Some(Item::default()),
            Event::Start(tag) | Event::Empty(tag) => {
                text.clear();
                let Some(item) = &mut item else { continue };
                match tag.name().as_ref() {
                    b"enclosure" if !attribute(&tag, "type").is_some_and(|kind| kind.starts_with("video")) => {
                        item.link = attribute(&tag, "url").filter(|url| url.trim().starts_with("http"));
                    }
                    b"itunes:image" => item.art = attribute(&tag, "href").map(|url| secure(&url)),
                    _ => {}
                }
            }
            Event::Text(more) => text.push_str(&more.decode().unwrap_or_default()),
            Event::CData(more) => text.push_str(&String::from_utf8_lossy(&more)),
            Event::GeneralRef(name) => {
                let name = name.decode().unwrap_or_default();
                if let Ok(letter) = quick_xml::escape::unescape(&format!("&{name};")) {
                    text.push_str(&letter);
                }
            }
            Event::End(tag) => {
                if tag.name().as_ref() == b"item" {
                    if let Some(song) = item.take().and_then(|item| song(item, show)) {
                        songs.push(song);
                    }
                    if songs.len() >= MOST {
                        break;
                    }
                } else if let Some(item) = &mut item {
                    let said = text.trim();
                    match tag.name().as_ref() {
                        b"guid" => item.id = said.to_owned(),
                        b"title" => item.title = said.to_owned(),
                        b"pubDate" => item.day = day(said),
                        b"itunes:duration" => item.seconds = length(said),
                        _ => {}
                    }
                }
                text.clear();
            }
            _ => {}
        }
    }
    songs
}

fn song(item: Item, show: &Album) -> Option<Song> {
    let link = secure(&item.link?);
    let own = if item.id.is_empty() { &link } else { &item.id };
    Some(Song {
        id: format!("podcast:{}/{own}", show.id),
        kind: Kind::Spoken,
        title: Some(item.title).filter(|title| !title.is_empty())?,
        artist: show.title.clone(),
        album: item.day,
        art: item.art.or_else(|| show.art.clone()),
        seconds: item.seconds,
        sound: Sound::Link(link),
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_what_makers_of_podcasts_write() {
        let feed = r#"<rss><channel><title>Show</title><item><title><![CDATA[One & two]]></title><guid>g1</guid>
            <pubDate>Tue, 22 Dec 2026 10:00:00 GMT</pubDate><itunes:duration>1:02:09</itunes:duration>
            <enclosure url="http://host/a.mp3?x=1&amp;y=2" type="audio/mpeg" length="1"/></item>
            <item><title>Film</title><enclosure url="https://host/b.mp4" type="video/mp4"/></item>
            <item><title>Tom &amp; Ann</title><enclosure url="https://host/c.mp3" type="audio/mpeg"/></item></channel>"#;
        let songs = episodes(feed, &Album { id: "apple:podcast:7".into(), title: "Show".into(), ..Album::default() });
        assert_eq!(songs.len(), 2);
        assert_eq!((songs[0].title.as_str(), songs[0].album.as_str()), ("One & two", "22 Dec 2026"));
        assert_eq!(songs[0].seconds, 3729.0);
        assert_eq!(songs[0].sound, Sound::Link("https://host/a.mp3?x=1&y=2".into()));
        assert_eq!(songs[1].title, "Tom & Ann");
    }
}
