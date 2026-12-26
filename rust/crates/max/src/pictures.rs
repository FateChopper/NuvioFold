//! Loads pictures for the cards that can be seen, and keeps a limited number of them.

use std::collections::{HashMap, HashSet};
use std::hash::{DefaultHasher, Hash, Hasher};
use std::path::{Path, PathBuf};
use std::sync::{Arc, LazyLock, Mutex, PoisonError};
use std::time::SystemTime;

use anyhow::Result;
use reqwest::Client;
use slint::Image;
use tokio::sync::Semaphore;

use crate::art::{self, Picture, Shape};
use crate::sources::fetch;

const MAX_BYTES: usize = 20 * 1024 * 1024;
const MAX_ON_DISK: u64 = 400 * 1024 * 1024;

/// Marks the name of a collection's cover, which is put together from a picture and a logo.
pub const COVER: &str = "cover:";

pub type Key = (String, Shape);

pub struct Pictures {
    ready: HashMap<Key, (Image, u64)>,
    waiting: HashSet<Key>,
    failed: HashSet<Key>,
    clock: u64,
    /// How many to keep. A TV has far less memory than a computer.
    pub keep: usize,
    pub folder: PathBuf,
    pub gates: Arc<Gates>,
}

/// How many pictures one server is asked for at once. Each has its own turns, so that one that doesn't answer keeps no
/// other's pictures waiting.
#[derive(Default)]
pub struct Gates(Mutex<HashMap<String, Arc<Semaphore>>>);

impl Gates {
    const AT_ONCE: usize = 8;

    fn of(&self, url: &str) -> Arc<Semaphore> {
        // The covers of the collections all come from the same place.
        let server = url.split_once("://").map_or("", |(_, rest)| rest.split('/').next().unwrap_or(rest));
        let mut gates = self.0.lock().unwrap_or_else(PoisonError::into_inner);
        gates.entry(server.to_owned()).or_insert_with(|| Arc::new(Semaphore::new(Self::AT_ONCE))).clone()
    }
}

/// Reading and resizing pictures takes the whole of a processor's core. Half of them stay free for what moves.
static HANDS: LazyLock<Semaphore> =
    LazyLock::new(|| Semaphore::new(std::thread::available_parallelism().map_or(1, |cores| cores.get() / 2).max(1)));

/// Does work on pictures away from the UI, with only as many others at once as this device can bear.
pub async fn by_hand<T: Send + 'static>(work: impl FnOnce() -> T + Send + 'static) -> Result<T> {
    let _hand = HANDS.acquire().await?;
    Ok(tokio::task::spawn_blocking(work).await?)
}

impl Pictures {
    pub fn new(folder: PathBuf, keep: usize) -> Self {
        Self {
            ready: HashMap::new(),
            waiting: HashSet::new(),
            failed: HashSet::new(),
            clock: 0,
            keep,
            folder,
            gates: Arc::default(),
        }
    }

    pub fn get(&mut self, key: &Key) -> Option<Image> {
        self.clock += 1;
        let (image, used) = self.ready.get_mut(key)?;
        *used = self.clock;
        Some(image.clone())
    }

    /// Whether the caller should load this picture now.
    pub fn claim(&mut self, key: &Key) -> bool {
        !self.ready.contains_key(key) && !self.failed.contains(key) && self.waiting.insert(key.clone())
    }

    /// Nothing is being loaded.
    pub fn settled(&self) -> bool {
        self.waiting.is_empty()
    }

    /// Stores a loaded picture and returns the ones dropped to make room.
    pub fn arrived(&mut self, key: Key, picture: Option<Picture>) -> Vec<Key> {
        self.waiting.remove(&key);
        self.clock += 1;
        let Some(picture) = picture else {
            // The covers are on Home all the time, so they are asked for again once there is internet.
            if !key.0.starts_with(COVER) {
                self.failed.insert(key);
            }
            return Vec::new();
        };
        self.ready.insert(key, (Image::from_rgba8(picture), self.clock));
        let mut dropped = Vec::new();
        while self.ready.len() > self.keep {
            let Some(oldest) = self.ready.iter().min_by_key(|(_, (_, used))| *used).map(|(key, _)| key.clone()) else {
                break;
            };
            self.ready.remove(&oldest);
            dropped.push(oldest);
        }
        dropped
    }
}

/// How many pictures to keep. Google asks apps on a TV with 1 GB to stay under 200 MB in all, and one poster is
/// about half a megabyte.
pub fn how_many(tv: bool) -> usize {
    const SMALL: u64 = 1_700_000;
    match tv {
        false => 360,
        true if memory().is_some_and(|kilobytes| kilobytes < SMALL) => 90,
        true => 160,
    }
}

/// This device's memory in kilobytes, on Android and Linux.
pub fn memory() -> Option<u64> {
    total(&std::fs::read_to_string("/proc/meminfo").ok()?)
}

fn total(info: &str) -> Option<u64> {
    info.lines().find_map(|line| line.strip_prefix("MemTotal:"))?.split_whitespace().next()?.parse().ok()
}

/// How wide the art behind the screens is made, for a window this many pixels wide. Never more than the window can
/// show, or than a TV with little memory can bear.
pub fn scene_width(tv: bool, window: u32) -> u32 {
    let most = match memory() {
        _ if !tv => 3840,
        Some(kilobytes) if kilobytes < 3_000_000 => 1280,
        _ => 3840,
    };
    let least = if tv { 1280 } else { 1920 };
    [1280, 1920, 2560, 3840].into_iter().find(|width| *width >= window).unwrap_or(3840).clamp(least, most)
}

/// Where the same art is kept in its full size, on the services that say.
pub fn largest(url: &str) -> Option<String> {
    if let Some((before, after)) = url.split_once("://image.tmdb.org/t/p/w") {
        let (_, name) = after.split_once('/')?;
        return Some(format!("{before}://image.tmdb.org/t/p/original/{name}"));
    }
    let (before, after) = url.split_once("://images.metahub.space/background/")?;
    let (size, name) = after.split_once('/')?;
    (size != "big").then(|| format!("{before}://images.metahub.space/background/big/{name}"))
}

/// The art for behind a screen: the largest there is for a window that can show it.
pub async fn wide_art(client: &Client, folder: &Path, url: &str, width: u32) -> Result<Vec<u8>> {
    if width > 1280
        && let Some(large) = largest(url)
        && let Ok(bytes) = download(client, folder, &large).await
    {
        return Ok(bytes);
    }
    download(client, folder, url).await
}

pub async fn load(client: &Client, gates: &Gates, folder: &Path, key: &Key, width: u32) -> Result<Picture> {
    let gate = gates.of(&key.0);
    let _turn = gate.acquire().await?;
    let shape = key.1;
    if let Some(id) = key.0.strip_prefix(COVER) {
        return crate::covers::load(client, folder, id, shape, width).await;
    }
    let bytes = match crate::posters::load(client, folder, &key.0).await {
        Some(rated) => rated?,
        None => download(client, folder, &key.0).await?,
    };
    by_hand(move || art::picture(&bytes, shape, width)).await?
}

/// The picture's bytes, from the disk when it was loaded before.
pub async fn download(client: &Client, folder: &Path, url: &str) -> Result<Vec<u8>> {
    let mut hasher = DefaultHasher::new();
    url.hash(&mut hasher);
    let file = folder.join(format!("{:016x}", hasher.finish()));
    if let Ok(bytes) = tokio::fs::read(&file).await {
        return Ok(bytes);
    }
    let bytes = fetch(client, url, MAX_BYTES).await?;
    let part = file.with_extension(format!("{:08x}", rand::random::<u32>()));
    if tokio::fs::write(&part, &bytes).await.is_ok() {
        let _ = tokio::fs::rename(&part, &file).await;
    }
    Ok(bytes)
}

pub fn clear(folder: &Path) {
    for entry in std::fs::read_dir(folder).into_iter().flatten().flatten() {
        let _ = std::fs::remove_file(entry.path());
    }
}

/// Removes the oldest pictures when the folder has grown too large.
pub fn tidy(folder: &Path) {
    let _ = std::fs::create_dir_all(folder);
    let Ok(entries) = std::fs::read_dir(folder) else { return };
    let mut files: Vec<(SystemTime, u64, PathBuf)> = entries
        .flatten()
        .filter_map(|entry| {
            let facts = entry.metadata().ok().filter(std::fs::Metadata::is_file)?;
            Some((facts.modified().ok()?, facts.len(), entry.path()))
        })
        .collect();
    let mut total: u64 = files.iter().map(|(_, size, _)| size).sum();
    files.sort();
    for (_, size, path) in files {
        if total <= MAX_ON_DISK {
            break;
        }
        if std::fs::remove_file(path).is_ok() {
            total -= size;
        }
    }
}
