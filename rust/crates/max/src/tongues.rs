//! The app in other languages. The code and the screens are written in English, and what is about to be drawn is looked
//! up here, so nothing else has to know. What a language doesn't have yet stays English.

use std::cell::RefCell;
use std::collections::HashMap;
use std::io::Read;

/// Every language there are words for, in its own name.
pub const LANGUAGES: &[(&str, &str)] = &[
    ("en", "English"),
    ("id", "Bahasa Indonesia"),
    ("cs", "Čeština"),
    ("de", "Deutsch"),
    ("es", "Español"),
    ("fr", "Français"),
    ("hr", "Hrvatski"),
    ("it", "Italiano"),
    ("hu", "Magyar"),
    ("nl", "Nederlands"),
    ("nb", "Norsk bokmål"),
    ("pl", "Polski"),
    ("pt", "Português"),
    ("pt-BR", "Português (Brasil)"),
    ("ro", "Română"),
    ("sk", "Slovenčina"),
    ("sl", "Slovenščina"),
    ("vi", "Tiếng Việt"),
    ("tr", "Türkçe"),
    ("el", "Ελληνικά"),
    ("bg", "Български"),
    ("ru", "Русский"),
    ("uk", "Українська"),
    ("he", "עברית"),
    ("ur", "اردو"),
    ("ar", "العربية"),
    ("bn", "বাংলা"),
    ("ja", "日本語"),
    ("zh", "简体中文"),
    ("zh-Hant", "繁體中文"),
];

/// `lang/*.tsv`, as `build.rs` packs them: each file after a line with its name.
static PACKED: &[u8] = include_bytes!(concat!(env!("OUT_DIR"), "/lang.gz"));

/// Parts of a line that stand next to each other, each looked up by itself.
const BETWEEN: [&str; 2] = ["  ·  ", " · "];
/// So many answers are kept.
const REMEMBERED: usize = 4000;

#[derive(Default)]
struct Words {
    whole: HashMap<String, String>,
    /// Lines with something in them that changes, such as "Up to {} GB".
    patterns: Vec<(Vec<String>, String)>,
}

impl Words {
    fn read(language: &str) -> Self {
        let mut text = String::new();
        if flate2::read::GzDecoder::new(PACKED).read_to_string(&mut text).is_err() {
            return Self::default();
        }
        let mut words = Self::default();
        let mut here = false;
        for line in text.lines() {
            match line.split_once('\t') {
                Some((name, "")) if !name.contains(' ') && name.starts_with('#') => here = &name[1..] == language,
                Some((english, own)) if here && !own.is_empty() => words.add(english, own),
                _ => {}
            }
        }
        // The one that says the most fits best.
        words.patterns.sort_by_key(|(parts, _)| std::cmp::Reverse(parts.iter().map(String::len).sum::<usize>()));
        words
    }

    fn add(&mut self, english: &str, own: &str) {
        if english.contains("{}") {
            self.patterns.push((english.split("{}").map(str::to_owned).collect(), own.to_owned()));
        } else {
            self.whole.insert(english.to_owned(), own.to_owned());
        }
    }

    fn part(&self, text: &str) -> Option<String> {
        let pattern = |(parts, own): &(Vec<String>, String)| {
            let found = between(text, parts)?;
            if says_little(parts) && !found.iter().all(|found| found.contains(|letter: char| letter.is_ascii_digit())) {
                return None;
            }
            let found: Vec<String> =
                found.into_iter().map(|found| self.piece(found).unwrap_or_else(|| found.to_owned())).collect();
            Some(fill(own, &found))
        };
        let whole = || self.whole.get(text).cloned();
        whole().or_else(|| self.length(text)).or_else(|| self.patterns.iter().find_map(pattern))
    }

    /// What stands in a gap: a length, a date, a language, a country or a whole sentence. A title stays as it is.
    fn piece(&self, text: &str) -> Option<String> {
        if let Some(length) = self.length(text) {
            return Some(length);
        }
        if text.starts_with(|letter: char| letter.is_ascii_digit()) {
            return self.part(text);
        }
        let known =
            crate::settings::LANGUAGES.iter().any(|(name, _)| *name == text) || crate::personal::is_country(text);
        let sentence = text.len() > 12 && text.contains(' ');
        (known || sentence).then(|| self.whole.get(text).cloned()).flatten()
    }

    /// "1h 20m" and "52m", with the language's own short words for hours and minutes.
    fn length(&self, text: &str) -> Option<String> {
        let number = |text: &str| text.bytes().all(|digit| digit.is_ascii_digit()).then(|| text.to_owned());
        let minutes = text.strip_suffix('m').filter(|minutes| !minutes.is_empty())?;
        let (english, found) = match minutes.split_once("h ") {
            Some((hours, minutes)) => ("{} h {} min", vec![number(hours)?, number(minutes)?]),
            None => ("{} min", vec![number(minutes)?]),
        };
        let (_, own) = self.patterns.iter().find(|(parts, _)| parts.join("{}") == english)?;
        Some(fill(own, &found))
    }

    fn say(&self, text: &str) -> String {
        // The space around a word belongs to the line it is put into.
        let inner = text.trim();
        if !inner.chars().any(char::is_alphabetic) {
            return text.to_owned();
        }
        let own = match BETWEEN.into_iter().find(|gap| inner.contains(gap)) {
            Some(gap) => {
                let own = |part| self.part(part).unwrap_or_else(|| part.to_owned());
                Some(inner.split(gap).map(own).collect::<Vec<_>>().join(gap))
            }
            None => self.part(inner),
        };
        let own = own.filter(|own| own != inner);
        if own.is_none() && cfg!(debug_assertions) && std::env::var_os("NUVIO_MAX_WORDS").is_some() {
            eprintln!("No words for: {inner}");
        }
        own.map_or_else(|| text.to_owned(), |own| text.replacen(inner, &own, 1))
    }
}

/// "{} of {}", "{} May {}" and "Get {}" would fit many a title, so those need numbers in their gaps.
fn says_little(parts: &[String]) -> bool {
    let letters = parts.iter().flat_map(|part| part.chars()).filter(|letter| letter.is_alphabetic()).count();
    let inside = parts[0].starts_with(char::is_lowercase) || parts.iter().any(|part| part.contains(['(', ':']));
    letters <= 3 && !inside
}

/// What stands where the pattern has gaps.
fn between<'a>(text: &'a str, parts: &[String]) -> Option<Vec<&'a str>> {
    let (first, rest) = parts.split_first()?;
    let (last, middle) = rest.split_last()?;
    let mut left = text.strip_prefix(first.as_str())?.strip_suffix(last.as_str())?;
    let mut found = Vec::new();
    for part in middle {
        let (before, after) = left.split_once(part.as_str())?;
        found.push(before);
        left = after;
    }
    found.push(left);
    found.iter().all(|found| !found.is_empty()).then_some(found)
}

/// Puts them into the other language's gaps, which are in the same order unless they have numbers, as in "{2} {1}".
fn fill(own: &str, found: &[String]) -> String {
    let mut text = String::new();
    let (mut rest, mut turn) = (own, 0);
    while let Some((before, after)) = rest.split_once('{') {
        let Some((number, after)) = after.split_once('}') else { break };
        text.push_str(before);
        let place = number.parse().map_or(turn, |number: usize| number.saturating_sub(1));
        text.push_str(found.get(place).map_or("", String::as_str));
        (rest, turn) = (after, turn + 1);
    }
    text + rest
}

thread_local! {
    static NOW: RefCell<(String, Words, HashMap<String, String>)> = RefCell::default();
}

/// A line of the app in this language.
pub fn say(text: &str, language: &str) -> String {
    if language.is_empty() || language == "en" || text.is_empty() {
        return text.to_owned();
    }
    NOW.with_borrow_mut(|(now, words, known)| {
        if now != language {
            (*now, *words) = (language.to_owned(), Words::read(language));
            known.clear();
        }
        if let Some(own) = known.get(text) {
            return own.clone();
        }
        let own = words.say(text);
        if known.len() >= REMEMBERED {
            known.clear();
        }
        known.insert(text.to_owned(), own.clone());
        own
    })
}

/// What the app speaks now, for the screens that aren't drawn by Slint.
#[cfg(target_os = "android")]
static SPOKEN: std::sync::Mutex<&str> = std::sync::Mutex::new("");

/// `Tongue.own`: a line of the player, or of another screen written in Kotlin.
#[cfg(target_os = "android")]
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_Tongue_own<'local>(
    mut env: jni::EnvUnowned<'local>,
    _tongue: jni::objects::JObject<'local>,
    text: jni::objects::JString<'local>,
) -> jni::objects::JString<'local> {
    let language = *SPOKEN.lock().unwrap_or_else(std::sync::PoisonError::into_inner);
    env.with_env(|env| {
        let text = text.try_to_string(env)?;
        env.new_string(say(&text, language))
    })
    .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// The language the app speaks: the chosen one, or the device's when it knows that.
pub fn language(chosen: &str) -> &'static str {
    if let Some(known) = find(chosen) {
        return known;
    }
    sys_locale::get_locales().find_map(|locale| find(&locale)).unwrap_or("en")
}

/// "pt_BR.UTF-8" is "pt-BR", and "de-AT" is "de".
fn find(locale: &str) -> Option<&'static str> {
    let locale = locale.split(['.', '@']).next()?.replace('_', "-");
    let mut parts = locale.split('-');
    let language = match parts.next()? {
        "no" | "nn" => "nb",
        "in" => "id",
        "iw" => "he",
        language => language,
    };
    let rest: Vec<&str> = parts.collect();
    let traditional = rest.iter().any(|part| ["Hant", "TW", "HK", "MO"].contains(part));
    let wanted = match language {
        "zh" if traditional => "zh-Hant".to_owned(),
        "pt" if rest.contains(&"BR") => "pt-BR".to_owned(),
        language => language.to_owned(),
    };
    LANGUAGES.iter().map(|(code, _)| *code).find(|code| *code == wanted)
}

impl crate::app::App {
    pub fn apply_language(&self) {
        let language = language(&self.store.data.settings.app_language);
        #[cfg(target_os = "android")]
        {
            *SPOKEN.lock().unwrap_or_else(std::sync::PoisonError::into_inner) = language;
        }
        self.ui(|ui| {
            ui.on_words(|text, language| say(&text, &language).into());
            ui.set_tongue(if language == "en" { "" } else { language }.into());
        });
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn lines_with_gaps_and_dots_are_found() {
        let mut words = Words::default();
        for (english, own) in [
            ("Drama", "Drame"),
            ("Up to {} GB", "Jusqu'à {} Go"),
            ("{} left, ends at {}", "Fin à {2}, reste {1}"),
            ("Play {}", "Lire {}"),
            ("{} min", "{} mn"),
            ("{} h {} min", "{} h {} mn"),
            ("{} left", "Reste {}"),
        ] {
            words.add(english, own);
        }
        assert_eq!(words.say("Up to 20 GB"), "Jusqu'à 20 Go");
        assert_eq!(words.say("5 min left, ends at 20:15"), "Fin à 20:15, reste 5 mn");
        assert_eq!(words.say("Drama · 2024 · Kindling"), "Drame · 2024 · Kindling");
        assert_eq!(words.say("Drama · 52m"), "Drame · 52 mn");
        assert_eq!(words.say("1h 20m left"), "Reste 1 h 20 mn");
        assert_eq!(words.say(" Drama "), " Drame ");
        assert_eq!(words.say("Play "), "Play ");
        assert_eq!(words.say("A film nobody knows"), "A film nobody knows");
    }

    #[test]
    fn what_stands_in_a_gap_is_said_too_but_no_title_is() {
        let mut words = Words::default();
        for (english, own) in [
            ("{} May {}", "{2}. máj. {1}."),
            ("{} to {}", "{} – {}"),
            ("{} of {}", "{} / {}"),
            ("Get {}", "Letöltés: {}"),
            ("{} min", "{} perc"),
            ("in {}", "itt: {}"),
            ("{} (you)", "{} (Ön)"),
            ("Greek", "Görög"),
            ("Greece", "Görögország"),
            ("Drama", "Dráma"),
            ("Subtitles ({}), translated by AI", "Feliratok ({}), MI fordította"),
            ("{} didn't load. {}", "Nem töltődött be: {}. {}"),
            ("Nobody answers. Check your connection", "Senki sem válaszol"),
        ] {
            words.add(english, own);
        }
        assert_eq!(words.say("3 May 2024"), "2024. máj. 3.");
        assert_eq!(words.say("13:00 to 13:30"), "13:00 – 13:30");
        assert_eq!(words.say("2 of 8"), "2 / 8");
        assert_eq!(words.say("Get 1.2.0"), "Letöltés: 1.2.0");
        assert_eq!(words.say("in Greece"), "itt: Görögország");
        assert_eq!(words.say("Dana (you)"), "Dana (Ön)");
        assert_eq!(words.say("Subtitles (Greek), translated by AI"), "Feliratok (Görög), MI fordította");
        assert_eq!(
            words.say("Drama didn't load. Nobody answers. Check your connection"),
            "Nem töltődött be: Drama. Senki sem válaszol"
        );
        for title in ["Get Out", "Lord of War", "Road to Perdition", "It May Rain"] {
            assert_eq!(words.say(title), title);
        }
    }

    #[test]
    fn a_device_says_its_language_in_many_ways() {
        for (locale, code) in [
            ("el_GR.UTF-8", Some("el")),
            ("pt-BR", Some("pt-BR")),
            ("pt-PT", Some("pt")),
            ("zh-Hant-TW", Some("zh-Hant")),
            ("zh_CN", Some("zh")),
            ("nn-NO", Some("nb")),
            ("C.UTF-8", None),
            ("", None),
        ] {
            assert_eq!(find(locale), code, "{locale}");
        }
    }

    #[test]
    fn every_language_keeps_the_gaps() {
        for (code, name) in LANGUAGES.iter().filter(|(code, _)| *code != "en") {
            let words = Words::read(code);
            assert!(words.whole.len() > 200, "{name} has only {} lines", words.whole.len());
            for (parts, own) in &words.patterns {
                let gaps = own.matches('{').count();
                assert_eq!(gaps, parts.len() - 1, "{name}: {own}");
                let marks: Vec<String> = (1..=gaps).map(|at| format!("<{at}>")).collect();
                let filled = fill(own, &marks);
                assert!(marks.iter().all(|mark| filled.contains(mark)), "{name}: {own}");
            }
        }
    }
}
