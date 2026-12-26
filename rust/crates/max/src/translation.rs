//! Subtitles in a language the video doesn't come with, translated on this device from ones it has.
//!
//! One translation runs at a time, on its own thread. It takes the lines that come next first, so that they are ready
//! before they are spoken. The models are downloaded when a language is first used.

use std::collections::BTreeMap;
use std::io::Read;
use std::path::{Path, PathBuf};
use std::sync::{Arc, Condvar, Mutex, MutexGuard, OnceLock, PoisonError};
use std::time::Duration;

use anyhow::{Context, Result, ensure};
use nuvio_translate::Chain;
use nuvio_translate::captions::{Cue, read, write};
use nuvio_translate::detection::{TELLING, corrected, detect};
use nuvio_translate::languages::{BASE, File, Language, route};
use reqwest::Client;
use sha2::{Digest, Sha256};
use tokio::runtime::Handle;

/// Lines that are translated together.
const TOGETHER: usize = 24;
/// Lines that come as the video plays wait this long, in milliseconds, for the end of their sentence.
const PATIENCE: i64 = 5_000;
/// A pause this long, in milliseconds, ends a sentence too.
const PAUSE: i64 = 1_800;
const LARGEST_SUBTITLE: usize = 8 << 20;

struct Service {
    client: Client,
    runtime: Handle,
    folder: PathBuf,
}

static SERVICE: OnceLock<Service> = OnceLock::new();
static NOW: Mutex<Option<Arc<Work>>> = Mutex::new(None);
/// The models that were used last, because reading them takes a moment.
static CHAIN: Mutex<Option<(Language, Language, Arc<Chain>)>> = Mutex::new(None);

fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().unwrap_or_else(PoisonError::into_inner)
}

/// Call once when the app starts. The models go to `folder`.
pub fn prepare(client: Client, runtime: Handle, folder: PathBuf) {
    let _ = SERVICE.set(Service { client, runtime, folder });
}

pub fn runtime() -> Option<&'static Handle> {
    Some(&SERVICE.get()?.runtime)
}

fn service() -> Result<&'static Service> {
    SERVICE.get().context("The app is still starting")
}

/// Looks a word up for Android's player, which waits for it on a thread of its own.
#[cfg(target_os = "android")]
pub fn look(word: &str, language: &str) -> Result<Vec<crate::dictionary::Line>> {
    let service = service()?;
    service.runtime.block_on(crate::dictionary::look(&service.client, word, language))
}

/// Where the lines come from.
#[derive(Debug, Clone, PartialEq)]
pub enum Source {
    /// An add-on's file.
    File(String),
    /// The video itself. The player hands them over with [`add`], ahead of the picture.
    Video,
}

#[derive(Debug, Clone, PartialEq)]
pub enum State {
    /// The share of the models that arrived, in percent.
    Loading(u64),
    Working,
    Failed(String),
}

#[derive(Debug, Clone)]
struct Line {
    cue: Cue,
    translated: Option<String>,
}

struct Lines {
    all: BTreeMap<i64, Line>,
    /// Where the video is, in the subtitle's own time.
    position: i64,
    state: State,
    /// Rises with every line that is added to the translation.
    version: u64,
    stopped: bool,
}

struct Work {
    to: Language,
    from_video: bool,
    lines: Mutex<Lines>,
    news: Condvar,
}

/// Starts to translate and forgets the translation before. `from` is `None` when the subtitle doesn't say.
pub fn start(to: Language, from: Option<Language>, source: Source) {
    stop();
    let work = Arc::new(Work {
        to,
        from_video: source == Source::Video,
        lines: Mutex::new(Lines {
            all: BTreeMap::new(),
            position: 0,
            state: State::Loading(0),
            version: 0,
            stopped: false,
        }),
        news: Condvar::new(),
    });
    *lock(&NOW) = Some(work.clone());
    let run = move || {
        if let Err(error) = work.run(from, &source) {
            lock(&work.lines).state = State::Failed(error.to_string());
        }
    };
    if std::thread::Builder::new().name("translation".into()).spawn(run).is_err() {
        stop();
    }
}

pub fn stop() {
    if let Some(work) = lock(&NOW).take() {
        lock(&work.lines).stopped = true;
        work.news.notify_all();
    }
}

fn now() -> Option<Arc<Work>> {
    lock(&NOW).clone()
}

pub fn state() -> Option<State> {
    Some(lock(&now()?.lines).state.clone())
}

/// Tells where the video is, in the subtitle's own milliseconds.
pub fn at(position: i64) {
    if let Some(work) = now() {
        let mut lines = lock(&work.lines);
        let jumped = (lines.position - position).abs() > 2_000;
        lines.position = position;
        drop(lines);
        if jumped || work.from_video {
            work.news.notify_all();
        }
    }
}

/// Hands over lines from the video itself.
pub fn add(cues: Vec<Cue>) {
    let Some(work) = now().filter(|work| work.from_video) else { return };
    let mut lines = lock(&work.lines);
    let mut new = false;
    for cue in cues.into_iter().filter(|cue| cue.end > cue.start && !cue.text.trim().is_empty()) {
        if lines.all.get(&cue.start).is_none_or(|line| line.cue.text.len() < cue.text.len()) {
            lines.all.insert(cue.start, Line { cue, translated: None });
            new = true;
        }
    }
    drop(lines);
    if new {
        work.news.notify_all();
    }
}

/// How many times the translation grew.
pub fn version() -> u64 {
    now().map_or(0, |work| lock(&work.lines).version)
}

/// What is translated so far as an SRT file, `later` milliseconds after its own times.
#[cfg_attr(target_os = "android", allow(dead_code))]
pub fn file(later: i64) -> String {
    let Some(work) = now() else { return String::new() };
    let lines = lock(&work.lines);
    let ready = lines.all.values().filter_map(|line| {
        let cue = Cue { start: line.cue.start + later, end: line.cue.end + later, text: String::new() };
        Some((cue, line.translated.clone()?))
    });
    let ready: Vec<(Cue, String)> = ready.collect();
    drop(lines);
    write(ready.iter().map(|(cue, text)| (cue, text.as_str())))
}

/// The translated line to show at a moment of the subtitle.
#[cfg_attr(not(target_os = "android"), allow(dead_code))]
pub fn line(at: i64) -> String {
    /// Longer than any line stays.
    const LONGEST: i64 = 20_000;
    let Some(work) = now() else { return String::new() };
    let lines = lock(&work.lines);
    let shown = lines.all.range(at - LONGEST..=at).filter(|(_, line)| line.cue.end > at);
    let texts: Vec<&str> = shown.filter_map(|(_, line)| line.translated.as_deref()).collect();
    texts.join("\n")
}

impl Work {
    fn run(&self, from: Option<Language>, source: &Source) -> Result<()> {
        let service = service()?;
        if let Source::File(url) = source {
            let cues = service.runtime.block_on(subtitle(url, from.map(|from| from.code)))?;
            lock(&self.lines).all =
                cues.iter().map(|cue| (cue.start, Line { cue: cue.clone(), translated: None })).collect();
        }
        let from = match from {
            // Add-ons name some files wrongly.
            Some(from) if !self.from_video => corrected(from, &self.text()),
            Some(from) => from,
            None => match self.wait_for_language() {
                Some(from) => from?,
                None => return Ok(()),
            },
        };
        if from == self.to {
            // Only shown from here because it was moved. Nothing has to be translated.
            let mut lines = lock(&self.lines);
            lines.all.values_mut().for_each(|line| line.translated = Some(line.cue.text.clone()));
            (lines.state, lines.version) = (State::Working, 1);
            return Ok(());
        }
        let tell = |share| lock(&self.lines).state = State::Loading(share);
        let chain = chain(service, from, self.to, tell, || lock(&self.lines).stopped)?;
        lock(&self.lines).state = State::Working;
        // One is left for the picture and the sound.
        let threads = std::thread::available_parallelism().map_or(1, usize::from).saturating_sub(1).clamp(1, 4);
        loop {
            let mut lines = lock(&self.lines);
            let batch = loop {
                if lines.stopped {
                    return Ok(());
                }
                let batch = next_batch(&lines.all, lines.position, self.from_video);
                if !batch.is_empty() {
                    break batch;
                }
                lines = self.news.wait_timeout(lines, Duration::from_secs(1)).unwrap_or_else(PoisonError::into_inner).0;
            };
            drop(lines);
            let texts = chain.translate(&batch, threads);
            let mut lines = lock(&self.lines);
            for (cue, text) in batch.iter().zip(texts) {
                if let Some(line) = lines.all.get_mut(&cue.start).filter(|line| line.cue == *cue) {
                    line.translated = Some(text);
                }
            }
            lines.version += 1;
        }
    }

    fn text(&self) -> String {
        let lines = lock(&self.lines);
        let texts: Vec<&str> = lines.all.values().map(|line| line.cue.text.as_str()).take(400).collect();
        texts.join("\n")
    }

    /// Reads the first lines to tell their language. `None` when it was stopped before.
    fn wait_for_language(&self) -> Option<Result<Language>> {
        let mut lines = lock(&self.lines);
        loop {
            if lines.stopped {
                return None;
            }
            let texts: Vec<&str> = lines.all.values().map(|line| line.cue.text.as_str()).take(400).collect();
            let text = texts.join("\n");
            if text.len() >= TELLING || !self.from_video {
                let found = detect(&text).context("The language of the subtitles isn't known");
                if found.is_ok() || !self.from_video || text.len() > TELLING * 8 {
                    return Some(found);
                }
            }
            lines = self.news.wait_timeout(lines, Duration::from_secs(1)).unwrap_or_else(PoisonError::into_inner).0;
        }
    }
}

/// The lines to translate next: those ahead first, then what is behind. From the video, a line waits for the rest of
/// its sentence while there is time.
fn next_batch(all: &BTreeMap<i64, Line>, position: i64, from_video: bool) -> Vec<Cue> {
    let open = |line: &&Line| line.translated.is_none();
    let first = all.range(position - 20_000..).map(|(_, line)| line).find(|line| open(line) && line.cue.end > position);
    let first = first.or_else(|| all.values().find(open));
    let Some(first) = first else { return Vec::new() };
    let run = all.range(first.cue.start..).map(|(_, line)| line).take_while(open).take(TOGETHER);
    let mut batch: Vec<Cue> = run.map(|line| line.cue.clone()).collect();
    let next = batch.last().and_then(|last| all.range(last.start + 1..).next()).map(|(start, _)| *start);
    let ends = |at: usize| {
        let after = batch.get(at + 1).map(|cue| cue.start).or(next);
        ends_sentence(&batch[at].text) || after.is_some_and(|after| after - batch[at].end > PAUSE)
    };
    match (0..batch.len()).rev().find(|&at| ends(at)) {
        Some(at) => batch.truncate(at + 1),
        None if from_video && batch.len() < TOGETHER && batch[0].start - position > PATIENCE => batch.clear(),
        None => {}
    }
    batch
}

fn ends_sentence(text: &str) -> bool {
    let text = text.trim_end();
    let text = text.strip_suffix("</i>").unwrap_or(text);
    let closing = |c: char| c.is_whitespace() || "\"'”’»)]♪".contains(c);
    text.trim_end_matches(closing).ends_with(['.', '!', '?', '…', ';', '。', '！', '？', '؟', '।', '։'])
}

/// Downloads and reads an add-on's subtitle file. The language helps with old ones that aren't Unicode.
pub async fn subtitle(url: &str, language: Option<&str>) -> Result<Vec<Cue>> {
    ensure!(url.starts_with("https://") || url.starts_with("http://"), "The subtitle isn't on the web");
    let bytes = crate::sources::fetch(&service()?.client, url, LARGEST_SUBTITLE).await?;
    let cues = read(&text(&unpacked(bytes)?, language));
    ensure!(!cues.is_empty(), "The subtitle file can't be read");
    Ok(cues)
}

fn unpacked(bytes: Vec<u8>) -> Result<Vec<u8>> {
    if !bytes.starts_with(&[0x1F, 0x8B]) {
        return Ok(bytes);
    }
    let mut out = Vec::new();
    flate2::read::GzDecoder::new(bytes.as_slice()).take(LARGEST_SUBTITLE as u64).read_to_end(&mut out)?;
    Ok(out)
}

fn text(bytes: &[u8], language: Option<&str>) -> String {
    if let Some((encoding, _)) = encoding_rs::Encoding::for_bom(bytes) {
        return encoding.decode(bytes).0.into_owned();
    }
    if let Ok(text) = std::str::from_utf8(bytes) {
        return text.to_owned();
    }
    // Guessing goes wrong less often when the language is known.
    let encoding = match language {
        Some("el") => encoding_rs::WINDOWS_1253,
        Some("ru" | "uk" | "be" | "bg" | "sr") => encoding_rs::WINDOWS_1251,
        Some("pl" | "cs" | "sk" | "hu" | "ro" | "hr" | "bs" | "sl" | "sq") => encoding_rs::WINDOWS_1250,
        Some("tr" | "az") => encoding_rs::WINDOWS_1254,
        Some("he") => encoding_rs::WINDOWS_1255,
        Some("ar" | "fa" | "ur") => encoding_rs::WINDOWS_1256,
        Some("et" | "lt" | "lv") => encoding_rs::WINDOWS_1257,
        Some("vi") => encoding_rs::WINDOWS_1258,
        Some("th") => encoding_rs::WINDOWS_874,
        Some("en" | "fr" | "de" | "es" | "it" | "pt" | "nl" | "da" | "sv" | "no" | "fi" | "is") => {
            encoding_rs::WINDOWS_1252
        }
        _ => {
            let mut guess = chardetng::EncodingDetector::new(chardetng::Iso2022JpDetection::Allow);
            guess.feed(bytes, true);
            guess.guess(None, chardetng::Utf8Detection::Allow)
        }
    };
    encoding.decode(bytes).0.into_owned()
}

/// Reads the models for a pair of languages, and downloads what is missing first.
fn chain(
    service: &Service,
    from: Language,
    to: Language,
    tell: impl Fn(u64),
    stopped: impl Fn() -> bool,
) -> Result<Arc<Chain>> {
    if let Some((_, _, chain)) = lock(&CHAIN).as_ref().filter(|(a, b, _)| (*a, *b) == (from, to)) {
        return Ok(chain.clone());
    }
    let route = route(from, to).with_context(|| format!("{} can't be translated to {}", from.name, to.name))?;
    let all: u64 = route.iter().map(|pair| pair.bytes()).sum();
    let mut before = 0;
    for file in route.iter().flat_map(|pair| &pair.files) {
        let place = place(&service.folder, file);
        if !place.is_file() {
            let load = load(&service.client, file, &place, |have| tell((before + have) * 100 / all.max(1)), &stopped);
            service.runtime.block_on(load)?;
        }
        before += file.bytes;
    }
    // Two chains at once would take a lot of a TV's memory.
    *lock(&CHAIN) = None;
    let contents = |file: &File| {
        let place = place(&service.folder, file);
        let read = || {
            let mut contents = Vec::new();
            flate2::read::GzDecoder::new(std::fs::File::open(&place)?).read_to_end(&mut contents)?;
            anyhow::Ok(contents)
        };
        read().inspect_err(|_| {
            // It was whole when it arrived, so it is loaded again next time.
            let _ = std::fs::remove_file(&place);
        })
    };
    let chain = Arc::new(Chain::read(&route, to, contents).context("The translation files can't be read")?);
    *lock(&CHAIN) = Some((from, to, chain.clone()));
    Ok(chain)
}

/// Named by its contents, so that a newer model never meets an older one's files.
fn place(folder: &Path, file: &File) -> PathBuf {
    folder.join(format!("{}.gz", &file.sha256[..32]))
}

async fn load(
    client: &Client,
    file: &File,
    place: &Path,
    tell: impl Fn(u64),
    stopped: &impl Fn() -> bool,
) -> Result<()> {
    const PROBLEM: &str = "The translation files can't be downloaded";
    let url = format!("{BASE}/{}", file.path);
    let mut answer = client.get(url).timeout(Duration::from_secs(1200)).send().await.ok().context(PROBLEM)?;
    ensure!(answer.status().is_success(), PROBLEM);
    let mut contents = Vec::with_capacity(file.bytes as usize);
    while let Some(chunk) = answer.chunk().await.ok().context(PROBLEM)? {
        contents.extend_from_slice(&chunk);
        ensure!(contents.len() as u64 <= file.bytes, PROBLEM);
        ensure!(!stopped(), "Stopped");
        tell(contents.len() as u64);
    }
    let sum: String = Sha256::digest(&contents).iter().map(|byte| format!("{byte:02x}")).collect();
    ensure!(sum == file.sha256, PROBLEM);
    if let Some(folder) = place.parent() {
        std::fs::create_dir_all(folder)?;
    }
    // Under its own name only once it is whole.
    let new = place.with_extension("new");
    std::fs::write(&new, contents).and_then(|()| std::fs::rename(&new, place)).context("There is no room for them")?;
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn lines(all: &[(i64, i64, &str)]) -> BTreeMap<i64, Line> {
        let line = |(start, end, text): &(i64, i64, &str)| {
            (*start, Line { cue: Cue { start: *start, end: *end, text: (*text).into() }, translated: None })
        };
        all.iter().map(line).collect()
    }

    fn starts(batch: &[Cue]) -> Vec<i64> {
        batch.iter().map(|cue| cue.start).collect()
    }

    #[test]
    fn what_comes_next_is_translated_first() {
        let mut all = lines(&[(0, 900, "One."), (1000, 1900, "Two."), (2000, 2900, "Three."), (3000, 3900, "Four")]);
        assert_eq!(starts(&next_batch(&all, 2500, false)), [2000]);
        for at in [2000, 3000] {
            all.get_mut(&at).unwrap().translated = Some(String::new());
        }
        assert_eq!(starts(&next_batch(&all, 2500, false)), [0, 1000]);
    }

    #[test]
    fn a_line_from_the_video_waits_for_its_sentence() {
        let mut all = lines(&[(10_000, 11_000, "We went to"), (11_100, 12_000, "the old")]);
        assert!(next_batch(&all, 0, true).is_empty());
        assert_eq!(starts(&next_batch(&all, 6_000, true)), [10_000, 11_100]);
        all.extend(lines(&[(12_100, 13_000, "house.</i>"), (13_100, 14_000, "And then")]));
        assert_eq!(starts(&next_batch(&all, 0, true)), [10_000, 11_100, 12_100]);
    }

    #[test]
    fn old_files_are_read_with_the_alphabet_of_their_language() {
        let greek = encoding_rs::WINDOWS_1253.encode("Καλημέρα").0;
        assert_eq!(text(&greek, Some("el")), "Καλημέρα");
        assert_eq!(text("Καλημέρα".as_bytes(), Some("tr")), "Καλημέρα");
        assert_eq!(text(b"\xFF\xFEa\0b\0", None), "ab");
    }
}
