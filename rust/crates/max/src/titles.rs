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

#[derive(Debug, Clone, Default, PartialEq)]
pub struct Episode {
    pub id: String,
    pub season: i64,
    pub number: i64,
    pub name: String,
    pub still: Option<String>,
    pub overview: String,
}

#[derive(Debug, Clone, Default, PartialEq)]
pub struct Details {
    pub title: Title,
    pub cast: Vec<String>,
    pub episodes: Vec<Episode>,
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
        let mut episodes: Vec<Episode> =
            meta.get("videos").and_then(Value::as_array).into_iter().flatten().filter_map(episode).collect();
        // Specials (season 0) come after the numbered seasons.
        episodes.sort_by_key(|episode| (episode.season == 0, episode.season, episode.number));
        episodes.dedup_by(|a, b| a.id == b.id);
        Some(Self { title, cast: texts(meta.get("cast")), episodes })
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
    })
}

fn text(object: &Value, names: &[&str]) -> Option<String> {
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
fn web_url(url: Option<String>) -> Option<String> {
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
