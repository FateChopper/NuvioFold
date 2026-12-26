//! Where the intro, the recap and the credits are, from viewers who marked them: IntroDB for films
//! and series, AniSkip for anime. For videos whose own chapters don't say.

use std::time::Duration;

use reqwest::Client;
use serde_json::Value;

use crate::sources;

const INTRODB: &str = match option_env!("NUVIO_MAX_INTRODB") {
    Some(url) => url,
    None => "https://api.introdb.app",
};
const ANISKIP: &str = "https://api.aniskip.com/v2";

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Kind {
    Intro,
    Recap,
    Credits,
}

#[derive(Debug, Clone, PartialEq)]
pub struct Span {
    pub kind: Kind,
    pub start: f64,
    pub end: f64,
}

/// The button that offers to skip what is playing, and where it goes to.
#[derive(Debug, Clone, PartialEq)]
pub struct Skip {
    pub label: &'static str,
    pub to: f64,
}

/// Who to ask about a video, from its id.
#[derive(Debug, PartialEq)]
enum Asked {
    Film(String),
    Episode(String, i64, i64),
    Anime(String, i64),
}

fn asked(title: &str, video: &str, place: Option<(i64, i64)>) -> Option<Asked> {
    let digits = |text: &str| !text.is_empty() && text.bytes().all(|byte| byte.is_ascii_digit());
    for id in [video, title] {
        if let Some(anime) = id.strip_prefix("mal:") {
            let mut parts = anime.split(':');
            let number = parts.next().filter(|id| digits(id))?;
            let episode = parts.next_back().and_then(|part| part.parse().ok()).or(place.map(|(_, number)| number));
            return Some(Asked::Anime(number.to_owned(), episode.unwrap_or(1)));
        }
        let first = id.split(':').next().unwrap_or_default();
        if first.strip_prefix("tt").is_some_and(digits) {
            return Some(match place {
                Some((season, number)) => Asked::Episode(first.to_owned(), season, number),
                None => Asked::Film(first.to_owned()),
            });
        }
    }
    None
}

/// Asks for the marks of a video. Nothing is sent but the public number of the title and the episode.
pub async fn find(client: &Client, title: &str, video: &str, place: Option<(i64, i64)>) -> Vec<Span> {
    let Some(asked) = asked(title, video, place) else { return Vec::new() };
    let url = match &asked {
        Asked::Film(id) => format!("{INTRODB}/segments?imdb_id={id}&is_movie=true"),
        Asked::Episode(id, season, number) => {
            format!("{INTRODB}/segments?imdb_id={id}&season={season}&episode={number}")
        }
        Asked::Anime(id, episode) => format!(
            "{ANISKIP}/skip-times/{id}/{episode}?types=op&types=ed&types=recap&types=mixed-op&types=mixed-ed&episodeLength=0"
        ),
    };
    let answer = tokio::time::timeout(Duration::from_secs(12), sources::fetch(client, &url, 256 * 1024)).await;
    let Ok(Ok(bytes)) = answer else { return Vec::new() };
    let Ok(answer) = serde_json::from_slice::<Value>(&bytes) else { return Vec::new() };
    if matches!(asked, Asked::Anime(..)) { from_aniskip(&answer) } else { from_introdb(&answer) }
}

fn span(kind: Kind, start: f64, end: f64) -> Option<Span> {
    (start.is_finite() && end.is_finite() && start >= 0.0 && end - start > 3.0).then_some(Span { kind, start, end })
}

fn from_introdb(answer: &Value) -> Vec<Span> {
    let time = |part: &Value, name: &str| {
        let seconds = part.get(format!("{name}_sec")).and_then(Value::as_f64);
        seconds.or_else(|| Some(part.get(format!("{name}_ms"))?.as_f64()? / 1000.0))
    };
    let read = |name: &str| {
        let part = answer.get(name)?;
        Some((time(part, "start")?, time(part, "end")?))
    };
    let spans = [("intro", Kind::Intro), ("recap", Kind::Recap), ("outro", Kind::Credits)];
    // Skipping the credits stops before a scene that follows them.
    let scene = read("post_credits").map(|(start, _)| start);
    spans
        .into_iter()
        .filter_map(|(name, kind)| {
            let (start, end) = read(name)?;
            let end = scene.filter(|scene| kind == Kind::Credits && *scene > start).map_or(end, |scene| end.min(scene));
            span(kind, start, end)
        })
        .collect()
}

fn from_aniskip(answer: &Value) -> Vec<Span> {
    let mut found: Vec<Span> = Vec::new();
    for result in answer.get("results").and_then(Value::as_array).into_iter().flatten() {
        let kind = match result.get("skipType").and_then(Value::as_str).unwrap_or_default() {
            "op" | "mixed-op" => Kind::Intro,
            "ed" | "mixed-ed" => Kind::Credits,
            "recap" => Kind::Recap,
            _ => continue,
        };
        let time = |name: &str| result.pointer(&format!("/interval/{name}")).and_then(Value::as_f64);
        let (Some(start), Some(end)) = (time("startTime"), time("endTime")) else { continue };
        if !found.iter().any(|span| span.kind == kind) {
            found.extend(span(kind, start, end));
        }
    }
    found
}

/// What can be skipped at this moment. The last seconds aren't worth a button.
pub fn skip_at(spans: &[Span], position: f64) -> Option<Skip> {
    let span = spans
        .iter()
        .find(|span| span.kind != Kind::Credits && span.start <= position + 0.2 && span.end - position > 3.0)?;
    Some(Skip { label: if span.kind == Kind::Recap { "Skip recap" } else { "Skip intro" }, to: span.end })
}

/// Whether the credits are running.
pub fn in_credits(spans: &[Span], position: f64) -> bool {
    spans.iter().any(|span| span.kind == Kind::Credits && span.start <= position && position < span.end)
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    #[test]
    fn asks_only_about_known_ids() {
        assert_eq!(asked("tt123", "tt123:2:5", Some((2, 5))), Some(Asked::Episode("tt123".into(), 2, 5)));
        assert_eq!(asked("tt9", "tt9", None), Some(Asked::Film("tt9".into())));
        assert_eq!(asked("mal:77", "mal:77:4", Some((1, 4))), Some(Asked::Anime("77".into(), 4)));
        assert_eq!(asked("mal:77&x=1", "mal:77&x=1", None), None);
        assert_eq!(asked("ttx", "dev:tabletop:1:1", Some((1, 1))), None);
    }

    #[test]
    fn reads_the_marks() {
        let answer = json!({ "intro": { "start_sec": 61.5, "end_sec": 95.0 }, "recap": null,
            "outro": { "start_ms": 2_400_000, "end_ms": 2_500_000 }, "post_credits": { "start_sec": 2470, "end_sec": 2500 } });
        let spans = from_introdb(&answer);
        assert_eq!(spans.len(), 2);
        assert_eq!(skip_at(&spans, 60.0), None);
        assert_eq!(skip_at(&spans, 70.0), Some(Skip { label: "Skip intro", to: 95.0 }));
        assert_eq!(skip_at(&spans, 93.0), None);
        assert!(in_credits(&spans, 2450.0) && !in_credits(&spans, 2480.0));

        let anime = json!({ "found": true, "results": [
            { "interval": { "startTime": 0.0, "endTime": 90.0 }, "skipType": "op" },
            { "interval": { "startTime": 5.0, "endTime": 6.0 }, "skipType": "recap" }] });
        assert_eq!(from_aniskip(&anime), [Span { kind: Kind::Intro, start: 0.0, end: 90.0 }]);
    }
}
