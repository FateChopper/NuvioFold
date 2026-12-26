//! Which language a subtitle is in, going by its text.

use crate::languages::Language;

/// Letters needed to tell which language an unnamed subtitle is in.
pub const TELLING: usize = 240;

/// The language a text is in.
pub fn detect(text: &str) -> Option<Language> {
    let found = whatlang::detect(text)?;
    let code = match found.lang().code() {
        "cmn" => "zh",
        "pes" => "fa",
        "nob" => "no",
        code => code,
    };
    Language::find(code).filter(|_| found.is_reliable() || found.confidence() > 0.6)
}

/// The language a file is named after, unless its text is clearly in another.
pub fn corrected(named: Language, text: &str) -> Language {
    /// Languages that are easily taken for each other.
    const ALIKE: &[&[&str]] = &[
        &["no", "da", "sv"],
        &["hr", "sr", "bs", "sl"],
        &["ms", "id"],
        &["cs", "sk"],
        &["ru", "uk", "be", "bg", "sr"],
        &["zh", "zh_hant"],
        &["es", "pt", "gl", "ca"],
        &["hi", "mr"],
    ];
    let clear = text.len() >= TELLING && whatlang::detect(text).is_some_and(|found| found.is_reliable());
    let found = detect(text)
        .filter(|found| clear && !ALIKE.iter().any(|group| group.contains(&found.code) && group.contains(&named.code)));
    found.unwrap_or(named)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_wrong_name_is_corrected() {
        let language = |code| Language::find(code).unwrap();
        let english =
            "I don't know where he went. I saw him last night at the harbour, but he didn't say a word. ".repeat(5);
        assert_eq!(corrected(language("el"), &english), language("en"));
        assert_eq!(corrected(language("el"), "OK."), language("el"));
        let danish =
            "Jeg ved ikke, hvor han gik hen. Jeg så ham i går aftes ved havnen, men han sagde ikke et ord. ".repeat(5);
        assert_eq!(corrected(language("no"), &danish), language("no"));
    }

    #[test]
    fn unnamed_subtitles_tell_their_language() {
        let greek = "Δεν ξέρω πού πήγε. Τον είδα χθες το βράδυ στο λιμάνι, αλλά δεν μου μίλησε καθόλου.";
        assert_eq!(detect(greek).map(|language| language.code), Some("el"));
        let english = "I don't know where he went. I saw him last night at the harbour, but he didn't say a word.";
        assert_eq!(detect(english).map(|language| language.code), Some("en"));
    }
}
