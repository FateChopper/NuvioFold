//! The rows that Home fills by itself, from what the viewer watched and saved. The same rows as in the phone app.
//!
//! Nothing about the viewer leaves this device except the titles that are looked up.

use std::collections::{BTreeMap, HashMap, HashSet};
use std::path::Path;
use std::sync::Arc;
use std::time::Duration;

use futures_util::future::join_all;
use reqwest::Client;
use serde::{Deserialize, Serialize};
use tokio::sync::Semaphore;

use crate::app::{App, post};
use crate::browse;
use crate::collections::{self, Folder, List};
use crate::sources::{self, Source};
use crate::store::{Data, now, place_in};
use crate::titles::{Title, today};
use crate::{Screen, tmdb};

mod countries;
pub use countries::is_country;

/// Answers are asked for again after this many seconds.
const FRESH: u64 = 6 * 60 * 60;
/// Several changes in a row, such as after signing in, are looked at once.
const SETTLE: Duration = Duration::from_millis(1500);
const REQUESTS: usize = 4;
/// How many titles tell which genres the viewer likes.
const FOR_GENRES: usize = 20;
const RECENT_SEEDS: usize = 6;
/// The best of all time are shown one part of the list a day, out of so many.
const PARTS_OF_BEST: i64 = 5;
const FEWEST: usize = 4;
const MOST: usize = 60;

/// The rows in the order Home shows them.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum Slot {
    Latest,
    Watchlist,
    Favourite,
    Trending,
    Recent,
    Country,
    Best,
    Other,
    Popular,
}

const SLOTS: [Slot; 9] = [
    Slot::Latest,
    Slot::Watchlist,
    Slot::Favourite,
    Slot::Trending,
    Slot::Recent,
    Slot::Country,
    Slot::Best,
    Slot::Other,
    Slot::Popular,
];

impl Slot {
    fn key(self) -> &'static str {
        match self {
            Self::Latest => "own:latest",
            Self::Watchlist => "own:watchlist",
            Self::Favourite => "own:favourite",
            Self::Trending => "own:trending",
            Self::Recent => "own:recent",
            Self::Country => "own:country",
            Self::Best => "own:best",
            Self::Other => "own:other",
            Self::Popular => "own:popular",
        }
    }
}

/// A row with what it was asked for and when.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
struct Row {
    slot: Slot,
    asked: String,
    at: u64,
    /// The name as Home shows it: a strong part and a light one.
    name: (String, String),
    titles: Vec<Title>,
}

/// A row for Home.
pub struct Shown {
    pub key: &'static str,
    pub name: (String, String),
    pub titles: Vec<Title>,
}

#[derive(Default, Serialize, Deserialize)]
#[serde(default)]
pub struct Personal {
    /// Whose rows these are.
    profile: i64,
    rows: Vec<Row>,
    /// The genres of what was watched, by the title's id.
    genres: HashMap<String, Vec<String>>,
    #[serde(skip)]
    asked: (String, u64),
    #[serde(skip)]
    turn: u64,
}

impl Personal {
    pub fn open(folder: &Path) -> Self {
        let bytes = std::fs::read(folder.join("personal.json")).ok();
        bytes.and_then(|bytes| serde_json::from_slice(&bytes).ok()).unwrap_or_default()
    }
}

/// What the viewer watched and saved, as far as the rows look at it.
#[derive(Debug, Clone, Default)]
struct Taste {
    /// Newest first, without what was left after a few minutes.
    watched: Vec<Title>,
    /// Everything that was ever started.
    started: Vec<Title>,
    saved: Vec<Title>,
}

/// Nothing else can look up titles from the viewer's own servers and accounts.
fn known_elsewhere(title: &Title) -> bool {
    matches!(title.kind.as_str(), "movie" | "series")
        && !title.name.is_empty()
        && (title.id.starts_with("tt") || title.id.starts_with("tmdb:"))
}

impl Taste {
    fn of(data: &Data) -> Self {
        let mut names: BTreeMap<&str, &Title> = data.names.iter().map(|title| (title.id.as_str(), title)).collect();
        // These have the newer pictures and the genres.
        let whole = data.saved.iter().chain(data.progress.iter().map(|progress| &progress.title));
        names.extend(whole.map(|title| (title.id.as_str(), title)));
        let marked = data.marks.iter().filter_map(|(mark, when)| {
            let id = mark.split('|').next().unwrap_or_default();
            Some((*when, true, *names.get(id)?))
        });
        let begun = data.progress.iter().map(|progress| {
            let later = place_in(&progress.code).is_some_and(|(season, number)| season > 1 || number > 1);
            (progress.updated, progress.watched || later || progress.share() >= 0.2, &progress.title)
        });
        let mut seen: Vec<_> = marked.chain(begun).filter(|(.., title)| known_elsewhere(title)).collect();
        seen.sort_by_key(|(when, ..)| std::cmp::Reverse(*when));
        let once = |all: &mut dyn Iterator<Item = &Title>| {
            let mut ids = HashSet::new();
            all.filter(|title| ids.insert(title.id.clone())).cloned().collect::<Vec<_>>()
        };
        Self {
            watched: once(&mut seen.iter().filter(|(_, liked, _)| *liked).map(|(.., title)| *title)),
            started: once(&mut seen.iter().map(|(.., title)| *title)),
            saved: data
                .saved
                .iter()
                .filter(|title| matches!(title.kind.as_str(), "movie" | "series"))
                .cloned()
                .collect(),
        }
    }

    /// What "because you watched" starts from: the last title, and another of the recent ones every day.
    fn seeds(&self, day: i64) -> (Option<&Title>, Option<&Title>) {
        let others = self.watched.get(1..).unwrap_or_default();
        let others = &others[..others.len().min(RECENT_SEEDS)];
        (self.watched.first(), pick(others, day))
    }

    /// The genre folders by how much was watched and saved in them. What was watched last counts most, and a saved
    /// title half as much as a watched one.
    fn favourites(&self, genres: &HashMap<String, Vec<String>>) -> Vec<&'static Folder> {
        let mut points: HashMap<String, f64> = HashMap::new();
        let mut count = |names: &[String], weight: f64| {
            let keys = genre_keys(names);
            // A title in five genres says less about each of them than one in two.
            let each = weight / keys.len().max(1) as f64;
            for key in keys {
                *points.entry(key).or_default() += each;
            }
        };
        for (at, title) in self.watched.iter().take(FOR_GENRES).enumerate() {
            let names = genres.get(&title.id).unwrap_or(&title.genres);
            count(names, 1.0 / (1.0 + at as f64 / 6.0));
        }
        for (at, title) in self.saved.iter().take(FOR_GENRES).enumerate() {
            count(&title.genres, 0.5 / (1.0 + at as f64 / 6.0));
        }
        let score =
            |folder: &Folder| -> f64 { folder.genres().iter().filter_map(|name| points.get(&genre_key(name))).sum() };
        let mut liked: Vec<_> = collections::genres().iter().map(|folder| (score(folder), folder)).collect();
        liked.retain(|(score, _)| *score > 0.0);
        liked.sort_by(|a, b| b.0.total_cmp(&a.0));
        liked.into_iter().map(|(_, folder)| folder).collect()
    }
}

/// Another one every day.
fn pick<T>(from: &[T], day: i64) -> Option<&T> {
    from.get(usize::try_from(day.rem_euclid(from.len().max(1) as i64)).ok()?)
}

fn genre_key(name: &str) -> String {
    let key: String = name.to_lowercase().chars().filter(|letter| letter.is_alphanumeric()).collect();
    match key.as_str() {
        "sciencefiction" => "scifi".into(),
        "biographical" => "biography".into(),
        _ => key,
    }
}

/// Genres by one name: "Science Fiction", "Sci-Fi & Fantasy" and "Sci-Fi" all count for science fiction.
fn genre_keys(names: &[String]) -> HashSet<String> {
    names.iter().flat_map(|name| name.split(['&', ','])).map(genre_key).filter(|key| !key.is_empty()).collect()
}

fn year(title: &Title) -> Option<i32> {
    title.year.get(..4)?.parse().ok()
}

/// Titles, whichever id they come with. The same name from the same year, give or take one, is the same title.
#[derive(Default)]
struct Titles {
    ids: HashSet<String>,
    years: HashMap<String, Vec<Option<i32>>>,
}

impl Titles {
    fn name(title: &Title) -> String {
        let name: String = title.name.to_lowercase().chars().filter(|letter| letter.is_alphanumeric()).collect();
        format!("{}:{}", title.kind, if name.is_empty() { &title.name } else { &name })
    }

    fn has(&self, title: &Title) -> bool {
        let same = |known: &Option<i32>| match (known, year(title)) {
            (Some(known), Some(year)) => (known - year).abs() <= 1,
            _ => true,
        };
        self.ids.contains(&title.id) || self.years.get(&Self::name(title)).is_some_and(|years| years.iter().any(same))
    }

    fn add(&mut self, title: &Title) {
        self.ids.insert(title.id.clone());
        self.years.entry(Self::name(title)).or_default().push(year(title));
    }
}

/// The titles most like one with these genres and this year: at least two genres in common where it has two.
fn most_like(titles: Vec<Title>, genres: &[String], from: Option<i32>) -> Vec<Title> {
    let wanted = genre_keys(genres);
    if wanted.is_empty() {
        return Vec::new();
    }
    let mut found: Vec<(f64, Title)> = titles
        .into_iter()
        .filter_map(|title| {
            let own = genre_keys(&title.genres);
            let shared = own.intersection(&wanted).count();
            if shared < wanted.len().min(2) {
                return None;
            }
            let apart = year(&title).zip(from).map_or(20, |(a, b)| (a - b).abs()).min(40);
            let score = shared as f64 * 2.0 / (own.len() + wanted.len()) as f64 - f64::from(apart) / 200.0;
            Some((score, title))
        })
        .collect();
    found.sort_by(|a, b| b.0.total_cmp(&a.0));
    found.into_iter().map(|(_, title)| title).collect()
}

fn best_rated(titles: Vec<Title>) -> Vec<Title> {
    let mut rated: Vec<(f64, Title)> =
        titles.into_iter().filter_map(|title| Some((title.rating.parse().ok()?, title))).collect();
    rated.retain(|(rating, _)| *rating >= 7.5);
    rated.sort_by(|a, b| b.0.total_cmp(&a.0));
    rated.into_iter().map(|(_, title)| title).collect()
}

/// One of each list in turn, each title once.
fn mixed(lists: Vec<Vec<Title>>) -> Vec<Title> {
    let mut ids = HashSet::new();
    let longest = lists.iter().map(Vec::len).max().unwrap_or(0);
    let turns = (0..longest).flat_map(|at| lists.iter().filter_map(move |list| list.get(at)));
    turns.filter(|title| ids.insert(title.id.clone())).cloned().collect()
}

/// Asks add-ons and TMDB, a few at a time.
struct Asker {
    client: Client,
    sources: Arc<Vec<Source>>,
    /// The viewer's key for TMDB, if any.
    key: String,
    gate: Semaphore,
}

impl Asker {
    async fn list(&self, list: &List, page: u32) -> Vec<Title> {
        let Ok(_turn) = self.gate.acquire().await else { return Vec::new() };
        browse::titles(&self.client, &self.sources, &self.key, list, page).await.unwrap_or_default()
    }

    async fn all(&self, lists: &[(String, List)]) -> Vec<Title> {
        mixed(join_all(lists.iter().map(|(_, list)| self.list(list, 0))).await)
    }

    /// Films and series that TMDB finds, from two pages of each.
    async fn found(&self, page: u32, path: impl Fn(&str) -> String, filters: impl Fn(&str) -> Filters) -> Vec<Title> {
        let lists =
            ["movie", "tv"].map(|media| List::Tmdb(tmdb::List { media, path: path(media), filters: filters(media) }));
        let of = async |list: &List| {
            let (first, second) = tokio::join!(self.list(list, page), self.list(list, page + 1));
            [first, second].concat()
        };
        let (films, series) = tokio::join!(of(&lists[0]), of(&lists[1]));
        mixed(vec![films, series])
    }

    async fn genres_of(&self, title: &Title) -> Option<Vec<String>> {
        let _turn = self.gate.acquire().await.ok()?;
        let mut asked = title.clone();
        if !self.key.is_empty() {
            asked.id = tmdb::known_id(&self.client, &self.key, title).await;
        }
        Some(sources::details(&self.client, &self.sources, &asked).await?.title.genres)
    }

    /// From TMDB with a key, otherwise from the add-ons' lists of its genres.
    async fn similar(&self, seed: &Title, genres: &[String]) -> Vec<Title> {
        if !self.key.is_empty() {
            let found = tmdb::recommendations(&self.client, &self.key, seed).await.unwrap_or_default();
            if !found.is_empty() {
                return found;
            }
        }
        let first: Vec<&str> = genres.iter().take(3).map(String::as_str).collect();
        let found = self.all(&collections::by_genre(&self.sources, &first)).await;
        most_like(found, genres, year(seed))
    }

    async fn best(&self, day: i64) -> Vec<Title> {
        if self.key.is_empty() {
            let mut lists: Vec<_> =
                ["movie", "series"].iter().filter_map(|kind| collections::popular(&self.sources, kind)).collect();
            lists.extend(collections::by_genre(&self.sources, &["Drama", "Crime", "Animation"]));
            return best_rated(self.all(&lists).await);
        }
        let votes = |media: &str| if media == "tv" { "800" } else { "3000" };
        let filters =
            |media: &str| vec![("vote_count.gte", votes(media).into()), ("sort_by", "vote_average.desc".into())];
        self.found(day.rem_euclid(PARTS_OF_BEST) as u32, |media| format!("/discover/{media}"), filters).await
    }

    async fn row(&self, wish: &Wish, genres: &HashMap<String, Vec<String>>, day: i64) -> Vec<Title> {
        let discover = |media: &str| format!("/discover/{media}");
        match &wish.of {
            Of::Like(seed) => self.similar(seed, genres.get(&seed.id).unwrap_or(&seed.genres)).await,
            Of::Genre(folder) => self.all(&folder.lists(&self.sources, !self.key.is_empty(), &today())).await,
            Of::Trending => self.found(0, |media| format!("/trending/{media}/week"), |_| Vec::new()).await,
            Of::Country(code) => {
                let there = |_: &str| {
                    vec![("watch_region", code.clone()), ("with_watch_monetization_types", "flatrate".into())]
                };
                let made = |_: &str| vec![("with_origin_country", code.clone())];
                let (there, made) = tokio::join!(self.found(0, discover, there), self.found(0, discover, made));
                mixed(vec![there, made])
            }
            Of::Best => self.best(day).await,
            Of::Popular => self.found(0, discover, |_| Vec::new()).await,
        }
    }
}

type Filters = Vec<(&'static str, String)>;

enum Of {
    Like(Box<Title>),
    Genre(&'static Folder),
    Trending,
    Country(String),
    Best,
    Popular,
}

/// A row that can be made now. `asked` changes when other titles belong in it.
struct Wish {
    slot: Slot,
    asked: String,
    name: (String, String),
    of: Of,
}

fn wishes(taste: &Taste, genres: &HashMap<String, Vec<String>>, with_key: bool, date: &str, day: i64) -> Vec<Wish> {
    let mut all = Vec::new();
    let mut wish = |slot, asked: &str, name: (&str, &str), of| {
        all.push(Wish { slot, asked: asked.to_owned(), name: (name.0.to_owned(), name.1.to_owned()), of });
    };
    let (latest, recent) = taste.seeds(day);
    for (slot, seed) in [(Slot::Latest, latest), (Slot::Recent, recent)] {
        if let Some(seed) = seed {
            wish(slot, &seed.id, ("Because", &format!("you watched {}", seed.name)), Of::Like(Box::new(seed.clone())));
        }
    }
    let liked = taste.favourites(genres);
    let next = liked.get(1..).unwrap_or_default();
    let other = pick(&next[..next.len().min(3)], day);
    for (slot, folder) in [(Slot::Favourite, liked.first()), (Slot::Other, other)] {
        if let Some(folder) = folder {
            wish(slot, folder.id, (folder.title, "for you"), Of::Genre(folder));
        }
    }
    wish(Slot::Best, date, ("Highest", "rated"), Of::Best);
    if with_key {
        wish(Slot::Trending, date, ("Trending", "this week"), Of::Trending);
        wish(Slot::Popular, date, ("Popular", "right now"), Of::Popular);
        if let Some((code, name)) = countries::here() {
            wish(Slot::Country, &format!("{code}{date}"), ("Popular", &format!("in {name}")), Of::Country(code));
        }
    }
    all
}

fn day_number(date: &str) -> i64 {
    chrono::NaiveDate::parse_from_str(date, "%Y-%m-%d")
        .map_or(0, |day| day.signed_duration_since(Default::default()).num_days())
}

/// Makes the rows that are missing, old or about something else by now.
async fn make(
    asker: Asker,
    taste: Taste,
    mut genres: HashMap<String, Vec<String>>,
    old: Vec<Row>,
) -> (Vec<Row>, HashMap<String, Vec<String>>) {
    let unknown: Vec<&Title> =
        taste.watched.iter().take(FOR_GENRES).filter(|title| !genres.contains_key(&title.id)).collect();
    let learnt = join_all(unknown.iter().map(|title| asker.genres_of(title))).await;
    genres.extend(unknown.iter().zip(learnt).filter_map(|(title, names)| Some((title.id.clone(), names?))));
    let date = today();
    let day = day_number(&date);
    let wishes = wishes(&taste, &genres, !asker.key.is_empty(), &date, day);
    let rows = join_all(wishes.iter().map(async |wish| {
        let before = old.iter().find(|row| row.slot == wish.slot && row.asked == wish.asked);
        if let Some(row) = before.filter(|row| now().saturating_sub(row.at) < FRESH) {
            return Some(row.clone());
        }
        let titles = asker.row(wish, &genres, day).await;
        if titles.is_empty() {
            // Without a connection, what was there last time is better than nothing.
            return old.iter().find(|row| row.slot == wish.slot && row.name == wish.name).cloned();
        }
        let (slot, asked, name) = (wish.slot, wish.asked.clone(), wish.name.clone());
        Some(Row { slot, asked, at: now(), name, titles })
    }))
    .await;
    (rows.into_iter().flatten().collect(), genres)
}

/// The rows as Home shows them. Nothing that was started is suggested and nothing twice, and a row with too little left
/// stays away. The watchlist goes first, wherever it is.
fn weeded(rows: &[Row], taste: &Taste) -> Vec<Shown> {
    let mut taken = Titles::default();
    taste.started.iter().for_each(|title| taken.add(title));
    let planned: Vec<Title> = taste.saved.iter().filter(|title| !taken.has(title)).take(MOST).cloned().collect();
    planned.iter().for_each(|title| taken.add(title));
    let mut shown = Vec::new();
    for slot in SLOTS {
        if slot == Slot::Watchlist {
            if !planned.is_empty() {
                let name = ("From".to_owned(), "your watchlist".to_owned());
                shown.push(Shown { key: slot.key(), name, titles: planned.clone() });
            }
            continue;
        }
        let Some(row) = rows.iter().find(|row| row.slot == slot) else { continue };
        let fresh = row.titles.iter().filter(|title| title.poster.is_some() && !taken.has(title));
        let titles: Vec<Title> = fresh.take(MOST).cloned().collect();
        if titles.len() >= FEWEST {
            titles.iter().for_each(|title| taken.add(title));
            shown.push(Shown { key: slot.key(), name: row.name.clone(), titles });
        }
    }
    shown
}

impl App {
    fn profile_number(&self) -> i64 {
        self.account.profile().map_or(0, |profile| profile.profile_index)
    }

    /// Home's own rows, in their order.
    pub fn personal_rows(&self) -> Vec<Shown> {
        if !self.store.data.settings.personal_rows {
            return Vec::new();
        }
        let mine = self.personal.profile == self.profile_number();
        weeded(if mine { &self.personal.rows } else { &[] }, &Taste::of(&self.store.data))
    }

    /// Makes the rows again when what was watched, the add-ons or the day changed, or after some hours.
    pub fn fill_personal(&mut self) {
        let data = &self.store.data;
        let key = data.settings.tmdb_key.clone();
        if !data.settings.personal_rows || (self.sources.is_empty() && key.is_empty()) {
            return;
        }
        let taste = Taste::of(data);
        let profile = self.profile_number();
        let ids = |titles: &[Title], most| {
            titles.iter().take(most).map(|title| title.id.as_str()).collect::<Vec<_>>().join(" ")
        };
        let addons: Vec<&str> = self.sources.iter().map(|source| source.manifest.transport_url.as_str()).collect();
        let (watched, saved) = (ids(&taste.watched, FOR_GENRES), ids(&taste.saved, FOR_GENRES));
        let asked = format!("{profile} {} {} {watched} {saved} {}", today(), key.is_empty(), addons.join(" "));
        if self.personal.asked.0 == asked && now().saturating_sub(self.personal.asked.1) < FRESH {
            return;
        }
        if self.personal.profile != profile {
            self.personal = Personal { profile, turn: self.personal.turn, ..Personal::default() };
        }
        self.personal.asked = (asked, now());
        self.personal.turn += 1;
        let turn = self.personal.turn;
        let (rows, genres) = (self.personal.rows.clone(), self.personal.genres.clone());
        let asker = Asker {
            client: self.client.clone(),
            sources: Arc::new(self.sources.clone()),
            key,
            gate: Semaphore::new(REQUESTS),
        };
        self.spawn(async move {
            tokio::time::sleep(SETTLE).await;
            let (rows, genres) = make(asker, taste, genres, rows).await;
            post(move |app| app.personal_arrived(turn, rows, genres));
        });
    }

    fn personal_arrived(&mut self, turn: u64, rows: Vec<Row>, genres: HashMap<String, Vec<String>>) {
        if self.personal.turn != turn {
            return;
        }
        let changed = self.personal.rows != rows;
        (self.personal.rows, self.personal.genres) = (rows, genres);
        if let Ok(bytes) = serde_json::to_vec(&self.personal) {
            let file = self.data_folder.join("personal.json");
            self.runtime.spawn_blocking(move || {
                let next = file.with_extension("json.new");
                let _ = crate::store::write_private(&next, &bytes).and_then(|()| std::fs::rename(&next, &file));
            });
        }
        if changed && self.screen == Screen::Home {
            self.show_home();
            self.show_focus();
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn title(number: u32, name: &str, genres: &[&str]) -> Title {
        Title {
            id: format!("tt{number:07}"),
            kind: "movie".into(),
            name: name.into(),
            year: "2020".into(),
            poster: Some("https://a.example/p.jpg".into()),
            genres: genres.iter().map(|&genre| genre.to_owned()).collect(),
            ..Title::default()
        }
    }

    #[test]
    fn the_newest_genres_count_most() {
        let taste = Taste {
            watched: vec![title(1, "A", &["Science Fiction"]), title(2, "B", &["Drama", "Crime"])],
            ..Taste::default()
        };
        let liked: Vec<_> = taste.favourites(&HashMap::new()).iter().map(|folder| folder.title).collect();
        assert_eq!(liked, ["Sci-Fi", "Drama", "Crime"]);
    }

    #[test]
    fn nothing_started_or_shown_before_is_suggested() {
        let row = |slot, numbers: std::ops::Range<u32>| Row {
            slot,
            asked: String::new(),
            at: 0,
            name: Default::default(),
            titles: numbers.map(|number| title(number, &format!("Film {number}"), &[])).collect(),
        };
        let started = Title { id: "tmdb:9".into(), year: "2021".into(), ..title(0, "Film 2", &[]) };
        let taste = Taste { started: vec![started], saved: vec![title(3, "Film 3", &[])], ..Taste::default() };
        let shown = weeded(&[row(Slot::Best, 1..8), row(Slot::Latest, 1..7), row(Slot::Popular, 1..9)], &taste);
        let names: Vec<_> = shown.iter().map(|row| (row.key, row.titles.len())).collect();
        // What is left of the others is too little for a row.
        assert_eq!(names, [("own:latest", 4), ("own:watchlist", 1)]);
    }

    #[test]
    fn like_means_the_same_genres_from_about_the_same_time() {
        let other = Title { year: "1980".into(), ..title(3, "Old", &["Drama", "Crime"]) };
        let found = most_like(
            vec![other, title(1, "Near", &["Crime", "Drama"]), title(2, "Far", &["Drama"])],
            &["Drama".into(), "Crime".into()],
            Some(2021),
        );
        assert_eq!(found.iter().map(|title| title.name.as_str()).collect::<Vec<_>>(), ["Near", "Old"]);
    }
}
