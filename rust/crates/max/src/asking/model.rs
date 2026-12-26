//! The model's file, and the questions to it.

use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Mutex, PoisonError};
use std::time::{Duration, Instant};

use anyhow::{Context, Result, bail, ensure};
use nuvio_ask::Model;
use reqwest::{Client, StatusCode, header};
use sha2::{Digest, Sha256};
use tokio::io::{AsyncReadExt, AsyncWriteExt};

/// Gemma 4 E2B by Google, which needs no account to download. The address names one version of it.
const FILE: &str = match option_env!("NUVIO_MAX_GEMMA") {
    Some(address) => address,
    None => {
        "https://huggingface.co/google/gemma-4-E2B-it-qat-q4_0-gguf/resolve/675cff42a74c774d6cb76f76d8eacb49b48c9b93/gemma-4-E2B_q4_0-it.gguf"
    }
};
const SIZE: u64 = 3_349_516_256;
const SUM: &str = "fa401b55b07ee70a54c6dae3903c783a6e65064312529ea57175cb5f8dec6634";
/// What has to stay free on the disk besides.
const SPARE: u64 = 500_000_000;
/// It needs half of this. The rest is for the app and everything else. "8 GB" is a little less than that to programs.
const LEAST_MEMORY: u64 = 7_000_000_000;
/// It leaves the memory again when nobody asked for so long.
const REST: Duration = Duration::from_secs(120);
const LONGEST: Duration = Duration::from_secs(240);

pub const NO_ROOM: &str = "There isn't enough free space on this computer. The AI needs about 4 GB.";
const BROKE_OFF: &str = "The download didn't finish. Check your connection and try again.";

static OPEN: Mutex<Option<Model>> = Mutex::new(None);
/// Goes up with every question, so that an older one stops.
static TURN: AtomicU64 = AtomicU64::new(0);
/// How many answers there were, to see whether nobody asked since.
static ASKED: AtomicU64 = AtomicU64::new(0);

/// Whether this computer can run it at all.
pub fn supported() -> bool {
    nuvio_ask::supported() && memory().is_none_or(|bytes| bytes >= LEAST_MEMORY)
}

#[cfg(target_os = "linux")]
fn memory() -> Option<u64> {
    crate::pictures::memory().map(|kilobytes| kilobytes * 1024)
}

#[cfg(windows)]
fn memory() -> Option<u64> {
    use windows_sys::Win32::System::SystemInformation::{GlobalMemoryStatusEx, MEMORYSTATUSEX};
    let mut status = MEMORYSTATUSEX { dwLength: size_of::<MEMORYSTATUSEX>() as u32, ..Default::default() };
    // SAFETY: the structure says how large it is, as Windows asks for.
    (unsafe { GlobalMemoryStatusEx(&mut status) } != 0).then_some(status.ullTotalPhys)
}

#[cfg(target_os = "macos")]
fn memory() -> Option<u64> {
    let answer = std::process::Command::new("/usr/sbin/sysctl").args(["-n", "hw.memsize"]).output().ok()?;
    String::from_utf8(answer.stdout).ok()?.trim().parse().ok()
}

pub fn place(folder: &Path) -> PathBuf {
    folder.join("ask").join(format!("{}.gguf", &SUM[..16]))
}

pub fn is_here(folder: &Path) -> bool {
    std::fs::metadata(place(folder)).is_ok_and(|facts| facts.len() == SIZE)
}

/// Goes on where an earlier download stopped.
pub async fn load(client: &Client, folder: &Path, tell: impl Fn(u64)) -> Result<()> {
    get(client, FILE, &place(folder), SIZE, SUM, tell).await
}

async fn get(client: &Client, url: &str, file: &Path, size: u64, sum: &str, tell: impl Fn(u64)) -> Result<()> {
    let folder = file.parent().context("The file has a folder")?;
    tokio::fs::create_dir_all(folder).await.context(NO_ROOM)?;
    let part = file.with_extension("part");
    let mut out =
        tokio::fs::OpenOptions::new().create(true).read(true).append(true).open(&part).await.context(NO_ROOM)?;
    let (mut hash, mut have) = (Sha256::new(), 0u64);
    let mut buffer = vec![0; 1 << 20];
    loop {
        let count = out.read(&mut buffer).await?;
        if count == 0 {
            break;
        }
        hash.update(&buffer[..count]);
        have += count as u64;
    }
    if have > size {
        (hash, have) = (Sha256::new(), 0);
        out.set_len(0).await?;
    }
    if fs4::available_space(folder).is_ok_and(|free| free < size - have + SPARE.min(size)) {
        bail!(NO_ROOM);
    }
    if have < size {
        // The client's own limit is for short answers.
        let ask =
            client.get(url).timeout(Duration::from_secs(24 * 3600)).header(header::RANGE, format!("bytes={have}-"));
        let mut answer = ask.send().await.ok().context(BROKE_OFF)?;
        ensure!(answer.status().is_success(), BROKE_OFF);
        if have > 0 && answer.status() != StatusCode::PARTIAL_CONTENT {
            (hash, have) = (Sha256::new(), 0);
            out.set_len(0).await?;
        }
        let mut told = Instant::now() - Duration::from_secs(1);
        while let Some(chunk) = tokio::time::timeout(Duration::from_secs(60), answer.chunk())
            .await
            .ok()
            .and_then(Result::ok)
            .context(BROKE_OFF)?
        {
            have += chunk.len() as u64;
            ensure!(have <= size, BROKE_OFF);
            hash.update(&chunk);
            out.write_all(&chunk).await.context(NO_ROOM)?;
            if told.elapsed() > Duration::from_millis(400) {
                told = Instant::now();
                tell(have * 100 / size);
            }
        }
    }
    out.flush().await.context(NO_ROOM)?;
    out.sync_all().await.context(NO_ROOM)?;
    drop(out);
    ensure!(have == size, BROKE_OFF);
    let found: String = hash.finalize().iter().map(|byte| format!("{byte:02x}")).collect();
    if found != sum {
        // Not the file that was promised, so there is nothing to go on with.
        let _ = tokio::fs::remove_file(&part).await;
        bail!(BROKE_OFF);
    }
    tokio::fs::rename(&part, file).await.context(NO_ROOM)?;
    Ok(())
}

/// Frees the space, also that of a download which stopped halfway.
pub async fn remove(folder: &Path) {
    stop();
    let folder = place(folder);
    let _ = tokio::task::spawn_blocking(move || {
        // Windows removes no file that is in use.
        *OPEN.lock().unwrap_or_else(PoisonError::into_inner) = None;
        if let Some(folder) = folder.parent() {
            let _ = std::fs::remove_dir_all(folder);
        }
    })
    .await;
}

/// Ends the answer that is being written.
pub fn stop() {
    TURN.fetch_add(1, Ordering::Relaxed);
}

/// The number for one search. Everything it asks belongs together.
pub fn turn() -> u64 {
    TURN.fetch_add(1, Ordering::Relaxed) + 1
}

/// Asks, and gives the answer to `tell` as it is written, until that returns false. A line break ends it. The model runs on a thread of its
/// own, one question after the other.
pub async fn ask(
    folder: &Path,
    turn: u64,
    instructions: &'static str,
    question: String,
    mut tell: impl FnMut(&str) -> bool + Send + 'static,
) -> Result<()> {
    let file = place(folder);
    let now = move || TURN.load(Ordering::Relaxed) == turn;
    let answer = tokio::task::spawn_blocking(move || {
        let mut open = OPEN.lock().unwrap_or_else(PoisonError::into_inner);
        if !now() {
            return Ok(());
        }
        let model = match &mut *open {
            Some(model) => model,
            none => none.insert(Model::open(&file)?),
        };
        let began = Instant::now();
        model.answer(instructions, &question, |piece| now() && began.elapsed() < LONGEST && tell(piece))?;
        // The last line of an answer has no end of its own.
        tell("\n");
        Ok(())
    })
    .await;
    let asked = ASKED.fetch_add(1, Ordering::Relaxed) + 1;
    tokio::spawn(async move {
        tokio::time::sleep(REST).await;
        if ASKED.load(Ordering::Relaxed) == asked {
            let _ = tokio::task::spawn_blocking(|| OPEN.lock().unwrap_or_else(PoisonError::into_inner).take()).await;
        }
    });
    answer?
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::{Read, Write};

    /// Answers one request, with everything or with the part that was asked for.
    fn server(contents: &'static [u8], whole: bool) -> (String, std::thread::JoinHandle<String>) {
        let listener = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let address = format!("http://{}/file", listener.local_addr().unwrap());
        let served = std::thread::spawn(move || {
            let mut stream = listener.accept().unwrap().0;
            let mut request = [0; 4096];
            let count = stream.read(&mut request).unwrap();
            let request = String::from_utf8_lossy(&request[..count]).to_lowercase();
            let range = request.lines().find_map(|line| line.strip_prefix("range: ")).unwrap().to_owned();
            let from = range.trim_start_matches("bytes=").trim_end_matches('-').parse::<usize>().unwrap();
            let (status, body) = if whole { ("200 OK", contents) } else { ("206 Partial Content", &contents[from..]) };
            write!(stream, "HTTP/1.1 {status}\r\ncontent-length: {}\r\nconnection: close\r\n\r\n", body.len()).unwrap();
            stream.write_all(body).unwrap();
            range
        });
        (address, served)
    }

    #[tokio::test]
    async fn a_download_goes_on_where_it_stopped() {
        const CONTENTS: &[u8] = b"a very large model";
        let sum: String = Sha256::digest(CONTENTS).iter().map(|byte| format!("{byte:02x}")).collect();
        let folder = tempfile::tempdir().unwrap();
        let file = folder.path().join("ask").join("model.gguf");
        let client = Client::builder().no_proxy().build().unwrap();
        for (before, whole) in [(&CONTENTS[..6], false), (&CONTENTS[..6], true), (b"", true)] {
            std::fs::create_dir_all(file.parent().unwrap()).unwrap();
            std::fs::write(file.with_extension("part"), before).unwrap();
            let (address, served) = server(CONTENTS, whole);
            get(&client, &address, &file, CONTENTS.len() as u64, &sum, |_| {}).await.unwrap();
            assert_eq!(served.join().unwrap(), format!("bytes={}-", before.len()));
            assert_eq!(std::fs::read(&file).unwrap(), CONTENTS);
            assert!(!file.with_extension("part").exists());
        }
        // Something else than the promised file is not kept.
        let (address, _served) = server(b"another large thing", true);
        assert!(get(&client, &address, &folder.path().join("other.gguf"), 19, &sum, |_| {}).await.is_err());
        assert!(!folder.path().join("other.gguf").exists() && !folder.path().join("other.part").exists());
    }
}
