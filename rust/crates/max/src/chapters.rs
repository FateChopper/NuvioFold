//! Reads the chapters of a Matroska file from the web, a few parts at a time. Android's player
//! doesn't tell them, and the intro and the credits are found by their names.

use std::time::Duration;

use reqwest::Client;
use reqwest::header::RANGE;

use crate::player::Chapter;

const SEGMENT: u32 = 0x1853_8067;
const SEEK_HEAD: u32 = 0x114D_9B74;
const CHAPTERS: u32 = 0x1043_A770;
/// How much is read at once. Lists of chapters are much smaller.
const PART: u64 = 128 * 1024;

pub async fn read(client: &Client, url: &str, headers: &[(String, String)]) -> Vec<Chapter> {
    let whole = async {
        let start = part(client, url, headers, 0).await?;
        match find(&start)? {
            Place::Here(chapters) => Some(chapters),
            Place::At(at) => {
                let bytes = part(client, url, headers, at).await?;
                let (id, body, _) = element(&bytes)?;
                (id == CHAPTERS).then(|| chapters(body))
            }
        }
    };
    tokio::time::timeout(Duration::from_secs(20), whole).await.ok().flatten().unwrap_or_default()
}

async fn part(client: &Client, url: &str, headers: &[(String, String)], from: u64) -> Option<Vec<u8>> {
    let mut request = client.get(url).header(RANGE, format!("bytes={from}-{}", from + PART - 1));
    for (name, value) in headers {
        request = request.header(name, value);
    }
    let mut answer = request.send().await.ok()?.error_for_status().ok()?;
    if from > 0 && answer.status() != reqwest::StatusCode::PARTIAL_CONTENT {
        return None;
    }
    let mut bytes = Vec::new();
    // Some servers send everything, whatever was asked for.
    while (bytes.len() as u64) < PART
        && let Some(more) = answer.chunk().await.ok()?
    {
        bytes.extend_from_slice(&more);
    }
    Some(bytes)
}

enum Place {
    Here(Vec<Chapter>),
    /// Further on in the file.
    At(u64),
}

/// Looks for the chapters in the start of a file.
fn find(start: &[u8]) -> Option<Place> {
    let (id, _, header) = element(start)?;
    if id != 0x1A45_DFA3 {
        return None;
    }
    let (id, segment, _) = element(start.get(header..)?)?;
    if id != SEGMENT {
        return None;
    }
    let base = segment.as_ptr() as usize - start.as_ptr() as usize;
    let mut found = None;
    for (id, body) in elements(segment) {
        match id {
            CHAPTERS => return Some(Place::Here(chapters(body))),
            SEEK_HEAD => {
                for (_, seek) in elements(body).filter(|(id, _)| *id == 0x4DBB) {
                    let wanted = elements(seek).any(|(id, body)| id == 0x53AB && number(body) == u64::from(CHAPTERS));
                    let at = elements(seek).find(|(id, _)| *id == 0x53AC).map(|(_, body)| number(body));
                    found = found.or(at.filter(|_| wanted));
                }
            }
            _ => {}
        }
    }
    found.map(|at| Place::At(at.saturating_add(base as u64)))
}

fn chapters(body: &[u8]) -> Vec<Chapter> {
    let mut all: Vec<Chapter> = elements(body)
        .filter(|(id, _)| *id == 0x45B9)
        .take(1)
        .flat_map(|(_, edition)| elements(edition))
        .filter(|(id, atom)| *id == 0xB6 && !elements(atom).any(|(id, hidden)| id == 0x98 && number(hidden) == 1))
        .map(|(_, atom)| {
            let start = elements(atom).find(|(id, _)| *id == 0x91).map_or(0, |(_, body)| number(body));
            let name = elements(atom)
                .filter(|(id, _)| *id == 0x80)
                .find_map(|(_, display)| elements(display).find(|(id, _)| *id == 0x85));
            Chapter {
                title: name.map(|(_, body)| String::from_utf8_lossy(body).trim().to_owned()).unwrap_or_default(),
                start: start as f64 / 1e9,
            }
        })
        .collect();
    all.sort_by(|a, b| a.start.total_cmp(&b.start));
    all
}

fn number(bytes: &[u8]) -> u64 {
    bytes.iter().take(8).fold(0, |all, byte| all << 8 | u64::from(*byte))
}

fn elements(mut bytes: &[u8]) -> impl Iterator<Item = (u32, &[u8])> {
    std::iter::from_fn(move || {
        let (id, body, size) = element(bytes)?;
        bytes = bytes.get(size..).unwrap_or_default();
        Some((id, body))
    })
}

/// The first element: its id, what is there of its body, and its whole size.
fn element(bytes: &[u8]) -> Option<(u32, &[u8], usize)> {
    let first = *bytes.first()?;
    let id_length = first.leading_zeros() as usize + 1;
    if id_length > 4 {
        return None;
    }
    let id = number(bytes.get(..id_length)?) as u32;
    let rest = &bytes[id_length..];
    let length = rest.first()?.leading_zeros() as usize + 1;
    if length > 8 {
        return None;
    }
    let most = (1u64 << (7 * length)) - 1;
    let size = number(rest.get(..length)?) & most;
    let body = &rest[length..];
    // All ones means that nobody knew the size yet.
    let size = if size == most { body.len() } else { usize::try_from(size).ok()? };
    Some((id, &body[..size.min(body.len())], (id_length + length).saturating_add(size)))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn wrap(id: &[u8], body: &[u8]) -> Vec<u8> {
        let size = (body.len() as u32 | 0x1000_0000).to_be_bytes();
        [id, &size, body].concat()
    }

    fn list() -> Vec<u8> {
        let atom = |name: &str, start: u64| {
            let display = wrap(&[0x80], &wrap(&[0x85], name.as_bytes()));
            wrap(&[0xB6], &[wrap(&[0x91], &start.to_be_bytes()), display].concat())
        };
        let hidden = wrap(&[0xB6], &wrap(&[0x98], &[1]));
        let atoms = [atom("Intro", 5_000_000_000), hidden, atom("Cold open", 0)].concat();
        wrap(&[0x10, 0x43, 0xA7, 0x70], &wrap(&[0x45, 0xB9], &atoms))
    }

    fn file(inside: &[u8]) -> Vec<u8> {
        [wrap(&[0x1A, 0x45, 0xDF, 0xA3], &[]), wrap(&[0x18, 0x53, 0x80, 0x67], inside)].concat()
    }

    #[test]
    fn reads_chapters_near_the_start() {
        let Some(Place::Here(chapters)) = find(&file(&list())) else { panic!("not found") };
        let names: Vec<_> = chapters.iter().map(|chapter| (chapter.title.as_str(), chapter.start)).collect();
        assert_eq!(names, [("Cold open", 0.0), ("Intro", 5.0)]);
    }

    #[test]
    fn finds_chapters_further_on() {
        let seek = [wrap(&[0x53, 0xAB], &[0x10, 0x43, 0xA7, 0x70]), wrap(&[0x53, 0xAC], &[0x0F, 0xA0])].concat();
        let file = file(&wrap(&[0x11, 0x4D, 0x9B, 0x74], &wrap(&[0x4D, 0xBB], &seek)));
        // The segment's own content starts after two headers of eight bytes.
        assert!(matches!(find(&file), Some(Place::At(4016))));
    }

    #[test]
    fn survives_anything() {
        let good = file(&list());
        for end in 0..good.len() {
            let _ = find(&good[..end]);
        }
        assert!(find(b"<html>not a video</html>").is_none());
        assert!(find(&[0xFF; 64]).is_none());
        assert!(element(&[]).is_none());
    }
}
