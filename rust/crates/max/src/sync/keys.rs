//! The viewer's keys for other services, which the Nuvio account keeps for each profile. The phone app reads and
//! writes the same list. Nuvio's server could read them, so Settings says so and has a switch.

use std::collections::BTreeMap;

use serde_json::{Map, Value, json};
use sha2::{Digest, Sha256};

use super::Common;
use crate::debrid::Service;
use crate::store::Settings;

const FIELD: &str = "api_key";

/// A service in the account's list. It can be one that only the phone app uses.
#[derive(Clone, PartialEq)]
pub struct RemoteKey {
    pub provider: String,
    pub content: Map<String, Value>,
}

// The content doesn't belong in a log.
impl std::fmt::Debug for RemoteKey {
    fn fmt(&self, out: &mut std::fmt::Formatter) -> std::fmt::Result {
        write!(out, "RemoteKey({})", self.provider)
    }
}

/// Every key this app uses, by the name of its service in the account.
fn keys(settings: &mut Settings) -> [(&'static str, &mut String); 5] {
    let name = |service| match service {
        Service::TorBox => "debrid:torbox",
        Service::Premiumize => "debrid:premiumize",
        Service::RealDebrid => "debrid:realdebrid",
    };
    [
        ("tmdb", &mut settings.tmdb_key),
        ("mdblist", &mut settings.mdblist_key),
        (name(Service::TorBox), &mut settings.torbox_key),
        (name(Service::Premiumize), &mut settings.premiumize_key),
        (name(Service::RealDebrid), &mut settings.real_debrid_key),
    ]
}

/// Tells keys apart without holding another copy of them. Empty for none.
pub(super) fn mark(key: &str) -> String {
    if key.is_empty() {
        return String::new();
    }
    Sha256::digest(key).iter().map(|byte| format!("{byte:02x}")).collect()
}

/// Brings the keys here up to date, and returns the whole list for the account if that has to change.
///
/// A key changed here since the last sync stays. The first time, the account's key wins, but no key goes away.
pub fn merge(settings: &mut Settings, common: &Common, theirs: &[RemoteKey]) -> Option<Value> {
    let mut list = theirs.to_vec();
    let mut changed = false;
    for (provider, mine) in keys(settings) {
        let known = list.iter_mut().find(|row| row.provider.eq_ignore_ascii_case(provider));
        let there = known.as_ref().and_then(|row| row.content.get(FIELD)?.as_str()).unwrap_or_default().trim();
        let keeps_mine = match common.keys.as_ref().and_then(|keys| keys.get(provider)) {
            Some(was) => *was != mark(mine),
            None => there.is_empty(),
        };
        if !keeps_mine {
            *mine = there.to_owned();
        } else if there != mine.as_str() {
            changed = true;
            match known {
                Some(row) => drop(row.content.insert(FIELD.into(), mine.as_str().into())),
                None => list.push(RemoteKey {
                    provider: provider.into(),
                    content: Map::from_iter([(FIELD.to_owned(), mine.as_str().into())]),
                }),
            }
        }
    }
    // The account may take this as its new list, so the services this app doesn't know stay in it.
    changed
        .then(|| list.iter().map(|row| json!({ "provider": row.provider, "credential_json": row.content })).collect())
}

/// What both sides have after that.
pub fn agreed(settings: &Settings) -> BTreeMap<String, String> {
    keys(&mut settings.clone()).into_iter().map(|(provider, key)| (provider.to_owned(), mark(key))).collect()
}

/// Takes away the keys that are safe in the account.
pub fn forget(settings: &mut Settings, common: &Common) {
    let Some(known) = &common.keys else { return };
    for (provider, key) in keys(settings) {
        if known.get(provider).is_some_and(|known| *known == mark(key)) {
            key.clear();
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn there(provider: &str, field: &str, key: &str) -> RemoteKey {
        RemoteKey { provider: provider.into(), content: Map::from_iter([(field.to_owned(), key.into())]) }
    }

    fn mine(tmdb: &str, torbox: &str) -> Settings {
        Settings { tmdb_key: tmdb.into(), torbox_key: torbox.into(), ..Settings::default() }
    }

    fn after(settings: &Settings) -> Common {
        Common { keys: Some(agreed(settings)), ..Common::default() }
    }

    #[test]
    fn the_first_sync_loses_no_key() {
        let mut settings = mine("here", "old");
        // The phone app sends an empty key for every service without one.
        let list = [there("tmdb", FIELD, ""), there("debrid:torbox", FIELD, "new"), there("introdb", FIELD, "x")];
        let send = merge(&mut settings, &Common::default(), &list).unwrap();
        assert_eq!((settings.tmdb_key.as_str(), settings.torbox_key.as_str()), ("here", "new"));
        assert_eq!(
            send,
            json!([
                { "provider": "tmdb", "credential_json": { "api_key": "here" } },
                { "provider": "debrid:torbox", "credential_json": { "api_key": "new" } },
                { "provider": "introdb", "credential_json": { "api_key": "x" } },
            ])
        );
    }

    #[test]
    fn changes_and_removals_go_both_ways() {
        let mut settings = mine("a", "b");
        let common = after(&settings);
        let list =
            [there("tmdb", FIELD, "a"), there("DEBRID:TORBOX", FIELD, "b"), there("animeskip", "client_id", "c")];
        assert_eq!(merge(&mut settings, &common, &list), None);
        // Changed there.
        let list = [there("tmdb", FIELD, "a2"), there("debrid:torbox", FIELD, "")];
        assert_eq!(merge(&mut settings, &common, &list), None);
        assert_eq!((settings.tmdb_key.as_str(), settings.torbox_key.as_str()), ("a2", ""));
        // Removed and added here.
        let common = after(&settings);
        settings.tmdb_key.clear();
        settings.premiumize_key = "p".into();
        let send = merge(&mut settings, &common, &list).unwrap();
        assert_eq!((settings.tmdb_key.as_str(), settings.premiumize_key.as_str()), ("", "p"));
        assert_eq!(
            (&send[0]["credential_json"]["api_key"], &send[2]["provider"]),
            (&"".into(), &"debrid:premiumize".into())
        );
    }

    #[test]
    fn a_profile_takes_its_keys_with_it() {
        let mut settings = mine("a", "b");
        let common = after(&settings);
        // One that isn't in the account yet stays.
        settings.torbox_key = "b2".into();
        forget(&mut settings, &common);
        assert_eq!((settings.tmdb_key.as_str(), settings.torbox_key.as_str()), ("", "b2"));
        // Nothing goes when the keys aren't synced.
        let mut settings = mine("a", "b");
        forget(&mut settings, &Common::default());
        assert_eq!(settings.tmdb_key, "a");
        assert!(!format!("{:?}", there("tmdb", FIELD, "SECRET")).contains("SECRET"));
    }
}
