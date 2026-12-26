//! What the names of releases say. Indexers mix up titles and episodes, so each name is checked against what was
//! searched. The rules are those of the phone app.

use std::sync::LazyLock;

use regex::Regex;
use unicode_normalization::UnicodeNormalization;
use unicode_normalization::char::is_combining_mark;

/// What is searched.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Wanted {
    pub imdb: Option<String>,
    pub tmdb: Option<String>,
    pub title: Option<String>,
    pub year: Option<i32>,
    /// Season and number. None for a film.
    pub episode: Option<(u32, u32)>,
}

const ARTICLES: [&str; 3] = ["the", "a", "an"];
/// Words that end the title in the name of a release: languages, editions, sources and codecs.
const TAGS: &[&str] = &[
    "german",
    "french",
    "truefrench",
    "vostfr",
    "ita",
    "italian",
    "spanish",
    "castellano",
    "latino",
    "multi",
    "dl",
    "dual",
    "dubbed",
    "subbed",
    "nordic",
    "dutch",
    "polish",
    "russian",
    "hindi",
    "korean",
    "japanese",
    "bluray",
    "bdrip",
    "brrip",
    "webrip",
    "web",
    "webdl",
    "hdtv",
    "hdrip",
    "dvdrip",
    "dvd",
    "remux",
    "uhd",
    "hdr",
    "hdr10",
    "dv",
    "dovi",
    "sdr",
    "x264",
    "x265",
    "h264",
    "h265",
    "hevc",
    "avc",
    "xvid",
    "av1",
    "imax",
    "extended",
    "unrated",
    "remastered",
    "proper",
    "repack",
    "internal",
    "limited",
    "directors",
    "uncut",
    "theatrical",
    "cam",
    "ts",
    "telesync",
    "hdcam",
    "dvdscr",
    "screener",
    "3d",
    "amzn",
    "nf",
    "dsnp",
    "hmax",
    "atvp",
    "us",
    "uk",
    "au",
    "ca",
    "nz",
];
/// Seasons between "S01-S10". More than this is no range.
const MOST_SEASONS: u32 = 50;

fn pattern(text: &str) -> Regex {
    Regex::new(text).expect("a pattern of our own")
}

static MARKER: LazyLock<Regex> = LazyLock::new(|| {
    pattern(
        r"^(?:(?:19|20)\d{2}|s\d{1,3}(?:e\d{1,4})*|e\d{1,4}|\d{1,2}x\d{1,3}|\d{3,4}[pi]|[48]k|\d{1,2}bit|season|complete)$",
    )
});
static NUMBERED: LazyLock<Regex> =
    LazyLock::new(|| pattern(r"^(?:s\d{1,3}(?:e\d{1,4})*|e\d{1,4}|ep\d{1,4}|\d{1,2}x\d{1,3})$"));
static YEAR: LazyLock<Regex> = LazyLock::new(|| pattern(r"^(?:19|20)\d{2}$"));
static EPISODE: LazyLock<Regex> = LazyLock::new(|| pattern(r"(?i)s(\d{1,3})[ ._-]*e(\d{1,3})"));
static CROSSED: LazyLock<Regex> = LazyLock::new(|| pattern(r"(?i)(\d{1,2})x(\d{1,3})"));
static MORE: LazyLock<Regex> = LazyLock::new(|| pattern(r"(?i)^([ ._]*-[ ._]*e?|[ ._]*e)(\d{1,3})"));
/// An episode named by the time it shows, as in "S01E04-10-00.A.M".
static CLOCK: LazyLock<Regex> =
    LazyLock::new(|| pattern(r"(?i)^[ ._-]*\d{1,2}[ ._:-]\d{2}[ ._-]*[ap]\.?m(?:[^a-z]|$)"));
static SEASON: LazyLock<Regex> = LazyLock::new(|| pattern(r"(?i)(?:^|[ ._-])(?:s|season[ ._-]*)(\d{1,3})"));
static SEASONS: LazyLock<Regex> = LazyLock::new(|| {
    pattern(r"(?i)(?:^|[ ._-])(?:s|season[ ._-]*)(\d{1,3})[ ._]*-[ ._]*(?:s|season[ ._-]*)?(\d{1,3})")
});

/// The name as releases spell it: Latin letters without accents, and no apostrophes. "ä" is "ae", or "a" without
/// `umlauts`, as both are common.
pub fn spelled(name: &str, umlauts: bool) -> String {
    let mut letters = String::new();
    for letter in name.chars() {
        let lower = letter.to_lowercase().next().unwrap_or(letter);
        let own = match lower {
            'ä' if umlauts => "ae",
            'ö' | 'ø' if umlauts => "oe",
            'ü' if umlauts => "ue",
            'ß' => "ss",
            'æ' => "ae",
            'œ' => "oe",
            'ø' => "o",
            'đ' | 'ð' => "d",
            'ł' => "l",
            'þ' => "th",
            'ı' => "i",
            '\'' | '’' | '‘' | '`' | '´' | 'ʼ' => continue,
            _ => {
                letters.push(letter);
                continue;
            }
        };
        letters.push_str(own);
    }
    let mut plain = String::new();
    let mut latin = false;
    for letter in letters.nfd() {
        if !is_combining_mark(letter) {
            latin = letter.is_ascii_alphabetic();
        } else if latin {
            // In other scripts a mark is part of the letter.
            continue;
        }
        plain.push(letter);
    }
    plain.nfc().collect()
}

/// The words of a name in small letters.
pub fn words(name: &str, umlauts: bool) -> Vec<String> {
    let name = spelled(name, umlauts).to_lowercase().replace('&', " and ");
    name.split(|letter: char| !letter.is_alphanumeric()).filter(|word| !word.is_empty()).map(str::to_owned).collect()
}

fn digit_at(text: &str, at: usize) -> bool {
    text.as_bytes().get(at).is_some_and(u8::is_ascii_digit)
}

/// Whether a number ends here as release names end them.
fn ends_at(text: &str, at: usize) -> bool {
    text.as_bytes().get(at).is_none_or(|next| b" ._-".contains(next))
}

fn number(text: &str) -> u32 {
    text.parse().unwrap_or(0)
}

/// Every place where a name numbers episodes: the season, and its first and last episode for each run.
fn episodes(name: &str) -> Vec<(u32, Vec<(u32, u32)>)> {
    let mut found = Vec::new();
    for (pattern, crossed) in [(&EPISODE, false), (&CROSSED, true)] {
        for part in pattern.captures_iter(name) {
            let whole = part.get(0).expect("a match has a whole");
            if digit_at(name, whole.end()) || (crossed && whole.start() > 0 && digit_at(name, whole.start() - 1)) {
                continue;
            }
            found.push((number(&part[1]), runs(name, whole.end(), &part[2])));
        }
    }
    found
}

/// The episodes from the first one on: "E02E03" lists them, and a hyphen spans those between.
fn runs(name: &str, from: usize, first: &str) -> Vec<(u32, u32)> {
    let mut runs = vec![(number(first), number(first))];
    if CLOCK.is_match(&name[from..]) {
        return runs;
    }
    let mut more = Vec::new();
    let mut at = from;
    while let Some(next) = MORE.captures(&name[at..]) {
        at += next[0].len();
        if digit_at(name, at) {
            break;
        }
        more.push((next[1].to_lowercase(), next[2].to_owned(), ends_at(name, at)));
    }
    // "E02-720p" is no list.
    while more.last().is_some_and(|(.., ends)| !ends) {
        more.pop();
    }
    let mut last = number(first);
    for (gap, digits, _) in more {
        let now = number(&digits);
        if now <= last || (!gap.contains('e') && digits.len() < first.len()) {
            break;
        }
        runs.push((if gap.contains('-') { last } else { now }, now));
        last = now;
    }
    runs
}

/// The seasons that a name gives without an episode. Those releases hold whole seasons.
pub fn seasons(name: &str) -> Vec<u32> {
    if !episodes(name).is_empty() {
        return Vec::new();
    }
    let mut found = Vec::new();
    for part in SEASONS.captures_iter(name) {
        if ends_at(name, part.get(0).expect("a match has a whole").end()) {
            let (first, last) = (number(&part[1]), number(&part[2]));
            match last > first && last - first < MOST_SEASONS {
                true => found.extend(first..=last),
                false => found.extend([first, last]),
            }
        }
    }
    // The space after a season also begins the next one.
    let mut at = 0;
    while let Some(part) = SEASON.captures_at(name, at) {
        let end = part.get(0).expect("a match has a whole").end();
        if ends_at(name, end) {
            found.push(number(&part[1]));
        }
        at = end;
    }
    found.sort_unstable();
    found.dedup();
    found
}

/// The years in a name.
fn years(name: &str) -> Vec<String> {
    let parts = name.split(|letter: char| !letter.is_alphanumeric());
    parts.filter(|part| YEAR.is_match(part)).map(str::to_owned).collect()
}

/// Whether a name gives only years that are more than one from this. A year of the title itself, as in "1917", is none.
fn is_of_another_year(name: &str, year: i32, title: &[String]) -> bool {
    let years = years(name);
    let near = |found: &String| found.parse::<i32>().is_ok_and(|found| (found - year).abs() <= 1);
    !years.iter().any(near) && years.iter().any(|found| !title.contains(found))
}

/// Whether the name of a release is named after `title`, and not after a longer one that has it inside.
fn is_named(name: &[String], title: &[String], series: bool) -> bool {
    if title.is_empty() || name.len() < title.len() {
        return false;
    }
    (0..=name.len() - title.len()).any(|at| {
        if name[at..at + title.len()] != *title {
            return false;
        }
        let article = |word: &String| ARTICLES.contains(&word.as_str());
        let (before, after) = (&name[..at], &name[at + title.len()..]);
        let leads = if series {
            let named: Vec<&String> =
                before.iter().filter(|word| !word.bytes().all(|byte| byte.is_ascii_digit())).collect();
            let short = title.len() == 1;
            !(short && (named.len() > 1 || named.first().is_some_and(|word| article(word))))
                && !before.iter().any(|word| NUMBERED.is_match(word))
                && (!short || before.is_empty() || before.iter().any(|word| !article(word)))
        } else {
            before.iter().all(article)
        };
        let marker = after.iter().position(|word| TAGS.contains(&word.as_str()) || MARKER.is_match(word));
        let follows = match marker {
            Some(0) => true,
            // A film may have a second title before its year.
            Some(at) => !series && YEAR.is_match(&after[at]),
            None => after.is_empty(),
        };
        leads && follows
    })
}

/// Whether a release is what was searched. With `by_id` the indexer named it by its number, so the title in its name
/// doesn't matter. `strict` takes only names that say which episode or season they are.
pub fn fits(name: &str, wanted: &Wanted, by_id: bool, strict: bool) -> bool {
    let mut titles: Vec<Vec<String>> =
        wanted.title.iter().flat_map(|title| [words(title, true), words(title, false)]).collect();
    titles.dedup();
    let said = words(name, true);
    let series = wanted.episode.is_some();
    let title = titles.iter().find(|title| is_named(&said, title, series));
    if !by_id && title.is_none() {
        return false;
    }
    let own: Vec<String> = title.cloned().unwrap_or_else(|| titles.concat());
    let Some((season, episode)) = wanted.episode else {
        return wanted.year.is_none_or(|year| !is_of_another_year(name, year, &own));
    };
    // A newer series of the same name has its own year before the episode.
    let head = said.iter().take_while(|word| !NUMBERED.is_match(word) && *word != "season");
    let mut given = head.filter(|word| YEAR.is_match(word) && !own.contains(word)).filter_map(|word| word.parse().ok());
    if let Some(year) = wanted.year
        && given.any(|given: i32| given < year - 1 || (season == 1 && given > year + 1))
    {
        return false;
    }
    let numbered = episodes(name);
    if !numbered.is_empty() {
        let holds = |runs: &[(u32, u32)]| runs.iter().any(|(first, last)| (*first..=*last).contains(&episode));
        return numbered.iter().any(|(of, runs)| *of == season && holds(runs));
    }
    let seasons = seasons(name);
    if !seasons.is_empty() {
        return seasons.contains(&season);
    }
    // The names of some releases are only letters and numbers. The engine then finds the episode among the files.
    by_id && !strict
}

/// The uploads of a series share this, so the next episode comes from the same one.
pub fn upload(name: &str) -> Option<String> {
    let name = name.trim().to_lowercase();
    if !seasons(&name).is_empty() {
        return Some(name);
    }
    let numbered = episodes(&name);
    let ([(season, runs)], Some(part)) = (&*numbered, EPISODE.find(&name).or_else(|| CROSSED.find(&name))) else {
        return None;
    };
    if runs.len() > 1 {
        return None;
    }
    // The episode's own name comes before the first tag, and differs.
    let after = &name[part.end()..];
    let is_tag = |word: &str| TAGS.contains(&word) || (MARKER.is_match(word) && !YEAR.is_match(word));
    let mut at = 0;
    for word in after.split_inclusive([' ', '.', '_', '-']) {
        if is_tag(word.trim_end_matches([' ', '.', '_', '-'])) {
            break;
        }
        at += word.len();
    }
    Some(format!("{}s{season}{}", &name[..part.start()], &after[at..]))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn film(title: &str, year: i32) -> Wanted {
        Wanted { title: Some(title.into()), year: Some(year), ..Wanted::default() }
    }

    fn episode(title: &str, season: u32, episode: u32) -> Wanted {
        Wanted { title: Some(title.into()), episode: Some((season, episode)), ..Wanted::default() }
    }

    #[test]
    fn names_are_spelled_as_releases_do() {
        assert_eq!(words("Amélie & König's Müll", true), ["amelie", "and", "koenigs", "muell"]);
        assert_eq!(words("König", false), ["konig"]);
        assert_eq!(words("ガンダム", true), ["ガンダム"]);
    }

    #[test]
    fn films_are_told_apart() {
        let interstellar = film("Interstellar", 2014);
        assert!(fits("Interstellar.2014.1080p.BluRay.x264-GRP", &interstellar, false, false));
        assert!(!fits("The.Science.of.Interstellar.2014.1080p", &interstellar, false, false));
        assert!(!fits("Interstellar.2009.1080p", &interstellar, false, false));
        assert!(fits("Blade.Runner.2049.2017.2160p.UHD", &film("Blade Runner 2049", 2017), false, false));
        assert!(fits("1917.2019.1080p.WEB", &film("1917", 2019), false, false));
        assert!(!fits("Ocean.2011.1080p", &film("Ocean", 2001), true, false));
        assert!(fits("a8f3e2b1c9", &interstellar, true, false));
        assert!(fits("Star.Wars.Episode.IV.A.New.Hope.1977.720p", &film("Star Wars", 1977), false, false));
    }

    #[test]
    fn episodes_are_told_apart() {
        let wanted = episode("The Rookie", 2, 5);
        for name in [
            "The.Rookie.S02E05.Tough.Love.1080p.WEB",
            "the rookie 2x05 720p",
            "The.Rookie.S02E04E05.HDTV",
            "The.Rookie.S02E03-E06.HDTV",
            "The.Rookie.S02E03-06.HDTV",
            "The.Rookie.S02.1080p",
            "The.Rookie.S01-S03.COMPLETE",
        ] {
            assert!(fits(name, &wanted, false, false), "{name}");
        }
        for name in [
            "The.Rookie.S02E04E06.HDTV",
            "The.Rookie.S02E04-720p.HDTV",
            "The.Rookie.Feds.S02E05.1080p",
            "The.Rookie.S03.1080p",
            "The.Rookie.S02E50.1920x1080",
        ] {
            assert!(!fits(name, &wanted, false, false), "{name}");
        }
        assert!(!fits("The.Batman.S01E01.720p", &episode("Batman", 1, 1), false, false));
        assert!(!fits("Supernoobs.S01E02.Super.Noob.Suits", &episode("Suits", 1, 2), false, false));
        assert!(fits("[1/2] War.S01E02.mkv", &episode("War", 1, 2), false, false));
        assert!(!fits("x7f9a2", &wanted, true, true) && fits("x7f9a2", &wanted, true, false));
    }

    #[test]
    fn a_newer_series_of_the_same_name_is_another() {
        let mut old = episode("Suits", 1, 2);
        old.year = Some(2011);
        assert!(fits("Suits.2011.S01E02.720p", &old, true, true));
        assert!(!fits("Suits.2018.S01E02.720p", &old, true, true));
        old.year = Some(2018);
        assert!(!fits("Suits.2011.S01E02.720p", &old, true, true));
    }

    #[test]
    fn seasons_are_read() {
        assert_eq!(seasons("Show.S01.1080p"), [1]);
        assert_eq!(seasons("Show Season 1-3 720p"), [1, 2, 3]);
        assert_eq!(seasons("Show S01 S02 720p"), [1, 2]);
        assert!(seasons("Show.S01E02").is_empty() && seasons("Film.2020.1080p").is_empty());
        assert_eq!(runs("S01E04-10-00.A.M", 6, "04"), [(4, 4)]);
    }

    #[test]
    fn the_next_episode_comes_from_the_same_upload() {
        let one = upload("Show.S01E01.The.Start.1080p.WEB.x264-GRP");
        assert_eq!(one, upload("Show.S01E02.Another.Name.1080p.WEB.x264-GRP"));
        assert_ne!(one, upload("Show.S01E02.Another.Name.720p.WEB.x264-GRP"));
        assert_eq!(upload("Film.2020.1080p"), None);
    }
}
