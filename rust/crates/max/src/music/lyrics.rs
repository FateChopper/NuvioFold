//! The words of a song: from its own file first, then from lrclib.net, which needs no account.

use reqwest::Client;
use serde_json::Value;

use super::find::{same_song, without_notes};
use super::song::{Kind, Song};
use crate::debrid::form;
use crate::sources::fetch;

const LARGEST: usize = 2 * 1024 * 1024;
const SERVICE: &str = match option_env!("NUVIO_MAX_LYRICS") {
    Some(pretend) => pretend,
    None => "https://lrclib.net",
};
/// Times belong to one recording. With a length that differs by more seconds they would run ahead or behind.
const IN_STEP: f64 = 3.0;
/// How early a line lights up, so that it can be read when it is sung.
const EARLY: f64 = 0.3;

#[derive(Debug, Clone, PartialEq)]
pub struct Line {
    /// In seconds.
    pub at: f64,
    pub text: String,
}

#[derive(Debug, Clone, Default, PartialEq)]
pub struct Lyrics {
    pub lines: Vec<Line>,
    /// The lines know when they are sung.
    pub timed: bool,
}

/// "1:02.35" in seconds.
fn time(stamp: &str) -> Option<f64> {
    let (minutes, seconds) = stamp.trim().split_once(':')?;
    let (minutes, seconds) = (minutes.parse::<u32>().ok()?, seconds.replace(':', ".").parse::<f64>().ok()?);
    (0.0..60.0).contains(&seconds).then(|| f64::from(minutes) * 60.0 + seconds)
}

/// Takes the times of single words out: "<00:12.00>Slow <00:12.40>tide".
fn without_word_times(text: &str) -> String {
    let mut parts = text.split('<');
    let mut plain = parts.next().unwrap_or_default().to_owned();
    for part in parts {
        match part.split_once('>') {
            Some((stamp, rest)) if time(stamp).is_some() => plain.push_str(rest),
            _ => {
                plain.push('<');
                plain.push_str(part);
            }
        }
    }
    plain.trim().to_owned()
}

impl Lyrics {
    /// Reads plain text, or text in which "[01:02.35]" stands before a line.
    pub fn read(text: &str) -> Self {
        let mut lines = Vec::new();
        let mut plain = Vec::new();
        let mut later = 0.0;
        for line in text.trim_start_matches('\u{feff}').lines() {
            let mut rest = line.trim();
            let mut times = Vec::new();
            let mut about = false;
            // A chorus has several times before it.
            while let Some((tag, after)) = rest.strip_prefix('[').and_then(|rest| rest.split_once(']')) {
                if let Some(at) = time(tag) {
                    times.push(at);
                } else if let Some((name, value)) = tag.split_once(':')
                    && ["ar", "ti", "al", "au", "by", "re", "ve", "length", "offset"].contains(&name.trim())
                {
                    about = true;
                    if name.trim() == "offset" {
                        later = value.trim().parse::<f64>().unwrap_or(0.0) / 1000.0;
                    }
                } else {
                    // Such as "[Chorus]".
                    break;
                }
                rest = after.trim_start();
            }
            let words = without_word_times(rest);
            if !about || !words.is_empty() {
                plain.push(words.clone());
            }
            lines.extend(times.into_iter().map(|at| Line { at, text: words.clone() }));
        }
        if lines.iter().any(|line| !line.text.is_empty()) {
            // A positive offset shows the lines sooner.
            lines.iter_mut().for_each(|line| line.at = (line.at - later).max(0.0));
            lines.sort_by(|one, other| one.at.total_cmp(&other.at));
            return Self { lines, timed: true };
        }
        while plain.last().is_some_and(String::is_empty) {
            plain.pop();
        }
        let from = plain.iter().position(|line| !line.is_empty()).unwrap_or(plain.len());
        let lines = plain.drain(from..).map(|text| Line { at: 0.0, text }).collect();
        Self { lines, timed: false }
    }

    pub fn is_empty(&self) -> bool {
        self.lines.is_empty()
    }

    /// The line that is sung at this time.
    pub fn at(&self, seconds: f64) -> Option<usize> {
        if !self.timed {
            return None;
        }
        self.lines.partition_point(|line| line.at <= seconds + EARLY).checked_sub(1)
    }

    fn without_times(mut self) -> Self {
        self.timed = false;
        self
    }
}

/// Stations name no single song, and what is spoken has no lyrics.
pub fn may_have(song: &Song) -> bool {
    song.kind == Kind::Song && !song.title.trim().is_empty() && !song.artist.trim().is_empty()
}

fn words_of(row: &Value, song: &Song) -> Option<Lyrics> {
    let text = |name: &str| row[name].as_str().filter(|text| !text.trim().is_empty());
    let length = row["duration"].as_f64().unwrap_or(0.0);
    let in_step = song.seconds <= 0.0 || length <= 0.0 || (song.seconds - length).abs() <= IN_STEP;
    let timed = text("syncedLyrics").map(Lyrics::read).filter(|lyrics| !lyrics.is_empty());
    let plain = || text("plainLyrics").map(Lyrics::read).filter(|lyrics| !lyrics.is_empty());
    match timed {
        Some(timed) if in_step => Some(timed),
        timed => plain().or(timed.map(Lyrics::without_times)),
    }
}

/// The best of several answers: the same song, with times if there are any, and with the closest length.
fn best(rows: &Value, song: &Song) -> Option<Lyrics> {
    let name = |row: &Value, name: &str| row[name].as_str().unwrap_or_default().to_owned();
    let fitting = rows.as_array()?.iter().filter_map(|row| {
        let seconds = row["duration"].as_f64().unwrap_or(0.0);
        let other = Song { title: name(row, "trackName"), artist: name(row, "artistName"), seconds, ..Song::default() };
        let words = same_song(song, &other).then(|| words_of(row, song)).flatten()?;
        Some((!words.timed, (song.seconds - seconds).abs(), words))
    });
    fitting.min_by(|one, other| one.0.cmp(&other.0).then(one.1.total_cmp(&other.1))).map(|(_, _, words)| words)
}

/// Asks lrclib.net, with the names of the song and its artist only.
pub async fn look(client: &Client, song: &Song) -> Option<Lyrics> {
    let names = [("track_name", without_notes(&song.title)), ("artist_name", without_notes(&song.artist))];
    let answer = fetch(client, &format!("{SERVICE}/api/search?{}", form(&names)), LARGEST).await.ok()?;
    best(&serde_json::from_slice(&answer).ok()?, song)
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::json;

    fn song(seconds: f64) -> Song {
        Song { title: "Slow Tide".into(), artist: "Mara Quill".into(), seconds, ..Song::default() }
    }

    #[test]
    fn times_are_read_and_put_in_order() {
        let text = "[ar:Mara Quill]\n[offset:500]\n[00:10.50]One\n[00:20.5][01:00]Again\n[00:30.50]\n[00:15.00]<00:15.00>Two <00:16.00>words";
        let words = Lyrics::read(text);
        let lines: Vec<_> = words.lines.iter().map(|line| (line.at, line.text.as_str())).collect();
        assert_eq!(lines, [(10.0, "One"), (14.5, "Two words"), (20.0, "Again"), (30.0, ""), (59.5, "Again")]);
        assert_eq!((words.at(2.0), words.at(10.0), words.at(25.0)), (None, Some(0), Some(2)));
    }

    #[test]
    fn plain_text_keeps_its_verses() {
        let words = Lyrics::read("\n[Chorus]\nOne < two\n\nThree\n\n");
        let lines: Vec<_> = words.lines.iter().map(|line| line.text.as_str()).collect();
        assert_eq!(lines, ["[Chorus]", "One < two", "", "Three"]);
        assert_eq!((words.timed, words.at(10.0)), (false, None));
        assert!(Lyrics::read(" \n[ar:Someone]\n").is_empty());
    }

    #[test]
    fn the_same_recording_is_chosen() {
        let row = |title: &str, seconds: f64, timed: &str| json!({ "trackName": title, "artistName": "Mara Quill", "duration": seconds, "plainLyrics": "Plain", "syncedLyrics": timed });
        let rows = json!([
            row("Slow Tide (Live)", 200.0, "[00:01.00]Live"),
            row("Slow Tide", 209.0, "[00:01.00]Longer"),
            row("Slow Tide", 201.0, "[00:01.00]Right"),
            row("Slow Tide", 200.0, ""),
        ]);
        assert_eq!(best(&rows, &song(200.0)).unwrap().lines[0].text, "Right");
        // The times of a longer recording would be wrong.
        let longer = json!([row("Slow Tide", 209.0, "[00:01.00]Longer")]);
        assert_eq!(best(&longer, &song(200.0)).unwrap(), Lyrics::read("Plain"));
        assert_eq!(best(&longer, &song(100.0)), None);
    }

    #[test]
    fn only_songs_are_looked_up() {
        assert!(may_have(&song(0.0)));
        assert!(!may_have(&Song { kind: Kind::Station, ..song(0.0) }));
        assert!(!may_have(&Song { artist: " ".into(), ..song(0.0) }));
    }
}
