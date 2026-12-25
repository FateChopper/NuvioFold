//! What the user's debrid accounts hold, as a page of the library, and putting more there.
//!
//! A title here has the kind `KIND`. Its id says where the video is, so that it can be continued later:
//! `cloud:TorBox:torrents/7/3`, `cloud:Premiumize:FILE` or `cloud:RealDebrid:LINK`.

use std::collections::{BTreeMap, HashMap};
use std::time::{Duration, Instant};

use anyhow::{Context, Result, bail};
use nuvio_core::streams::Stream;
use reqwest::{Client, Method};
use serde_json::Value;
use tokio::time::sleep;

use crate::app::{App, post};
use crate::browse::Folder;
use crate::collections::List;
use crate::debrid::{self, Account, Body, Service, form, number};
use crate::downloads::size;
use crate::home::Item;
use crate::titles::Title;
use crate::torrents::{Request, is_video, magnet};
use crate::{Screen, playback};

pub const KIND: &str = "cloud";
/// The page of the library. It is only there with an account.
pub const TAB: usize = 5;
/// How long what was listed counts as fresh.
const FRESH: Duration = Duration::from_secs(60);
const TORBOX: [&str; 3] = ["torrents", "usenet", "webdl"];
const LINKS: &str = "https://real-debrid.com/d/";

/// A download in an account, with its videos.
#[derive(Debug, Clone, PartialEq)]
pub struct Entry {
    title: Title,
    videos: Vec<Title>,
    /// Real-Debrid names the files of a torrent only when asked for that one.
    unread: bool,
}

#[derive(Default)]
pub struct Cloud {
    entries: Vec<Entry>,
    read: Option<Instant>,
    reading: bool,
    turn: u64,
    /// The accounts the entries are from.
    accounts: Vec<Account>,
    problem: Option<String>,
}

fn title(service: Service, place: &str, name: &str, note: String) -> Title {
    let name = name.rsplit(['/', '\\']).next().unwrap_or(name);
    let name = if is_video(name) { name.rsplit_once('.').map_or(name, |(name, _)| name) } else { name };
    let (name, year) = tidy(name);
    Title {
        id: format!("{KIND}:{service:?}:{place}"),
        kind: KIND.into(),
        name,
        year: year.map_or_else(|| note.clone(), |year| format!("{year} · {note}")),
        ..Title::default()
    }
}

/// "S01", "S01E02" or "S01E02E03".
fn is_episode(word: &str) -> bool {
    let word = word.to_ascii_lowercase();
    let mut parts = word.strip_prefix('s').unwrap_or_default().split('e');
    parts.all(|part| (1..=4).contains(&part.len()) && part.bytes().all(|byte| byte.is_ascii_digit()))
}

/// Where the name of a release ends and its make begins.
fn is_make(word: &str) -> bool {
    const MAKES: [&str; 20] = [
        "4k", "uhd", "bluray", "blu-ray", "bdrip", "brrip", "bdremux", "remux", "web", "web-dl", "webdl", "webrip",
        "hdtv", "hdrip", "dvdrip", "x264", "x265", "h264", "h265", "hevc",
    ];
    let word = word.trim_matches(['[', ']', '(', ')']).to_ascii_lowercase();
    let lines = word.strip_suffix(['p', 'i']).unwrap_or_default();
    MAKES.contains(&word.as_str()) || ["480", "576", "720", "1080", "1440", "2160"].contains(&lines)
}

/// A name as people write it, and the year: "A.Film.2024.1080p.WEB" is "A Film" from 2024.
fn tidy(name: &str) -> (String, Option<String>) {
    let spaced = if name.contains(' ') { name.replace('_', " ") } else { name.replace(['.', '_'], " ") };
    // Who made the release can stand before the name.
    let group = spaced.trim_start().strip_prefix('[').and_then(|rest| rest.split_once(']'));
    let spaced = group.map(|(_, rest)| rest.trim()).filter(|rest| !rest.is_empty()).unwrap_or(&spaced);
    let words: Vec<&str> = spaced.split_whitespace().collect();
    let year = |at: usize| {
        let word = words.get(at)?;
        let bare = word.trim_matches(['[', ']', '(', ')']);
        let four = bare.len() == 4 && bare.bytes().all(|byte| byte.is_ascii_digit());
        // A number at the end can belong to the name.
        let sure = bare != *word || at + 1 < words.len();
        (four && sure && (bare.starts_with("19") || bare.starts_with("20"))).then(|| bare.to_owned())
    };
    // Of two years in a row the first is part of the name.
    let ends = |at: &usize| is_make(words[*at]) || (year(*at).is_some() && year(at + 1).is_none());
    let end = (1..words.len()).find(ends).unwrap_or(words.len());
    let mut kept = words[..end].to_vec();
    if !kept.iter().any(|word| is_episode(word)) {
        kept.extend(words[end..].iter().find(|word| is_episode(word)));
    }
    let kept: Vec<&str> = kept.into_iter().filter(|word| *word != "-").collect();
    if kept.is_empty() { (name.to_owned(), None) } else { (kept.join(" "), year(end)) }
}

/// The letters and digits of the name before its episode, to find the same title elsewhere.
fn plain(name: &str) -> String {
    let words = name.split_whitespace().take_while(|word| !is_episode(word));
    words.flat_map(str::chars).filter(|letter| letter.is_alphanumeric()).flat_map(char::to_lowercase).collect()
}

/// The videos in the order of their names, which is the order of the episodes.
fn sorted(mut videos: Vec<Title>) -> Vec<Title> {
    videos.sort_by_key(|video| video.name.to_lowercase());
    videos
}

fn percent(share: f64) -> String {
    format!("{}%", (share * 100.0).clamp(0.0, 100.0) as u32)
}

fn torbox(kind: &str, list: &Value) -> Vec<Entry> {
    let read = |item: &Value| {
        let id = number(&item["id"])?;
        let files = item["files"].as_array().into_iter().flatten();
        let videos = files.filter_map(|file| {
            let name = file["short_name"].as_str().or_else(|| file["name"].as_str()).filter(|name| is_video(name))?;
            let place = format!("{kind}/{id}/{}", number(&file["id"])?);
            Some(title(Service::TorBox, &place, name, size(number(&file["size"]).unwrap_or(0))))
        });
        let done = item["download_finished"].as_bool().unwrap_or(true);
        let share = item["progress"].as_f64().unwrap_or(0.0);
        let videos = if done { sorted(videos.collect()) } else { Vec::new() };
        // The whole download, for files whose names say nothing.
        let name = item["name"].as_str().unwrap_or("Download");
        let note = if done { size(number(&item["size"]).unwrap_or(0)) } else { percent(share) };
        Some(Entry { title: title(Service::TorBox, &format!("{kind}/{id}"), name, note), videos, unread: false })
    };
    list["data"].as_array().into_iter().flatten().filter_map(read).collect()
}

/// Premiumize lists every file with its folders. What is in one folder of the cloud belongs together.
fn premiumize(list: &Value) -> Vec<Entry> {
    let mut groups: BTreeMap<String, Vec<(Title, u64)>> = BTreeMap::new();
    for file in list["files"].as_array().into_iter().flatten() {
        let (Some(id), Some(name)) = (file["id"].as_str(), file["name"].as_str()) else { continue };
        if !is_video(name) {
            continue;
        }
        let path = file["path"].as_str().unwrap_or(name).trim_matches('/');
        let group = path.split('/').next().unwrap_or(name);
        let bytes = number(&file["size"]).unwrap_or(0);
        groups.entry(group.to_owned()).or_default().push((title(Service::Premiumize, id, name, size(bytes)), bytes));
    }
    let entry = |(name, videos): (String, Vec<(Title, u64)>)| {
        let bytes = videos.iter().map(|(_, bytes)| bytes).sum();
        let videos = sorted(videos.into_iter().map(|(video, _)| video).collect());
        let title = title(Service::Premiumize, &format!("folder/{name}"), &name, size(bytes));
        Entry { title, videos, unread: false }
    };
    groups.into_iter().map(entry).collect()
}

/// What Premiumize still downloads.
fn transfers(list: &Value) -> Vec<Entry> {
    let running = list["transfers"].as_array().into_iter().flatten();
    let running = running.filter(|transfer| !matches!(transfer["status"].as_str(), Some("finished" | "seeding")));
    let entry = |transfer: &Value| {
        let note = match transfer["status"].as_str() {
            Some("error") => "Failed".to_owned(),
            _ => percent(transfer["progress"].as_f64().unwrap_or(0.0)),
        };
        let place = format!("transfer/{}", transfer["id"].as_str()?);
        let title = title(Service::Premiumize, &place, transfer["name"].as_str()?, note);
        Some(Entry { title, videos: Vec::new(), unread: false })
    };
    running.filter_map(entry).collect()
}

fn real_debrid(list: &Value) -> Vec<Entry> {
    let read = |torrent: &Value| {
        let id = torrent["id"].as_str()?;
        let name = torrent["filename"].as_str().unwrap_or("Torrent");
        let done = torrent["status"] == "downloaded";
        let links: Vec<&str> = torrent["links"].as_array().into_iter().flatten().filter_map(Value::as_str).collect();
        let note = if done {
            size(number(&torrent["bytes"]).unwrap_or(0))
        } else {
            percent(torrent["progress"].as_f64().unwrap_or(0.0) / 100.0)
        };
        let videos = match links[..] {
            [link] if done && is_video(name) => {
                vec![title(Service::RealDebrid, link.trim_start_matches(LINKS), name, note.clone())]
            }
            _ => Vec::new(),
        };
        let unread = done && videos.is_empty() && !links.is_empty();
        Some(Entry { title: title(Service::RealDebrid, &format!("torrent/{id}"), name, note), videos, unread })
    };
    list.as_array().into_iter().flatten().filter_map(read).collect()
}

/// The videos of one torrent. There is one link for each chosen file, in their order.
fn real_debrid_files(torrent: &Value) -> Vec<Title> {
    let files = torrent["files"].as_array().into_iter().flatten();
    let chosen: Vec<&Value> = files.filter(|file| number(&file["selected"]) == Some(1)).collect();
    let links: Vec<&str> = torrent["links"].as_array().into_iter().flatten().filter_map(Value::as_str).collect();
    // Packed into one archive, none of them can be played.
    if chosen.len() != links.len() {
        return Vec::new();
    }
    let videos = chosen.iter().zip(links).filter_map(|(file, link)| {
        let name = file["path"].as_str().filter(|name| is_video(name))?;
        let note = size(number(&file["bytes"]).unwrap_or(0));
        Some(title(Service::RealDebrid, link.trim_start_matches(LINKS), name, note))
    });
    sorted(videos.collect())
}

/// Every plan has torrents, so without those nothing was read. The other lists may be missing.
fn torbox_lists([torrents, usenet, web]: [Result<Value>; 3]) -> Result<Vec<Entry>> {
    let lists = TORBOX.into_iter().zip([torrents?, usenet.unwrap_or_default(), web.unwrap_or_default()]);
    Ok(lists.flat_map(|(kind, list)| torbox(kind, &list)).collect())
}

impl Account {
    async fn holdings(&self, client: &Client) -> Result<Vec<Entry>> {
        let get = |path| self.call(client, Method::GET, path, Body::None);
        match self.service {
            Service::TorBox => {
                let [torrents, usenet, web] = TORBOX.map(|kind| format!("{kind}/mylist?limit=1000"));
                let lists = tokio::join!(get(&torrents), get(&usenet), get(&web));
                let lists = [lists.0, lists.1, lists.2];
                torbox_lists(lists)
            }
            Service::Premiumize => {
                let (files, running) = tokio::join!(get("item/listall"), get("transfer/list"));
                let mut entries = transfers(&running.unwrap_or_default());
                entries.extend(premiumize(&files?));
                Ok(entries)
            }
            Service::RealDebrid => Ok(real_debrid(&get("torrents?limit=1000").await?)),
        }
    }

    /// An ordinary link to a video of the cloud, from the last part of its id.
    async fn open(&self, client: &Client, place: &str) -> Result<String> {
        let link = match self.service {
            Service::TorBox => {
                let mut parts = place.split('/');
                let (Some(kind), Some(item), Some(file)) = (parts.next(), parts.next(), parts.next()) else {
                    bail!("This video is gone");
                };
                let name = match kind {
                    "torrents" => "torrent_id",
                    "usenet" => "usenet_id",
                    "webdl" => "web_id",
                    _ => bail!("This video is gone"),
                };
                let query = form(&[
                    ("token", self.key.clone()),
                    (name, item.to_owned()),
                    ("file_id", file.to_owned()),
                    ("zip_link", "false".to_owned()),
                    ("redirect", "false".to_owned()),
                ]);
                let path = format!("{kind}/requestdl?{query}");
                self.call(client, Method::GET, &path, Body::None).await?["data"].take()
            }
            Service::Premiumize => {
                let path = format!("item/details?{}", form(&[("id", place.to_owned())]));
                self.call(client, Method::GET, &path, Body::None).await?["link"].take()
            }
            Service::RealDebrid => {
                let fields = Body::Form(vec![("link", format!("{LINKS}{place}"))]);
                self.call(client, Method::POST, "unrestrict/link", fields).await?["download"].take()
            }
        };
        self.usable(link.as_str().unwrap_or_default().to_owned())
    }

    /// Has the service download a torrent that it doesn't hold yet.
    async fn save(&self, client: &Client, wanted: &Request) -> Result<()> {
        match self.service {
            Service::TorBox => {
                let fields = vec![("magnet", magnet(wanted)), ("allow_zip", "false".to_owned())];
                self.call(client, Method::POST, "torrents/createtorrent", Body::Parts(fields)).await?;
            }
            Service::Premiumize => {
                let fields = Body::Form(vec![("src", magnet(wanted))]);
                self.call(client, Method::POST, "transfer/create", fields).await?;
            }
            Service::RealDebrid => {
                let held = debrid::Held::read(self, client).await?;
                if held.is_saved(&wanted.hash) {
                    return Ok(());
                }
                let fields = Body::Form(vec![("magnet", magnet(wanted))]);
                let made = self.call(client, Method::POST, "torrents/addMagnet", fields).await?;
                let id = made["id"].as_str().filter(|id| id.bytes().all(|byte| byte.is_ascii_alphanumeric()));
                let id = id.context("Real-Debrid didn't take this torrent")?.to_owned();
                let chosen = self.choose_videos(client, &id).await;
                if chosen.is_err() && !held.has(&id) {
                    // One without chosen files would only wait in the account.
                    let _ = self.call(client, Method::DELETE, &format!("torrents/delete/{id}"), Body::None).await;
                }
                chosen?;
            }
        }
        Ok(())
    }

    /// Real-Debrid starts only once it knows which files are wanted.
    async fn choose_videos(&self, client: &Client, id: &str) -> Result<()> {
        // A magnet with few people sharing it can take a minute or two to give its list of files.
        for wait in [0, 1, 2, 4, 8, 15, 15, 15, 30, 30] {
            sleep(Duration::from_secs(wait)).await;
            let found = self.call(client, Method::GET, &format!("torrents/info/{id}"), Body::None).await?;
            let files = found["files"].as_array().filter(|files| !files.is_empty());
            let Some(files) = files else { continue };
            let videos = files.iter().filter(|file| file["path"].as_str().is_some_and(is_video));
            let videos: Vec<String> = videos.filter_map(|file| number(&file["id"])).map(|id| id.to_string()).collect();
            let wanted = if videos.is_empty() { "all".to_owned() } else { videos.join(",") };
            let fields = Body::Form(vec![("files", wanted)]);
            return self.call(client, Method::POST, &format!("torrents/selectFiles/{id}"), fields).await.map(|_| ());
        }
        bail!("Real-Debrid couldn't read this torrent")
    }
}

/// Puts a torrent into the first account that takes it, and says which. After one that didn't answer no
/// other is asked, because it may have saved it all the same.
pub async fn save(client: &Client, accounts: &[Account], wanted: &Request) -> Result<&'static str> {
    let mut first = None;
    for account in accounts {
        match account.save(client, wanted).await {
            Ok(()) => return Ok(account.service.name()),
            Err(error) => {
                let unsure = error.is::<debrid::NoAnswer>();
                first = first.or(Some(error));
                if unsure {
                    break;
                }
            }
        }
    }
    Err(first.unwrap_or_else(|| anyhow::anyhow!("Add a debrid account in Settings first")))
}

/// A cloud title's service and the place of its video there.
fn place_of(id: &str) -> Option<(Service, &str)> {
    let (name, place) = id.strip_prefix(KIND)?.strip_prefix(':')?.split_once(':')?;
    let service = Service::ALL.into_iter().find(|service| format!("{service:?}") == name)?;
    Some((service, place))
}

/// Takes the poster of the title with the same name, and the same year when the file has one.
fn with_pictures(known: &HashMap<String, Vec<Title>>, mut title: Title) -> Title {
    let series = title.name.split_whitespace().any(is_episode);
    let year = title.year.split_once(" · ").map(|(year, _)| year);
    let same = |other: &&Title| {
        other.is_series() == series && (series || year.is_none_or(|year| other.year.starts_with(year)))
    };
    if let Some(other) = known.get(&plain(&title.name)).and_then(|titles| titles.iter().find(same)) {
        (title.poster, title.backdrop) = (other.poster.clone(), other.backdrop.clone());
    }
    title
}

impl App {
    /// The pages of the library.
    pub fn library_pages(&self) -> Vec<&'static str> {
        let mut pages = vec!["Saved", "Watched", "Calendar", "History", "Pick for me"];
        if !debrid::accounts(&self.store.data.settings).is_empty() {
            pages.push("Cloud");
        }
        pages
    }

    /// What the cloud holds as far as it is known. Asks for it again when that is old.
    pub fn cloud_items(&mut self) -> Vec<Item> {
        let accounts = debrid::accounts(&self.store.data.settings);
        if self.cloud.accounts != accounts {
            self.cloud = Cloud { accounts, turn: self.cloud.turn + 1, ..Cloud::default() };
        }
        if !self.cloud.reading && self.cloud.read.is_none_or(|read| read.elapsed() > FRESH) {
            self.read_cloud();
        }
        let several = self.cloud.accounts.len() > 1;
        let known = self.known_titles();
        let shown = |entry: &Entry| {
            let mut title = with_pictures(&known, entry.title.clone());
            // The same film can be in two accounts.
            if let Some((service, _)) = place_of(&title.id).filter(|_| several) {
                // Service, year and size together are too long for a card.
                let size = title.year.rsplit(" · ").next().unwrap_or_default();
                title.year = format!("{} · {size}", service.name());
            }
            Item::Title(title)
        };
        self.cloud.entries.iter().map(shown).collect()
    }

    /// The titles with a poster that the app has seen, by name. The names of the user's files are not sent anywhere.
    fn known_titles(&self) -> HashMap<String, Vec<Title>> {
        let data = &self.store.data;
        let rows = self.catalogs.iter().filter_map(|(_, titles)| titles.as_ref()).flatten();
        let mut known: HashMap<String, Vec<Title>> = HashMap::new();
        let all =
            rows.chain(&data.saved).chain(data.progress.iter().map(|progress| &progress.title)).chain(&data.names);
        for title in all.filter(|title| title.poster.is_some() && title.kind != KIND) {
            known.entry(plain(&title.name)).or_default().push(title.clone());
        }
        known
    }

    pub fn cloud_note(&self) -> String {
        match &self.cloud.problem {
            _ if self.cloud.read.is_none() => "Loading…".to_owned(),
            Some(problem) => problem.clone(),
            None => "Your cloud is empty. Streams that aren't ready can be saved to it.".to_owned(),
        }
    }

    fn read_cloud(&mut self) {
        self.cloud.reading = true;
        let (client, accounts, turn) = (self.client.clone(), self.cloud.accounts.clone(), self.cloud.turn);
        self.spawn(async move {
            let (mut entries, mut problem) = (Vec::new(), None);
            for account in &accounts {
                match account.holdings(&client).await {
                    Ok(found) => entries.extend(found),
                    Err(error) => problem = problem.or(Some(error.to_string())),
                }
            }
            post(move |app| {
                if app.cloud.turn != turn {
                    return;
                }
                let new = app.cloud.entries != entries || app.cloud.read.is_none();
                (app.cloud.entries, app.cloud.problem) = (entries, problem);
                (app.cloud.read, app.cloud.reading) = (Some(Instant::now()), false);
                if new && app.screen == Screen::Library && app.library_tab == TAB {
                    let (row, scroll) = (app.row, app.grid_scroll);
                    app.show_library();
                    if app.zone == 1 && row * app.columns() + app.col < app.grid.len() {
                        app.grid_scroll = scroll;
                        app.ui(|ui| ui.set_grid_scroll(scroll as i32));
                    } else if app.zone == 1 {
                        (app.zone, app.row, app.col) = (0, 0, TAB);
                    }
                    app.show_focus();
                }
            });
        });
    }

    /// Opens a download, or plays it when it is one video.
    pub fn open_cloud(&mut self, title: Title) {
        let entry = self.cloud.entries.iter().find(|entry| entry.title.id == title.id).cloned();
        let Some(entry) = entry else { return self.play_cloud(title) };
        match &entry.videos[..] {
            [video] => self.play_cloud(video.clone()),
            [] if entry.unread => self.read_pack(entry),
            [] if entry.title.year.ends_with('%') => self.toast("This one is still on its way"),
            [] => self.toast("There is no video in this one"),
            _ => self.show_pack(entry),
        }
    }

    fn show_pack(&mut self, entry: Entry) {
        self.leave_a_step();
        let known = self.known_titles();
        // The episodes of a pack can have names that say less than the pack's own.
        let pack = with_pictures(&known, entry.title.clone());
        let videos = entry.videos.into_iter().map(|video| {
            let mut video = with_pictures(&known, video);
            if video.poster.is_none() {
                (video.poster, video.backdrop) = (pack.poster.clone(), pack.backdrop.clone());
            }
            video
        });
        let list = List::Known(videos.collect());
        self.show_folder(Folder::new(entry.title.name, vec![("All".to_owned(), list)]));
        self.show_focus();
    }

    fn read_pack(&mut self, entry: Entry) {
        let Some((service, place)) = place_of(&entry.title.id) else { return };
        let Some(account) = self.cloud.accounts.iter().find(|account| account.service == service).cloned() else {
            return;
        };
        let path = format!("torrents/info/{}", place.trim_start_matches("torrent/"));
        let (client, turn) = (self.client.clone(), self.cloud.turn);
        self.spawn(async move {
            let found = account.call(&client, Method::GET, &path, Body::None).await;
            post(move |app| {
                let videos = match found {
                    Ok(torrent) => real_debrid_files(&torrent),
                    Err(error) => return app.toast(&error.to_string()),
                };
                let here = app.screen == Screen::Library && app.library_tab == TAB && app.cloud.turn == turn;
                let known = app.cloud.entries.iter_mut().find(|known| known.title.id == entry.title.id);
                if let Some(known) = known {
                    (known.videos, known.unread) = (videos, false);
                    if here {
                        app.open_cloud(entry.title);
                    }
                }
            });
        });
    }

    pub fn play_cloud(&mut self, title: Title) {
        let Some((service, place)) = place_of(&title.id) else { return };
        let account =
            debrid::accounts(&self.store.data.settings).into_iter().find(|account| account.service == service);
        let Some(account) = account else {
            return self.toast(&format!("Add your {} account in Settings to play this", service.name()));
        };
        self.sheet_turn += 1;
        let (client, turn, place, screen) = (self.client.clone(), self.sheet_turn, place.to_owned(), self.screen);
        self.toast("Getting the video…");
        self.spawn(async move {
            let link = account.open(&client, &place).await;
            post(move |app| {
                if app.sheet_turn != turn || app.screen != screen {
                    return;
                }
                match link {
                    Ok(link) => {
                        app.leave_a_step();
                        (app.details, app.sheet) = (None, None);
                        app.episodes.clear();
                        app.title = title;
                        app.start(Stream { url: Some(link), ..Stream::default() });
                    }
                    Err(error) => app.toast(&error.to_string()),
                }
            });
        });
    }

    /// Has a debrid service fetch a stream that none of them holds.
    pub fn save_to_cloud(&mut self, stream: &Stream) {
        let accounts = debrid::accounts(&self.store.data.settings);
        let (client, wanted) = (self.client.clone(), playback::torrent_request(stream, None));
        self.toast("Saving…");
        self.spawn(async move {
            let saved = save(&client, &accounts, &wanted).await;
            post(move |app| {
                app.cloud.read = None;
                app.toast(&match saved {
                    Ok(service) => format!("Saved to {service}. Follow it in your library, under Cloud"),
                    Err(error) => error.to_string(),
                });
            });
        });
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn told(entries: &[Entry]) -> Vec<(&str, &str, Vec<&str>)> {
        let videos = |entry: &Entry| -> Vec<String> { entry.videos.iter().map(|video| video.id.clone()).collect() };
        entries
            .iter()
            .map(|entry| {
                let ids = videos(entry).into_iter().map(|id| &*id.leak()).collect();
                (entry.title.name.as_str(), entry.title.year.as_str(), ids)
            })
            .collect()
    }

    #[test]
    fn torbox_needs_its_torrents_but_not_the_other_lists() {
        let list = || Ok(json!({ "data": [{ "id": 8, "name": "Film", "progress": 0.5, "files": [] }] }));
        let missing = || Err(anyhow::anyhow!("Not in your plan"));
        assert_eq!(torbox_lists([list(), missing(), missing()]).unwrap().len(), 1);
        assert!(torbox_lists([missing(), list(), list()]).is_err());
    }

    #[test]
    fn reads_torbox() {
        let list = json!({ "data": [
            { "id": 7, "name": "Show S01", "size": 3_000_000_000_u64, "download_finished": true, "files": [
                { "id": 2, "short_name": "E02.mkv", "size": 1 }, { "id": 1, "short_name": "E01.mkv", "size": 1 },
                { "id": 3, "short_name": "info.nfo", "size": 1 },
            ] },
            { "id": 8, "name": "Film", "download_finished": false, "progress": 0.456, "files": [] },
        ] });
        let entries = torbox("torrents", &list);
        assert_eq!(told(&entries)[0].2, ["cloud:TorBox:torrents/7/1", "cloud:TorBox:torrents/7/2"]);
        assert_eq!(told(&entries)[1], ("Film", "45%", vec![]));
    }

    #[test]
    fn reads_premiumize_by_folder() {
        let list = json!({ "files": [
            { "id": "b", "name": "E02.mkv", "path": "Show/E02.mkv", "size": 1 },
            { "id": "a", "name": "E01.mkv", "path": "Show/E01.mkv", "size": 1 },
            { "id": "c", "name": "Film.mp4", "path": "Film.mp4", "size": 1 },
            { "id": "d", "name": "x.txt", "path": "Show/x.txt", "size": 1 },
        ] });
        let entries = premiumize(&list);
        assert_eq!(told(&entries)[0].2, ["cloud:Premiumize:c"]);
        assert_eq!(told(&entries)[1].2, ["cloud:Premiumize:a", "cloud:Premiumize:b"]);
        let running = json!({ "transfers": [
            { "id": "t", "name": "New", "status": "running", "progress": 0.5 },
            { "id": "u", "name": "Old", "status": "finished", "progress": 1 },
        ] });
        assert_eq!(told(&transfers(&running)), [("New", "50%", vec![])]);
    }

    #[test]
    fn reads_real_debrid() {
        let list = json!([
            { "id": "A", "filename": "Film.mkv", "status": "downloaded", "bytes": 1, "links": ["https://real-debrid.com/d/X"] },
            { "id": "B", "filename": "Show", "status": "downloaded", "bytes": 1, "links": ["1", "2"] },
            { "id": "C", "filename": "Next", "status": "downloading", "progress": 12, "links": [] },
        ]);
        let entries = real_debrid(&list);
        assert_eq!(told(&entries)[0].2, ["cloud:RealDebrid:X"]);
        assert!(!entries[0].unread && entries[1].unread && !entries[2].unread);
        assert_eq!(entries[2].title.year, "12%");
        let mut pack = json!({ "links": ["https://real-debrid.com/d/1", "https://real-debrid.com/d/2"], "files": [
            { "id": 1, "path": "/Show/E02.mkv", "bytes": 1, "selected": 1 },
            { "id": 2, "path": "/Show/a.txt", "bytes": 1, "selected": 0 },
            { "id": 3, "path": "/Show/E01.mkv", "bytes": 1, "selected": 1 },
        ] });
        let ids: Vec<String> = real_debrid_files(&pack).into_iter().map(|video| video.id).collect();
        assert_eq!(ids, ["cloud:RealDebrid:2", "cloud:RealDebrid:1"]);
        pack["links"] = json!(["https://real-debrid.com/d/packed"]);
        assert!(real_debrid_files(&pack).is_empty());
    }

    #[test]
    fn names_are_tidy() {
        let cases = [
            ("A.Film.2024.1080p.WEB-DL.x265-GROUP", "A Film", Some("2024")),
            ("Blade.Runner.2049.2017.2160p.BluRay", "Blade Runner 2049", Some("2017")),
            ("2001 A Space Odyssey (1968)", "2001 A Space Odyssey", Some("1968")),
            ("Wonder Woman 1984", "Wonder Woman 1984", None),
            ("Show.2019.S01E02.1080p", "Show S01E02", Some("2019")),
            ("Show.S01E02.The.Name.720p.HDTV", "Show S01E02 The Name", None),
            ("[Group] Some Show - 05 [1080p]", "Some Show 05", None),
            ("1917.2019.1080p", "1917", Some("2019")),
            ("1080p", "1080p", None),
            ("Se7en", "Se7en", None),
        ];
        for (from, name, year) in cases {
            assert_eq!(tidy(from), (name.to_owned(), year.map(str::to_owned)), "{from}");
        }
        assert_eq!(plain("The Show: S01E02 Name"), "theshow");
    }

    #[test]
    fn posters_come_from_the_same_title() {
        let film = |year: &str, poster: &str| Title {
            kind: "movie".into(),
            name: "A Film".into(),
            year: year.into(),
            poster: Some(poster.into()),
            ..Title::default()
        };
        let known = HashMap::from([("afilm".to_owned(), vec![film("1990", "old"), film("2024", "new")])]);
        let poster = |name| with_pictures(&known, title(Service::TorBox, "torrents/1/1", name, "1 GB".into())).poster;
        assert_eq!(poster("A.Film.2024.1080p.mkv").as_deref(), Some("new"));
        assert_eq!(poster("A.Film.2010.1080p.mkv"), None);
        assert_eq!(poster("A.Film.S01E01.mkv"), None);
    }

    #[test]
    fn ids_lead_back_to_the_video() {
        assert_eq!(place_of("cloud:TorBox:torrents/7/3"), Some((Service::TorBox, "torrents/7/3")));
        assert_eq!(place_of("cloud:Other:1"), None);
        assert_eq!(place_of("tt1"), None);
    }
}
