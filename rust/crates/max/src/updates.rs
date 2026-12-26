//! New versions of the app itself, from the project's website.

use std::path::{Path, PathBuf};
use std::time::{Duration, Instant};

use anyhow::{Context, Result, bail, ensure};
use serde::Deserialize;
use sha2::{Digest, Sha256};
use tokio::io::AsyncWriteExt;

use crate::Screen;
use crate::app::{App, post};

const SITE: &str = "https://fatechopper.github.io/NuvioMax/";
const FEED: &str = match option_env!("NUVIO_MAX_UPDATES") {
    Some(feed) => feed,
    None => "https://fatechopper.github.io/NuvioMax/site/apps.json",
};
/// The website can't hold a larger file.
const LARGEST: u64 = 100 << 20;
/// A slow start of the app is worse than hearing about a version a little later.
const FIRST_LOOK: Duration = Duration::from_secs(12);

#[derive(Debug, Clone, Deserialize)]
struct Feed {
    schema: u32,
    /// Three plain numbers, because apps before 1.0.0-beta.9 can't read more.
    version: String,
    /// The version in full, such as `1.0.0-beta.9`.
    #[serde(default)]
    name: Option<String>,
    #[serde(default)]
    notes: String,
    files: std::collections::HashMap<String, Build>,
}

#[derive(Debug, Clone, Deserialize)]
struct Build {
    /// The place on the website, such as `downloads/NUVIO-MAX-android-tv.apk`.
    file: String,
    size: u64,
    sha256: String,
}

#[derive(Debug, Clone)]
pub struct Update {
    version: String,
    notes: String,
    build: Build,
}

#[derive(Debug, Clone, Default)]
pub enum Updates {
    #[default]
    Unknown,
    Looking,
    Latest,
    Found(Update),
    /// The share that arrived, as a percentage.
    Loading(Update, u64),
    Failed(String),
}

impl Updates {
    /// The explanation and the button of the row in Settings.
    pub fn row(&self) -> (String, String) {
        match self {
            Self::Unknown => ("Looks on the NUVIO MAX website".into(), "Check now".into()),
            Self::Looking => ("Looking on the NUVIO MAX website…".into(), String::new()),
            Self::Latest => ("This is the newest version".into(), "Check again".into()),
            Self::Found(update) => {
                let notes = if update.notes.is_empty() { "A new version is ready" } else { &update.notes };
                (notes.into(), format!("Get {}", update.version))
            }
            Self::Loading(update, share) => (format!("Loading version {}", update.version), format!("{share}%")),
            Self::Failed(problem) => (problem.clone(), "Try again".into()),
        }
    }
}

fn platform() -> &'static str {
    if cfg!(target_os = "android") {
        "android-tv"
    } else if cfg!(windows) {
        "windows"
    } else if cfg!(target_os = "macos") {
        "macos"
    } else {
        "linux"
    }
}

/// "1.0.0" or "1.0.0-beta.9" as numbers that sort by age. Anything else isn't a version of this app.
fn number(version: &str) -> Option<[u32; 4]> {
    let (plain, beta) = match version.split_once("-beta.") {
        Some((plain, beta)) => (plain, beta.parse().ok()?),
        // The finished version comes after all of its betas.
        None => (version, u32::MAX),
    };
    let mut parts = plain.split('.').map(|part| part.parse().ok());
    let number = [parts.next()??, parts.next()??, parts.next()??, beta];
    parts.next().is_none().then_some(number)
}

/// What the website offers this device, if it is newer.
fn offered(feed: &str, platform: &str, current: &str) -> Result<Option<Update>> {
    let mut feed: Feed = serde_json::from_str(feed).context("The website's answer can't be read")?;
    ensure!(feed.schema == 1, "The website's answer is made for a newer app");
    let version = feed.name.unwrap_or(feed.version);
    let offered = number(&version).context("The website's answer can't be read")?;
    let Some(build) = feed.files.remove(platform).filter(|_| Some(offered) > number(current)) else { return Ok(None) };
    let fine = |c: char| c.is_ascii_alphanumeric() || "-_./".contains(c);
    ensure!(
        build.file.chars().all(fine) && !build.file.contains("..") && !build.file.starts_with('/'),
        "The website's answer names another place"
    );
    ensure!(build.size > 0 && build.size <= LARGEST, "The new version is larger than expected");
    Ok(Some(Update { version, notes: feed.notes.chars().take(160).collect(), build }))
}

/// Where the new file goes, when this copy of the app can replace itself.
fn place(cache: &Path) -> Option<PathBuf> {
    if cfg!(target_os = "android") {
        return Some(cache.join("update.apk"));
    }
    if cfg!(windows) {
        // The portable copy has no uninstaller, and is replaced by hand.
        let installed = std::env::current_exe().ok()?.with_file_name("Uninstall.exe").is_file();
        return installed.then(|| cache.join("NUVIO-MAX-setup.exe"));
    }
    if cfg!(target_os = "linux") {
        // Next to the running one, so that it can take its place in one step.
        let running = PathBuf::from(std::env::var_os("APPIMAGE")?);
        return running.is_file().then(|| running.with_extension("new"));
    }
    None
}

async fn load(client: &reqwest::Client, build: &Build, file: &Path, tell: impl Fn(u64)) -> Result<()> {
    let url =
        if FEED.starts_with(SITE) { format!("{SITE}{}", build.file) } else { FEED.replace("apps.json", &build.file) };
    if let Some(folder) = file.parent() {
        tokio::fs::create_dir_all(folder).await?;
    }
    let mut answer = client.get(url).send().await.context("The website can't be reached")?;
    ensure!(answer.status().is_success(), "The website doesn't have the new version yet");
    let mut out = tokio::fs::File::create(file).await.context("The new version can't be saved here")?;
    let (mut sum, mut have, mut told) = (Sha256::new(), 0u64, Instant::now());
    while let Some(chunk) = answer.chunk().await.context("The connection broke off")? {
        have += chunk.len() as u64;
        ensure!(have <= build.size, "The new version isn't the file the website promised");
        sum.update(&chunk);
        out.write_all(&chunk).await.context("The new version can't be saved here")?;
        if told.elapsed() > Duration::from_millis(400) {
            told = Instant::now();
            tell(have * 100 / build.size);
        }
    }
    out.sync_all().await?;
    let sum: String = sum.finalize().iter().map(|byte| format!("{byte:02x}")).collect();
    if have != build.size || !sum.eq_ignore_ascii_case(&build.sha256) {
        bail!("The new version isn't the file the website promised");
    }
    Ok(())
}

/// Puts the new version in place. True when this one has to close for it.
fn install(file: &Path) -> Result<bool> {
    #[cfg(target_os = "android")]
    {
        crate::android::install(&file.to_string_lossy())?;
        Ok(false)
    }
    #[cfg(windows)]
    {
        std::process::Command::new(file).spawn().context("The installer doesn't start")?;
        Ok(true)
    }
    #[cfg(not(any(target_os = "android", windows)))]
    {
        use std::os::unix::fs::PermissionsExt;
        let running = PathBuf::from(std::env::var_os("APPIMAGE").context("This copy can't replace itself")?);
        std::fs::set_permissions(file, std::fs::Permissions::from_mode(0o755))?;
        std::fs::rename(file, &running).context("The new version can't take this one's place")?;
        std::process::Command::new(&running).spawn().context("The new version is there. Start the app again.")?;
        Ok(true)
    }
}

impl App {
    /// Looks once after the start, unless that is switched off.
    pub fn look_for_updates_soon(&self) {
        if self.store.data.settings.tell_updates {
            self.spawn(async {
                tokio::time::sleep(FIRST_LOOK).await;
                post(|app| app.look_for_updates(false));
            });
        }
    }

    fn look_for_updates(&mut self, asked: bool) {
        self.set_updates(Updates::Looking);
        let client = self.client.clone();
        self.spawn(async move {
            let look = async {
                let answer = client.get(FEED).send().await.context("The website can't be reached")?;
                ensure!(answer.status().is_success(), "The website has no list of versions yet");
                offered(&answer.text().await?, platform(), env!("CARGO_PKG_VERSION"))
            };
            let found = tokio::time::timeout(Duration::from_secs(20), look).await;
            post(move |app| {
                let updates = match found {
                    Ok(Ok(Some(update))) => {
                        if !asked && app.screen != Screen::Player {
                            app.toast(&format!(
                                "NUVIO MAX {} is out. Get it in Settings, under About.",
                                update.version
                            ));
                        }
                        Updates::Found(update)
                    }
                    Ok(Ok(None)) => Updates::Latest,
                    // Nobody asked, so nobody has to know.
                    _ if !asked => Updates::Unknown,
                    Ok(Err(error)) => Updates::Failed(error.to_string()),
                    Err(_) => Updates::Failed("The website doesn't answer".into()),
                };
                app.set_updates(updates);
            });
        });
    }

    fn set_updates(&mut self, updates: Updates) {
        self.updates = updates;
        if self.screen == Screen::Settings {
            self.show_setting_rows();
        }
    }

    /// The row in Settings was pressed.
    pub fn use_updates(&mut self) {
        let update = match &self.updates {
            Updates::Looking | Updates::Loading(..) => return,
            Updates::Found(update) => update.clone(),
            _ => return self.look_for_updates(true),
        };
        let cache = self.pictures_folder().with_file_name("update");
        let Some(file) = place(&cache) else {
            crate::playback::open_outside(SITE);
            return;
        };
        self.set_updates(Updates::Loading(update.clone(), 0));
        let client = self.client.clone();
        self.spawn(async move {
            let tell = |share| {
                let update = update.clone();
                post(move |app| app.set_updates(Updates::Loading(update, share)));
            };
            let loaded = load(&client, &update.build, &file, tell).await;
            if loaded.is_err() {
                let _ = tokio::fs::remove_file(&file).await;
            }
            post(move |app| match loaded.and_then(|()| install(&file)) {
                Ok(true) => {
                    app.keep_position();
                    let _ = slint::quit_event_loop();
                }
                Ok(false) => app.set_updates(Updates::Found(update)),
                Err(error) => app.set_updates(Updates::Failed(error.to_string())),
            });
        });
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn feed(version: &str, file: &str) -> String {
        format!(
            r#"{{"schema":1,"version":"{version}","files":{{"linux":{{"file":"{file}","size":5,"sha256":"ab"}}}}}}"#
        )
    }

    #[test]
    fn a_beta_comes_before_the_finished_version() {
        let order = ["0.9.0", "0.10.0", "1.0.0-beta.9", "1.0.0-beta.10", "1.0.0", "1.0.1-beta.1"].map(number);
        assert!(order.iter().all(Option::is_some) && order.is_sorted());
        assert_eq!(["1.0", "1.0.0-beta", "1.0.0-rc.1", "1.0.0.0", "1.0.0-beta.x"].map(number), [None; 5]);

        let file = "downloads/NUVIO-MAX-x86_64.AppImage";
        let named = feed("1.0.0", file).replace("\"files\"", "\"name\":\"1.0.0-beta.9\",\"files\"");
        assert_eq!(offered(&named, "linux", "0.9.0").unwrap().unwrap().version, "1.0.0-beta.9");
        assert!(offered(&named, "linux", "1.0.0-beta.9").unwrap().is_none());
        assert!(offered(&feed("1.0.0", file), "linux", "1.0.0-beta.9").unwrap().is_some());
    }

    #[test]
    fn offers_only_newer_versions_from_the_website() {
        let file = "downloads/NUVIO-MAX-x86_64.AppImage";
        assert_eq!(offered(&feed("0.10.0", file), "linux", "0.9.3").unwrap().unwrap().version, "0.10.0");
        assert!(offered(&feed("0.9.3", file), "linux", "0.9.3").unwrap().is_none());
        assert!(offered(&feed("0.9.2", file), "linux", "0.9.3").unwrap().is_none());
        assert!(offered(&feed("0.10.0", file), "macos", "0.9.3").unwrap().is_none());
        for elsewhere in ["https://a.test/x", "/x", "../x", "x?y"] {
            assert!(offered(&feed("0.10.0", elsewhere), "linux", "0.9.3").is_err());
        }
    }
}
