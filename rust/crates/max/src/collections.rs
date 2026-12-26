//! The collections every Home has, the same as in the phone app: genres, moods, decades and more.
//!
//! Add-ons that sort their catalogs by genre fill the genres and moods. The rest needs a TMDB key.

use std::sync::OnceLock;

use nuvio_core::addons::AddonCatalog;

use crate::sources::{CatalogRequest, Source};
use crate::tmdb;

/// Where a list of titles is read from.
#[derive(Debug, Clone, PartialEq)]
pub enum List {
    AddOn(CatalogRequest),
    Tmdb(tmdb::List),
    /// Titles about a word, such as "christmas". TMDB is asked for its number first.
    Keyword(&'static str, tmdb::List),
    /// Titles that are known already, such as the videos of a download.
    Known(Vec<crate::titles::Title>),
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Tile {
    Poster,
    Wide,
    Square,
}

#[derive(Debug, Clone, Copy)]
enum Query {
    /// Genre names of add-ons, TMDB's numbers for films and series, and whether TMDB mixes them better.
    Genres(&'static [&'static str], &'static str, Option<&'static str>, bool),
    Popular(&'static str),
    New(&'static str),
    Soon,
    Best,
    /// A word, genres, and the year it has to be older than.
    About(Option<&'static str>, Option<&'static str>, Option<i32>),
    Years(Option<i32>, i32),
    Company(i32),
    Network(i32),
    Franchise(i32),
}

pub struct Folder {
    pub id: &'static str,
    pub title: &'static str,
    query: Query,
}

pub struct Collection {
    pub id: &'static str,
    /// The name as the shelf shows it: a strong word and a light one.
    pub name: (&'static str, &'static str),
    pub tile: Tile,
    pub folders: &'static [Folder],
    /// The days, as month * 100 + day, on which it is there.
    season: Option<(u32, u32)>,
}

const fn folder(id: &'static str, title: &'static str, query: Query) -> Folder {
    Folder { id, title, query }
}

const fn genre(
    id: &'static str,
    title: &'static str,
    names: &'static [&'static str],
    film: &'static str,
    series: Option<&'static str>,
) -> Folder {
    folder(id, title, Query::Genres(names, film, series, false))
}

const fn mood(
    id: &'static str,
    title: &'static str,
    names: &'static [&'static str],
    film: &'static str,
    series: Option<&'static str>,
) -> Folder {
    folder(id, title, Query::Genres(names, film, series, true))
}

const fn collection(
    id: &'static str,
    name: (&'static str, &'static str),
    tile: Tile,
    folders: &'static [Folder],
) -> Collection {
    Collection { id, name, tile, folders, season: None }
}

const fn seasonal(
    id: &'static str,
    name: (&'static str, &'static str),
    days: (u32, u32),
    folders: &'static [Folder],
) -> Collection {
    Collection { id, name, tile: Tile::Wide, folders, season: Some(days) }
}

pub static ALL: &[Collection] = &[
    collection(
        "trending",
        ("Trending", "now"),
        Tile::Wide,
        &[
            folder("trending-movies", "Trending films", Query::Popular("movie")),
            folder("trending-series", "Trending series", Query::Popular("series")),
            folder("trending-new-movies", "New films", Query::New("movie")),
            folder("trending-new-series", "New series", Query::New("series")),
            folder("trending-soon", "Coming soon", Query::Soon),
            folder("trending-best", "Best of the year", Query::Best),
        ],
    ),
    seasonal(
        "season-christmas",
        ("Christmas", "time"),
        (1201, 1231),
        &[
            folder("season-christmas-movies", "Christmas films", Query::About(Some("christmas"), None, None)),
            folder(
                "season-christmas-family",
                "Christmas with the family",
                Query::About(Some("christmas"), Some("10751"), None),
            ),
            folder(
                "season-christmas-romance",
                "Snowed in together",
                Query::About(Some("christmas"), Some("10749"), None),
            ),
            folder(
                "season-christmas-classics",
                "Christmas classics",
                Query::About(Some("christmas"), None, Some(1990)),
            ),
            mood(
                "season-christmas-together",
                "For everyone on the sofa",
                &["Family", "Animation"],
                "10751,16",
                Some("10751"),
            ),
            mood("season-christmas-fire", "By the fire", &["Romance", "Comedy"], "10749,35", None),
            mood("season-christmas-magic", "A little magic", &["Fantasy", "Adventure"], "14,10751", None),
        ],
    ),
    seasonal(
        "season-valentine",
        ("Valentine's", "day"),
        (201, 214),
        &[
            mood("season-valentine-romance", "Love stories", &["Romance"], "10749", None),
            mood("season-valentine-comedy", "Romantic comedies", &["Romance", "Comedy"], "10749,35", None),
            mood("season-valentine-drama", "Big feelings", &["Romance", "Drama"], "10749,18", None),
            folder("season-valentine-classics", "Old romances", Query::About(None, Some("10749"), Some(1990))),
        ],
    ),
    seasonal(
        "season-awards",
        ("Awards", "season"),
        (101, 315),
        &[
            folder("season-awards-best", "Best of the year", Query::Best),
            mood("season-awards-drama", "Great dramas", &["Drama"], "18", Some("18")),
            mood("season-awards-true", "True stories", &["Biography", "History"], "36,18", None),
            mood("season-awards-documentary", "Documentaries", &["Documentary"], "99", Some("99")),
        ],
    ),
    seasonal(
        "season-blockbusters",
        ("Summer", "blockbusters"),
        (601, 831),
        &[
            mood("season-blockbusters-action", "Explosions", &["Action", "Adventure"], "28,12", Some("10759")),
            mood("season-blockbusters-space", "To the stars", &["Sci-Fi"], "878,12", Some("10765")),
            mood(
                "season-blockbusters-family",
                "For the whole family",
                &["Family", "Animation"],
                "10751,12",
                Some("10751"),
            ),
            mood("season-blockbusters-laughs", "Summer laughs", &["Comedy", "Action"], "35,28", None),
        ],
    ),
    seasonal(
        "season-halloween",
        ("Halloween", "nights"),
        (1001, 1031),
        &[
            folder("season-halloween-movies", "Halloween films", Query::About(Some("halloween"), None, None)),
            mood("season-halloween-horror", "Pure horror", &["Horror"], "27", None),
            folder(
                "season-halloween-family",
                "Spooky, not scary",
                Query::About(Some("halloween"), Some("10751"), None),
            ),
            mood("season-halloween-mystery", "Dark mysteries", &["Mystery", "Thriller"], "9648,27", Some("9648")),
            folder("season-halloween-classics", "Old monsters", Query::About(None, Some("27"), Some(1990))),
        ],
    ),
    collection(
        "genres",
        ("Genres", ""),
        Tile::Poster,
        &[
            genre("genre-action", "Action", &["Action"], "28", Some("10759")),
            genre("genre-comedy", "Comedy", &["Comedy"], "35", Some("35")),
            genre("genre-scifi", "Sci-Fi", &["Sci-Fi"], "878", Some("10765")),
            genre("genre-thriller", "Thriller", &["Thriller"], "53", None),
            genre("genre-drama", "Drama", &["Drama"], "18", Some("18")),
            genre("genre-animation", "Animation", &["Animation"], "16", Some("16")),
            genre("genre-horror", "Horror", &["Horror"], "27", None),
            genre("genre-romance", "Romance", &["Romance"], "10749", None),
            genre("genre-adventure", "Adventure", &["Adventure"], "12", Some("10759")),
            genre("genre-crime", "Crime", &["Crime"], "80", Some("80")),
            genre("genre-fantasy", "Fantasy", &["Fantasy"], "14", Some("10765")),
            genre("genre-mystery", "Mystery", &["Mystery"], "9648", Some("9648")),
            genre("genre-family", "Family", &["Family"], "10751", Some("10751")),
            genre("genre-documentary", "Documentary", &["Documentary"], "99", Some("99")),
            genre("genre-war", "War", &["War"], "10752", Some("10768")),
            genre("genre-western", "Western", &["Western"], "37", Some("37")),
        ],
    ),
    collection(
        "moods",
        ("In the mood", "for"),
        Tile::Wide,
        &[
            mood("mood-feel-good", "Feeling good", &["Comedy", "Family"], "35,10751", Some("35,10751")),
            mood("mood-edge", "Edge of your seat", &["Thriller", "Action"], "53,28", Some("80,9648")),
            mood("mood-mind", "Mind-bending", &["Sci-Fi", "Mystery"], "878,9648", Some("10765,9648")),
            mood("mood-date", "Date night", &["Romance", "Comedy"], "10749,35", None),
            mood("mood-scare", "A good scare", &["Horror", "Thriller"], "27,53", None),
            mood("mood-epic", "Epic journeys", &["Adventure", "Fantasy"], "12,14", Some("10759,10765")),
            mood("mood-cry", "A good cry", &["Drama", "Romance"], "18,10749", None),
            mood("mood-true", "True stories", &["Biography", "Documentary", "History"], "36,18", Some("99")),
        ],
    ),
    collection(
        "decades",
        ("Through", "the decades"),
        Tile::Square,
        &[
            folder("decade-2020", "2020s", Query::Years(Some(2020), 2029)),
            folder("decade-2010", "2010s", Query::Years(Some(2010), 2019)),
            folder("decade-2000", "2000s", Query::Years(Some(2000), 2009)),
            folder("decade-1990", "1990s", Query::Years(Some(1990), 1999)),
            folder("decade-1980", "1980s", Query::Years(Some(1980), 1989)),
            folder("decade-1970", "1970s", Query::Years(Some(1970), 1979)),
            folder("decade-classics", "Classics", Query::Years(None, 1969)),
        ],
    ),
    collection(
        "studios",
        ("Studios", "and networks"),
        Tile::Wide,
        &[
            folder("studio-420", "Marvel Studios", Query::Company(420)),
            folder("studio-3", "Pixar", Query::Company(3)),
            folder("studio-41077", "A24", Query::Company(41077)),
            folder("network-49", "HBO", Query::Network(49)),
            folder("studio-10342", "Studio Ghibli", Query::Company(10342)),
            folder("studio-174", "Warner Bros.", Query::Company(174)),
            folder("network-213", "Netflix", Query::Network(213)),
            folder("studio-2", "Walt Disney Pictures", Query::Company(2)),
            folder("studio-33", "Universal", Query::Company(33)),
            folder("network-2552", "Apple TV+", Query::Network(2552)),
            folder("studio-1", "Lucasfilm", Query::Company(1)),
        ],
    ),
    collection(
        "franchises",
        ("Franchises", ""),
        Tile::Poster,
        &[
            folder("franchise-10", "Star Wars", Query::Franchise(10)),
            folder("franchise-119", "The Lord of the Rings", Query::Franchise(119)),
            folder("franchise-1241", "Harry Potter", Query::Franchise(1241)),
            folder("franchise-726871", "Dune", Query::Franchise(726_871)),
            folder("franchise-86311", "The Avengers", Query::Franchise(86311)),
            folder("franchise-263", "The Dark Knight", Query::Franchise(263)),
            folder("franchise-2344", "The Matrix", Query::Franchise(2344)),
            folder("franchise-328", "Jurassic Park", Query::Franchise(328)),
            folder("franchise-645", "James Bond", Query::Franchise(645)),
            folder("franchise-404609", "John Wick", Query::Franchise(404_609)),
            folder("franchise-87359", "Mission: Impossible", Query::Franchise(87359)),
            folder("franchise-9485", "Fast & Furious", Query::Franchise(9485)),
            folder("franchise-84", "Indiana Jones", Query::Franchise(84)),
            folder("franchise-264", "Back to the Future", Query::Franchise(264)),
            folder("franchise-8091", "Alien", Query::Franchise(8091)),
            folder("franchise-10194", "Toy Story", Query::Franchise(10194)),
        ],
    ),
];

/// The folders of the genres.
pub fn genres() -> &'static [Folder] {
    ALL.iter().find(|collection| collection.id == "genres").map_or(&[], |collection| collection.folders)
}

/// The drawing of a folder's cover.
pub fn cover(id: &str) -> Option<&'static str> {
    static COVERS: OnceLock<Vec<(&str, &str)>> = OnceLock::new();
    let covers = COVERS
        .get_or_init(|| include_str!("../ui/tiles.txt").lines().filter_map(|line| line.split_once('\t')).collect());
    covers.iter().find(|(known, _)| *known == id).map(|(_, drawing)| *drawing)
}

impl Collection {
    pub fn is_on(&self, today: &str) -> bool {
        let number =
            |range: std::ops::Range<usize>| today.get(range).and_then(|part| part.parse::<u32>().ok()).unwrap_or(0);
        let day = number(5..7) * 100 + number(8..10);
        self.season.is_none_or(|(from, to)| (from..=to).contains(&day))
    }

    /// The folders that something can fill now.
    pub fn filled(&self, sources: &[Source], tmdb: bool, today: &str) -> Vec<&'static Folder> {
        self.folders.iter().filter(|folder| !folder.lists(sources, tmdb, today).is_empty()).collect()
    }
}

fn discover(media: &'static str, filters: Vec<(&'static str, String)>) -> tmdb::List {
    tmdb::List { media, path: format!("/discover/{media}"), filters }
}

const FILMS: &str = "Films";
const SERIES: &str = "Series";

impl Folder {
    /// The names add-ons have for what is in it. Empty for all but the genres.
    pub fn genres(&self) -> &'static [&'static str] {
        if let Query::Genres(names, ..) = self.query { names } else { &[] }
    }

    /// The lists in this folder with their names. Empty when nothing can fill it.
    pub fn lists(&self, sources: &[Source], tmdb: bool, today: &str) -> Vec<(String, List)> {
        let year: i32 = today.get(..4).and_then(|year| year.parse().ok()).unwrap_or(2026);
        let of = |media: &'static str| if media == "tv" { SERIES } else { FILMS };
        let ask = |media: &'static str, filters: Vec<(&'static str, String)>| {
            (of(media).to_owned(), List::Tmdb(discover(media, filters)))
        };
        let dates = |media: &str| {
            if media == "tv" {
                ("first_air_date.gte", "first_air_date.lte")
            } else {
                ("primary_release_date.gte", "primary_release_date.lte")
            }
        };
        let between = |media: &'static str, from: String, to: String| {
            let (gte, lte) = dates(media);
            vec![(gte, from), (lte, to)]
        };
        match self.query {
            Query::Genres(names, film, series, mixes) => {
                let found = by_genre(sources, names);
                if !tmdb || (!mixes && !found.is_empty()) {
                    return found;
                }
                let filters = |genres: &str| {
                    vec![
                        ("with_genres", genres.to_owned()),
                        ("vote_count.gte", if mixes { "200" } else { "50" }.into()),
                    ]
                };
                let mut lists = vec![ask("movie", filters(film))];
                lists.extend(series.map(|genres| ask("tv", filters(genres))));
                lists
            }
            Query::Popular(kind) if tmdb => {
                let media = if kind == "series" { "tv" } else { "movie" };
                vec![(
                    of(media).into(),
                    List::Tmdb(tmdb::List { media, path: format!("/trending/{media}/week"), filters: Vec::new() }),
                )]
            }
            Query::Popular(kind) => popular(sources, kind).into_iter().collect(),
            Query::New(kind) if tmdb => {
                let media = if kind == "series" { "tv" } else { "movie" };
                vec![ask(media, between(media, shift_day(today, -60), today.into()))]
            }
            Query::New(kind) => newest(sources, kind, &year.to_string()).into_iter().collect(),
            Query::Soon if tmdb => ["movie", "tv"]
                .map(|media| ask(media, between(media, shift_day(today, 1), shift_day(today, 120))))
                .into(),
            Query::Best if tmdb => {
                // Until April little of the new year is out.
                let year = if today.get(5..7).is_some_and(|month| month <= "03") { year - 1 } else { year };
                ["movie", "tv"]
                    .map(|media| {
                        let mut filters = between(media, format!("{year}-01-01"), format!("{year}-12-31"));
                        filters.extend([("sort_by", "vote_average.desc".into()), ("vote_count.gte", "200".into())]);
                        ask(media, filters)
                    })
                    .into()
            }
            Query::About(word, genres, before) if tmdb => {
                let mut filters: Vec<(&'static str, String)> = Vec::new();
                filters.extend(genres.map(|genres| ("with_genres", genres.to_owned())));
                filters.extend(before.map(|year| ("primary_release_date.lte", format!("{}-12-31", year - 1))));
                let list = discover("movie", filters);
                vec![(
                    FILMS.into(),
                    word.map_or_else(|| List::Tmdb(list.clone()), |word| List::Keyword(word, list.clone())),
                )]
            }
            Query::Years(from, to) if tmdb => ["movie", "tv"]
                .map(|media| {
                    let mut filters = between(media, format!("{}-01-01", from.unwrap_or(1900)), format!("{to}-12-31"));
                    filters.push(("vote_count.gte", "300".into()));
                    ask(media, filters)
                })
                .into(),
            Query::Company(id) if tmdb => vec![ask("movie", vec![("with_companies", id.to_string())])],
            Query::Network(id) if tmdb => vec![ask("tv", vec![("with_networks", id.to_string())])],
            Query::Franchise(id) if tmdb => {
                vec![(
                    FILMS.into(),
                    List::Tmdb(tmdb::List { media: "movie", path: format!("/collection/{id}"), filters: Vec::new() }),
                )]
            }
            _ => Vec::new(),
        }
    }
}

fn shift_day(day: &str, by: i64) -> String {
    chrono::NaiveDate::parse_from_str(day, "%Y-%m-%d")
        .map(|day| (day + chrono::Duration::days(by)).format("%Y-%m-%d").to_string())
        .unwrap_or_default()
}

/// Other names add-ons use for a genre.
fn aliases(name: &str) -> &'static [&'static str] {
    match name {
        "Action" | "Adventure" => &["Action & Adventure"],
        "Sci-Fi" => &["Science Fiction", "SciFi", "Sci-Fi & Fantasy"],
        "Fantasy" => &["Sci-Fi & Fantasy"],
        "War" => &["War & Politics"],
        "Biography" => &["Biographical"],
        _ => &[],
    }
}

fn request(source: &Source, catalog: &AddonCatalog, genre: Option<String>) -> List {
    List::AddOn(CatalogRequest {
        addon: source.manifest.transport_url.clone(),
        kind: catalog.r#type.clone(),
        id: catalog.id.clone(),
        name: catalog.name.clone(),
        genre,
    })
}

fn catalogs(sources: &[Source]) -> impl Iterator<Item = (&Source, &AddonCatalog)> {
    let decent = sources.iter().filter(|source| !source.manifest.behavior_hints.adult);
    decent.flat_map(|source| source.manifest.catalogs.iter().map(move |catalog| (source, catalog)))
}

fn needs(catalog: &AddonCatalog, except: &str) -> bool {
    let named = catalog.extra.iter().filter(|extra| extra.is_required).map(|extra| &extra.name);
    named.chain(&catalog.extra_required).any(|name| name != except)
}

/// The option a catalog has for a genre.
fn option(catalog: &AddonCatalog, name: &str) -> Option<String> {
    let options = || {
        catalog.extra.iter().filter(|extra| extra.name.eq_ignore_ascii_case("genre")).flat_map(|extra| &extra.options)
    };
    std::iter::once(&name)
        .chain(aliases(name))
        .find_map(|name| options().find(|option| option.trim().eq_ignore_ascii_case(name)).cloned())
}

/// A catalog of this kind that can list one genre.
pub fn with_genre(sources: &[Source], kind: &str, name: &str) -> Option<List> {
    catalogs(sources)
        .filter(|(_, catalog)| catalog.r#type == kind && !needs(catalog, "genre"))
        .find_map(|(source, catalog)| Some(request(source, catalog, Some(option(catalog, name)?))))
}

pub fn by_genre(sources: &[Source], names: &[&str]) -> Vec<(String, List)> {
    let mut lists = Vec::new();
    for name in names {
        for (kind, label) in [("movie", FILMS), ("series", SERIES)] {
            if let Some(list) = with_genre(sources, kind, name) {
                let label = if names.len() > 1 { format!("{name} {}", label.to_lowercase()) } else { label.to_owned() };
                lists.push((label, list));
            }
        }
    }
    lists
}

fn words(catalog: &AddonCatalog) -> Vec<String> {
    let text = format!("{} {}", catalog.id, catalog.name).to_lowercase();
    text.split(|letter: char| !letter.is_ascii_lowercase()).map(str::to_owned).collect()
}

fn label(kind: &str) -> String {
    if kind == "series" { SERIES } else { FILMS }.to_owned()
}

pub fn popular(sources: &[Source], kind: &str) -> Option<(String, List)> {
    ["trending", "popular", "top"].iter().find_map(|word| {
        let (source, catalog) = catalogs(sources).find(|(_, catalog)| {
            catalog.r#type == kind && !needs(catalog, "") && words(catalog).iter().any(|known| known == word)
        })?;
        Some((label(kind), request(source, catalog, None)))
    })
}

fn newest(sources: &[Source], kind: &str, year: &str) -> Option<(String, List)> {
    let by_year = with_genre(sources, kind, year);
    let list = by_year.or_else(|| {
        let (source, catalog) = catalogs(sources).find(|(_, catalog)| {
            catalog.r#type == kind
                && !needs(catalog, "")
                && words(catalog).iter().any(|word| word == "new" || word == "latest")
        })?;
        Some(request(source, catalog, None))
    })?;
    Some((label(kind), list))
}

#[cfg(test)]
mod tests {
    use super::*;
    use nuvio_core::addons::AddonManifest;

    fn folder_by_id(id: &str) -> Option<&'static Folder> {
        ALL.iter().flat_map(|collection| collection.folders).find(|folder| folder.id == id)
    }

    fn cinemeta() -> Vec<Source> {
        let manifest = r#"{"id":"c","name":"C","version":"1","resources":["catalog"],"types":["movie","series"],"catalogs":[
            {"type":"movie","id":"top","name":"Popular","extra":[{"name":"genre","options":["Action","Family","Comedy"]},{"name":"skip"}]},
            {"type":"series","id":"top","name":"Popular","extra":[{"name":"genre","options":["Action","Comedy"]}]},
            {"type":"movie","id":"year","name":"New","extra":[{"name":"genre","options":["2026","2025"],"isRequired":true}]}]}"#;
        vec![Source { manifest: AddonManifest::parse("https://a.test/manifest.json", manifest).unwrap() }]
    }

    #[test]
    fn add_ons_fill_genres_and_a_key_fills_the_rest() {
        let filled = |id: &str, tmdb: bool| {
            let collection = ALL.iter().find(|collection| collection.id == id).unwrap();
            collection.filled(&cinemeta(), tmdb, "2026-12-25").iter().map(|folder| folder.title).collect::<Vec<_>>()
        };
        assert_eq!(filled("genres", false), ["Action", "Comedy", "Family"]);
        assert_eq!(filled("trending", false), ["Trending films", "Trending series", "New films"]);
        assert!(filled("studios", false).is_empty());
        assert_eq!(filled("studios", true).len(), 11);
        let new = folder_by_id("trending-new-movies").unwrap().lists(&cinemeta(), false, "2026-12-25");
        assert!(matches!(&new[0].1, List::AddOn(request) if request.genre.as_deref() == Some("2026")));
    }

    #[test]
    fn seasons_come_and_go() {
        let christmas = ALL.iter().find(|collection| collection.id == "season-christmas").unwrap();
        assert!(christmas.is_on("2026-12-25") && !christmas.is_on("2026-06-25"));
    }

    #[test]
    fn every_folder_has_a_cover() {
        for folder in ALL.iter().flat_map(|collection| collection.folders) {
            assert!(cover(folder.id).is_some(), "{} has no cover", folder.id);
        }
    }
}
