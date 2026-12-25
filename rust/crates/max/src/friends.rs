//! Friends, the same as in the phone app: the calls to its friends service, and what may be shared.
//!
//! A random key names this profile to the service. Whoever has it can use the profile, so it is kept in a
//! file only this user can read, and is never logged.

use std::collections::{HashMap, HashSet};
use std::path::{Path, PathBuf};
use std::sync::{Mutex, MutexGuard};
use std::time::Duration;

use reqwest::Client;
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};

use crate::party::{LETTERS, Media};

/// The project behind the phone app's friends. The key only names it, and is public.
const SERVER: &str = match option_env!("NUVIO_MAX_FRIENDS") {
    Some(address) => address,
    None => "https://lzcqfbtvjvmksnkcjpkm.supabase.co",
};
const KEY: &str = "sb_publishable_A1CLFpu92RSEAm8vEuciBA_N04anC8G";
/// The page behind it opens the phone app. The code follows a #, so the web server never sees it.
const LINK: &str = "https://fatechopper.github.io/NuvioMax/friend/#";
const LARGEST: usize = 4 * 1024 * 1024;
const POSTERS: &[&str] = &[
    "image.tmdb.org",
    "images.metahub.space",
    "live.metahub.space",
    "m.media-amazon.com",
    "artworks.thetvdb.com",
    "media.kitsu.app",
    "media.kitsu.io",
    "s4.anilist.co",
    "cdn.myanimelist.net",
];

/// The letters of a friend code.
pub const LENGTH: usize = 8;
/// The letters of a friends key.
pub const KEY_LENGTH: usize = 64;

/// A title as friends see it. `ago` is in seconds, by the server's clock.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Watched {
    #[serde(rename = "type")]
    pub kind: String,
    pub id: String,
    pub title: String,
    pub poster: Option<String>,
    pub season: Option<i64>,
    pub episode: Option<i64>,
    #[serde(skip_serializing)]
    pub finished: bool,
    #[serde(skip_serializing)]
    pub ago: i64,
}

#[derive(Debug, Clone, Default, PartialEq, Deserialize)]
#[serde(default)]
pub struct Person {
    pub id: String,
    pub name: String,
    pub avatar_url: Option<String>,
    pub avatar_color: Option<String>,
    pub sharing: bool,
    /// Parties both were in.
    pub parties: i64,
    pub seen_ago: Option<i64>,
    pub activity: Vec<Watched>,
}

#[derive(Debug, Clone, Default, PartialEq, Deserialize)]
#[serde(default)]
pub struct Me {
    pub name: String,
    pub avatar_url: Option<String>,
    pub avatar_color: Option<String>,
    pub code: String,
    pub sharing: bool,
}

#[derive(Debug, Clone, Default, PartialEq, Deserialize)]
#[serde(default)]
pub struct Invite {
    pub id: String,
    pub from: Person,
    pub party_code: String,
    pub title: String,
    pub season: Option<i64>,
    pub episode: Option<i64>,
}

#[derive(Debug, Clone, Default, PartialEq, Deserialize)]
#[serde(default)]
pub struct Snapshot {
    pub me: Me,
    pub friends: Vec<Person>,
    pub received: Vec<Person>,
    pub sent: Vec<Person>,
    pub blocked: Vec<Person>,
    pub invites: Vec<Invite>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Problem {
    Network,
    NotFound,
    OwnCode,
    Already,
    Full,
    TooMany,
    /// The service doesn't know this profile any more.
    Gone,
    Invalid,
}

impl std::fmt::Display for Problem {
    fn fmt(&self, f: &mut std::fmt::Formatter) -> std::fmt::Result {
        f.write_str(match self {
            Self::Network => "The friends service can't be reached",
            Self::NotFound => "Nobody has that code",
            Self::OwnCode => "That's your own code",
            Self::Already => "You're already friends",
            Self::Full => "That friends list is full",
            Self::TooMany => "Too many tries. Wait a while and try again",
            Self::Gone => "Your friends profile no longer exists",
            Self::Invalid => "That didn't work. Try again",
        })
    }
}

impl Watched {
    /// Such as "Seams S1 E2".
    pub fn name(&self) -> String {
        named(&self.title, self.season, self.episode)
    }

    /// What plays is told again every few minutes, so an older word means that it stopped.
    pub fn playing(&self) -> bool {
        !self.finished && self.ago < 10 * 60
    }

    pub fn when(&self) -> String {
        match self.ago {
            ..60 => "just now".into(),
            60..3600 => format!("{} min ago", self.ago / 60),
            3600..86_400 => format!("{} h ago", self.ago / 3600),
            _ => format!("{} d ago", self.ago / 86_400),
        }
    }

    /// The poster to show: the one sent along, or the public one for an IMDb number.
    pub fn picture(&self) -> Option<String> {
        poster(self.poster.as_deref()).or_else(|| {
            (self.id.starts_with("tt") && is_public(&self.id))
                .then(|| format!("https://images.metahub.space/poster/medium/{}/img", self.id))
        })
    }
}

pub fn named(title: &str, season: Option<i64>, episode: Option<i64>) -> String {
    match (season, episode) {
        (Some(season), Some(episode)) => format!("{title} S{season} E{episode}"),
        _ => title.to_owned(),
    }
}

impl Person {
    pub fn online(&self) -> bool {
        self.seen_ago.is_some_and(|ago| ago < 3 * 60)
    }

    pub fn latest(&self) -> Option<&Watched> {
        self.activity.iter().min_by_key(|watched| watched.ago)
    }

    pub fn line(&self) -> String {
        match self.latest() {
            Some(latest) if latest.playing() => format!("Watching {}", latest.name()),
            Some(latest) if latest.finished => format!("Finished {}, {}", latest.name(), latest.when()),
            Some(latest) => format!("Watched {}, {}", latest.name(), latest.when()),
            None if self.sharing => "Nothing shared yet".into(),
            None => "Not sharing".into(),
        }
    }
}

// Codes

pub fn read_code(typed: &str) -> String {
    // A pasted invite has the code after the #.
    let typed = typed.rsplit('#').next().unwrap_or_default().to_uppercase();
    typed.chars().filter(|letter| LETTERS.contains(*letter)).take(LENGTH).collect()
}

pub fn spaced(code: &str) -> String {
    if code.len() > LENGTH / 2 && code.is_ascii() {
        format!("{}-{}", &code[..LENGTH / 2], &code[LENGTH / 2..])
    } else {
        code.to_owned()
    }
}

pub fn link(code: &str) -> String {
    format!("{LINK}{code}")
}

pub fn read_key(typed: &str) -> String {
    typed.to_lowercase().chars().filter(char::is_ascii_hexdigit).take(KEY_LENGTH).collect()
}

fn is_key(key: &str) -> bool {
    key.len() == KEY_LENGTH && key.bytes().all(|letter| matches!(letter, b'0'..=b'9' | b'a'..=b'f'))
}

pub fn new_key() -> String {
    let bytes: [u8; KEY_LENGTH / 2] = rand::random();
    bytes.iter().map(|byte| format!("{byte:02x}")).collect()
}

// What may leave this device

/// Whether a public catalogue made this number, so that it says nothing about someone's own files.
fn is_public(id: &str) -> bool {
    let digits = |text: &str, least, most| {
        (least..=most).contains(&text.len()) && text.bytes().all(|byte| byte.is_ascii_digit())
    };
    if let Some(number) = id.strip_prefix("tt") {
        return digits(number, 5, 12);
    }
    id.split_once(':').is_some_and(|(of, number)| {
        matches!(of, "tmdb" | "tvdb" | "kitsu" | "mal" | "anilist") && digits(number, 1, 12)
    })
}

/// A poster's address only if a public catalogue serves it. Others can hold a key of their owner, or tell a
/// stranger who looks at it, so this is asked both before sending and before showing.
fn poster(url: Option<&str>) -> Option<String> {
    let url = url
        .filter(|url| url.len() <= 512 && !url.contains(['?', '#', '@', '\\']) && !url.contains(char::is_whitespace))?;
    let host = url.strip_prefix("https://")?.split('/').next()?;
    POSTERS.contains(&host).then(|| url.to_owned())
}

/// The title as friends may see it. None for playlists, home servers, files and whatever else has no public number.
pub fn shareable(media: &Media) -> Option<Watched> {
    let kind = match media.meta_type.to_lowercase().as_str() {
        "movie" | "film" => "movie",
        "series" | "show" | "tvshow" | "anime" => "series",
        _ => return None,
    };
    let title: String = media.title.trim().chars().take(200).collect();
    (is_public(&media.meta_id) && !title.is_empty()).then(|| Watched {
        kind: kind.into(),
        id: media.meta_id.clone(),
        title,
        poster: poster(media.poster.as_deref()),
        season: media.season,
        episode: media.episode,
        ..Watched::default()
    })
}

/// Tells when to say what plays: after two minutes of it, every five minutes after that, and once near the end.
#[derive(Debug, Default)]
pub struct Report {
    played: f64,
    next: f64,
    done: bool,
}

const FIRST: f64 = 120.0;
const AGAIN: f64 = 300.0;

impl Report {
    /// `gone` seconds went by. Says whether to report, and if as finished.
    pub fn due(&mut self, gone: f64, playing: bool, position: f64, duration: f64) -> Option<bool> {
        if playing {
            self.played += gone.clamp(0.0, 2.0);
        }
        if self.done || self.played < FIRST {
            return None;
        }
        if duration > 0.0 && position >= duration * 0.9 {
            self.done = true;
            return Some(true);
        }
        (playing && self.played >= self.next).then(|| {
            self.next = self.played + AGAIN;
            false
        })
    }

    /// The last one didn't arrive.
    pub fn failed(&mut self, finished: bool) {
        if finished {
            self.done = false;
        }
        self.next = self.played + 60.0;
    }
}

// What to watch, and with whom

/// Titles friends watch, the best first, with their names. One counts for more when several friends watch it, when
/// they did lately, and when their taste is like that of the viewer, who has `seen` some titles. Those are left out.
pub fn picks(friends: &[Person], seen: &HashSet<String>) -> Vec<(Watched, Vec<String>)> {
    let mut found: Vec<(Watched, Vec<String>, f64)> = Vec::new();
    for friend in friends {
        let same = friend.activity.iter().filter(|watched| seen.contains(&watched.id)).count().min(6);
        let taste = 1.0 + 0.25 * same as f64;
        for watched in friend.activity.iter().filter(|watched| !seen.contains(&watched.id)) {
            let score = taste * 0.5_f64.powf(watched.ago.max(0) as f64 / (5.0 * 86_400.0));
            match found.iter_mut().find(|known| (&known.0.kind, &known.0.id) == (&watched.kind, &watched.id)) {
                Some(known) => {
                    known.1.push(friend.name.clone());
                    known.2 += score;
                }
                None => found.push((watched.clone(), vec![friend.name.clone()], score)),
            }
        }
    }
    found.sort_by(|a, b| b.2.total_cmp(&a.2).then(a.0.ago.cmp(&b.0.ago)));
    found.into_iter().take(20).map(|(watched, names, _)| (watched, names)).collect()
}

pub fn who(names: &[String]) -> String {
    match names {
        [] => String::new(),
        [one] => one.clone(),
        [one, two] => format!("{one} and {two}"),
        [one, more @ ..] => format!("{one} and {} more", more.len()),
    }
}

/// Friends in the order they are worth inviting to a party with this title, and why.
fn suggest(friends: &[Person], id: &str) -> Vec<(Person, &'static str)> {
    let mut found: Vec<_> = friends
        .iter()
        .map(|friend| {
            let same = friend
                .activity
                .iter()
                .any(|watched| watched.id == id && !(watched.kind == "movie" && watched.finished));
            let score = if friend.online() { 4.0 } else { 0.0 }
                + if same { 3.0 } else { 0.0 }
                + friend.parties.min(4) as f64 * 0.5;
            let why = match (same, friend.online(), friend.parties > 0) {
                (true, ..) => "Watching this too",
                (_, true, _) => "Online",
                (.., true) => "You've watched together",
                _ => "",
            };
            (friend.clone(), why, score)
        })
        .collect();
    found.sort_by(|a, b| b.2.total_cmp(&a.2));
    found.into_iter().map(|(friend, why, _)| (friend, why)).collect()
}

// What is known now. Android's player asks for it from its own thread.

#[derive(Default)]
struct Known {
    snapshot: Option<Snapshot>,
    /// Who was invited from here, as the party's code and the friend.
    invited: HashSet<(String, String)>,
}

static KNOWN: Mutex<Option<Known>> = Mutex::new(None);

fn known() -> MutexGuard<'static, Option<Known>> {
    KNOWN.lock().unwrap_or_else(std::sync::PoisonError::into_inner)
}

pub fn snapshot() -> Option<Snapshot> {
    known().as_ref()?.snapshot.clone()
}

/// Whether this profile lets friends see what it watches.
pub fn sharing() -> bool {
    known().as_ref().and_then(|known| known.snapshot.as_ref()).is_some_and(|snapshot| snapshot.me.sharing)
}

pub fn learn(snapshot: Option<Snapshot>) {
    match snapshot {
        Some(snapshot) => known().get_or_insert_default().snapshot = Some(snapshot),
        None => *known() = None,
    }
}

pub fn was_invited(party: &str, person: &str) {
    known().get_or_insert_default().invited.insert((party.into(), person.into()));
}

/// Someone who could join the party.
pub struct Guest {
    pub person: Person,
    pub why: &'static str,
    pub invited: bool,
}

/// Friends to invite to the party this device is in. Nobody when it is full, or its video can't be named to others.
pub fn guests() -> Vec<Guest> {
    let Some(party) = crate::party::seen() else { return Vec::new() };
    if party.members.len() >= party.max || shareable(&party.media).is_none() {
        return Vec::new();
    }
    let known = known();
    let Some(known) = known.as_ref() else { return Vec::new() };
    let friends = known.snapshot.as_ref().map(|snapshot| snapshot.friends.as_slice()).unwrap_or_default();
    suggest(friends, &party.media.meta_id)
        .into_iter()
        .map(|(person, why)| {
            let invited = known.invited.contains(&(party.code.clone(), person.id.clone()));
            Guest { person, why, invited }
        })
        // A seat has no friend's number, so whoever was invited and sits here is known by name.
        .filter(|guest| !(guest.invited && party.members.iter().any(|(name, _)| *name == guest.person.name)))
        .collect()
}

// The key on this device

/// The keys of the profiles, by their number.
pub struct Keys {
    file: PathBuf,
    keys: HashMap<i64, String>,
}

impl Keys {
    pub fn open(folder: &Path) -> Self {
        let file = folder.join("friends.json");
        let stored = std::fs::read(&file).ok();
        let keys: HashMap<i64, String> =
            stored.and_then(|bytes| serde_json::from_slice(&bytes).ok()).unwrap_or_default();
        Self { file, keys: keys.into_iter().filter(|(_, key)| is_key(key)).collect() }
    }

    pub fn of(&self, profile: i64) -> Option<String> {
        self.keys.get(&profile).cloned()
    }

    pub fn set(&mut self, profile: i64, key: Option<String>) {
        match key {
            Some(key) => drop(self.keys.insert(profile, key)),
            None => drop(self.keys.remove(&profile)),
        }
        self.save();
    }

    pub fn clear(&mut self) {
        self.keys.clear();
        self.save();
    }

    fn save(&self) {
        let next = self.file.with_extension("json.new");
        let bytes = serde_json::to_vec(&self.keys).unwrap_or_default();
        let written = crate::store::write_private(&next, &bytes).and_then(|()| std::fs::rename(&next, &self.file));
        if let Err(error) = written {
            eprintln!("The friends key can't be saved: {error}");
        }
    }
}

// The service

/// How a profile looks to friends.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Face {
    pub name: String,
    pub picture: Option<String>,
    pub colour: Option<String>,
}

impl Face {
    pub fn new(name: &str, picture: Option<&str>, colour: Option<&str>) -> Self {
        let name: String = name.chars().filter(|letter| !letter.is_control()).collect();
        let name: String = name.trim().chars().take(40).collect();
        let name = name.trim();
        // A supporter's picture only has a link that soon runs out, so friends see the first letter instead.
        let picture = picture
            .filter(|url| url.starts_with("https://") && url.len() <= 512 && !url.contains(['?', '#']))
            .map(str::to_owned);
        let colour = colour.filter(|text| {
            text.len() == 7 && text.starts_with('#') && text[1..].bytes().all(|letter| letter.is_ascii_hexdigit())
        });
        let name = if name.is_empty() { "Nuvio" } else { name };
        Self { name: name.to_owned(), picture, colour: colour.map(str::to_owned) }
    }

    fn differs(&self, me: &Me) -> bool {
        (&self.name, &self.picture, &self.colour) != (&me.name, &me.avatar_url, &me.avatar_color)
    }
}

/// The service, as one profile sees it.
#[derive(Clone)]
pub struct Service {
    pub client: Client,
    pub key: String,
}

type Answer<T> = Result<T, Problem>;

impl Service {
    async fn call(&self, function: &str, mut with: Value) -> Answer<Value> {
        with["p_token"] = self.key.as_str().into();
        let request = self
            .client
            .post(format!("{SERVER}/rest/v1/rpc/friends_{function}"))
            .header("apikey", KEY)
            .header("content-type", "application/json")
            .timeout(Duration::from_secs(20))
            .body(with.to_string());
        let mut answer = request.send().await.map_err(|_| Problem::Network)?;
        if !answer.status().is_success() {
            return Err(Problem::Network);
        }
        let mut bytes = Vec::new();
        while let Some(chunk) = answer.chunk().await.map_err(|_| Problem::Network)? {
            if bytes.len() + chunk.len() > LARGEST {
                return Err(Problem::Network);
            }
            bytes.extend_from_slice(&chunk);
        }
        let answer: Value = serde_json::from_slice(&bytes).map_err(|_| Problem::Network)?;
        match answer.get("error").and_then(Value::as_str) {
            None => Ok(answer),
            Some("not_found") => Err(Problem::NotFound),
            Some("own_code") => Err(Problem::OwnCode),
            Some("already_friends") => Err(Problem::Already),
            Some("full") => Err(Problem::Full),
            Some("rate_limited") => Err(Problem::TooMany),
            Some("unknown") => Err(Problem::Gone),
            Some(_) => Err(Problem::Invalid),
        }
    }

    /// A call that answers with everything there is to know.
    pub async fn ask(&self, function: &str, with: Value) -> Answer<Snapshot> {
        let answer = self.call(function, with).await?;
        // Something else than the service answered, such as a page that says it sleeps.
        if answer.get("me").is_none() {
            return Err(Problem::Network);
        }
        serde_json::from_value(answer).map_err(|_| Problem::Network)
    }

    async fn start(&self, face: &Face) -> Answer<Snapshot> {
        let with = json!({ "p_name": face.name, "p_avatar_url": face.picture, "p_avatar_color": face.colour });
        self.ask("start", with).await
    }

    /// Makes the profile.
    pub async fn join(&self, face: &Face, sharing: bool) -> Answer<Snapshot> {
        let snapshot = self.start(face).await?;
        if sharing { self.ask("set_sharing", json!({ "p_sharing": true })).await } else { Ok(snapshot) }
    }

    /// What is new. A new name or picture of the profile goes to friends on the way.
    pub async fn sync(&self, face: &Face, me: Option<&Me>) -> Answer<Snapshot> {
        if me.is_some_and(|me| face.differs(me)) { self.start(face).await } else { self.ask("sync", json!({})).await }
    }

    pub async fn shared(&self) -> Answer<Vec<Watched>> {
        let mut answer = self.call("shared", json!({})).await?;
        serde_json::from_value(answer["activity"].take()).map_err(|_| Problem::Network)
    }

    pub async fn unshare(&self, watched: &Watched) -> Answer<()> {
        self.call("unshare", json!({ "p_type": watched.kind, "p_id": watched.id })).await.map(drop)
    }

    pub async fn watching(&self, watched: &Watched, finished: bool) -> Answer<()> {
        self.call("watching", json!({ "p_media": watched, "p_finished": finished })).await.map(drop)
    }

    pub async fn invite(&self, person: &str, party: &str, watched: &Watched) -> Answer<()> {
        let with = json!({ "p_people": [person], "p_party_code": party, "p_media": watched });
        let answer = self.call("invite", with).await?;
        let invited = answer.get("invited").and_then(Value::as_array).ok_or(Problem::Network)?;
        if invited.iter().any(|id| id == person) { Ok(()) } else { Err(Problem::NotFound) }
    }

    pub async fn delete(&self) -> Answer<()> {
        self.call("delete", json!({})).await.map(drop)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn watched(id: &str, ago: i64) -> Watched {
        Watched { kind: "series".into(), id: id.into(), title: id.into(), ago, ..Watched::default() }
    }

    fn person(name: &str, activity: Vec<Watched>) -> Person {
        Person { id: name.into(), name: name.into(), sharing: true, activity, ..Person::default() }
    }

    #[test]
    fn only_public_titles_are_shared() {
        let media = |id: &str, kind: &str, poster: &str| Media {
            meta_id: id.into(),
            meta_type: kind.into(),
            title: " Seams ".into(),
            poster: Some(poster.into()),
            ..Media::default()
        };
        let shared = shareable(&media("tt1234567", "Anime", "https://image.tmdb.org/t/p/w500/a.jpg")).unwrap();
        assert_eq!((shared.kind.as_str(), shared.title.as_str()), ("series", "Seams"));
        assert_eq!(shared.poster.as_deref(), Some("https://image.tmdb.org/t/p/w500/a.jpg"));
        for (id, kind) in [
            ("tt12", "movie"),
            ("max-server:ab:9", "movie"),
            ("tmdb:x", "movie"),
            ("tt1234567", "channel"),
            ("tt1234567:1:2", "series"),
        ] {
            assert!(shareable(&media(id, kind, "")).is_none(), "{id} {kind}");
        }
        for poster in [
            "http://image.tmdb.org/a.jpg",
            "https://image.tmdb.org/a.jpg?key=1",
            "https://image.tmdb.org@evil.example/a.jpg",
            "https://evil.example/a.jpg",
        ] {
            assert_eq!(shareable(&media("tmdb:5", "movie", poster)).unwrap().poster, None, "{poster}");
        }
    }

    #[test]
    fn codes_and_keys_are_read_as_people_paste_them() {
        assert_eq!(read_code("abcd-efgh"), "ABCDEFGH");
        assert_eq!(read_code("Add me: https://x.example/friend/#K7M2PQRS"), "K7M2PQRS");
        assert_eq!(spaced("K7M2PQRS"), "K7M2-PQRS");
        assert_eq!(spaced("K7M"), "K7M");
        assert!(is_key(&new_key()));
        assert!(is_key(&read_key(&format!(" {} ", "AB".repeat(32)))));
        assert!(!is_key("abc"));
    }

    #[test]
    fn a_title_is_reported_once_it_was_really_watched() {
        let mut report = Report::default();
        let mut told = Vec::new();
        for second in 0..1000 {
            if let Some(finished) = report.due(1.0, true, f64::from(second), 1000.0) {
                told.push((second, finished));
            }
        }
        assert_eq!(told, [(119, false), (419, false), (719, false), (900, true)]);
        let mut paused = Report::default();
        assert!((0..500).all(|_| paused.due(1.0, false, 950.0, 1000.0).is_none()));
    }

    #[test]
    fn picks_leave_out_what_was_seen_and_prefer_what_several_watch() {
        let day = 86_400;
        let friends = [
            person("Ada", vec![watched("a", day), watched("b", 0), watched("seen", 0)]),
            person("Ben", vec![watched("a", day), watched("c", 60 * day)]),
        ];
        let picks = picks(&friends, &HashSet::from(["seen".to_owned()]));
        let ids: Vec<_> = picks.iter().map(|(watched, names)| (watched.id.as_str(), who(names))).collect();
        assert_eq!(ids, [("a", "Ada and Ben".into()), ("b", "Ada".into()), ("c", "Ben".into())]);
    }

    #[test]
    fn whoever_is_there_and_watches_the_same_is_asked_first() {
        let here = |mut person: Person| {
            person.seen_ago = Some(5);
            person
        };
        let friends = [
            person("Away", vec![]),
            person("Same", vec![watched("x", 90_000)]),
            here(person("Here", vec![])),
            here(person("Both", vec![watched("x", 5)])),
        ];
        let names: Vec<_> = suggest(&friends, "x").into_iter().map(|(friend, why)| (friend.name, why)).collect();
        assert_eq!(
            names,
            [
                ("Both".to_owned(), "Watching this too"),
                ("Here".to_owned(), "Online"),
                ("Same".to_owned(), "Watching this too"),
                ("Away".to_owned(), "")
            ]
        );
    }

    #[test]
    fn a_face_never_carries_a_signed_link() {
        let face = Face::new(" \u{7} ", Some("https://x.example/a.png?token=1"), Some("red"));
        assert_eq!(face, Face { name: "Nuvio".into(), ..Face::default() });
        let face = Face::new("Kim", Some("https://x.example/a.png"), Some("#12abEF"));
        assert!(face.picture.is_some() && face.colour.is_some());
    }
}
