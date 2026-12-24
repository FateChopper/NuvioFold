use nuvio_core::addons::{AddonCatalog, AddonManifest, normalize_manifest_url, resource_url};
use nuvio_core::catalog::{CatalogPage, Pagination, PosterShape, catalog_url};

const MANIFEST_URL: &str = "https://example.test/config/manifest.json?key=1";

fn manifest(fields: &str) -> AddonManifest {
    let payload = format!(r#"{{"id": "test.addon", "name": "Test", "version": "1.0.0", {fields}}}"#);
    AddonManifest::parse(MANIFEST_URL, &payload).unwrap()
}

fn catalogs(json: &str) -> Vec<AddonCatalog> {
    manifest(&format!(r#""types": ["movie"], "catalogs": {json}"#)).catalogs
}

#[test]
fn resources_inherit_the_manifest_types_and_prefixes() {
    let manifest = manifest(
        r#""types": ["movie", "series"], "idPrefixes": ["tt"],
           "resources": ["catalog", " ", {"name": "stream", "types": ["movie"], "idPrefixes": ["kitsu:"]}]"#,
    );
    assert_eq!(manifest.resources.len(), 2);
    assert!(manifest.supports_resource("catalog", "series", "tt1"));
    assert!(!manifest.supports_resource("catalog", "series", "kitsu:1"));
    assert!(manifest.supports_resource("stream", "movie", "kitsu:1"));
    assert!(!manifest.supports_resource("stream", "series", "kitsu:1"));
    assert!(!manifest.is_tracking_addon());
}

#[test]
fn a_missing_field_is_named() {
    let error = AddonManifest::parse(MANIFEST_URL, r#"{"id": "a", "name": " ", "version": "1"}"#).unwrap_err();
    assert_eq!(error.to_string(), "Manifest is missing \"name\"");
}

#[test]
fn logos_resolve_against_the_manifest() {
    let logo = |logo: &str| manifest(&format!(r#""logo": "{logo}""#)).logo_url.unwrap();
    assert_eq!(logo("https://cdn.test/l.png"), "https://cdn.test/l.png");
    assert_eq!(logo("//cdn.test/l.png"), "https://cdn.test/l.png");
    assert_eq!(logo("/l.png"), "https://example.test/l.png");
    assert_eq!(logo("l.png"), "https://example.test/config/l.png");
}

#[test]
fn parses_show_in_home_extra_required_and_extra_defaults() {
    let catalogs = catalogs(
        r#"[
          {"type": "movie", "id": "by-genre", "showInHome": true, "extraRequired": ["genre"],
           "extra": [{"name": "genre", "options": ["Action"], "isRequired": true, "default": "Action"}]},
          {"type": "movie", "id": "by-year", "showInHome": false,
           "extra": [{"name": "year", "isRequired": true, "default": 2025}]},
          {"type": "movie", "id": "plain", "name": "Plain",
           "extra": [{"name": "genre", "default": " "}, {"name": "skip", "default": {"x": 1}},
                     {"name": "year", "default": false}, {"name": "rating", "default": null}]}
        ]"#,
    );
    assert_eq!(catalogs[0].name, "by-genre");
    assert_eq!(catalogs[0].show_in_home, Some(true));
    assert_eq!(catalogs[0].extra_required, ["genre"]);
    assert_eq!(catalogs[0].required_genre_default(), Some("Action"));
    assert_eq!(catalogs[1].show_in_home, Some(false));
    assert_eq!(catalogs[1].extra[0].default_value.as_deref(), Some("2025"));
    assert_eq!(catalogs[2].show_in_home, None);
    assert!(catalogs[2].extra.iter().all(|extra| extra.default_value.is_none()));
    assert!(catalogs[2].supports_pagination());
}

#[test]
fn malformed_extra_required_entries_are_ignored() {
    let catalogs = catalogs(
        r#"[{"type": "movie", "id": "odd", "extraRequired": [{"name": "genre"}, true, 1, null, "genre", " "]}]"#,
    );
    assert_eq!(catalogs[0].extra_required, ["genre"]);
}

#[test]
fn home_shows_only_catalogs_it_can_request() {
    let shown: Vec<bool> = catalogs(
        r#"[
          {"type": "movie", "id": "open"},
          {"type": "movie", "id": "search", "showInHome": true, "extraRequired": ["Search"]},
          {"type": "movie", "id": "hidden", "showInHome": false},
          {"type": "movie", "id": "genre", "extraRequired": ["genre"]},
          {"type": "movie", "id": "genre-default", "extraRequired": ["genre"],
           "extra": [{"name": "genre", "default": "Action"}]},
          {"type": "movie", "id": "year", "extraRequired": ["year"]}
        ]"#,
    )
    .iter()
    .map(AddonCatalog::shows_on_home)
    .collect();
    assert_eq!(shown, [true, false, false, false, true, false]);
}

#[test]
fn manifest_urls_are_normalized() {
    let normalize = |input| normalize_manifest_url(input);
    assert_eq!(normalize(" stremio://a.test/x/ ").as_deref(), Some("https://a.test/x/manifest.json"));
    assert_eq!(normalize("a.test/manifest.json?k=1#top").as_deref(), Some("https://a.test/manifest.json?k=1"));
    assert_eq!(normalize("http://a.test").as_deref(), Some("http://a.test/manifest.json"));
    assert_eq!(normalize("  "), None);
}

#[test]
fn resource_urls_keep_the_manifest_query() {
    assert_eq!(
        resource_url(MANIFEST_URL, "stream", "series", "tt1:1:2", None),
        "https://example.test/config/stream/series/tt1%3A1%3A2.json?key=1",
    );
    assert_eq!(
        catalog_url("https://a.test/manifest.json", "movie", "top", Some("Sci-Fi & Fantasy"), Some("é"), Some(100)),
        "https://a.test/catalog/movie/top/search=%C3%A9&genre=Sci-Fi%20%26%20Fantasy&skip=100.json",
    );
    assert_eq!(
        catalog_url("https://a.test/manifest.json", "movie", "top", None, Some(" "), Some(0)),
        "https://a.test/catalog/movie/top.json",
    );
}

#[test]
fn catalog_pages_drop_incomplete_and_repeated_items() {
    let payload = r#"{"metas": [
        {"id": "tt1", "type": "movie", "name": "One", "posterShape": "LANDSCAPE", "landscapePoster": "l.jpg", "runtime": " "},
        {"id": "tt1", "type": "movie", "name": "One again"},
        {"id": "tt1", "type": "series", "name": "Same id, other type", "imdbRating": 8.0},
        {"id": "tt2", "type": "movie", "name": ""},
        null
    ]}"#;
    let page = CatalogPage::parse(payload, None).unwrap();
    assert_eq!(page.raw_item_count, 5);
    assert_eq!(page.items.len(), 2);
    assert_eq!(page.items[0].poster_shape, PosterShape::Landscape);
    assert_eq!(page.items[0].banner.as_deref(), Some("l.jpg"));
    assert_eq!(page.items[0].runtime, None);
    assert_eq!(page.items[1].imdb_rating.as_deref(), Some("8.0"));
    assert_eq!(CatalogPage::parse(payload, Some(1)).unwrap().items.len(), 1);
}

#[test]
fn paging_gives_up_after_three_pages_without_new_items() {
    let first = Pagination::default().after_page(0, 100, true);
    assert_eq!(first.next_skip, Some(100));
    let repeated = first.after_page(100, 100, false).after_page(200, 100, false);
    assert_eq!(repeated.next_skip, Some(300));
    assert_eq!(repeated.after_page(300, 100, false).next_skip, None);
    assert_eq!(first.after_page(100, 0, false).next_skip, None);
}
