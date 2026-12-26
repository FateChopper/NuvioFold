use super::*;

fn offer(entry: Value) -> Option<Offer> {
    Offer::read(&entry, "https://a.test/manifest.json")
}

fn repository(url: &str) -> Repository {
    let mut offer = offer(json!({ "id": "one", "name": "One", "supportedTypes": ["movie", "series"] })).unwrap();
    offer.id = format!("{url}:one");
    offer.code = "exports.getStreams = (id, media, season, episode) =>
        [{ title: [id, media, season, episode].join(), url: 'https://a.test/v.mp4', quality: '720p' }]"
        .into();
    Repository {
        url: url.into(),
        name: "Repo".into(),
        enabled: true,
        read: 5,
        plugins: vec![offer],
        ..Default::default()
    }
}

fn links(kept: &Kept) -> Vec<&str> {
    kept.repositories.iter().map(|repository| repository.url.as_str()).collect()
}

#[test]
fn offers_are_read_and_those_for_other_systems_left_out() {
    let plain = offer(json!({ "id": "a", "name": "A", "version": "1.0" })).unwrap();
    assert!(plain.enabled && plain.is_for("movie") && plain.is_for("tv") && !plain.is_for("anime"));
    assert_eq!(plain.id, "https://a.test/manifest.json:a");
    assert!(offer(json!({ "id": "a", "name": "A", "supportedPlatforms": ["ios"] })).is_none());
    assert!(offer(json!({ "id": "a", "name": "A", "supportedPlatforms": ["Android", "ios"] })).is_some());
    assert!(offer(json!({ "id": "a", "name": "A", "disabledPlatforms": [std::env::consts::OS] })).is_none());
    assert!(offer(json!({ "name": "A" })).is_none());
    let paused = offer(json!({ "id": "a", "name": "A", "enabled": false })).unwrap();
    assert!(!paused.allowed && !paused.runs());
}

#[test]
fn renewing_keeps_what_is_switched_off() {
    let mut known = repository("a");
    (known.enabled, known.plugins[0].enabled) = (false, false);
    known.renew(Repository { name: "New".into(), ..repository("a") });
    assert_eq!((known.name.as_str(), known.enabled, known.plugins[0].enabled), ("New", false, false));
}

#[test]
fn names_of_videos_come_apart() {
    assert_eq!(parts("tt1"), ("tt1", None));
    assert_eq!(parts("tt1:2:3"), ("tt1", Some((2, 3))));
    assert_eq!(parts("tmdb:603"), ("tmdb:603", None));
    assert_eq!(parts("tmdb:1399:1:2"), ("tmdb:1399", Some((1, 2))));
}

#[tokio::test]
async fn plugins_answer_as_add_ons() {
    let mut kept = Kept { repositories: vec![repository("a")], ..Kept::default() };
    let sources = kept.sources("");
    let manifest = &sources[0].manifest;
    assert_eq!((sources.len(), manifest.name.as_str()), (1, "One"));
    assert!(
        manifest.supports_resource("stream", "series", "tt1:1:2")
            && manifest.supports_resource("stream", "movie", "tt1")
    );
    assert!(
        !manifest.supports_resource("stream", "movie", "kitsu:1")
            && !manifest.supports_resource("meta", "movie", "tt1")
    );
    number("tt1", &json!({ "moviedb_id": 77 }));
    let client = crate::sources::client();
    let streams = crate::sources::streams(&client, &sources[0], "series", "tt1:1:2").await.unwrap();
    assert_eq!(streams[0].name.as_deref(), Some("77,series,1,2"));
    assert_eq!((streams[0].description.as_deref(), streams[0].addon_name.as_str()), (Some("720p"), "One"));
    kept.grouped = true;
    let sources = kept.sources("");
    let streams = crate::sources::streams(&client, &sources[0], "movie", "tmdb:5").await.unwrap();
    assert_eq!(streams[0].name.as_deref(), Some("5,movie,,"));
    assert_eq!((streams[0].description.as_deref(), streams[0].addon_name.as_str()), (Some("One • 720p"), "Repo"));
    kept.on = false;
    assert!(kept.sources("").is_empty());
}

#[test]
fn the_account_and_this_device_agree() {
    let of = |links: &[&str]| -> Vec<String> { links.iter().map(|link| (*link).to_owned()).collect() };
    let mut kept = Kept { repositories: vec![repository("mine")], ..Kept::default() };
    // The first time both keep everything, and the account learns what it didn't know.
    assert!(kept.agree("me", 1, &of(&["theirs"])));
    assert_eq!(links(&kept), ["theirs", "mine"]);
    assert!(kept.repositories[0].plugins.is_empty() && kept.repositories[1].plugins.len() == 1);
    assert!(!kept.agree("me", 1, &of(&["theirs", "mine"])));
    // Removed there, and removed here.
    assert!(!kept.agree("me", 1, &of(&["mine"])));
    kept.repositories.clear();
    assert!(kept.agree("me", 1, &of(&["mine", "new"])));
    assert_eq!(links(&kept), ["new"]);
    kept.repositories.push(repository("only here"));
    kept.forget_account();
    assert_eq!(links(&kept), ["only here"]);
}

#[test]
fn plugins_are_kept_with_their_scripts() {
    let folder = tempfile::tempdir().unwrap();
    let mut kept = Kept::open(folder.path());
    assert!(kept.on);
    kept.repositories = vec![repository("a"), repository("b")];
    kept.settings.insert("a:one".into(), json!({ "key": "secret" }));
    kept.save_scripts("a");
    kept.save();
    let again = Kept::open(folder.path());
    assert!(again.repositories[0].plugins[0].runs() && again.repositories[0].read == 5);
    // Its script was never written, so it is read again.
    assert_eq!(again.repositories[1].read, 0);
    assert_eq!(again.settings["a:one"]["key"], "secret");
    kept.repositories.remove(1);
    kept.tidy();
    assert_eq!(kept.settings.len(), 1);
    kept.repositories.clear();
    kept.tidy();
    assert!(kept.settings.is_empty());
    assert_eq!(std::fs::read_dir(folder.path().join("plugins")).unwrap().count(), 0);
}

#[test]
fn a_plugin_has_its_own_settings() {
    use rows::{Field, Kind};
    let read = |row| Field::read(&row);
    assert_eq!(read(json!({ "type": "text", "label": "No key" })), None);
    assert_eq!(read(json!({ "type": "header", "label": "Words" })).unwrap().kind, Kind::Note);
    let toggle = read(json!({ "type": "toggle", "key": "a", "defaultValue": true })).unwrap();
    assert_eq!(toggle.next(&json!({})), Some(false.into()));
    assert_eq!(toggle.next(&json!({ "a": false })), Some(true.into()));
    let options = json!([{ "value": "x", "label": "X" }, { "value": "y", "label": "Y" }]);
    let select = read(json!({ "type": "select", "key": "b", "options": options, "defaultValue": "x" })).unwrap();
    assert_eq!(select.next(&json!({})), Some("y".into()));
    assert_eq!(select.next(&json!({ "b": "y" })), Some("x".into()));
}
