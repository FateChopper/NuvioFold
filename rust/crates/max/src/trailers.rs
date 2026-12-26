//! Finds the video of a trailer on YouTube, for the silent previews. The phone app does the same
//! (`InAppYouTubeExtractor.kt`), so what stops working there stops working here.

use std::time::Duration;

use anyhow::{Context, Result, bail};
use reqwest::Client;
use serde_json::{Value, json};

use crate::sources::body;

const LIMIT: usize = 12 * 1024 * 1024;
const LONGEST: Duration = Duration::from_secs(15);
const BROWSER: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) \
                       Chrome/133.0.0.0 Safari/537.36";
/// No higher than this, in lines: a preview moves behind words.
const HIGHEST: i64 = 1080;

/// One of YouTube's own apps, which are answered with links that play as they are.
struct App {
    id: &'static str,
    version: &'static str,
    agent: &'static str,
    about: fn() -> Value,
}

const APPS: [App; 3] = [
    App {
        id: "101",
        version: "1.02",
        agent: "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) \
                Version/26.0 Safari/605.1.15",
        about: || {
            json!({"clientName": "VISIONOS", "clientVersion": "1.02", "deviceMake": "Apple",
                "deviceModel": "RealityDevice17,1", "osName": "visionOS", "osVersion": "26.5.23O471",
                "hl": "en", "gl": "US"})
        },
    },
    App {
        id: "3",
        version: "20.10.35",
        agent: "com.google.android.youtube/20.10.35 (Linux; U; Android 14; en_US) gzip",
        about: || {
            json!({"clientName": "ANDROID", "clientVersion": "20.10.35", "osName": "Android", "osVersion": "14",
                "platform": "MOBILE", "androidSdkVersion": 34, "hl": "en", "gl": "US"})
        },
    },
    App {
        id: "5",
        version: "20.10.1",
        agent: "com.google.ios.youtube/20.10.1 (iPhone16,2; U; CPU iOS 17_4 like Mac OS X)",
        about: || {
            json!({"clientName": "IOS", "clientVersion": "20.10.1", "deviceModel": "iPhone16,2", "osName": "iPhone",
                "osVersion": "17.4.0.21E219", "platform": "MOBILE", "hl": "en", "gl": "US"})
        },
    },
];

/// A link to the picture of the trailer with this YouTube id.
pub async fn find(client: &Client, id: &str) -> Result<String> {
    if !is_id(id) {
        bail!("That isn't a trailer of YouTube");
    }
    let page = client
        .get(format!("https://www.youtube.com/watch?v={id}&hl=en"))
        .header("user-agent", BROWSER)
        .header("accept-language", "en-US,en;q=0.9")
        .timeout(LONGEST);
    let page = String::from_utf8_lossy(&body(page.send().await?.error_for_status()?, LIMIT).await?).into_owned();
    let key = quoted(&page, "INNERTUBE_API_KEY").filter(|key| is_word(key)).context("YouTube's page has changed")?;
    let visitor = quoted(&page, "VISITOR_DATA").unwrap_or_default();
    let mut second = None;
    for app in &APPS {
        let Ok(answer) = ask(client, app, id, key, visitor).await else { continue };
        if let Some(link) = playlist(&answer) {
            return Ok(link);
        }
        second = second.or_else(|| file(&answer));
    }
    second.context("YouTube has no video for this trailer")
}

async fn ask(client: &Client, app: &App, id: &str, key: &str, visitor: &str) -> Result<Value> {
    let question = json!({
        "videoId": id,
        "contentCheckOk": true,
        "racyCheckOk": true,
        "context": {"client": (app.about)()},
        "playbackContext": {"contentPlaybackContext": {"html5Preference": "HTML5_PREF_WANTS"}},
    });
    let mut request = client
        .post(format!("https://www.youtube.com/youtubei/v1/player?key={key}"))
        .header("content-type", "application/json")
        .header("origin", "https://www.youtube.com")
        .header("x-youtube-client-name", app.id)
        .header("x-youtube-client-version", app.version)
        .header("user-agent", app.agent)
        .timeout(LONGEST)
        .body(question.to_string());
    if !visitor.is_empty() {
        request = request.header("x-goog-visitor-id", visitor);
    }
    Ok(serde_json::from_slice(&body(request.send().await?.error_for_status()?, LIMIT).await?)?)
}

fn is_id(text: &str) -> bool {
    text.len() == 11 && is_word(text)
}

fn is_word(text: &str) -> bool {
    text.bytes().all(|byte| byte.is_ascii_alphanumeric() || matches!(byte, b'-' | b'_'))
}

/// The text that a page's script gives this name.
fn quoted<'a>(page: &'a str, name: &str) -> Option<&'a str> {
    let (_, after) = page.split_once(&format!("\"{name}\":\""))?;
    after.split_once('"').map(|(text, _)| text).filter(|text| !text.is_empty())
}

/// Only addresses of YouTube are opened, whatever the answer says.
fn theirs(link: &str) -> Option<String> {
    let host = link.strip_prefix("https://")?.split(['/', '?', '#']).next()?;
    ["googlevideo.com", "youtube.com"]
        .iter()
        .any(|known| host == *known || host.strip_suffix(known).is_some_and(|before| before.ends_with('.')))
        .then(|| link.to_owned())
}

/// The list of all its sizes, from which the player takes what the connection can carry.
fn playlist(answer: &Value) -> Option<String> {
    theirs(answer.pointer("/streamingData/hlsManifestUrl")?.as_str()?)
}

/// The best single file. One without sound is as good, because a preview has none.
fn file(answer: &Value) -> Option<String> {
    let data = answer.get("streamingData")?;
    ["adaptiveFormats", "formats"]
        .iter()
        .filter_map(|kind| data.get(kind)?.as_array())
        .flatten()
        .filter(|format| format["mimeType"].as_str().is_some_and(|kind| kind.starts_with("video/")))
        .filter_map(|format| Some((format["height"].as_i64()?, format["bitrate"].as_i64().unwrap_or(0), format)))
        .filter(|(height, ..)| *height <= HIGHEST)
        .filter_map(|(height, rate, format)| Some((height, rate, theirs(format["url"].as_str()?)?)))
        .max_by_key(|(height, rate, _)| (*height, *rate))
        .map(|(.., link)| link)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_page_tells_the_key() {
        let page = r#"<script>ytcfg.set({"INNERTUBE_API_KEY":"AIza-x_1","VISITOR_DATA":"Cgt%3D"});</script>"#;
        assert_eq!(quoted(page, "INNERTUBE_API_KEY"), Some("AIza-x_1"));
        assert_eq!(quoted(page, "VISITOR_DATA"), Some("Cgt%3D"));
        assert_eq!(quoted(page, "OTHER"), None);
    }

    #[test]
    fn only_ids_of_youtube_are_asked_for() {
        assert!(is_id("dQw4w9WgXcQ"));
        assert!(!is_id("dQw4w9WgXc"));
        assert!(!is_id("a/../../bcd"));
    }

    #[test]
    fn a_playlist_is_taken_from_youtube_only() {
        let answer = |link: &str| json!({"streamingData": {"hlsManifestUrl": link}});
        let good = "https://manifest.googlevideo.com/api/manifest/hls_variant/x/file/index.m3u8";
        assert_eq!(playlist(&answer(good)).as_deref(), Some(good));
        for bad in ["http://manifest.googlevideo.com/x", "https://evilgooglevideo.com/x", "file:///etc/passwd"] {
            assert_eq!(playlist(&answer(bad)), None, "{bad}");
        }
        assert_eq!(playlist(&json!({"playabilityStatus": {"status": "ERROR"}})), None);
    }

    #[test]
    fn the_best_file_is_no_larger_than_needed() {
        let format = |kind: &str, height: i64, rate: i64| {
            json!({"mimeType": kind, "height": height, "bitrate": rate,
                "url": format!("https://r1.googlevideo.com/{height}/{rate}")})
        };
        let answer = json!({"streamingData": {
            "formats": [format("video/mp4", 360, 900)],
            "adaptiveFormats": [format("video/webm", 2160, 9000), format("video/mp4", 1080, 4000),
                format("video/webm", 1080, 3000), {"mimeType": "audio/mp4", "bitrate": 128_000}],
        }});
        assert_eq!(file(&answer).as_deref(), Some("https://r1.googlevideo.com/1080/4000"));
    }
}
