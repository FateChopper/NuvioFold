//! What to ask for AI search, and what the answers mean.

use crate::sources::{CatalogRequest, Source};
use crate::titles::Title;

const MOST_IDEAS: usize = 8;
const MOST_PICKS: usize = 5;
/// The model has room for so many titles next to its instructions: one takes about 45 tokens.
const MOST_NEW: usize = 40;
const LONGEST_ABOUT: usize = 110;
const MOST_PAGES: usize = 16;

/// The example matters: without it a small model invents its own form, and misses films that it does know. So does
/// the title in front: when it has to say "movie" or "series" first, it goes on with one of that kind.
pub const INSTRUCTIONS: &str = "\
You know films and TV series well. The user describes a plot, a mood, people or a scene. First work out which famous \
title they most likely mean, and put it first. Then add other well-known titles that fit. Give 3 to 8 different \
titles, never the same one twice. Use the original release's English title. Write only lines in this form:
title | year | type | reason
type is movie or series. The reason is under 12 words, without spoilers. If the user asks for new releases, write \
only: none

Example:
Request: astronaut left behind on another planet
The Martian | 2015 | movie | An astronaut must survive alone on Mars.
Interstellar | 2014 | movie | Astronauts get stranded on distant planets.
Lost in Space | 2018 | series | A family is stranded on an alien planet.";

pub const PICK_INSTRUCTIONS: &str = "\
You recommend films and TV series that just came out. You get a request and a numbered list of new titles. Pick up to \
5 titles from the list that clearly fit the request, best first. Leave out weak fits. Write only lines in this form:
number | title | reason
Copy the number and the title from the list. The reason is under 12 words, without spoilers. If none fit, write only: \
none

Example:
7 | Winter Lights | A warm family story set in the snow.";

/// The model knows far more titles when it is asked in English.
pub const IN_ENGLISH: &str = "\
Translate the request about films or TV series into English. Write only the translation, nothing else. If it is in \
English already, repeat it.";

/// A title the model came up with.
#[derive(Debug, Clone, PartialEq)]
pub struct Idea {
    pub title: String,
    pub year: i32,
    pub series: bool,
    pub reason: String,
}

/// A title that is in an add-on, and why the model chose it.
#[derive(Debug, Clone, PartialEq)]
pub struct Found {
    pub title: Title,
    pub reason: String,
}

pub fn question(request: &str) -> String {
    format!("Request: {request}")
}

/// The model doesn't need to know these titles: each comes with its genres and description.
pub fn pick_question(request: &str, titles: &[Title]) -> String {
    let list: Vec<String> = titles
        .iter()
        .enumerate()
        .map(|(at, title)| {
            let kind = if title.kind == "movie" { "movie" } else { "series" };
            let about: String = title.overview.split_whitespace().collect::<Vec<_>>().join(" ");
            let about: String = about.chars().take(LONGEST_ABOUT).collect();
            let genres = title.genres.iter().take(3).cloned().collect::<Vec<_>>().join(", ");
            let year = year(&title.year).map(|year| format!("{year}, ")).unwrap_or_default();
            format!("{}. {} ({year}{kind}) {genres}. {about}", at + 1, title.name)
        })
        .collect();
    format!("Request: {request}\n\nNew titles:\n{}", list.join("\n"))
}

/// Takes the lines of an answer, until there are enough of them or the model repeats itself. Small ones do that
/// without end.
pub struct Lines<T> {
    rest: String,
    seen: Vec<T>,
    most: usize,
    repeats: usize,
}

impl Lines<(String, i32, bool)> {
    pub fn ideas() -> Self {
        Self::new(MOST_IDEAS)
    }
}

impl Lines<String> {
    pub fn picks() -> Self {
        Self::new(MOST_PICKS)
    }
}

impl<T: PartialEq> Lines<T> {
    fn new(most: usize) -> Self {
        Self { rest: String::new(), seen: Vec::new(), most, repeats: 0 }
    }

    /// Hands every line that is complete to `read`, and what it makes of it to `tell`, once each. False when that is
    /// enough.
    pub fn add<R>(
        &mut self,
        piece: &str,
        read: impl Fn(&str) -> Option<R>,
        key: impl Fn(&R) -> T,
        mut tell: impl FnMut(R),
    ) -> bool {
        self.rest += piece;
        while let Some((line, rest)) = self.rest.split_once('\n') {
            let (found, rest) = (read(line), rest.to_owned());
            self.rest = rest;
            let Some(found) = found else { continue };
            let key = key(&found);
            if self.seen.contains(&key) {
                self.repeats += 1;
            } else {
                self.seen.push(key);
                tell(found);
            }
            if self.seen.len() == self.most || self.repeats == 2 {
                return false;
            }
        }
        true
    }
}

pub fn idea_key(idea: &Idea) -> (String, i32, bool) {
    (plain(&idea.title), idea.year, idea.series)
}

/// Reads "title | year | type | reason", or with the type in front. None for a line without that form, such as an introduction.
pub fn idea(line: &str) -> Option<Idea> {
    let line = line.replace("**", "");
    let fields: Vec<&str> = unlisted(line.trim()).trim().trim_matches('|').split('|').map(str::trim).collect();
    let kind = |field: &str| match field.to_lowercase().as_str() {
        "movie" | "film" => Some(false),
        "series" | "tv series" | "show" | "tv show" => Some(true),
        _ => None,
    };
    let (title, date, series, rest) = match fields[..] {
        [title, date, series, ref rest @ ..] if kind(series).is_some() => (title, date, kind(series)?, rest),
        [series, title, date, ref rest @ ..] => (title, date, kind(series)?, rest),
        _ => return None,
    };
    let (title, year) = (title.trim_matches(['"', '“', '”']), year(date)?);
    let reason = rest.first().copied().unwrap_or_default();
    (!title.is_empty()).then(|| Idea { title: title.to_owned(), year, series, reason: reason.to_owned() })
}

/// Without the "- " or "1. " in front.
fn unlisted(line: &str) -> &str {
    let digits = line.trim_start_matches(|letter: char| letter.is_ascii_digit());
    let rest =
        if digits.len() < line.len() { digits.strip_prefix(['.', ')']) } else { line.strip_prefix(['-', '*', '•']) };
    rest.filter(|rest| rest.starts_with(char::is_whitespace)).unwrap_or(line)
}

/// Reads "number | title | reason". The title wins over the number, which small models sometimes get wrong.
pub fn pick(line: &str, titles: &[Title]) -> Option<Found> {
    let line = line.replace("**", "");
    let (number, rest) = line.split_once('|')?;
    let number = number.trim_start_matches(|letter: char| !letter.is_alphanumeric());
    let number: String = number.chars().take_while(char::is_ascii_digit).collect();
    let number: usize = number.parse().ok().filter(|number| *number < 1000)?;
    let fields: Vec<&str> = rest.trim().trim_matches('|').split('|').map(str::trim).collect();
    let title = match fields[..] {
        [_] => titles.get(number.checked_sub(1)?),
        _ => titles.iter().find(|title| plain(&title.name) == plain(fields[0])),
    }?;
    Some(Found { title: title.clone(), reason: fields.last()?.to_string() })
}

/// The title among those an add-on found that is this idea. None when only similar ones came back.
pub fn best_match(idea: &Idea, found: &[Title]) -> Option<Title> {
    let wanted = plain(&idea.title);
    if wanted.is_empty() {
        return None;
    }
    let off = |title: &Title| year(&title.year).map_or(0, |year| (year - idea.year).abs());
    // The same name says much, and a small model is often a little off on years.
    let named: Vec<&Title> = found.iter().filter(|title| plain(&title.name) == wanted).collect();
    let same = named.iter().copied().filter(|title| off(title) <= 3).min_by_key(|title| off(title));
    // Sometimes it is far off. Then the name has to be the only one like it.
    let only = || match named[..] {
        [title] if (title.kind != "movie") == idea.series => Some(title),
        _ => None,
    };
    // Catalogs often add or drop a subtitle ("Part One"). Only trust that when the year is known to match.
    let near = || {
        found.iter().find(|title| {
            let name = plain(&title.name);
            year(&title.year).is_some()
                && off(title) <= 1
                && (name.starts_with(&format!("{wanted} ")) || wanted.starts_with(&format!("{name} ")))
        })
    };
    same.or_else(near).or_else(only).cloned()
}

/// In small letters, without punctuation or a leading article, so that small differences in spelling don't matter.
fn plain(name: &str) -> String {
    let name = name.to_lowercase().replace('&', " and ").replace(['\'', '’'], "");
    let words: Vec<&str> =
        name.split(|letter: char| !letter.is_alphanumeric()).filter(|word| !word.is_empty()).collect();
    match words[..] {
        ["the" | "a" | "an", ref rest @ ..] if !rest.is_empty() => rest.join(" "),
        _ => words.join(" "),
    }
}

/// The first year in a text.
pub fn year(text: &str) -> Option<i32> {
    text.split(|letter: char| !letter.is_alphanumeric())
        .filter(|word| word.len() == 4 && ["18", "19", "20"].iter().any(|start| word.starts_with(start)))
        .find_map(|word| word.parse().ok())
}

fn holds_titles(kind: &str) -> bool {
    matches!(kind, "movie" | "series" | "anime")
}

/// Where to look an idea up. The model mixes up films and series, so the other kind is worth a look too.
pub fn places(catalogs: &[CatalogRequest], series: bool) -> Vec<CatalogRequest> {
    let mut places: Vec<_> = catalogs.iter().filter(|catalog| holds_titles(&catalog.kind)).cloned().collect();
    places.sort_by_key(|catalog| (catalog.kind != "movie") != series);
    places
}

/// The lists most likely to hold new titles that suit the request. The model only knows titles from before it was
/// trained; these are what tell it about newer ones.
pub fn new_pages(sources: &[Source], request: &str, year: i32) -> Vec<CatalogRequest> {
    let request = request.to_lowercase();
    let mut pages: Vec<(u8, CatalogRequest)> = Vec::new();
    for source in sources {
        for catalog in source.manifest.catalogs.iter().filter(|catalog| holds_titles(&catalog.r#type)) {
            let mut add = |rank: u8, genre: Option<&str>| {
                if catalog.can_be_requested_with(genre) {
                    let page = CatalogRequest {
                        addon: source.manifest.transport_url.clone(),
                        kind: catalog.r#type.clone(),
                        id: catalog.id.clone(),
                        name: catalog.name.clone(),
                        genre: genre.map(str::to_owned),
                    };
                    pages.push((rank, page));
                }
            };
            let genres: Vec<&str> = catalog
                .extra
                .iter()
                .filter(|extra| extra.name == "genre")
                .flat_map(|extra| &extra.options)
                .map(String::as_str)
                .collect();
            // Some lists, such as Cinemeta's "New", are filtered by year instead of by genre.
            let years = [year, year - 1].map(|year| year.to_string());
            let years: Vec<&str> = years.iter().map(String::as_str).filter(|year| genres.contains(year)).collect();
            if !years.is_empty() {
                years.into_iter().for_each(|year| add(0, Some(year)));
                continue;
            }
            for genre in
                genres.iter().filter(|genre| genre.chars().count() > 2 && request.contains(&genre.to_lowercase()))
            {
                add(1, Some(genre));
            }
            add(2, None);
        }
    }
    pages.sort_by_key(|(rank, _)| *rank);
    pages.into_iter().map(|(_, page)| page).take(MOST_PAGES).collect()
}

/// The titles of this year and last on those pages, those that share words with the request first.
pub fn newest(pages: &[Vec<Title>], request: &str, this_year: i32) -> Vec<Title> {
    let asked = long_words(request);
    let longest = pages.iter().map(Vec::len).max().unwrap_or(0);
    let mut titles: Vec<Title> = Vec::new();
    // One from each page in turn, so that a long first page doesn't push the others out.
    for title in (0..longest).flat_map(|at| pages.iter().filter_map(move |page| page.get(at))) {
        let new = year(&title.year).is_some_and(|year| (this_year - 1..=this_year).contains(&year));
        if new && !titles.iter().any(|known| known.id == title.id && known.kind == title.kind) {
            titles.push(title.clone());
        }
    }
    let shared = |title: &Title| {
        let words = long_words(&format!("{} {} {}", title.name, title.genres.join(" "), title.overview));
        words.iter().filter(|word| asked.contains(word)).count()
    };
    titles.sort_by_cached_key(|title| std::cmp::Reverse(shared(title)));
    titles.truncate(MOST_NEW);
    titles
}

/// Those with four letters or more, each once.
fn long_words(text: &str) -> Vec<String> {
    let text = text.to_lowercase();
    let mut words: Vec<String> = text
        .split(|letter: char| !letter.is_alphanumeric())
        .filter(|word| word.chars().count() >= 4)
        .map(str::to_owned)
        .collect();
    words.sort();
    words.dedup();
    words
}

/// The model's likeliest title stays first, in case one certain title was meant. Then new and known ones take turns.
pub fn in_turn(known: Vec<Found>, new: Vec<Found>) -> Vec<Found> {
    let longest = known.len().max(new.len());
    let mut all: Vec<Found> = Vec::new();
    for found in (0..longest).flat_map(|at| [known.get(at), new.get(at)]).flatten() {
        if !all.iter().any(|other| other.title.id == found.title.id && other.title.kind == found.title.kind) {
            all.push(found.clone());
        }
    }
    all
}

#[cfg(test)]
mod tests {
    use super::*;

    fn title(name: &str, year: &str) -> Title {
        Title {
            id: format!("{name}{year}"),
            kind: "movie".into(),
            name: name.into(),
            year: year.into(),
            ..Title::default()
        }
    }

    #[test]
    fn a_line_is_read_in_any_dress() {
        let martian =
            |reason: &str| Idea { title: "The Martian".into(), year: 2015, series: false, reason: reason.into() };
        assert_eq!(idea("The Martian | 2015 | movie | Alone on Mars."), Some(martian("Alone on Mars.")));
        assert_eq!(idea("movie | The Martian | 2015 | Alone on Mars."), Some(martian("Alone on Mars.")));
        assert_eq!(idea("Film | 1965 | movie |").map(|idea| idea.title), Some("Film".into()));
        assert_eq!(idea("1. **Film** | “The Martian” | (2015) |"), Some(martian("")));
        assert_eq!(idea("- movie|The Martian|2015"), Some(martian("")));
        assert!(
            idea("| TV show | Lost | 2004-2010 | An island. |").is_some_and(|idea| idea.series && idea.year == 2004)
        );
        for line in ["none", "Here are some titles:", "movie | | 2015 | x", "movie | Lost | soon | x", ""] {
            assert_eq!(idea(line), None, "{line}");
        }
    }

    #[test]
    fn a_pick_goes_by_its_name() {
        let titles = [title("Winter Lights", "2026"), title("The Heist", "2026")];
        let name = |line| pick(line, &titles).map(|found| (found.title.name, found.reason));
        assert_eq!(name("1 | Heist | Clever."), Some(("The Heist".into(), "Clever.".into())));
        assert_eq!(name("**2.** | A clever one."), Some(("The Heist".into(), "A clever one.".into())));
        assert_eq!(name("1 | Something else | Clever."), None);
        assert_eq!(name("0 | Clever."), None);
        assert_eq!(name("none"), None);
    }

    #[test]
    fn an_answer_ends_when_it_repeats_itself() {
        let mut lines = Lines::ideas();
        let mut names = Vec::new();
        let mut add = |piece: &str| lines.add(piece, idea, idea_key, |idea| names.push(idea.title));
        assert!(add("movie | Alien | 1979 | Spa"));
        assert!(add("ce.\nmovie | Aliens | 1986 | More.\nnonsense\n"));
        assert!(add("movie | Alien | 1979 | Again.\n"));
        assert!(!add("movie | alien | 1979 | Again.\nmovie | Alien 3 | 1992 | No.\n"));
        assert_eq!(names, ["Alien", "Aliens"]);
    }

    #[test]
    fn the_right_title_is_found_among_similar_ones() {
        let idea = |title: &str, year| Idea { title: title.into(), year, series: false, reason: String::new() };
        let found = [title("Dune", "1984"), title("Dune: Part One", "2021"), title("Dune Drifter", "2020")];
        let name = |idea: Idea| best_match(&idea, &found).map(|title| title.year);
        assert_eq!(name(idea("Dune", 2021)), Some("2021".into()));
        assert_eq!(name(idea("The Dune", 1985)), Some("1984".into()));
        assert_eq!(name(idea("Dune", 2005)), Some("1984".into()));
        assert_eq!(best_match(&Idea { series: true, ..idea("Dune", 2005) }, &found), None);
        let both = [title("Dune", "1984"), title("Dune", "2021")];
        assert_eq!(best_match(&idea("Dune", 2005), &both), None);
        assert_eq!(plain("The Lord’s & Ladies!"), "lords and ladies");
        assert_eq!(plain("The"), "the");
        // Without a year only the same name will do.
        assert!(best_match(&idea("Heat", 1995), &[title("Heat", "")]).is_some());
        assert!(best_match(&idea("Heat", 1995), &[title("Heat Wave", "")]).is_none());
    }

    #[test]
    fn new_titles_come_from_every_page_and_those_that_suit_first() {
        let mut heist = title("The Job", "2026");
        heist.overview = "A clever heist goes wrong.".into();
        let pages = [
            vec![title("One", "2026"), title("Old", "2019"), title("Two", "2025-"), heist],
            vec![title("Three", "2026"), title("One", "2026"), title("Later", "2027")],
        ];
        let names: Vec<String> = newest(&pages, "a HEIST film", 2026).into_iter().map(|title| title.name).collect();
        assert_eq!(names, ["The Job", "One", "Three", "Two"]);
    }

    #[test]
    fn known_and_new_titles_take_turns() {
        let found = |name: &str| Found { title: title(name, "2026"), reason: String::new() };
        let all = in_turn(vec![found("a"), found("b"), found("c")], vec![found("d"), found("a")]);
        let names: Vec<String> = all.into_iter().map(|found| found.title.name).collect();
        assert_eq!(names, ["a", "d", "b", "c"]);
    }

    #[test]
    fn lists_by_year_and_by_genre_are_asked_first() {
        let manifest = r#"{"id":"a","name":"A","version":"1","types":["movie"],"resources":["catalog"],"catalogs":[
            {"type":"movie","id":"top","name":"Top","extra":[{"name":"genre","options":["Comedy","Horror"]}]},
            {"type":"movie","id":"new","name":"New","extra":[{"name":"genre","isRequired":true,"options":["2027","2026","2025"]}]},
            {"type":"movie","id":"find","name":"Find","extra":[{"name":"search","isRequired":true}]},
            {"type":"tv","id":"live","name":"Live"}]}"#;
        let manifest = nuvio_core::addons::AddonManifest::parse("https://a.example/manifest.json", manifest).unwrap();
        let pages = new_pages(&[Source { manifest }], "a comedy for tonight", 2026);
        let pages: Vec<_> = pages.iter().map(|page| (page.id.as_str(), page.genre.as_deref())).collect();
        assert_eq!(pages, [("new", Some("2026")), ("new", Some("2025")), ("top", Some("Comedy")), ("top", None)]);
    }
}
