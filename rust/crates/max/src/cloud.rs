//! What the user's debrid accounts hold, as a page of the library, and putting more there.
//!
//! A title here has the kind `KIND`. Its id says where the video is, so that it can be continued later:
//! `cloud:TorBox:torrents/7/3`, `cloud:Premiumize:FILE` or `cloud:RealDebrid:LINK`.

use std::collections::BTreeMap;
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
    Title {
        id: format!("{KIND}:{service:?}:{place}"),
        kind: KIND.into(),
        name: name.into(),
        year: note,
        ..Title::default()
    }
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

impl Account {
    async fn holdings(&self, client: &Client) -> Result<Vec<Entry>> {
        let get = |path| self.call(client, Method::GET, path, Body::None);
        match self.service {
            Service::TorBox => {
                let [torrents, usenet, web] = TORBOX.map(|kind| format!("{kind}/mylist?limit=1000"));
                let lists = tokio::join!(get(&torrents), get(&usenet), get(&web));
                let lists = [lists.0, lists.1, lists.2];
                // A plan without Usenet must not hide the torrents.
                if lists.iter().all(Result::is_err) {
                    let [first, ..] = lists;
                    return first.map(|_| Vec::new());
                }
                let lists = TORBOX.into_iter().zip(lists);
                Ok(lists.flat_map(|(kind, list)| torbox(kind, &list.unwrap_or_default())).collect())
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
                let fields = Body::Form(vec![("magnet", magnet(wanted))]);
                let made = self.call(client, Method::POST, "torrents/addMagnet", fields).await?;
                let id = made["id"].as_str().filter(|id| id.bytes().all(|byte| byte.is_ascii_alphanumeric()));
                let id = id.context("Real-Debrid didn't take this torrent")?.to_owned();
                let chosen = self.choose_videos(client, &id).await;
                if chosen.is_err() {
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
        for wait in [0, 1, 2, 4, 8] {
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

/// Puts a torrent into the first account that takes it, and says which.
pub async fn save(client: &Client, accounts: &[Account], wanted: &Request) -> Result<&'static str> {
    let mut first = None;
    for account in accounts {
        match account.save(client, wanted).await {
            Ok(()) => return Ok(account.service.name()),
            Err(error) => first = first.or(Some(error)),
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
        let shown = |entry: &Entry| {
            let mut title = entry.title.clone();
            // The same film can be in two accounts.
            if let Some((service, _)) = place_of(&title.id).filter(|_| several) {
                title.year = format!("{} · {}", service.name(), title.year);
            }
            Item::Title(title)
        };
        self.cloud.entries.iter().map(shown).collect()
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
        let list = List::Known(entry.videos);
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
    fn ids_lead_back_to_the_video() {
        assert_eq!(place_of("cloud:TorBox:torrents/7/3"), Some((Service::TorBox, "torrents/7/3")));
        assert_eq!(place_of("cloud:Other:1"), None);
        assert_eq!(place_of("tt1"), None);
    }
}
