//! Finds which stream badges fit a stream. A badge pack has hundreds of patterns, and each is
//! searched for in each of a stream's texts. Here one pass over a text rules out most patterns.

use std::collections::HashMap;
use std::sync::OnceLock;

use fancy_regex::{Expr, LookAround, Regex};
use regex::{RegexSet, RegexSetBuilder, SetMatches};

/// Memory for the first pass, which is built while it runs.
const CACHE_BYTES: usize = 16 << 20;

/// Reading a pack takes about a millisecond. Whatever takes longer waits until it is needed.
#[derive(Debug, uniffi::Object)]
pub struct BadgePatterns {
    patterns: Vec<Option<Pattern>>,
    parts: Vec<String>,
    /// All of `parts`. None when they are too large together.
    first_pass: OnceLock<Option<RegexSet>>,
}

#[derive(Debug)]
struct Pattern {
    source: String,
    regex: OnceLock<Option<Regex>>,
    /// Indexes of the looser and simpler patterns that all have to match before this one can.
    parts: Vec<usize>,
}

#[uniffi::export]
impl BadgePatterns {
    #[uniffi::constructor]
    pub fn new(patterns: Vec<String>) -> Self {
        let mut indexes = HashMap::new();
        let patterns = patterns
            .into_iter()
            .map(|source| {
                let tree = Expr::parse_tree(&source).ok().filter(|_| is_portable(&source))?;
                if !is_supported(&tree.expr) {
                    return None;
                }
                let parts = parts_of(&tree.expr).into_iter();
                let parts = parts.map(|part| {
                    let next = indexes.len();
                    *indexes.entry(part).or_insert(next)
                });
                Some(Pattern { parts: parts.collect(), source, regex: OnceLock::new() })
            })
            .collect();
        let mut parts = vec![String::new(); indexes.len()];
        indexes.into_iter().for_each(|(part, index)| parts[index] = part);
        Self { patterns, parts, first_pass: OnceLock::new() }
    }

    /// The patterns that this engine can't read, or could read in another way than Android's.
    pub fn unsupported(&self) -> Vec<u32> {
        self.indexes(Option::is_none)
    }

    /// The patterns found in any of `texts`.
    pub fn found_in(&self, texts: &[String]) -> Vec<u32> {
        let first_pass = self.first_pass.get_or_init(|| {
            RegexSetBuilder::new(&self.parts).size_limit(CACHE_BYTES).dfa_size_limit(CACHE_BYTES).build().ok()
        });
        let texts: Vec<_> = texts.iter().map(|text| (text, first_pass.as_ref().map(|set| set.matches(text)))).collect();
        self.indexes(|pattern| {
            pattern.as_ref().is_some_and(|pattern| {
                texts.iter().any(|(text, found)| {
                    let can_match = |found: &SetMatches| pattern.parts.iter().all(|&part| found.matched(part));
                    found.as_ref().is_none_or(can_match) && pattern.is_in(text)
                })
            })
        })
    }
}

impl BadgePatterns {
    fn indexes(&self, mut include: impl FnMut(&Option<Pattern>) -> bool) -> Vec<u32> {
        (0..).zip(&self.patterns).filter(|(_, pattern)| include(pattern)).map(|(index, _)| index).collect()
    }
}

impl Pattern {
    fn is_in(&self, text: &str) -> bool {
        let regex = self.regex.get_or_init(|| Regex::new(&self.source).ok());
        regex.as_ref().is_some_and(|regex| regex.is_match(text).unwrap_or(false))
    }
}

/// Whether a pattern of `expr` compiles. Compiling it takes much longer than this.
fn is_supported(expr: &Expr) -> bool {
    let is_known = match expr {
        Expr::Delegate { inner, .. } => regex_syntax::parse(inner).is_ok(),
        Expr::Empty | Expr::Any { .. } | Expr::Assertion(_) | Expr::Literal { .. } | Expr::Concat(_) | Expr::Alt(_) => {
            true
        }
        Expr::Group(_) | Expr::LookAround(..) | Expr::AtomicGroup(_) | Expr::Repeat { .. } | Expr::Backref { .. } => {
            true
        }
        _ => false,
    };
    is_known && expr.children_iter().all(is_supported)
}

/// Whether `pattern` only uses what means the same here and in Android's regular expressions.
fn is_portable(pattern: &str) -> bool {
    // Set operations and POSIX classes.
    if ["&&", "--", "~~", "[:"].iter().any(|syntax| pattern.contains(syntax)) {
        return false;
    }
    let mut rest = pattern;
    while let Some(start) = rest.find(['\\', '(']) {
        let is_escape = rest[start..].starts_with('\\');
        rest = &rest[start + 1..];
        let Some(next) = rest.chars().next() else { return false };
        if is_escape {
            let hex_digits = match next {
                'u' => 4,
                'x' => 2,
                _ => 0,
            };
            let is_hex = |digits: &str| digits.bytes().all(|digit| digit.is_ascii_hexdigit());
            let is_known = "bBdDsSwWnrtf".contains(next) || next.is_ascii_punctuation() || ('1'..='9').contains(&next);
            if !is_known && !(hex_digits > 0 && rest.get(1..=hex_digits).is_some_and(is_hex)) {
                return false;
            }
            rest = &rest[next.len_utf8()..];
        } else if let Some(group) = rest.strip_prefix('?') {
            let flags = group.trim_start_matches(['i', 'm', 's', '-']);
            if !flags.starts_with([':', ')', '=', '!', '>', '<']) {
                return false;
            }
        }
    }
    true
}

/// Patterns without look-around that are all found in a text in which `expr` is found.
fn parts_of(expr: &Expr) -> Vec<String> {
    let mut parts = Vec::new();
    add_parts(expr, &mut parts);
    parts
}

fn add_parts(expr: &Expr, parts: &mut Vec<String>) {
    match expr {
        Expr::Group(child) => add_parts(child, parts),
        Expr::AtomicGroup(child) | Expr::LookAround(child, LookAround::LookAhead | LookAround::LookBehind) => {
            add_parts(child, parts)
        }
        Expr::Concat(children) => {
            // A gap such as `.*` makes one pass over many patterns slow, so what is on its sides
            // is looked for separately.
            let is_boundary = |child: &Expr| {
                matches!(child, Expr::LookAround(..) | Expr::Group(_) | Expr::AtomicGroup(_))
                    || matches!(child, Expr::Repeat { lo: 0, hi: usize::MAX, .. })
            };
            for run in children.chunk_by(|a, b| !is_boundary(a) && !is_boundary(b)) {
                match run {
                    [child] => add_parts(child, parts),
                    run if run.iter().all(can_be_empty) => {}
                    run => parts.extend(run.iter().map(loosened).collect::<Option<String>>()),
                }
            }
        }
        expr if can_be_empty(expr) => {}
        expr => parts.extend(loosened(expr)),
    }
}

fn can_be_empty(expr: &Expr) -> bool {
    match expr {
        Expr::Any { .. } | Expr::Literal { .. } | Expr::Delegate { .. } => false,
        Expr::Concat(children) => children.iter().all(can_be_empty),
        Expr::Group(child) => can_be_empty(child),
        Expr::AtomicGroup(child) => can_be_empty(child),
        Expr::Alt(children) => children.iter().any(can_be_empty),
        Expr::Repeat { child, lo, .. } => *lo == 0 || can_be_empty(child),
        _ => true,
    }
}

/// A pattern that matches wherever `expr` does. Where words and lines start does not count.
fn loosened(expr: &Expr) -> Option<String> {
    let with_case = |pattern: &str, any_case: bool| format!("(?{}:{pattern})", if any_case { "i" } else { "" });
    Some(match expr {
        Expr::Empty | Expr::Assertion(_) | Expr::LookAround(..) => String::new(),
        Expr::Any { .. } => "(?s:.)".to_owned(),
        Expr::Literal { val, casei } => with_case(&regex::escape(val), *casei),
        Expr::Delegate { inner, casei } => with_case(inner, *casei),
        Expr::Concat(children) => children.iter().map(loosened).collect::<Option<_>>()?,
        Expr::Alt(children) => {
            let children: Vec<_> = children.iter().map(loosened).collect::<Option<_>>()?;
            format!("(?:{})", children.join("|"))
        }
        Expr::Group(child) => loosened(child)?,
        Expr::AtomicGroup(child) => loosened(child)?,
        Expr::Repeat { child, lo, hi, .. } => {
            let most = if *hi == usize::MAX { String::new() } else { hi.to_string() };
            format!("(?:{}){{{lo},{most}}}", loosened(child)?)
        }
        _ => return None,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    const PATTERNS: [&str; 14] = [
        r"(?i)\bremux\b",
        r"(?i)(?<![^\s\[(_\-.,])(english|eng)(?![ .\-_]?sub(title)?s?)(?=[\s\)\]_.\-,]|$)",
        r"(?i)(?!.*\bExtended\s+Clip\b)(?:\u206d|\bExtended(?:[\s._-]?(?:Cut|Edition))?)",
        r"(?i)^(?=.*(?:2160[pi]?|4k|uhd))(?!.*(?:1080[pi]?|720[pi]?))",
        r"(?i)^(?=.*[⭑✦])(?=.*(?:web[-_. ]?dl|webrip))",
        r"(?i)(?<![\s\S])(?=[\s\S]*?(?:(?<![A-Za-z0-9])seadex(?![A-Za-z0-9])))",
        r"HDR10\+|HDR10Plus",
        r"(DTS|AAC).*\1",
        r"(?i)(?:dv|dolby[ .]?vision).{0,9}hdr",
        r"",
        r"x{2,3}(?:a|)",
        r"(?>5\.1|7\.1)$",
        r"^(?!.*hdr)",
        r"(?i)(?:\bAtmos\b)?.*TrueHD",
    ];
    const TEXTS: [&str; 14] = [
        "Movie.2026.2160p.REMUX-GRP",
        "Movie.2026.Remuxed.1080p.4K",
        "Movie.2026.ENG.AAC-GRP",
        "Movie ENG Subs Bengal",
        "Movie 2026 Extended Cut",
        "Movie 2026 Extended Clip",
        "Movie \u{206d} 2026",
        "✦ Movie web-dl",
        "éSeaDex Movie 📺 seadex",
        "HDR10+ DTS DTS 5.1",
        "Dolby Vision | HDR",
        "xxa TrueHD Atmos 7.1",
        "seadexes hdr",
        "",
    ];

    #[test]
    fn finds_what_each_pattern_finds_alone() {
        let badges = BadgePatterns::new(PATTERNS.map(str::to_owned).to_vec());
        assert_eq!(badges.unsupported(), []);
        for text in TEXTS {
            let alone = |pattern: &&str| Regex::new(pattern).unwrap().is_match(text).unwrap();
            let expected: Vec<_> =
                (0..).zip(PATTERNS).filter(|(_, pattern)| alone(pattern)).map(|(index, _)| index).collect();
            assert_eq!(badges.found_in(&[text.to_owned()]), expected, "{text}");
        }
        assert_eq!(badges.found_in(&[TEXTS[0].to_owned(), TEXTS[4].to_owned()]), [0, 2, 3, 9, 12]);
    }

    #[test]
    fn rules_out_most_patterns_in_one_pass() {
        let parts = |pattern| parts_of(&Expr::parse_tree(pattern).unwrap().expr);
        assert_eq!(parts(r"\bHDR\b"), ["(?:H)(?:D)(?:R)"]);
        assert_eq!(parts(r"(?i)^(?=.*♛)(?=.*web[-.]?dl)(?!.*cam)").len(), 2);
        assert!(parts(r"^(?!.*hdr)").is_empty());
    }

    #[test]
    fn what_reads_also_compiles() {
        let badges = BadgePatterns::new(PATTERNS.map(str::to_owned).to_vec());
        for pattern in badges.patterns.iter().flatten() {
            assert!(Regex::new(&pattern.source).is_ok(), "{}", pattern.source);
        }
        assert_eq!(BadgePatterns::new(vec![r"[\w-.]".to_owned()]).unsupported(), [0]);
    }

    #[test]
    fn leaves_patterns_that_could_differ_to_android() {
        let patterns =
            [r"\hHDR", r"\p{IsLatin}", "(?x) a b", "[a-z&&[^b]]", "[[:alpha:]]", "(open", r"\Qa\E", "fine", r"\u20"];
        let badges = BadgePatterns::new(patterns.map(str::to_owned).to_vec());
        assert_eq!(badges.unsupported(), [0, 1, 2, 3, 4, 5, 6, 8]);
        assert_eq!(badges.found_in(&["fine HDR".to_owned()]), [7]);
    }
}
