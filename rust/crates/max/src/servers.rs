//! The viewer's own media servers: Jellyfin, Emby and Plex.
//!
//! A server takes part as an add-on whose address starts with [`SCHEME`]. What the app asks that
//! add-on is answered here from the server, so lists, search, title pages and streams need nothing
//! of their own. A title keeps its IMDb id when the server knows it, and so shares its progress and
//! details with every other add-on. The calls follow the phone app's `features/servers`.

use std::collections::HashMap;
use std::sync::{Arc, Mutex, RwLock};
use std::time::{Duration, Instant};

use anyhow::{Context, Result, bail};
use reqwest::{Client, Method, Url};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};

use crate::store::Addon;
use crate::titles::text;

pub const SCHEME: &str = "nuvio-server://";
/// Starts what the form for signing in sends. It never leaves the app.
const SIGN_IN: &str = "server-sign-in:";
pub const PLEX_SIGN_IN: &str = "plex-sign-in:";
/// Starts the id of a title or an episode that has no IMDb id.
const OWN_ID: &str = "nuviomax:";
/// Names the server's own item in the address of a stream, for telling the server where it stopped.
const ITEM: &str = "nuvioItem";
const PAGE: usize = 60;
const INDEX_PAGE: usize = 2000;
const INDEX_LASTS: Duration = Duration::from_secs(15 * 60);
const MAX_ANSWER: usize = 64 << 20;
const PLEX: [&str; 2] = match option_env!("NUVIO_MAX_PLEX") {
    Some(address) => [address, address],
    None => ["https://plex.tv", "https://clients.plex.tv"],
};

#[derive(Debug, Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
pub enum Kind {
    #[default]
    Jellyfin,
    Emby,
    Plex,
}

#[derive(Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Server {
    pub id: String,
    pub kind: Kind,
    pub name: String,
    pub address: String,
    user: String,
    token: String,
    /// Tells the server which device this is.
    device: String,
    libraries: Vec<Library>,
}

// Without the token, so that it never ends up in a report.
impl std::fmt::Debug for Server {
    fn fmt(&self, to: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        write!(to, "Server({}, {:?})", self.id, self.kind)
    }
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
struct Library {
    id: String,
    name: String,
    /// "movie" or "series".
    kind: String,
}

static KNOWN: RwLock<Vec<Arc<Server>>> = RwLock::new(Vec::new());
type Index = HashMap<String, String>;
/// When it was read, and what it holds.
type Kept = (Instant, Arc<Index>);
static INDEXES: Mutex<Option<HashMap<String, Kept>>> = Mutex::new(None);

/// Makes these the servers that are answered for.
pub fn know(servers: &[Server]) {
    *KNOWN.write().unwrap() = servers.iter().cloned().map(Arc::new).collect();
}

fn by_id(id: &str) -> Option<Arc<Server>> {
    KNOWN.read().unwrap().iter().find(|server| server.id == id).cloned()
}

pub fn is_server(url: &str) -> bool {
    url.starts_with(SCHEME)
}

pub fn is_sign_in(typed: &str) -> bool {
    typed.starts_with(SIGN_IN)
}

/// The name of the server behind an add-on's address.
pub fn name_of(url: &str) -> Option<String> {
    let id = url.strip_prefix(SCHEME)?.split('/').next()?;
    Some(by_id(id)?.name.clone())
}

pub fn sign_in_link(address: &str, user: &str, password: &str) -> Result<String> {
    if address.trim().is_empty() || user.trim().is_empty() {
        bail!("Enter the server's address and your user name");
    }
    Ok(format!("{SIGN_IN}{}", json!([address.trim(), user.trim(), password])))
}

fn new_id() -> String {
    format!("{:032x}", rand::random::<u128>())
}

impl Server {
    pub fn url(&self) -> String {
        format!("{SCHEME}{}/manifest.json", self.id)
    }

    fn kind_name(&self) -> &'static str {
        match self.kind {
            Kind::Jellyfin => "Jellyfin",
            Kind::Emby => "Emby",
            Kind::Plex => "Plex",
        }
    }

    /// The server as the add-on that the rest of the app sees.
    pub fn addon(&self) -> Addon {
        let extra = json!([{ "name": "search" }, { "name": "skip" }]);
        let catalogs: Vec<Value> = self
            .libraries
            .iter()
            .map(|library| json!({ "type": library.kind, "id": library.id, "name": library.name, "extra": extra }))
            .collect();
        let manifest = json!({
            "id": format!("com.nuviomax.server.{}", self.id),
            "name": self.name,
            "version": "1.0.0",
            "description": format!("Your {} server", self.kind_name()),
            "types": ["movie", "series"],
            "resources": ["catalog", "meta", "stream"],
            "idPrefixes": ["tt", format!("{OWN_ID}{}:", self.id)],
            "catalogs": catalogs,
        });
        Addon { url: self.url(), manifest: manifest.to_string(), enabled: true }
    }

    async fn ask(
        &self,
        client: &Client,
        method: Method,
        path: &str,
        query: &[(&str, &str)],
        body: Option<Value>,
    ) -> Result<Value> {
        let mut url = Url::parse(&format!("{}{path}", self.address)).context("Check the server's address")?;
        if !query.is_empty() {
            url.query_pairs_mut().extend_pairs(query);
        }
        let mut request = client.request(method, url).header("Accept", "application/json");
        for (name, value) in self.headers() {
            request = request.header(name, value);
        }
        if let Some(body) = body {
            request = request.header("Content-Type", "application/json").body(body.to_string());
        }
        read(request).await
    }

    async fn get(&self, client: &Client, path: &str, query: &[(&str, &str)]) -> Result<Value> {
        self.ask(client, Method::GET, path, query, None).await
    }

    fn headers(&self) -> Vec<(&'static str, String)> {
        if self.kind == Kind::Plex {
            let mut headers = plex_headers(&self.device);
            headers.push(("X-Plex-Token", self.token.clone()));
            return headers;
        }
        let name = if self.kind == Kind::Emby { "X-Emby-Authorization" } else { "Authorization" };
        let token = if self.token.is_empty() { String::new() } else { format!(", Token=\"{}\"", self.token) };
        let value = format!(
            "MediaBrowser Client=\"NUVIO MAX\", Device=\"{}\", DeviceId=\"{}\", Version=\"{}\"{token}",
            platform(),
            self.device,
            env!("CARGO_PKG_VERSION"),
        );
        vec![(name, value)]
    }

    /// Where the lists of this user are.
    fn items(&self) -> String {
        if self.kind == Kind::Emby { format!("/Users/{}/Items", self.user) } else { "/Items".to_owned() }
    }

    async fn find_libraries(&self, client: &Client) -> Result<Vec<Library>> {
        let mut found = Vec::new();
        let mut add = |id: &str, name: &str, kinds: &[&str]| {
            for kind in kinds {
                found.push(Library { id: id.to_owned(), name: name.to_owned(), kind: (*kind).to_owned() });
            }
        };
        if self.kind == Kind::Plex {
            let answer = self.get(client, "/library/sections", &[]).await?;
            for section in list(&answer["MediaContainer"], "Directory") {
                let kinds: &[&str] = match word(section, "type").as_str() {
                    "movie" => &["movie"],
                    "show" => &["series"],
                    _ => continue,
                };
                add(&word(section, "key"), &word(section, "title"), kinds);
            }
            return Ok(found);
        }
        let answer = if self.kind == Kind::Emby {
            self.get(client, &format!("/Users/{}/Views", self.user), &[]).await?
        } else {
            self.get(client, "/UserViews", &[("userId", &self.user)]).await?
        };
        for view in list(&answer, "Items") {
            let kinds: &[&str] = match word(view, "CollectionType").as_str() {
                "movies" | "homevideos" => &["movie"],
                "tvshows" => &["series"],
                "" | "mixed" => &["movie", "series"],
                _ => continue,
            };
            add(&word(view, "Id"), &word(view, "Name"), kinds);
        }
        Ok(found)
    }

    /// A page of a library, the newest first, or what a search finds in it.
    async fn page(
        &self,
        client: &Client,
        kind: &str,
        library: &str,
        search: Option<&str>,
        skip: usize,
    ) -> Result<Vec<Value>> {
        let (start, size) = (skip.to_string(), PAGE.to_string());
        if self.kind == Kind::Plex {
            let mut query = vec![
                ("type", if kind == "series" { "2" } else { "1" }),
                ("sort", "addedAt:desc"),
                ("includeGuids", "1"),
                ("X-Plex-Container-Start", &start),
                ("X-Plex-Container-Size", &size),
            ];
            query.extend(search.map(|search| ("title", search)));
            let answer = self.get(client, &format!("/library/sections/{library}/all"), &query).await?;
            return Ok(list(&answer["MediaContainer"], "Metadata").iter().map(|item| self.preview(item)).collect());
        }
        let mut query = vec![
            ("userId", self.user.as_str()),
            ("parentId", library),
            ("recursive", "true"),
            ("includeItemTypes", if kind == "series" { "Series" } else { "Movie,Video" }),
            ("fields", "Overview,Genres,ProviderIds,PremiereDate"),
            ("startIndex", &start),
            ("limit", &size),
        ];
        match search {
            Some(search) => query.push(("searchTerm", search)),
            None => query.extend([("sortBy", "DateCreated,SortName"), ("sortOrder", "Descending")]),
        }
        let answer = self.get(client, &self.items(), &query).await?;
        Ok(list(&answer, "Items").iter().map(|item| self.preview(item)).collect())
    }

    /// The id the app uses: the one from IMDb, or one only this server knows.
    fn id_for(&self, item: &Value) -> String {
        imdb(item).unwrap_or_else(|| self.own_id(&item_id(item)))
    }

    fn own_id(&self, item: &str) -> String {
        format!("{OWN_ID}{}:{item}", self.id)
    }

    fn picture(&self, item: &Value, which: &str, width: u32) -> Option<String> {
        let id = item_id(item);
        if self.kind == Kind::Plex {
            let path = text(item, &[if which == "Primary" { "thumb" } else { "art" }]).filter(|_| which != "Logo")?;
            if !path.starts_with('/') {
                return None;
            }
            let mut url = Url::parse(&format!("{}/photo/:/transcode", self.address)).ok()?;
            let (width, height) = (width.to_string(), (width * 3 / 2).to_string());
            let query = [("width", width.as_str()), ("height", &height), ("url", &path), ("X-Plex-Token", &self.token)];
            url.query_pairs_mut().extend_pairs(query);
            return Some(url.into());
        }
        let tag = if which == "Backdrop" {
            item["BackdropImageTags"].get(0)?.as_str()?
        } else {
            item["ImageTags"].get(which)?.as_str()?
        };
        Some(format!("{}/Items/{id}/Images/{which}?maxWidth={width}&quality=90&tag={tag}", self.address))
    }

    /// An entry the way add-ons describe it.
    fn preview(&self, item: &Value) -> Value {
        let plex = self.kind == Kind::Plex;
        let series = matches!(text(item, &["Type", "type"]).as_deref(), Some("Series" | "show"));
        let genres: Vec<String> = if plex {
            list(item, "Genre").iter().map(|genre| word(genre, "tag")).collect()
        } else {
            list(item, "Genres").iter().filter_map(Value::as_str).map(str::to_owned).collect()
        };
        let minutes = item["RunTimeTicks"].as_u64().map(|ticks| ticks / 600_000_000);
        let minutes = minutes.or_else(|| Some(item["duration"].as_u64()? / 60_000)).filter(|minutes| *minutes > 0);
        let year = ["ProductionYear", "year"].iter().find_map(|name| item[*name].as_u64());
        json!({
            "id": self.id_for(item),
            "type": if series { "series" } else { "movie" },
            "name": text(item, &["Name", "title"]),
            "poster": self.picture(item, "Primary", 500),
            "background": self.picture(item, "Backdrop", 1920),
            "logo": self.picture(item, "Logo", 800),
            "description": text(item, &["Overview", "summary"]),
            "releaseInfo": year.map(|year| year.to_string()),
            "runtime": minutes.map(|minutes| format!("{minutes} min")),
            "genres": genres,
        })
    }

    /// Everything the server knows by an id from outside, for finding a title in it.
    async fn index(&self, client: &Client, wanted: &str) -> Result<Option<String>> {
        let cached = INDEXES.lock().unwrap().get_or_insert_default().get(&self.id).cloned();
        if let Some((read, index)) = cached {
            let found = index.get(wanted).cloned();
            // Something new may have come in since.
            let fresh = if found.is_some() { INDEX_LASTS } else { Duration::from_secs(60) };
            if read.elapsed() < fresh {
                return Ok(found);
            }
        }
        let mut index = Index::new();
        for library in &self.libraries {
            for page in 0..50 {
                let (start, size) = ((page * INDEX_PAGE).to_string(), INDEX_PAGE.to_string());
                let series = library.kind == "series";
                let answer = if self.kind == Kind::Plex {
                    let query = [
                        ("type", if series { "2" } else { "1" }),
                        ("includeGuids", "1"),
                        ("X-Plex-Container-Start", &start),
                        ("X-Plex-Container-Size", &size),
                    ];
                    let path = format!("/library/sections/{}/all", library.id);
                    self.get(client, &path, &query).await?["MediaContainer"]["Metadata"].take()
                } else {
                    let query = [
                        ("userId", self.user.as_str()),
                        ("parentId", &library.id),
                        ("recursive", "true"),
                        ("includeItemTypes", if series { "Series" } else { "Movie,Video" }),
                        ("fields", "ProviderIds"),
                        ("enableImages", "false"),
                        ("enableUserData", "false"),
                        ("startIndex", &start),
                        ("limit", &size),
                    ];
                    self.get(client, &self.items(), &query).await?["Items"].take()
                };
                let items = answer.as_array().map(Vec::as_slice).unwrap_or_default();
                for item in items {
                    if let Some(imdb) = imdb(item) {
                        index.entry(imdb).or_insert_with(|| item_id(item));
                    }
                }
                if items.len() < INDEX_PAGE {
                    break;
                }
            }
        }
        let found = index.get(wanted).cloned();
        INDEXES.lock().unwrap().get_or_insert_default().insert(self.id.clone(), (Instant::now(), Arc::new(index)));
        Ok(found)
    }

    async fn episodes(&self, client: &Client, series: &str) -> Result<Vec<Value>> {
        let mut answer = if self.kind == Kind::Plex {
            self.get(client, &format!("/library/metadata/{series}/allLeaves"), &[]).await?["MediaContainer"]["Metadata"]
                .take()
        } else {
            let query = [("userId", self.user.as_str()), ("fields", "Overview,PremiereDate")];
            self.get(client, &format!("/Shows/{series}/Episodes"), &query).await?["Items"].take()
        };
        // Some servers list episodes that they don't have.
        let mut episodes = answer.as_array_mut().map(std::mem::take).unwrap_or_default();
        episodes.retain(|episode| word(episode, "LocationType") != "Virtual");
        Ok(episodes)
    }

    async fn item(&self, client: &Client, id: &str) -> Result<Value> {
        if self.kind == Kind::Plex {
            let mut answer = self.get(client, &format!("/library/metadata/{id}"), &[("includeGuids", "1")]).await?;
            return Ok(answer["MediaContainer"]["Metadata"][0].take());
        }
        let query = [("userId", self.user.as_str()), ("fields", "MediaSources,Overview,Genres,ProviderIds,People")];
        self.get(client, &format!("{}/{id}", self.items()), &query).await
    }

    /// The server's own id of what the app calls `id`, which can be an episode such as "tt1:2:3".
    async fn find(&self, client: &Client, id: &str) -> Result<Option<String>> {
        if let Some(own) = id.strip_prefix(OWN_ID) {
            return Ok(own.strip_prefix(self.id.as_str()).and_then(|own| own.strip_prefix(':')).map(str::to_owned));
        }
        let mut parts = id.split(':');
        let Some(title) = self.index(client, parts.next().unwrap_or_default()).await? else { return Ok(None) };
        let (Some(season), Some(episode)) = (parts.next(), parts.next()) else { return Ok(Some(title)) };
        let (season, episode) = (season.parse::<u64>()?, episode.parse::<u64>()?);
        let episodes = self.episodes(client, &title).await?;
        Ok(episodes.iter().find(|item| covers(item, season, episode)).map(item_id))
    }

    async fn meta(&self, client: &Client, id: &str) -> Result<Value> {
        let own = self.find(client, id).await?.context("The server doesn't have it")?;
        let item = self.item(client, &own).await?;
        let mut meta = self.preview(&item);
        meta["id"] = json!(id);
        let cast: Vec<String> = if self.kind == Kind::Plex {
            list(&item, "Role").iter().map(|person| word(person, "tag")).collect()
        } else {
            let people = list(&item, "People").iter().filter(|person| word(person, "Type") == "Actor");
            people.map(|person| word(person, "Name")).collect()
        };
        meta["cast"] = json!(cast.iter().take(20).collect::<Vec<_>>());
        if meta["type"] == "series" {
            let episodes = self.episodes(client, &own).await?;
            let videos: Vec<Value> = episodes
                .iter()
                .filter_map(|episode| {
                    let (season, number) = place(episode)?;
                    // Other add-ons know the episode by the series' id.
                    let video = match id.starts_with(OWN_ID) {
                        true => self.own_id(&item_id(episode)),
                        false => format!("{id}:{season}:{number}"),
                    };
                    Some(json!({
                        "id": video,
                        "season": season,
                        "episode": number,
                        "title": text(episode, &["Name", "title"]),
                        "overview": text(episode, &["Overview", "summary"]),
                        "released": text(episode, &["PremiereDate", "originallyAvailableAt"]),
                        "thumbnail": self.picture(episode, "Primary", 600),
                    }))
                })
                .collect();
            meta["videos"] = json!(videos);
        }
        Ok(meta)
    }

    async fn streams(&self, client: &Client, id: &str) -> Result<Vec<Value>> {
        let Some(own) = self.find(client, id).await? else { return Ok(Vec::new()) };
        let item = self.item(client, &own).await?;
        let headers: serde_json::Map<String, Value> =
            self.headers().into_iter().map(|(name, value)| (name.to_owned(), json!(value))).collect();
        let stream = |url: Url,
                      quality: String,
                      facts: String,
                      file: &str,
                      size: Option<u64>,
                      subtitles: Vec<Value>| {
            json!({
                "name": format!("{}\n{quality}", self.name),
                "description": format!("{file}\n{facts}"),
                "url": url.as_str(),
                "subtitles": subtitles,
                "behaviorHints": {
                    "filename": file, "videoSize": size, "notWebReady": true, "proxyHeaders": { "request": headers },
                },
            })
        };
        let file_name = |path: String| path.rsplit(['/', '\\']).next().unwrap_or_default().to_owned();
        let mut streams = Vec::new();
        if self.kind == Kind::Plex {
            for media in list(&item, "Media") {
                let quality = match word(media, "videoResolution").as_str() {
                    "4k" => "2160p".to_owned(),
                    "sd" | "" => "SD".to_owned(),
                    number => format!("{number}p"),
                };
                let Some(part) = list(media, "Part").first() else { continue };
                let Some(path) = text(part, &["key"]).filter(|path| path.starts_with('/')) else { continue };
                let mut url = Url::parse(&format!("{}{path}", self.address))?;
                url.query_pairs_mut().append_pair(ITEM, &own);
                let tracks = list(part, "Stream");
                let facts: Vec<String> = [1, 2]
                    .iter()
                    .filter_map(|kind| tracks.iter().find(|track| track["streamType"] == *kind))
                    .filter_map(|track| text(track, &["extendedDisplayTitle", "displayTitle"]))
                    .collect();
                let subtitles = tracks.iter().filter(|track| track["streamType"] == 3).filter_map(|track| {
                    let path = text(track, &["key"]).filter(|path| path.starts_with('/'))?;
                    let mut url = Url::parse(&format!("{}{path}", self.address)).ok()?;
                    url.query_pairs_mut().append_pair("X-Plex-Token", &self.token);
                    Some(json!({ "url": url.as_str(), "lang": text(track, &["languageCode"]), "label": text(track, &["displayTitle"]) }))
                });
                let file = file_name(word(part, "file"));
                streams.push(stream(url, quality, facts.join("\n"), &file, part["size"].as_u64(), subtitles.collect()));
            }
            return Ok(streams);
        }
        for source in list(&item, "MediaSources") {
            let source_id = word(source, "Id");
            let tracks = list(source, "MediaStreams");
            let first = |kind: &str| tracks.iter().find(|track| word(track, "Type") == kind);
            let video = first("Video");
            let quality = video.and_then(quality).unwrap_or_else(|| "SD".to_owned());
            let facts: Vec<String> = [video, first("Audio")]
                .into_iter()
                .flatten()
                .filter_map(|track| text(track, &["DisplayTitle"]))
                .collect();
            let mut url = Url::parse(&format!("{}/Videos/{own}/stream", self.address))?;
            url.query_pairs_mut()
                .append_pair("static", "true")
                .append_pair("mediaSourceId", &source_id)
                .append_pair("deviceId", &self.device)
                .append_pair(ITEM, &own);
            let subtitles =
                tracks.iter().filter(|track| word(track, "Type") == "Subtitle" && track["IsExternal"] == true);
            let subtitles = subtitles.filter_map(|track| {
                let index = track["Index"].as_u64()?;
                let end = if matches!(word(track, "Codec").as_str(), "ass" | "ssa") { "ass" } else { "srt" };
                let path = format!("/Videos/{own}/{source_id}/Subtitles/{index}/0/Stream.{end}");
                Some(json!({
                    "url": format!("{}{path}?api_key={}", self.address, self.token),
                    "lang": text(track, &["Language"]),
                    "label": text(track, &["DisplayTitle"]),
                }))
            });
            let file = file_name(text(source, &["Path"]).unwrap_or_else(|| word(source, "Name")));
            streams.push(stream(url, quality, facts.join("\n"), &file, source["Size"].as_u64(), subtitles.collect()));
        }
        Ok(streams)
    }
}

async fn read(request: reqwest::RequestBuilder) -> Result<Value> {
    let mut response = request.send().await.map_err(|_| anyhow::anyhow!("The server can't be reached"))?;
    match response.status().as_u16() {
        200..=299 => {}
        401 => bail!("The server doesn't accept this sign-in any more"),
        status => bail!("The server answered {status}"),
    }
    let mut body = Vec::new();
    while let Some(chunk) = response.chunk().await.map_err(reqwest::Error::without_url)? {
        if body.len() + chunk.len() > MAX_ANSWER {
            bail!("The response is too large");
        }
        body.extend_from_slice(&chunk);
    }
    if body.is_empty() {
        return Ok(Value::Null);
    }
    serde_json::from_slice(&body).context("The server's answer can't be read")
}

fn platform() -> &'static str {
    match std::env::consts::OS {
        "android" => "Android TV",
        "macos" => "Mac",
        "windows" => "Windows",
        _ => "Linux",
    }
}

fn plex_headers(device: &str) -> Vec<(&'static str, String)> {
    vec![
        ("X-Plex-Product", "NUVIO MAX".to_owned()),
        ("X-Plex-Version", env!("CARGO_PKG_VERSION").to_owned()),
        ("X-Plex-Client-Identifier", device.to_owned()),
        ("X-Plex-Platform", platform().to_owned()),
        ("X-Plex-Device-Name", format!("NUVIO MAX on {}", platform())),
        ("X-Plex-Provides", "player".to_owned()),
    ]
}

fn list<'a>(value: &'a Value, name: &str) -> &'a [Value] {
    value.get(name).and_then(Value::as_array).map(Vec::as_slice).unwrap_or_default()
}

/// A text or a number as text, or nothing.
fn word(value: &Value, name: &str) -> String {
    match value.get(name) {
        Some(Value::String(text)) => text.trim().to_owned(),
        Some(Value::Number(number)) => number.to_string(),
        _ => String::new(),
    }
}

fn item_id(item: &Value) -> String {
    let id = word(item, "Id");
    // Used in paths, so nothing else than what ids are made of.
    let id = if id.is_empty() { word(item, "ratingKey") } else { id };
    id.chars().filter(|c| c.is_ascii_alphanumeric() || *c == '-').collect()
}

fn imdb(item: &Value) -> Option<String> {
    let known = item.get("ProviderIds").and_then(Value::as_object);
    let known = known.and_then(|ids| ids.iter().find(|(name, _)| name.eq_ignore_ascii_case("imdb"))?.1.as_str());
    let guid = list(item, "Guid").iter().find_map(|guid| guid.get("id")?.as_str()?.strip_prefix("imdb://"));
    let id = known.or(guid)?.trim();
    (id.len() > 3 && id.starts_with("tt") && id[2..].bytes().all(|byte| byte.is_ascii_digit())).then(|| id.to_owned())
}

/// The season and number of an episode.
fn place(episode: &Value) -> Option<(u64, u64)> {
    let number = |names: [&str; 2]| names.iter().find_map(|name| episode[*name].as_u64());
    Some((number(["ParentIndexNumber", "parentIndex"])?, number(["IndexNumber", "index"])?))
}

/// Whether a file holds this episode. One file can hold two of them.
fn covers(item: &Value, season: u64, episode: u64) -> bool {
    place(item).is_some_and(|(of, first)| {
        let last = item["IndexNumberEnd"].as_u64().unwrap_or(first).max(first);
        of == season && (first..=last).contains(&episode)
    })
}

fn quality(video: &Value) -> Option<String> {
    let (width, height) = (video["Width"].as_u64()?, video["Height"].as_u64()?);
    let steps = [(3000, 1700, 2160), (2200, 1200, 1440), (1700, 900, 1080), (1100, 650, 720)];
    let lines = steps.iter().find(|step| width >= step.0 || height >= step.1).map_or(480, |step| step.2);
    Some(format!("{lines}p"))
}

fn decode(text: &str) -> String {
    percent_encoding::percent_decode_str(text).decode_utf8_lossy().into_owned()
}

/// Answers what the app asked the add-on of a server.
pub async fn answer(client: &Client, url: &str) -> Result<Value> {
    let path = url.strip_prefix(SCHEME).context("Not a server")?;
    let path = path.strip_suffix(".json").unwrap_or(path);
    let parts: Vec<&str> = path.split('/').collect();
    let server = by_id(parts[0]).context("This server was removed")?;
    let part = |at: usize| parts.get(at).map(|part| decode(part)).unwrap_or_default();
    match parts.get(1).copied() {
        Some("catalog") => {
            let extra = parts.get(4).copied().unwrap_or_default();
            let extra = Url::parse(&format!("{SCHEME}list?{extra}"))?;
            let extra: HashMap<_, _> = extra.query_pairs().collect();
            let skip = extra.get("skip").and_then(|skip| skip.parse().ok()).unwrap_or(0);
            let search = extra.get("search").map(AsRef::as_ref);
            Ok(json!({ "metas": server.page(client, &part(2), &part(3), search, skip).await? }))
        }
        Some("meta") => Ok(json!({ "meta": server.meta(client, &part(3)).await? })),
        Some("stream") => Ok(json!({ "streams": server.streams(client, &part(3)).await? })),
        _ => bail!("The server has no such thing"),
    }
}

/// Tells the server where a video from it was left, so that its other apps go on from there.
pub async fn left_at(client: &Client, url: &str, position: f64, duration: f64) -> Result<()> {
    let url = Url::parse(url)?;
    let Some((_, item)) = url.query_pairs().find(|(name, _)| name == ITEM) else { return Ok(()) };
    let known = KNOWN.read().unwrap().iter().find(|server| url.as_str().starts_with(&server.address)).cloned();
    let Some(server) = known else { return Ok(()) };
    if server.kind == Kind::Plex {
        let (key, time) = (format!("/library/metadata/{item}"), ((position * 1000.0) as u64).to_string());
        let length = ((duration * 1000.0) as u64).to_string();
        let query =
            [("ratingKey", item.as_ref()), ("key", &key), ("state", "stopped"), ("time", &time), ("duration", &length)];
        return server.get(client, "/:/timeline", &query).await.map(drop);
    }
    let source = url.query_pairs().find(|(name, _)| name == "mediaSourceId").map(|(_, id)| id.into_owned());
    let ticks = (position * 10_000_000.0) as u64;
    let report = json!({ "ItemId": item, "MediaSourceId": source, "PositionTicks": ticks, "CanSeek": true, "PlayMethod": "DirectPlay" });
    server.ask(client, Method::POST, "/Sessions/Playing", &[], Some(report.clone())).await?;
    server.ask(client, Method::POST, "/Sessions/Playing/Stopped", &[], Some(report)).await.map(drop)
}

/// The addresses a typed one can mean.
fn addresses(typed: &str) -> Vec<String> {
    let typed = typed.trim().trim_end_matches('/');
    let typed = typed.split(['?', '#']).next().unwrap_or(typed);
    let typed = ["/web/index.html", "/web"].iter().find_map(|end| typed.strip_suffix(end)).unwrap_or(typed);
    if typed.contains("://") {
        return vec![typed.to_owned()];
    }
    let host = typed.split('/').next().unwrap_or(typed);
    if host.contains(':') {
        return vec![format!("http://{typed}"), format!("https://{typed}")];
    }
    vec![format!("http://{typed}:8096"), format!("https://{typed}"), format!("http://{typed}")]
}

/// Signs in to a Jellyfin or Emby server with what [`sign_in_link`] holds.
pub async fn sign_in(client: &Client, link: &str) -> Result<Server> {
    let [typed, user, password]: [String; 3] =
        serde_json::from_str(link.strip_prefix(SIGN_IN).context("Not a sign-in")?)?;
    let mut server = Server { id: new_id(), device: new_id(), ..Server::default() };
    let mut about = None;
    for address in addresses(&typed) {
        let valid = Url::parse(&address).is_ok_and(|url| matches!(url.scheme(), "http" | "https") && url.has_host());
        if !valid {
            continue;
        }
        let request = client.get(format!("{address}/System/Info/Public")).timeout(Duration::from_secs(8));
        if let Ok(answer) = read(request).await
            && text(&answer, &["Id"]).is_some()
        {
            server.address = address;
            about = Some(answer);
            break;
        }
    }
    let about = about.context("No Jellyfin or Emby server answers at that address")?;
    server.name = text(&about, &["ServerName"]).unwrap_or_else(|| "Media server".to_owned());
    let emby = !word(&about, "ProductName").contains("Jellyfin");
    server.kind = if emby { Kind::Emby } else { Kind::Jellyfin };
    let login = json!({ "Username": user, "Pw": password });
    let answer = server.ask(client, Method::POST, "/Users/AuthenticateByName", &[], Some(login)).await;
    let answer = answer.map_err(|error| match error.to_string().contains("sign-in") {
        true => anyhow::anyhow!("The user name or the password is wrong"),
        false => error,
    })?;
    server.token = text(&answer, &["AccessToken"]).context("The server didn't let you in")?;
    server.user = item_id(&answer["User"]);
    server.libraries = server.find_libraries(client).await?;
    if server.libraries.is_empty() {
        bail!("There are no films or series on this server");
    }
    Ok(server)
}

/// A code to type at plex.tv/link.
pub struct PlexCode {
    pub code: String,
    id: String,
    device: String,
    ends: Instant,
}

fn plex(client: &Client, method: Method, base: &str, path: &str, device: &str) -> reqwest::RequestBuilder {
    let mut request = client.request(method, format!("{base}{path}")).header("Accept", "application/json");
    for (name, value) in plex_headers(device) {
        request = request.header(name, value);
    }
    request
}

pub async fn plex_code(client: &Client) -> Result<PlexCode> {
    let device = new_id();
    let answer = read(plex(client, Method::POST, PLEX[0], "/api/v2/pins?strong=false", &device)).await?;
    let code = text(&answer, &["code"]).context("Plex didn't answer")?;
    let lasts = answer["expiresIn"].as_u64().unwrap_or(900).clamp(60, 1800);
    Ok(PlexCode { code, id: word(&answer, "id"), device, ends: Instant::now() + Duration::from_secs(lasts) })
}

/// Waits until the code was typed, and gives the account's servers that answer.
pub async fn plex_servers(client: &Client, code: &PlexCode) -> Result<Vec<Server>> {
    let token = loop {
        if Instant::now() > code.ends {
            bail!("The Plex code ran out");
        }
        tokio::time::sleep(Duration::from_millis(2500)).await;
        let path = format!("/api/v2/pins/{}", code.id);
        // A new code is unknown for a moment, and a connection can fail once.
        if let Ok(answer) = read(plex(client, Method::GET, PLEX[0], &path, &code.device)).await
            && let Some(token) = text(&answer, &["authToken"])
        {
            break token;
        }
    };
    let path = "/api/v2/resources?includeHttps=1&includeRelay=1&includeIPv6=1";
    let answer = read(plex(client, Method::GET, PLEX[1], path, &code.device).header("X-Plex-Token", &token)).await?;
    let resources = answer.as_array().map(Vec::as_slice).unwrap_or_default();
    let mut servers = Vec::new();
    for resource in resources.iter().filter(|one| word(one, "provides").split(',').any(|what| what.trim() == "server"))
    {
        let own = resource["owned"].as_bool() == Some(true);
        let Some(token) = text(resource, &["accessToken"]).or_else(|| own.then(|| token.clone())) else { continue };
        let machine = word(resource, "clientIdentifier");
        // The one at home first, then over the internet, then through Plex.
        let mut ways: Vec<(u8, String)> = Vec::new();
        for connection in list(resource, "connections") {
            let (local, relay) = (connection["local"] == true, connection["relay"] == true);
            let uri = word(connection, "uri").trim_end_matches('/').to_owned();
            if uri.starts_with("https://") || (local && uri.starts_with("http://")) {
                ways.push((
                    if relay {
                        3
                    } else if local {
                        0
                    } else {
                        2
                    },
                    uri,
                ));
            }
            // Many routers don't look up the names Plex gives to addresses at home.
            let (host, port) = (word(connection, "address"), word(connection, "port"));
            if local && !relay && !host.is_empty() && !host.contains(':') {
                ways.push((1, format!("http://{host}:{port}")));
            }
        }
        ways.sort();
        for (_, address) in ways {
            let mut server = Server {
                id: new_id(),
                kind: Kind::Plex,
                name: text(resource, &["name"]).unwrap_or_else(|| "Plex".to_owned()),
                address,
                token: token.clone(),
                device: code.device.clone(),
                ..Server::default()
            };
            // Without the token, because another device can have this address by now.
            let ask = client.get(format!("{}/identity", server.address)).header("Accept", "application/json");
            let Ok(who) = read(ask.timeout(Duration::from_secs(5))).await else { continue };
            if word(&who["MediaContainer"], "machineIdentifier") != machine {
                continue;
            }
            if let Ok(libraries) = server.find_libraries(client).await
                && !libraries.is_empty()
            {
                server.libraries = libraries;
                servers.push(server);
                break;
            }
        }
    }
    if servers.is_empty() {
        bail!("No Plex server of this account answers from here");
    }
    Ok(servers)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_ids_and_places() {
        assert_eq!(imdb(&json!({ "ProviderIds": { "Imdb": "tt0111161" } })).as_deref(), Some("tt0111161"));
        assert_eq!(imdb(&json!({ "Guid": [{ "id": "tmdb://5" }, { "id": "imdb://tt12" }] })).as_deref(), Some("tt12"));
        assert_eq!(imdb(&json!({ "ProviderIds": { "Imdb": "tt1/../x" } })), None);
        let double = json!({ "ParentIndexNumber": 2, "IndexNumber": 3, "IndexNumberEnd": 4 });
        assert!(covers(&double, 2, 4) && !covers(&double, 2, 5) && !covers(&double, 1, 3));
        assert_eq!(item_id(&json!({ "ratingKey": "12/../3" })), "123");
    }

    #[test]
    fn a_typed_address_can_mean_several() {
        assert_eq!(addresses("attic")[0], "http://attic:8096");
        assert_eq!(addresses("10.0.0.2:8920/"), ["http://10.0.0.2:8920", "https://10.0.0.2:8920"]);
        assert_eq!(addresses("https://a.test/jf/web/index.html#!/home"), ["https://a.test/jf"]);
    }

    #[test]
    fn a_server_is_an_add_on() {
        let library = |kind: &str| Library { id: "5".into(), name: "Shelf".into(), kind: kind.into() };
        let server = Server {
            id: "ab".into(),
            name: "Attic".into(),
            token: "secret".into(),
            libraries: vec![library("movie"), library("series")],
            ..Server::default()
        };
        let sources = crate::sources::enabled(&[server.addon()]);
        assert_eq!(crate::sources::home_catalogs(&sources).len(), 2);
        assert_eq!(crate::sources::search_catalogs(&sources).len(), 2);
        assert!(sources[0].manifest.supports_resource("stream", "series", "tt1:1:1"));
        assert!(!server.addon().manifest.contains("secret") && !format!("{server:?}").contains("secret"));
    }
}
