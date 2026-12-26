//! Plugins: scripts by others that look for streams. A viewer adds the link of a repository, as in the phone app.
//!
//! What a repository offers takes part as add-ons whose address starts with [`SCHEME`], so the list of streams, the
//! next episode and downloads need nothing of their own. `crates/plug` runs the scripts.

use std::collections::{BTreeMap, HashMap};
use std::path::{Path, PathBuf};
use std::sync::{Arc, LazyLock, Mutex, RwLock};
use std::time::Duration;

use anyhow::{Context, Result, bail};
use nuvio_core::addons::normalize_manifest_url;
use nuvio_plug::{Plugin, Wanted, Web};
use reqwest::Client;
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use sha2::{Digest, Sha256};
use tokio::sync::Semaphore;

use crate::sources::{Source, fetch};
use crate::store::{Addon, now};
use crate::titles::text;

mod page;
mod rows;

pub use rows::{Shown, rows};

pub const SCHEME: &str = "nuvio-plugin://";
const MAX_MANIFEST: usize = 2 << 20;
const MAX_CODE: usize = 8 << 20;
/// Scripts are looked for again after this many seconds.
const FRESH: u64 = 6 * 60 * 60;
/// How many scripts run at once. A TV has less memory.
const AT_ONCE: usize = if cfg!(target_os = "android") { 3 } else { 10 };

static WEB: LazyLock<Option<Web>> = LazyLock::new(|| Web::new().ok());
static TURNS: Semaphore = Semaphore::const_new(AT_ONCE);
/// What each address of [`SCHEME`] stands for.
static KNOWN: RwLock<Option<Arc<Known>>> = RwLock::new(None);
/// TMDB's numbers for titles of IMDb, as add-ons told them.
static NUMBERS: Mutex<Option<HashMap<String, String>>> = Mutex::new(None);

#[derive(Default)]
struct Known {
    /// The plugins behind an address, and whether each has to say its name.
    groups: HashMap<String, (Vec<Ready>, bool)>,
}

#[derive(Clone)]
struct Ready {
    name: String,
    types: Vec<String>,
    plugin: Plugin,
}

/// Kept in a file of its own, `plugins.json`. The scripts lie beside it.
#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(default)]
pub struct Kept {
    pub on: bool,
    /// The list of streams names the repository instead of each plugin.
    pub grouped: bool,
    pub repositories: Vec<Repository>,
    /// What the viewer chose for a plugin, by its id.
    settings: BTreeMap<String, Value>,
    /// What was the same in the Nuvio account last time.
    agreed: Option<Agreed>,
    #[serde(skip)]
    folder: PathBuf,
}

impl Default for Kept {
    fn default() -> Self {
        Self {
            on: true,
            grouped: false,
            repositories: Vec::new(),
            settings: BTreeMap::new(),
            agreed: None,
            folder: PathBuf::new(),
        }
    }
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
pub struct Agreed {
    pub account: String,
    pub profile: i64,
    pub links: Vec<String>,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Repository {
    pub url: String,
    pub name: String,
    pub enabled: bool,
    /// When it was read, in seconds since 1970.
    pub read: u64,
    pub plugins: Vec<Offer>,
    #[serde(skip)]
    pub problem: String,
}

/// A plugin that a repository offers.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Offer {
    pub id: String,
    pub name: String,
    pub about: String,
    pub version: String,
    pub logo: Option<String>,
    types: Vec<String>,
    pub enabled: bool,
    /// Its own repository can switch it off, such as while a site is down.
    pub allowed: bool,
    pub has_settings: bool,
    #[serde(skip)]
    code: Arc<str>,
}

/// A short name for an address, which can be long and hold a key.
fn short(id: &str) -> String {
    Sha256::digest(id.as_bytes()).iter().take(8).map(|byte| format!("{byte:02x}")).collect()
}

/// The kind of a title as plugins name it.
fn plain_kind(kind: &str) -> String {
    match kind.to_lowercase().as_str() {
        "series" | "show" | "other" => "tv".to_owned(),
        kind => kind.to_owned(),
    }
}

impl Offer {
    fn read(entry: &Value, repository: &str) -> Option<Self> {
        let lists = |name: &str| -> Vec<String> {
            let list = entry.get(name).and_then(Value::as_array).into_iter().flatten();
            list.filter_map(Value::as_str).map(str::to_lowercase).collect()
        };
        // Written for the phone apps, so what names no computer means all that aren't an iPhone.
        let here = [std::env::consts::OS, if cfg!(target_os = "android") { "tv" } else { "desktop" }, "android"];
        let named = |list: Vec<String>, names: &[&str]| list.iter().any(|name| names.contains(&name.as_str()));
        let only = lists("supportedPlatforms");
        if (!only.is_empty() && !named(only, &here)) || named(lists("disabledPlatforms"), &here[..2]) {
            return None;
        }
        let types = lists("supportedTypes");
        let allowed = entry.get("enabled").and_then(Value::as_bool).unwrap_or(true);
        Some(Self {
            id: format!("{}:{}", repository.to_lowercase(), text(entry, &["id"])?),
            name: text(entry, &["name"])?,
            about: text(entry, &["description"]).unwrap_or_default(),
            version: text(entry, &["version"]).unwrap_or_default(),
            logo: text(entry, &["logo"]).filter(|url| url.starts_with("http")),
            types: if types.is_empty() { vec!["movie".into(), "tv".into()] } else { types },
            enabled: allowed,
            allowed,
            has_settings: entry.get("hasSettings").and_then(Value::as_bool).unwrap_or(false),
            code: "".into(),
        })
    }

    fn is_for(&self, kind: &str) -> bool {
        self.types.iter().any(|known| plain_kind(known) == kind)
    }

    pub fn runs(&self) -> bool {
        self.enabled && self.allowed && !self.code.is_empty()
    }
}

/// Reads a repository and the scripts it lists. `None` when the link leads to something else.
pub async fn read(client: &Client, typed: &str) -> Result<Option<Repository>> {
    let url = normalize_manifest_url(typed).context("Enter a link first")?;
    let manifest: Value = serde_json::from_slice(&fetch(client, &url, MAX_MANIFEST).await?).unwrap_or_default();
    let Some(entries) = manifest.get("scrapers").and_then(Value::as_array) else { return Ok(None) };
    let name = text(&manifest, &["name"]).context("The repository has no name")?;
    if entries.is_empty() {
        bail!("The repository has no plugins");
    }
    let base = url.split('?').next().unwrap_or_default().trim_end_matches("/manifest.json").to_owned();
    let scripts = entries.iter().filter_map(|entry| Some((Offer::read(entry, &url)?, text(entry, &["filename"])?)));
    let loads = scripts.map(async |(offer, file)| {
        let web = file.starts_with("https://") || file.starts_with("http://");
        let address = if web { file } else { format!("{base}/{}", file.trim_start_matches('/')) };
        let code = fetch(client, &address, MAX_CODE).await.ok()?;
        Some(Offer { code: String::from_utf8_lossy(&code).into(), ..offer })
    });
    let plugins: Vec<Offer> = futures_util::future::join_all(loads).await.into_iter().flatten().collect();
    if plugins.is_empty() {
        bail!("None of its plugins could be loaded");
    }
    Ok(Some(Repository { url, name, enabled: true, read: now(), plugins, problem: String::new() }))
}

impl Repository {
    /// One that is only known by its link so far, such as from the account.
    fn unread(url: String) -> Self {
        let name = url.split('/').nth(2).unwrap_or(&url).to_owned();
        Self { url, name, enabled: true, ..Self::default() }
    }

    /// Takes what was read just now, and keeps what the viewer switched off.
    fn renew(&mut self, mut new: Self) {
        for offer in &mut new.plugins {
            if let Some(old) = self.plugins.iter().find(|old| old.id == offer.id) {
                offer.enabled = old.enabled;
            }
        }
        new.enabled = self.enabled;
        *self = new;
    }
}

impl Kept {
    pub fn open(folder: &Path) -> Self {
        let kept = std::fs::read(folder.join("plugins.json")).ok().map(|bytes| {
            serde_json::from_slice(&bytes).unwrap_or_else(|_| {
                // Keep a damaged file for repair instead of writing over it.
                let _ = std::fs::rename(folder.join("plugins.json"), folder.join("plugins.damaged.json"));
                Self::default()
            })
        });
        let mut kept: Self = kept.unwrap_or_default();
        kept.folder = folder.to_owned();
        for repository in &mut kept.repositories {
            for offer in &mut repository.plugins {
                let code = std::fs::read_to_string(folder.join("plugins").join(short(&offer.id)));
                match code {
                    Ok(code) => offer.code = code.into(),
                    Err(_) => repository.read = 0,
                }
            }
        }
        kept
    }

    pub fn save(&self) {
        if let Err(error) = crate::store::replace_private(&self.folder.join("plugins.json"), self) {
            eprintln!("Could not save the plugins: {error}");
        }
    }

    /// Writes the scripts of a repository, and removes those that belong to none any more.
    fn save_scripts(&self, url: &str) {
        let folder = self.folder.join("plugins");
        let _ = std::fs::create_dir_all(&folder);
        for offer in self.repositories.iter().filter(|known| known.url == url).flat_map(|known| &known.plugins) {
            let _ = crate::store::write_private(&folder.join(short(&offer.id)), offer.code.as_bytes());
        }
        let known: Vec<String> = self.offers().map(|(_, offer)| short(&offer.id)).collect();
        for file in std::fs::read_dir(&folder).into_iter().flatten().flatten() {
            if !known.iter().any(|known| file.file_name() == known.as_str()) {
                let _ = std::fs::remove_file(file.path());
            }
        }
    }

    /// Drops the settings, which may hold keys, and the scripts of repositories that are gone.
    pub fn tidy(&mut self) {
        let links: Vec<String> = self.repositories.iter().map(|known| format!("{}:", known.url)).collect();
        self.settings.retain(|id, _| links.iter().any(|link| id.starts_with(link)));
        self.save_scripts("");
    }

    /// Every plugin with its repository, in the order of the settings.
    pub fn offers(&self) -> impl Iterator<Item = (&Repository, &Offer)> {
        self.repositories.iter().flat_map(|repository| repository.plugins.iter().map(move |offer| (repository, offer)))
    }

    fn offer_mut(&mut self, at: usize) -> Option<&mut Offer> {
        self.repositories.iter_mut().flat_map(|repository| &mut repository.plugins).nth(at)
    }

    fn ready(&self, offer: &Offer, tmdb_key: &str) -> Ready {
        let plugin = Plugin {
            id: offer.id.clone(),
            code: offer.code.to_string(),
            settings: self.settings.get(&offer.id).cloned().unwrap_or_default(),
            tmdb_key: tmdb_key.to_owned(),
        };
        Ready { name: offer.name.clone(), types: offer.types.clone(), plugin }
    }

    /// The plugins as add-ons, which [`answer`] knows from now on.
    pub fn sources(&self, tmdb_key: &str) -> Vec<Source> {
        let mut known = Known::default();
        let mut sources = Vec::new();
        for repository in self.repositories.iter().filter(|repository| self.on && repository.enabled) {
            let running: Vec<&Offer> = repository.plugins.iter().filter(|offer| offer.runs()).collect();
            let groups: Vec<(&str, &str, Option<&String>, Vec<&Offer>)> = if self.grouped {
                vec![(&repository.url, &repository.name, None, running)]
            } else {
                running.iter().map(|offer| (&*offer.id, &*offer.name, offer.logo.as_ref(), vec![*offer])).collect()
            };
            for (id, name, logo, offers) in groups.into_iter().filter(|group| !group.3.is_empty()) {
                let mut kinds: Vec<String> = offers.iter().flat_map(|offer| &offer.types).cloned().collect();
                if offers.iter().any(|offer| offer.is_for("tv")) {
                    kinds.push("series".into());
                }
                kinds.sort();
                kinds.dedup();
                let address = short(id);
                let manifest = json!({
                    "id": format!("nuvio.plugin.{address}"), "name": name, "version": "1", "logo": logo,
                    "types": kinds, "catalogs": [], "idPrefixes": ["tt", "tmdb:"],
                    "resources": [{ "name": "stream", "types": kinds, "idPrefixes": ["tt", "tmdb:"] }],
                });
                let url = format!("{SCHEME}{address}/manifest.json");
                sources.push(Addon { url, manifest: manifest.to_string(), enabled: true });
                let ready = offers.iter().map(|offer| self.ready(offer, tmdb_key)).collect();
                known.groups.insert(address, (ready, self.grouped));
            }
        }
        *KNOWN.write().unwrap() = Some(Arc::new(known));
        crate::sources::enabled(&sources)
    }

    /// Whether this repository was read long enough ago to look for new versions.
    fn is_due(repository: &Repository, now: u64) -> bool {
        now.saturating_sub(repository.read) >= FRESH || repository.read > now
    }

    /// The links after a look at those in the account, and whether the account has to learn them.
    fn agree(&mut self, account: &str, profile: i64, theirs: &[String]) -> bool {
        let same = self.agreed.take().filter(|agreed| agreed.account == account && agreed.profile == profile);
        let before = same.map(|agreed| agreed.links).unwrap_or_default();
        let mine: Vec<String> = self.repositories.iter().map(|repository| repository.url.clone()).collect();
        let mut links: Vec<String> = Vec::new();
        for link in theirs {
            // What was removed here since goes there too.
            if !links.contains(link) && (mine.contains(link) || !before.contains(link)) {
                links.push(link.clone());
            }
        }
        for link in &mine {
            if !links.contains(link) && !before.contains(link) {
                links.push(link.clone());
            }
        }
        let mut old = std::mem::take(&mut self.repositories);
        for link in &links {
            let known = old.iter().position(|repository| repository.url == *link);
            self.repositories.push(match known {
                Some(at) => old.swap_remove(at),
                None => Repository::unread(link.clone()),
            });
        }
        let news = links != theirs;
        self.agreed = Some(Agreed { account: account.to_owned(), profile, links });
        news
    }

    /// Whether they came with another account, or with another profile when one is named.
    pub fn is_of_other(&self, account: &str, profile: Option<i64>) -> bool {
        let other = |agreed: &Agreed| agreed.account != account || profile.is_some_and(|now| now != agreed.profile);
        self.agreed.as_ref().is_some_and(other)
    }

    /// Takes away what came with an account, such as after signing out.
    fn forget_account(&mut self) {
        if let Some(agreed) = self.agreed.take() {
            self.repositories.retain(|repository| !agreed.links.contains(&repository.url));
        }
    }
}

/// Remembers TMDB's number of a title when an add-on tells it.
pub fn number(id: &str, meta: &Value) {
    let number = match meta.get("moviedb_id") {
        Some(Value::Number(number)) => number.to_string(),
        Some(Value::String(number)) if number.bytes().all(|byte| byte.is_ascii_digit()) => number.clone(),
        _ => return,
    };
    if id.starts_with("tt") && !number.is_empty() {
        NUMBERS.lock().unwrap().get_or_insert_default().insert(id.to_owned(), number);
    }
}

/// TMDB's number of a title, when it is known already.
pub fn known_number(id: &str) -> Option<String> {
    NUMBERS.lock().unwrap().as_ref()?.get(id).cloned()
}

pub fn is_plugin(url: &str) -> bool {
    url.starts_with(SCHEME)
}

/// A film or episode as the add-ons name it: its title, and the season and number.
pub fn parts(video: &str) -> (&str, Option<(i64, i64)>) {
    let mut from_end = video.rsplitn(3, ':');
    let (number, season, title) = (from_end.next(), from_end.next(), from_end.next());
    let place = season.and_then(|season| season.parse().ok()).zip(number.and_then(|number| number.parse().ok()));
    match (title, place) {
        (Some(title), Some(place)) if title != "tmdb" => (title, Some(place)),
        _ => (video, None),
    }
}

/// Answers what the app asked the add-on of a plugin or repository.
pub async fn answer(client: &Client, url: &str) -> Result<Value> {
    let path = url.strip_prefix(SCHEME).context("Not a plugin")?;
    let path = path.strip_suffix(".json").unwrap_or(path);
    let mut path = path.splitn(4, '/');
    let (address, _, kind) = (path.next().unwrap_or_default(), path.next(), path.next().unwrap_or_default());
    let video = percent_encoding::percent_decode_str(path.next().unwrap_or_default()).decode_utf8_lossy();
    let known = KNOWN.read().unwrap().clone().unwrap_or_default();
    let (all, named) = known.groups.get(address).context("This plugin was removed")?;
    let (title, place) = parts(&video);
    let kind = plain_kind(kind);
    let key = all.first().map(|ready| ready.plugin.tmdb_key.as_str()).unwrap_or_default();
    let id = numbered(client, key, title, &kind).await;
    let asked = all.iter().filter(|ready| ready.types.iter().any(|known| plain_kind(known) == kind));
    let answers = futures_util::future::join_all(asked.map(|ready| ask(ready, &id, &kind, place, *named))).await;
    let mut streams = Vec::new();
    let mut problem = None;
    for answer in answers {
        match answer {
            Ok(found) => streams.extend(found),
            Err(error) => problem = Some(error),
        }
    }
    match problem {
        Some(problem) if streams.is_empty() => Err(problem),
        _ => Ok(json!({ "streams": streams })),
    }
}

/// TMDB's number for a title, which plugins go by. Without one they get IMDb's id.
async fn numbered(client: &Client, key: &str, title: &str, kind: &str) -> String {
    if let Some(number) = title.strip_prefix("tmdb:") {
        return number.to_owned();
    }
    let known = NUMBERS.lock().unwrap().as_ref().and_then(|numbers| numbers.get(title).cloned());
    if let Some(number) = known {
        return number;
    }
    if !key.is_empty()
        && let Ok(Some(number)) = crate::tmdb::find(client, key, title, kind).await
    {
        NUMBERS.lock().unwrap().get_or_insert_default().insert(title.to_owned(), number.clone());
        return number;
    }
    title.to_owned()
}

async fn ask(ready: &Ready, id: &str, kind: &str, place: Option<(i64, i64)>, named: bool) -> Result<Vec<Value>> {
    // One that says "series" wants to hear it.
    let series = kind == "tv" && place.is_some() && ready.types.iter().any(|known| known == "series");
    let media = if series { "series" } else { kind }.to_owned();
    let web = WEB.as_ref().context("The network can't be used")?;
    let _turn = TURNS.acquire().await?;
    let mut found = nuvio_plug::find(web, ready.plugin.clone(), Wanted { id: id.to_owned(), media, place }).await?;
    if named {
        for stream in &mut found {
            let detail = stream["description"].as_str().unwrap_or_default();
            let detail = if detail.is_empty() { ready.name.clone() } else { format!("{} • {detail}", ready.name) };
            stream["description"] = detail.into();
        }
    }
    Ok(found)
}

/// Asks a plugin for streams of a title that everybody has.
async fn try_out(ready: Ready) -> Result<usize> {
    let film = ready.types.iter().any(|kind| plain_kind(kind) == "movie");
    // The Matrix, or the first episode of Game of Thrones.
    let (id, kind, place) = if film { ("603", "movie", None) } else { ("1399", "tv", Some((1, 1))) };
    Ok(tokio::time::timeout(Duration::from_secs(65), ask(&ready, id, kind, place, false)).await??.len())
}

/// The rows that a plugin wants in the settings.
async fn wishes(ready: Ready) -> Result<Vec<Value>> {
    let web = WEB.as_ref().context("The network can't be used")?;
    let _turn = TURNS.acquire().await?;
    nuvio_plug::settings(web, ready.plugin).await
}

#[cfg(test)]
mod tests;
