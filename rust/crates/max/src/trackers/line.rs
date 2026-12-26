//! What goes over the line to Trakt and Simkl.

use std::collections::{BTreeMap, BTreeSet};
use std::time::Duration;

use reqwest::{Client, Method, RequestBuilder, header};
use serde_json::{Value, json};
use tokio::sync::Mutex;

use super::{Change, Keys, Kind, Service, There, Tokens};
use crate::nuvio::word;
use crate::sources;
use crate::store::{mark, now};
use crate::titles::Title;

const LIMIT: usize = 32 * 1024 * 1024;
/// How many titles Trakt sends at once.
const PAGE: usize = 250;
/// More pages than this are a fault.
const MOST_PAGES: usize = 400;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Problem {
    NoAnswer,
    SignedOut,
    /// It doesn't know the keys of the app.
    Keys,
    Refused(u16),
}

impl Problem {
    pub fn text(self, service: Service) -> String {
        let name = service.name();
        match self {
            Self::NoAnswer => format!("{name} can't be reached"),
            Self::SignedOut => format!("Sign in to {name} again"),
            Self::Keys => format!("{name} doesn't know that key. Check it on their website"),
            Self::Refused(429) => format!("{name} asks for a break. It goes on later"),
            Self::Refused(status) => format!("{name} answered with an error ({status})"),
        }
    }
}

/// A code to type on the website.
#[derive(Debug, Clone)]
pub struct Code {
    pub shown: String,
    pub page: String,
    /// The page with the code already filled in, if there is one.
    pub link: String,
    device: String,
    pub every: Duration,
    pub lasts: Duration,
}

pub enum Asked {
    Waiting,
    /// It wants to be asked less often.
    Slower,
    Expired,
    SignedIn(Tokens),
}

struct Answer {
    status: u16,
    pages: Option<usize>,
    wait: Option<u64>,
    body: Value,
}

/// One signed-in account.
pub struct Line {
    pub service: Service,
    client: Client,
    keys: Keys,
    tokens: Mutex<Tokens>,
    /// Keeps new tokens, because old ones stop working.
    keep: Box<dyn Fn(Tokens) + Send + Sync>,
}

fn address(service: Service, path: &str) -> String {
    if let Some(pretend) = option_env!("NUVIO_MAX_TRACKERS") {
        return format!("{pretend}/{}{path}", service.name().to_lowercase());
    }
    match service {
        Service::Trakt => format!("https://api.trakt.tv{path}"),
        Service::Simkl => format!("https://api.simkl.com{path}"),
    }
}

fn request(client: &Client, service: Service, keys: &Keys, method: Method, path: &str) -> RequestBuilder {
    let mut url = reqwest::Url::parse(&address(service, path)).expect("the addresses are fixed");
    if service == Service::Simkl {
        url.query_pairs_mut()
            .append_pair("client_id", &keys.id)
            .append_pair("app-name", "nuvio-max")
            .append_pair("app-version", env!("CARGO_PKG_VERSION"));
    }
    let request = client.request(method, url).header(header::ACCEPT, "application/json");
    match service {
        Service::Trakt => request.header("trakt-api-version", "2").header("trakt-api-key", &keys.id),
        Service::Simkl => request,
    }
}

async fn send(request: RequestBuilder) -> Result<Answer, Problem> {
    // The errors of the network client hold the address, so they are never passed on.
    let answer = request.send().await.map_err(|_| Problem::NoAnswer)?;
    let number = |name: &str| answer.headers().get(name)?.to_str().ok()?.trim().parse::<u64>().ok();
    let (status, wait) = (answer.status().as_u16(), number("retry-after"));
    let pages = number("x-pagination-page-count").map(|pages| pages as usize);
    let bytes = sources::body(answer, LIMIT).await.map_err(|_| Problem::NoAnswer)?;
    Ok(Answer { status, pages, wait, body: serde_json::from_slice(&bytes).unwrap_or_default() })
}

fn json_body(request: RequestBuilder, body: &Value) -> RequestBuilder {
    request.header(header::CONTENT_TYPE, "application/json").body(body.to_string())
}

fn form(request: RequestBuilder, fields: &[(&str, &str)]) -> RequestBuilder {
    let mut url = reqwest::Url::parse("http://form").expect("a fixed address");
    url.query_pairs_mut().extend_pairs(fields);
    let body = url.query().unwrap_or_default().to_owned();
    request.header(header::CONTENT_TYPE, "application/x-www-form-urlencoded").body(body)
}

fn tokens(answer: &Value) -> Option<Tokens> {
    let access = word(answer, "access_token");
    let lasts = answer["expires_in"].as_u64().unwrap_or(24 * 3600);
    (!access.is_empty()).then(|| Tokens { access, refresh: word(answer, "refresh_token"), until: now() + lasts })
}

/// Asks for a code to sign in with.
pub async fn code(client: &Client, service: Service, keys: &Keys) -> Result<Code, Problem> {
    let answer = match service {
        Service::Trakt => {
            let ask = request(client, service, keys, Method::POST, "/oauth/device/code");
            send(json_body(ask, &json!({ "client_id": keys.id }))).await?
        }
        Service::Simkl => {
            let ask = request(client, service, keys, Method::POST, "/oauth2/device");
            send(form(ask, &[("client_id", &keys.id), ("scope", "media:read media:write")])).await?
        }
    };
    let body = &answer.body;
    let page = [word(body, "verification_url"), word(body, "verification_uri")].concat();
    let (shown, device) = (word(body, "user_code"), word(body, "device_code"));
    if shown.is_empty() || device.is_empty() {
        return Err(match answer.status {
            400 | 401 | 403 | 404 => Problem::Keys,
            status => Problem::Refused(status),
        });
    }
    let link = Some(word(body, "verification_uri_complete")).filter(|link| !link.is_empty());
    let link = link.unwrap_or_else(|| match service {
        Service::Trakt => format!("{}/{shown}", page.trim_end_matches('/')),
        Service::Simkl => page.clone(),
    });
    Ok(Code {
        shown,
        page: page.trim_start_matches("https://").trim_start_matches("www.").to_owned(),
        link,
        device,
        every: Duration::from_secs(body["interval"].as_u64().unwrap_or(5).clamp(1, 60)),
        lasts: Duration::from_secs(body["expires_in"].as_u64().unwrap_or(600).clamp(60, 1800)),
    })
}

/// Asks whether the code was typed.
pub async fn ask(client: &Client, service: Service, keys: &Keys, code: &Code) -> Result<Asked, Problem> {
    let answer = match service {
        Service::Trakt => {
            let body = json!({ "code": code.device, "client_id": keys.id, "client_secret": keys.secret });
            send(json_body(request(client, service, keys, Method::POST, "/oauth/device/token"), &body)).await?
        }
        Service::Simkl => {
            let fields = [
                ("grant_type", "urn:ietf:params:oauth:grant-type:device_code"),
                ("client_id", keys.id.as_str()),
                ("device_code", &code.device),
            ];
            send(form(request(client, service, keys, Method::POST, "/oauth2/token"), &fields)).await?
        }
    };
    if let Some(tokens) = tokens(&answer.body).filter(|_| answer.status < 300) {
        return Ok(Asked::SignedIn(tokens));
    }
    Ok(match (service, answer.status, word(&answer.body, "error").as_str()) {
        (Service::Simkl, _, "slow_down") | (_, 429, _) => Asked::Slower,
        (Service::Simkl, _, "authorization_pending") | (Service::Trakt, 400, _) => Asked::Waiting,
        // Unknown, used, too old, or refused by the person.
        (Service::Trakt, 404 | 409 | 410 | 418, _) | (Service::Simkl, _, "expired_token") => Asked::Expired,
        (_, 401 | 403, _) => return Err(Problem::Keys),
        (_, status, _) => return Err(Problem::Refused(status)),
    })
}

impl Line {
    pub fn new(
        client: Client,
        service: Service,
        keys: Keys,
        tokens: Tokens,
        keep: impl Fn(Tokens) + Send + Sync + 'static,
    ) -> Self {
        Self { service, client, keys, tokens: Mutex::new(tokens), keep: Box::new(keep) }
    }

    /// The token to use. `refused` is one that didn't work any more.
    async fn token(&self, refused: Option<&str>) -> Result<String, Problem> {
        // Held while a new one comes, because each refresh ends the token before.
        let mut tokens = self.tokens.lock().await;
        let bad = refused.is_some_and(|refused| refused == tokens.access);
        if !bad && tokens.until > now() + 3600 {
            return Ok(tokens.access.clone());
        }
        let ask = |path| request(&self.client, self.service, &self.keys, Method::POST, path);
        let answer = match self.service {
            Service::Trakt => {
                let body = json!({
                    "refresh_token": tokens.refresh,
                    "client_id": self.keys.id,
                    "client_secret": self.keys.secret,
                    "redirect_uri": "urn:ietf:wg:oauth:2.0:oob",
                    "grant_type": "refresh_token",
                });
                send(json_body(ask("/oauth/token"), &body)).await?
            }
            Service::Simkl => {
                let fields = [
                    ("grant_type", "refresh_token"),
                    ("client_id", self.keys.id.as_str()),
                    ("refresh_token", &tokens.refresh),
                ];
                send(form(ask("/oauth2/token"), &fields)).await?
            }
        };
        match (self::tokens(&answer.body), answer.status) {
            (Some(new), ..300) => {
                *tokens = Tokens {
                    refresh: if new.refresh.is_empty() { tokens.refresh.clone() } else { new.refresh.clone() },
                    ..new
                };
                (self.keep)(tokens.clone());
                Ok(tokens.access.clone())
            }
            (_, 400 | 401 | 403) => Err(Problem::SignedOut),
            (_, status) => Err(Problem::Refused(status)),
        }
    }

    async fn call(&self, method: Method, path: &str, body: Option<&Value>) -> Result<Answer, Problem> {
        let mut refused = None;
        let mut waited = false;
        loop {
            let token = self.token(refused.as_deref()).await?;
            let request = request(&self.client, self.service, &self.keys, method.clone(), path).bearer_auth(&token);
            let answer = send(match body {
                Some(body) => json_body(request, body),
                None => request,
            })
            .await?;
            let busy = answer.status == 429 || word(&answer.body, "error") == "rate_limit";
            match answer.status {
                401 if refused.is_none() => refused = Some(token),
                401 => return Err(Problem::SignedOut),
                _ if busy && !waited => {
                    // Simkl takes one change of a person every 20 seconds.
                    let usual = if self.service == Service::Simkl { 21 } else { 2 };
                    waited = true;
                    tokio::time::sleep(Duration::from_secs(answer.wait.unwrap_or(usual).clamp(1, 60))).await;
                }
                _ if busy => return Err(Problem::Refused(429)),
                200..300 => return Ok(answer),
                status => return Err(Problem::Refused(status)),
            }
        }
    }

    async fn get(&self, path: &str) -> Result<Value, Problem> {
        Ok(self.call(Method::GET, path, None).await?.body)
    }

    /// Every page of a list on Trakt.
    async fn pages(&self, path: &str) -> Result<Vec<Value>, Problem> {
        let mut all = Vec::new();
        for page in 1..=MOST_PAGES {
            let join = if path.contains('?') { '&' } else { '?' };
            let answer = self.call(Method::GET, &format!("{path}{join}page={page}&limit={PAGE}"), None).await?;
            // Half a list would look as if the rest had been removed there.
            let Value::Array(list) = answer.body else { return Err(Problem::Refused(answer.status)) };
            let count = list.len();
            all.extend(list);
            if answer.pages.map_or(count < PAGE, |pages| page >= pages) {
                return Ok(all);
            }
        }
        Err(Problem::Refused(200))
    }

    /// Tells it what plays: "start", "pause" or "stop".
    pub async fn scrobble(&self, what: &str, playing: &Change, percent: f64) -> Result<(), Problem> {
        let Some(ids) = ids(self.service, &playing.title.id) else { return Ok(()) };
        let mut body = json!({ "progress": (percent.clamp(0.0, 100.0) * 100.0).round() / 100.0 });
        let item = named(ids, &playing.title);
        match playing.place {
            Some((season, number)) => {
                let kind = if is_anime_id(&playing.title.id) { "anime" } else { "show" };
                body[kind] = item;
                body["episode"] = json!({ "season": season, "number": number });
            }
            None => body["movie"] = item,
        }
        match self.call(Method::POST, &format!("/scrobble/{what}"), Some(&body)).await {
            // It has that already, or it doesn't know the title. Asking again changes nothing.
            Ok(_) | Err(Problem::Refused(404 | 409 | 422)) => Ok(()),
            Err(problem) => Err(problem),
        }
    }

    /// Sends what the viewer changed here. Tells how many of the changes, from the first, are done.
    pub async fn send(&self, changes: &[Change]) -> (usize, Option<Problem>) {
        let mut done = 0;
        for group in changes.chunk_by(|one, other| (one.kind, one.on) == (other.kind, other.on)) {
            if let Some(body) = body_of(self.service, group) {
                let path = match (self.service, group[0].kind, group[0].on) {
                    (_, Kind::Watched, true) => "/sync/history",
                    (Service::Trakt, Kind::Saved, true) => "/sync/watchlist",
                    (Service::Trakt, Kind::Saved, false) => "/sync/watchlist/remove",
                    (Service::Simkl, Kind::Saved, true) => "/sync/add-to-list",
                    (_, _, false) => "/sync/history/remove",
                };
                match self.call(Method::POST, path, Some(&body)).await {
                    Ok(_) => {}
                    // Such as a watchlist that is full. Keeping it would hold up everything after it.
                    Err(Problem::Refused(status)) if (400..500).contains(&status) && status != 429 => {
                        eprintln!("{} refused a change ({status})", self.service.name());
                    }
                    Err(problem) => return (done, Some(problem)),
                }
                tokio::time::sleep(Duration::from_millis(1100)).await;
            }
            done += group.len();
        }
        (done, None)
    }

    /// Reads what is there. `None` when nothing changed since `seen`.
    pub async fn read(&self, seen: &str, known: Known) -> Result<Option<There>, Problem> {
        match self.service {
            Service::Trakt => self.read_trakt(seen).await,
            Service::Simkl => self.read_simkl(seen, known).await,
        }
    }

    async fn read_trakt(&self, seen: &str) -> Result<Option<There>, Problem> {
        let stamp = word(&self.get("/sync/last_activities").await?, "all");
        if !stamp.is_empty() && stamp == seen {
            return Ok(None);
        }
        let mut there = There { seen: stamp, ..There::default() };
        for item in self.pages("/sync/watched/movies").await? {
            let Some(title) = title(&item["movie"], "movie") else { continue };
            there.marks.insert(title.id.clone(), time(&item["last_watched_at"]));
            there.names.push(title);
        }
        for item in self.pages("/sync/watched/shows?extended=full,progress").await? {
            let Some(title) = title(&item["show"], "series") else { continue };
            for (place, when) in episodes(&item, "last_watched_at", false) {
                there.marks.insert(mark(&title.id, Some(place)), when);
            }
            there.names.push(title);
        }
        for item in self.pages("/sync/watchlist").await? {
            let title = match word(&item, "type").as_str() {
                "movie" => title(&item["movie"], "movie"),
                "show" => title(&item["show"], "series"),
                _ => None,
            };
            there.saved.extend(title);
        }
        Ok(Some(there))
    }

    async fn read_simkl(&self, seen: &str, known: Known) -> Result<Option<There>, Problem> {
        const PARTS: &str = "extended=full_anime_seasons&episode_watched_at=yes&include_all_episodes=yes&language=en";
        let new = self.get("/sync/activities").await?;
        let old: Value = serde_json::from_str(seen).unwrap_or_default();
        let from = word(&old, "all");
        if !from.is_empty() && word(&new, "all") == from {
            return Ok(None);
        }
        let mut there = There { seen: new.to_string(), ..There::default() };
        if from.is_empty() {
            for kind in ["shows", "movies", "anime"] {
                let list = self.get(&format!("/sync/all-items/{kind}?{PARTS}")).await?;
                add_simkl(&mut there, &list);
            }
            return Ok(Some(there));
        }
        // Only what changed since. What was removed isn't in it.
        there.marks = known.marks.into_iter().map(|mark| (mark, 0)).collect();
        there.kept = known.saved;
        let date: String = percent_encoding::utf8_percent_encode(&from, percent_encoding::NON_ALPHANUMERIC).collect();
        add_simkl(&mut there, &self.get(&format!("/sync/all-items?date_from={date}&{PARTS}")).await?);
        let gone = |kind: &str| word(&new[kind], "removed_from_list") != word(&old[kind], "removed_from_list");
        if ["tv_shows", "movies", "anime"].into_iter().any(gone) {
            let list = self.get("/sync/all-items?extended=ids_only").await?;
            let left: BTreeSet<String> = items(&list).filter_map(|(_, item, kind)| id(media(item), kind)).collect();
            there.marks.retain(|mark, _| left.contains(crate::sync::unmark(mark).0));
            there.kept.retain(|key| key.split_once('|').is_some_and(|(_, id)| left.contains(id)));
        }
        Ok(Some(there))
    }

    /// Ends the access of this device.
    pub async fn sign_out(&self) {
        let tokens = self.tokens.lock().await.clone();
        let ask = |path| request(&self.client, self.service, &self.keys, Method::POST, path);
        let _ = match self.service {
            Service::Trakt => {
                let body = json!({
                    "token": tokens.access, "client_id": self.keys.id, "client_secret": self.keys.secret,
                });
                send(json_body(ask("/oauth/revoke"), &body)).await
            }
            Service::Simkl => {
                let fields = [("client_id", self.keys.id.as_str()), ("token", &tokens.access)];
                send(form(ask("/oauth2/revoke"), &fields)).await
            }
        };
    }
}

/// What this device knows of the account, for a service that only tells what changed.
#[derive(Clone, Default)]
pub struct Known {
    pub marks: BTreeSet<String>,
    pub saved: BTreeSet<String>,
}

fn is_anime_id(id: &str) -> bool {
    ["kitsu:", "mal:", "anilist:", "anidb:"].iter().any(|start| id.starts_with(start))
}

/// How the service names a title of ours, or nothing when it can't know it.
pub fn ids(service: Service, id: &str) -> Option<Value> {
    if id.starts_with("tt") {
        let imdb = id.split(':').next()?;
        let digits = &imdb[2..];
        return (!digits.is_empty() && digits.bytes().all(|byte| byte.is_ascii_digit()))
            .then(|| json!({ "imdb": imdb }));
    }
    let (name, number) = id.split_once(':')?;
    let number: u64 = number.parse().ok()?;
    let known = match service {
        Service::Trakt => matches!(name, "tmdb" | "tvdb"),
        Service::Simkl => matches!(name, "tmdb" | "tvdb") || is_anime_id(id),
    };
    known.then(|| json!({ name: number }))
}

fn named(ids: Value, title: &Title) -> Value {
    let mut item = json!({ "ids": ids });
    if !title.name.is_empty() {
        item["title"] = json!(title.name);
    }
    if let Some(year) = title.year.get(..4).and_then(|year| year.parse::<u32>().ok()) {
        item["year"] = json!(year);
    }
    item
}

/// The body for changes of one kind.
fn body_of(service: Service, changes: &[Change]) -> Option<Value> {
    let mut films = Vec::new();
    let mut shows: BTreeMap<&str, (Value, BTreeMap<i64, Vec<Value>>)> = BTreeMap::new();
    for change in changes {
        let Some(ids) = ids(service, &change.title.id) else { continue };
        let mut item = named(ids, &change.title);
        let when = chrono::DateTime::from_timestamp(change.when as i64, 0)
            .map(|when| when.to_rfc3339_opts(chrono::SecondsFormat::Secs, true));
        if change.kind == Kind::Saved && change.on && service == Service::Simkl {
            item["to"] = json!("plantowatch");
        }
        let watched = change.kind == Kind::Watched && change.on;
        match change.place {
            Some((season, number)) if change.kind == Kind::Watched => {
                if service == Service::Simkl && change.anime && !is_anime_id(&change.title.id) {
                    item["use_tvdb_anime_seasons"] = json!(true);
                }
                let mut episode = json!({ "number": number });
                if watched {
                    episode["watched_at"] = json!(when);
                }
                let (_, seasons) = shows.entry(&change.title.id).or_insert_with(|| (item, BTreeMap::new()));
                seasons.entry(season).or_default().push(episode);
            }
            _ if change.title.is_series() => {
                if watched && service == Service::Simkl {
                    item["status"] = json!("completed");
                }
                shows.entry(&change.title.id).or_insert_with(|| (item, BTreeMap::new()));
            }
            _ => {
                if watched {
                    item["watched_at"] = json!(when);
                }
                films.push(item);
            }
        }
    }
    let shows: Vec<Value> = shows
        .into_values()
        .map(|(mut show, seasons)| {
            if !seasons.is_empty() {
                let list = seasons.into_iter().map(|(number, list)| json!({ "number": number, "episodes": list }));
                show["seasons"] = list.collect();
            }
            show
        })
        .collect();
    (!films.is_empty() || !shows.is_empty()).then(|| json!({ "movies": films, "shows": shows }))
}

fn time(value: &Value) -> u64 {
    let time = value.as_str().and_then(|text| chrono::DateTime::parse_from_rfc3339(text).ok());
    time.map_or(0, |time| time.timestamp().max(0) as u64)
}

/// Our id of a title there.
fn id(media: &Value, kind: &str) -> Option<String> {
    let ids = &media["ids"];
    let imdb = word(ids, "imdb");
    if imdb.starts_with("tt") {
        return Some(imdb);
    }
    let names: &[&str] = if kind == "anime" { &["kitsu", "mal"] } else { &["tmdb"] };
    names.iter().find_map(|name| {
        let number = ids[name].as_u64().or_else(|| ids[name].as_str()?.parse().ok())?;
        Some(format!("{name}:{number}"))
    })
}

fn title(media: &Value, kind: &str) -> Option<Title> {
    let id = id(media, kind)?;
    Some(Title {
        poster: id.starts_with("tt").then(|| sources::imdb_poster(&id)),
        kind: if kind == "anime" { "series" } else { kind }.to_owned(),
        name: Some(word(media, "title")).filter(|name| !name.is_empty())?,
        year: media["year"].as_i64().map(|year| year.to_string()).unwrap_or_default(),
        id,
        ..Title::default()
    })
}

/// The watched episodes of a title. `mapped` takes the numbers that IMDb and TVDB use for an anime.
fn episodes(item: &Value, when: &str, mapped: bool) -> Vec<((i64, i64), u64)> {
    let list = |value: &Value| value.as_array().cloned().unwrap_or_default();
    let mut found = Vec::new();
    for season in list(&item["seasons"]) {
        for episode in list(&season["episodes"]) {
            let place = if mapped {
                (episode["tvdb"]["season"].as_i64(), episode["tvdb"]["episode"].as_i64())
            } else {
                (season["number"].as_i64(), episode["number"].as_i64())
            };
            if let (Some(season), Some(number)) = place {
                found.push(((season, number), time(&episode[when])));
            }
        }
    }
    found
}

fn media(item: &Value) -> &Value {
    if item["movie"].is_object() { &item["movie"] } else { &item["show"] }
}

/// The rows of an answer from Simkl, each with the list it is in and its kind.
fn items(answer: &Value) -> impl Iterator<Item = (&'static str, &Value, &'static str)> {
    ["shows", "movies", "anime"].into_iter().flat_map(move |list| {
        answer[list].as_array().into_iter().flatten().map(move |item| {
            let film = list == "movies" || word(item, "anime_type") == "movie";
            (
                list,
                item,
                if film {
                    "movie"
                } else if list == "anime" {
                    "anime"
                } else {
                    "series"
                },
            )
        })
    })
}

fn add_simkl(there: &mut There, answer: &Value) {
    for (list, item, kind) in items(answer) {
        let Some(title) = title(media(item), kind) else { continue };
        let status = word(item, "status");
        let key = crate::sync::key(&title);
        there.kept.remove(&key);
        if status == "plantowatch" {
            there.saved.push(title.clone());
        }
        if kind == "movie" {
            if status == "completed" {
                there.marks.insert(title.id.clone(), time(&item["last_watched_at"]));
            } else {
                there.marks.remove(&title.id);
            }
        } else {
            if list == "shows" {
                // The seasons of an anime are several titles there with one number at IMDb, so those only add.
                there.marks.retain(|mark, _| crate::sync::unmark(mark).0 != title.id);
            }
            let mapped = kind == "anime" && title.id.starts_with("tt");
            for (place, when) in episodes(item, "watched_at", mapped) {
                there.marks.insert(mark(&title.id, Some(place)), when);
            }
        }
        there.names.push(title);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn change(kind: Kind, id: &str, place: Option<(i64, i64)>, on: bool) -> Change {
        let kind_of = if place.is_some() { "series" } else { "movie" };
        let title = Title { id: id.into(), kind: kind_of.into(), year: "2020-".into(), ..Title::default() };
        Change { kind, on, title, place, when: 1_700_000_000, anime: false }
    }

    #[test]
    fn only_numbers_the_service_knows() {
        assert_eq!(ids(Service::Trakt, "tt0111161"), Some(json!({ "imdb": "tt0111161" })));
        assert_eq!(ids(Service::Trakt, "tmdb:55"), Some(json!({ "tmdb": 55 })));
        assert_eq!(ids(Service::Trakt, "kitsu:1"), None);
        assert_eq!(ids(Service::Simkl, "kitsu:1"), Some(json!({ "kitsu": 1 })));
        for strange in ["tt", "ttabc", "dev:film", "https://host/key", ""] {
            assert_eq!(ids(Service::Simkl, strange), None);
        }
    }

    #[test]
    fn episodes_go_together_under_their_show() {
        let list = [
            change(Kind::Watched, "tt1", Some((1, 1)), true),
            change(Kind::Watched, "tt1", Some((1, 2)), true),
            change(Kind::Watched, "tt1", Some((2, 1)), true),
            change(Kind::Watched, "tt2", None, true),
            change(Kind::Watched, "own:file", None, true),
        ];
        let body = body_of(Service::Trakt, &list).unwrap();
        assert_eq!(body["shows"].as_array().unwrap().len(), 1);
        assert_eq!(body["shows"][0]["year"], 2020);
        assert_eq!(body["shows"][0]["seasons"][0]["episodes"][1]["number"], 2);
        assert_eq!(body["shows"][0]["seasons"][1]["episodes"][0]["watched_at"], "2023-11-14T22:13:20Z");
        assert_eq!(body["movies"].as_array().unwrap().len(), 1);
        assert_eq!(body_of(Service::Trakt, &list[4..]), None);
        let saved = body_of(Service::Simkl, &[change(Kind::Saved, "tt2", None, true)]).unwrap();
        assert_eq!(saved["movies"][0]["to"], "plantowatch");
    }

    #[test]
    fn simkl_lists_become_marks_and_a_library() {
        let mut there = There::default();
        there.marks.insert("tt1|1|9".into(), 0);
        there.kept.insert("movie|tt5".into());
        let answer = json!({
            "shows": [{ "status": "watching", "show": { "title": "One", "ids": { "imdb": "tt1" } },
                "seasons": [{ "number": 1, "episodes": [{ "number": 2, "watched_at": "2026-01-01T00:00:00Z" }] }] }],
            "movies": [
                { "status": "completed", "last_watched_at": "2026-01-01T00:00:00Z",
                  "movie": { "title": "Five", "ids": { "imdb": "tt5" } } },
                { "status": "plantowatch", "movie": { "title": "Six", "year": 1999, "ids": { "tmdb": "6" } } }],
            "anime": [{ "status": "watching", "show": { "title": "Seven", "ids": { "imdb": "tt7" } },
                "seasons": [{ "number": 1, "episodes": [
                    { "number": 3, "tvdb": { "season": 2, "episode": 1 } }, { "number": 4 }] }] }],
        });
        add_simkl(&mut there, &answer);
        assert_eq!(there.marks.keys().collect::<Vec<_>>(), ["tt1|1|2", "tt5", "tt7|2|1"]);
        assert_eq!(there.saved.len(), 1);
        assert_eq!((there.saved[0].id.as_str(), there.saved[0].year.as_str()), ("tmdb:6", "1999"));
        assert!(there.kept.is_empty());
        add_simkl(&mut there, &Value::Null);
    }
}
