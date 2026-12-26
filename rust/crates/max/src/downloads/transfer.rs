//! Bringing one video to this device, from wherever its stream is.

use std::path::Path;
use std::time::{Duration, Instant};

use anyhow::{Context, Result, bail};
use reqwest::{Client, StatusCode, header};
use tokio::io::{AsyncSeekExt, AsyncWriteExt};

use super::Download;
use crate::{debrid, pieces, torrents};

pub const LINK_GONE: &str = "The link ran out. Open the title and choose a stream again.";

/// Something another try can't mend.
#[derive(Debug)]
pub struct Final(pub &'static str);

impl std::fmt::Display for Final {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str(self.0)
    }
}

impl std::error::Error for Final {}

/// Its address didn't say that it comes in pieces.
#[derive(Debug)]
pub(super) struct InPieces;

impl std::fmt::Display for InPieces {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        f.write_str("The stream comes in pieces")
    }
}

impl std::error::Error for InPieces {}

/// Gets a video in whichever way it comes, and puts it into its place.
pub(super) async fn get(
    client: &Client,
    torrents: &torrents::Torrents,
    (accounts, allowed): &(Vec<debrid::Account>, bool),
    download: &mut Download,
    tell: &impl Fn(u64, u64),
) -> Result<()> {
    if let Some(folder) = download.pieces() {
        return pieces::fetch(client, &download.url, &download.headers, folder, tell).await;
    }
    let mut part = download.part();
    if let Some(wanted) = &download.torrent {
        let link = if accounts.is_empty() { None } else { Some(debrid::link(client, accounts, wanted).await) };
        match link {
            Some(Ok(link)) => {
                download.url = link;
                fetch(client, download, tell).await?;
            }
            Some(Err(error)) if !allowed => return Err(error),
            None if !allowed => bail!(Final("Torrents are off. You can turn them on in Settings.")),
            _ => part = torrents.keep(wanted, &download.bits(), tell).await?,
        }
    } else {
        fetch(client, download, tell).await?;
    }
    tokio::fs::rename(&part, &download.file).await.context("The finished file can't be put in its place")?;
    let _ = tokio::fs::remove_dir_all(download.bits()).await;
    Ok(())
}

/// Puts what is behind a link into a file.
pub async fn bring(client: &Client, link: &str, file: &Path, tell: &impl Fn(u64, u64)) -> Result<()> {
    let download = Download { url: link.to_owned(), file: file.to_path_buf(), ..Download::default() };
    fetch(client, &download, tell).await?;
    tokio::fs::rename(download.part(), file).await.context("The finished file can't be put in its place")
}

/// Downloads what is missing of a file and tells how far it is.
async fn fetch(client: &Client, download: &Download, tell: &impl Fn(u64, u64)) -> Result<()> {
    let part = download.part();
    if let Some(folder) = part.parent() {
        tokio::fs::create_dir_all(folder).await.map_err(|_| Final("The folder for downloads can't be written to"))?;
    }
    let mut file = tokio::fs::OpenOptions::new()
        .create(true)
        .truncate(false)
        .write(true)
        .open(&part)
        .await
        .map_err(|_| Final("The folder for downloads can't be written to"))?;
    let mut have = file.metadata().await?.len();
    let mut request = client.get(&download.url).header(header::ACCEPT_ENCODING, "identity");
    for (name, value) in &download.headers {
        request = request.header(name, value);
    }
    if have > 0 {
        request = request.header(header::RANGE, format!("bytes={have}-"));
    }
    let mut answer = request.send().await.map_err(|_| anyhow::anyhow!("The server can't be reached"))?;
    match answer.status() {
        StatusCode::PARTIAL_CONTENT => {}
        // It is complete already.
        StatusCode::RANGE_NOT_SATISFIABLE if have > 0 && have == download.size => return Ok(()),
        StatusCode::RANGE_NOT_SATISFIABLE => {
            file.set_len(0).await?;
            bail!("The server has another file now");
        }
        StatusCode::OK => {
            // This server always starts from the beginning.
            file.set_len(0).await?;
            have = 0;
        }
        StatusCode::UNAUTHORIZED | StatusCode::FORBIDDEN | StatusCode::NOT_FOUND | StatusCode::GONE => {
            bail!(Final(LINK_GONE))
        }
        status => bail!("The server answered {}", status.as_u16()),
    }
    let kind = answer.headers().get(header::CONTENT_TYPE).and_then(|kind| kind.to_str().ok()).unwrap_or_default();
    let kind = kind.to_lowercase();
    if kind.contains("mpegurl") {
        bail!(InPieces);
    }
    if kind.contains("dash+xml") || kind.starts_with("text/") || kind.contains("json") {
        bail!(Final("This stream can't be downloaded. Choose another one."));
    }
    let size = answer.content_length().map_or(0, |left| left + have);
    if let Some(folder) = part.parent()
        && size > 0
        && free_space(folder).is_some_and(|free| free < (size - have).saturating_add(200 << 20))
    {
        bail!(Final("There isn't enough free space"));
    }
    file.seek(std::io::SeekFrom::Start(have)).await?;
    tell(have, size);
    let mut file = tokio::io::BufWriter::with_capacity(1 << 20, file);
    let mut told = Instant::now();
    loop {
        let chunk = tokio::time::timeout(Duration::from_secs(45), answer.chunk())
            .await
            .context("The server stopped sending")?
            .map_err(|_| anyhow::anyhow!("The connection broke off"))?;
        let Some(chunk) = chunk else { break };
        file.write_all(&chunk).await.map_err(|_| Final("There isn't enough free space"))?;
        have += chunk.len() as u64;
        if told.elapsed() > Duration::from_millis(700) {
            told = Instant::now();
            tell(have, size);
        }
    }
    file.flush().await.map_err(|_| Final("There isn't enough free space"))?;
    file.get_ref().sync_all().await?;
    tell(have, size);
    if size > 0 && have < size {
        bail!("The connection broke off");
    }
    Ok(())
}

/// Bytes that are free where a folder is.
fn free_space(folder: &Path) -> Option<u64> {
    fs4::available_space(folder).ok()
}

#[cfg(test)]
mod tests {
    use super::*;
    use axum::body::Body;
    use axum::http::HeaderMap;
    use std::sync::Arc;
    use std::sync::atomic::{AtomicU64, Ordering};

    #[tokio::test]
    async fn goes_on_where_it_stopped() {
        let video: Vec<u8> = (0..300_000u32).map(|n| (n % 251) as u8).collect();
        let sent = Arc::new(AtomicU64::new(0));
        let (all, counted) = (video.clone(), sent.clone());
        let answer = move |headers: HeaderMap| {
            let from = headers
                .get("range")
                .and_then(|range| range.to_str().ok()?.strip_prefix("bytes=")?.strip_suffix('-')?.parse().ok());
            let from: usize = from.unwrap_or(0);
            counted.fetch_add((all.len() - from) as u64, Ordering::Relaxed);
            let status = if from > 0 { 206 } else { 200 };
            let body = Body::from(all[from..].to_vec());
            async move {
                axum::http::Response::builder().status(status).header("content-type", "video/mp4").body(body).unwrap()
            }
        };
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let address = listener.local_addr().unwrap();
        tokio::spawn(async move { axum::serve(listener, axum::Router::new().fallback(answer)).await });
        let folder = tempfile::tempdir().unwrap();
        let download = Download {
            url: format!("http://{address}/film"),
            file: folder.path().join("a").join("film.mkv"),
            ..Download::default()
        };
        std::fs::create_dir(folder.path().join("a")).unwrap();
        std::fs::write(download.part(), &video[..200_000]).unwrap();
        let client = Client::builder().no_proxy().build().unwrap();
        fetch(&client, &download, &|_, _| {}).await.unwrap();
        assert_eq!(std::fs::read(download.part()).unwrap(), video);
        assert_eq!(sent.load(Ordering::Relaxed), 100_000);
    }
}
