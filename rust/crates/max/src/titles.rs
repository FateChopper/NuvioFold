//! Films, series and episodes, as the screens need them.

use nuvio_core::catalog::MetaPreview;
use serde::{Deserialize, Serialize};
use serde_json::Value;

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Title {
    pub id: String,
    pub kind: String,
    pub name: String,
    pub poster: Option<String>,
    pub backdrop: Option<String>,
    pub logo: Option<String>,
    pub overview: String,
    pub year: String,
    pub rating: String,
    pub runtime: String,
    pub genres: Vec<String>,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Episode {
    pub id: String,
    pub season: i64,
    pub number: i64,
    pub name: String,
    pub still: Option<String>,
    pub overview: String,
    /// The day it comes out, as year-month-day. Empty when nobody says.
    pub released: String,
}

#[derive(Debug, Clone, Default, PartialEq)]
pub struct Person {
    pub name: String,
    pub role: String,
    pub photo: Option<String>,
}

#[derive(Debug, Clone, Default, PartialEq)]
pub struct Details {
    pub title: Title,
    pub cast: Vec<Person>,
    pub episodes: Vec<Episode>,
    /// The name and value of each fact at the bottom of the page.
    pub facts: Vec<(String, String)>,
    /// YouTube's id for the trailer.
    pub trailer: Option<String>,
    pub similar: Vec<Title>,
    /// What several sites say about it.
    pub scores: Vec<crate::mdblist::Score>,
}

impl From<MetaPreview> for Title {
    fn from(meta: MetaPreview) -> Self {
        Self {
            id: meta.id,
            kind: meta.r#type,
            name: meta.name,
            poster: web_url(meta.poster),
            backdrop: web_url(meta.banner),
            logo: web_url(meta.logo),
            overview: meta.description.unwrap_or_default(),
            year: meta.release_info.unwrap_or_default(),
            rating: meta.imdb_rating.unwrap_or_default(),
            runtime: meta.runtime.unwrap_or_default(),
            genres: meta.genres,
        }
    }
}

impl Title {
    pub fn is_series(&self) -> bool {
        self.kind == "series"
    }

    /// The short facts under the title.
    pub fn facts(&self) -> Vec<String> {
        let year = self.year.trim_end_matches(['-', '–']).to_owned();
        self.genres
            .first()
            .cloned()
            .into_iter()
            .chain([self.runtime.clone(), year])
            .filter(|fact| !fact.trim().is_empty())
            .collect()
    }
}

impl Details {
    /// Reads an add-on's `meta` response. Fields it leaves out are taken from what is already known.
    pub fn parse(payload: &str, known: &Title) -> Option<Self> {
        let root: Value = serde_json::from_str(payload).ok()?;
        let meta = root.get("meta").filter(|meta| meta.is_object())?;
        crate::plugins::number(&known.id, meta);
        let or = |value: Option<String>, known: &String| value.unwrap_or_else(|| known.clone());
        let genres = texts(meta.get("genres").or_else(|| meta.get("genre")));
        let title = Title {
            id: known.id.clone(),
            kind: known.kind.clone(),
            name: or(text(meta, &["name"]), &known.name),
            poster: web_url(text(meta, &["poster"])).or_else(|| known.poster.clone()),
            backdrop: web_url(text(meta, &["background", "banner"])).or_else(|| known.backdrop.clone()),
            logo: web_url(text(meta, &["logo"])).or_else(|| known.logo.clone()),
            overview: or(text(meta, &["description"]), &known.overview),
            year: or(text(meta, &["releaseInfo", "year"]), &known.year),
            rating: or(text(meta, &["imdbRating"]), &known.rating),
            runtime: or(text(meta, &["runtime"]), &known.runtime),
            genres: if genres.is_empty() { known.genres.clone() } else { genres },
        };
        crate::usenet::remember(&title);
        let mut episodes: Vec<Episode> =
            meta.get("videos").and_then(Value::as_array).into_iter().flatten().filter_map(episode).collect();
        // Specials (season 0) come after the numbered seasons.
        episodes.sort_by_key(|episode| (episode.season == 0, episode.season, episode.number));
        episodes.dedup_by(|a, b| a.id == b.id);
        let cast = people(meta);
        let mut facts = Vec::new();
        for (name, value) in [
            ("Directed by", names(meta, "director", "Directors")),
            ("Written by", names(meta, "writer", "Writers")),
            ("Released", meta.get("released").and_then(Value::as_str).and_then(day).map(nice_day).unwrap_or_default()),
            ("Country", text(meta, &["country"]).unwrap_or_default()),
            ("Status", text(meta, &["status"]).unwrap_or_default()),
            ("Awards", text(meta, &["awards"]).unwrap_or_default()),
        ] {
            if !value.is_empty() && value != "N/A" {
                facts.push((name.to_owned(), value));
            }
        }
        let listed = |list: &str, id: &str| {
            let first = meta.get(list)?.as_array()?.iter().find_map(|entry| text(entry, &[id]));
            first.filter(|id| youtube_id(id))
        };
        let trailer = listed("trailerStreams", "ytId").or_else(|| listed("trailers", "source"));
        Some(Self { title, cast, episodes, facts, trailer, similar: Vec::new(), scores: Vec::new() })
    }

    pub fn seasons(&self) -> Vec<i64> {
        let mut seasons: Vec<i64> = self.episodes.iter().map(|episode| episode.season).collect();
        seasons.dedup();
        seasons
    }

    /// The episode that follows `id`, across seasons. Specials don't follow a season's last episode.
    pub fn after(&self, id: &str) -> Option<&Episode> {
        let index = self.episodes.iter().position(|episode| episode.id == id)?;
        self.episodes.get(index + 1).filter(|next| (next.season == 0) == (self.episodes[index].season == 0))
    }
}

impl Episode {
    /// Whether it is still to come, compared with today as year-month-day.
    pub fn is_coming(&self, today: &str) -> bool {
        self.released.as_str() > today
    }

    pub fn code(&self) -> String {
        format!("S{} E{}", self.season, self.number)
    }
}

fn episode(video: &Value) -> Option<Episode> {
    let number = |names: &[&str]| names.iter().find_map(|name| video.get(name)?.as_i64());
    let number_in_season = number(&["episode", "number"]);
    Some(Episode {
        id: text(video, &["id"])?,
        // Channels and other single-list titles have no seasons.
        season: number(&["season"]).unwrap_or(1),
        number: number_in_season.unwrap_or(0),
        name: text(video, &["title", "name"]).unwrap_or_else(|| "Episode".to_owned()),
        still: web_url(text(video, &["thumbnail"])),
        overview: text(video, &["overview", "description"]).unwrap_or_default(),
        released: text(video, &["released", "firstAired"]).as_deref().and_then(day).unwrap_or_default().to_owned(),
    })
}

/// The cast with photos where the add-on has them, or else their names.
fn people(meta: &Value) -> Vec<Person> {
    let full = meta.pointer("/app_extras/cast").and_then(Value::as_array).into_iter().flatten().filter_map(|person| {
        Some(Person {
            name: text(person, &["name"])?,
            role: text(person, &["character"]).unwrap_or_default(),
            photo: web_url(text(person, &["photo"])),
        })
    });
    let full: Vec<Person> = full.collect();
    if !full.is_empty() {
        return full;
    }
    let mut names = texts(meta.get("cast"));
    if names.is_empty() {
        names = linked(meta, "Cast");
    }
    names.into_iter().map(|name| Person { name, ..Person::default() }).collect()
}

fn linked(meta: &Value, category: &str) -> Vec<String> {
    let links = meta.get("links").and_then(Value::as_array).into_iter().flatten();
    links
        .filter(|link| link.get("category").and_then(Value::as_str) == Some(category))
        .filter_map(|link| text(link, &["name"]))
        .collect()
}

fn names(meta: &Value, field: &str, category: &str) -> String {
    let mut names = match meta.get(field) {
        Some(Value::String(name)) => vec![name.trim().to_owned()],
        value => texts(value),
    };
    if names.is_empty() {
        names = linked(meta, category);
    }
    names.truncate(3);
    names.join(", ")
}

/// The year-month-day at the start of a date.
pub fn day(date: &str) -> Option<&str> {
    let day = date.get(..10)?;
    let shaped =
        day.bytes().enumerate().all(|(at, byte)| if at == 4 || at == 7 { byte == b'-' } else { byte.is_ascii_digit() });
    shaped.then_some(day)
}

/// Such as "3 May 2024".
pub fn nice_day(day: &str) -> String {
    const MONTHS: [&str; 12] = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];
    let parts: Vec<usize> = day.split('-').filter_map(|part| part.parse().ok()).collect();
    match parts[..] {
        [year, month @ 1..=12, day] => format!("{day} {} {year}", MONTHS[month - 1]),
        _ => String::new(),
    }
}

pub fn youtube_id(id: &str) -> bool {
    id.len() == 11 && id.bytes().all(|byte| byte.is_ascii_alphanumeric() || byte == b'-' || byte == b'_')
}

/// Today where the viewer is, as year-month-day.
pub fn today() -> String {
    chrono::Local::now().format("%Y-%m-%d").to_string()
}

pub fn text(object: &Value, names: &[&str]) -> Option<String> {
    names.iter().find_map(|name| match object.get(name)? {
        Value::String(text) if !text.trim().is_empty() => Some(text.trim().to_owned()),
        Value::Number(number) => Some(number.to_string()),
        _ => None,
    })
}

fn texts(value: Option<&Value>) -> Vec<String> {
    value.and_then(Value::as_array).into_iter().flatten().filter_map(Value::as_str).map(str::to_owned).collect()
}

/// Pictures come from add-ons, so only web addresses are followed.
pub fn web_url(url: Option<String>) -> Option<String> {
    url.map(|url| if url.starts_with("//") { format!("https:{url}") } else { url })
        .filter(|url| url.starts_with("https://") || url.starts_with("http://"))
}

#[cfg(test)]
mod tests {
    use super::*;

    const SERIES: &str = r#"{"meta":{"id":"s1","type":"series","name":"Seams","releaseInfo":"2020-","genre":["Drama"],
        "imdbRating":7.5,"cast":["A","B"],"videos":[
        {"id":"s1:0:1","season":0,"episode":1,"title":"Extra"},
        {"id":"s1:1:2","season":1,"number":2,"name":"Two"},
        {"id":"s1:1:1","season":1,"episode":1,"title":"One","thumbnail":"file:///etc/passwd"},
        {"id":"s1:2:1","season":2,"episode":1,"title":"Three"}]}}"#;

    #[test]
    fn reads_a_series_in_order() {
        let known = Title { id: "s1".into(), kind: "series".into(), overview: "Known".into(), ..Title::default() };
        let details = Details::parse(SERIES, &known).unwrap();
        assert_eq!(details.seasons(), [1, 2, 0]);
        assert_eq!(details.episodes[0].name, "One");
        assert_eq!(details.episodes[0].still, None);
        assert_eq!(details.title.overview, "Known");
        assert_eq!(details.title.rating, "7.5");
        assert_eq!(details.title.facts(), ["Drama", "2020"]);
    }

    #[test]
    fn next_episode_crosses_seasons_but_not_into_specials() {
        let details = Details::parse(SERIES, &Title::default()).unwrap();
        assert_eq!(details.after("s1:1:1").unwrap().id, "s1:1:2");
        assert_eq!(details.after("s1:1:2").unwrap().id, "s1:2:1");
        assert_eq!(details.after("s1:2:1"), None);
        assert_eq!(details.after("missing"), None);
    }
}
