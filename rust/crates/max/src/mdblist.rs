//! MDBList, for people who enter their own key: what critics and viewers of several sites say.

use anyhow::{Result, bail};
use reqwest::Client;
use serde_json::Value;

use crate::sources::fetch;

const API: &str = match option_env!("NUVIO_MAX_MDBLIST") {
    Some(address) => address,
    None => "https://api.mdblist.com",
};
const LIMIT: usize = 1024 * 1024;

/// What one site says about a title.
#[derive(Debug, Clone, PartialEq)]
pub struct Score {
    pub name: &'static str,
    pub value: String,
    /// The site's colour, and whether letters on it are dark.
    pub colour: u32,
    pub dark: bool,
}

/// MDBList's name of the site, ours, the best possible value, and the colours. In the order they are shown.
const SITES: &[(&str, &str, f64, u32, bool)] = &[
    ("imdb", "IMDb", 10.0, 0xf5c518, true),
    ("tomatoes", "Critics", 100.0, 0xfa320a, false),
    ("popcorn", "Audience", 100.0, 0xffb400, true),
    ("metacritic", "Metacritic", 100.0, 0x2f8f3a, false),
    ("letterboxd", "Letterboxd", 5.0, 0x00c04a, true),
    ("tmdb", "TMDB", 100.0, 0x01b4e4, true),
    ("trakt", "Trakt", 100.0, 0xd6202b, false),
    ("myanimelist", "MAL", 10.0, 0x2e51a2, false),
];

impl Score {
    pub fn imdb(value: &str) -> Self {
        let (_, name, _, colour, dark) = SITES[0];
        Self { name, value: value.to_owned(), colour, dark }
    }
}

async fn get(client: &Client, key: &str, path: &str) -> Result<Value> {
    let mut url = reqwest::Url::parse(&format!("{API}{path}"))?;
    url.query_pairs_mut().append_pair("apikey", key);
    Ok(serde_json::from_slice(&fetch(client, url.as_str(), LIMIT).await?)?)
}

/// Whether MDBList knows the key.
pub async fn check(client: &Client, key: &str) -> Result<()> {
    match get(client, key, "/user").await {
        Ok(_) => Ok(()),
        Err(error) if ["401", "403"].iter().any(|code| error.to_string().contains(code)) => {
            bail!("MDBList doesn't know this key")
        }
        Err(error) => bail!("MDBList couldn't be asked. {error}"),
    }
}

/// The scores of a title, by its IMDb id.
pub async fn scores(client: &Client, key: &str, kind: &str, imdb: &str) -> Result<Vec<Score>> {
    let media = if kind == "movie" { "movie" } else { "show" };
    Ok(read(&get(client, key, &format!("/imdb/{media}/{imdb}/")).await?))
}

fn read(page: &Value) -> Vec<Score> {
    let ratings = || page["ratings"].as_array().into_iter().flatten();
    let same = |given: &str, site: &str| match given {
        "audience" | "tomatoesaudience" => site == "popcorn",
        "mal" => site == "myanimelist",
        given => given == site,
    };
    let score = |&(site, name, most, colour, dark): &(&str, &'static str, f64, u32, bool)| {
        let rating = ratings().find(|rating| rating["source"].as_str().is_some_and(|given| same(given, site)))?;
        // Letterboxd's own value comes as stars or as a share, its score always as a share.
        let value = match rating["score"].as_f64() {
            Some(score) if site == "letterboxd" => score / 20.0,
            _ => rating["value"].as_f64()?,
        };
        if value <= 0.0 || value > most {
            return None;
        }
        let value = if most == 100.0 { format!("{value:.0}%") } else { format!("{value:.1}") };
        Some(Score { name, value, colour, dark })
    };
    SITES.iter().filter_map(score).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_the_scores_of_each_site() {
        let page = serde_json::json!({ "ratings": [
            { "source": "trakt", "value": 81, "score": 81 },
            { "source": "imdb", "value": 7.84, "score": 78 },
            { "source": "letterboxd", "value": 78, "score": 78 },
            { "source": "popcorn", "value": null },
            { "source": "metacritic", "value": 0 },
            { "source": "elsewhere", "value": 4 },
        ] });
        let found: Vec<_> = read(&page).into_iter().map(|score| (score.name, score.value)).collect();
        assert_eq!(found, [("IMDb", "7.8".into()), ("Letterboxd", "3.9".into()), ("Trakt", "81%".to_owned())]);
        assert!(read(&Value::Null).is_empty());
    }
}
