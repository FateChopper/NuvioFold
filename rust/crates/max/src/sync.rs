//! What the account and this device each have to change to be the same again.
//!
//! Both sides are compared with what they had in common last time. That tells something new on one side
//! from something removed on the other. The first time there is nothing in common, so nothing is removed.

use std::collections::{BTreeMap, BTreeSet};

use nuvio_core::addons::normalize_manifest_url;
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};

use crate::store::{Addon, Data, MAX_HISTORY, Progress, mark, place_in};
use crate::titles::Title;

pub mod keys;
pub mod live;

/// What this device and the account had in common after the last sync.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Common {
    /// Whose account it is.
    pub account: String,
    pub profile: i64,
    /// Kind and id.
    pub library: BTreeSet<String>,
    /// The mark of each video and when it was last watched, in seconds.
    pub progress: BTreeMap<String, u64>,
    pub marks: BTreeSet<String>,
    pub addons: Option<Vec<(String, bool)>>,
    /// A mark of the key for each service. None while keys aren't synced.
    pub keys: Option<BTreeMap<String, String>>,
    /// The same for each Live TV login and playlist link, by a mark of which one it is.
    pub live: Option<BTreeMap<String, String>>,
    pub library_cursor: Option<i64>,
    pub progress_cursor: Option<i64>,
    pub marks_cursor: Option<i64>,
}

#[derive(Debug, Clone, PartialEq)]
pub struct RemoteAddon {
    pub url: String,
    pub name: String,
    pub enabled: bool,
}

/// What the account has. A list is None when it didn't change since the last sync or couldn't be read.
#[derive(Debug, Default)]
pub struct Remote {
    pub library: Option<Vec<Title>>,
    pub progress: Option<Vec<Watched>>,
    /// What the server cut off at the end can't be told from what was removed.
    pub progress_whole: bool,
    pub marks: Option<BTreeMap<String, u64>>,
    /// The titles behind the marks, as far as the account knows them.
    pub names: Vec<Title>,
    pub addons: Option<Vec<RemoteAddon>>,
    pub keys: Option<Vec<keys::RemoteKey>>,
    /// The settings that hold the Live TV logins. Empty when the account has none yet.
    pub live: Option<serde_json::Map<String, Value>>,
    /// Manifests read for add-ons this device didn't have.
    pub manifests: BTreeMap<String, String>,
    pub library_cursor: Option<i64>,
    pub progress_cursor: Option<i64>,
    pub marks_cursor: Option<i64>,
}

/// How far a video is in the account, and its row here once its title was looked up.
#[derive(Debug, Clone, Default)]
pub struct Watched {
    pub id: String,
    pub kind: String,
    pub video: String,
    pub place: Option<(i64, i64)>,
    pub position: f64,
    pub duration: f64,
    pub updated: u64,
    pub row: Option<Progress>,
    /// The episode after it, when it was finished.
    pub next: Option<Progress>,
}

impl Watched {
    pub fn mark(&self) -> String {
        mark(&self.id, self.place)
    }
}

/// What to send to the account.
#[derive(Debug, Default, PartialEq)]
pub struct Send {
    pub library: Vec<Value>,
    pub library_gone: Vec<Value>,
    pub progress: Vec<Value>,
    pub progress_gone: Vec<String>,
    pub marks: Vec<Value>,
    pub marks_gone: Vec<Value>,
    pub addons: Option<Vec<Value>>,
    pub keys: Option<Value>,
    pub live: Option<Value>,
}

pub fn key(title: &Title) -> String {
    format!("{}|{}", title.kind, title.id)
}

/// Such as "tt123_s1e4".
fn progress_key(id: &str, place: Option<(i64, i64)>) -> String {
    place.map_or_else(|| id.to_owned(), |(season, number)| format!("{id}_s{season}e{number}"))
}

/// Takes a mark apart again. Ids can have the separator in them, so it is read from the end.
pub fn unmark(mark: &str) -> (&str, Option<(i64, i64)>) {
    let mut parts = mark.rsplitn(3, '|');
    let (number, season, id) = (parts.next(), parts.next(), parts.next());
    match (id, season.and_then(|text| text.parse().ok()), number.and_then(|text| text.parse().ok())) {
        (Some(id), Some(season), Some(number)) => (id, Some((season, number))),
        _ => (mark, None),
    }
}

/// Seconds, from milliseconds or from digits such as 20260131235959.
pub fn seconds(stamp: i64) -> u64 {
    let stamp = stamp.max(0) as u64;
    if (19_000_000_000_000..=29_991_231_235_959).contains(&stamp) {
        let part = |by: u64, size: u64| (stamp / by % size) as u32;
        let date = chrono::NaiveDate::from_ymd_opt(
            (stamp / 10_000_000_000) as i32,
            part(100_000_000, 100),
            part(1_000_000, 100),
        );
        let time = date.and_then(|date| date.and_hms_opt(part(10_000, 100), part(100, 100), part(1, 100)));
        if let Some(time) = time {
            return time.and_utc().timestamp().max(0) as u64;
        }
    }
    stamp / 1000
}

/// Whether the account forgot nearly everything at once, which is more likely a fault than a wish.
fn suspicious(remote: usize, common: usize) -> bool {
    remote == 0 && common >= 10
}

/// Brings `data` up to date with the account and returns what the account doesn't know yet.
pub fn merge(data: &mut Data, common: &Common, remote: &Remote, now: u64) -> Send {
    let mut send = Send::default();
    merge_library(data, common, remote, now, &mut send);
    merge_progress(data, common, remote, &mut send);
    merge_marks(data, common, remote, &mut send);
    merge_addons(data, common, remote, &mut send);
    if let Some(theirs) = &remote.keys {
        send.keys = keys::merge(&mut data.settings, common, theirs);
    }
    if let Some(theirs) = &remote.live {
        send.live = live::merge(&mut data.playlists, common, theirs);
    }
    send
}

fn merge_library(data: &mut Data, common: &Common, remote: &Remote, now: u64, send: &mut Send) {
    let theirs: BTreeSet<String> = match &remote.library {
        Some(list) if suspicious(list.len(), common.library.len()) => return,
        Some(list) => list.iter().map(key).collect(),
        None => common.library.clone(),
    };
    data.saved.retain(|title| theirs.contains(&key(title)) || !common.library.contains(&key(title)));
    let mine: BTreeSet<String> = data.saved.iter().map(key).collect();
    for (at, title) in data.saved.iter().enumerate().filter(|(_, title)| !theirs.contains(&key(title))) {
        send.library.push(json!({
            "content_id": title.id,
            "content_type": title.kind,
            "name": title.name,
            "poster": title.poster,
            "poster_shape": "POSTER",
            "background": title.backdrop,
            "logo": title.logo,
            "description": title.overview,
            "release_info": title.year,
            "imdb_rating": title.rating.parse::<f32>().ok(),
            "genres": title.genres,
            // Keeps the order they have here.
            "added_at": now * 1000 - at as u64,
        }));
    }
    for gone in theirs.iter().filter(|key| common.library.contains(*key) && !mine.contains(*key)) {
        if let Some((kind, id)) = gone.split_once('|') {
            send.library_gone.push(json!({ "content_id": id, "content_type": kind }));
        }
    }
    let new = remote.library.iter().flatten().filter(|title| {
        let key = key(title);
        !mine.contains(&key) && !common.library.contains(&key)
    });
    data.saved.splice(0..0, new.cloned().collect::<Vec<_>>());
}

/// Whether the account is told of this. An episode that waits its turn was never watched, short clips stand in for
/// missing videos, and a cloud is this user's own.
fn is_told(row: &Progress) -> bool {
    row.updated > 0 && row.duration >= 121.0 && row.position >= 1.0 && row.title.kind != crate::cloud::KIND
}

fn merge_progress(data: &mut Data, common: &Common, remote: &Remote, send: &mut Send) {
    let theirs: BTreeMap<String, u64> = match &remote.progress {
        Some(list) if suspicious(list.len(), common.progress.len()) => return,
        Some(list) => list.iter().map(|entry| (entry.mark(), entry.updated)).collect(),
        None => common.progress.clone(),
    };
    let whole = remote.progress.is_none() || remote.progress_whole;
    // Removed there, and not watched here since.
    data.progress.retain(|row| {
        let removed = whole && !theirs.contains_key(&row.mark());
        let known = common.progress.get(&row.mark());
        !(removed && row.updated > 0 && known.is_some_and(|known| row.updated <= *known))
    });
    // The list here is cut at its end, so what is missing from a full one wasn't removed.
    let full = data.progress.len() >= MAX_HISTORY;
    let mine: BTreeMap<String, u64> = data.progress.iter().map(|row| (row.mark(), row.updated)).collect();
    for (mark, _) in theirs.iter().filter(|(mark, _)| common.progress.contains_key(*mark) && !mine.contains_key(*mark))
    {
        if !full {
            let (id, place) = unmark(mark);
            send.progress_gone.push(progress_key(id, place));
        }
    }
    for entry in remote.progress.iter().flatten() {
        let mark = entry.mark();
        let removed_here =
            common.progress.get(&mark).is_some_and(|known| *known >= entry.updated) && !mine.contains_key(&mark);
        if removed_here || mine.get(&mark).is_some_and(|mine| *mine >= entry.updated) {
            continue;
        }
        let known = data.progress.iter().find(|row| row.mark() == mark).cloned();
        let Some(mut row) = known.or_else(|| entry.row.clone()) else { continue };
        (row.position, row.duration, row.updated) = (entry.position, entry.duration, entry.updated);
        row.watched = row.duration > 0.0 && row.position / row.duration >= 0.9;
        data.progress.retain(|old| old.mark() != mark);
        let title = row.title.id.clone();
        // An episode that only waited its turn goes when a later one was played elsewhere.
        data.progress.retain(|old| old.title.id != title || old.updated > 0);
        let at = data
            .progress
            .iter()
            .position(|old| old.updated > 0 && old.updated < row.updated)
            .unwrap_or(data.progress.len());
        let watched = row.watched;
        data.progress.insert(at, row);
        let latest = data.progress.iter().filter(|old| old.title.id == title).max_by_key(|old| old.updated);
        if watched
            && latest.is_some_and(|latest| latest.mark() == mark)
            && let Some(next) = &entry.next
            && !data.progress.iter().any(|old| old.mark() == next.mark())
        {
            data.progress.insert(at, next.clone());
        }
    }
    data.progress.truncate(MAX_HISTORY);
    for row in &data.progress {
        if is_told(row) && theirs.get(&row.mark()).is_none_or(|theirs| row.updated > *theirs) {
            let place = place_in(&row.code);
            send.progress.push(json!({
                "content_id": row.title.id,
                "content_type": row.title.kind,
                "video_id": row.video,
                "season": place.map(|place| place.0),
                "episode": place.map(|place| place.1),
                "position": (row.position * 1000.0) as u64,
                "duration": (row.duration * 1000.0) as u64,
                "last_watched": row.updated * 1000,
                "progress_key": progress_key(&row.title.id, place),
            }));
        }
    }
}

fn merge_marks(data: &mut Data, common: &Common, remote: &Remote, send: &mut Send) {
    let theirs: BTreeSet<&String> = match &remote.marks {
        Some(marks) if suspicious(marks.len(), common.marks.len()) => return,
        Some(marks) => marks.keys().collect(),
        None => common.marks.iter().collect(),
    };
    data.marks.retain(|mark, _| theirs.contains(mark) || !common.marks.contains(mark));
    for mark in theirs.iter().filter(|mark| common.marks.contains(**mark) && !data.marks.contains_key(**mark)) {
        let (id, place) = unmark(mark);
        send.marks_gone.push(
            json!({ "content_id": id, "season": place.map(|place| place.0), "episode": place.map(|place| place.1) }),
        );
    }
    for (mark, when) in data.marks.iter().filter(|(mark, _)| !theirs.contains(mark)) {
        let (id, place) = unmark(mark);
        let title = data.progress.iter().map(|row| &row.title).chain(&data.saved).find(|title| title.id == id);
        send.marks.push(json!({
            "content_id": id,
            "content_type": if place.is_some() { "series" } else { title.map_or("movie", |title| &title.kind) },
            "title": title.map_or("", |title| &title.name),
            "season": place.map(|place| place.0),
            "episode": place.map(|place| place.1),
            "watched_at": when * 1000,
        }));
    }
    for (mark, when) in remote.marks.iter().flatten().filter(|(mark, _)| !common.marks.contains(*mark)) {
        data.marks.entry(mark.clone()).or_insert(*when);
    }
    for title in &remote.names {
        data.know(title);
    }
}

fn link(url: &str) -> String {
    normalize_manifest_url(url).unwrap_or_else(|| url.to_owned())
}

fn merge_addons(data: &mut Data, common: &Common, remote: &Remote, send: &mut Send) {
    let Some(theirs) = &remote.addons else { return };
    let before = common.addons.as_ref();
    if theirs.is_empty() && before.is_some_and(|before| !before.is_empty()) {
        return;
    }
    let mine: Vec<(String, bool)> = data.addons.iter().map(|addon| (link(&addon.url), addon.enabled)).collect();
    let was = |url: &str| before.and_then(|before| before.iter().find(|known| known.0 == url)).map(|known| known.1);
    let theirs: Vec<RemoteAddon> =
        theirs.iter().map(|addon| RemoteAddon { url: link(&addon.url), ..addon.clone() }).collect();
    let their_list: Vec<(String, bool)> = theirs.iter().map(|addon| (addon.url.clone(), addon.enabled)).collect();
    let list: Vec<(String, bool)> = if before == Some(&mine) {
        their_list.clone()
    } else if before == Some(&their_list) {
        mine.clone()
    } else {
        let kept = their_list
            .iter()
            .filter(|(url, _)| was(url).is_none() || mine.iter().any(|known| known.0 == *url))
            .map(|(url, on)| {
                let here = mine.iter().find(|known| known.0 == *url).map(|known| known.1);
                // Switched here since the last sync.
                let on = here.filter(|here| was(url).is_some_and(|was| was != *here)).unwrap_or(*on);
                (url.clone(), on)
            });
        let new = mine.iter().filter(|(url, _)| was(url).is_none() && !their_list.iter().any(|known| known.0 == *url));
        kept.chain(new.cloned()).collect()
    };
    let old = std::mem::take(&mut data.addons);
    for (url, enabled) in &list {
        let known = old.iter().find(|addon| link(&addon.url) == *url);
        let read = remote.manifests.get(url).cloned();
        let manifest =
            known.map(|addon| addon.manifest.clone()).filter(|text| !text.is_empty()).or(read).unwrap_or_default();
        data.addons.push(Addon {
            url: known.map_or_else(|| url.clone(), |addon| addon.url.clone()),
            manifest,
            enabled: *enabled,
        });
    }
    if list != their_list {
        let name = |addon: &Addon| {
            let there = theirs.iter().find(|known| known.url == link(&addon.url)).map(|known| known.name.clone());
            let read = || serde_json::from_str::<Value>(&addon.manifest).ok()?.get("name")?.as_str().map(str::to_owned);
            read().or(there).unwrap_or_default()
        };
        let rows = data.addons.iter().enumerate().map(|(at, addon)| {
            json!({ "url": link(&addon.url), "name": name(addon), "enabled": addon.enabled, "sort_order": at })
        });
        send.addons = Some(rows.collect());
    }
}

/// What both sides have once everything in `Send` arrived.
pub fn agreed(data: &Data, common: &Common, remote: &Remote) -> Common {
    let shared = |length: Option<usize>, common: usize| length.is_none_or(|length| !suspicious(length, common));
    let mut next = common.clone();
    if shared(remote.library.as_ref().map(Vec::len), common.library.len()) {
        next.library = data.saved.iter().map(key).collect();
        next.library_cursor = remote.library_cursor;
    }
    if shared(remote.progress.as_ref().map(Vec::len), common.progress.len()) {
        next.progress = data.progress.iter().filter(|row| is_told(row)).map(|row| (row.mark(), row.updated)).collect();
        next.progress_cursor = remote.progress_cursor;
    }
    if shared(remote.marks.as_ref().map(BTreeMap::len), common.marks.len()) {
        next.marks = data.marks.keys().cloned().collect();
        next.marks_cursor = remote.marks_cursor;
    }
    if remote.addons.is_some() {
        next.addons = Some(data.addons.iter().map(|addon| (link(&addon.url), addon.enabled)).collect());
    }
    if remote.keys.is_some() {
        next.keys = Some(keys::agreed(&data.settings));
    }
    if remote.live.is_some() {
        next.live = Some(live::agreed(&data.playlists));
    }
    next
}

impl Common {
    /// Lists that didn't arrive keep what they had in common before, so they are compared again.
    pub fn without_failed(mut self, before: &Self, sent: Sent) -> Self {
        if !sent.library {
            (self.library, self.library_cursor) = (before.library.clone(), None);
        }
        if !sent.progress {
            (self.progress, self.progress_cursor) = (before.progress.clone(), None);
        }
        if !sent.marks {
            (self.marks, self.marks_cursor) = (before.marks.clone(), None);
        }
        if !sent.addons {
            self.addons = before.addons.clone();
        }
        if !sent.keys {
            self.keys = before.keys.clone();
        }
        if !sent.live {
            self.live = before.live.clone();
        }
        self
    }
}

/// Which lists the account took.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Sent {
    pub library: bool,
    pub progress: bool,
    pub marks: bool,
    pub addons: bool,
    pub keys: bool,
    pub live: bool,
}

/// Takes away what is safe in the account, before another person uses the app.
pub fn forget(data: &mut Data, common: &Common) {
    data.saved.retain(|title| !common.library.contains(&key(title)));
    data.progress
        .retain(|row| row.updated > 0 && common.progress.get(&row.mark()).is_none_or(|known| row.updated > *known));
    data.marks.retain(|mark, _| !common.marks.contains(mark));
    let left: BTreeSet<String> = data.marks.keys().map(|mark| unmark(mark).0.to_owned()).collect();
    data.names.retain(|title| left.contains(&title.id));
    if let Some(known) = &common.addons {
        data.addons.retain(|addon| !known.iter().any(|(url, _)| *url == link(&addon.url)));
    }
    keys::forget(&mut data.settings, common);
    live::forget(&mut data.playlists, common);
    data.synced = None;
}

#[cfg(test)]
mod tests {
    use super::*;

    fn title(id: &str) -> Title {
        Title { id: id.into(), kind: "movie".into(), name: id.to_uppercase(), ..Title::default() }
    }

    fn row(id: &str, position: f64, updated: u64) -> Progress {
        Progress { title: title(id), video: id.into(), position, duration: 1000.0, updated, ..Progress::default() }
    }

    fn there(id: &str, position: f64, updated: u64) -> Watched {
        Watched {
            id: id.into(),
            kind: "movie".into(),
            video: id.into(),
            position,
            duration: 1000.0,
            updated,
            row: Some(row(id, 0.0, 0)),
            ..Watched::default()
        }
    }

    fn ids(data: &Data) -> Vec<&str> {
        data.saved.iter().map(|title| title.id.as_str()).collect()
    }

    fn addon(url: &str, enabled: bool) -> Addon {
        Addon { url: format!("https://{url}/manifest.json"), manifest: format!("{{\"name\":\"{url}\"}}"), enabled }
    }

    fn remote_addon(url: &str, enabled: bool) -> RemoteAddon {
        RemoteAddon { url: format!("https://{url}/manifest.json"), name: url.into(), enabled }
    }

    #[test]
    fn the_first_sync_keeps_everything_of_both_sides() {
        let mut data = Data { saved: vec![title("a"), title("b")], ..Data::default() };
        data.progress = vec![row("a", 500.0, 50), row("c", 100.0, 10)];
        data.marks.insert("m|1|2".into(), 7);
        let remote = Remote {
            library: Some(vec![title("b"), title("z")]),
            progress: Some(vec![there("a", 700.0, 60), there("c", 50.0, 5), there("n", 950.0, 20)]),
            progress_whole: true,
            marks: Some([("x".to_owned(), 3)].into()),
            ..Remote::default()
        };
        let send = merge(&mut data, &Common::default(), &remote, 100);
        assert_eq!(ids(&data), ["z", "a", "b"]);
        assert_eq!(send.library.len(), 1);
        assert_eq!(send.library[0]["content_id"], "a");
        // The newer position wins on each side.
        let at = |id: &str| data.progress.iter().find(|row| row.video == id).unwrap();
        assert_eq!((at("a").position, at("c").position, at("n").watched), (700.0, 100.0, true));
        assert_eq!(data.progress.iter().map(|row| row.updated).collect::<Vec<_>>(), [60, 20, 10]);
        assert_eq!((send.progress.len(), &send.progress[0]["progress_key"]), (1, &json!("c")));
        assert!(data.marks.contains_key("x") && send.marks[0]["season"] == 1);
        assert!(send.library_gone.is_empty() && send.progress_gone.is_empty() && send.marks_gone.is_empty());
        // The second time there is nothing left to do.
        let common = agreed(&data, &Common::default(), &remote);
        assert_eq!(merge(&mut data, &common, &Remote::default(), 101), Send::default());
    }

    #[test]
    fn what_one_side_removed_goes_on_the_other() {
        let mut data = Data { saved: vec![title("a"), title("b"), title("c")], ..Data::default() };
        data.progress = vec![row("a", 500.0, 50), row("b", 500.0, 40), row("c", 500.0, 30)];
        data.marks = [("a".to_owned(), 1), ("b".to_owned(), 1)].into();
        let common = agreed(&data, &Common::default(), &Remote::default());
        data.saved.remove(0);
        data.progress.remove(0);
        data.marks.remove("a");
        // Watched again here after it was removed there.
        data.progress[1].updated = 90;
        let remote = Remote {
            library: Some(vec![title("a"), title("b")]),
            progress: Some(vec![there("a", 500.0, 50), there("b", 500.0, 40)]),
            progress_whole: true,
            marks: Some([("a".to_owned(), 1)].into()),
            ..Remote::default()
        };
        let send = merge(&mut data, &common, &remote, 100);
        assert_eq!(ids(&data), ["b"]);
        assert_eq!(send.library_gone, [json!({ "content_id": "a", "content_type": "movie" })]);
        assert_eq!(send.progress_gone, ["a"]);
        assert_eq!(send.progress.len(), 1);
        assert_eq!(send.progress[0]["content_id"], "c");
        assert!(data.marks.is_empty() && send.marks_gone.len() == 1);
    }

    #[test]
    fn an_empty_answer_removes_nothing() {
        let mut data = Data { saved: (0..12).map(|n| title(&n.to_string())).collect(), ..Data::default() };
        let common = agreed(&data, &Common::default(), &Remote::default());
        let remote = Remote { library: Some(Vec::new()), library_cursor: Some(9), ..Remote::default() };
        assert_eq!(merge(&mut data, &common, &remote, 1), Send::default());
        assert_eq!(data.saved.len(), 12);
        assert_eq!(agreed(&data, &common, &remote), common);
    }

    #[test]
    fn a_cut_list_is_no_removal() {
        let mut data = Data { progress: vec![row("a", 500.0, 50)], ..Data::default() };
        let common = agreed(&data, &Common::default(), &Remote::default());
        let remote = Remote { progress: Some(vec![there("b", 1.0, 99)]), progress_whole: false, ..Remote::default() };
        merge(&mut data, &common, &remote, 1);
        assert_eq!(data.progress.len(), 2);
    }

    #[test]
    fn a_finished_episode_brings_its_next_one() {
        let mut data = Data::default();
        let episode = |number: i64| Progress { code: format!("S1 E{number}"), ..row("s", 0.0, 0) };
        let watched =
            Watched { place: Some((1, 1)), row: Some(episode(1)), next: Some(episode(2)), ..there("s", 990.0, 70) };
        let remote = Remote { progress: Some(vec![watched]), progress_whole: true, ..Remote::default() };
        let send = merge(&mut data, &Common::default(), &remote, 1);
        assert_eq!(data.continue_watching()[0].code, "S1 E2");
        // Which nobody watched yet, so the account isn't told.
        assert!(send.progress.is_empty());
    }

    #[test]
    fn addons_keep_the_order_and_changes_of_both_sides() {
        let mut data = Data { addons: vec![addon("a", true), addon("b", true)], ..Data::default() };
        let remote =
            Remote { addons: Some(vec![remote_addon("c", true), remote_addon("b", false)]), ..Remote::default() };
        let send = merge(&mut data, &Common::default(), &remote, 1);
        let list = |data: &Data| {
            data.addons
                .iter()
                .map(|addon| format!("{}{}", &addon.url[8..9], u8::from(addon.enabled)))
                .collect::<Vec<_>>()
        };
        assert_eq!(list(&data), ["c1", "b0", "a1"]);
        assert_eq!(send.addons.unwrap()[2]["name"], "a");
        let common = agreed(&data, &Common::default(), &remote);
        // One was removed here while another came there.
        data.addons.remove(1);
        let remote = Remote {
            addons: Some(vec![
                remote_addon("d", true),
                remote_addon("c", true),
                remote_addon("b", false),
                remote_addon("a", true),
            ]),
            ..Remote::default()
        };
        let send = merge(&mut data, &common, &remote, 1);
        assert_eq!(list(&data), ["d1", "c1", "a1"]);
        assert_eq!(send.addons.unwrap().len(), 3);
        // An empty list there is not believed.
        let common = agreed(&data, &common, &remote);
        assert!(
            merge(&mut data, &common, &Remote { addons: Some(Vec::new()), ..Remote::default() }, 1).addons.is_none()
        );
        assert_eq!(data.addons.len(), 3);
    }

    #[test]
    fn signing_out_leaves_what_only_this_device_has() {
        let mut data = Data { saved: vec![title("a")], addons: vec![addon("a", true)], ..Data::default() };
        data.progress = vec![row("a", 500.0, 50)];
        let common = agreed(&data, &Common::default(), &Remote { addons: Some(vec![]), ..Remote::default() });
        data.saved.push(title("new"));
        data.progress.push(row("new", 5.0, 60));
        forget(&mut data, &common);
        assert_eq!((ids(&data), data.progress.len(), data.addons.len()), (vec!["new"], 1, 0));
    }

    #[test]
    fn reads_both_kinds_of_time() {
        assert_eq!(seconds(1_700_000_000_000), 1_700_000_000);
        assert_eq!(seconds(20_260_131_235_959), 1_769_903_999);
        assert_eq!(unmark("kitsu:1|2|3"), ("kitsu:1", Some((2, 3))));
        assert_eq!(unmark("tt1"), ("tt1", None));
        assert_eq!(progress_key("tt1", Some((1, 4))), "tt1_s1e4");
    }
}
