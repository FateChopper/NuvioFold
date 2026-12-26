//! Live TV: reading the user's own M3U playlists and XMLTV programme guides.
//!
//! The rules for both follow NuvioMobile-Reshaped (GPL-3.0), as the phone app's do:
//! https://github.com/DavidVamaiotu/NuvioMobile-Reshaped

use std::collections::{HashMap, HashSet};
use std::io::{BufRead, BufReader, Read, Seek, SeekFrom};
use std::time::Duration;

use anyhow::{Context, Result, bail};
use quick_xml::events::Event;
use reqwest::Client;
use serde::{Deserialize, Serialize};

use crate::portal;

/// What many providers expect from a playlist app. A playlist's own headers win over it.
pub const USER_AGENT: &str = "VLC/3.0.0 LibVLC/3.0.0";
/// Kept from one playlist, so a huge one can't use up the memory.
pub const MAX_CHANNELS: usize = 50_000;
const MAX_PLAYLIST: usize = 160 << 20;
const MAX_GUIDE: usize = 400 << 20;
/// Programmes kept in all, shared out over the channels.
const MAX_PROGRAMMES: usize = 120_000;
const AHEAD: i64 = 24 * 3600;

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Playlist {
    /// A web address or a file on this computer. It often holds a login, so it is never shown or logged.
    pub link: String,
    pub name: String,
    pub enabled: bool,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Channel {
    pub id: String,
    pub name: String,
    pub url: String,
    /// Its id in the guide, in lower case.
    pub guide: String,
    pub logo: Option<String>,
    pub group: String,
    pub headers: Vec<(String, String)>,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct Programme {
    pub start: i64,
    pub end: i64,
    pub title: String,
    #[serde(default)]
    pub about: String,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct List {
    pub channels: Vec<Channel>,
    pub guides: Vec<String>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct Guide {
    /// By guide id in lower case, in time order.
    programmes: HashMap<String, Vec<Programme>>,
    /// Guide ids by [`plain_name`], for channels whose playlist gives no usable id.
    names: HashMap<String, String>,
}

/// What stays the same for a link between runs, without giving away what it says.
pub fn fingerprint(text: &str) -> String {
    let hash = text
        .bytes()
        .fold(0xcbf2_9ce4_8422_2325u64, |hash, byte| (hash ^ u64::from(byte)).wrapping_mul(0x100_0000_01b3));
    format!("{hash:016x}")
}

fn starts(line: &str, with: &str) -> bool {
    line.get(..with.len()).is_some_and(|start| start.eq_ignore_ascii_case(with))
}

pub fn is_web(link: &str) -> bool {
    starts(link, "http://") || starts(link, "https://")
}

/// Whether a link looks like a playlist rather than an add-on.
pub fn looks_like_playlist(link: &str) -> bool {
    let link = link.trim().to_lowercase();
    let path = link.split(['?', '#']).next().unwrap_or_default();
    path.ends_with(".m3u") || path.ends_with(".m3u8") || path.ends_with("/get.php") || link.contains("type=m3u")
}

/// The `name="value"` pairs of a line, by hand because playlists can have a million lines.
fn attributes(line: &str) -> Vec<(String, &str)> {
    let mut found = Vec::new();
    let mut rest = line;
    while let Some((before, after)) = rest.split_once("=\"") {
        let Some((value, next)) = after.split_once('"') else { break };
        let name = before.rsplit(|letter: char| !(letter.is_alphanumeric() || letter == '-' || letter == '_')).next();
        found.push((name.unwrap_or_default().to_lowercase(), value.trim()));
        rest = next;
    }
    found
}

fn headers_in(text: &str, between: char, within: char) -> Vec<(String, String)> {
    let clean = |text: &str| text.trim().trim_matches('"').trim().to_owned();
    text.split(between)
        .filter_map(|pair| pair.split_once(within))
        .map(|(name, value)| (clean(name), clean(value)))
        .filter(|(name, value)| !name.is_empty() && !value.is_empty())
        .collect()
}

fn json_headers(text: &str) -> Vec<(String, String)> {
    let all: HashMap<String, serde_json::Value> = serde_json::from_str(text.trim()).unwrap_or_default();
    all.into_iter().filter_map(|(name, value)| Some((name, value.as_str()?.to_owned()))).collect()
}

/// Reads a playlist. `link` goes into the channels' ids, and `name` names the only channel of a link that is a stream.
pub fn parse(text: &str, link: &str, name: &str) -> List {
    let mut list = List::default();
    let mut known = HashSet::new();
    let (mut info, mut section) = (None::<&str>, "");
    let mut headers: Vec<(String, String)> = Vec::new();
    let id = |url: &str| fingerprint(&format!("{link}\n{url}"));
    for line in text.lines() {
        let line = line.trim_start_matches('\u{feff}').trim();
        if line.is_empty() {
            continue;
        }
        if starts(line, "#EXT-X-") {
            // The link is one stream, not a list of channels.
            let headers = vec![("User-Agent".to_owned(), USER_AGENT.to_owned())];
            let channel = Channel { id: id(link), name: name.into(), url: link.into(), headers, ..Channel::default() };
            return List { channels: vec![channel], guides: Vec::new() };
        } else if starts(line, "#EXTM3U") {
            for (name, value) in attributes(line) {
                if name == "url-tvg" || name == "x-tvg-url" {
                    let links = value.split([',', ';']).map(str::trim).filter(|link| is_web(link));
                    list.guides.extend(links.map(str::to_owned));
                }
            }
        } else if starts(line, "#EXTINF") {
            info = Some(line);
        } else if starts(line, "#EXTGRP:") {
            section = line["#EXTGRP:".len()..].trim();
        } else if starts(line, "#EXTVLCOPT:http-user-agent=") {
            headers.push(("User-Agent".into(), line["#EXTVLCOPT:http-user-agent=".len()..].trim().into()));
        } else if starts(line, "#EXTVLCOPT:http-referrer=") {
            headers.push(("Referer".into(), line["#EXTVLCOPT:http-referrer=".len()..].trim().into()));
        } else if starts(line, "#EXTHTTP:") {
            headers.extend(json_headers(&line["#EXTHTTP:".len()..]));
        } else if !line.starts_with('#') {
            let (url, inline) = line.split_once('|').unwrap_or((line, ""));
            let (info, mut own) = (info.take(), std::mem::take(&mut headers));
            own.extend(headers_in(inline, '&', '='));
            if let Some(channel) = channel(info, url.trim(), section, own, list.channels.len()) {
                let channel = Channel { id: id(&channel.url), ..channel };
                if known.insert(channel.id.clone()) {
                    list.channels.push(channel);
                }
            }
            if list.channels.len() >= MAX_CHANNELS {
                break;
            }
        }
    }
    list
}

fn channel(info: Option<&str>, url: &str, section: &str, own: Vec<(String, String)>, before: usize) -> Option<Channel> {
    let scheme = url.split_once("://")?.0.to_ascii_lowercase();
    // Films and episodes that some providers list beside the channels belong elsewhere.
    if !["http", "https", "rtsp", "rtmp", "rtmps", "udp", "rtp"].contains(&scheme.as_str())
        || url.contains("/movie/")
        || url.contains("/series/")
    {
        return None;
    }
    let info = info.unwrap_or_default();
    // The name follows the first comma outside quotes. Names and quoted attributes can hold commas too.
    let mut quoted = false;
    let comma = info
        .find(|letter| {
            quoted ^= letter == '"';
            letter == ',' && !quoted
        })
        .or_else(|| info.rfind(','));
    let (facts, title) = comma.map_or((info, ""), |at| (&info[..at], info[at + 1..].trim()));
    let facts = attributes(facts);
    let fact = |name: &str| facts.iter().find(|(known, _)| known == name).map_or("", |(_, value)| value);
    let name = [title, fact("tvg-name")].into_iter().find(|name| !name.is_empty());
    let name = name.map_or_else(|| format!("Channel {}", before + 1), str::to_owned);
    // "#### NEWS ####" only splits the list into parts.
    if name.starts_with("##") && name.ends_with("##") {
        return None;
    }
    let mut headers: Vec<(String, String)> = Vec::new();
    for (name, value) in std::iter::once(("User-Agent".to_owned(), USER_AGENT.to_owned())).chain(own) {
        headers.retain(|(known, _)| !known.eq_ignore_ascii_case(&name));
        headers.push((name, value));
    }
    let group = fact("group-title");
    Some(Channel {
        id: String::new(),
        name,
        url: url.into(),
        guide: fact("tvg-id").to_lowercase(),
        logo: Some(fact("tvg-logo")).filter(|logo| is_web(logo)).map(str::to_owned),
        group: if group.is_empty() { section } else { group }.into(),
        headers,
    })
}

/// The guide of a "get.php" link, which such servers offer beside it with the same login.
fn guide_beside(link: &str) -> Option<String> {
    let (server, query) = link.split_once("/get.php?")?;
    let login: Vec<_> =
        query.split('&').filter(|part| part.starts_with("username=") || part.starts_with("password=")).collect();
    (login.len() == 2).then(|| format!("{server}/xmltv.php?{}", login.join("&")))
}

/// A name for a new playlist: its server, or its file.
pub fn name_of(link: &str) -> String {
    if let Some(server) = portal::server(link) {
        return server;
    }
    if is_web(link) {
        let host = link.split('/').nth(2).unwrap_or_default();
        let host = host.rsplit('@').next().unwrap_or_default().split(':').next().unwrap_or_default();
        return host.trim_start_matches("www.").to_owned();
    }
    std::path::Path::new(link).file_stem().map_or_else(|| "Playlist".into(), |name| name.to_string_lossy().into_owned())
}

/// Downloads into a temporary file, because a guide can be far larger than what is kept of it.
async fn download(client: &Client, link: &str, limit: usize) -> Result<std::fs::File> {
    use std::io::Write;
    let request = client.get(link).header("User-Agent", USER_AGENT).timeout(Duration::from_secs(300));
    let mut response = request.send().await.map_err(|_| anyhow::anyhow!("The server can't be reached"))?;
    if !response.status().is_success() {
        bail!("The server answered {}", response.status().as_u16());
    }
    let mut file = tempfile::tempfile()?;
    let mut size = 0;
    while let Some(chunk) = response.chunk().await.map_err(reqwest::Error::without_url)? {
        size += chunk.len();
        if size > limit {
            bail!("It is too large");
        }
        file.write_all(&chunk)?;
    }
    file.seek(SeekFrom::Start(0))?;
    Ok(file)
}

/// Opens what may be packed with gzip.
fn unpacked(mut file: std::fs::File) -> Result<Box<dyn BufRead + Send>> {
    let mut start = [0; 2];
    let read = file.read(&mut start)?;
    file.seek(SeekFrom::Start(0))?;
    Ok(if read == 2 && start == [0x1f, 0x8b] {
        Box::new(BufReader::new(flate2::read::MultiGzDecoder::new(BufReader::new(file))))
    } else {
        Box::new(BufReader::new(file))
    })
}

pub async fn load(client: &Client, playlist: &Playlist) -> Result<List> {
    let (link, name) = (playlist.link.clone(), playlist.name.clone());
    if portal::is_login(&link) {
        return portal::load(client, &link).await;
    }
    let file = if is_web(&link) {
        download(client, &link, MAX_PLAYLIST).await?
    } else {
        std::fs::File::open(&link).context("The file can't be opened")?
    };
    tokio::task::spawn_blocking(move || {
        let mut text = Vec::new();
        unpacked(file)?.take(MAX_PLAYLIST as u64).read_to_end(&mut text)?;
        let text = String::from_utf8_lossy(&text);
        let mut list = parse(&text, &link, &name);
        if list.channels.is_empty() {
            bail!("There are no channels in it");
        }
        if list.guides.is_empty() {
            list.guides.extend(guide_beside(&link));
        }
        Ok(list)
    })
    .await?
}

/// Reads every guide of the playlists and keeps what the channels need of the next day.
pub async fn load_guide(client: &Client, links: Vec<String>, channels: Vec<(String, String)>, now: i64) -> Guide {
    let mut builder = Builder::new(channels.iter().map(|(id, name)| (id.as_str(), name.as_str())), now);
    for link in links {
        let Ok(file) = download(client, &link, MAX_GUIDE).await else { continue };
        let read = tokio::task::spawn_blocking(move || {
            // What could be read before a mistake in the file is still right.
            if let Err(error) = unpacked(file).and_then(|file| builder.read(file)) {
                eprintln!("A TV guide is damaged: {error}");
            }
            builder
        });
        match read.await {
            Ok(next) => builder = next,
            Err(_) => return Guide::default(),
        }
    }
    builder.build()
}

impl Guide {
    pub fn is_empty(&self) -> bool {
        self.programmes.is_empty()
    }

    pub fn of(&self, channel: &Channel) -> &[Programme] {
        let by_id = self.programmes.get(&channel.guide).filter(|_| !channel.guide.is_empty());
        by_id.or_else(|| self.programmes.get(self.names.get(&plain_name(&channel.name))?)).map_or(&[], Vec::as_slice)
    }

    /// What is on, and what follows.
    pub fn now(&self, channel: &Channel, now: i64) -> (Option<&Programme>, Option<&Programme>) {
        let all = self.of(channel);
        (
            all.iter().find(|programme| programme.start <= now && now < programme.end),
            all.iter().find(|programme| programme.start > now),
        )
    }
}

impl Programme {
    pub fn share(&self, now: i64) -> f32 {
        ((now - self.start) as f32 / (self.end - self.start).max(1) as f32).clamp(0.0, 1.0)
    }
}

/// Collects what the channels need while a guide is read from top to bottom.
struct Builder {
    ids: HashSet<String>,
    wanted: HashSet<String>,
    names: HashMap<String, String>,
    most: usize,
    now: i64,
    programmes: HashMap<String, Vec<Programme>>,
}

impl Builder {
    fn new<'a>(channels: impl Iterator<Item = (&'a str, &'a str)>, now: i64) -> Self {
        let (mut ids, mut wanted) = (HashSet::new(), HashSet::new());
        for (id, name) in channels {
            if !id.is_empty() {
                ids.insert(id.to_owned());
            }
            wanted.insert(plain_name(name));
        }
        let most = (MAX_PROGRAMMES / wanted.len().max(1)).clamp(4, 48);
        Self { ids, wanted, names: HashMap::new(), most, now, programmes: HashMap::new() }
    }

    fn read(&mut self, file: impl BufRead) -> Result<()> {
        #[derive(Clone, Copy, PartialEq)]
        enum In {
            Nothing,
            Name,
            Title,
            About,
        }
        let mut reader = quick_xml::Reader::from_reader(file);
        reader.config_mut().check_end_names = false;
        let mut buffer = Vec::new();
        let mut id = String::new();
        let (mut text, mut inside) = (String::new(), In::Nothing);
        let mut open: Option<Programme> = None;
        loop {
            buffer.clear();
            match reader.read_event_into(&mut buffer)? {
                Event::Eof => return Ok(()),
                Event::Start(tag) => {
                    let value = |name: &str| {
                        let found = tag.attributes().flatten().find(|pair| pair.key.as_ref() == name.as_bytes());
                        found.map(|pair| String::from_utf8_lossy(&pair.value).into_owned()).unwrap_or_default()
                    };
                    match tag.name().as_ref() {
                        b"channel" => id = plain(&value("id")).to_lowercase(),
                        b"programme" => {
                            id = plain(&value("channel")).to_lowercase();
                            let times = (time(&value("start")), time(&value("stop")));
                            open = match times {
                                (Some(start), Some(end)) if self.wants(&id, start, end) => {
                                    Some(Programme { start, end, ..Programme::default() })
                                }
                                _ => None,
                            };
                        }
                        b"display-name" => inside = In::Name,
                        b"title" if open.as_ref().is_some_and(|open| open.title.is_empty()) => inside = In::Title,
                        b"desc" if open.as_ref().is_some_and(|open| open.about.is_empty()) => inside = In::About,
                        _ => inside = In::Nothing,
                    }
                    text.clear();
                }
                Event::Text(part) if inside != In::Nothing => text.push_str(&String::from_utf8_lossy(&part)),
                Event::CData(part) if inside != In::Nothing => text.push_str(&String::from_utf8_lossy(&part)),
                Event::GeneralRef(part) if inside != In::Nothing => {
                    text.push_str(&plain(&format!("&{};", String::from_utf8_lossy(&part))));
                }
                Event::End(tag) => match tag.name().as_ref() {
                    b"display-name" => {
                        let name = plain_name(&text);
                        if self.wanted.contains(&name) && !name.is_empty() {
                            self.ids.insert(id.clone());
                            self.names.entry(name).or_insert_with(|| id.clone());
                        }
                        inside = In::Nothing;
                    }
                    b"title" | b"desc" => {
                        if let Some(open) = &mut open {
                            let words = text.split_whitespace().collect::<Vec<_>>().join(" ");
                            match inside {
                                In::Title => open.title = words,
                                In::About => open.about = words.chars().take(400).collect(),
                                _ => {}
                            }
                        }
                        inside = In::Nothing;
                    }
                    b"programme" => {
                        if let Some(programme) = open.take().filter(|programme| !programme.title.is_empty()) {
                            self.add(&id, programme);
                        }
                    }
                    _ => {}
                },
                _ => {}
            }
        }
    }

    fn wants(&self, id: &str, start: i64, end: i64) -> bool {
        end > start && end > self.now && start < self.now + AHEAD && self.ids.contains(id)
    }

    fn add(&mut self, id: &str, programme: Programme) {
        let list = self.programmes.entry(id.to_owned()).or_default();
        if list.len() >= self.most {
            // Guides are usually in time order. If not, the earliest ones stay.
            let latest = (0..list.len()).max_by_key(|at| list[*at].start).unwrap_or(0);
            if list[latest].start <= programme.start {
                return;
            }
            list.swap_remove(latest);
        }
        list.push(programme);
    }

    fn build(mut self) -> Guide {
        for list in self.programmes.values_mut() {
            list.sort_by_key(|programme| programme.start);
            // Two guides can both have the channel.
            list.dedup_by_key(|programme| programme.start);
        }
        Guide { programmes: self.programmes, names: self.names }
    }
}

/// Text with its `&amp;` and the like written out.
fn plain(text: &str) -> String {
    quick_xml::escape::unescape(text).map_or_else(|_| text.to_owned(), |text| text.into_owned())
}

/// A channel's name without case, spaces, signs or its quality, so "BBC One HD" finds "BBC One".
fn plain_name(name: &str) -> String {
    const MARKS: &[&str] = &["sd", "hd", "fhd", "uhd", "4k", "hevc", "h265", "1080p", "720p"];
    name.to_lowercase().split(|letter: char| !letter.is_alphanumeric()).filter(|word| !MARKS.contains(word)).collect()
}

/// An XMLTV time such as `20261224203000 +0100`, in UTC when it names no zone.
fn time(text: &str) -> Option<i64> {
    let text = text.trim();
    let end = text.find(|letter: char| !letter.is_ascii_digit()).unwrap_or(text.len());
    let (digits, zone) = text.split_at(end);
    if digits.len() != 12 && digits.len() != 14 {
        return None;
    }
    let padded = format!("{digits:0<14}");
    let local = chrono::NaiveDateTime::parse_from_str(&padded, "%Y%m%d%H%M%S").ok()?.and_utc().timestamp();
    let zone = zone.trim();
    let numbers: String = zone.chars().filter(char::is_ascii_digit).collect();
    let offset = match numbers.len() {
        4 => numbers[..2].parse::<i64>().ok()? * 3600 + numbers[2..].parse::<i64>().ok()? * 60,
        _ => 0,
    };
    Some(if zone.starts_with('-') { local + offset } else { local - offset })
}

#[cfg(test)]
mod tests {
    use super::*;

    const LIST: &str = r##"#EXTM3U url-tvg="http://guide.test/a.xml.gz,http://guide.test/b.xml"
#EXTINF:-1 tvg-id="One.uk" tvg-logo="http://logo.test/1.png" group-title="News, UK",One, the first
#EXTVLCOPT:http-user-agent=Special/1
http://tv.test/one.m3u8|Referer=http://ref.test/&X-Key="a"
#EXTINF:-1,#### FILMS ####
http://tv.test/heading
#EXTGRP:Sport
#EXTINF:-1 tvg-name="Two HD",
http://tv.test/two
#EXTINF:-1,A film
http://tv.test/movie/1.mp4
#EXTINF:-1,One again
http://tv.test/one.m3u8
#EXTHTTP:{"Cookie":"a=b, c"}
rtsp://tv.test/three
file:///etc/passwd
"##;

    #[test]
    fn reads_a_playlist() {
        let list = parse(LIST, "http://tv.test/list.m3u", "tv");
        assert_eq!(list.guides, ["http://guide.test/a.xml.gz", "http://guide.test/b.xml"]);
        let names: Vec<_> = list.channels.iter().map(|channel| channel.name.as_str()).collect();
        assert_eq!(names, ["One, the first", "Two HD", "Channel 3"]);
        let one = &list.channels[0];
        assert_eq!((one.guide.as_str(), one.group.as_str()), ("one.uk", "News, UK"));
        assert_eq!(one.logo.as_deref(), Some("http://logo.test/1.png"));
        let pair = |name: &str, value: &str| (name.to_owned(), value.to_owned());
        assert_eq!(
            one.headers,
            [pair("User-Agent", "Special/1"), pair("Referer", "http://ref.test/"), pair("X-Key", "a")]
        );
        assert_eq!(list.channels[1].group, "Sport");
        assert_eq!(list.channels[2].headers[1], pair("Cookie", "a=b, c"));
    }

    #[test]
    fn a_stream_is_one_channel() {
        let list = parse("#EXTM3U\n#EXT-X-VERSION:3\n#EXTINF:6,\na.ts", "http://tv.test/live.m3u8", "My stream");
        assert_eq!(list.channels.len(), 1);
        assert_eq!(list.channels[0].name, "My stream");
        assert_eq!(list.channels[0].url, "http://tv.test/live.m3u8");
    }

    #[test]
    fn reads_a_guide() {
        let now = time("20261224200000 +0000").unwrap();
        let mut builder = Builder::new([("one.uk", "One"), ("", "Two HD")].into_iter(), now);
        let guide = r#"<?xml version="1.0"?><!DOCTYPE tv SYSTEM "xmltv.dtd"><tv>
            <channel id="One.uk"><display-name>1</display-name></channel>
            <channel id="2"><display-name lang="en">Two</display-name><icon src="x"/></channel>
            <programme start="20261224193000 +0000" stop="20261224203000 +0000" channel="One.uk"><title>News &amp; more</title><desc><![CDATA[All <of> it]]></desc></programme>
            <programme start="20261224213000 +0100" stop="20261224220000 +0100" channel="One.uk"><title lang="en">Weather</title></programme>
            <programme start="20261224100000 +0000" stop="20261224110000 +0000" channel="One.uk"><title>Over</title></programme>
            <programme start="202612242000" stop="202612242100" channel="2"><title>Second</title></programme>
            <programme start="20261224200000" stop="20261224210000" channel="other"><title>Not ours</title></programme>
            </tv>"#;
        builder.read(guide.as_bytes()).unwrap();
        let guide = builder.build();
        let channel = |id: &str, name: &str| Channel { guide: id.into(), name: name.into(), ..Channel::default() };
        let one = channel("one.uk", "One");
        let (on, next) = guide.now(&one, now);
        assert_eq!(
            on.map(|on| (on.title.as_str(), on.about.as_str(), on.share(now))),
            Some(("News & more", "All <of> it", 0.5))
        );
        assert_eq!(next.map(|next| next.title.as_str()), Some("Weather"));
        assert_eq!(guide.of(&one).len(), 2);
        assert_eq!(guide.of(&channel("", "Two HD"))[0].title, "Second");
        assert_eq!(guide.programmes.len(), 2);
    }

    #[test]
    fn tells_playlists_from_add_ons() {
        assert!(looks_like_playlist("http://a.test/get.php?username=a&password=b&type=m3u_plus"));
        assert!(looks_like_playlist("https://a.test/Channels.M3U8?x=1"));
        assert!(!looks_like_playlist("https://a.test/manifest.json"));
        assert_eq!(
            guide_beside("http://a.test:80/get.php?username=u&password=p&type=m3u_plus").as_deref(),
            Some("http://a.test:80/xmltv.php?username=u&password=p")
        );
        assert_eq!(name_of("http://user:pass@www.a.test:80/get.php?x"), "a.test");
    }
}
