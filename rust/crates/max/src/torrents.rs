//! Plays torrents while they download, through a small server that only this device can reach.

use std::io::SeekFrom;
use std::net::Ipv4Addr;
use std::path::PathBuf;
use std::sync::Arc;
use std::time::Duration;

use anyhow::{Context, Result, bail};
use axum::Router;
use axum::body::Body;
use axum::extract::{Path, State};
use axum::http::{HeaderMap, Response, StatusCode, header};
use axum::routing::get;
use librqbit::{AddTorrent, AddTorrentOptions, ManagedTorrent, Session, SessionOptions};
use tokio::io::{AsyncReadExt, AsyncSeekExt};
use tokio::net::TcpListener;
use tokio::sync::Mutex;
use tokio_util::io::ReaderStream;

const VIDEO: &[&str] = &["mkv", "mp4", "avi", "mov", "m4v", "webm", "ts", "m2ts", "wmv", "mpg", "mpeg"];

pub struct Torrents {
    folder: PathBuf,
    running: Mutex<Option<Running>>,
}

struct Running {
    session: Arc<Session>,
    address: String,
    playing: Playing,
}

type Playing = Arc<Mutex<Option<(Arc<ManagedTorrent>, usize)>>>;

#[derive(Debug, Clone, Default)]
pub struct Request {
    pub hash: String,
    pub file: Option<usize>,
    /// The file's name, when the add-on tells it.
    pub name: Option<String>,
    pub trackers: Vec<String>,
    /// Season and episode, to find the file when the add-on doesn't name one.
    pub episode: Option<(i64, i64)>,
}

impl Torrents {
    pub fn new(folder: PathBuf) -> Self {
        Self { folder, running: Mutex::new(None) }
    }

    /// Starts downloading and returns the address the player opens.
    pub async fn play(&self, request: Request) -> Result<String> {
        let mut running = self.running.lock().await;
        if running.is_none() {
            *running = Some(start(&self.folder).await?);
        }
        let running = running.as_ref().expect("started above");
        stop_playing(running).await;

        // The list of files comes first, so only the video that plays is downloaded.
        let options = AddTorrentOptions { paused: true, overwrite: true, ..AddTorrentOptions::default() };
        let adding = running.session.add_torrent(AddTorrent::from_url(magnet(&request)), Some(options));
        let torrent = tokio::time::timeout(Duration::from_secs(60), adding)
            .await
            .context("Nobody is sharing this torrent right now")??
            .into_handle()
            .context("The torrent has no files")?;
        let files = torrent.with_metadata(|metadata| {
            let names = metadata.file_infos.iter();
            names.map(|file| (file.relative_filename.to_string_lossy().into_owned(), file.len)).collect::<Vec<_>>()
        })?;
        let Some(file) = choose_file(&files, &request) else {
            running.session.delete(torrent.info_hash().into(), true).await?;
            bail!("This torrent has no video");
        };
        running.session.update_only_files(&torrent, &[file].into()).await?;
        running.session.unpause(&torrent).await?;
        *running.playing.lock().await = Some((torrent, file));
        Ok(format!("{}/{file}", running.address))
    }

    /// Stops the download and removes its files.
    pub async fn stop(&self) {
        if let Some(running) = self.running.lock().await.as_ref() {
            stop_playing(running).await;
        }
    }
}

/// The address that names a torrent and who knows its sharers.
pub fn magnet(request: &Request) -> String {
    let mut magnet = format!("magnet:?xt=urn:btih:{}", request.hash);
    for tracker in &request.trackers {
        magnet.push_str("&tr=");
        magnet.extend(tracker.bytes().map(|byte| {
            if byte.is_ascii_alphanumeric() { char::from(byte).to_string() } else { format!("%{byte:02X}") }
        }));
    }
    magnet
}

async fn stop_playing(running: &Running) {
    if let Some((torrent, _)) = running.playing.lock().await.take() {
        let _ = running.session.delete(torrent.info_hash().into(), true).await;
    }
}

async fn start(folder: &PathBuf) -> Result<Running> {
    // Left over from a run that ended without closing the player.
    let _ = tokio::fs::remove_dir_all(folder).await;
    tokio::fs::create_dir_all(folder).await?;
    let session = Session::new_with_opts(folder.clone(), SessionOptions::default()).await?;
    let playing = Playing::default();
    // Other apps on this device could guess the port, so the address also holds a secret.
    let secret = format!("{:032x}", rand::random::<u128>());
    let listener = TcpListener::bind((Ipv4Addr::LOCALHOST, 0)).await?;
    let address = format!("http://{}/{secret}", listener.local_addr()?);
    let state = Arc::new((secret, playing.clone()));
    let router = Router::new().route("/{secret}/{file}", get(serve)).with_state(state);
    tokio::spawn(async move { axum::serve(listener, router).await });
    Ok(Running { session, address, playing })
}

async fn serve(
    State(state): State<Arc<(String, Playing)>>,
    Path((secret, file)): Path<(String, usize)>,
    headers: HeaderMap,
) -> Response<Body> {
    let refuse = |status| Response::builder().status(status).body(Body::empty()).expect("a fixed response");
    if secret != state.0 {
        return refuse(StatusCode::NOT_FOUND);
    }
    let Some((torrent, _)) = state.1.lock().await.clone().filter(|(_, playing)| *playing == file) else {
        return refuse(StatusCode::NOT_FOUND);
    };
    let Ok(mut stream) = torrent.stream(file).await else { return refuse(StatusCode::SERVICE_UNAVAILABLE) };
    let length = stream.len();
    let range = headers.get(header::RANGE).and_then(|range| range.to_str().ok());
    let Some((from, to)) = byte_range(range, length) else { return refuse(StatusCode::RANGE_NOT_SATISFIABLE) };
    if from > 0 && stream.seek(SeekFrom::Start(from)).await.is_err() {
        return refuse(StatusCode::SERVICE_UNAVAILABLE);
    }
    let mut response = Response::builder()
        .header(header::ACCEPT_RANGES, "bytes")
        .header(header::CONTENT_TYPE, "application/octet-stream")
        .header(header::CONTENT_LENGTH, to - from);
    if range.is_some() {
        response = response
            .status(StatusCode::PARTIAL_CONTENT)
            .header(header::CONTENT_RANGE, format!("bytes {from}-{}/{length}", to.saturating_sub(1)));
    }
    let body = Body::from_stream(ReaderStream::with_capacity(stream.take(to - from), 64 * 1024));
    response.body(body).expect("the headers are valid")
}

/// The first byte and the one after the last, or `None` for a range outside the file.
fn byte_range(header: Option<&str>, length: u64) -> Option<(u64, u64)> {
    let Some((from, to)) = header.and_then(|range| range.strip_prefix("bytes=")?.split_once('-')) else {
        return Some((0, length));
    };
    let (from, to) = match (from.parse::<u64>(), to.parse::<u64>()) {
        (Ok(from), Ok(to)) => (from, to.saturating_add(1).min(length)),
        (Ok(from), Err(_)) => (from, length),
        (Err(_), Ok(last)) => (length.saturating_sub(last), length),
        (Err(_), Err(_)) => return None,
    };
    (from < to).then_some((from, to))
}

fn is_video(name: &str) -> bool {
    name.rsplit_once('.').is_some_and(|(_, extension)| VIDEO.contains(&extension.to_ascii_lowercase().as_str()))
}

fn choose_file(files: &[(String, u64)], request: &Request) -> Option<usize> {
    let given = request.file.filter(|index| files.get(*index).is_some_and(|(name, _)| is_video(name)));
    given.or_else(|| named_file(files, request)).or_else(|| largest(files, |_| true))
}

/// The video that has the name the add-on gave, or else the season and number of the episode.
pub fn named_file(files: &[(String, u64)], request: &Request) -> Option<usize> {
    let base = |name: &str| name.rsplit(['/', '\\']).next().unwrap_or_default().to_lowercase();
    let given = request.name.as_deref().map(base);
    let named = files.iter().position(|(name, _)| is_video(name) && Some(base(name)) == given);
    named.or_else(|| {
        let (season, number) = request.episode?;
        let marks = [format!("s{season:02}e{number:02}"), format!("{season}x{number:02}")];
        largest(files, |name| {
            let name = name.to_ascii_lowercase();
            marks.iter().any(|mark| {
                // "s01e01" must not match "s01e010".
                name.split(mark.as_str()).skip(1).any(|rest| !rest.starts_with(|c: char| c.is_ascii_digit()))
            })
        })
    })
}

/// The largest video among the files whose name fits.
pub fn largest(files: &[(String, u64)], fits: impl Fn(&str) -> bool) -> Option<usize> {
    let videos = files.iter().enumerate().filter(|(_, (name, _))| is_video(name) && fits(name));
    videos.max_by_key(|(_, (_, size))| *size).map(|(index, _)| index)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn finds_the_episode_in_a_season_pack() {
        let files: Vec<(String, u64)> =
            [("readme.txt", 1), ("Show.S01E01.mkv", 50), ("Show.S01E02.mkv", 60), ("Show.S01E02.sample.mkv", 2)]
                .map(|(name, size)| (name.to_owned(), size))
                .into();
        let choose = |file, episode| choose_file(&files, &Request { file, episode, ..Request::default() });
        assert_eq!(choose(None, Some((1, 2))), Some(2));
        assert_eq!(choose(Some(1), Some((1, 2))), Some(1));
        assert_eq!(choose(Some(0), None), Some(2));
        assert_eq!(choose(None, Some((4, 1))), Some(2));
        assert_eq!(choose_file(&files[..1], &Request::default()), None);
    }

    #[test]
    fn reads_ranges() {
        assert_eq!(byte_range(None, 100), Some((0, 100)));
        assert_eq!(byte_range(Some("bytes=10-"), 100), Some((10, 100)));
        assert_eq!(byte_range(Some("bytes=10-19"), 100), Some((10, 20)));
        assert_eq!(byte_range(Some("bytes=-5"), 100), Some((95, 100)));
        assert_eq!(byte_range(Some("bytes=100-"), 100), None);
    }

    /// Shares a file from one session and plays it through another, over this machine only.
    #[tokio::test(flavor = "multi_thread")]
    async fn plays_a_torrent_shared_on_this_machine() {
        // librqbit opens an IPv6 socket even for IPv4 peers, so a kernel without IPv6 can't run this.
        if std::net::UdpSocket::bind((std::net::Ipv6Addr::UNSPECIFIED, 0)).is_err() {
            eprintln!("Skipped: this system has no IPv6");
            return;
        }
        let root = std::env::temp_dir().join(format!("nuvio-max-torrent-{}", std::process::id()));
        let shared = root.join("shared");
        std::fs::create_dir_all(&shared).unwrap();
        let film: Vec<u8> = (0..3_000_000u32).map(|n| (n.wrapping_mul(2_654_435_761) >> 24) as u8).collect();
        std::fs::write(shared.join("film.mkv"), &film).unwrap();

        let quiet = |port: Option<std::net::SocketAddr>| SessionOptions {
            dht: None,
            disable_local_service_discovery: true,
            listen: port.map(|address| librqbit::ListenerOptions { listen_addr: address, ..Default::default() }),
            ..SessionOptions::default()
        };
        let port = std::net::TcpListener::bind("127.0.0.1:0").unwrap().local_addr().unwrap();
        let made = librqbit::create_torrent(
            &shared,
            librqbit::CreateTorrentOptions::default(),
            &librqbit::spawn_utils::BlockingSpawner::new(1),
        )
        .await
        .unwrap();
        let bytes = made.as_bytes().unwrap();
        let seeder = Session::new_with_opts(shared.clone(), quiet(Some(port))).await.unwrap();
        let options = || AddTorrentOptions { overwrite: true, ..Default::default() };
        let seeding = seeder
            .add_torrent(
                AddTorrent::from_bytes(bytes.clone()),
                Some(AddTorrentOptions { output_folder: Some(shared.to_string_lossy().into()), ..options() }),
            )
            .await
            .unwrap()
            .into_handle()
            .unwrap();
        seeding.wait_until_completed().await.unwrap();

        let running = start(&root.join("playing")).await.unwrap();
        let torrent = running
            .session
            .add_torrent(
                AddTorrent::from_bytes(bytes),
                Some(AddTorrentOptions { initial_peers: Some(vec![port]), ..options() }),
            )
            .await
            .unwrap()
            .into_handle()
            .unwrap();
        *running.playing.lock().await = Some((torrent, 0));
        let get = |range: &'static str| {
            reqwest::Client::builder()
                .no_proxy()
                .build()
                .unwrap()
                .get(format!("{}/0", running.address))
                .header("Range", range)
        };
        // The end first, as a player does when it reads an index there.
        let answer =
            tokio::time::timeout(Duration::from_secs(40), get("bytes=2999000-").send()).await.unwrap().unwrap();
        assert_eq!(answer.status(), 206);
        assert_eq!(answer.bytes().await.unwrap(), &film[2_999_000..]);
        assert_eq!(get("bytes=0-1023").send().await.unwrap().bytes().await.unwrap(), &film[..1024]);
        let wrong = running.address.rsplit_once('/').unwrap().0;
        assert_eq!(
            reqwest::Client::builder()
                .no_proxy()
                .build()
                .unwrap()
                .get(format!("{wrong}/guess/0"))
                .send()
                .await
                .unwrap()
                .status(),
            404
        );
        std::fs::remove_dir_all(root).unwrap();
    }
}
