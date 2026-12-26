//! What a word of the subtitles means, from the free dictionary at en.wiktionary.org. It explains the words of every
//! language in English.

use anyhow::{Result, bail};
use reqwest::Client;
use serde_json::Value;

const API: &str = match option_env!("NUVIO_MAX_WIKTIONARY") {
    Some(address) => address,
    None => "https://en.wiktionary.org/api/rest_v1/page/definition",
};
const LIMIT: usize = 2 * 1024 * 1024;
/// So many kinds of word are shown, with so many meanings each.
const KINDS: usize = 6;
const SENSES: usize = 3;
/// So many letters fit in a row of the player's panel.
const WIDE: usize = 44;

/// What a word means as one kind of word, such as a verb.
#[derive(Debug, PartialEq)]
struct Meaning {
    language: String,
    code: String,
    kind: String,
    senses: Vec<Sense>,
}

#[derive(Debug, PartialEq)]
struct Sense {
    text: String,
    example: String,
    /// What this is a form of: "run" for "ran".
    base: String,
}

/// A row of the panel.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Line {
    pub text: String,
    pub value: String,
    /// The word that OK looks up here.
    pub word: String,
}

/// The words of a line, each once.
pub fn words(line: &str) -> Vec<String> {
    let mut words: Vec<String> = Vec::new();
    // Tags and what stands in curly brackets are not said.
    for word in
        plain(line).split(|letter: char| !letter.is_alphanumeric() && !"'’\u{ad}".contains(letter) && !mark(letter))
    {
        let word = word.trim_matches(['\'', '’']).replace('\u{ad}', "");
        if word.chars().any(char::is_alphabetic) && !words.contains(&word) {
            words.push(word);
        }
    }
    words
}

/// Vowel signs belong to their letters.
fn mark(letter: char) -> bool {
    matches!(letter as u32, 0x300..=0x36F | 0x591..=0x5C7 | 0x610..=0x61A | 0x64B..=0x65F | 0x900..=0xDFF | 0xE31..=0xE4E)
}

/// The meanings of a word as rows, those in the language of the subtitles first.
pub async fn look(client: &Client, word: &str, language: &str) -> Result<Vec<Line>> {
    // The dictionary has the short codes, such as "en" for "eng".
    let language = language.split('-').next().unwrap_or_default().to_lowercase();
    let language =
        crate::settings::codes_of(&language).split(',').find(|code| code.len() == 2).unwrap_or(&language).to_owned();
    let mut other = Vec::new();
    for spelling in spellings(word, &language) {
        let mut found = read(&ask(client, &spelling).await?);
        if found.is_empty() {
            continue;
        }
        if language.is_empty() || found.iter().any(|meaning| meaning.code == language) {
            found.sort_by_key(|meaning| meaning.code != language);
            return Ok(lines(&found));
        }
        if other.is_empty() {
            other = found;
        }
    }
    Ok(lines(&other))
}

/// A line starts with a capital, and some subtitles shout, so small letters come first. Not in German, where they can
/// mean another word.
fn spellings(word: &str, language: &str) -> Vec<String> {
    let small = word.to_lowercase();
    let mut letters = small.chars();
    let capital: String = letters.next().into_iter().flat_map(char::to_uppercase).chain(letters).collect();
    let mut all = if language == "de" && word.starts_with(char::is_uppercase) {
        vec![word.to_owned(), small, capital]
    } else {
        vec![small, word.to_owned(), capital]
    };
    let mut seen = Vec::new();
    all.retain(|spelling| {
        !seen.contains(spelling) && {
            seen.push(spelling.clone());
            true
        }
    });
    all
}

async fn ask(client: &Client, word: &str) -> Result<Value> {
    let mut address = reqwest::Url::parse(API)?;
    if let Ok(mut path) = address.path_segments_mut() {
        path.push(word);
    }
    let answer = client.get(address).header("Accept", "application/json").send().await;
    let answer = answer.map_err(|_| anyhow::anyhow!("The dictionary can't be reached"))?;
    if answer.status().as_u16() == 404 {
        return Ok(Value::Null);
    }
    if !answer.status().is_success() {
        bail!("The dictionary answered {}", answer.status().as_u16());
    }
    Ok(serde_json::from_slice(&crate::sources::body(answer, LIMIT).await?)?)
}

fn read(page: &Value) -> Vec<Meaning> {
    let text = |from: &Value, name: &str| from[name].as_str().unwrap_or_default().to_owned();
    let mut meanings = Vec::new();
    for (code, kinds) in page.as_object().into_iter().flatten() {
        for kind in kinds.as_array().into_iter().flatten() {
            let senses: Vec<Sense> = kind["definitions"]
                .as_array()
                .into_iter()
                .flatten()
                .map(|sense| {
                    let html = text(sense, "definition");
                    let example = sense["parsedExamples"].as_array().and_then(|all| all.first());
                    let example = example.map(|example| plain(&text(example, "example"))).unwrap_or_default();
                    Sense { text: plain(&html), example, base: base(&html).unwrap_or_default() }
                })
                .filter(|sense| !sense.text.is_empty())
                .collect();
            if !senses.is_empty() {
                let (language, kind) = (text(kind, "language"), text(kind, "partOfSpeech"));
                meanings.push(Meaning { language, code: code.clone(), kind, senses });
            }
        }
    }
    meanings
}

/// The word that the definition links to as the one this is a form of.
fn base(html: &str) -> Option<String> {
    let (_, link) = html.split_once("form-of-definition-link")?;
    let (_, link) = link.split_once("<a ")?;
    let (_, title) = link.split('>').next()?.split_once("title=\"")?;
    let title = title.split('"').next()?;
    (!title.is_empty() && !title.contains(['#', ':'])).then(|| plain(title))
}

/// Without the page's tags.
pub fn plain(html: &str) -> String {
    let mut text = String::new();
    let mut rest = html;
    while let Some(at) = rest.find(['<', '&', '{']) {
        text.push_str(&rest[..at]);
        rest = &rest[at..];
        if rest.starts_with("<style") {
            rest = rest.split_once("</style>").map_or("", |(_, rest)| rest);
        } else if let Some((end, open)) = [('>', '<'), ('}', '{')].into_iter().find(|(_, open)| rest.starts_with(*open))
        {
            // A break stands between two words, the other tags inside them.
            if rest.starts_with("<br") {
                text.push(' ');
            }
            match rest.split_once(end) {
                Some((_, after)) => rest = after,
                None => {
                    text.push(open);
                    rest = &rest[1..];
                }
            }
        } else {
            let entity = rest[1..].split_once(';').filter(|(name, _)| name.len() < 9);
            match entity.and_then(|(name, after)| Some((letter(name)?, after))) {
                Some((letter, after)) => {
                    text.push(letter);
                    rest = after;
                }
                None => {
                    text.push('&');
                    rest = &rest[1..];
                }
            }
        }
    }
    text.push_str(rest);
    text.split_whitespace().collect::<Vec<_>>().join(" ")
}

fn letter(entity: &str) -> Option<char> {
    Some(match entity {
        "amp" => '&',
        "lt" => '<',
        "gt" => '>',
        "quot" => '"',
        "apos" => '\'',
        "nbsp" => ' ',
        _ => {
            let number = entity.strip_prefix('#')?;
            let code = match number.strip_prefix('x') {
                Some(number) => u32::from_str_radix(number, 16),
                None => number.parse(),
            };
            char::from_u32(code.ok()?)?
        }
    })
}

fn lines(meanings: &[Meaning]) -> Vec<Line> {
    let mut lines = Vec::new();
    for meaning in meanings.iter().take(KINDS) {
        lines.push(Line { text: meaning.kind.clone(), value: meaning.language.clone(), ..Line::default() });
        for (at, sense) in meaning.senses.iter().take(SENSES).enumerate() {
            let text = |text| Line { text, ..Line::default() };
            lines.extend(wrap(&format!("{}. {}", at + 1, sense.text), "    ").into_iter().map(text));
            if !sense.example.is_empty() {
                lines.extend(wrap(&format!("    “{}”", sense.example), "    ").into_iter().map(text));
            }
        }
        if let Some(sense) = meaning.senses.iter().find(|sense| !sense.base.is_empty()) {
            lines.push(Line { text: sense.base.clone(), value: "Look up".into(), word: sense.base.clone() });
        }
    }
    lines
}

/// Rows of the panel are one line high.
fn wrap(text: &str, indent: &str) -> Vec<String> {
    let start = &text[..text.len() - text.trim_start().len()];
    let mut rows = vec![start.to_owned()];
    for word in text.split_whitespace() {
        let row = rows.last_mut().expect("there is always one");
        let empty = row.trim().is_empty();
        if !empty && row.chars().count() + 1 + word.chars().count() > WIDE {
            rows.push(format!("{indent}{word}"));
        } else {
            if !empty {
                row.push(' ');
            }
            row.push_str(word);
        }
    }
    rows
}

/// What the viewer asks about while a video plays.
#[cfg(not(target_os = "android"))]
#[derive(Debug, Default)]
pub struct Asked {
    /// The last line that was shown.
    pub line: String,
    /// The word whose meaning is open, and its rows once they are there.
    word: String,
    found: Option<Vec<Line>>,
    /// The video waits only for this.
    waits: bool,
}

#[cfg(not(target_os = "android"))]
impl crate::app::App {
    /// Remembers the line that is shown, because it is gone before anyone can ask about it.
    pub fn note_line(&mut self) {
        let (Some(player), Some(playing)) = (&self.player, &mut self.playing) else { return };
        let asking = matches!(playing.panel, Some(crate::panels::Panel::Words | crate::panels::Panel::Meaning));
        if let Some(line) = player.line().filter(|_| !asking) {
            playing.asked.line = line;
        }
    }

    pub fn open_words(&mut self) {
        self.note_line();
        let Some(playing) = &self.playing else { return };
        if words(&playing.asked.line).is_empty() {
            return self.player_notice("No subtitles were shown yet");
        }
        // A party goes on without the one who looks something up.
        let alone = !crate::party::seen().is_some_and(|seen| seen.in_step);
        if alone && !playing.state.paused {
            self.toggle_pause();
            if let Some(playing) = &mut self.playing {
                playing.asked.waits = true;
            }
        }
        self.open_panel(crate::panels::Panel::Words);
    }

    /// Goes on with the video, unless it was paused before.
    pub fn end_asking(&mut self) {
        let Some(playing) = &mut self.playing else { return };
        if std::mem::take(&mut playing.asked.waits) && playing.state.paused {
            self.toggle_pause();
        }
    }

    pub fn word_rows(&self) -> Vec<crate::TrackRow> {
        let line = self.playing.as_ref().map(|playing| playing.asked.line.as_str()).unwrap_or_default();
        let row = |word: String| crate::TrackRow { title: word.into(), ..Default::default() };
        words(line).into_iter().map(row).collect()
    }

    pub fn meaning_rows(&self) -> Vec<crate::TrackRow> {
        let row =
            |title: &str, value: &str| crate::TrackRow { title: title.into(), value: value.into(), selected: false };
        let Some(playing) = &self.playing else { return Vec::new() };
        match &playing.asked.found {
            None => vec![row("Searching…", "")],
            Some(found) if found.is_empty() => vec![row("The dictionary doesn't have this word", "")],
            Some(found) => found.iter().map(|line| row(&line.text, &line.value)).collect(),
        }
    }

    /// Lights the word whose meaning was open.
    pub fn back_to_word(&mut self) {
        let Some(playing) = &mut self.playing else { return };
        self.row = words(&playing.asked.line).iter().position(|word| *word == playing.asked.word).unwrap_or(0);
        playing.track_scroll = crate::input::follow(0, self.row, crate::panels::ROWS);
    }

    /// OK on a word of the line, or on the one that a word is a form of.
    pub fn choose_word(&mut self, row: usize) {
        let Some(playing) = &mut self.playing else { return };
        let asked = &mut playing.asked;
        let word = match playing.panel {
            Some(crate::panels::Panel::Words) => words(&asked.line).into_iter().nth(row),
            _ => asked.found.iter().flatten().nth(row).map(|line| line.word.clone()),
        };
        let Some(word) = word.filter(|word| !word.is_empty()) else { return };
        (asked.word, asked.found) = (word.clone(), None);
        let spoken = playing.tracks.iter().find(|track| !track.audio && track.selected);
        let language = spoken.map(|track| track.language.clone()).unwrap_or_default();
        self.open_panel(crate::panels::Panel::Meaning);
        let client = self.client.clone();
        self.spawn(async move {
            let found = look(&client, &word, &language).await;
            crate::app::post(move |app| {
                let Some(playing) = app.playing.as_mut().filter(|playing| playing.asked.word == word) else { return };
                playing.asked.found = Some(found.unwrap_or_else(|error| {
                    eprintln!("No meaning for a word: {error}");
                    vec![Line { text: error.to_string(), ..Line::default() }]
                }));
                app.show_player();
            });
        });
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn ran() -> Value {
        json!({
            "en": [{"partOfSpeech": "Verb", "language": "English", "definitions": [
                {"definition": "<span class=\"form-of-definition use-with-mention\">simple past of <span class=\"form-of-definition-link\"><i><a rel=\"mw:WikiLink\" href=\"/wiki/run#English\" title=\"run\">run</a></i></span></span> &amp; go",
                 "parsedExamples": [{"example": "She <b>ran</b> home."}]},
                {"definition": ""},
            ]}],
            "nl": [
                {"partOfSpeech": "Noun", "language": "Dutch", "definitions": [{"definition": "a <a title=\"x\">thing</a>"}]},
                {"partOfSpeech": "Verb", "language": "Dutch", "definitions": []},
            ],
        })
    }

    #[test]
    fn a_page_becomes_rows() {
        let rows = lines(&read(&ran()));
        let shown: Vec<_> = rows.iter().map(|row| (row.text.as_str(), row.value.as_str(), row.word.as_str())).collect();
        assert_eq!(
            shown,
            [
                ("Verb", "English", ""),
                ("1. simple past of run & go", "", ""),
                ("    “She ran home.”", "", ""),
                ("run", "Look up", "run"),
                ("Noun", "Dutch", ""),
                ("1. a thing", "", ""),
            ]
        );
        assert_eq!(read(&Value::Null), []);
    }

    #[test]
    fn a_line_falls_apart_into_words() {
        assert_eq!(words("<i>Don’t go,</i> 'Anna'!<br>Go 42 km"), ["Don’t", "go", "Anna", "Go", "km"]);
        assert_eq!(words("{\\an8}L'été — déjà?"), ["L'été", "déjà"]);
        assert_eq!(words("हिन्दी में"), ["हिन्दी", "में"]);
        assert!(words("♪ 1, 2 ♪").is_empty());
    }

    #[test]
    fn tags_and_signs_are_left_out() {
        assert_eq!(
            plain("<style data-x>.a{b}</style><i>a</i>&nbsp;&quot;b&quot;\n &#39;c&#x27; &lt;d&gt;"),
            "a \"b\" 'c' <d>"
        );
        assert_eq!(plain("R&D < 5"), "R&D < 5");
    }

    #[test]
    fn small_letters_come_first_but_not_in_german() {
        assert_eq!(spellings("RAN", "fr"), ["ran", "RAN", "Ran"]);
        assert_eq!(spellings("Ran", "de"), ["Ran", "ran"]);
        assert_eq!(spellings("ran", ""), ["ran", "Ran"]);
    }

    #[test]
    fn long_meanings_take_more_rows() {
        let rows = wrap("1. to move quickly on two feet, faster than a walk, with both feet off the ground", "    ");
        assert!(rows.len() == 2 && rows.iter().all(|row| row.chars().count() <= WIDE), "{rows:?}");
        assert!(rows[1].starts_with("    "));
    }
}
