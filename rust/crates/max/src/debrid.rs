//! Debrid services: they keep torrents on their own servers and hand out an ordinary link, so the
//! video starts at once and nobody sharing the torrent sees this device.

use std::collections::HashSet;
use std::time::Duration;

use anyhow::{Context, Result, bail};
use reqwest::{Client, Method, header};
use serde_json::{Value, json};
use tokio::time::sleep;

use crate::sources::{self, Unread};
use crate::store::Settings;
use crate::torrents::{Request, largest, magnet, named_file};

/// Starts a key that the phone sends: the service's name follows, and the key after a colon.
pub const KEY: &str = "service-key:";
const LIMIT: usize = 24 * 1024 * 1024;
/// How many torrents of one list are looked up.
const MOST_CHECKED: usize = 100;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Service {
    TorBox,
    Premiumize,
    RealDebrid,
}

/// A service with the key of the user's account there.
#[derive(Clone, PartialEq)]
pub struct Account {
    pub service: Service,
    pub key: String,
}

/// The accounts to ask, in this order.
pub fn accounts(settings: &Settings) -> Vec<Account> {
    Service::ALL
        .into_iter()
        .filter_map(|service| {
            let key = service.key(settings);
            (!key.is_empty()).then(|| Account { service, key: key.to_owned() })
        })
        .collect()
}

impl Service {
    pub const ALL: [Self; 3] = [Self::TorBox, Self::Premiumize, Self::RealDebrid];

    pub fn name(self) -> &'static str {
        match self {
            Self::TorBox => "TorBox",
            Self::Premiumize => "Premiumize",
            Self::RealDebrid => "Real-Debrid",
        }
    }

    pub fn key(self, settings: &Settings) -> &str {
        match self {
            Self::TorBox => &settings.torbox_key,
            Self::Premiumize => &settings.premiumize_key,
            Self::RealDebrid => &settings.real_debrid_key,
        }
    }

    pub fn set_key(self, settings: &mut Settings, key: String) {
        match self {
            Self::TorBox => settings.torbox_key = key,
            Self::Premiumize => settings.premiumize_key = key,
            Self::RealDebrid => settings.real_debrid_key = key,
        }
    }

    fn address(self, path: &str) -> String {
        if let Some(pretend) = option_env!("NUVIO_MAX_DEBRID") {
            return format!("{pretend}/{self:?}/{path}");
        }
        let base = match self {
            Self::TorBox => "https://api.torbox.app/v1/api",
            Self::Premiumize => "https://www.premiumize.me/api",
            Self::RealDebrid => "https://api.real-debrid.com/rest/1.0",
        };
        format!("{base}/{path}")
    }
}

/// The service didn't answer, so it may have done what was asked all the same.
#[derive(Debug)]
pub struct NoAnswer(String);

impl std::fmt::Display for NoAnswer {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(&self.0)
    }
}

impl std::error::Error for NoAnswer {}

/// What a request carries.
pub enum Body {
    None,
    Json(Value),
    Form(Vec<(&'static str, String)>),
    /// TorBox takes a new torrent only in this shape.
    Parts(Vec<(&'static str, String)>),
}

impl Account {
    pub async fn call(&self, client: &Client, method: Method, path: &str, body: Body) -> Result<Value> {
        let name = self.service.name();
        let mut request = client
            .request(method, self.service.address(path))
            .header(header::AUTHORIZATION, format!("Bearer {}", self.key))
            .header(header::ACCEPT, "application/json");
        match body {
            Body::None => {}
            Body::Json(value) => {
                request = request.header(header::CONTENT_TYPE, "application/json").body(value.to_string());
            }
            Body::Form(fields) => {
                request = request.header(header::CONTENT_TYPE, "application/x-www-form-urlencoded").body(form(&fields));
            }
            Body::Parts(fields) => {
                let edge = format!("nuvio-{:032x}", rand::random::<u128>());
                let mut text: String = fields
                    .iter()
                    .map(|(name, value)| {
                        format!("--{edge}\r\nContent-Disposition: form-data; name=\"{name}\"\r\n\r\n{value}\r\n")
                    })
                    .collect();
                text.push_str(&format!("--{edge}--\r\n"));
                request =
                    request.header(header::CONTENT_TYPE, format!("multipart/form-data; boundary={edge}")).body(text);
            }
        }
        // Addresses can hold the key, so the errors of the network client are never passed on.
        let answer = request.send().await.map_err(|_| NoAnswer(format!("{name} can't be reached")))?;
        let status = answer.status();
        let bytes = match sources::body(answer, LIMIT).await {
            Ok(bytes) => bytes,
            Err(Unread::Broken(_)) => return Err(NoAnswer(format!("{name} stopped answering")).into()),
            Err(Unread::TooLarge) => bail!("{name} sent too much"),
        };
        let value: Value = serde_json::from_slice(&bytes).unwrap_or_default();
        if matches!(status.as_u16(), 401 | 403) {
            bail!("{name} doesn't accept your key, or your plan there has ended");
        }
        if status.as_u16() == 429 {
            bail!("{name} got too many requests. Try again in a minute");
        }
        let refused = value["success"] == false || value["status"] == "error";
        if refused || !status.is_success() {
            let why = ["detail", "message", "error"].iter().find_map(|field| value[*field].as_str());
            let why = why.map(plain).filter(|why| !why.is_empty() && !why.contains(&self.key));
            let why =
                why.map_or_else(|| format!("{name} answered {}", status.as_u16()), |why| format!("{name}: {why}"));
            if status.is_server_error() {
                return Err(NoAnswer(why).into());
            }
            bail!("{why}");
        }
        Ok(value)
    }

    /// Whether the service knows the key.
    async fn check(&self, client: &Client) -> Result<()> {
        let path = match self.service {
            Service::TorBox => "user/me",
            Service::Premiumize => "account/info",
            Service::RealDebrid => "user",
        };
        self.call(client, Method::GET, path, Body::None).await.map(|_| ())
    }

    /// Which of the torrents the service already holds. Real-Debrid no longer tells.
    async fn holds(&self, client: &Client, hashes: &[String]) -> Result<Vec<String>> {
        match self.service {
            Service::TorBox => {
                let path = "torrents/checkcached?format=object";
                let answer = self.call(client, Method::POST, path, Body::Json(json!({ "hashes": hashes }))).await?;
                let data = answer["data"].as_object();
                Ok(data.into_iter().flat_map(|data| data.keys()).map(|hash| hash.to_lowercase()).collect())
            }
            Service::Premiumize => {
                let fields = hashes.iter().map(|hash| ("items[]", hash.clone())).collect();
                let answer = self.call(client, Method::POST, "cache/check", Body::Form(fields)).await?;
                let held = answer["response"].as_array().context("Premiumize sent something else")?;
                let pairs = hashes.iter().zip(held);
                Ok(pairs.filter(|(_, held)| held.as_bool() == Some(true)).map(|(hash, _)| hash.clone()).collect())
            }
            Service::RealDebrid => Ok(Vec::new()),
        }
    }

    async fn link(&self, client: &Client, wanted: &Request) -> Result<String> {
        let link = match self.service {
            Service::TorBox => self.torbox_link(client, wanted).await?,
            Service::Premiumize => self.premiumize_link(client, wanted).await?,
            Service::RealDebrid => self.real_debrid_link(client, wanted).await?,
        };
        self.usable(link)
    }

    /// A link that is safe to hand to the player.
    pub fn usable(&self, link: String) -> Result<String> {
        if !link.starts_with("https://") && !(link.starts_with("http://") && option_env!("NUVIO_MAX_DEBRID").is_some())
        {
            bail!("{} sent no link", self.service.name());
        }
        Ok(link)
    }

    fn not_ready(&self) -> anyhow::Error {
        anyhow::anyhow!("{} doesn't have this one ready. Choose another stream", self.service.name())
    }

    async fn torbox_link(&self, client: &Client, wanted: &Request) -> Result<String> {
        let fields = vec![
            ("magnet", magnet(wanted)),
            ("add_only_if_cached", "true".to_owned()),
            ("allow_zip", "false".to_owned()),
        ];
        let made =
            self.call(client, Method::POST, "torrents/createtorrent", Body::Parts(fields)).await.map_err(|error| {
                if error.to_string().to_lowercase().contains("cached") { self.not_ready() } else { error }
            })?;
        let data = &made["data"];
        let torrent = number(&data["torrent_id"]).or_else(|| number(&data["id"])).ok_or_else(|| self.not_ready())?;
        let path = format!("torrents/mylist?id={torrent}&bypass_cache=true");
        let found = self.call(client, Method::GET, &path, Body::None).await?;
        let files: Vec<(String, u64, u64)> = found["data"]["files"]
            .as_array()
            .into_iter()
            .flatten()
            .filter_map(|file| {
                let name = file["name"].as_str().or_else(|| file["short_name"].as_str())?;
                Some((name.to_owned(), number(&file["size"]).unwrap_or(0), number(&file["id"])?))
            })
            .collect();
        let file = pick(&files, wanted)?;
        self.torbox_file(client, "torrents", ("torrent_id", torrent.to_string()), file.to_string()).await
    }

    /// TorBox's link to a file of a download. `kind` is the list the download is in, and `item` how that list
    /// calls its number, and the number.
    pub async fn torbox_file(
        &self,
        client: &Client,
        kind: &str,
        item: (&'static str, String),
        file: String,
    ) -> Result<String> {
        let query = form(&[
            ("token", self.key.clone()),
            item,
            ("file_id", file),
            ("zip_link", "false".to_owned()),
            ("redirect", "false".to_owned()),
        ]);
        let answer = self.call(client, Method::GET, &format!("{kind}/requestdl?{query}"), Body::None).await?;
        Ok(answer["data"].as_str().unwrap_or_default().to_owned())
    }

    async fn premiumize_link(&self, client: &Client, wanted: &Request) -> Result<String> {
        let fields = Body::Form(vec![("src", magnet(wanted))]);
        let answer = self.call(client, Method::POST, "transfer/directdl", fields).await?;
        let files: Vec<(String, u64, String)> = answer["content"]
            .as_array()
            .into_iter()
            .flatten()
            .filter_map(|file| {
                let link = file["link"].as_str().filter(|link| !link.is_empty())?;
                Some((file["path"].as_str()?.to_owned(), number(&file["size"]).unwrap_or(0), link.to_owned()))
            })
            .collect();
        if files.is_empty() {
            return Err(self.not_ready());
        }
        pick(&files, wanted)
    }

    async fn real_debrid_link(&self, client: &Client, wanted: &Request) -> Result<String> {
        // What the user has there already is used, and never added again or deleted.
        let held = Held::read(self, client).await?;
        for id in held.with(&wanted.hash, |status| status == "downloaded") {
            if let Ok(link) = self.real_debrid_file(client, id, wanted).await {
                return Ok(link);
            }
        }
        if held.is_running(&wanted.hash) {
            return Err(self.not_ready());
        }
        let id = self.add_to_real_debrid(client, wanted).await?;
        let link = self.real_debrid_file(client, &id, wanted).await;
        if link.is_err() && !held.has(&id) {
            // It would otherwise stay in the account, downloading.
            self.delete_from_real_debrid(client, &id).await;
        }
        link
    }

    /// Adds a torrent and says which id it got. Nothing is downloaded until its files are chosen.
    pub async fn add_to_real_debrid(&self, client: &Client, wanted: &Request) -> Result<String> {
        let fields = Body::Form(vec![("magnet", magnet(wanted))]);
        let made = self.call(client, Method::POST, "torrents/addMagnet", fields).await?;
        let id = made["id"].as_str().filter(|id| id.bytes().all(|byte| byte.is_ascii_alphanumeric()));
        Ok(id.context("Real-Debrid didn't take this torrent")?.to_owned())
    }

    pub async fn delete_from_real_debrid(&self, client: &Client, id: &str) {
        let _ = self.call(client, Method::DELETE, &format!("torrents/delete/{id}"), Body::None).await;
    }

    /// The ordinary link behind one of Real-Debrid's own.
    pub async fn unrestrict(&self, client: &Client, link: String) -> Result<String> {
        let answer = self.call(client, Method::POST, "unrestrict/link", Body::Form(vec![("link", link)])).await?;
        Ok(answer["download"].as_str().unwrap_or_default().to_owned())
    }

    async fn real_debrid_file(&self, client: &Client, id: &str, wanted: &Request) -> Result<String> {
        let info = format!("torrents/info/{id}");
        let mut found = Value::Null;
        for wait in [0, 700, 1300, 2000, 3000] {
            sleep(Duration::from_millis(wait)).await;
            found = self.call(client, Method::GET, &info, Body::None).await?;
            if found["files"].as_array().is_some_and(|files| !files.is_empty()) {
                break;
            }
        }
        let files: Vec<(String, u64, u64)> = found["files"]
            .as_array()
            .into_iter()
            .flatten()
            .filter_map(|file| {
                Some((file["path"].as_str()?.to_owned(), number(&file["bytes"]).unwrap_or(0), number(&file["id"])?))
            })
            .collect();
        if files.is_empty() {
            return Err(self.not_ready());
        }
        let file = pick(&files, wanted)?;
        if found["status"] == "waiting_files_selection" {
            let fields = Body::Form(vec![("files", file.to_string())]);
            self.call(client, Method::POST, &format!("torrents/selectFiles/{id}"), fields).await?;
        }
        for wait in [0, 500, 1000, 1500] {
            sleep(Duration::from_millis(wait)).await;
            found = self.call(client, Method::GET, &info, Body::None).await?;
            if found["status"] == "downloaded" {
                break;
            }
        }
        if found["status"] != "downloaded" {
            return Err(self.not_ready());
        }
        // One link for each chosen file, in their order.
        let chosen =
            found["files"].as_array().into_iter().flatten().filter(|file| number(&file["selected"]) == Some(1));
        let place = chosen.map(|known| number(&known["id"])).position(|known| known == Some(file));
        let place = place.with_context(|| self.not_ready().to_string())?;
        let link = found["links"][place].as_str().context("Real-Debrid sent no link")?.to_owned();
        self.unrestrict(client, link).await
    }
}

/// The torrents in a Real-Debrid account.
pub struct Held(Vec<Value>);

impl Held {
    /// An empty account answers with nothing at all.
    pub async fn read(account: &Account, client: &Client) -> Result<Self> {
        let list = account.call(client, Method::GET, "torrents?limit=1000", Body::None).await?;
        Ok(Self(list.as_array().cloned().unwrap_or_default()))
    }

    pub fn has(&self, id: &str) -> bool {
        self.0.iter().any(|torrent| torrent["id"] == id)
    }

    fn with<'a>(&'a self, hash: &'a str, status: impl Fn(&str) -> bool + 'a) -> impl Iterator<Item = &'a str> {
        let same = |torrent: &&Value| torrent["hash"].as_str().is_some_and(|known| known.eq_ignore_ascii_case(hash));
        let fits = move |torrent: &&Value| torrent["status"].as_str().is_some_and(&status);
        self.0.iter().filter(same).filter(fits).filter_map(|torrent| torrent["id"].as_str())
    }

    /// It is on its way there, with its files chosen.
    fn is_running(&self, hash: &str) -> bool {
        let running = |status: &str| matches!(status, "queued" | "downloading" | "compressing" | "uploading");
        self.with(hash, running).next().is_some()
    }

    /// There, or on its way.
    pub fn is_saved(&self, hash: &str) -> bool {
        self.is_running(hash) || self.with(hash, |status| status == "downloaded").next().is_some()
    }
}

/// Whether a key works, before it is kept.
pub async fn check(client: &Client, service: Service, key: &str) -> Result<()> {
    if key.len() < 8 || !key.bytes().all(|byte| byte.is_ascii_graphic()) {
        bail!("That isn't a whole {} key", service.name());
    }
    Account { service, key: key.to_owned() }.check(client).await
}

/// Which of the torrents start at once, in lower case, and whether the others are known not to.
pub async fn ready(client: &Client, accounts: &[Account], hashes: &[String]) -> (HashSet<String>, bool) {
    let mut sure =
        hashes.len() <= MOST_CHECKED && accounts.iter().all(|account| account.service != Service::RealDebrid);
    let hashes = &hashes[..hashes.len().min(MOST_CHECKED)];
    let mut held = HashSet::new();
    for account in accounts {
        match tokio::time::timeout(Duration::from_secs(8), account.holds(client, hashes)).await {
            Ok(Ok(found)) => held.extend(found),
            Ok(Err(error)) => {
                sure = false;
                eprintln!("Not known which streams are ready: {error}");
            }
            Err(_) => {
                sure = false;
                eprintln!("{} took too long", account.service.name());
            }
        }
    }
    (held, sure)
}

/// An ordinary link to the video of a torrent, from the first account that has it.
pub async fn link(client: &Client, accounts: &[Account], wanted: &Request) -> Result<String> {
    let mut last = None;
    for account in accounts {
        match account.link(client, wanted).await {
            Ok(link) => return Ok(link),
            Err(error) => last = Some(error),
        }
    }
    Err(last.unwrap_or_else(|| anyhow::anyhow!("Add a debrid account in Settings first")))
}

/// The video among a torrent's files, by the name the add-on gave, then by the episode, then by size.
fn pick<T: Clone>(files: &[(String, u64, T)], wanted: &Request) -> Result<T> {
    let names: Vec<(String, u64)> = files.iter().map(|(name, size, _)| (name.clone(), *size)).collect();
    // Services list the files in an order of their own, so the add-on's number of the file counts for nothing.
    let place = named_file(&names, wanted).or_else(|| {
        let biggest = largest(&names, |_| true)?;
        let others = largest(&names, |name| name != names[biggest].0).is_some();
        // The largest of many episodes would be some other one.
        (wanted.episode.is_none() || !others).then_some(biggest)
    });
    let what =
        if wanted.episode.is_some() { "This torrent doesn't have the episode" } else { "This torrent has no video" };
    Ok(files[place.context(what)?].2.clone())
}

pub fn number(value: &Value) -> Option<u64> {
    value.as_u64().or_else(|| value.as_str()?.parse().ok())
}

pub fn form(fields: &[(&'static str, String)]) -> String {
    let mut url = reqwest::Url::parse("http://form/").expect("a fixed address");
    url.query_pairs_mut().extend_pairs(fields.iter().map(|(name, value)| (*name, value)));
    url.query().unwrap_or_default().to_owned()
}

/// A line of a server's own words, short enough for a message.
fn plain(text: &str) -> String {
    let line = text.lines().next().unwrap_or_default();
    line.chars().filter(|c| !c.is_control()).take(120).collect::<String>().trim().trim_end_matches('.').to_owned()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn picks_the_named_file_and_the_episode() {
        let files = [("Pack/Show.S01E01.mkv", 9, 11), ("Pack/Show.S01E02.mkv", 5, 12), ("Pack/Extra.mkv", 90, 13)]
            .map(|(name, size, id)| (name.to_owned(), size, id));
        let wanted = |name: Option<&str>, episode| Request {
            file: Some(0),
            name: name.map(str::to_owned),
            episode,
            ..Request::default()
        };
        assert_eq!(pick(&files, &wanted(Some("show.s01e02.mkv"), None)).unwrap(), 12);
        assert_eq!(pick(&files, &wanted(None, Some((1, 2)))).unwrap(), 12);
        assert_eq!(pick(&files, &wanted(None, None)).unwrap(), 13);
        assert!(pick(&files, &wanted(None, Some((1, 9)))).is_err());
        assert!(pick::<u64>(&[], &wanted(None, None)).is_err());
    }

    #[test]
    fn knows_what_real_debrid_holds() {
        let held = Held(vec![
            json!({ "id": "A", "hash": "AB12", "status": "downloading" }),
            json!({ "id": "B", "hash": "cd34", "status": "waiting_files_selection" }),
            json!({ "id": "C", "hash": "ef56", "status": "downloaded" }),
        ]);
        assert!(held.is_running("ab12") && held.is_saved("ab12"));
        assert!(!held.is_saved("cd34") && held.has("B"));
        assert!(!held.is_running("EF56") && held.is_saved("EF56"));
        assert!(!held.is_saved("0000") && !held.has("D"));
    }

    #[test]
    fn writes_forms() {
        assert_eq!(form(&[("a", "1 & 2".into()), ("items[]", "x".into())]), "a=1+%26+2&items%5B%5D=x");
    }
}
