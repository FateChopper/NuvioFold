//! Keeps a stream that comes in many small files (HLS): the files go into a folder, with a playlist that names them.

use std::collections::HashMap;
use std::path::Path;
use std::sync::atomic::{AtomicU64, AtomicUsize, Ordering};
use std::time::Duration;

use anyhow::{Context, Result, bail};
use futures_util::{StreamExt, TryStreamExt, stream};
use reqwest::{Client, StatusCode, Url};
use tokio::io::AsyncWriteExt;

use crate::downloads::Final;

/// The playlist the player opens. It is written last, so with it the folder is complete.
pub const INDEX: &str = "index.m3u8";
/// How many files arrive side by side.
const AT_ONCE: usize = 4;
const LONGEST: usize = 16 << 20;
const FULL: &str = "There isn't enough free space for this video";
const PROTECTED: &str = "This stream is copy-protected and can't be downloaded. Choose another one.";

/// A file to get, and its name in the folder.
#[derive(Debug, Clone, PartialEq)]
struct Piece {
    url: Url,
    name: String,
}

/// The value of an attribute, such as `URI="…"` in a line that starts with `#EXT`.
fn attribute<'a>(line: &'a str, name: &str) -> Option<&'a str> {
    let mut rest = line.split_once(':')?.1;
    loop {
        let (key, after) = rest.split_once('=')?;
        let (value, after) = if let Some(quoted) = after.strip_prefix('"') {
            let (value, after) = quoted.split_once('"')?;
            (value, after.strip_prefix(',').unwrap_or(after))
        } else {
            after.split_once(',').unwrap_or((after, ""))
        };
        if key.trim() == name {
            return Some(value);
        }
        rest = after;
    }
}

fn with_uri(line: &str, name: &str) -> String {
    match attribute(line, "URI") {
        Some(old) => line.replacen(&format!("URI=\"{old}\""), &format!("URI=\"{name}\""), 1),
        None => line.to_owned(),
    }
}

/// The best picture of a list of them, with the sound and subtitles that go with it.
/// Returns the list for the folder, and the playlists it names.
fn choose(text: &str, base: &Url) -> Result<(String, Vec<Piece>)> {
    let lines: Vec<&str> = text.lines().map(str::trim).filter(|line| !line.is_empty()).collect();
    let number =
        |line: &str, name: &str| attribute(line, name).and_then(|value| value.parse::<u64>().ok()).unwrap_or(0);
    let best = lines
        .iter()
        .enumerate()
        .filter(|(at, line)| {
            line.starts_with("#EXT-X-STREAM-INF:") && lines.get(at + 1).is_some_and(|next| !next.starts_with('#'))
        })
        // A list can also offer the sound alone.
        .max_by_key(|(_, line)| (attribute(line, "RESOLUTION").is_some(), number(line, "BANDWIDTH")))
        .map(|(at, line)| (*line, lines[at + 1]))
        .context(Final("This stream can't be downloaded. Choose another one."))?;
    let mut pieces = vec![Piece { url: base.join(best.1)?, name: "video.m3u8".into() }];
    let mut list = vec!["#EXTM3U".to_owned(), "#EXT-X-VERSION:6".to_owned()];
    for line in lines.iter().filter(|line| line.starts_with("#EXT-X-MEDIA:")) {
        let kind = attribute(line, "TYPE").unwrap_or_default();
        let ours = matches!(kind, "AUDIO" | "SUBTITLES") && attribute(best.0, kind) == attribute(line, "GROUP-ID");
        if !ours {
            continue;
        }
        let name = format!("{}{}.m3u8", kind.to_lowercase(), pieces.len());
        if let Some(uri) = attribute(line, "URI") {
            pieces.push(Piece { url: base.join(uri)?, name: name.clone() });
        }
        list.push(with_uri(line, &name));
    }
    // Captions inside the picture have no list of their own here.
    let captions = attribute(best.0, "CLOSED-CAPTIONS").filter(|captions| *captions != "NONE");
    let picture = match captions {
        Some(captions) => best.0.replace(&format!("CLOSED-CAPTIONS=\"{captions}\""), "CLOSED-CAPTIONS=NONE"),
        None => best.0.to_owned(),
    };
    list.extend([picture, "video.m3u8".to_owned()]);
    Ok((list.join("\n") + "\n", pieces))
}

/// The playlist of one picture or sound for the folder, and the files it names.
fn gather(text: &str, base: &Url, prefix: &str) -> Result<(String, Vec<Piece>)> {
    if !text.contains("#EXT-X-ENDLIST") {
        bail!(Final("This is still being broadcast, so it can't be downloaded."));
    }
    let whole = text.contains("#EXT-X-MAP:");
    let mut pieces: Vec<Piece> = Vec::new();
    let mut names: HashMap<Url, String> = HashMap::new();
    // Several parts can lie in one file, which is needed only once.
    let mut keep = |uri: &str, other: &str| -> Result<String> {
        let url = base.join(uri)?;
        if !matches!(url.scheme(), "http" | "https") {
            bail!(Final(PROTECTED));
        }
        if let Some(name) = names.get(&url) {
            return Ok(name.clone());
        }
        let end = url.path().rsplit_once('.').map(|(_, end)| end.to_lowercase()).unwrap_or_default();
        let known = ["ts", "m4s", "mp4", "m4a", "m4v", "aac", "mp3", "ac3", "ec3", "vtt", "webvtt"];
        let end = known.into_iter().find(|known| *known == end).unwrap_or(other);
        let name = format!("{prefix}-{:05}.{end}", names.len());
        names.insert(url.clone(), name.clone());
        pieces.push(Piece { url, name: name.clone() });
        Ok(name)
    };
    let mut list = Vec::new();
    for line in text.lines().map(str::trim).filter(|line| !line.is_empty()) {
        list.push(if line.starts_with("#EXT-X-KEY:") || line.starts_with("#EXT-X-SESSION-KEY:") {
            let open = attribute(line, "KEYFORMAT").is_none_or(|format| format == "identity");
            match attribute(line, "METHOD") {
                Some("NONE") => line.to_owned(),
                // The player opens only files whose names end like a video's, also for keys.
                Some("AES-128") if open => with_uri(line, &keep(attribute(line, "URI").unwrap_or_default(), "ts")?),
                _ => bail!(Final(PROTECTED)),
            }
        } else if line.starts_with("#EXT-X-MAP:") {
            with_uri(line, &keep(attribute(line, "URI").unwrap_or_default(), "mp4")?)
        } else if line.starts_with('#') {
            line.to_owned()
        } else {
            keep(line, if whole { "m4s" } else { "ts" })?
        });
    }
    if pieces.is_empty() {
        bail!(Final("This stream can't be downloaded. Choose another one."));
    }
    Ok((list.join("\n") + "\n", pieces))
}

struct Source<'a> {
    client: &'a Client,
    headers: &'a [(String, String)],
}

impl Source<'_> {
    async fn ask(&self, url: Url) -> Result<reqwest::Response> {
        let mut request = self.client.get(url);
        for (name, value) in self.headers {
            request = request.header(name, value);
        }
        // The address can hold a login, so it isn't part of the message.
        let answer = request.send().await.map_err(|_| anyhow::anyhow!("The server can't be reached"))?;
        match answer.status() {
            status if status.is_success() => Ok(answer),
            StatusCode::UNAUTHORIZED | StatusCode::FORBIDDEN | StatusCode::NOT_FOUND | StatusCode::GONE => {
                bail!(Final("The link ran out. Open the title and choose a stream again."))
            }
            status => bail!("The server answered {}", status.as_u16()),
        }
    }

    /// A playlist, and the address its lines start from.
    async fn list(&self, url: Url) -> Result<(String, Url)> {
        let answer = self.ask(url).await?;
        let base = answer.url().clone();
        let bytes = answer.bytes().await.map_err(|_| anyhow::anyhow!("The connection broke off"))?;
        let text = String::from_utf8_lossy(&bytes[..bytes.len().min(LONGEST)]);
        let text = text.trim_start_matches('\u{feff}').trim_start();
        if !text.starts_with("#EXTM3U") {
            bail!(Final("This stream can't be downloaded. Choose another one."));
        }
        Ok((text.to_owned(), base))
    }

    async fn piece(&self, piece: &Piece, folder: &Path) -> Result<u64> {
        let file = folder.join(&piece.name);
        // From an earlier try.
        if let Ok(known) = tokio::fs::metadata(&file).await {
            return Ok(known.len());
        }
        let part = folder.join(format!("{}.part", piece.name));
        let mut attempt = 0;
        loop {
            attempt += 1;
            match self.pour(piece.url.clone(), &part).await {
                Ok(size) => {
                    tokio::fs::rename(&part, &file).await.map_err(|_| Final(FULL))?;
                    return Ok(size);
                }
                Err(error) if attempt == 3 || error.is::<Final>() => return Err(error),
                Err(_) => tokio::time::sleep(Duration::from_secs(attempt * 2)).await,
            }
        }
    }

    async fn pour(&self, url: Url, part: &Path) -> Result<u64> {
        let mut answer = self.ask(url).await?;
        let mut file = tokio::io::BufWriter::new(tokio::fs::File::create(part).await.map_err(|_| Final(FULL))?);
        let mut size = 0;
        loop {
            let chunk = tokio::time::timeout(Duration::from_secs(45), answer.chunk())
                .await
                .context("The server stopped sending")?
                .map_err(|_| anyhow::anyhow!("The connection broke off"))?;
            let Some(chunk) = chunk else { break };
            file.write_all(&chunk).await.map_err(|_| Final(FULL))?;
            size += chunk.len() as u64;
        }
        file.flush().await.map_err(|_| Final(FULL))?;
        Ok(size)
    }
}

/// Gets what is missing in the folder. `tell` hears how much is there, and about how much it will be.
pub async fn fetch(
    client: &Client,
    url: &str,
    headers: &[(String, String)],
    folder: &Path,
    tell: &impl Fn(u64, u64),
) -> Result<()> {
    if folder.join(INDEX).is_file() {
        return Ok(());
    }
    tokio::fs::create_dir_all(folder).await.map_err(|_| Final("The folder for downloads can't be written to"))?;
    let source = Source { client, headers };
    let (text, base) = source.list(Url::parse(url)?).await?;
    let mut lists = Vec::new();
    let mut pieces = Vec::new();
    if text.contains("#EXT-X-STREAM-INF:") {
        let (index, parts) = choose(&text, &base)?;
        for part in parts {
            let (text, base) = source.list(part.url).await?;
            let (list, found) = gather(&text, &base, part.name.trim_end_matches(".m3u8"))?;
            lists.push((part.name, list));
            pieces.extend(found);
        }
        lists.push((INDEX.to_owned(), index));
    } else {
        let (list, found) = gather(&text, &base, "video")?;
        lists.push((INDEX.to_owned(), list));
        pieces = found;
    }
    let (count, done, bytes) = (pieces.len() as u64, AtomicUsize::new(0), AtomicU64::new(0));
    let source = &source;
    stream::iter(pieces)
        .map(async |piece| source.piece(&piece, folder).await)
        .buffer_unordered(AT_ONCE)
        .try_for_each(|size| {
            let there = bytes.fetch_add(size, Ordering::Relaxed) + size;
            let done = done.fetch_add(1, Ordering::Relaxed) as u64 + 1;
            tell(there, there / done * count);
            std::future::ready(Ok(()))
        })
        .await?;
    for (name, text) in lists {
        let written = tokio::fs::write(folder.join(name), text).await;
        written.map_err(|_| Final(FULL))?;
    }
    let all = bytes.into_inner();
    tell(all, all);
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn base() -> Url {
        Url::parse("https://a.test/films/one/list.m3u8?key=1").unwrap()
    }

    #[test]
    fn reads_attributes_with_commas_in_them() {
        let line = r#"#EXT-X-STREAM-INF:BANDWIDTH=900,CODECS="avc1,mp4a",AUDIO="a1""#;
        assert_eq!(attribute(line, "BANDWIDTH"), Some("900"));
        assert_eq!(attribute(line, "CODECS"), Some("avc1,mp4a"));
        assert_eq!(attribute(line, "AUDIO"), Some("a1"));
        assert_eq!(attribute(line, "SUBTITLES"), None);
    }

    #[test]
    fn takes_the_best_picture_with_its_sound() {
        let text = r#"#EXTM3U
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="lo",NAME="English",URI="lo.m3u8"
#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="hi",NAME="English",URI="../hi.m3u8"
#EXT-X-STREAM-INF:BANDWIDTH=100,AUDIO="lo"
small.m3u8
#EXT-X-STREAM-INF:BANDWIDTH=900,AUDIO="hi",CLOSED-CAPTIONS="cc"
/big.m3u8
"#;
        let (list, pieces) = choose(text, &base()).unwrap();
        let urls: Vec<_> = pieces.iter().map(|piece| piece.url.as_str()).collect();
        assert_eq!(urls, ["https://a.test/big.m3u8", "https://a.test/films/hi.m3u8"]);
        assert!(list.contains(r#"NAME="English",URI="audio1.m3u8""#));
        assert!(list.ends_with("AUDIO=\"hi\",CLOSED-CAPTIONS=NONE\nvideo.m3u8\n"));
        assert!(!list.contains("lo"));
    }

    #[test]
    fn names_every_file_once() {
        let text = r#"#EXTM3U
#EXT-X-MEDIA-SEQUENCE:7
#EXT-X-KEY:METHOD=AES-128,URI="k?x=1"
#EXTINF:4,
a.ts?t=1
#EXT-X-BYTERANGE:10@0
https://b.test/all.jpg
#EXT-X-BYTERANGE:10@10
https://b.test/all.jpg
#EXT-X-ENDLIST"#;
        let (list, pieces) = gather(text, &base(), "video").unwrap();
        let names: Vec<_> = pieces.iter().map(|piece| piece.name.as_str()).collect();
        assert_eq!(names, ["video-00000.ts", "video-00001.ts", "video-00002.ts"]);
        assert_eq!(pieces[1].url.as_str(), "https://a.test/films/one/a.ts?t=1");
        assert_eq!(list.matches("video-00002.ts").count(), 2);
        assert!(list.contains("SEQUENCE:7") && list.contains("URI=\"video-00000.ts\""));
    }

    #[test]
    fn leaves_protected_and_live_streams_alone() {
        let list = |line: &str| format!("#EXTM3U\n{line}\n#EXTINF:4,\na.ts\n#EXT-X-ENDLIST");
        let reads = |text: &str| gather(text, &base(), "video").is_ok();
        assert!(reads(&list("#EXT-X-KEY:METHOD=NONE")));
        assert!(!reads(&list(
            r#"#EXT-X-KEY:METHOD=SAMPLE-AES,URI="skd://x",KEYFORMAT="com.apple.streamingkeydelivery""#
        )));
        assert!(!reads(&list(r#"#EXT-X-KEY:METHOD=AES-128,URI="file:///etc/passwd""#)));
        assert!(!reads("#EXTM3U\n#EXTINF:4,\na.ts"));
    }
}
