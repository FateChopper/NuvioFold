//! Films and episodes kept on this device, to watch without a connection.

use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::time::{Duration, Instant};

use anyhow::{Context, Result, bail};
use nuvio_core::streams::Stream;
use reqwest::{Client, StatusCode, header};
use serde::{Deserialize, Serialize};
use tokio::io::{AsyncSeekExt, AsyncWriteExt};
use tokio::task::JoinHandle;

use crate::app::{App, Place, post};
use crate::art::Shape;
use crate::input::{Press, follow};
use crate::playback::torrent_request;
use crate::ranking::{self, Facts};
use crate::sources;
use crate::titles::{Episode, Title};
use crate::{DownloadRow, Screen};
use crate::{debrid, pieces, torrents};

/// How many run side by side. More would only slow each other down.
const AT_ONCE: usize = 2;
/// How often a broken line is tried again before it needs a press.
const TRIES: u32 = 6;
const VIDEO: &[&str] = &["mkv", "mp4", "avi", "mov", "m4v", "webm", "ts", "m2ts", "wmv", "mpg", "mpeg"];

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
pub enum State {
    #[default]
    Waiting,
    Running,
    Paused,
    Done,
    Failed,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Download {
    pub title: Title,
    pub episode: Option<Episode>,
    /// It can hold a login, so it is never shown or logged.
    url: String,
    headers: Vec<(String, String)>,
    quality: String,
    pub file: PathBuf,
    torrent: Option<torrents::Request>,
    pub done: u64,
    /// 0 while nobody knows.
    pub size: u64,
    pub state: State,
    problem: String,
}

impl Download {
    pub fn video(&self) -> &str {
        self.episode.as_ref().map_or(&self.title.id, |episode| &episode.id)
    }

    /// The finished file, as the player takes it.
    pub fn link(&self) -> Option<String> {
        let url = reqwest::Url::from_file_path(&self.file).ok()?;
        (self.state == State::Done).then(|| url.into())
    }

    fn part(&self) -> PathBuf {
        let mut name = self.file.clone().into_os_string();
        name.push(".part");
        name.into()
    }

    /// Where a torrent gathers its file.
    fn bits(&self) -> PathBuf {
        let mut name = self.file.clone().into_os_string();
        name.push(".torrent");
        name.into()
    }

    /// The folder of a stream that comes in pieces.
    fn pieces(&self) -> Option<&Path> {
        self.file.parent().filter(|_| self.file.file_name().is_some_and(|name| name == pieces::INDEX))
    }

    /// The folder it is in, for a series the series' own.
    fn shelf(&self) -> Option<&Path> {
        self.pieces().unwrap_or(&self.file).parent()
    }

    fn remove_part(&self) {
        let _ = std::fs::remove_file(self.part());
        let _ = std::fs::remove_dir_all(self.bits());
        if let Some(folder) = self.pieces().filter(|_| self.state != State::Done) {
            let _ = std::fs::remove_dir_all(folder);
        }
    }

    fn remove_file(&self) {
        let _ = match self.pieces() {
            Some(folder) => std::fs::remove_dir_all(folder),
            None => std::fs::remove_file(&self.file),
        };
    }

    fn share(&self) -> f32 {
        if self.state == State::Done {
            1.0
        } else if self.size == 0 {
            0.0
        } else {
            (self.done as f64 / self.size as f64).min(1.0) as f32
        }
    }
}

#[derive(Default)]
pub struct Downloads {
    pub list: Vec<Download>,
    folder: PathBuf,
    file: PathBuf,
    running: HashMap<String, JoinHandle<()>>,
    /// Bytes each second, and what they were measured from.
    speeds: HashMap<String, (f64, u64, Instant)>,
    pub scroll: usize,
}

/// Where the videos go: beside the viewer's own, or into the app's folder.
fn folder(data: &Path) -> PathBuf {
    let videos = std::env::var_os(if cfg!(windows) { "USERPROFILE" } else { "HOME" })
        .map(|home| Path::new(&home).join(if cfg!(target_os = "macos") { "Movies" } else { "Videos" }))
        .filter(|folder| !cfg!(target_os = "android") && folder.is_dir());
    // A test run keeps everything in its own folder.
    match videos {
        Some(videos) if std::env::var_os("NUVIO_MAX_HOME").is_none() => videos.join("NUVIO MAX"),
        _ => data.join("downloads"),
    }
}

impl Downloads {
    pub fn open(data: &Path) -> Self {
        let file = data.join("downloads.json");
        let mut list: Vec<Download> =
            std::fs::read(&file).ok().and_then(|bytes| serde_json::from_slice(&bytes).ok()).unwrap_or_default();
        for download in &mut list {
            match download.state {
                // The app closed while it ran.
                State::Running => download.state = State::Waiting,
                State::Done if !download.file.is_file() => {
                    (download.state, download.done) = (State::Failed, 0);
                    download.problem = "The file was moved or deleted".into();
                }
                _ => {}
            }
        }
        Self { list, folder: folder(data), file, ..Self::default() }
    }

    /// The finished file of a video.
    pub fn ready(&self, video: &str) -> Option<&Download> {
        self.list.iter().find(|download| download.state == State::Done && download.video() == video)
    }

    /// The next episode of a series that is here.
    pub fn after(&self, title: &Title, episode: &Episode) -> Option<Episode> {
        let place = |episode: &Episode| (episode.season, episode.number);
        let ours = self.list.iter().filter(|known| known.state == State::Done && known.title.id == title.id);
        ours.filter_map(|known| known.episode.as_ref())
            .filter(|known| place(known) > place(episode))
            .min_by_key(|known| place(known))
            .filter(|next| place(next) == (episode.season, episode.number + 1) || next.season == episode.season + 1)
            .cloned()
    }

    pub fn has(&self, video: &str) -> bool {
        self.list.iter().any(|download| download.video() == video && download.state != State::Failed)
    }

    fn at(&mut self, video: &str) -> Option<&mut Download> {
        self.list.iter_mut().find(|download| download.video() == video)
    }

    fn save(&self) {
        let Ok(bytes) = serde_json::to_vec(&self.list) else { return };
        let next = self.file.with_extension("json.new");
        // Links can hold a login.
        let written = crate::store::write_private(&next, &bytes).and_then(|()| std::fs::rename(&next, &self.file));
        if let Err(error) = written {
            eprintln!("The list of downloads can't be saved: {error}");
        }
    }
}

/// A name that every system accepts as a file.
fn clean(name: &str) -> String {
    let kept: String =
        name.chars().map(|c| if c.is_control() || r#"<>:"/\|?*"#.contains(c) { ' ' } else { c }).take(120).collect();
    let kept = kept.split_whitespace().collect::<Vec<_>>().join(" ");
    let kept = kept.trim_matches(['.', ' ']);
    // Windows keeps these for devices.
    let device = ["con", "prn", "aux", "nul"].contains(&kept.to_lowercase().as_str());
    if kept.is_empty() || device { format!("Video {kept}").trim().to_owned() } else { kept.to_owned() }
}

fn extension(stream: &Stream) -> &'static str {
    let url = stream.playable_url().unwrap_or_default();
    let path = url.split(['?', '#']).next().unwrap_or_default();
    let names = [stream.behavior_hints.filename.as_deref().unwrap_or_default(), path];
    let end = |name: &str| {
        let end = name.rsplit_once('.')?.1.to_lowercase();
        VIDEO.iter().find(|known| **known == end).copied()
    };
    names.into_iter().find_map(end).unwrap_or("mkv")
}

/// The path of an address, without what comes after it.
fn path(stream: &Stream) -> String {
    stream.playable_url().unwrap_or_default().split(['?', '#']).next().unwrap_or_default().to_lowercase()
}

fn in_pieces(stream: &Stream) -> bool {
    path(stream).ends_with(".m3u8")
}

/// The file a video goes into.
fn place(folder: &Path, name: &str, ending: &str, in_pieces: bool) -> PathBuf {
    if in_pieces { folder.join(name).join(pieces::INDEX) } else { folder.join(format!("{name}.{ending}")) }
}

/// Why a stream can't be kept, if so.
fn refusal(stream: &Stream, torrents: bool) -> Option<&'static str> {
    let url = stream.playable_url().unwrap_or_default();
    if stream.is_unresolved_torrent() {
        (!torrents).then_some("Torrents are off. You can turn them on in Settings.")
    } else if stream.opens_externally() || !(url.starts_with("http://") || url.starts_with("https://")) {
        Some("This stream can't be downloaded. Choose another one.")
    } else if path(stream).ends_with(".mpd") {
        Some("This kind of stream can't be downloaded. Choose another one.")
    } else {
        None
    }
}

pub fn size(bytes: u64) -> String {
    const GB: f64 = 1024.0 * 1024.0 * 1024.0;
    let bytes = bytes as f64;
    if bytes >= GB { format!("{:.1} GB", bytes / GB) } else { format!("{:.0} MB", bytes / GB * 1024.0) }
}

/// Something another try can't mend.
#[derive(Debug)]
pub struct Final(pub &'static str);

impl std::fmt::Display for Final {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(self.0)
    }
}

impl std::error::Error for Final {}

/// Its address didn't say that it comes in pieces.
#[derive(Debug)]
struct InPieces;

impl std::fmt::Display for InPieces {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("The stream comes in pieces")
    }
}

impl std::error::Error for InPieces {}

/// Gets a video in whichever way it comes, and puts it into its place.
async fn get(
    client: &Client,
    torrents: &torrents::Torrents,
    (accounts, allowed): &(Vec<debrid::Account>, bool),
    download: &mut Download,
    tell: &impl Fn(u64, u64),
) -> Result<()> {
    if let Some(folder) = download.pieces() {
        return pieces::fetch(client, &download.url, &download.headers, folder, tell).await;
    }
    let mut part = download.part();
    if let Some(wanted) = &download.torrent {
        let link = if accounts.is_empty() { None } else { Some(debrid::link(client, accounts, wanted).await) };
        match link {
            Some(Ok(link)) => {
                download.url = link;
                fetch(client, download, tell).await?;
            }
            Some(Err(error)) if !allowed => return Err(error),
            None if !allowed => bail!(Final("Torrents are off. You can turn them on in Settings.")),
            _ => part = torrents.keep(wanted, &download.bits(), tell).await?,
        }
    } else {
        fetch(client, download, tell).await?;
    }
    tokio::fs::rename(&part, &download.file).await.context("The finished file can't be put in its place")?;
    let _ = tokio::fs::remove_dir_all(download.bits()).await;
    Ok(())
}

/// Downloads what is missing of a file and tells how far it is.
async fn fetch(client: &Client, download: &Download, tell: &impl Fn(u64, u64)) -> Result<()> {
    let part = download.part();
    if let Some(folder) = part.parent() {
        tokio::fs::create_dir_all(folder).await.map_err(|_| Final("The folder for downloads can't be written to"))?;
    }
    let mut file = tokio::fs::OpenOptions::new()
        .create(true)
        .truncate(false)
        .write(true)
        .open(&part)
        .await
        .map_err(|_| Final("The folder for downloads can't be written to"))?;
    let mut have = file.metadata().await?.len();
    let mut request = client.get(&download.url).header(header::ACCEPT_ENCODING, "identity");
    for (name, value) in &download.headers {
        request = request.header(name, value);
    }
    if have > 0 {
        request = request.header(header::RANGE, format!("bytes={have}-"));
    }
    let mut answer = request.send().await.map_err(|_| anyhow::anyhow!("The server can't be reached"))?;
    match answer.status() {
        StatusCode::PARTIAL_CONTENT => {}
        // It is complete already.
        StatusCode::RANGE_NOT_SATISFIABLE if have > 0 && have == download.size => return Ok(()),
        StatusCode::RANGE_NOT_SATISFIABLE => {
            file.set_len(0).await?;
            bail!("The server has another file now");
        }
        StatusCode::OK => {
            // This server always starts from the beginning.
            file.set_len(0).await?;
            have = 0;
        }
        StatusCode::UNAUTHORIZED | StatusCode::FORBIDDEN | StatusCode::NOT_FOUND | StatusCode::GONE => {
            bail!(Final("The link ran out. Open the title and choose a stream again."))
        }
        status => bail!("The server answered {}", status.as_u16()),
    }
    let kind = answer.headers().get(header::CONTENT_TYPE).and_then(|kind| kind.to_str().ok()).unwrap_or_default();
    let kind = kind.to_lowercase();
    if kind.contains("mpegurl") {
        bail!(InPieces);
    }
    if kind.contains("dash+xml") || kind.starts_with("text/") || kind.contains("json") {
        bail!(Final("This stream can't be downloaded. Choose another one."));
    }
    let size = answer.content_length().map_or(0, |left| left + have);
    if let Some(folder) = part.parent()
        && size > 0
        && free_space(folder).is_some_and(|free| free < (size - have).saturating_add(200 << 20))
    {
        bail!(Final("There isn't enough free space for this video"));
    }
    file.seek(std::io::SeekFrom::Start(have)).await?;
    tell(have, size);
    let mut file = tokio::io::BufWriter::with_capacity(1 << 20, file);
    let mut told = Instant::now();
    loop {
        let chunk = tokio::time::timeout(Duration::from_secs(45), answer.chunk())
            .await
            .context("The server stopped sending")?
            .map_err(|_| anyhow::anyhow!("The connection broke off"))?;
        let Some(chunk) = chunk else { break };
        file.write_all(&chunk).await.map_err(|_| Final("There isn't enough free space for this video"))?;
        have += chunk.len() as u64;
        if told.elapsed() > Duration::from_millis(700) {
            told = Instant::now();
            tell(have, size);
        }
    }
    file.flush().await.map_err(|_| Final("There isn't enough free space for this video"))?;
    file.get_ref().sync_all().await?;
    tell(have, size);
    if size > 0 && have < size {
        bail!("The connection broke off");
    }
    Ok(())
}

/// Bytes that are free where a folder is.
fn free_space(folder: &Path) -> Option<u64> {
    fs4::available_space(folder).ok()
}

impl App {
    /// Keeps a video on this device. False when it can't be, after saying why.
    pub fn download(&mut self, title: Title, episode: Option<Episode>, stream: &Stream) -> bool {
        if let Some(problem) = refusal(stream, self.may_use_torrents()) {
            self.toast(problem);
            return false;
        }
        let name = match &episode {
            Some(episode) => format!("{} {}", episode.code(), episode.name),
            None => title.name.clone(),
        };
        let folder = if episode.is_some() {
            self.downloads.folder.join(clean(&title.name))
        } else {
            self.downloads.folder.clone()
        };
        let facts = Facts::read(stream);
        let (name, ending, in_pieces) = (clean(&name), extension(stream), in_pieces(stream));
        let mut download = Download {
            file: place(&folder, &name, ending, in_pieces),
            torrent: stream.is_unresolved_torrent().then(|| torrent_request(stream, episode.as_ref())),
            title,
            episode,
            url: stream.playable_url().unwrap_or_default().to_owned(),
            headers: headers(stream),
            quality: facts.quality().to_owned(),
            size: facts.bytes,
            ..Download::default()
        };
        if download.quality == "Video" {
            download.quality.clear();
        }
        let video = download.video().to_owned();
        if let Some(known) = self.downloads.list.iter().position(|known| known.video() == video) {
            // A new link for the same file goes on where the old one stopped, if the server has the same size.
            let old = self.downloads.list.remove(known);
            self.stop_download(&video);
            if old.size != download.size || old.file != download.file {
                old.remove_part();
            }
        }
        // Two titles can have the same name.
        let mut number = 2;
        while self.downloads.list.iter().any(|known| known.file == download.file) || download.file.exists() {
            download.file = place(&folder, &format!("{name} ({number})"), ending, in_pieces);
            number += 1;
        }
        self.downloads.list.insert(0, download);
        self.downloads.save();
        self.run_downloads();
        true
    }

    pub fn may_use_torrents(&self) -> bool {
        let settings = &self.store.data.settings;
        settings.torrents || !debrid::accounts(settings).is_empty()
    }

    fn stop_download(&mut self, video: &str) {
        if let Some(task) = self.downloads.running.remove(video) {
            task.abort();
        }
        self.downloads.speeds.remove(video);
    }

    /// Starts the oldest that wait, as long as there is room.
    pub fn run_downloads(&mut self) {
        while self.downloads.running.len() < AT_ONCE {
            let waiting = self.downloads.list.iter_mut().rev().find(|download| download.state == State::Waiting);
            let Some(next) = waiting else { break };
            next.state = State::Running;
            next.problem.clear();
            let (download, client, video) = (next.clone(), self.client.clone(), next.video().to_owned());
            let id = video.clone();
            let settings = &self.store.data.settings;
            let (torrents, ways) = (self.torrents.clone(), (debrid::accounts(settings), settings.torrents));
            let task = self.runtime.spawn(async move {
                let tell = |done, size| {
                    let video = video.clone();
                    post(move |app| app.download_moved(&video, done, size));
                };
                let mut download = download;
                let mut result = Ok(());
                for attempt in 0..TRIES {
                    if attempt > 0 {
                        tokio::time::sleep(Duration::from_secs(2 << attempt)).await;
                    }
                    let before = tokio::fs::metadata(download.part()).await.map_or(0, |file| file.len());
                    result = get(&client, &torrents, &ways, &mut download, &tell).await;
                    let now = tokio::fs::metadata(download.part()).await.map_or(0, |file| file.len());
                    download.size = download.size.max(now);
                    match &result {
                        Ok(()) => break,
                        Err(error) if error.is::<Final>() || error.is::<InPieces>() => break,
                        // Whatever arrived counts as a new start.
                        Err(_) if now > before + (32 << 20) => {}
                        Err(_) => {}
                    }
                }
                if result.as_ref().is_err_and(|error| error.is::<InPieces>()) {
                    return post(move |app| app.download_in_pieces(&video));
                }
                let problem = result.err().map(|error| error.to_string());
                post(move |app| app.download_ended(&video, problem));
            });
            self.downloads.running.insert(id, task);
        }
        self.show_downloads_again();
    }

    /// Starts again, now that the server told what kind of stream it is.
    fn download_in_pieces(&mut self, video: &str) {
        self.downloads.running.remove(video);
        if let Some(download) = self.downloads.at(video) {
            download.remove_part();
            let name = download.file.with_extension("");
            download.file = name.join(pieces::INDEX);
            (download.state, download.size, download.done) = (State::Waiting, 0, 0);
        }
        self.downloads.save();
        self.run_downloads();
    }

    fn download_moved(&mut self, video: &str, done: u64, size: u64) {
        let now = Instant::now();
        let speed = self.downloads.speeds.entry(video.to_owned()).or_insert((0.0, done, now));
        let seconds = now.duration_since(speed.2).as_secs_f64();
        if seconds > 0.3 {
            let fresh = done.saturating_sub(speed.1) as f64 / seconds;
            let calm = if speed.0 == 0.0 { fresh } else { speed.0 * 0.7 + fresh * 0.3 };
            *speed = (calm, done, now);
        }
        if let Some(download) = self.downloads.at(video) {
            download.done = done;
            if size > 0 {
                download.size = size;
            }
        }
        self.show_downloads_again();
    }

    fn download_ended(&mut self, video: &str, problem: Option<String>) {
        self.downloads.running.remove(video);
        self.downloads.speeds.remove(video);
        let Some(download) = self.downloads.at(video) else { return };
        let name = download.title.name.clone();
        let text = match problem {
            None => {
                download.state = State::Done;
                download.size = download.size.max(download.done);
                format!("{name} is ready to watch offline")
            }
            Some(problem) => {
                download.state = State::Failed;
                download.problem = problem;
                format!("{name} couldn't be downloaded")
            }
        };
        self.downloads.save();
        if self.screen != Screen::Player && self.screen != Screen::Downloads {
            self.toast(&text);
        }
        self.run_downloads();
    }

    /// Finds the best stream of every episode of the open season that is out, and keeps them all.
    pub fn download_season(&mut self) {
        let Some(season) = self.details.as_ref().and_then(|details| details.seasons().get(self.season).copied()) else {
            return;
        };
        let today = crate::titles::today();
        let episodes: Vec<Episode> = self
            .episodes
            .iter()
            .filter(|episode| {
                episode.season == season && !episode.is_coming(&today) && !self.downloads.has(&episode.id)
            })
            .cloned()
            .collect();
        if episodes.is_empty() {
            return self.toast("Every episode of this season is in your downloads");
        }
        self.toast(&format!("Looking for {} episodes…", episodes.len()));
        let (client, all, title) = (self.client.clone(), self.sources.clone(), self.title.clone());
        let limit = self.store.data.settings.max_quality;
        let torrents = self.may_use_torrents();
        self.spawn(async move {
            let mut missing = 0;
            let mut group: Option<String> = None;
            for episode in episodes {
                let mut found = Vec::new();
                for source in
                    all.iter().filter(|source| source.manifest.supports_resource("stream", &title.kind, &episode.id))
                {
                    let streams = sources::streams(&client, source, &title.kind, &episode.id).await.unwrap_or_default();
                    found.extend(streams.into_iter().filter(|stream| refusal(stream, torrents).is_none()).map(
                        |stream| {
                            let facts = Facts::read(&stream);
                            (stream, facts)
                        },
                    ));
                }
                ranking::sort(&mut found, limit, 0);
                // The same release for the whole season, if there is one.
                let same =
                    found.iter().position(|(stream, _)| group.is_some() && stream.behavior_hints.binge_group == group);
                let Some((stream, _)) = found.into_iter().nth(same.unwrap_or(0)) else {
                    missing += 1;
                    continue;
                };
                group = group.or_else(|| stream.behavior_hints.binge_group.clone());
                let title = title.clone();
                post(move |app| {
                    app.download(title, Some(episode), &stream);
                });
            }
            post(move |app| {
                app.toast(&match missing {
                    0 => "The season is in your downloads".to_owned(),
                    1 => "One episode has no stream that can be downloaded".to_owned(),
                    missing => format!("{missing} episodes have no stream that can be downloaded"),
                });
            });
        });
    }

    // The screen

    pub fn show_downloads(&mut self) {
        self.leave_hero();
        let first = self.downloads.list.first().map(|download| download.title.clone());
        self.scene_of(first.as_ref(), true);
        let folder = format!("Kept in {}", self.downloads.folder.display());
        self.ui(|ui| ui.set_download_folder(folder.into()));
        self.forget_places(|place| matches!(place, Place::Download(_)));
        self.download_rows.set_vec(self.rows_of_downloads());
        self.row = self.row.min(self.downloads.list.len().saturating_sub(1));
        let arts: Vec<_> = self
            .downloads
            .list
            .iter()
            .enumerate()
            .filter_map(|(at, download)| {
                let still = download.episode.as_ref().and_then(|episode| episode.still.clone());
                Some((at, still.or_else(|| download.title.backdrop.clone()).or_else(|| download.title.poster.clone())?))
            })
            .collect();
        for (at, art) in arts {
            self.picture((art, Shape::Wide), Place::Download(at), true);
        }
    }

    fn rows_of_downloads(&self) -> Vec<DownloadRow> {
        let row = |download: &Download| {
            let (done, all) = (size(download.done), size(download.size));
            let speed = self.downloads.speeds.get(download.video()).map_or(0.0, |speed| speed.0);
            let so_far = if download.size > 0 { format!("{done} of {all}") } else { done };
            let status = match download.state {
                State::Waiting => "Waiting".to_owned(),
                State::Running if speed > 0.0 && download.size > 0 => {
                    let left = download.size.saturating_sub(download.done) as f64 / speed;
                    format!("{so_far}, {:.1} MB/s, {} left", speed / 1e6, crate::playback::minutes(left))
                }
                State::Running => so_far,
                State::Paused => format!("Paused, {so_far}"),
                State::Done => all,
                State::Failed => download.problem.clone(),
            };
            let about = match &download.episode {
                Some(episode) => format!("{} · {}", episode.code(), episode.name),
                None => download.title.year.clone(),
            };
            let parts = [about, download.quality.clone(), status];
            DownloadRow {
                title: download.title.name.as_str().into(),
                detail: parts.into_iter().filter(|part| !part.is_empty()).collect::<Vec<_>>().join(" · ").into(),
                share: download.share(),
                done: download.state == State::Done,
                failed: download.state == State::Failed,
                action: match download.state {
                    State::Done => "Play",
                    State::Running | State::Waiting => "Pause",
                    State::Paused => "Resume",
                    State::Failed => "Try again",
                }
                .into(),
                ..DownloadRow::default()
            }
        };
        self.downloads.list.iter().map(row).collect()
    }

    fn show_downloads_again(&mut self) {
        use slint::Model;
        if self.screen != Screen::Downloads {
            return;
        }
        let rows = self.rows_of_downloads();
        if rows.len() != self.download_rows.row_count() {
            self.show_downloads();
            return self.show_focus();
        }
        for (at, row) in rows.into_iter().enumerate() {
            let Some(known) = self.download_rows.row_data(at) else { continue };
            let row = DownloadRow { art: known.art.clone(), has_art: known.has_art, ..row };
            if row != known {
                self.download_rows.set_row_data(at, row);
            }
        }
    }

    pub fn downloads_press(&mut self, press: Press) {
        let count = self.downloads.list.len();
        if count == 0 {
            return self.press_from_dock(press);
        }
        match press {
            Press::Up if self.row == 0 => return self.press_from_dock(press),
            Press::Up => self.row -= 1,
            Press::Down => self.row = (self.row + 1).min(count - 1),
            Press::Left if self.col == 0 => return self.press_from_dock(press),
            Press::Left => self.col -= 1,
            Press::Right => self.col = (self.col + 1).min(2),
            Press::Ok => return self.use_download(),
            _ => {}
        }
        self.confirm = false;
        let shown = ((self.height() - self.theme().heading() - 100.0) / 116.0) as usize;
        self.downloads.scroll = follow(self.downloads.scroll, self.row, shown.max(1));
        let scroll = self.downloads.scroll as i32;
        self.ui(|ui| ui.set_download_scroll(scroll));
    }

    /// The buttons of a line: the main one, the title's page, and delete.
    fn use_download(&mut self) {
        let Some(download) = self.downloads.list.get_mut(self.row) else { return };
        let video = download.video().to_owned();
        match (self.col, download.state) {
            (0, State::Done) => return self.play_download(self.row),
            (0, State::Running | State::Waiting) => {
                download.state = State::Paused;
                self.stop_download(&video);
            }
            (0, State::Paused | State::Failed) => download.state = State::Waiting,
            (1, _) => {
                let title = download.title.clone();
                return self.open_title(title);
            }
            _ if !self.confirm => {
                self.confirm = true;
                return self.toast("Press again to delete this download");
            }
            _ => {
                self.confirm = false;
                self.stop_download(&video);
                let old = self.downloads.list.remove(self.row);
                old.remove_part();
                if old.state == State::Done {
                    old.remove_file();
                }
                // The folder of a series goes with its last episode. Other files in it keep it.
                if let Some(folder) = old.shelf().filter(|folder| *folder != self.downloads.folder) {
                    let _ = std::fs::remove_dir(folder);
                }
                self.show_downloads();
            }
        }
        self.downloads.save();
        self.run_downloads();
        self.show_focus();
    }

    pub fn play_download(&mut self, at: usize) {
        let Some(download) = self.downloads.list.get(at).cloned() else { return };
        if self.screen == Screen::Downloads {
            // Back from the player leads to the title's page, and from there to here.
            self.open_title(download.title.clone());
        }
        self.start_kept(download, false);
    }

    /// Plays the kept file of a video, if there is one.
    pub fn play_kept(&mut self, video: &str, start_over: bool) -> bool {
        let Some(download) = self.downloads.ready(video).filter(|download| download.file.is_file()).cloned() else {
            return false;
        };
        self.start_kept(download, start_over);
        true
    }

    fn start_kept(&mut self, download: Download, start_over: bool) {
        let stream = Stream { url: download.link(), ..Stream::default() };
        self.start_episode(stream, download.episode, start_over);
    }
}

fn headers(stream: &Stream) -> Vec<(String, String)> {
    let headers = stream.behavior_hints.proxy_headers.as_ref().and_then(|headers| headers.request.as_ref());
    headers.into_iter().flatten().map(|header| (header.name.clone(), header.value.clone())).collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::body::Body;
    use axum::http::HeaderMap;
    use std::sync::Arc;
    use std::sync::atomic::{AtomicU64, Ordering};

    #[test]
    fn names_files_so_every_system_takes_them() {
        assert_eq!(clean("Who? What: \"When\" a/b\\c.."), "Who What When a b c");
        assert_eq!(clean("../../etc/passwd"), "etc passwd");
        assert_eq!(clean("CON"), "Video CON");
        assert_eq!(clean("???"), "Video");
    }

    #[test]
    fn knows_what_can_be_kept() {
        let stream = |url: &str| Stream { url: Some(url.into()), ..Stream::default() };
        let refusal = |url: &str| refusal(&stream(url), false);
        assert_eq!(refusal("https://a.test/film.mkv?x=1"), None);
        assert_eq!(refusal("https://a.test/list.m3u8?x=1"), None);
        assert!(refusal("https://a.test/list.mpd?x=1").is_some());
        assert!(refusal("rtmp://a.test/live").is_some());
        let torrent = Stream { info_hash: Some("a".repeat(40)), ..Stream::default() };
        assert!(super::refusal(&torrent, false).is_some());
        assert_eq!(super::refusal(&torrent, true), None);
        assert_eq!(extension(&stream("https://a.test/Film.MP4?x=1.avi")), "mp4");
        assert_eq!(extension(&stream("https://a.test/play")), "mkv");
    }

    #[tokio::test]
    async fn goes_on_where_it_stopped() {
        let video: Vec<u8> = (0..300_000u32).map(|n| (n % 251) as u8).collect();
        let sent = Arc::new(AtomicU64::new(0));
        let (all, counted) = (video.clone(), sent.clone());
        let answer = move |headers: HeaderMap| {
            let from = headers
                .get("range")
                .and_then(|range| range.to_str().ok()?.strip_prefix("bytes=")?.strip_suffix('-')?.parse().ok());
            let from: usize = from.unwrap_or(0);
            counted.fetch_add((all.len() - from) as u64, Ordering::Relaxed);
            let status = if from > 0 { 206 } else { 200 };
            let body = Body::from(all[from..].to_vec());
            async move {
                axum::http::Response::builder().status(status).header("content-type", "video/mp4").body(body).unwrap()
            }
        };
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let address = listener.local_addr().unwrap();
        tokio::spawn(async move { axum::serve(listener, axum::Router::new().fallback(answer)).await });
        let folder = tempfile::tempdir().unwrap();
        let download = Download {
            url: format!("http://{address}/film"),
            file: folder.path().join("a").join("film.mkv"),
            ..Download::default()
        };
        std::fs::create_dir(folder.path().join("a")).unwrap();
        std::fs::write(download.part(), &video[..200_000]).unwrap();
        let client = Client::builder().no_proxy().build().unwrap();
        fetch(&client, &download, &|_, _| {}).await.unwrap();
        assert_eq!(std::fs::read(download.part()).unwrap(), video);
        assert_eq!(sent.load(Ordering::Relaxed), 100_000);
    }
}
