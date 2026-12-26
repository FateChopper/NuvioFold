//! The models that upscale: the ones in the app, and newer ones from the project's website, which need no new
//! version of the app. `tools/publish_models.py` makes the list there and signs it.
//!
//! On the phone, `ModelCatalogue.kt`, `ModelStore.kt` and `ModelUpdates.kt` follow the same rules.

use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::time::{Duration, SystemTime};
use std::{fs, io};

use anyhow::{Context, Result, ensure};
use aws_lc_rs::signature::{ECDSA_P256_SHA256_ASN1, UnparsedPublicKey};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};

use crate::app::{App, post};
use crate::upscale::Mode;

const PLACE: &str = match option_env!("NUVIO_MAX_MODELS") {
    Some(place) => place,
    None => "https://fatechopper.github.io/NuvioMax/site/",
};
/// Raised when a set needs something that older apps can't do.
const FORMAT: u32 = 1;
const LARGEST_LIST: usize = 256 << 10;
const LARGEST_FILE: usize = 4 << 20;
const EVERY: Duration = Duration::from_secs(24 * 60 * 60);
/// The start of the app has better things to do.
const AFTER_START: Duration = Duration::from_secs(20);
/// The public half as a point on the curve. The private half is kept with the project's signing keys.
const KEY: [u8; 65] = [
    0x04, 0x7c, 0x4d, 0x8e, 0x4b, 0xf3, 0x7a, 0x2a, 0x00, 0x7e, 0xf7, 0xb3, 0xdd, 0xd7, 0x69, 0xd6, 0x3f, 0x97, 0x5a,
    0xf2, 0xfe, 0x96, 0x9c, 0xf2, 0x28, 0xd9, 0x7d, 0xe1, 0xb2, 0x03, 0x8f, 0xef, 0xe5, 0x93, 0x71, 0x93, 0xe2, 0x21,
    0x23, 0x0c, 0xa7, 0x0d, 0x9d, 0xae, 0x3c, 0x18, 0xa1, 0xbb, 0x16, 0x96, 0x1c, 0x91, 0x47, 0x90, 0xa6, 0xae, 0xaa,
    0x10, 0x5e, 0xdd, 0x97, 0xb8, 0xca, 0x8c, 0x86,
];

#[derive(Debug, Clone, Deserialize)]
struct Catalogue {
    format: u32,
    /// Counts up with every set.
    number: u32,
    models: Vec<Entry>,
    film: Vec<String>,
    anime: Vec<String>,
    /// For the highest quality. Sets for older apps lack it.
    #[serde(default)]
    maximum: Maximum,
    files: HashMap<String, Facts>,
}

/// Best first. Each is one model, or several that run after each other, every one doubling the picture again.
#[derive(Debug, Clone, Default, Deserialize)]
#[serde(default)]
struct Maximum {
    film: Vec<Vec<String>>,
    anime: Vec<Vec<String>>,
}

#[derive(Debug, Clone, Deserialize)]
struct Entry {
    id: String,
    file: String,
    work: f64,
}

#[derive(Debug, Clone, PartialEq, Deserialize)]
struct Facts {
    size: usize,
    sha256: String,
}

/// A catalogue as text, and the project's signature of exactly that text.
#[derive(Debug, Clone, Serialize, Deserialize)]
struct Signed {
    catalogue: String,
    signature: String,
}

/// Normally one set, or one for each format while older apps are still about.
#[derive(Debug, Deserialize)]
struct Feed {
    sets: Vec<Signed>,
}

#[derive(Debug)]
pub struct Model {
    pub file: String,
    /// The same for the same file, whatever set it is in.
    pub sum: String,
    /// Multiplications per video pixel, for guessing its time from another model's.
    #[cfg_attr(target_os = "android", allow(dead_code))]
    pub work: f64,
}

/// Models that work together.
#[derive(Debug)]
pub struct Set {
    pub number: u32,
    pub models: Vec<Model>,
    /// Best first, as places in `models`. On Android the player reads the list itself.
    #[cfg_attr(target_os = "android", allow(dead_code))]
    pub film: Vec<usize>,
    #[cfg_attr(target_os = "android", allow(dead_code))]
    pub anime: Vec<usize>,
    /// The same for the highest quality, with the models that run after each other.
    #[cfg_attr(target_os = "android", allow(dead_code))]
    pub maximum_film: Vec<Vec<usize>>,
    #[cfg_attr(target_os = "android", allow(dead_code))]
    pub maximum_anime: Vec<Vec<usize>>,
    /// Where the files are. The ones in the app have none.
    pub folder: Option<PathBuf>,
}

impl Catalogue {
    fn read(text: &str) -> Result<Self> {
        let catalogue: Self = serde_json::from_str(text)?;
        let known = |id: &String| catalogue.models.iter().filter(|model| model.id == *id).count() == 1;
        let name = |file: &str| {
            file.ends_with(".glsl")
                && file.starts_with(|c: char| c.is_ascii_alphanumeric())
                && file.chars().all(|c| c.is_ascii_alphanumeric() || "-_.".contains(c))
        };
        ensure!(catalogue.format == FORMAT, "Made for another version of the app");
        ensure!(catalogue.number > 0 && !catalogue.film.is_empty() && !catalogue.anime.is_empty(), "Incomplete");
        ensure!(catalogue.film.iter().chain(&catalogue.anime).all(known), "Names an unknown model");
        let chains = || catalogue.maximum.film.iter().chain(&catalogue.maximum.anime);
        ensure!(chains().flatten().all(known), "Names an unknown model");
        ensure!(chains().all(|chain| (1..=2).contains(&chain.len())), "Runs an unlikely number of models");
        for model in &catalogue.models {
            ensure!(model.work.is_finite() && model.work > 0.0, "Unlikely work");
            let facts = catalogue.files.get(&model.file).context("A file isn't listed")?;
            ensure!(name(&model.file) && (1..=LARGEST_FILE).contains(&facts.size), "Names an unlikely file");
        }
        Ok(catalogue)
    }

    fn set(&self, folder: Option<PathBuf>) -> Set {
        let place = |id: &String| self.models.iter().position(|model| model.id == *id);
        let chains = |chains: &[Vec<String>], single: &[String]| -> Vec<Vec<usize>> {
            if chains.is_empty() {
                return single.iter().filter_map(place).map(|model| vec![model]).collect();
            }
            chains.iter().map(|chain| chain.iter().filter_map(place).collect()).collect()
        };
        Set {
            number: self.number,
            models: self
                .models
                .iter()
                .map(|model| Model {
                    file: model.file.clone(),
                    sum: self.files[&model.file].sha256.clone(),
                    work: model.work,
                })
                .collect(),
            film: self.film.iter().filter_map(place).collect(),
            anime: self.anime.iter().filter_map(place).collect(),
            maximum_film: chains(&self.maximum.film, &self.film),
            maximum_anime: chains(&self.maximum.anime, &self.anime),
            folder,
        }
    }

    fn check(&self, file: &str, bytes: &[u8]) -> Result<()> {
        let facts = self.files.get(file).context("A file isn't listed")?;
        let sum: String = Sha256::digest(bytes).iter().map(|byte| format!("{byte:02x}")).collect();
        ensure!(bytes.len() == facts.size && sum == facts.sha256, "{file} isn't the listed file");
        Ok(())
    }
}

impl Signed {
    fn open(&self, key: &[u8]) -> Result<Catalogue> {
        use base64::Engine;
        let signature = base64::engine::general_purpose::STANDARD.decode(&self.signature)?;
        UnparsedPublicKey::new(&ECDSA_P256_SHA256_ASN1, key)
            .verify(self.catalogue.as_bytes(), &signature)
            .ok()
            .context("The list isn't from the project")?;
        Catalogue::read(&self.catalogue)
    }
}

macro_rules! built_in {
    ($($file:literal)*) => {
        /// The text of a model in the app. Android's player reads its own from the app's assets.
        #[cfg(not(target_os = "android"))]
        fn built_in_text(file: &str) -> Option<&'static str> {
            match file {
                $($file => Some(include_str!(concat!("../models/", $file))),)*
                _ => None,
            }
        }
    };
}
built_in! {
    "Anime4K_Upscale_CNN_x2_S.glsl"
    "Anime4K_Upscale_CNN_x2_M.glsl"
    "FSRCNNX_x2_8-0-4-1.glsl"
    "FSRCNNX_x2_16-0-4-1.glsl"
    "ArtCNN_C4F16.glsl"
    "ArtCNN_C4F16_DS.glsl"
}
#[cfg(target_os = "android")]
fn built_in_text(_file: &str) -> Option<&'static str> {
    None
}

impl Set {
    pub fn built_in() -> Self {
        Catalogue::read(include_str!("../models/catalogue.json")).expect("the app's own list is valid").set(None)
    }

    /// A model as a file that mpv can read. Those in the app are written to `folder` first.
    #[cfg(not(target_os = "android"))]
    pub fn path(&self, model: usize, folder: &Path) -> io::Result<PathBuf> {
        let name = &self.models[model].file;
        if let Some(own) = &self.folder {
            return Ok(own.join(name));
        }
        written(folder, name, built_in_text(name).ok_or(io::ErrorKind::NotFound)?)
    }
}

/// A shader of the app as a file in `folder`, for mpv.
#[cfg(not(target_os = "android"))]
pub fn written(folder: &Path, name: &str, text: &str) -> io::Result<PathBuf> {
    let file = folder.join(name);
    // Also replaces a file from another version or an interrupted write.
    if fs::read(&file).ok().as_deref() != Some(text.as_bytes()) {
        fs::create_dir_all(folder)?;
        fs::write(&file, text)?;
    }
    Ok(file)
}

/// The downloaded sets, each in a folder named by its number.
#[derive(Clone)]
struct Store {
    folder: PathBuf,
}

const CATALOGUE: &str = "catalogue.json";
const SIGNATURE: &str = "catalogue.sig";
const REJECTED: &str = "rejected";
const LOOKED: &str = "looked";

impl Store {
    fn new(data: &Path) -> Self {
        Self { folder: data.join("newer-models") }
    }

    /// The newest set on this device. Its files are checked again, and whatever is wrong with them, the ones in the
    /// app are left.
    fn newest(&self, key: &[u8]) -> Set {
        let built_in = Set::built_in();
        let mut best: Option<(u32, PathBuf, Catalogue)> = None;
        let mut old = Vec::new();
        for folder in fs::read_dir(&self.folder).into_iter().flatten().flatten().map(|entry| entry.path()) {
            if !folder.is_dir() {
                continue;
            }
            let number = |catalogue: &Catalogue| best.as_ref().is_none_or(|(number, ..)| catalogue.number > *number);
            match self.open(&folder, key) {
                Ok(catalogue)
                    if catalogue.number > built_in.number
                        && catalogue.number > self.rejected()
                        && number(&catalogue) =>
                {
                    old.extend(best.replace((catalogue.number, folder, catalogue)).map(|(_, folder, _)| folder));
                }
                _ => old.push(folder),
            }
        }
        for folder in old {
            let _ = fs::remove_dir_all(folder);
        }
        best.map_or(built_in, |(_, folder, catalogue)| catalogue.set(Some(folder)))
    }

    fn open(&self, folder: &Path, key: &[u8]) -> Result<Catalogue> {
        let signed = Signed {
            catalogue: fs::read_to_string(folder.join(CATALOGUE))?,
            signature: fs::read_to_string(folder.join(SIGNATURE))?,
        };
        let catalogue = signed.open(key)?;
        for model in &catalogue.models {
            catalogue.check(&model.file, &fs::read(folder.join(&model.file))?)?;
        }
        Ok(catalogue)
    }

    fn add(&self, signed: &Signed, catalogue: &Catalogue, files: &[(String, Vec<u8>)]) -> Result<Set> {
        let folder = self.folder.join(catalogue.number.to_string());
        let unfinished = self.folder.join(format!("{}.new", catalogue.number));
        let _ = fs::remove_dir_all(&unfinished);
        let _ = fs::remove_dir_all(&folder);
        fs::create_dir_all(&unfinished)?;
        for (name, bytes) in files {
            fs::write(unfinished.join(name), bytes)?;
        }
        fs::write(unfinished.join(CATALOGUE), &signed.catalogue)?;
        fs::write(unfinished.join(SIGNATURE), &signed.signature)?;
        fs::rename(&unfinished, &folder)?;
        Ok(catalogue.set(Some(folder)))
    }

    fn rejected(&self) -> u32 {
        fs::read_to_string(self.folder.join(REJECTED)).ok().and_then(|text| text.trim().parse().ok()).unwrap_or(0)
    }

    #[cfg(any(test, not(target_os = "android")))]
    fn reject(&self, number: u32) {
        let _ = fs::write(self.folder.join(REJECTED), number.to_string());
    }

    /// Whether the website was asked in the last day.
    fn looked(&self) -> bool {
        let when = fs::metadata(self.folder.join(LOOKED)).and_then(|file| file.modified());
        // A clock that was set back doesn't stop this for years.
        when.is_ok_and(|when| SystemTime::now().duration_since(when).is_ok_and(|since| since < EVERY))
    }

    fn mark_looked(&self) -> io::Result<()> {
        fs::create_dir_all(&self.folder)?;
        fs::write(self.folder.join(LOOKED), "")
    }

    /// Loads the website's set when it is newer than `have`.
    async fn update(&self, client: &reqwest::Client, place: &str, key: &[u8], have: &Set) -> Result<Option<Set>> {
        let feed: Feed = serde_json::from_slice(&load(client, &format!("{place}models.json"), LARGEST_LIST).await?)?;
        let newest = feed
            .sets
            .iter()
            .filter_map(|signed| Some((signed, signed.open(key).ok()?)))
            .max_by_key(|(_, catalogue)| catalogue.number);
        let Some((signed, catalogue)) = newest else { return Ok(None) };
        if catalogue.number <= have.number || catalogue.number <= self.rejected() {
            return Ok(None);
        }
        let mut files = Vec::new();
        for Entry { file, .. } in &catalogue.models {
            let facts = &catalogue.files[file];
            // Most sets change one model.
            let bytes = match have.bytes(file, &facts.sha256) {
                Some(bytes) => bytes,
                None => load(client, &format!("{place}models/{}/{file}", catalogue.number), facts.size).await?,
            };
            catalogue.check(file, &bytes)?;
            files.push((file.clone(), bytes));
        }
        self.add(signed, &catalogue, &files).map(Some)
    }
}

impl Set {
    fn bytes(&self, file: &str, sum: &str) -> Option<Vec<u8>> {
        self.models.iter().find(|model| model.file == file && model.sum == sum)?;
        match &self.folder {
            Some(folder) => fs::read(folder.join(file)).ok(),
            None => built_in_text(file).map(|text| text.as_bytes().to_vec()),
        }
    }
}

async fn load(client: &reqwest::Client, url: &str, most: usize) -> Result<Vec<u8>> {
    let mut answer = client.get(url).timeout(Duration::from_secs(60)).send().await?.error_for_status()?;
    let mut bytes = Vec::new();
    while let Some(chunk) = answer.chunk().await? {
        bytes.extend_from_slice(&chunk);
        ensure!(bytes.len() <= most, "{url} is larger than expected");
    }
    Ok(bytes)
}

impl App {
    /// Takes the newest models on this device, and asks the website for newer ones now and then.
    pub fn look_for_models_soon(&self) {
        let store = Store::new(&self.data_folder);
        self.spawn(async move {
            let Ok(set) = tokio::task::spawn_blocking(move || store.newest(&KEY)).await else { return };
            post(|app| app.models = Arc::new(set));
            loop {
                tokio::time::sleep(AFTER_START).await;
                post(|app| app.look_for_models());
                // For a TV that never closes the app.
                tokio::time::sleep(EVERY).await;
            }
        });
    }

    /// Looks at most once a day, and only when they are used. What it finds is for the next video.
    pub fn look_for_models(&self) {
        let store = Store::new(&self.data_folder);
        if self.store.data.settings.upscaling == Mode::Off || store.looked() {
            return;
        }
        let (client, have) = (self.client.clone(), self.models.clone());
        self.spawn(async move {
            match store.update(&client, PLACE, &KEY, &have).await {
                Ok(found) => {
                    let _ = store.mark_looked();
                    if let Some(set) = found {
                        post(move |app| app.models = Arc::new(set));
                    }
                }
                // Offline, or the website has a bad day. The models on the device go on working.
                Err(error) => eprintln!("No news about models: {error}"),
            }
        });
    }

    /// This device can't run these models, so it goes back to the ones in the app.
    #[cfg(not(target_os = "android"))]
    pub fn reject_models(&mut self, number: u32) {
        if number > 0 && self.models.number == number && self.models.folder.is_some() {
            Store::new(&self.data_folder).reject(number);
            self.models = Arc::new(Set::built_in());
        }
    }
}

#[cfg(test)]
mod tests {
    use aws_lc_rs::rand::SystemRandom;
    use aws_lc_rs::signature::{ECDSA_P256_SHA256_ASN1_SIGNING, EcdsaKeyPair, KeyPair};
    use base64::Engine;
    use tokio::io::{AsyncReadExt, AsyncWriteExt};

    use super::*;

    /// A website with one set, signed by a key of its own.
    struct Site {
        pair: EcdsaKeyPair,
        files: HashMap<String, Vec<u8>>,
    }

    const NEW: &str = "//!HOOK LUMA\nvec4 hook() { return vec4(1.0); }\n";

    impl Site {
        fn new() -> Self {
            let pair = EcdsaKeyPair::generate(&ECDSA_P256_SHA256_ASN1_SIGNING).unwrap();
            Self { pair, files: HashMap::new() }
        }

        /// The app's own set as `number`, with its lightest model replaced.
        fn offer(&mut self, number: u32, format: u32) -> String {
            let mut list: serde_json::Value = serde_json::from_str(include_str!("../models/catalogue.json")).unwrap();
            let sum: String = Sha256::digest(NEW).iter().map(|byte| format!("{byte:02x}")).collect();
            list["number"] = number.into();
            list["format"] = format.into();
            list["models"][4]["file"] = "New.glsl".into();
            list["files"]["New.glsl"] = serde_json::json!({ "size": NEW.len(), "sha256": sum });
            let text = list.to_string();
            let signature = self.pair.sign(&SystemRandom::new(), text.as_bytes()).unwrap();
            let signature = base64::engine::general_purpose::STANDARD.encode(signature);
            let feed = serde_json::json!({ "sets": [{ "catalogue": text, "signature": signature }] });
            self.files.insert("/models.json".into(), feed.to_string().into_bytes());
            self.files.insert(format!("/models/{number}/New.glsl"), NEW.into());
            text
        }

        fn key(&self) -> Vec<u8> {
            self.pair.public_key().as_ref().to_vec()
        }

        async fn open(&self) -> String {
            let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
            let place = format!("http://{}/", listener.local_addr().unwrap());
            let files = self.files.clone();
            tokio::spawn(async move {
                while let Ok((mut line, _)) = listener.accept().await {
                    let mut asked = [0; 2048];
                    let count = line.read(&mut asked).await.unwrap_or(0);
                    let asked = String::from_utf8_lossy(&asked[..count]).into_owned();
                    let file = files.get(asked.split(' ').nth(1).unwrap_or_default());
                    let (state, body) = file.map_or(("404 Not Found", &[][..]), |file| ("200 OK", file));
                    let head =
                        format!("HTTP/1.1 {state}\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", body.len());
                    let _ = line.write_all(head.as_bytes()).await;
                    let _ = line.write_all(body).await;
                }
            });
            place
        }

        async fn ask(&self, store: &Store) -> Result<Option<Set>> {
            let client = reqwest::Client::builder().no_proxy().build().unwrap();
            let have = store.newest(&self.key());
            store.update(&client, &self.open().await, &self.key(), &have).await
        }
    }

    fn store() -> (tempfile::TempDir, Store) {
        let folder = tempfile::tempdir().unwrap();
        let store = Store::new(folder.path());
        (folder, store)
    }

    #[test]
    fn the_apps_own_list_fits_its_files() {
        let list = Catalogue::read(include_str!("../models/catalogue.json")).unwrap();
        for model in &list.models {
            list.check(&model.file, built_in_text(&model.file).unwrap().as_bytes()).unwrap();
        }
        assert_eq!(list.models.len(), 6);
        let set = Set::built_in();
        assert!(set.maximum_film[0].len() == 2 && set.maximum_anime[0].len() == 2);
    }

    #[tokio::test]
    async fn a_newer_set_is_loaded_kept_and_replaces_older_ones() {
        let (_folder, store) = store();
        let mut site = Site::new();
        for number in [3, 4] {
            site.offer(number, 1);
            let set = site.ask(&store).await.unwrap().unwrap();
            assert_eq!(set.number, number);
            let file = set.path(4, Path::new("unused")).unwrap();
            assert_eq!(fs::read_to_string(file).unwrap(), NEW);
            // The others are copied, because the website doesn't have to send them again.
            assert!(set.path(0, Path::new("unused")).unwrap().is_file());
        }
        assert_eq!(store.newest(&site.key()).number, 4);
        assert!(!store.folder.join("3").exists());
        assert!(site.ask(&store).await.unwrap().is_none(), "nothing newer");
    }

    #[tokio::test]
    async fn only_genuine_sets_for_this_app_are_taken() {
        let (_folder, store) = store();
        let mut site = Site::new();
        site.offer(3, 2);
        assert!(site.ask(&store).await.unwrap().is_none(), "another format");
        site.offer(2, 1);
        assert!(site.ask(&store).await.unwrap().is_none(), "not newer than the app");
        site.offer(3, 1);
        site.pair = Site::new().pair;
        assert!(site.ask(&store).await.unwrap().is_none(), "another key");
        site.offer(3, 1);
        site.files.insert("/models/3/New.glsl".into(), NEW.replace('1', "0").into());
        assert!(site.ask(&store).await.is_err(), "another file");
        site.files.remove("/models/3/New.glsl");
        assert!(site.ask(&store).await.is_err(), "no file");
        assert_eq!(store.newest(&site.key()).number, 2);
    }

    #[tokio::test]
    async fn damaged_and_rejected_sets_make_way_for_the_apps_own() {
        let (_folder, store) = store();
        let mut site = Site::new();
        site.offer(3, 1);
        site.ask(&store).await.unwrap().unwrap();
        fs::write(store.folder.join("3/New.glsl"), "half").unwrap();
        assert_eq!(store.newest(&site.key()).number, 2);
        assert_eq!(site.ask(&store).await.unwrap().unwrap().number, 3, "loaded again");
        store.reject(3);
        assert_eq!(store.newest(&site.key()).number, 2);
        assert!(site.ask(&store).await.unwrap().is_none(), "not loaded again");
        site.offer(4, 1);
        assert_eq!(site.ask(&store).await.unwrap().unwrap().number, 4);
    }

    #[test]
    fn asks_once_a_day() {
        let (_folder, store) = store();
        assert!(!store.looked());
        store.mark_looked().unwrap();
        assert!(store.looked());
    }
}
