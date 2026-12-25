//! Turns the lines of a subtitle into another language and keeps what belongs to subtitles: who speaks, italics, the
//! place on the screen, and lines short enough to read.
//!
//! The models know whole sentences. So a sentence that runs over several captions is translated in one piece and shared
//! out again, and a caption with several sentences is cut up.

use std::ops::Range;

use crate::languages::Language;

/// One caption: when it shows, in milliseconds, and its text.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Cue {
    pub start: i64,
    pub end: i64,
    pub text: String,
}

/// Captions further apart than this don't share a sentence.
const PAUSE: i64 = 1_500;
/// The most captions that one sentence is shared out to, and its longest length in letters.
const MOST_CUES: usize = 4;
const MOST_LETTERS: usize = 220;
/// Longer lines are broken in two.
const LINE: usize = 42;
const LINE_UNSPACED: usize = 20;

/// Something one speaker says in one caption.
#[derive(Debug)]
struct Part {
    cue: usize,
    text: String,
    dash: bool,
}

/// What stands around a caption's text and comes back afterwards.
#[derive(Default)]
struct Frame {
    position: String,
    italic: bool,
    capitals: bool,
}

/// Removes tags such as `<i>` and `{\an8}`, noting what they said about the whole caption.
fn unwrap(text: &str) -> (Frame, String) {
    let mut frame = Frame::default();
    let mut plain = String::with_capacity(text.len());
    let mut rest = text.trim();
    frame.italic = rest.to_lowercase().trim_start_matches('{').contains("<i>") && {
        let lower = rest.to_lowercase();
        lower.ends_with("</i>") && (lower.starts_with("<i>") || lower.contains("}<i>"))
    };
    while let Some(letter) = rest.chars().next() {
        let close = match letter {
            '<' => {
                rest.find('>').filter(|_| rest[1..].starts_with(|next: char| next == '/' || next.is_ascii_alphabetic()))
            }
            '{' => rest.find('}').filter(|_| rest[1..].starts_with('\\')),
            _ => None,
        };
        if let Some(close) = close {
            let tag = &rest[..=close];
            if let Some(at) = tag.find("\\an").filter(|_| letter == '{') {
                frame.position = tag[at + 3..]
                    .chars()
                    .next()
                    .filter(char::is_ascii_digit)
                    .map_or_else(String::new, |place| format!("{{\\an{place}}}"));
            }
            rest = &rest[close + 1..];
        } else {
            plain.push(letter);
            rest = &rest[letter.len_utf8()..];
        }
    }
    for (code, sign) in [("&amp;", "&"), ("&lt;", "<"), ("&gt;", ">"), ("&nbsp;", " "), ("\\N", "\n"), ("\\h", " ")] {
        if plain.contains(code) {
            plain = plain.replace(code, sign);
        }
    }
    let letters = || plain.chars().filter(|letter| letter.is_alphabetic());
    // Models know capitals from headlines, and guess badly with them.
    frame.capitals = letters().count() > 3 && letters().any(char::is_uppercase) && !letters().any(char::is_lowercase);
    if frame.capitals {
        plain = sentence_case(&plain);
    }
    (frame, plain)
}

fn sentence_case(text: &str) -> String {
    let mut fresh = true;
    let mut result = String::with_capacity(text.len());
    for word in text.split_inclusive(char::is_whitespace) {
        let bare = word.trim_matches(|letter: char| !letter.is_alphanumeric());
        let is_i = bare == "I" || bare.starts_with("I'") || bare.starts_with("I’");
        for letter in word.chars() {
            if (fresh || is_i && letter == 'I') && letter.is_alphabetic() {
                result.push(letter);
                fresh = false;
            } else {
                result.extend(letter.to_lowercase());
            }
        }
        if word.trim_end().ends_with(['.', '!', '?', '…', '-']) {
            fresh = true;
        }
    }
    result
}

fn capitals(text: &str, language: Language) -> String {
    let text = text.to_uppercase();
    if language.code != "el" {
        return text;
    }
    // Greek capitals carry no accents.
    let bare = |letter| match letter {
        'Ά' => 'Α',
        'Έ' => 'Ε',
        'Ή' => 'Η',
        'Ί' => 'Ι',
        'Ό' => 'Ο',
        'Ύ' => 'Υ',
        'Ώ' => 'Ω',
        _ => letter,
    };
    text.chars().map(bare).collect()
}

fn is_dash(letter: char) -> bool {
    matches!(letter, '-' | '–' | '—' | '‐')
}

/// Cuts a caption into what each speaker says.
fn parts(cue: usize, text: &str) -> Vec<Part> {
    let mut parts: Vec<Part> = Vec::new();
    for line in text.lines().map(str::trim).filter(|line| !line.is_empty()) {
        let spoken = line.trim_start_matches(is_dash).trim_start();
        let dash = spoken.len() < line.len() && !spoken.is_empty();
        match parts.last_mut() {
            Some(last) if !dash => {
                last.text.push(' ');
                last.text.push_str(line);
            }
            _ => parts.push(Part { cue, text: if dash { spoken } else { line }.to_owned(), dash }),
        }
    }
    parts
}

fn ends_sentence(text: &str) -> bool {
    let bare = text.trim_end_matches(|letter: char| {
        letter.is_whitespace() || matches!(letter, '"' | '”' | '\'' | '’' | '»' | '」' | '』')
    });
    bare.ends_with([
        '.', '!', '?', '…', ':', ';', '。', '！', '？', '؟', '।', '۔', '♪', '♫', ')', ']', '）', '］', '-', '—', ';',
    ])
}

const TITLES: &[&str] =
    &["mr", "mrs", "ms", "dr", "st", "jr", "sr", "prof", "lt", "sgt", "col", "gen", "capt", "vs", "no", "mt"];

/// The sentences in a text, one after another.
fn sentences(text: &str) -> Vec<Range<usize>> {
    let mut found = Vec::new();
    let mut start = 0;
    let mut letters = text.char_indices().peekable();
    while let Some((at, letter)) = letters.next() {
        let end = at + letter.len_utf8();
        let ends = match letter {
            '。' | '！' | '？' | '।' | '۔' => true,
            '.' | '!' | '?' | '…' | '؟' => {
                let rest = &text[end..];
                let after = rest.trim_start_matches(['"', '”', '\'', '’', '»', ')', ']']);
                let next = after.trim_start();
                let word = text[start..at].rsplit(|letter: char| !letter.is_alphanumeric()).next().unwrap_or_default();
                let title = letter == '.'
                    && (TITLES.contains(&word.to_lowercase().as_str()) && word.starts_with(char::is_uppercase)
                        || word.chars().count() == 1 && word != "I");
                next.len() < after.len() && !title && !next.starts_with(char::is_lowercase)
            }
            _ => false,
        };
        if !ends {
            continue;
        }
        // Signs that follow belong to it.
        let mut stop = end;
        while let Some((at, letter)) = letters.next_if(|(_, letter)| {
            matches!(letter, '"' | '”' | '\'' | '’' | '»' | ')' | ']' | '」' | '』' | '。' | '！' | '？')
        }) {
            stop = at + letter.len_utf8();
        }
        found.push(start..stop);
        start = stop;
    }
    if !text[start..].trim().is_empty() {
        found.push(start..text.len());
    }
    found
}

/// Where to cut a translation so that each caption gets its share, going by how long the captions were.
fn share_out(text: &str, lengths: &[usize], unspaced: bool) -> Vec<String> {
    let letters: Vec<(usize, char)> = text.char_indices().collect();
    let all: usize = lengths.iter().sum::<usize>().max(1);
    let mut shares = Vec::new();
    let (mut start, mut before) = (0, 0);
    for (index, length) in lengths.iter().enumerate() {
        before += length;
        if index + 1 == lengths.len() {
            shares.push(text[start..].trim().to_owned());
            break;
        }
        let ideal = letters.len() * before / all;
        let cost = |place: usize| {
            // Rather after a sentence or a comma.
            let gain = match letters[place - 1].1 {
                '.' | '!' | '?' | '…' | '。' | '！' | '？' | '؟' | '।' => 12,
                ',' | ';' | ':' | '、' | '，' | '،' => 6,
                _ => 0,
            };
            place.abs_diff(ideal) as i64 - gain
        };
        let cut = (1..letters.len())
            .filter(|&place| letters[place].0 > start && (unspaced || letters[place].1.is_whitespace()))
            .min_by_key(|&place| cost(place))
            .map_or(text.len(), |place| letters[place].0);
        shares.push(text[start..cut].trim().to_owned());
        start = cut;
    }
    shares
}

/// Breaks a long line in two of about the same length.
fn wrap(text: &str, unspaced: bool) -> String {
    let count = text.chars().count();
    if count <= if unspaced { LINE_UNSPACED } else { LINE } {
        return text.to_owned();
    }
    let halves = share_out(text, &[1, 1], unspaced);
    halves.into_iter().filter(|half| !half.is_empty()).collect::<Vec<_>>().join("\n")
}

/// Whether there is anything to translate, rather than notes, numbers or dots.
fn has_words(text: &str) -> bool {
    text.chars().any(char::is_alphabetic)
}

/// Translates captions that follow each other. The result has the same number, each with the text for its time.
/// `translate` gets sentences and gives back as many.
pub fn translate_cues(cues: &[Cue], to: Language, translate: impl Fn(&[&str]) -> Vec<String>) -> Vec<String> {
    let (frames, texts): (Vec<_>, Vec<_>) = cues.iter().map(|cue| unwrap(&cue.text)).unzip();
    // What is said in one go: usually one part, or the parts of several captions.
    let mut runs: Vec<Vec<Part>> = Vec::new();
    for (index, text) in texts.iter().enumerate() {
        for (place, part) in parts(index, text).into_iter().enumerate() {
            let goes_on = place == 0
                && !part.dash
                && index > 0
                && cues[index].start - cues[index - 1].end < PAUSE
                && runs.last().is_some_and(|run| {
                    let last = &run[run.len() - 1];
                    let length: usize = run.iter().map(|part| part.text.chars().count()).sum();
                    last.cue == index - 1
                        && has_words(&last.text)
                        && has_words(&part.text)
                        && !ends_sentence(&last.text)
                        && run.len() < MOST_CUES
                        && length < MOST_LETTERS
                });
            match runs.last_mut() {
                Some(run) if goes_on => run.push(part),
                _ => runs.push(vec![part]),
            }
        }
    }

    let joined: Vec<String> =
        runs.iter().map(|run| run.iter().map(|part| part.text.as_str()).collect::<Vec<_>>().join(" ")).collect();
    let cuts: Vec<Vec<Range<usize>>> = joined.iter().map(|text| sentences(text)).collect();
    let asked: Vec<&str> = joined
        .iter()
        .zip(&cuts)
        .flat_map(|(text, cuts)| cuts.iter().map(|cut| text[cut.clone()].trim()))
        .filter(|sentence| has_words(sentence))
        .collect();
    let mut answers = translate(&asked).into_iter();

    let mut lines: Vec<Vec<(String, bool)>> = vec![Vec::new(); cues.len()];
    let unspaced = to.is_unspaced();
    for ((run, text), cuts) in runs.iter().zip(&joined).zip(&cuts) {
        let mut whole = String::new();
        for cut in cuts {
            let sentence = text[cut.clone()].trim();
            let answer = if has_words(sentence) { answers.next().unwrap_or_default() } else { String::new() };
            let said = if is_sane(sentence, &answer) { answer.trim() } else { sentence };
            if !whole.is_empty() && !unspaced {
                whole.push(' ');
            }
            // Some answers begin with a dash that nobody said.
            let dashed = sentence.starts_with(is_dash);
            whole.push_str(if dashed { said } else { said.trim_start_matches(is_dash).trim_start() });
        }
        let lengths: Vec<usize> = run.iter().map(|part| part.text.chars().count()).collect();
        let mut shares = share_out(&whole, &lengths, unspaced);
        if shares.iter().any(String::is_empty) {
            // Too short to share out, so it stays for all of them.
            shares.fill(whole);
        }
        for (part, share) in run.iter().zip(shares) {
            lines[part.cue].push((share, part.dash));
        }
    }
    lines
        .into_iter()
        .zip(frames)
        .map(|(lines, frame)| {
            let several = lines.len() > 1;
            let text: Vec<String> = lines
                .into_iter()
                .filter(|(text, _)| !text.is_empty())
                .map(|(text, dash)| {
                    if dash {
                        format!("- {text}")
                    } else if several {
                        text
                    } else {
                        wrap(&text, unspaced)
                    }
                })
                .collect();
            let mut text = text.join("\n");
            if frame.capitals {
                text = capitals(&text, to);
            }
            if text.is_empty() {
                text
            } else if frame.italic {
                format!("{}<i>{text}</i>", frame.position)
            } else {
                frame.position + &text
            }
        })
        .collect()
}

/// False for an empty answer, and for one that got stuck repeating itself.
fn is_sane(sentence: &str, answer: &str) -> bool {
    let (asked, given) = (sentence.chars().count(), answer.chars().count());
    given > 0 && given <= asked * 4 + 30
}

/// Reads SubRip and WebVTT, and the dialogue of ASS and SSA.
pub fn read(file: &str) -> Vec<Cue> {
    let file = file.trim_start_matches('\u{FEFF}').replace("\r\n", "\n").replace('\r', "\n");
    let mut cues = if file.contains("\nDialogue:") { read_ass(&file) } else { read_blocks(&file) };
    cues.retain(|cue| cue.end > cue.start && !cue.text.trim().is_empty());
    cues.sort_by_key(|cue| cue.start);
    cues
}

fn read_blocks(file: &str) -> Vec<Cue> {
    let mut cues: Vec<Cue> = Vec::new();
    let mut lines = file.lines().peekable();
    while let Some(line) = lines.next() {
        let Some((start, end)) = line.split_once("-->") else { continue };
        let end = end.split_whitespace().next().unwrap_or_default();
        let (Some(start), Some(end)) = (time(start), time(end)) else { continue };
        let mut text = Vec::new();
        while let Some(line) = lines.next_if(|line| !line.contains("-->")) {
            // An empty line ends a caption, unless what follows can't be the next one.
            if line.trim().is_empty() {
                break;
            }
            text.push(line.trim());
        }
        // Without an empty line in between, the next caption's number was taken for text.
        if lines.peek().is_some_and(|line| line.contains("-->"))
            && text.last().is_some_and(|line| line.parse::<u32>().is_ok())
        {
            text.pop();
        }
        cues.push(Cue { start, end, text: text.join("\n") });
    }
    cues
}

fn read_ass(file: &str) -> Vec<Cue> {
    let mut cues = Vec::new();
    // The usual order, unless the file says otherwise.
    let (mut start, mut end, mut text, mut count) = (1, 2, 9, 10);
    let mut events = false;
    for line in file.lines() {
        if line.starts_with('[') {
            events = line.trim().eq_ignore_ascii_case("[events]");
        } else if let Some(format) = line.strip_prefix("Format:").filter(|_| events) {
            let names: Vec<_> = format.split(',').map(|name| name.trim().to_lowercase()).collect();
            let find = |name: &str, usual| names.iter().position(|known| known == name).unwrap_or(usual);
            (start, end, text, count) = (find("start", 1), find("end", 2), find("text", 9), names.len());
        } else if let Some(values) = line.strip_prefix("Dialogue:") {
            let values: Vec<_> = values.splitn(count, ',').collect();
            let value = |index: usize| values.get(index).copied().unwrap_or_default();
            // Drawings aren't words.
            if let (Some(start), Some(end), false) =
                (time(value(start)), time(value(end)), value(text).contains("\\p1"))
            {
                cues.push(Cue {
                    start,
                    end,
                    text: value(text).replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " "),
                });
            }
        }
    }
    cues
}

/// Such as `00:01:02,345`, `01:02.345` or `0:01:02.34`.
fn time(text: &str) -> Option<i64> {
    let (whole, fraction) = text.trim().split_once([',', '.']).unwrap_or((text.trim(), "0"));
    let mut seconds = 0;
    for part in whole.split(':') {
        seconds = seconds * 60 + part.trim().parse::<i64>().ok()?;
    }
    let digits: String = fraction.chars().take_while(char::is_ascii_digit).chain("000".chars()).take(3).collect();
    Some(seconds * 1000 + digits.parse::<i64>().ok()?)
}

/// As a SubRip file.
pub fn write<'a>(cues: impl IntoIterator<Item = (&'a Cue, &'a str)>) -> String {
    let time = |all: i64| {
        let all = all.max(0);
        format!("{:02}:{:02}:{:02},{:03}", all / 3_600_000, all / 60_000 % 60, all / 1000 % 60, all % 1000)
    };
    let mut file = String::new();
    for (index, (cue, text)) in cues.into_iter().filter(|(_, text)| !text.is_empty()).enumerate() {
        file += &format!("{}\n{} --> {}\n{text}\n\n", index + 1, time(cue.start), time(cue.end));
    }
    file
}

#[cfg(test)]
mod tests {
    use super::*;

    fn cue(start: i64, end: i64, text: &str) -> Cue {
        Cue { start, end, text: text.into() }
    }

    /// Marks each sentence instead of translating it.
    fn mark(cues: &[Cue]) -> Vec<String> {
        let to = Language::find("el").unwrap();
        translate_cues(cues, to, |sentences| {
            sentences.iter().map(|sentence| format!("<{sentence}>").replace(['<', '>'], "~")).collect()
        })
    }

    #[test]
    fn cuts_sentences_where_they_end() {
        let cut =
            |text: &str| sentences(text).into_iter().map(|range| text[range].trim().to_owned()).collect::<Vec<_>>();
        assert_eq!(cut("Stop! Who are you? I'm Dr. Who."), ["Stop!", "Who are you?", "I'm Dr. Who."]);
        assert_eq!(cut("It costs 3.50, no more."), ["It costs 3.50, no more."]);
        assert_eq!(cut("I thought... maybe not."), ["I thought... maybe not."]);
        assert_eq!(cut("行くぞ！待って。"), ["行くぞ！", "待って。"]);
        assert_eq!(cut("\"Go.\" She left."), ["\"Go.\"", "She left."]);
    }

    #[test]
    fn a_sentence_over_two_captions_is_translated_whole() {
        let asked = std::cell::RefCell::new(Vec::new());
        let cues = [
            cue(0, 1000, "I would like to tell you"),
            cue(1100, 2000, "something important."),
            cue(9000, 9500, "Yes."),
        ];
        let to = Language::find("de").unwrap();
        let result = translate_cues(&cues, to, |sentences| {
            asked.borrow_mut().extend(sentences.iter().map(|sentence| (*sentence).to_owned()));
            vec!["Ich möchte dir etwas Wichtiges sagen.".into(), "Ja.".into()]
        });
        assert_eq!(*asked.borrow(), ["I would like to tell you something important.", "Yes."]);
        assert_eq!(result, ["Ich möchte dir etwas", "Wichtiges sagen.", "Ja."]);
    }

    #[test]
    fn captions_far_apart_stay_apart() {
        assert_eq!(mark(&[cue(0, 1000, "one"), cue(5000, 6000, "two")]), ["~one~", "~two~"]);
    }

    #[test]
    fn keeps_speakers_italics_and_place() {
        assert_eq!(mark(&[cue(0, 1, "- Who?\n- Me.")]), ["- ~Who?~\n- ~Me.~"]);
        assert_eq!(mark(&[cue(0, 1, "<i>Far away.</i>")]), ["<i>~Far away.~</i>"]);
        assert_eq!(mark(&[cue(0, 1, "{\\an8}<i>Up here.</i>")]), ["{\\an8}<i>~Up here.~</i>"]);
        assert_eq!(mark(&[cue(0, 1, "A <b>big</b> one.")]), ["~A big one.~"]);
        assert_eq!(mark(&[cue(0, 1, "♪ ♪")]), ["♪ ♪"]);
        assert_eq!(mark(&[cue(0, 1, "")]), [""]);
    }

    #[test]
    fn capitals_are_only_put_aside() {
        assert_eq!(sentence_case("WHAT DO I DO? RUN, I'M HERE!"), "What do I do? Run, I'm here!");
        assert_eq!(mark(&[cue(0, 1, "GET OUT!")]), ["~GET OUT!~"]);
        assert_eq!(capitals("Αστυνομία! Άνοιξε!", Language::find("el").unwrap()), "ΑΣΤΥΝΟΜΙΑ! ΑΝΟΙΞΕ!");
    }

    #[test]
    fn an_answer_that_repeats_itself_is_not_shown() {
        let to = Language::find("el").unwrap();
        let result = translate_cues(&[cue(0, 1, "Hm.")], to, |_| vec!["χα ".repeat(40)]);
        assert_eq!(result, ["Hm."]);
    }

    #[test]
    fn long_lines_are_broken_near_the_middle() {
        assert_eq!(wrap("Short.", false), "Short.");
        let long = wrap("This line is much too long to be shown in one piece on a screen.", false);
        assert_eq!(long.lines().count(), 2);
        assert!(long.lines().all(|line| line.chars().count() < 42));
        assert_eq!(wrap("これはとても長い字幕なので二行に分ける必要があります。", true).lines().count(), 2);
    }

    #[test]
    fn reads_the_usual_files() {
        let srt = "\u{FEFF}1\r\n00:00:01,000 --> 00:00:02,500\r\nHello\r\nthere\r\n\r\n2\r\n00:00:03,000 --> 00:00:04,000\r\nBye\r\n";
        let expected = [cue(1000, 2500, "Hello\nthere"), cue(3000, 4000, "Bye")];
        assert_eq!(read(srt), expected);
        let vtt =
            "WEBVTT\n\n00:01.000 --> 00:02.500 align:start\nHello\nthere\n\nnote\n00:00:03.000 --> 00:00:04.000\nBye\n";
        assert_eq!(read(vtt), expected);
        let ass = "[Script Info]\n\n[Events]\nFormat: Layer, Start, End, Style, Text\nDialogue: 0,0:00:01.00,0:00:02.50,Main,Hello\\Nthere\nDialogue: 0,0:00:03.00,0:00:04.00,Main,Bye\n";
        assert_eq!(read(ass), expected);
        assert_eq!(read(&write(expected.iter().map(|cue| (cue, cue.text.as_str())))), expected);
        assert_eq!(read("not a subtitle"), []);
    }
}
