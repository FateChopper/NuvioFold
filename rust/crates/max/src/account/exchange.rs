//! What goes over the line in a sync: reading what changed in the account, and sending what it doesn't have.

use std::collections::{BTreeMap, BTreeSet, HashSet};
use std::sync::Arc;

use reqwest::Client;
use serde_json::{Map, Value, json};
use tokio::sync::Semaphore;

use crate::nuvio::{Nuvio, PAGE, Problem, word};
use crate::sources::{self, Source};
use crate::store::{Addon, Progress};
use crate::sync::keys::RemoteKey;
use crate::sync::live::PLATFORM;
use crate::sync::{self, Common, Remote, RemoteAddon, Send, Sent, Watched};
use crate::titles::{Details, Episode, Title, today};

/// How many titles from other devices are looked up at once in one sync.
const LOOKED_UP: usize = 40;

/// What this device has, for deciding what to look up.
pub(super) struct Here {
    pub(super) profile: i64,
    /// The profile whose add-ons it uses.
    pub(super) addons_of: i64,
    pub(super) addons: Vec<Addon>,
    pub(super) progress: HashSet<String>,
    pub(super) titles: BTreeMap<String, Title>,
    /// Whether the keys for other services and the Live TV logins are synced too.
    pub(super) keys: bool,
}

fn number(value: &Value, name: &str) -> Option<i64> {
    let value = value.get(name)?;
    value.as_i64().or_else(|| value.as_f64().map(|number| number as i64)).or_else(|| value.as_str()?.parse().ok())
}

fn place(value: &Value) -> Option<(i64, i64)> {
    Some((number(value, "season")?, number(value, "episode")?))
}

fn rows(answer: Value) -> Vec<Value> {
    if let Value::Array(rows) = answer { rows } else { Vec::new() }
}

/// Reads what changed in the account. Lists with the cursor of last time are left out.
pub(super) async fn pull(server: &Nuvio, client: &Client, common: &Common, here: &Here) -> Result<Remote, Problem> {
    let profile = here.profile;
    let mut remote = Remote::default();

    // Add-ons come first, because they know the titles in the other lists.
    let query =
        format!("addons?select=url,name,enabled,sort_order&profile_id=eq.{}&order=sort_order.asc", here.addons_of);
    match server.table(&query).await {
        Ok(rows) => {
            let addon = |row: &Value| {
                let url = nuvio_core::addons::normalize_manifest_url(&word(row, "url"))?;
                Some(RemoteAddon {
                    url,
                    name: word(row, "name"),
                    enabled: row.get("enabled").and_then(Value::as_bool).unwrap_or(true),
                })
            };
            let mut seen = BTreeSet::new();
            remote.addons =
                Some(rows.iter().filter_map(addon).filter(|addon| seen.insert(addon.url.clone())).collect());
        }
        Err(Problem::Refused(_)) => {}
        Err(problem) => return Err(problem),
    }
    let known: BTreeSet<String> = here
        .addons
        .iter()
        .filter(|addon| !addon.manifest.is_empty())
        .filter_map(|addon| nuvio_core::addons::normalize_manifest_url(&addon.url))
        .collect();
    let empty = here.addons.iter().map(|addon| addon.url.clone());
    let missing: BTreeSet<String> = remote
        .addons
        .iter()
        .flatten()
        .map(|addon| addon.url.clone())
        .chain(empty)
        .filter(|url| !known.contains(url))
        .collect();
    let mut asked = tokio::task::JoinSet::new();
    for url in missing {
        let client = client.clone();
        asked.spawn(async move { (url.clone(), sources::install(&client, &url).await) });
    }
    while let Some(Ok((url, addon))) = asked.join_next().await {
        if let Ok(addon) = addon {
            remote.manifests.insert(url, addon.manifest);
        }
    }

    if here.keys {
        match server.call("sync_pull_provider_credentials", json!({ "p_profile_id": profile })).await {
            Ok(answer) => remote.keys = keys(answer),
            // Not every server version keeps them.
            Err(Problem::Refused(_)) => {}
            Err(problem) => return Err(problem),
        }
        let body = json!({ "p_profile_id": profile, "p_platform": PLATFORM });
        match server.call("sync_pull_profile_settings_blob", body).await {
            Ok(answer) => remote.live = own_settings(answer),
            Err(Problem::Refused(_)) => {}
            Err(problem) => return Err(problem),
        }
    }

    remote.library_cursor = server.cursor("sync_get_library_delta_cursor", profile).await?;
    if remote.library_cursor.is_none() || remote.library_cursor != common.library_cursor {
        let mut list = Vec::new();
        loop {
            let body = json!({ "p_profile_id": profile, "p_limit": PAGE, "p_offset": list.len() });
            let page = rows(server.call("sync_pull_library", body).await?);
            let count = page.len();
            list.extend(page);
            if count < PAGE {
                break;
            }
        }
        list.sort_by_key(|item| std::cmp::Reverse(number(item, "added_at").unwrap_or(0)));
        remote.library = Some(list.iter().map(library_title).filter(|title| !title.id.is_empty()).collect());
    }

    remote.marks_cursor = server.cursor("sync_get_watched_items_delta_cursor", profile).await?;
    if remote.marks_cursor.is_none() || remote.marks_cursor != common.marks_cursor {
        let mut marks = BTreeMap::new();
        let mut names = BTreeMap::new();
        for page in 1.. {
            let body = json!({ "p_profile_id": profile, "p_page": page, "p_page_size": PAGE });
            let list = rows(server.call("sync_pull_watched_items", body).await?);
            let count = list.len();
            for item in list {
                let id = word(&item, "content_id");
                if !id.is_empty() {
                    let when = sync::seconds(number(&item, "watched_at").unwrap_or(0));
                    marks.insert(crate::store::mark(&id, place(&item)), when);
                    let poster = id.starts_with("tt").then(|| sources::imdb_poster(&id));
                    let kind = word(&item, "content_type");
                    let title = Title { id: id.clone(), kind, name: word(&item, "title"), poster, ..Title::default() };
                    if !title.name.is_empty() {
                        names.insert(id, title);
                    }
                }
            }
            if count < PAGE {
                break;
            }
        }
        remote.marks = Some(marks);
        remote.names = names.into_values().collect();
    }

    remote.progress_cursor = server.cursor("sync_get_watch_progress_delta_cursor", profile).await?;
    if remote.progress_cursor.is_none() || remote.progress_cursor != common.progress_cursor {
        let list =
            rows(server.call("sync_pull_watch_progress", json!({ "p_profile_id": profile, "p_limit": PAGE })).await?);
        remote.progress_whole = list.len() < PAGE;
        let entry = |item: &Value| {
            let (position, duration) =
                (number(item, "position")? as f64 / 1000.0, number(item, "duration")? as f64 / 1000.0);
            Some(Watched {
                id: Some(word(item, "content_id")).filter(|id| !id.is_empty())?,
                kind: word(item, "content_type"),
                video: word(item, "video_id"),
                place: place(item),
                position,
                duration,
                updated: sync::seconds(number(item, "last_watched")?),
                ..Watched::default()
            })
        };
        let mut list: Vec<Watched> = list.iter().filter_map(entry).collect();
        if !look_up(client, here, &mut list, &remote.addons, &remote.manifests).await {
            // The ones that are missing get another try next time.
            remote.progress_cursor = None;
        }
        remote.progress = Some(list);
    }
    Ok(remote)
}

/// None when the answer isn't such a list, so that nothing is taken away because of it.
fn keys(answer: Value) -> Option<Vec<RemoteKey>> {
    let Value::Array(rows) = answer else { return None };
    let key = |row: &Value| {
        let content = row.get("credential_json")?.as_object()?.clone();
        Some(RemoteKey { provider: row.get("provider")?.as_str()?.to_owned(), content })
    };
    rows.iter().map(key).collect()
}

/// None when the answer isn't what it should be, for the same reason.
fn own_settings(answer: Value) -> Option<Map<String, Value>> {
    let Value::Array(rows) = answer else { return None };
    match rows.first().map(|row| row.get("settings_json")) {
        None | Some(Some(Value::Null)) => Some(Map::new()),
        Some(Some(Value::Object(settings))) => Some(settings.clone()),
        Some(_) => None,
    }
}

fn library_title(item: &Value) -> Title {
    let link = |name: &str| Some(word(item, name)).filter(|url| url.starts_with("http"));
    let genres = item.get("genres").and_then(Value::as_array).into_iter().flatten();
    let rating = item.get("imdb_rating").and_then(Value::as_f64).filter(|rating| *rating > 0.0);
    Title {
        id: word(item, "content_id"),
        kind: word(item, "content_type"),
        name: word(item, "name"),
        poster: link("poster"),
        backdrop: link("background"),
        logo: link("logo"),
        overview: word(item, "description"),
        year: word(item, "release_info"),
        rating: rating.map(|rating| format!("{rating:.1}")).unwrap_or_default(),
        runtime: String::new(),
        genres: genres.filter_map(Value::as_str).map(str::to_owned).collect(),
    }
}

/// The account keeps only ids of what was watched. This finds the names and pictures of the newest ones.
/// False when some couldn't be found.
async fn look_up(
    client: &Client,
    here: &Here,
    list: &mut [Watched],
    addons: &Option<Vec<RemoteAddon>>,
    manifests: &BTreeMap<String, String>,
) -> bool {
    let mut newest: Vec<(u64, String, String)> = Vec::new();
    list.sort_by_key(|entry| std::cmp::Reverse(entry.updated));
    for entry in list.iter() {
        if !newest.iter().any(|(_, id, _)| *id == entry.id) {
            newest.push((entry.updated, entry.id.clone(), entry.kind.clone()));
        }
    }
    let on = |url: &str| addons.iter().flatten().find(|addon| addon.url == url).is_some_and(|addon| addon.enabled);
    let new = manifests.iter().filter(|(url, _)| on(url)).map(|(url, manifest)| Addon {
        url: url.clone(),
        manifest: manifest.clone(),
        enabled: true,
    });
    let addons: Vec<Addon> = here.addons.iter().cloned().chain(new).collect();
    let sources: Arc<Vec<Source>> = Arc::new(sources::enabled(&addons));
    let gate = Arc::new(Semaphore::new(6));
    let mut asked = tokio::task::JoinSet::new();
    for (_, id, kind) in newest.into_iter().take(LOOKED_UP) {
        // A film that is here already needs no names. The next episode of a series does.
        if kind != "series"
            && list.iter().filter(|entry| entry.id == id).all(|entry| here.progress.contains(&entry.mark()))
        {
            continue;
        }
        let title = here.titles.get(&id).cloned().unwrap_or_else(|| Title { id, kind, ..Title::default() });
        let (client, sources, gate) = (client.clone(), sources.clone(), gate.clone());
        asked.spawn(async move {
            let _one = gate.acquire().await;
            let details = sources::details(&client, &sources, &title).await;
            (title, details)
        });
    }
    let mut all = true;
    let today = today();
    while let Some(answer) = asked.join_next().await {
        let Ok((title, details)) = answer else { continue };
        let details = match details {
            Some(details) => details,
            // Known here by name at least.
            None if !title.name.is_empty() => Details { title, ..Details::default() },
            None => {
                all = false;
                continue;
            }
        };
        let id = details.title.id.clone();
        for entry in list.iter_mut().filter(|entry| entry.id == id) {
            fill(entry, &details, &today);
        }
    }
    all
}

fn fill(entry: &mut Watched, details: &Details, today: &str) {
    let row = |episode: Option<&Episode>, video: String| Progress {
        title: details.title.clone(),
        video,
        code: episode.map(Episode::code).unwrap_or_default(),
        episode: episode.map(|episode| episode.name.clone()).unwrap_or_default(),
        still: episode.and_then(|episode| episode.still.clone()),
        ..Progress::default()
    };
    let Some((season, number)) = entry.place else {
        entry.row = Some(row(None, if entry.video.is_empty() { entry.id.clone() } else { entry.video.clone() }));
        return;
    };
    let known = details.episodes.iter().find(|episode| (episode.season, episode.number) == (season, number));
    let plain = Episode { season, number, id: entry.video.clone(), ..Episode::default() };
    entry.row = Some(row(
        Some(known.unwrap_or(&plain)),
        known.map_or_else(|| entry.video.clone(), |episode| episode.id.clone()),
    ));
    if entry.duration > 0.0 && entry.position / entry.duration >= 0.9 {
        let next = known.and_then(|episode| details.after(&episode.id)).filter(|next| !next.is_coming(today));
        entry.next = next.map(|next| row(Some(next), next.id.clone()));
    }
}

/// Sends what the account doesn't have. Tells which lists arrived, and the first problem.
pub(super) async fn push(server: &Nuvio, profile: i64, send: Send) -> (Sent, Option<Problem>) {
    let mut problem = None;
    let mut sent = Sent { library: true, progress: true, marks: true, addons: true, keys: true, live: true };
    let mut arrived = |answer: Result<Value, Problem>| match answer {
        Ok(_) => true,
        Err(why) => {
            problem.get_or_insert(why);
            false
        }
    };
    let pieces = |list: Vec<Value>| list.chunks(200).map(<[Value]>::to_vec).collect::<Vec<_>>();
    for items in pieces(send.library) {
        sent.library &= arrived(
            server.change_there("sync_push_library_items", json!({ "p_profile_id": profile, "p_items": items })).await,
        );
    }
    for keys in pieces(send.library_gone) {
        sent.library &= arrived(
            server.change_there("sync_delete_library_items", json!({ "p_profile_id": profile, "p_keys": keys })).await,
        );
    }
    for entries in pieces(send.progress) {
        sent.progress &= arrived(
            server
                .change_there("sync_push_watch_progress", json!({ "p_profile_id": profile, "p_entries": entries }))
                .await,
        );
    }
    for keys in send.progress_gone.chunks(200) {
        sent.progress &= arrived(
            server.change_there("sync_delete_watch_progress", json!({ "p_profile_id": profile, "p_keys": keys })).await,
        );
    }
    for items in pieces(send.marks) {
        sent.marks &= arrived(
            server.change_there("sync_push_watched_items", json!({ "p_profile_id": profile, "p_items": items })).await,
        );
    }
    for keys in pieces(send.marks_gone) {
        sent.marks &= arrived(
            server.change_there("sync_delete_watched_items", json!({ "p_profile_id": profile, "p_keys": keys })).await,
        );
    }
    if let Some(addons) = send.addons {
        sent.addons = arrived(
            server.change_there("sync_push_addons", json!({ "p_profile_id": profile, "p_addons": addons })).await,
        );
    }
    if let Some(keys) = send.keys {
        let body = json!({ "p_profile_id": profile, "p_credentials": keys });
        sent.keys = arrived(server.change_there("sync_push_provider_credentials", body).await);
    }
    if let Some(settings) = send.live {
        let body = json!({ "p_profile_id": profile, "p_platform": PLATFORM, "p_settings_json": settings });
        sent.live = match server.change_there("sync_push_profile_settings_blob", body).await {
            // A server that keeps no settings of ours is no reason to call the whole sync a failure.
            Err(Problem::Refused(_)) => false,
            answer => arrived(answer),
        };
    }
    (sent, problem)
}
