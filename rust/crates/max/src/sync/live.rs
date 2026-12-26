//! The viewer's Live TV logins and playlist links, which the Nuvio account keeps for each profile. The phone app reads
//! and writes the same list. It lies in settings of our own there, so Nuvio's own apps never see or change it.
//!
//! Playlists opened from a file, favourites and reminders stay on the device.

use std::collections::BTreeMap;

use serde_json::{Map, Value, json};

use super::Common;
use super::keys::mark;
use crate::live::{Playlist, is_web, name_of};
use crate::portal::{self, Login};

/// The name of these settings in the account.
pub const PLATFORM: &str = "nuvio-max";
const LIST: &str = "live_tv";

fn word<'a>(row: &'a Value, name: &str) -> &'a str {
    row.get(name).and_then(Value::as_str).unwrap_or_default().trim()
}

/// Which login or link a row is, without giving away what it says. None for a kind this version doesn't know.
fn identity(row: &Value) -> Option<String> {
    let text = match word(row, "kind") {
        "link" => format!("link|{}", word(row, "url")),
        kind @ ("xtream" | "stalker") => {
            let server = word(row, "server").trim_end_matches('/').to_lowercase();
            format!("{kind}|{server}|{}|{}", word(row, "username"), word(row, "mac").to_uppercase())
        }
        _ => return None,
    };
    Some(mark(&text))
}

/// Tells whether the parts that can change are the same.
fn content(row: &Value) -> String {
    mark(&format!("{}\n{}", word(row, "name"), word(row, "password")))
}

/// How the account keeps a playlist. None for a file on this device.
fn row(playlist: &Playlist) -> Option<Value> {
    if let Some(login) = portal::login(&playlist.link) {
        return Some(json!({
            "kind": login.kind,
            "name": playlist.name,
            "server": login.server,
            "username": login.user,
            "password": login.password,
            "mac": login.mac,
        }));
    }
    is_web(&playlist.link).then(|| json!({ "kind": "link", "name": playlist.name, "url": playlist.link.trim() }))
}

fn playlist(row: &Value) -> Option<Playlist> {
    let link = match word(row, "kind") {
        "link" => Some(word(row, "url").to_owned()).filter(|link| is_web(link))?,
        kind => portal::link(&Login {
            kind: kind.to_owned(),
            server: word(row, "server").to_owned(),
            user: word(row, "username").to_owned(),
            password: word(row, "password").to_owned(),
            mac: word(row, "mac").to_owned(),
        })?,
    };
    let name = Some(word(row, "name")).filter(|name| !name.is_empty()).map_or_else(|| name_of(&link), str::to_owned);
    Some(Playlist { link, name, enabled: true })
}

/// Brings the playlists here up to date, and returns the settings for the account if those have to change.
///
/// A playlist renamed or signed in to again here since the last sync stays so. The first time, nothing goes away.
pub fn merge(playlists: &mut Vec<Playlist>, common: &Common, theirs: &Map<String, Value>) -> Option<Value> {
    let nothing = BTreeMap::new();
    let list = theirs.get(LIST).and_then(Value::as_array);
    // Without a list there, one was lost rather than emptied.
    let was = common.live.as_ref().filter(|_| list.is_some()).unwrap_or(&nothing);
    let mut list = list.cloned().unwrap_or_default();
    let mut changed = false;

    let there: Vec<String> = list.iter().filter_map(identity).collect();
    let key = |playlist: &Playlist| row(playlist).as_ref().and_then(identity);
    playlists.retain(|playlist| key(playlist).is_none_or(|key| there.contains(&key) || !was.contains_key(&key)));

    list.retain_mut(|row_there| {
        // What this version can't read stays as it is.
        let (Some(id), Some(theirs)) = (identity(row_there), playlist(row_there)) else { return true };
        let Some(mine) = playlists.iter_mut().find(|playlist| key(playlist).as_ref() == Some(&id)) else {
            let removed_here = was.contains_key(&id);
            changed |= removed_here;
            if !removed_here {
                playlists.push(theirs);
            }
            return !removed_here;
        };
        let Some(row_here) = row(mine) else { return true };
        if content(&row_here) == content(row_there) {
            return true;
        }
        if was.get(&id).is_some_and(|was| *was != content(&row_here)) {
            for name in ["name", "password"] {
                if let Some(value) = row_here.get(name) {
                    row_there[name] = value.clone();
                }
            }
            changed = true;
        } else {
            (mine.link, mine.name) = (theirs.link, theirs.name);
        }
        true
    });
    for row in playlists.iter().filter_map(row) {
        if identity(&row).is_some_and(|key| !there.contains(&key)) {
            list.push(row);
            changed = true;
        }
    }
    changed.then(|| {
        let mut all = theirs.clone();
        all.insert(LIST.into(), list.into());
        all.into()
    })
}

/// What both sides have after that.
pub fn agreed(playlists: &[Playlist]) -> BTreeMap<String, String> {
    playlists.iter().filter_map(row).filter_map(|row| Some((identity(&row)?, content(&row)))).collect()
}

/// Takes away the playlists that are safe in the account.
pub fn forget(playlists: &mut Vec<Playlist>, common: &Common) {
    let Some(known) = &common.live else { return };
    playlists.retain(|playlist| {
        let row = row(playlist);
        row.is_none_or(|row| identity(&row).and_then(|key| known.get(&key)) != Some(&content(&row)))
    });
}

#[cfg(test)]
mod tests {
    use super::*;

    fn xtream(password: &str, name: &str) -> Playlist {
        let link = portal::xtream("tv.example:8080", "alex", password).unwrap();
        Playlist { link, name: name.into(), enabled: true }
    }

    fn web(link: &str) -> Playlist {
        Playlist { link: link.into(), name: "Web".into(), enabled: true }
    }

    fn after(playlists: &[Playlist]) -> Common {
        Common { live: Some(agreed(playlists)), ..Common::default() }
    }

    fn blob(rows: Value) -> Map<String, Value> {
        Map::from_iter([("other".to_owned(), json!(1)), (LIST.to_owned(), rows)])
    }

    #[test]
    fn the_first_sync_keeps_both_sides_and_leaves_files_here() {
        let mut mine = vec![xtream("pw", "Mine"), web("/home/alex/list.m3u")];
        // As the phone app writes it.
        let phone = json!({ "kind": "stalker", "name": "Box", "server": "http://portal.example/c", "username": "",
            "password": "", "mac": "00:1A:79:12:34:56" });
        let newer = json!({ "kind": "satellite", "name": "Later" });
        let send = merge(&mut mine, &Common::default(), &blob(json!([phone, newer]))).unwrap();
        assert_eq!(mine.iter().map(|list| list.name.as_str()).collect::<Vec<_>>(), ["Mine", "Web", "Box"]);
        assert_eq!(mine[2].link, portal::stalker("http://portal.example/c", "001a79123456", "", "").unwrap());
        let sent = send[LIST].as_array().unwrap();
        assert_eq!((send["other"].clone(), sent.len(), &sent[0], &sent[1]), (json!(1), 3, &phone, &newer));
        assert_eq!((&sent[2]["server"], &sent[2]["password"]), (&json!("http://tv.example:8080"), &json!("pw")));
        let common = after(&mine);
        assert_eq!(merge(&mut mine, &common, send.as_object().unwrap()), None);
    }

    #[test]
    fn changes_and_removals_go_both_ways() {
        let mut mine = vec![xtream("old", "TV"), web("http://list.example/a.m3u")];
        let common = after(&mine);
        let rows = |list: &[Playlist]| blob(list.iter().filter_map(row).collect());
        // A new password there, and the link removed.
        assert_eq!(merge(&mut mine, &common, &rows(&[xtream("new", "TV")])), None);
        assert_eq!(mine, [xtream("new", "TV")]);
        // Renamed here. What only the phone app knows about it stays.
        let common = after(&mine);
        let mut there = rows(&mine);
        there[LIST][0]["guide_url"] = json!("http://guide.example");
        mine[0].name = "Home".into();
        let send = merge(&mut mine, &common, &there).unwrap();
        assert_eq!(
            (&send[LIST][0]["name"], &send[LIST][0]["guide_url"]),
            (&json!("Home"), &json!("http://guide.example"))
        );
        // Removed here.
        let common = after(&mine);
        let there = rows(&mine);
        assert_eq!(merge(&mut Vec::new(), &common, &there).unwrap()[LIST], json!([]));
        // The account lost its list, which removes nothing here.
        assert_eq!(merge(&mut mine, &common, &Map::new()).unwrap()[LIST].as_array().unwrap().len(), 1);
        assert_eq!(mine.len(), 1);
    }

    #[test]
    fn signing_out_leaves_what_the_account_lacks() {
        let mut mine = vec![xtream("pw", "TV")];
        let common = after(&mine);
        assert!(!format!("{common:?}").contains("alex"));
        mine.push(web("http://list.example/a.m3u"));
        mine.push(web("/home/alex/list.m3u"));
        forget(&mut mine, &common);
        assert_eq!(mine.len(), 2);
    }
}
