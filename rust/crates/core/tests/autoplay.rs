use nuvio_core::autoplay::*;
use nuvio_core::streams::{ClientResolve, DebridCache, DebridCacheState, PlaybackSupport, Stream};

fn stream(addon: &str, name: &str) -> Stream {
    Stream {
        name: Some(name.into()),
        addon_name: addon.into(),
        addon_id: format!("addon:{addon}"),
        ..Stream::default()
    }
}

fn direct(addon: &str, name: &str, binge_group: &str) -> Stream {
    let mut stream = stream(addon, name);
    stream.url = Some("https://example.com/video.mp4".into());
    stream.behavior_hints.binge_group = Some(binge_group.into());
    stream
}

fn debrid(service: &str) -> Stream {
    let client_resolve = ClientResolve {
        r#type: Some("debrid".into()),
        service: Some(service.into()),
        is_cached: Some(true),
        ..ClientResolve::default()
    };
    Stream { client_resolve: Some(client_resolve), ..stream("Comet", "Instant") }
}

fn checking() -> Stream {
    let debrid_cache = DebridCache { provider_id: "premiumize".into(), state: DebridCacheState::Checking };
    Stream { info_hash: Some("hash".into()), debrid_cache: Some(debrid_cache), ..stream("Torrentio", "The Show 1080p") }
}

fn names(names: &[&str]) -> Vec<String> {
    names.iter().map(|name| name.to_string()).collect()
}

fn request(mode: AutoPlayMode, pattern: &str) -> AutoPlayRequest {
    AutoPlayRequest {
        mode,
        regex_pattern: pattern.into(),
        source: AutoPlaySource::AllSources,
        installed_addon_names: names(&["A", "B", "Comet", "Torrentio"]),
        selected_addons: Vec::new(),
        selected_plugins: Vec::new(),
        preferred_binge_group: None,
        binge_group_only: false,
        support: PlaybackSupport { p2p: true, usenet: true, debrid: true },
        active_resolver_id: None,
    }
}

fn first() -> AutoPlayRequest {
    request(AutoPlayMode::FirstStream, "")
}

fn choose(request: &AutoPlayRequest, streams: &[Stream]) -> AutoPlayChoice {
    request.choose(streams, &[])
}

#[test]
fn the_same_release_group_goes_first() {
    let streams = [direct("A", "1080p", "other"), direct("B", "720p", "same")];
    let grouped = |group: &str| AutoPlayRequest { preferred_binge_group: Some(group.into()), ..first() };
    assert_eq!(choose(&grouped("same"), &streams).ready, [1, 0]);
    assert_eq!(choose(&grouped("missing"), &streams).ready, [0, 1]);
    assert_eq!(choose(&grouped("  "), &streams).ready, [0, 1]);
    let only = AutoPlayRequest { binge_group_only: true, mode: AutoPlayMode::Manual, ..grouped("same") };
    assert_eq!(choose(&only, &streams).ready, [1]);
    let manual = AutoPlayRequest { mode: AutoPlayMode::Manual, ..grouped("same") };
    assert!(choose(&manual, &streams).ready.is_empty());
}

#[test]
fn sources_and_selections_limit_the_streams() {
    let streams = [direct("A", "a", "g"), direct("B", "b", "g"), direct("Plugin", "c", "g")];
    let addons = AutoPlayRequest { source: AutoPlaySource::InstalledAddonsOnly, ..first() };
    assert_eq!(choose(&addons, &streams).ready, [0, 1]);
    let plugins = AutoPlayRequest { source: AutoPlaySource::EnabledPluginsOnly, ..first() };
    assert_eq!(choose(&plugins, &streams).ready, [2]);
    let selected = AutoPlayRequest { selected_addons: names(&["B"]), selected_plugins: names(&["Other"]), ..first() };
    assert_eq!(choose(&selected, &streams).ready, [1]);
}

#[test]
fn external_links_are_chosen_only_inside_nuvio() {
    let link = |url: &str| Stream { external_url: Some(url.into()), ..stream("A", "Open") };
    assert!(choose(&first(), &[link("https://example.com/watch")]).ready.is_empty());
    assert_eq!(choose(&first(), &[link("nuvio://tmdb/movie/603")]).ready, [0]);
}

#[test]
fn a_running_debrid_check_is_reported_only_when_nothing_is_ready() {
    let request =
        AutoPlayRequest { active_resolver_id: Some("premiumize".into()), ..request(AutoPlayMode::RegexMatch, "1080p") };
    assert_eq!(choose(&request, &[checking()]), AutoPlayChoice { ready: vec![], has_pending_debrid: true });
    let streams = [checking(), direct("A", "The Show 1080p", "g")];
    assert_eq!(choose(&request, &streams), AutoPlayChoice { ready: vec![1], has_pending_debrid: false });
}

#[test]
fn debrid_streams_must_match_the_active_service() {
    let with_service = |id: &str| AutoPlayRequest { active_resolver_id: Some(id.into()), ..first() };
    assert_eq!(choose(&first(), &[debrid("torbox")]).ready, [0]);
    assert_eq!(choose(&with_service("TorBox"), &[debrid("torbox")]).ready, [0]);
    assert_eq!(choose(&with_service("premiumize"), &[debrid("torbox")]), AutoPlayChoice::default());
}

#[test]
fn broken_usenet_releases_are_skipped() {
    let usenet = Stream { nzb_url: Some("https://indexer.test/1.nzb".into()), ..stream("A", "Usenet") };
    let streams = [usenet, direct("B", "b", "g")];
    assert_eq!(choose(&first(), &streams).ready, [0, 1]);
    assert_eq!(first().choose(&streams, &[0]).ready, [1]);
}

#[test]
fn patterns_with_nested_exclusions_work() {
    let pattern = r"^(?!.*\b(CAM(?!RIP)|TS)\b).*1080p";
    let streams = [direct("A", "Movie 1080p WEB", "g"), direct("A", "Movie 1080p TS", "g")];
    assert_eq!(choose(&request(AutoPlayMode::RegexMatch, pattern), &streams).ready, [0]);
}

#[test]
fn a_dot_stops_at_every_line_break() {
    let request = request(AutoPlayMode::RegexMatch, "^A.*1080p");
    for line_break in ["\n", "\r", "\u{85}", "\u{2028}"] {
        let stream = direct("A", &format!("Movie{line_break}1080p"), "g");
        assert!(choose(&request, &[stream]).ready.is_empty(), "{line_break:?}");
    }
}

#[test]
fn unusable_patterns_choose_nothing() {
    assert_eq!(choose(&request(AutoPlayMode::RegexMatch, "("), &[direct("A", "a", "g")]), AutoPlayChoice::default());
    assert!(is_valid_pattern("1080p|4k"));
    assert!(!is_valid_pattern("1080p("));
    assert!(!is_valid_pattern(".*"));
}

#[test]
fn groups_are_ordered_by_preference_debrid_and_installation() {
    let group =
        |id: &str, name: &str| GroupKey { addon_id: id.into(), addon_name: name.into(), has_direct_debrid: false };
    let groups = [group("p", "Plugin"), group("b", "B"), group("a", "A"), group("debrid:x", "X"), group("s", "Server")];
    let order = order_groups(&groups, &["A".into(), "B".into()], &names(&["s"]));
    assert_eq!(order, [4, 3, 2, 1, 0]);
}
