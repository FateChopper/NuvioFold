//! Hands a TV what only this computer can fetch: downloads, torrents, sources that ask for headers, and subtitles. It
//! listens where the TV is reached from, and answers only for what was shared, under a name that can't be guessed.

use std::collections::HashMap;
use std::io::SeekFrom;
use std::net::IpAddr;
use std::sync::{Arc, Mutex, PoisonError};
use std::time::Duration;

use anyhow::Result;
use axum::Router;
use axum::body::Body;
use axum::extract::{Request, State};
use axum::http::{HeaderMap, HeaderValue, Method, StatusCode, header};
use axum::response::Response;
use reqwest::{Client, Url};
use tokio::io::{AsyncReadExt, AsyncSeekExt};
use tokio::net::TcpListener;
use tokio::task::JoinHandle;
use tokio_util::io::ReaderStream;

use crate::torrents::byte_range;

pub const HLS: &str = "application/vnd.apple.mpegurl";
/// The list of a live channel grows all the time, so the oldest pieces are forgotten.
const MOST: usize = 20_000;
const LARGEST_LIST: usize = 8 * 1024 * 1024;

#[derive(Clone)]
enum Shared {
    Web { url: String, headers: Vec<(String, String)>, kind: Option<String> },
    File { path: std::path::PathBuf, kind: String },
    Text { text: String, kind: String },
}

#[derive(Default)]
struct Shelf {
    /// The secret in every address.
    key: String,
    base: String,
    items: Mutex<Items>,
}

#[derive(Default)]
struct Items {
    next: usize,
    names: HashMap<String, usize>,
    shared: HashMap<usize, (String, Shared)>,
}

pub struct Relay {
    client: Client,
    shelf: Arc<Shelf>,
    task: JoinHandle<()>,
}

impl Drop for Relay {
    fn drop(&mut self) {
        self.task.abort();
    }
}

impl Relay {
    pub async fn start(address: IpAddr) -> Result<Self> {
        let listener = TcpListener::bind((address, 0)).await?;
        let key = format!("{:032x}", rand::random::<u128>());
        let shelf =
            Arc::new(Shelf { base: format!("http://{}/{key}", listener.local_addr()?), key, items: Mutex::default() });
        // Without an end for the whole answer: a film takes hours.
        let client = Client::builder()
            .user_agent(concat!("NuvioMax/", env!("CARGO_PKG_VERSION")))
            .connect_timeout(Duration::from_secs(10))
            .read_timeout(Duration::from_secs(60))
            .build()?;
        let router = Router::new().fallback(serve).with_state((shelf.clone(), client.clone()));
        let task = tokio::spawn(async move {
            let _ = axum::serve(listener, router).await;
        });
        Ok(Self { client, shelf, task })
    }

    /// Where the TV finds a video.
    pub fn share(&self, url: &str, headers: &[(String, String)], kind: &str) -> String {
        let file = Url::parse(url).ok().filter(|url| url.scheme() == "file").and_then(|url| url.to_file_path().ok());
        let shared = match file {
            Some(path) => Shared::File { path, kind: kind.to_owned() },
            None => Shared::Web { url: url.to_owned(), headers: headers.to_vec(), kind: Some(kind.to_owned()) },
        };
        // The same video can be there twice, under different kinds.
        self.shelf.place(format!("{kind} {url}"), shared)
    }

    pub fn share_text(&self, text: String, kind: &str) -> String {
        self.shelf.place(format!("text:{text}"), Shared::Text { text, kind: kind.to_owned() })
    }

    /// What kind of video this is, as a TV wants to hear it. Many addresses don't say, so its first bytes do.
    pub async fn kind(&self, url: &str, headers: &[(String, String)]) -> &'static str {
        let path = url.split(['?', '#']).next().unwrap_or_default().to_ascii_lowercase();
        let named = path.rsplit_once('.').and_then(|(_, end)| {
            Some(match end {
                "m3u8" => HLS,
                "mpd" => "application/dash+xml",
                "webm" => "video/webm",
                "mkv" => "video/x-matroska",
                "ts" | "m2ts" => "video/mp2t",
                "mp4" | "m4v" | "mov" => "video/mp4",
                _ => return None,
            })
        });
        if let Some(named) = named {
            return named;
        }
        let look = async {
            let mut answer = ask(&self.client, url, headers, Some("bytes=0-1023")).send().await.ok()?;
            let said = answer.headers().get(header::CONTENT_TYPE).and_then(|kind| kind.to_str().ok());
            let said = said.unwrap_or_default().to_ascii_lowercase();
            let first = answer.chunk().await.ok()??;
            kind_of(&said, &first)
        };
        tokio::time::timeout(Duration::from_secs(8), look).await.ok().flatten().unwrap_or("video/mp4")
    }
}

fn kind_of(said: &str, first: &[u8]) -> Option<&'static str> {
    let text = String::from_utf8_lossy(&first[..first.len().min(512)]);
    let text = text.trim_start_matches('\u{feff}').trim_start();
    Some(match first {
        _ if text.starts_with("#EXTM3U") || said.contains("mpegurl") => HLS,
        _ if text.starts_with('<') && text.contains("<MPD") || said.contains("dash+xml") => "application/dash+xml",
        [0x1A, 0x45, 0xDF, 0xA3, ..] if first.windows(4).any(|part| part == b"webm") => "video/webm",
        [0x1A, 0x45, 0xDF, 0xA3, ..] => "video/x-matroska",
        [_, _, _, _, b'f', b't', b'y', b'p', ..] => "video/mp4",
        [0x47, ..] => "video/mp2t",
        _ => return None,
    })
}

/// Whether the TV can open an address by itself.
pub fn opens_itself(url: &str, headers: &[(String, String)]) -> bool {
    let Ok(url) = Url::parse(url) else { return false };
    let host = url.host_str().unwrap_or_default().trim_matches(['[', ']']);
    let here = host.parse::<IpAddr>().map_or(host == "localhost", |host| host.is_loopback() || host.is_unspecified());
    headers.is_empty() && matches!(url.scheme(), "http" | "https") && !host.is_empty() && !here
}

fn ask(client: &Client, url: &str, headers: &[(String, String)], range: Option<&str>) -> reqwest::RequestBuilder {
    // The TV counts the bytes, so they come as they are.
    let mut request = client.get(url).header("Accept-Encoding", "identity");
    for (name, value) in headers {
        if !["range", "host", "accept-encoding"].iter().any(|own| name.eq_ignore_ascii_case(own)) {
            request = request.header(name, value);
        }
    }
    match range {
        Some(range) => request.header("Range", range),
        None => request,
    }
}

impl Shelf {
    fn place(&self, id: String, shared: Shared) -> String {
        let mut items = self.items.lock().unwrap_or_else(PoisonError::into_inner);
        let name = items.names.get(&id).copied().unwrap_or_else(|| {
            items.next += 1;
            let name = items.next;
            if let Some((old, _)) = name.checked_sub(MOST).and_then(|old| items.shared.remove(&old)) {
                items.names.remove(&old);
            }
            items.names.insert(id.clone(), name);
            name
        });
        items.shared.insert(name, (id, shared));
        format!("{}/{name}", self.base)
    }

    fn at(&self, path: &str) -> Option<Shared> {
        let (key, name) = path.strip_prefix('/')?.split_once('/')?;
        let items = self.items.lock().unwrap_or_else(PoisonError::into_inner);
        (key == self.key).then(|| Some(items.shared.get(&name.parse().ok()?)?.1.clone()))?
    }
}

async fn serve(State((shelf, client)): State<(Arc<Shelf>, Client)>, request: Request) -> Response {
    let range = request.headers().get(header::RANGE).and_then(|range| range.to_str().ok()).map(str::to_owned);
    let mut response = match (request.method(), shelf.at(request.uri().path())) {
        (&Method::OPTIONS, _) => empty(StatusCode::NO_CONTENT),
        (_, None) => empty(StatusCode::NOT_FOUND),
        (&Method::GET | &Method::HEAD, Some(shared)) => match shared {
            Shared::Text { text, kind } => said(text, &kind),
            Shared::File { path, kind } => file(&path, &kind, range.as_deref()).await,
            Shared::Web { url, headers, kind } => {
                web(&shelf, &client, &url, &headers, kind.as_deref(), range.as_deref()).await
            }
        },
        _ => empty(StatusCode::METHOD_NOT_ALLOWED),
    };
    // A TV's player is a web page: without these it may not read lists and subtitles.
    let headers = response.headers_mut();
    headers.insert(header::ACCESS_CONTROL_ALLOW_ORIGIN, HeaderValue::from_static("*"));
    headers.insert(header::ACCESS_CONTROL_ALLOW_HEADERS, HeaderValue::from_static("*"));
    headers.insert(
        header::ACCESS_CONTROL_EXPOSE_HEADERS,
        HeaderValue::from_static("Content-Length, Content-Range, Accept-Ranges"),
    );
    response
}

fn empty(status: StatusCode) -> Response {
    let mut response = Response::new(Body::empty());
    *response.status_mut() = status;
    response
}

fn put(headers: &mut HeaderMap, name: header::HeaderName, value: &str) {
    if let Ok(value) = HeaderValue::from_str(value) {
        headers.insert(name, value);
    }
}

fn said(text: String, kind: &str) -> Response {
    let mut response = Response::new(Body::from(text));
    put(response.headers_mut(), header::CONTENT_TYPE, kind);
    response
}

async fn file(path: &std::path::Path, kind: &str, range: Option<&str>) -> Response {
    let Ok(mut file) = tokio::fs::File::open(path).await else { return empty(StatusCode::NOT_FOUND) };
    let Ok(length) = file.metadata().await.map(|facts| facts.len()) else { return empty(StatusCode::NOT_FOUND) };
    let Some((from, to)) = byte_range(range, length) else { return empty(StatusCode::RANGE_NOT_SATISFIABLE) };
    if file.seek(SeekFrom::Start(from)).await.is_err() {
        return empty(StatusCode::SERVICE_UNAVAILABLE);
    }
    let mut response = Response::new(Body::from_stream(ReaderStream::with_capacity(file.take(to - from), 128 * 1024)));
    let headers = response.headers_mut();
    put(headers, header::CONTENT_TYPE, kind);
    put(headers, header::ACCEPT_RANGES, "bytes");
    put(headers, header::CONTENT_LENGTH, &(to - from).to_string());
    if range.is_some() {
        put(headers, header::CONTENT_RANGE, &format!("bytes {from}-{}/{length}", to.saturating_sub(1)));
        *response.status_mut() = StatusCode::PARTIAL_CONTENT;
    }
    response
}

async fn web(
    shelf: &Shelf,
    client: &Client,
    url: &str,
    headers: &[(String, String)],
    kind: Option<&str>,
    range: Option<&str>,
) -> Response {
    let Ok(answer) = ask(client, url, headers, range).send().await else { return empty(StatusCode::BAD_GATEWAY) };
    let from = answer.url().clone();
    let header = |name: header::HeaderName| {
        answer.headers().get(name).and_then(|value| value.to_str().ok()).unwrap_or_default().to_owned()
    };
    let said_kind = header(header::CONTENT_TYPE);
    let list = said_kind.to_ascii_lowercase().contains("mpegurl")
        || from.path().to_ascii_lowercase().ends_with(".m3u8")
        || kind == Some(HLS);
    let status = answer.status();
    if list && status.is_success() {
        let Ok(text) = crate::sources::body(answer, LARGEST_LIST).await else { return empty(StatusCode::BAD_GATEWAY) };
        return said(through(shelf, &String::from_utf8_lossy(&text), &from, headers), HLS);
    }
    let vague = said_kind.is_empty()
        || ["application/octet-stream", "text/plain", "application/force-download"]
            .iter()
            .any(|vague| said_kind.to_ascii_lowercase().starts_with(vague));
    let kept =
        [header::CONTENT_LENGTH, header::CONTENT_RANGE, header::ACCEPT_RANGES].map(|name| (name.clone(), header(name)));
    let shown = kind.filter(|_| status.is_success()).unwrap_or(if vague { "" } else { &said_kind }).to_owned();
    let mut response = Response::new(Body::from_stream(answer.bytes_stream()));
    *response.status_mut() = StatusCode::from_u16(status.as_u16()).unwrap_or(StatusCode::BAD_GATEWAY);
    let headers = response.headers_mut();
    for (name, value) in kept.into_iter().chain([(header::CONTENT_TYPE, shown)]) {
        if !value.is_empty() {
            put(headers, name, &value);
        }
    }
    response
}

/// A list with every address in it going through here, as the TV can't send the headers for them either.
fn through(shelf: &Shelf, list: &str, from: &Url, headers: &[(String, String)]) -> String {
    let share = |address: &str| match from.join(address) {
        // A list from the web has no business with the files here.
        Ok(url) if matches!(url.scheme(), "http" | "https") => {
            shelf.place(url.to_string(), Shared::Web { url: url.to_string(), headers: headers.to_vec(), kind: None })
        }
        _ => address.to_owned(),
    };
    let lines = list.lines().map(|line| {
        if line.trim().is_empty() {
            return String::new();
        }
        if !line.starts_with('#') {
            return share(line.trim());
        }
        match line.split_once("URI=\"").and_then(|(before, rest)| Some((before, rest.split_once('"')?))) {
            Some((before, (address, after))) => format!("{before}URI=\"{}\"{after}", share(address)),
            None => line.to_owned(),
        }
    });
    lines.collect::<Vec<_>>().join("\n") + "\n"
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tells_what_a_tv_can_open() {
        let none: &[(String, String)] = &[];
        assert!(opens_itself("https://example.org/a.mp4", none));
        assert!(opens_itself("http://192.168.1.5/a.mp4", none));
        for url in
            ["http://127.0.0.1:80/a", "http://localhost/a", "http://[::1]/a", "file:///a.mkv", "http://0.0.0.0/a"]
        {
            assert!(!opens_itself(url, none), "{url}");
        }
        assert!(!opens_itself("https://example.org/a.mp4", &[("Referer".into(), "x".into())]));
    }

    #[test]
    fn knows_videos_by_their_first_bytes() {
        assert_eq!(kind_of("", b"\x1A\x45\xDF\xA3....matroska"), Some("video/x-matroska"));
        assert_eq!(kind_of("", b"\x1A\x45\xDF\xA3....webm"), Some("video/webm"));
        assert_eq!(kind_of("", b"\0\0\0\x20ftypisom"), Some("video/mp4"));
        assert_eq!(kind_of("text/plain", b"#EXTM3U\n"), Some(HLS));
        assert_eq!(kind_of("", b"<?xml version=\"1.0\"?><MPD>"), Some("application/dash+xml"));
        assert_eq!(kind_of("text/html", b"<html>"), None);
    }

    #[test]
    fn lists_lead_back_here() {
        let shelf = Shelf { key: "k".into(), base: "http://here/k".into(), items: Mutex::default() };
        let list = "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"key.bin\",IV=0x1\n#EXTINF:4,\n../b/1.ts?t=2\n\nfile:///etc/passwd";
        let from = Url::parse("https://example.org/a/list.m3u8").unwrap();
        let headers = [("Referer".to_owned(), "x".to_owned())];
        let told = through(&shelf, list, &from, &headers);
        assert_eq!(
            told,
            "#EXTM3U\n#EXT-X-KEY:METHOD=AES-128,URI=\"http://here/k/1\",IV=0x1\n#EXTINF:4,\nhttp://here/k/2\n\nfile:///etc/passwd\n"
        );
        let Some(Shared::Web { url, headers: sent, .. }) = shelf.at("/k/2") else { panic!() };
        assert_eq!((url.as_str(), sent.len()), ("https://example.org/b/1.ts?t=2", 1));
        assert!(shelf.at("/other/2").is_none());
        // The same piece keeps its address.
        assert_eq!(through(&shelf, list, &from, &headers), told);
    }
}
