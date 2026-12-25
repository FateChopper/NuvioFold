//! String helpers that treat whitespace the way Kotlin does.

/// Kotlin's `Char.isWhitespace`: also the ASCII separators, but not U+0085.
pub(crate) fn is_space(c: char) -> bool {
    matches!(c, '\u{1c}'..='\u{1f}') || (c.is_whitespace() && c != '\u{85}')
}

pub(crate) fn trim(text: &str) -> &str {
    text.trim_matches(is_space)
}

pub(crate) fn is_blank(text: &str) -> bool {
    text.chars().all(is_space)
}

pub(crate) fn not_blank(text: &&str) -> bool {
    !is_blank(text)
}

/// The trimmed text, or `None` when nothing is left.
pub(crate) fn trimmed(text: &str) -> Option<&str> {
    Some(trim(text)).filter(|text| !text.is_empty())
}

pub(crate) fn starts_with_ignore_case(text: &str, prefix: &str) -> bool {
    text.get(..prefix.len()).is_some_and(|start| start.eq_ignore_ascii_case(prefix))
}

/// The part before the first `delimiter`, or all of `text` without one.
pub(crate) fn before(text: &str, delimiter: char) -> &str {
    text.split_once(delimiter).map_or(text, |(start, _)| start)
}
