use super::*;
use crate::settings::Setting;

#[test]
fn streams_hold_no_key() {
    let release = Release {
        name: "Film.2020.1080p.WEB-ONE".into(),
        link: "https://i.test/get?id=1&apikey=secret".into(),
        bytes: 5,
        posted: Some(86_400),
        indexer: "i.test".into(),
    };
    let stream = stream(&release, 4 * 86_400);
    assert!(!stream.to_string().contains("secret"));
    assert_eq!(stream["description"], "i.test\n3 days old");
    assert_eq!(stream["behaviorHints"]["videoSize"], 5);
}

#[test]
fn titles_are_remembered_for_the_search() {
    let title = Title { id: "tt77".into(), name: "Film".into(), year: "2001–".into(), ..Title::default() };
    remember(&title);
    let wanted = wanted("tt77:2:3");
    assert_eq!((wanted.title.as_deref(), wanted.year, wanted.episode), (Some("Film"), Some(2001), Some((2, 3))));
    assert_eq!(super::wanted("tmdb:5").tmdb.as_deref(), Some("5"));
}

#[test]
fn what_is_typed_is_read() {
    let mut shown = Shown::default();
    shown.kept.servers.push(Provider::default());
    shown.kept.indexers.push(Indexer::default());
    shown.open = Some(Row::Server(0));
    shown.take(Field::Address, "nntps://News.Example.com:443/").unwrap();
    let server = &shown.kept.servers[0];
    assert_eq!((server.host.as_str(), server.port), ("news.example.com", 443));
    assert!(shown.take(Field::Port, "0").is_err() && shown.take(Field::Connections, "a").is_err());
    assert!(shown.take(Field::Address, "two words").is_err());
    shown.open = Some(Row::Indexer(0));
    shown.take(Field::Address, "https://i.test/api?t=caps&apikey=abc").unwrap();
    let indexer = &shown.kept.indexers[0];
    assert_eq!((indexer.url.as_str(), indexer.key.as_str()), ("https://i.test/api", "abc"));
}

#[test]
fn rows_of_the_open_one_come_under_it() {
    let mut shown = Shown::default();
    shown.kept.servers.push(Provider::default());
    assert_eq!(rows(&shown).len(), 4);
    shown.open = Some(Row::Server(0));
    let rows = rows(&shown);
    assert_eq!((rows.len(), rows[2]), (14, Setting::Usenet(Row::Field(Field::Use))));
}

#[test]
fn it_is_kept() {
    let folder = tempfile::tempdir().unwrap();
    let mut kept = Kept::open(folder.path());
    kept.servers.push(Provider { host: "a.test".into(), ..Provider::default() });
    kept.save();
    assert_eq!(Kept::open(folder.path()), kept);
}
