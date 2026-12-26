//! Searches indexers, which all speak Newznab. Their links hold the key of the account, so no error shows one.

use std::collections::{HashMap, HashSet};
use std::sync::Mutex;
use std::time::{Duration, Instant};

use anyhow::{Context, Result, anyhow, bail};
use quick_xml::Reader;
use quick_xml::events::{BytesStart, Event};
use reqwest::{Client, StatusCode, Url};
use serde::{Deserialize, Serialize};

use crate::names::{self, Wanted};

const PATIENCE: Duration = Duration::from_secs(25);
/// What an indexer can do is asked again after a day, because each question counts.
const FRESH: Duration = Duration::from_secs(24 * 3600);
/// Whole seasons are found once for all episodes watched in a row.
const SEASON_FRESH: Duration = Duration::from_secs(15 * 60);
const PAUSE: Duration = Duration::from_secs(60);
const QUOTA_PAUSE: Duration = Duration::from_secs(3600);
/// How many releases are read from one search, and on one page.
const MOST: usize = 200;
const PAGE: usize = 100;
const LARGEST_ANSWER: usize = 16 << 20;

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Indexer {
    pub name: String,
    pub url: String,
    pub key: String,
    pub enabled: bool,
}

impl Default for Indexer {
    fn default() -> Self {
        Self { name: String::new(), url: String::new(), key: String::new(), enabled: true }
    }
}

impl Indexer {
    pub fn is_ready(&self) -> bool {
        self.enabled && self.endpoint().is_some()
    }

    /// The address of its interface, which is "/api" unless the link says more.
    pub fn endpoint(&self) -> Option<Url> {
        let typed = self.url.trim();
        let typed = if typed.contains("://") { typed.to_owned() } else { format!("https://{typed}") };
        let mut url = Url::parse(&typed).ok().filter(|url| matches!(url.scheme(), "http" | "https"))?;
        url.host_str().filter(|host| !host.is_empty())?;
        url.set_fragment(None);
        let path = url.path().trim_end_matches('/').to_owned();
        let whole = path.ends_with("/api") || path.ends_with(".php");
        url.set_path(&if whole { path } else { format!("{path}/api") });
        Some(url)
    }

    /// What to call it: its name, or its server.
    pub fn label(&self) -> String {
        if !self.name.trim().is_empty() {
            return self.name.trim().to_owned();
        }
        self.endpoint().and_then(|url| url.host_str().map(str::to_owned)).unwrap_or_default()
    }

    fn ask(&self, what: &[(&str, String)]) -> Result<Url> {
        let mut url = self.endpoint().context("Its link is wrong")?;
        url.query_pairs_mut().append_pair("apikey", self.key.trim()).append_pair("o", "xml");
        url.query_pairs_mut().extend_pairs(what);
        Ok(url)
    }
}

#[derive(Debug, Clone, Default, PartialEq)]
pub struct Release {
    pub name: String,
    pub link: String,
    pub bytes: u64,
    /// When it was posted, in seconds since 1970.
    pub posted: Option<i64>,
    pub indexer: String,
}

#[derive(Debug, Clone, PartialEq)]
struct Abilities {
    film: HashSet<String>,
    series: HashSet<String>,
    page: usize,
}

/// What an answer says when it is no list.
#[derive(Debug, Clone, Copy, PartialEq)]
enum Refusal {
    Key,
    Quota,
    /// It can't search like this.
    Search,
    Other,
}

impl std::fmt::Display for Refusal {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(match self {
            Self::Key => "The indexer refused the key",
            Self::Quota => "The indexer has reached its limit for now",
            Self::Search => "The indexer can't search like this",
            Self::Other => "The indexer gave no answer that can be read",
        })
    }
}

impl std::error::Error for Refusal {}

fn is(error: &anyhow::Error, refusal: Refusal) -> bool {
    error.downcast_ref::<Refusal>() == Some(&refusal)
}

/// What indexers said before.
#[derive(Default)]
pub struct Indexers {
    known: Mutex<HashMap<String, (Instant, Abilities)>>,
    /// Those that reached their limit are left alone until then.
    paused: Mutex<HashMap<String, Instant>>,
    seasons: Mutex<HashMap<String, (Instant, Vec<Release>)>>,
}

impl Indexers {
    /// Asks all of them. Gives what fits, each release once, and what went wrong.
    pub async fn search(&self, client: &Client, all: &[Indexer], wanted: &Wanted) -> (Vec<Release>, Vec<String>) {
        let asked = all.iter().filter(|indexer| indexer.is_ready());
        let asked = asked.map(async |indexer| (indexer.label(), self.search_one(client, indexer, wanted).await));
        let (mut found, mut problems) = (Vec::new(), Vec::new());
        let mut seen = HashSet::new();
        for (label, answer) in futures_util::future::join_all(asked).await {
            match answer {
                // Indexers write the gaps in names differently.
                Ok(releases) => found.extend(
                    releases
                        .into_iter()
                        .filter(|release| seen.insert((names::words(&release.name, true), release.bytes >> 26))),
                ),
                Err(error) => problems.push(format!("{label}: {error}")),
            }
        }
        (found, problems)
    }

    async fn search_one(&self, client: &Client, indexer: &Indexer, wanted: &Wanted) -> Result<Vec<Release>> {
        let can = self.abilities(client, indexer, false).await?;
        let by_title = Wanted { imdb: None, tmdb: None, ..wanted.clone() };
        let mut found = Vec::new();
        if let Some(query) = query(wanted, &can, false).filter(is_by_id) {
            let season = async {
                match self::query(wanted, &can, true) {
                    Some(query) => self.season(client, indexer, &can, &query).await,
                    None => Ok(Vec::new()),
                }
            };
            let (one, season) = futures_util::future::join(self.pages(client, indexer, &can, &query), season).await;
            // One of the two is enough.
            let season = match (&one, season) {
                (Err(_), Err(error)) => return Err(error),
                (_, season) => season.unwrap_or_default(),
            };
            found.extend(
                one.unwrap_or_default().into_iter().filter(|release| names::fits(&release.name, wanted, true, false)),
            );
            found.extend(season.into_iter().filter(|release| names::fits(&release.name, wanted, true, true)));
        }
        if found.is_empty()
            && let Some(query) = query(&by_title, &can, false)
        {
            let all = self.pages(client, indexer, &can, &query).await?;
            found = all.into_iter().filter(|release| names::fits(&release.name, wanted, false, true)).collect();
        }
        let mut seen = HashSet::new();
        found.retain(|release| seen.insert(release.link.clone()));
        Ok(found)
    }

    /// Whether an indexer answers and takes the key.
    pub async fn check(&self, client: &Client, indexer: &Indexer) -> Result<()> {
        self.abilities(client, indexer, true).await?;
        let url = indexer.ask(&[("t", "search".into()), ("limit", "1".into())])?;
        match self.get(client, indexer, url, true).await.and_then(|text| read(&text, &indexer.label())) {
            Err(error) if !is(&error, Refusal::Search) => Err(error),
            _ => Ok(()),
        }
    }

    async fn abilities(&self, client: &Client, indexer: &Indexer, again: bool) -> Result<Abilities> {
        let url = indexer.ask(&[("t", "caps".into())])?;
        let key = url.to_string();
        let known = self.known.lock().unwrap().get(&key).cloned();
        if let Some((_, known)) = known.as_ref().filter(|(when, _)| !again && when.elapsed() < FRESH) {
            return Ok(known.clone());
        }
        match self.get(client, indexer, url, again).await.and_then(|text| abilities(&text)) {
            Ok(can) => {
                self.known.lock().unwrap().insert(key, (Instant::now(), can.clone()));
                Ok(can)
            }
            // What it could do yesterday says more than nothing.
            Err(error) => known.filter(|_| !again).map(|(_, known)| known).ok_or(error),
        }
    }

    async fn season(&self, client: &Client, indexer: &Indexer, can: &Abilities, query: &Query) -> Result<Vec<Release>> {
        let key = indexer.ask(query)?.to_string();
        if let Some((when, known)) = self.seasons.lock().unwrap().get(&key)
            && when.elapsed() < SEASON_FRESH
        {
            return Ok(known.clone());
        }
        let found = match self.pages(client, indexer, can, query).await {
            Err(error) if is(&error, Refusal::Search) => Vec::new(),
            found => found?,
        };
        let mut seasons = self.seasons.lock().unwrap();
        seasons.retain(|_, (when, _)| when.elapsed() < SEASON_FRESH);
        seasons.insert(key, (Instant::now(), found.clone()));
        Ok(found)
    }

    async fn pages(&self, client: &Client, indexer: &Indexer, can: &Abilities, query: &Query) -> Result<Vec<Release>> {
        let mut found: Vec<Release> = Vec::new();
        let mut at = 0;
        while at < MOST {
            let mut query = query.clone();
            query.extend([("limit", can.page.to_string()), ("offset", at.to_string())]);
            let page = self.get(client, indexer, indexer.ask(&query)?, false).await;
            let page = match page.and_then(|text| read(&text, &indexer.label())) {
                Err(error) if at == 0 => return Err(error),
                Err(_) => break,
                Ok(page) => page,
            };
            let before = found.len();
            for release in page.releases {
                if !found.iter().any(|known| known.link == release.link) {
                    found.push(release);
                }
            }
            at += can.page;
            // Some give the same page again and again.
            let more = page.total.map_or(page.items >= can.page, |total| at < total);
            if !more || page.items == 0 || found.len() == before {
                break;
            }
        }
        Ok(found)
    }

    async fn get(&self, client: &Client, indexer: &Indexer, url: Url, always: bool) -> Result<String> {
        let place = format!("{}{}", indexer.url, indexer.key);
        let paused = self.paused.lock().unwrap().get(&place).is_some_and(|until| *until > Instant::now());
        if paused && !always {
            bail!(Refusal::Quota);
        }
        let answer = self.answer(client, url).await;
        let pause = match &answer {
            Err(error) if is(error, Refusal::Quota) => Some(QUOTA_PAUSE),
            Ok((StatusCode::TOO_MANY_REQUESTS, _)) => Some(PAUSE),
            _ => None,
        };
        match pause {
            Some(pause) => self.paused.lock().unwrap().insert(place, Instant::now() + pause),
            None => self.paused.lock().unwrap().remove(&place),
        };
        match answer? {
            (StatusCode::TOO_MANY_REQUESTS, _) => bail!(Refusal::Quota),
            (StatusCode::UNAUTHORIZED | StatusCode::FORBIDDEN, _) => bail!(Refusal::Key),
            (status, _) if !status.is_success() => bail!("The indexer answered with the error {}", status.as_u16()),
            (_, text) => Ok(text),
        }
    }

    async fn answer(&self, client: &Client, url: Url) -> Result<(StatusCode, String)> {
        let lost = |_| anyhow!("The indexer didn't answer");
        let mut answer = client.get(url).timeout(PATIENCE).send().await.map_err(lost)?;
        let status = answer.status();
        let mut bytes = Vec::new();
        while let Some(more) = answer.chunk().await.map_err(lost)? {
            bytes.extend_from_slice(&more);
            if bytes.len() > LARGEST_ANSWER {
                bail!(Refusal::Other);
            }
        }
        let text = String::from_utf8_lossy(&bytes).into_owned();
        // Its own words say more than the number.
        if let Some(refusal) = refusal(&text) {
            bail!(refusal);
        }
        Ok((status, text))
    }
}

type Query = Vec<(&'static str, String)>;

fn is_by_id(query: &Query) -> bool {
    query.iter().any(|(name, _)| matches!(*name, "imdbid" | "tmdbid"))
}

/// What to ask for this title. With `whole` it is the season instead of the episode.
fn query(wanted: &Wanted, can: &Abilities, whole: bool) -> Option<Query> {
    let series = wanted.episode.is_some();
    let takes = if series { &can.series } else { &can.film };
    let numbered = takes.contains("season") && takes.contains("ep");
    let id = [("imdbid", &wanted.imdb), ("tmdbid", &wanted.tmdb)].into_iter().find_map(|(name, id)| {
        let id = id.as_ref().filter(|_| takes.contains(name) && (!series || numbered))?;
        Some((name, id.trim_start_matches("tt").to_owned()))
    });
    let mut query: Query = Vec::new();
    match (id, wanted.episode) {
        (Some(id), episode) => {
            query.extend([("t", if series { "tvsearch" } else { "movie" }.to_owned()), id]);
            if let Some((season, number)) = episode {
                query.push(("season", season.to_string()));
                if !whole {
                    query.push(("ep", number.to_string()));
                }
            } else if whole {
                return None;
            }
        }
        // Words find too much for a whole season.
        (None, _) if whole => return None,
        (None, episode) => {
            let mut words = names::words(wanted.title.as_ref()?, true).join(" ");
            if words.is_empty() {
                return None;
            }
            match (episode, wanted.year) {
                (Some((season, number)), _) => words.push_str(&format!(" S{season:02}E{number:02}")),
                (None, Some(year)) => words.push_str(&format!(" {year}")),
                _ => {}
            }
            query.extend([("t", "search".to_owned()), ("q", words)]);
        }
    }
    query.push(("cat", if series { "5000" } else { "2000" }.to_owned()));
    Some(query)
}

fn attribute(element: &BytesStart, name: &str) -> Option<String> {
    let mut all = element.attributes();
    let mut all = all.with_checks(false).flatten();
    let found = all.find(|found| found.key.local_name().as_ref().eq_ignore_ascii_case(name.as_bytes()))?;
    let raw = String::from_utf8_lossy(&found.value).into_owned();
    Some(quick_xml::escape::unescape(&raw).map_or(raw.clone(), |text| text.into_owned()))
}

fn refusal(xml: &str) -> Option<Refusal> {
    let mut reader = Reader::from_str(xml);
    loop {
        match reader.read_event().ok()? {
            Event::Start(element) | Event::Empty(element) => {
                if element.local_name().as_ref() != b"error" {
                    return None;
                }
                let code: u32 = attribute(&element, "code").and_then(|code| code.parse().ok()).unwrap_or(0);
                return Some(match code {
                    100..=102 => Refusal::Key,
                    429 | 500 | 501 => Refusal::Quota,
                    200..=203 => Refusal::Search,
                    _ => Refusal::Other,
                });
            }
            Event::Eof => return None,
            _ => {}
        }
    }
}

fn abilities(xml: &str) -> Result<Abilities> {
    let mut can = Abilities { film: HashSet::new(), series: HashSet::new(), page: PAGE };
    let mut reader = Reader::from_str(xml);
    let mut known = false;
    loop {
        match reader.read_event().map_err(|_| Refusal::Other)? {
            Event::Start(element) | Event::Empty(element) => {
                let takes = || -> HashSet<String> {
                    let there = attribute(&element, "available").as_deref() == Some("yes");
                    let list = attribute(&element, "supportedParams").filter(|_| there).unwrap_or_default();
                    list.split(',').map(|name| name.trim().to_lowercase()).filter(|name| !name.is_empty()).collect()
                };
                match element.local_name().as_ref() {
                    b"caps" => known = true,
                    b"movie-search" => can.film = takes(),
                    b"tv-search" => can.series = takes(),
                    b"limits" => {
                        let most = attribute(&element, "max").and_then(|most| most.parse().ok());
                        can.page = most.unwrap_or(PAGE).clamp(1, PAGE);
                    }
                    _ => {}
                }
            }
            Event::Eof => break,
            _ => {}
        }
    }
    known.then_some(can).ok_or_else(|| Refusal::Other.into())
}

#[derive(Debug, Default)]
struct Page {
    releases: Vec<Release>,
    total: Option<usize>,
    items: usize,
}

#[derive(Default)]
struct Item {
    release: Release,
    link: String,
    date: String,
    locked: bool,
    enclosed: bool,
}

fn date(text: &str) -> Option<i64> {
    let text = text.trim();
    chrono::DateTime::parse_from_rfc2822(text)
        .or_else(|_| chrono::DateTime::parse_from_rfc3339(text))
        .ok()
        .map(|date| date.timestamp())
        .filter(|date| *date > 0)
}

fn read(xml: &str, indexer: &str) -> Result<Page> {
    let mut reader = Reader::from_str(xml);
    let mut page = Page::default();
    let mut item: Option<Item> = None;
    let (mut tag, mut words, mut known) = (Vec::new(), String::new(), false);
    loop {
        let event = reader.read_event().map_err(|_| Refusal::Other)?;
        let whole = matches!(event, Event::Empty(_));
        match event {
            Event::Start(element) | Event::Empty(element) => {
                tag = element.local_name().as_ref().to_vec();
                words.clear();
                match (&*tag, &mut item) {
                    (b"rss", _) => known = true,
                    (b"response", _) => {
                        page.total = attribute(&element, "total").and_then(|total| total.parse().ok());
                    }
                    (b"item", _) if !whole => item = Some(Item::default()),
                    (b"attr", Some(item)) => {
                        let value = attribute(&element, "value").unwrap_or_default();
                        match attribute(&element, "name").unwrap_or_default().to_lowercase().as_str() {
                            "size" => item.release.bytes = value.parse().unwrap_or(item.release.bytes),
                            "usenetdate" => item.release.posted = date(&value),
                            "password" => {
                                item.locked = matches!(value.to_lowercase().as_str(), "1" | "2" | "true" | "yes")
                            }
                            _ => {}
                        }
                    }
                    (b"enclosure", Some(item)) => {
                        item.enclosed = true;
                        if attribute(&element, "type").is_some_and(|kind| kind.to_lowercase().contains("nzb")) {
                            item.release.link = attribute(&element, "url").unwrap_or_default();
                            if item.release.bytes == 0 {
                                let length = attribute(&element, "length").and_then(|length| length.parse().ok());
                                item.release.bytes = length.unwrap_or(0);
                            }
                        }
                    }
                    _ => {}
                }
            }
            Event::Text(text) => words.push_str(&text.decode().unwrap_or_default()),
            Event::CData(text) => words.push_str(&text.decode().unwrap_or_default()),
            Event::GeneralRef(name) => {
                let name = String::from_utf8_lossy(&name).into_owned();
                let whole = format!("&{name};");
                words.push_str(&quick_xml::escape::unescape(&whole).unwrap_or_default());
            }
            Event::End(element) => {
                if element.local_name().as_ref() == b"item" {
                    page.items += 1;
                    page.releases.extend(item.take().and_then(|item| finish(item, indexer)));
                } else if let Some(item) = item.as_mut().filter(|_| element.local_name().as_ref() == tag) {
                    let text = std::mem::take(&mut words).trim().to_owned();
                    match &*tag {
                        b"title" => item.release.name = text,
                        b"link" => item.link = text,
                        b"pubDate" => item.date = text,
                        _ => {}
                    }
                }
                tag.clear();
            }
            Event::Eof => break,
            _ => {}
        }
    }
    known.then_some(page).ok_or_else(|| Refusal::Other.into())
}

fn finish(item: Item, indexer: &str) -> Option<Release> {
    let mut release = item.release;
    if release.link.is_empty() && !item.enclosed {
        release.link = item.link;
    }
    release.posted = release.posted.or_else(|| date(&item.date));
    release.indexer = indexer.to_owned();
    let good = release.link.starts_with("http://") || release.link.starts_with("https://");
    (good && !item.locked && !release.name.is_empty()).then_some(release)
}

#[cfg(test)]
mod tests {
    use super::*;

    const CAPS: &str = r#"<?xml version="1.0"?><caps><limits max="50" default="50"/><searching>
        <search available="yes" supportedParams="q"/><tv-search available="yes" supportedParams="q,imdbid,season,ep"/>
        <movie-search available="yes" supportedParams="q,imdbid"/></searching></caps>"#;

    fn film() -> Wanted {
        Wanted {
            imdb: Some("tt0133093".into()),
            title: Some("The Matrix".into()),
            year: Some(1999),
            ..Wanted::default()
        }
    }

    #[test]
    fn links_become_endpoints() {
        let of = |url: &str| Indexer { url: url.into(), ..Indexer::default() }.endpoint().map(|url| url.to_string());
        assert_eq!(of("indexer.example").as_deref(), Some("https://indexer.example/api"));
        assert_eq!(of("http://a.example/sub/").as_deref(), Some("http://a.example/sub/api"));
        assert_eq!(of("https://a.example/api").as_deref(), Some("https://a.example/api"));
        assert_eq!(of("ftp://a.example"), None);
    }

    #[test]
    fn questions_suit_the_indexer() {
        let can = abilities(CAPS).unwrap();
        assert_eq!(can.page, 50);
        let asked = query(&film(), &can, false).unwrap();
        assert!(asked.contains(&("imdbid", "0133093".into())) && asked.contains(&("t", "movie".into())));
        let episode = Wanted { episode: Some((1, 2)), ..film() };
        assert!(query(&episode, &can, false).unwrap().contains(&("ep", "2".into())));
        assert!(!query(&episode, &can, true).unwrap().iter().any(|(name, _)| *name == "ep"));
        let none = Abilities { film: HashSet::new(), series: HashSet::new(), page: 100 };
        assert!(query(&episode, &none, false).unwrap().contains(&("q", "the matrix S01E02".into())));
        assert!(query(&film(), &none, true).is_none());
    }

    #[test]
    fn answers_are_read() {
        let page = read(
            r#"<rss xmlns:newznab="x"><channel><title>All</title><newznab:response offset="0" total="7"/>
            <item><title>The.Matrix.1999.1080p &amp; more</title><link>https://i.example/details/1</link>
              <pubDate>Fri, 25 Dec 2020 10:00:00 +0000</pubDate>
              <enclosure url="https://i.example/get/1?a=1&amp;b=2" length="5" type="application/x-nzb"/>
              <newznab:attr name="size" value="4000000000"/></item>
            <item><title>Locked</title><link>https://i.example/2</link><newznab:attr name="password" value="1"/></item>
            <item><title><![CDATA[Plain]]></title><link>https://i.example/3</link></item></channel></rss>"#,
            "Pretend",
        )
        .unwrap();
        assert_eq!((page.items, page.total, page.releases.len()), (3, Some(7), 2));
        let first = &page.releases[0];
        assert_eq!((first.name.as_str(), first.bytes), ("The.Matrix.1999.1080p & more", 4_000_000_000));
        assert_eq!(first.link, "https://i.example/get/1?a=1&b=2");
        assert_eq!(first.posted, Some(1_608_890_400));
        assert_eq!(page.releases[1].link, "https://i.example/3");
        assert!(read("<html><body>Sign in</body></html>", "").is_err());
    }

    #[test]
    fn refusals_are_understood() {
        assert_eq!(refusal(r#"<?xml version="1.0"?><error code="100" description="x"/>"#), Some(Refusal::Key));
        assert_eq!(refusal(r#"<error code="500"/>"#), Some(Refusal::Quota));
        assert_eq!(refusal(CAPS), None);
    }
}
