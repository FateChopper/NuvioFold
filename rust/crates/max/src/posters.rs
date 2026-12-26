//! Posters of BTTTR, with ratings, genres and what is new or trending on them. A title without one keeps its own.

use std::collections::HashSet;
use std::path::Path;
use std::sync::atomic::{AtomicBool, AtomicU32, Ordering};
use std::sync::{Mutex, MutexGuard, PoisonError};
use std::time::{Duration, SystemTime};

use anyhow::{Result, bail};
use reqwest::Client;

use crate::titles::Title;

const SERVICE: &str = match option_env!("NUVIO_MAX_POSTERS") {
    Some(address) => address,
    None => "https://btttr.cc",
};

/// Marks the name of such a picture. The title's own poster follows after a space.
const MARK: &str = "rated:";
/// After so many failures in a row the service is left alone until the next start.
const PATIENCE: u32 = 6;
/// Its posters change with the ratings, so they are asked for again after a while.
const FRESH: Duration = Duration::from_secs(7 * 24 * 60 * 60);

static WANTED: AtomicBool = AtomicBool::new(false);
static FAILURES: AtomicU32 = AtomicU32::new(0);
/// Titles that it has no poster of.
static UNKNOWN: Mutex<Option<HashSet<String>>> = Mutex::new(None);

fn unknown() -> MutexGuard<'static, Option<HashSet<String>>> {
    UNKNOWN.lock().unwrap_or_else(PoisonError::into_inner)
}

pub fn want(on: bool) {
    WANTED.store(on, Ordering::Relaxed);
    FAILURES.store(0, Ordering::Relaxed);
}

/// Where its poster of a title would be.
fn place(title: &Title) -> Option<String> {
    let number = |id: &str| !id.is_empty() && id.bytes().all(|byte| byte.is_ascii_digit());
    let kind = match title.kind.as_str() {
        "movie" | "series" => title.kind.as_str(),
        _ => return None,
    };
    if title.id.strip_prefix("tt").is_some_and(number) {
        Some(format!("imdb/poster-default/{}.jpg", title.id))
    } else {
        let id = title.id.strip_prefix("tmdb:").filter(|id| number(id))?;
        Some(format!("tmdb/poster-default/{kind}-{id}.jpg"))
    }
}

/// The name of the picture for a title's card, which `load` understands.
pub fn of(title: &Title) -> Option<String> {
    match place(title).filter(|_| rates(title)) {
        Some(place) => Some(format!("{MARK}{place} {}", title.poster.as_deref().unwrap_or_default())),
        None => title.poster.clone(),
    }
}

/// Whether the poster tells the ratings itself.
pub fn rates(title: &Title) -> bool {
    WANTED.load(Ordering::Relaxed)
        && FAILURES.load(Ordering::Relaxed) < PATIENCE
        && place(title).is_some_and(|place| !unknown().as_ref().is_some_and(|known| known.contains(&place)))
}

/// The bytes of a picture that `of` named, or `None` for any other name.
pub async fn load(client: &Client, folder: &Path, name: &str) -> Option<Result<Vec<u8>>> {
    let (place, own) = name.strip_prefix(MARK)?.split_once(' ')?;
    if FAILURES.load(Ordering::Relaxed) < PATIENCE {
        let week = SystemTime::UNIX_EPOCH.elapsed().unwrap_or_default().as_secs() / FRESH.as_secs();
        // What follows the # stays here, and only makes it another file on the disk.
        let rated = format!("{SERVICE}/poster/{place}#{week}");
        match crate::pictures::download(client, folder, &rated).await {
            Ok(bytes) if image::guess_format(&bytes).is_ok() => {
                FAILURES.store(0, Ordering::Relaxed);
                return Some(Ok(bytes));
            }
            Err(error) if !error.to_string().contains("404") => {
                FAILURES.fetch_add(1, Ordering::Relaxed);
            }
            _ => {
                unknown().get_or_insert_default().insert(place.to_owned());
            }
        }
    }
    Some(match own {
        "" => async { bail!("There is no poster") }.await,
        own => crate::pictures::download(client, folder, own).await,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn title(id: &str, kind: &str) -> Title {
        Title { id: id.into(), kind: kind.into(), poster: Some("https://a.example/own.jpg".into()), ..Title::default() }
    }

    #[test]
    fn only_titles_with_a_number_have_a_place() {
        let at = |id, kind| place(&title(id, kind));
        assert_eq!(at("tt0137523", "movie").unwrap(), "imdb/poster-default/tt0137523.jpg");
        assert_eq!(at("tmdb:1396", "series").unwrap(), "tmdb/poster-default/series-1396.jpg");
        for (id, kind) in [("tt/../x", "movie"), ("kitsu:7", "series"), ("tmdb:", "movie"), ("tt1", "channel")] {
            assert_eq!(at(id, kind), None, "{id}");
        }
    }
}
