//! The Movie Database, for people who enter their own key: photos of the cast, similar titles and collections.

use anyhow::{Result, bail};
use reqwest::Client;
use serde_json::Value;

use crate::sources::fetch;
use crate::titles::{Details, Person, Title, day, nice_day, text, youtube_id};

const API: &str = match option_env!("NUVIO_MAX_TMDB") {
    Some(address) => address,
    None => "https://api.themoviedb.org/3",
};
const PICTURES: &str = "https://image.tmdb.org/t/p";
const LIMIT: usize = 6 * 1024 * 1024;

/// A list on TMDB that is read page by page.
#[derive(Debug, Clone, PartialEq)]
pub struct List {
    /// `movie` or `tv`.
    pub media: &'static str,
    pub path: String,
    pub filters: Vec<(&'static str, String)>,
}

async fn get(client: &Client, key: &str, path: &str, filters: &[(&'static str, String)]) -> Result<Value> {
    let mut url = reqwest::Url::parse(&format!("{API}{path}"))?;
    url.query_pairs_mut().append_pair("api_key", key).extend_pairs(filters.iter().map(|(name, value)| (*name, value)));
    Ok(serde_json::from_slice(&fetch(client, url.as_str(), LIMIT).await?)?)
}

/// Whether TMDB knows the key.
pub async fn check(client: &Client, key: &str) -> Result<()> {
    if key.is_empty() || !key.bytes().all(|byte| byte.is_ascii_alphanumeric()) {
        bail!("A TMDB key has only letters and numbers. Use the one called API Key, not the longer token");
    }
    match get(client, key, "/configuration", &[]).await {
        Ok(_) => Ok(()),
        Err(error) if error.to_string().contains("401") => bail!("TMDB doesn't know this key"),
        Err(error) => bail!("TMDB couldn't be asked. {error}"),
    }
}

fn picture(path: Option<String>, size: &str) -> Option<String> {
    path.filter(|path| path.starts_with('/')).map(|path| format!("{PICTURES}/{size}{path}"))
}

fn title(entry: &Value, media: &str) -> Option<Title> {
    let date = text(entry, &["release_date", "first_air_date"]).unwrap_or_default();
    let score = entry.get("vote_average").and_then(Value::as_f64).filter(|score| *score > 0.0);
    Some(Title {
        id: format!("tmdb:{}", entry.get("id")?.as_i64()?),
        kind: if media == "tv" { "series" } else { "movie" }.into(),
        name: text(entry, &["title", "name"])?,
        poster: picture(text(entry, &["poster_path"]), "w500"),
        backdrop: picture(text(entry, &["backdrop_path"]), "w1280"),
        overview: text(entry, &["overview"]).unwrap_or_default(),
        year: date.get(..4).unwrap_or_default().to_owned(),
        rating: score.map(|score| format!("{score:.1}")).unwrap_or_default(),
        ..Title::default()
    })
}

/// One page, counted from 1. A franchise has everything on its only page.
pub async fn list(client: &Client, key: &str, list: &List, page: usize) -> Result<Vec<Title>> {
    if list.path.starts_with("/collection/") && page > 1 {
        return Ok(Vec::new());
    }
    let mut filters = list.filters.clone();
    filters.push(("page", page.to_string()));
    let answer = get(client, key, &list.path, &filters).await?;
    let entries = answer.get("results").or_else(|| answer.get("parts")).and_then(Value::as_array);
    let mut titles: Vec<Title> = entries.into_iter().flatten().filter_map(|entry| title(entry, list.media)).collect();
    if answer.get("parts").is_some() {
        titles.sort_by(|a, b| a.year.is_empty().cmp(&b.year.is_empty()).then(a.year.cmp(&b.year)));
    }
    Ok(titles)
}

/// TMDB's id for a keyword such as "christmas".
pub async fn keyword(client: &Client, key: &str, word: &str) -> Option<i64> {
    let answer = get(client, key, "/search/keyword", &[("query", word.to_owned())]).await.ok()?;
    let found = answer.get("results")?.as_array()?;
    found.iter().find(|entry| entry.get("name").and_then(Value::as_str) == Some(word))?.get("id")?.as_i64()
}

fn media(kind: &str) -> &'static str {
    if kind == "series" { "tv" } else { "movie" }
}

/// The id add-ons know a title by. TMDB's own stays when it has no other.
pub async fn known_id(client: &Client, key: &str, title: &Title) -> String {
    let Some(id) = title.id.strip_prefix("tmdb:") else { return title.id.clone() };
    let path = format!("/{}/{id}/external_ids", media(&title.kind));
    let answer = get(client, key, &path, &[]).await.unwrap_or_default();
    text(&answer, &["imdb_id"]).filter(|id| id.starts_with("tt")).unwrap_or_else(|| title.id.clone())
}

/// TMDB's own number for a title of IMDb's.
pub async fn find(client: &Client, key: &str, imdb: &str, media: &str) -> Result<Option<String>> {
    let imdb = imdb.split(':').next().unwrap_or_default();
    let found = get(client, key, &format!("/find/{imdb}"), &[("external_source", "imdb_id".into())]).await?;
    let first = found.get(if media == "tv" { "tv_results" } else { "movie_results" }).and_then(|list| list.get(0));
    Ok(first.and_then(|entry| entry.get("id")?.as_i64()).map(|id| id.to_string()))
}

/// What people who liked a title also like.
pub async fn recommendations(client: &Client, key: &str, title: &Title) -> Result<Vec<Title>> {
    let media = media(&title.kind);
    let id = match title.id.strip_prefix("tmdb:") {
        Some(id) => Some(id.to_owned()),
        None => find(client, key, &title.id, media).await?,
    };
    let Some(id) = id else { return Ok(Vec::new()) };
    list(client, key, &List { media, path: format!("/{media}/{id}/recommendations"), filters: Vec::new() }, 1).await
}

/// Adds what TMDB knows to a title page: the cast with photos, similar titles, the trailer and more facts.
pub async fn enrich(client: &Client, key: &str, details: &mut Details, tmdb_id: Option<String>) -> Result<()> {
    let media = media(&details.title.kind);
    let id = match tmdb_id {
        Some(id) => id,
        None if details.title.id.starts_with("tt") => {
            let Some(id) = find(client, key, &details.title.id, media).await? else { return Ok(()) };
            id
        }
        None => return Ok(()),
    };
    let more = [
        ("append_to_response", "credits,videos,recommendations,images".into()),
        ("include_image_language", "en,null".into()),
    ];
    let page = get(client, key, &format!("/{media}/{id}"), &more).await?;
    fill(details, &page, media);
    Ok(())
}

fn fill(details: &mut Details, page: &Value, media: &str) {
    let list = |path: &str| page.pointer(path).and_then(Value::as_array).into_iter().flatten();
    let cast: Vec<Person> = list("/credits/cast")
        .take(24)
        .filter_map(|person| {
            Some(Person {
                name: text(person, &["name"])?,
                role: text(person, &["character"]).unwrap_or_default(),
                photo: picture(text(person, &["profile_path"]), "w185"),
            })
        })
        .collect();
    if !cast.is_empty() {
        details.cast = cast;
    }
    let similar: Vec<Title> = list("/recommendations/results").filter_map(|entry| title(entry, media)).collect();
    if !similar.is_empty() {
        details.similar = similar;
    }
    let trailer = list("/videos/results")
        .filter(|video| video.get("site").and_then(Value::as_str) == Some("YouTube"))
        .filter(|video| video.get("type").and_then(Value::as_str) == Some("Trailer"))
        .find_map(|video| text(video, &["key"]).filter(|id| youtube_id(id)));
    details.trailer = trailer.or(details.trailer.take());
    let title = &mut details.title;
    title.backdrop = title.backdrop.take().or_else(|| picture(text(page, &["backdrop_path"]), "w1280"));
    title.poster = title.poster.take().or_else(|| picture(text(page, &["poster_path"]), "w500"));
    if title.logo.is_none() {
        title.logo = list("/images/logos")
            .filter_map(|logo| text(logo, &["file_path"]))
            .find(|path| path.ends_with(".png"))
            .and_then(|path| picture(Some(path), "w500"));
    }
    if title.overview.is_empty() {
        title.overview = text(page, &["overview"]).unwrap_or_default();
    }
    if title.genres.is_empty() {
        title.genres = list("/genres").filter_map(|genre| text(genre, &["name"])).collect();
    }
    if title.runtime.is_empty()
        && let Some(minutes) = page.get("runtime").and_then(Value::as_i64).filter(|minutes| *minutes > 0)
    {
        title.runtime = format!("{minutes} min");
    }
    let joined = |path: &str, count: usize| {
        list(path).filter_map(|entry| text(entry, &["name"])).take(count).collect::<Vec<_>>().join(", ")
    };
    let made = list("/credits/crew")
        .filter(|person| person.get("job").and_then(Value::as_str) == Some("Director"))
        .filter_map(|person| text(person, &["name"]))
        .take(3)
        .collect::<Vec<_>>()
        .join(", ");
    let made = if made.is_empty() { joined("/created_by", 3) } else { made };
    let date =
        text(page, &["release_date", "first_air_date"]).as_deref().and_then(day).map(nice_day).unwrap_or_default();
    for (name, value) in [
        (if media == "tv" { "Created by" } else { "Directed by" }, made),
        ("Released", date),
        ("Network", joined("/networks", 2)),
        ("Studio", if media == "tv" { String::new() } else { joined("/production_companies", 2) }),
        ("Status", text(page, &["status"]).unwrap_or_default()),
    ] {
        if !value.is_empty() && !details.facts.iter().any(|(known, _)| known == name) {
            details.facts.push((name.to_owned(), value));
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_page_fills_what_the_add_on_left_out() {
        let page = serde_json::json!({
            "id": 7, "overview": "Story", "runtime": 101, "backdrop_path": "/b.jpg", "release_date": "2024-05-03",
            "genres": [{"name": "Drama"}], "production_companies": [{"name": "Studio"}],
            "credits": {"cast": [{"name": "Ada", "character": "Mia", "profile_path": "/a.jpg"}, {"name": "Ren", "profile_path": null}],
                        "crew": [{"name": "Kai", "job": "Director"}, {"name": "Lee", "job": "Editor"}]},
            "videos": {"results": [{"site": "YouTube", "type": "Clip", "key": "aaaaaaaaaaa"}, {"site": "YouTube", "type": "Trailer", "key": "abcdefghijk"}]},
            "recommendations": {"results": [{"id": 8, "title": "Next", "vote_average": 7.25, "release_date": "2020-01-01"}]},
            "images": {"logos": [{"file_path": "/l.svg"}, {"file_path": "/l.png"}]}
        });
        let mut details = Details {
            title: Title { name: "Known".into(), overview: "Mine".into(), ..Title::default() },
            ..Details::default()
        };
        fill(&mut details, &page, "movie");
        assert_eq!(details.cast[0].photo.as_deref(), Some("https://image.tmdb.org/t/p/w185/a.jpg"));
        assert_eq!(details.cast[1].photo, None);
        assert_eq!((details.title.overview.as_str(), details.title.runtime.as_str()), ("Mine", "101 min"));
        assert_eq!(details.title.logo.as_deref(), Some("https://image.tmdb.org/t/p/w500/l.png"));
        assert_eq!(details.trailer.as_deref(), Some("abcdefghijk"));
        assert_eq!((details.similar[0].id.as_str(), details.similar[0].rating.as_str()), ("tmdb:8", "7.2"));
        assert!(details.facts.contains(&("Directed by".into(), "Kai".into())));
        assert!(details.facts.contains(&("Released".into(), "3 May 2024".into())));
    }
}
