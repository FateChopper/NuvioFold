//! Usenet: the viewer's own indexers find releases, and their own news servers hold them.
//!
//! The search takes part as an add-on whose address starts with [`SCHEME`], as plugins do. `crates/usenet` asks the
//! indexers and runs the engine that plays a release. Names, passwords and keys stay in a file on this device: they
//! are neither synced nor put into a stream, which others could get to see.

use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::{Arc, LazyLock, Mutex, OnceLock, RwLock};
use std::time::{Duration, Instant};

use anyhow::{Context, Result, bail};
use nuvio_core::streams::Stream;
use nuvio_usenet::{Engine, Indexer, Indexers, Provider, Release, Wanted, engine};
use reqwest::Client;
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use sha2::{Digest, Sha256};

use crate::plugins::parts;
use crate::sources::Source;
use crate::store::{Addon, now};
use crate::titles::{Episode, Title};

mod page;
mod rows;

pub use rows::{Field, Row, Shown, rows};

pub const SCHEME: &str = "nuvio-usenet://";
/// Indexers count each question, so an answer serves for a while.
const FRESH: Duration = Duration::from_secs(10 * 60);
/// How many links and titles are remembered.
const MANY: usize = 5000;

static ENGINE: OnceLock<Engine> = OnceLock::new();
static INDEXERS: LazyLock<Indexers> = LazyLock::new(Indexers::default);
static KNOWN: RwLock<Option<Arc<Kept>>> = RwLock::new(None);
static MEMORY: LazyLock<Mutex<Memory>> = LazyLock::new(Default::default);

#[derive(Default)]
struct Memory {
    /// The links of releases by a name that holds no key.
    links: HashMap<String, String>,
    /// The name and year of each title that was looked at.
    titles: HashMap<String, (String, Option<i32>)>,
    answers: HashMap<String, (Instant, Value)>,
}

/// Kept in a file of its own, `usenet.json`.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Kept {
    pub on: bool,
    pub servers: Vec<Provider>,
    pub indexers: Vec<Indexer>,
    #[serde(skip)]
    folder: PathBuf,
}

impl Default for Kept {
    fn default() -> Self {
        Self { on: true, servers: Vec::new(), indexers: Vec::new(), folder: PathBuf::new() }
    }
}

impl Kept {
    pub fn open(folder: &Path) -> Self {
        let file = folder.join("usenet.json");
        let kept = std::fs::read(&file).ok().map(|bytes| {
            serde_json::from_slice(&bytes).unwrap_or_else(|_| {
                // Keep a damaged file for repair instead of writing over it.
                let _ = std::fs::rename(&file, folder.join("usenet.damaged.json"));
                Self::default()
            })
        });
        Self { folder: folder.to_owned(), ..kept.unwrap_or_default() }
    }

    pub fn save(&self) {
        if let Err(error) = crate::store::replace_private(&self.folder.join("usenet.json"), self) {
            eprintln!("Could not save the settings of Usenet: {error}");
        }
    }

    fn addresses(&self) -> Vec<String> {
        self.servers.iter().filter(|server| self.on && server.is_ready()).map(Provider::address).collect()
    }

    /// The search as an add-on, which [`answer`] knows from now on.
    pub fn sources(&self) -> Vec<Source> {
        *KNOWN.write().unwrap() = Some(Arc::new(self.clone()));
        MEMORY.lock().unwrap().answers.clear();
        if !is_there() || self.addresses().is_empty() || !self.indexers.iter().any(Indexer::is_ready) {
            return Vec::new();
        }
        let (kinds, ids) = (json!(["movie", "series"]), json!(["tt", "tmdb:"]));
        let manifest = json!({
            "id": "nuvio.usenet", "name": "Usenet", "version": "1", "types": kinds, "catalogs": [], "idPrefixes": ids,
            "resources": [{ "name": "stream", "types": kinds, "idPrefixes": ids }],
        });
        let url = format!("{SCHEME}search/manifest.json");
        crate::sources::enabled(&[Addon { url, manifest: manifest.to_string(), enabled: true }])
    }
}

pub fn is_usenet(url: &str) -> bool {
    url.starts_with(SCHEME)
}

/// Looks for the engine, which lies next to the app.
pub fn prepare(cache: &Path) {
    let program = std::env::var_os("NUVIO_MAX_USENET").map(PathBuf::from).or_else(program);
    let _ = ENGINE.set(Engine::new(program.filter(|program| program.is_file()), cache.join("usenet")));
}

#[cfg(target_os = "android")]
fn program() -> Option<PathBuf> {
    Some(crate::android::libraries().ok()?.join("libnuvio_usenet.so"))
}

#[cfg(not(target_os = "android"))]
fn program() -> Option<PathBuf> {
    let name = if cfg!(windows) { "nuvio-usenet.exe" } else { "nuvio-usenet" };
    Some(std::env::current_exe().ok()?.parent()?.join(name))
}

/// Whether this version comes with the engine.
pub fn is_there() -> bool {
    ENGINE.get().is_some_and(Engine::is_there)
}

fn known() -> Arc<Kept> {
    KNOWN.read().unwrap().clone().unwrap_or_default()
}

/// Whether a release can be opened: with the servers an add-on names, or the viewer's own.
pub fn can_play(stream: &Stream) -> bool {
    stream.is_usenet() && is_there() && (!stream.nzb_servers.is_empty() || !known().addresses().is_empty())
}

/// Remembers how a title is called, for indexers that only know names.
pub fn remember(title: &Title) {
    if title.name.is_empty() || !(title.id.starts_with("tt") || title.id.starts_with("tmdb:")) {
        return;
    }
    let year = title.year.get(..4).and_then(|year| year.parse().ok());
    let titles = &mut MEMORY.lock().unwrap().titles;
    if titles.len() > MANY {
        titles.clear();
    }
    titles.insert(title.id.clone(), (title.name.clone(), year));
}

/// What to look for, by the name that add-ons give a film or episode.
fn wanted(video: &str) -> Wanted {
    let (id, place) = parts(video);
    let (title, year) = MEMORY.lock().unwrap().titles.get(id).cloned().unzip();
    let number = id.strip_prefix("tmdb:").map(str::to_owned);
    let part = |part: i64| u32::try_from(part).ok();
    Wanted {
        imdb: id.starts_with("tt").then(|| id.to_owned()),
        tmdb: number.or_else(|| crate::plugins::known_number(id)),
        title,
        year: year.flatten(),
        episode: place.and_then(|(season, number)| part(season).zip(part(number))),
    }
}

/// Answers what the app asked the add-on of Usenet.
pub async fn answer(client: &Client, url: &str) -> Result<Value> {
    if let Some((_, known)) = MEMORY.lock().unwrap().answers.get(url).filter(|(when, _)| when.elapsed() < FRESH) {
        return Ok(known.clone());
    }
    let video = url.rsplit('/').next().unwrap_or_default().trim_end_matches(".json");
    let wanted = wanted(&percent_encoding::percent_decode_str(video).decode_utf8_lossy());
    if wanted.episode.is_none() && url.contains("/series/") {
        // A film of the same number would come.
        return Ok(json!({ "streams": [] }));
    }
    let known = known();
    let (found, problems) = INDEXERS.search(client, &known.indexers, &wanted).await;
    if found.is_empty() && !problems.is_empty() {
        bail!(problems.join(". "));
    }
    let time = i64::try_from(now()).unwrap_or(i64::MAX);
    let streams: Vec<Value> = found.iter().map(|release| stream(release, time)).collect();
    let answer = json!({ "streams": streams });
    let mut memory = MEMORY.lock().unwrap();
    if memory.links.len() > MANY {
        memory.links.clear();
        memory.answers.clear();
    }
    memory.links.extend(found.into_iter().map(|release| (name_of(&release.link), release.link)));
    if problems.is_empty() {
        memory.answers.insert(url.to_owned(), (Instant::now(), answer.clone()));
    }
    Ok(answer)
}

fn name_of(link: &str) -> String {
    let name: String = Sha256::digest(link.as_bytes()).iter().take(16).map(|byte| format!("{byte:02x}")).collect();
    format!("{SCHEME}release/{name}")
}

fn stream(release: &Release, time: i64) -> Value {
    let days = release.posted.map(|posted| (time - posted).max(0) / 86_400);
    let age = days.map(|days| match days {
        0 => "New today".to_owned(),
        1 => "1 day old".to_owned(),
        days if days < 730 => format!("{days} days old"),
        days => format!("{} years old", days / 365),
    });
    let about: Vec<String> = [Some(release.indexer.clone()), age].into_iter().flatten().collect();
    json!({
        "name": release.name, "description": about.join("\n"), "nzbUrl": name_of(&release.link),
        "behaviorHints": {
            "videoSize": (release.bytes > 0).then_some(release.bytes),
            "bingeGroup": nuvio_usenet::names::upload(&release.name).map(|upload| format!("nuvio-usenet|{upload}")),
        },
    })
}

/// Opens a release, in place of the one before.
pub async fn open(stream: &Stream, episode: Option<&Episode>) -> Result<engine::Opened> {
    let engine = ENGINE.get().context("This version comes without the Usenet engine")?;
    let link = stream.nzb_url.clone().unwrap_or_default();
    let own = is_usenet(&link);
    let nzb = match own {
        true => MEMORY.lock().unwrap().links.get(&link).cloned().context("Look for the streams again")?,
        false => link,
    };
    let servers = if stream.nzb_servers.is_empty() { known().addresses() } else { stream.nzb_servers.clone() };
    let headers = stream.behavior_hints.proxy_headers.as_ref().and_then(|headers| headers.request.as_ref());
    let wanted = engine::Wanted {
        nzb,
        servers,
        headers: headers.into_iter().flatten().map(|header| (header.name.clone(), header.value.clone())).collect(),
        file: stream.file_idx,
        file_name: stream.file_must_include.clone(),
        episode: episode.map(|episode| (episode.season, episode.number)),
        // An indexer can run at home, but an add-on has no business there.
        at_home: own,
    };
    engine.open(&wanted).await
}

pub async fn stop() {
    if let Some(engine) = ENGINE.get() {
        engine.stop().await;
    }
}

#[cfg(test)]
mod tests;
