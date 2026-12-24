use nuvio_core::clear_keys::mpv_options;
use nuvio_core::streams::{ClientResolve, Header, PlaybackSupport, Stream, normalize_stream_type, parse_streams};

const HEX_HASH: &str = "0123456789abcdef0123456789abcdef01234567";
const BASE32_HASH: &str = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567";
const KID: &str = "00112233445566778899aabbccddeeff";
const KEY: &str = "ffeeddccbbaa99887766554433221100";

fn parse(streams: &str) -> Vec<Stream> {
    parse_streams(&format!(r#"{{"streams": [{streams}]}}"#), "Addon", "addon.id", None).unwrap()
}

fn one(stream: &str) -> Stream {
    let mut streams = parse(stream);
    assert_eq!(streams.len(), 1);
    streams.remove(0)
}

fn header(name: &str, value: &str) -> Header {
    Header { name: name.to_owned(), value: value.to_owned() }
}

fn with_url(url: &str) -> Stream {
    Stream { url: Some(url.to_owned()), ..Stream::default() }
}

fn with_external_url(url: &str) -> Stream {
    Stream { external_url: Some(url.to_owned()), ..Stream::default() }
}

#[test]
fn reads_hints_and_proxy_headers() {
    let stream = one(r#"{"url": "https://a.test/v.mp4", "behaviorHints": {"bingeGroup": "g", "notWebReady": true}}"#);
    assert_eq!(stream.behavior_hints.binge_group.as_deref(), Some("g"));
    assert!(stream.behavior_hints.not_web_ready);

    let stream = one(r#"{"url": "https://a.test/v.m3u8", "behaviorHints": {"videoSize": "3000000000", "proxyHeaders":
            {"request": {"User-Agent": "Stremio", "X-Blank": " "}, "response": {"content-type": "video/mp4"}}}}"#);
    let headers = stream.behavior_hints.proxy_headers.unwrap();
    assert!(stream.behavior_hints.not_web_ready);
    assert_eq!(stream.behavior_hints.video_size, Some(3_000_000_000));
    assert_eq!(headers.request.unwrap(), [header("User-Agent", "Stremio")]);
    assert_eq!(headers.response.unwrap(), [header("content-type", "video/mp4")]);

    assert!(!one(r#"{"url": "https://a.test/v.mp4"}"#).behavior_hints.not_web_ready);
}

#[test]
fn reads_debrid_details_without_a_url() {
    let stream = one(
        r#"{"clientResolve": {"type": "debrid", "infoHash": "abc123", "fileIdx": 4, "service": "torbox", "isCached": true,
            "sources": ["udp://tracker.example"],
            "stream": {"raw": {"size": 1610612736, "parsed": {"resolution": "2160p", "episodes": [1, 2]}}}}}"#,
    );
    assert!(stream.is_direct_debrid());
    assert!(!stream.is_torrent());
    let resolve = stream.client_resolve.unwrap();
    let raw = resolve.stream.unwrap().raw.unwrap();
    assert_eq!((resolve.file_idx, raw.size), (Some(4), Some(1_610_612_736)));
    assert_eq!(raw.parsed.unwrap().episodes, [1, 2]);
}

#[test]
fn normalizes_the_stream_type() {
    assert_eq!(one(r#"{"url": "https://a.test/p", "type": " HLS "}"#).stream_type.as_deref(), Some("hls"));
    assert_eq!(normalize_stream_type(Some("  ")), None);
    assert_eq!(normalize_stream_type(None), None);
}

#[test]
fn keeps_valid_subtitles_only() {
    let stream = one(r#"{"url": "https://a.test/v", "subtitles": [
            {"url": "https://a.test/1.srt", "lang": "eng", "label": "Synced"}, null, {"url": {}}, {"url": " "},
            {"url": "https://a.test/2.vtt"}]}"#);
    let subtitles: Vec<_> = stream.subtitles.iter().map(|s| (s.language.as_str(), s.name.as_deref())).collect();
    assert_eq!(subtitles, [("eng", Some("Synced")), ("und", None)]);
}

#[test]
fn keeps_remote_subtitles_only() {
    let stream = one(
        r#"{"url": "https://a.test/v", "subtitles": [{"url": " HTTPS://a.test/1.srt "}, {"url": "http://a.test/2.srt"},
            {"url": "file:///data/data/app/auth.xml"}, {"url": "content://app.provider/x"},
            {"url": "data:text/plain;base64,MQ=="}, {"url": "/dev/zero"}, {"url": "https"}]}"#,
    );
    let urls: Vec<_> = stream.subtitles.iter().map(|subtitle| subtitle.url.as_str()).collect();
    assert_eq!(urls, ["HTTPS://a.test/1.srt", "http://a.test/2.srt"]);
}

#[test]
fn entries_without_a_source_are_dropped() {
    assert!(parse(r#"{"name": "Nothing"}, {"ytId": " "}, 3, null"#).is_empty());
    assert!(parse_streams("{}", "Addon", "addon.id", None).unwrap().is_empty());
}

#[test]
fn an_object_where_text_belongs_fails_the_response() {
    assert!(parse_streams(r#"{"streams": [{"url": {}}]}"#, "Addon", "addon.id", None).is_err());
    assert!(parse_streams("<html>", "Addon", "addon.id", None).is_err());
}

#[test]
fn youtube_is_used_only_as_the_last_source() {
    let stream = one(r#"{"ytId": "  dQw4w9WgXcQ "}"#);
    assert_eq!(stream.youtube_id_to_resolve(), Some("dQw4w9WgXcQ"));
    assert!(stream.is_selectable(PlaybackSupport::default()));
    let others = [
        Stream { url: Some("https://a.test/v".into()), ..stream.clone() },
        Stream { external_url: Some("https://a.test/v".into()), ..stream.clone() },
        Stream { info_hash: Some(HEX_HASH.into()), ..stream.clone() },
        Stream { client_resolve: Some(ClientResolve::default()), ..stream.clone() },
    ];
    assert!(others.iter().all(|stream| stream.youtube_id_to_resolve().is_none()));
    let blank_url = Stream { url: Some(" ".into()), external_url: Some(String::new()), ..stream };
    assert!(blank_url.youtube_id_to_resolve().is_some());
}

#[test]
fn torrent_links_are_never_playable_urls() {
    let links = [
        format!("torrent://{HEX_HASH}"),
        format!("TORRENT://{HEX_HASH}/0"),
        format!("  torrent://{HEX_HASH}"),
        format!("\nmagnet:?xt=urn:btih:{HEX_HASH}"),
        "torrent://null".to_owned(),
    ];
    for link in &links {
        for stream in [with_url(link), with_external_url(link)] {
            assert!(stream.is_torrent(), "{link}");
            assert_eq!(stream.playable_url(), None, "{link}");
            assert_eq!(stream.external_open_url(), None, "{link}");
        }
    }
    assert!(!with_url("https://a.test/torrent/download.mp4").is_torrent());
}

#[test]
fn external_links_open_outside_the_app() {
    let stream = with_external_url("https://example.com/watch");
    assert_eq!(stream.playable_url(), None);
    assert!(stream.opens_externally());
    let torrent = Stream { url: Some(format!("torrent://{HEX_HASH}")), ..stream };
    assert_eq!(torrent.external_open_url(), Some("https://example.com/watch"));
    assert!(!torrent.opens_externally());
}

#[test]
fn info_hashes_come_from_the_field_or_the_link() {
    let hash = |url: String| with_url(&url).torrent_info_hash().map(str::to_owned);
    assert_eq!(hash(format!("torrent://{HEX_HASH}/3")).as_deref(), Some(HEX_HASH));
    assert_eq!(hash(format!("torrent://{HEX_HASH}?index=2")).as_deref(), Some(HEX_HASH));
    assert_eq!(hash(format!("torrent://{BASE32_HASH}")).as_deref(), Some(BASE32_HASH));
    assert_eq!(hash(format!("magnet:?xt=urn:BTIH:{BASE32_HASH}&dn=Test")).as_deref(), Some(BASE32_HASH));
    assert_eq!(hash("torrent://null".into()), None);
    assert_eq!(hash("torrent://abcdef123456".into()), None);
    assert_eq!(hash("https://a.test/v.mp4".into()), None);
    let dedicated = Stream { info_hash: Some("dedicated".into()), ..with_url(&format!("torrent://{HEX_HASH}")) };
    assert_eq!(dedicated.torrent_info_hash(), Some("dedicated"));
}

#[test]
fn the_file_index_comes_from_the_field_or_the_link() {
    let index = |suffix: &str| with_url(&format!("torrent://{HEX_HASH}{suffix}")).torrent_file_idx();
    assert_eq!(index("/3"), Some(3));
    assert_eq!(index("/2?foo=bar"), Some(2));
    assert_eq!(index(""), None);
    assert_eq!(index("/name.mkv"), None);
    assert_eq!(
        Stream { file_idx: Some(7), ..with_url(&format!("torrent://{HEX_HASH}/3")) }.torrent_file_idx(),
        Some(7)
    );
}

#[test]
fn trackers_are_listed_once() {
    let sources = ["tracker:udp://a", "dht:x", "tracker: udp://a", "tracker:"].map(str::to_owned).to_vec();
    assert_eq!(Stream { sources, ..Stream::default() }.torrent_trackers(), ["udp://a"]);
}

#[test]
fn torrents_are_selectable_only_when_supported() {
    let stream = Stream { addon_id: "addon:x".into(), ..with_url(&format!("torrent://{HEX_HASH}")) };
    let support = |p2p, debrid| PlaybackSupport { p2p, debrid, usenet: false };
    assert!(stream.is_selectable(support(true, false)));
    assert!(stream.is_selectable(support(false, true)));
    assert!(!stream.is_selectable(support(false, false)));
}

#[test]
fn clear_keys_accept_every_shape() {
    let pair = Some(format!("{KID}:{KEY}"));
    let read = |keys: &str| {
        one(&format!(r#"{{"url": "https://a.test/1.mpd", "behaviorHints": {{"clearKeys": {keys}}}}}"#))
            .behavior_hints
            .clear_keys
    };
    assert_eq!(read(&format!(r#"{{"{}": "{KEY}"}}"#, KID.to_uppercase())), pair);
    assert_eq!(
        read(r#"[{"kid": "ABEiM0RVZneImaq7zN3u_w", "k": "_-7dzLuqmYh3ZlVEMyIRAA"}, {"kid": "broken", "k": "x"}]"#),
        pair
    );
    assert_eq!(read(r#""00112233-4455-6677-8899-aabbccddeeff:/+7dzLuqmYh3ZlVEMyIRAA==""#), pair);
    assert_eq!(read(&format!(r#"" {KID}:{KEY} , {KID}:{KEY};nokey ""#)), pair);
    assert_eq!(read(&format!(r#"{{"{KID}": "0011"}}"#)), None);
    assert_eq!(read("42"), None);
    assert_eq!(read("null"), None);
}

#[test]
fn mpv_gets_the_keys_length_quoted() {
    let keys = format!("{KID}={KEY}:{KEY}={KID}");
    let segment = format!("decryption_keys={KID}\\={KEY}\\:{KEY}\\={KID}");
    let (length, segment_length) = (keys.len(), segment.len());
    assert_eq!(
        mpv_options(&format!("{KID}:{KEY},{KEY}:{KID}")),
        format!(
            "cenc_decryption_keys=%{length}%{keys},decryption_keys=%{length}%{keys},\
             seg_format_options=%{segment_length}%{segment}"
        ),
    );
    let single = mpv_options(&format!("{KID}:{KEY}"));
    assert!(single.ends_with(&format!(",cenc_decryption_key={KEY},decryption_key={KEY}")));
}
