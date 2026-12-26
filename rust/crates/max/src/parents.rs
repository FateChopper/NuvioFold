//! What parents may mind in a title, as IMDb's viewers voted.

use anyhow::Result;
use reqwest::Client;
use serde_json::Value;

use crate::sources::fetch;

const API: &str = match option_env!("NUVIO_MAX_PARENTS") {
    Some(address) => address,
    None => "https://api.tiffara.com",
};
const LIMIT: usize = 1024 * 1024;

/// Our names of the subjects.
const SUBJECTS: &[(&str, &str)] = &[
    ("SEXUAL_CONTENT", "nudity"),
    ("VIOLENCE", "violence"),
    ("PROFANITY", "language"),
    ("ALCOHOL_DRUGS", "drugs"),
    ("FRIGHTENING_INTENSE_SCENES", "frightening scenes"),
];
const LEVELS: &[&str] = &["Severe", "Moderate", "Mild"];

/// The strongest of it in a few words, by the title's IMDb id. Empty when there is nothing to mind.
pub async fn ask(client: &Client, imdb: &str) -> Result<String> {
    Ok(read(&serde_json::from_slice(&fetch(client, &format!("{API}/titles/{imdb}/parentsGuide"), LIMIT).await?)?))
}

fn read(page: &Value) -> String {
    let mut found: Vec<(usize, &str)> = Vec::new();
    for subject in page["parentsGuide"].as_array().into_iter().flatten() {
        let Some((_, name)) = SUBJECTS.iter().find(|(id, _)| subject["category"].as_str() == Some(id)) else {
            continue;
        };
        let votes = subject["severityBreakdowns"].as_array().into_iter().flatten().map(|level| {
            let name = level["severityLevel"].as_str().unwrap_or_default();
            let at = LEVELS.iter().position(|level| level.eq_ignore_ascii_case(name));
            (level["voteCount"].as_i64().unwrap_or(0), at)
        });
        if let Some((1.., Some(level))) = votes.max_by_key(|(votes, _)| *votes) {
            found.push((level, name));
        }
    }
    found.sort_by_key(|(level, _)| *level);
    let mut words = String::new();
    for (level, name) in found.into_iter().take(2) {
        if words.is_empty() {
            words = format!("{} {name}", LEVELS[level]);
        } else {
            words = format!("{words}, {} {name}", LEVELS[level].to_lowercase());
        }
    }
    words
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn the_strongest_comes_first() {
        let subject = |id: &str, votes: [i64; 4]| {
            let levels = ["none", "mild", "moderate", "severe"];
            let levels =
                levels.iter().zip(votes).map(|(level, votes)| json!({"severityLevel": level, "voteCount": votes}));
            json!({"category": id, "severityBreakdowns": levels.collect::<Vec<_>>()})
        };
        let page = json!({"parentsGuide": [
            subject("SEXUAL_CONTENT", [90, 3, 0, 0]),
            subject("PROFANITY", [1, 40, 9, 2]),
            subject("VIOLENCE", [1, 4, 9, 20]),
            subject("ALCOHOL_DRUGS", [0, 0, 0, 0]),
            subject("SOMETHING_NEW", [0, 0, 0, 5]),
        ]});
        assert_eq!(read(&page), "Severe violence, mild language");
        assert_eq!(read(&json!({"parentsGuide": []})), "");
        assert_eq!(read(&json!({"error": "gone"})), "");
    }
}
