//! Reads the quality of a stream from the text add-ons send, and puts the best match first.

use std::cmp::Reverse;

use nuvio_core::streams::Stream;

use crate::screen::Hdr;

#[derive(Debug, Clone, Default, PartialEq)]
pub struct Facts {
    /// Vertical lines, or 0 when the add-on doesn't say.
    pub lines: u32,
    pub tags: Vec<&'static str>,
    pub bytes: u64,
    pub seeds: Option<u32>,
    /// Filmed in a cinema, or a similar early copy.
    pub poor: bool,
    /// Already on the user's debrid service, so it starts at once.
    pub cached: bool,
}

impl Facts {
    pub fn read(stream: &Stream) -> Self {
        let hints = &stream.behavior_hints;
        let text = [&stream.name, &stream.title, &stream.description, &hints.filename]
            .into_iter()
            .flatten()
            .map(String::as_str)
            .collect::<Vec<_>>()
            .join("\n");
        let upper = text.to_uppercase();
        let words: Vec<&str> =
            upper.split(|c: char| !c.is_alphanumeric() && c != '+').filter(|word| !word.is_empty()).collect();
        let has = |names: &[&str]| words.iter().any(|word| names.contains(word));
        let lines = if has(&["2160P", "4K", "UHD"]) {
            2160
        } else if has(&["1440P"]) {
            1440
        } else if has(&["1080P", "1080I", "FHD"]) {
            1080
        } else if has(&["720P"]) {
            720
        } else if has(&["576P", "480P", "360P", "SD"]) {
            480
        } else {
            0
        };
        let mut tags = Vec::new();
        for (tag, names) in [
            ("Dolby Vision", &["DV", "DOVI"][..]),
            ("HDR", &["HDR", "HDR10", "HDR10+", "HLG"]),
            ("Atmos", &["ATMOS"]),
            ("HEVC", &["HEVC", "X265", "H265"]),
            ("AV1", &["AV1"]),
        ] {
            if has(names) || (tag == "Dolby Vision" && upper.contains("DOLBY VISION")) {
                tags.push(tag);
            }
        }
        Self {
            lines,
            tags,
            bytes: hints.video_size.and_then(|size| u64::try_from(size).ok()).unwrap_or_else(|| size_in(&upper)),
            seeds: text.split_once('👤').and_then(|(_, rest)| leading_number(rest)),
            poor: has(&["CAM", "HDCAM", "TS", "HDTS", "TELESYNC", "TELECINE", "SCR", "SCREENER", "CAMRIP"]),
            cached: stream.is_direct_debrid()
                || text.contains('⚡')
                || ["[RD+]", "[PM+]", "[AD+]", "[TB+]", "[DL+]"].iter().any(|mark| upper.contains(mark)),
        }
    }

    pub fn quality(&self) -> &'static str {
        match self.lines {
            2160 => "4K",
            1440 => "1440p",
            1080 => "1080p",
            720 => "720p",
            480 => "SD",
            _ => "Video",
        }
    }

    /// How badly the colours suit the screen: films made for it are 0.
    fn colour_misfit(&self, screen: Hdr) -> u8 {
        let has = |name| self.tags.contains(&name);
        match (has("HDR"), has("Dolby Vision")) {
            (hdr, vision) if (hdr && screen.hdr) || (vision && screen.dolby_vision) => 0,
            (false, false) => 1,
            // Has a layer that other players can turn into standard colours.
            (true, _) => 2,
            // Dolby Vision alone may come out green and purple.
            (false, true) => 3,
        }
    }

    pub fn size(&self) -> String {
        if self.bytes == 0 { String::new() } else { size(self.bytes) }
    }
}

/// Such as "1.4 GB".
pub fn size(bytes: u64) -> String {
    const GB: f64 = 1024.0 * 1024.0 * 1024.0;
    let bytes = bytes as f64;
    if bytes >= GB { format!("{:.1} GB", bytes / GB) } else { format!("{:.0} MB", bytes / GB * 1024.0) }
}

/// Orders streams for playing: ones that start at once, then the best quality up to `max_quality`,
/// then the ones more people share. The add-on's own order settles the rest.
/// Files over `most_bytes` come after the others, unless that is 0. Among equal ones, those whose colours
/// suit `screen` come first, when it is known.
pub fn sort(streams: &mut [(Stream, Facts)], max_quality: u32, most_bytes: u64, screen: Option<Hdr>) {
    streams.sort_by_key(|(stream, facts)| {
        let over = (max_quality > 0 && facts.lines > max_quality) || (most_bytes > 0 && facts.bytes > most_bytes);
        let instant = facts.cached || !stream.is_unresolved_torrent();
        let healthy = facts.seeds.is_none_or(|seeds| seeds >= 5);
        (
            facts.poor,
            stream.opens_externally(),
            Reverse(instant),
            !healthy,
            over,
            if over { facts.lines } else { u32::MAX - facts.lines },
            screen.map_or(0, |screen| facts.colour_misfit(screen)),
            Reverse(facts.seeds.unwrap_or(0).min(200) / 20),
        )
    });
}

/// How the list is ordered once the viewer chose to.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub enum Order {
    #[default]
    Best,
    Largest,
    Smallest,
    Shared,
}

impl Order {
    /// The next one a press leads to. How many share a file only says something when there are torrents.
    pub fn next(self, torrents: bool) -> Self {
        match self {
            Self::Best => Self::Largest,
            Self::Largest => Self::Smallest,
            Self::Smallest if torrents => Self::Shared,
            Self::Smallest | Self::Shared => Self::Best,
        }
    }

    pub fn name(self) -> &'static str {
        match self {
            Self::Best => "Best first",
            Self::Largest => "Largest first",
            Self::Smallest => "Smallest first",
            Self::Shared => "Most shared first",
        }
    }

    /// Early copies stay last in every order, and so do streams that don't say what is asked for.
    pub fn apply(self, shown: &mut [usize], found: &[(Stream, Facts)]) {
        let last = |facts: &Facts, unknown: bool| (facts.poor, unknown);
        shown.sort_by_key(|index| {
            let facts = &found[*index].1;
            match self {
                Self::Best => (last(facts, false), 0),
                Self::Largest => (last(facts, facts.bytes == 0), u64::MAX - facts.bytes),
                Self::Smallest => (last(facts, facts.bytes == 0), facts.bytes),
                Self::Shared => (last(facts, facts.seeds.is_none()), u64::MAX - u64::from(facts.seeds.unwrap_or(0))),
            }
        });
    }
}

/// Whether everything in `wanted` appears in what the add-on says about a stream.
pub fn mentions(stream: &Stream, facts: &Facts, wanted: &str) -> bool {
    if wanted.trim().is_empty() {
        return true;
    }
    let told = [&stream.name, &stream.title, &stream.description, &stream.behavior_hints.filename];
    let told = told.into_iter().flatten().map(String::as_str).chain([stream.addon_name.as_str(), facts.quality()]);
    let told = told.chain(facts.tags.iter().copied()).collect::<Vec<_>>().join("\n").to_lowercase();
    wanted.to_lowercase().split_whitespace().all(|word| told.contains(word))
}

/// The largest file of this length that plays without waiting on a line this fast, in bytes each second.
/// 0 when the length or the line isn't known.
pub fn fitting(speed: f64, runtime: &str) -> u64 {
    // Scenes differ, so the line has to be faster than the average.
    const SPARE: f64 = 1.4;
    (speed / SPARE * f64::from(seconds(runtime))) as u64
}

/// The length in texts such as "1h 41m", "101 min" or "52m".
fn seconds(runtime: &str) -> u32 {
    let (mut minutes, mut number) = (0, String::new());
    let lower = runtime.to_lowercase();
    for letter in lower.chars() {
        match letter {
            '0'..='9' => number.push(letter),
            ' ' => {}
            _ => {
                let count: u32 = std::mem::take(&mut number).parse().unwrap_or(0);
                minutes += if letter == 'h' { count * 60 } else { count };
            }
        }
    }
    minutes += number.parse().unwrap_or(0);
    if minutes < 24 * 60 { minutes * 60 } else { 0 }
}

fn leading_number(text: &str) -> Option<u32> {
    let digits: String = text.trim_start().chars().take_while(char::is_ascii_digit).collect();
    digits.parse().ok()
}

/// The first size such as "1.4 GB" in the text.
fn size_in(upper: &str) -> u64 {
    for (unit, bytes) in [("GB", 1u64 << 30), ("GIB", 1 << 30), ("MB", 1 << 20), ("MIB", 1 << 20)] {
        for (at, _) in upper.match_indices(unit) {
            let before = upper[..at].trim_end();
            let start = before
                .rfind(|c: char| !c.is_ascii_digit() && c != '.' && c != ',')
                .map_or(0, |index| index + before[index..].chars().next().map_or(1, char::len_utf8));
            if let Ok(number) = before[start..].replace(',', ".").parse::<f64>() {
                return (number * bytes as f64) as u64;
            }
        }
    }
    0
}

#[cfg(test)]
mod tests {
    use super::*;

    fn stream(name: &str, description: &str, torrent: bool) -> (Stream, Facts) {
        let stream = Stream {
            name: Some(name.into()),
            description: Some(description.into()),
            url: (!torrent).then(|| "https://a.test/v.mkv".into()),
            info_hash: torrent.then(|| "a".repeat(40)),
            ..Stream::default()
        };
        let facts = Facts::read(&stream);
        (stream, facts)
    }

    #[test]
    fn reads_common_add_on_text() {
        let (_, facts) = stream("Addon\n4k DV | HDR", "Film.2024.2160p.x265\n👤 41 💾 14.2 GB ⚙️ Site", true);
        assert_eq!((facts.quality(), facts.size().as_str(), facts.seeds), ("4K", "14.2 GB", Some(41)));
        assert_eq!(facts.tags, ["Dolby Vision", "HDR", "HEVC"]);
        assert!(!facts.poor);
        let (_, facts) = stream("X", "Film HDCAM 700 MB", false);
        assert!(facts.poor);
        assert_eq!(facts.size(), "700 MB");
        assert_eq!(stream("TSUNAMI", "", false).1.lines, 0);
        assert!(!stream("TSUNAMI", "", false).1.poor);
    }

    #[test]
    fn puts_files_the_line_cannot_carry_last() {
        assert_eq!([seconds("1h 41m"), seconds("101 min"), seconds("52m"), seconds("90")], [6060, 6060, 3120, 5400]);
        assert_eq!(seconds(""), 0);
        let mut streams =
            vec![stream("4K", "14.2 GB", false), stream("1080p", "2.1 GB", false), stream("720p", "900 MB", false)];
        sort(&mut streams, 0, fitting(1e6, "1h 41m"), None);
        let names: Vec<_> = streams.iter().map(|(stream, _)| stream.name.clone().unwrap()).collect();
        assert_eq!(names, ["1080p", "720p", "4K"]);
        assert_eq!(fitting(0.0, "1h"), 0);
    }

    #[test]
    fn best_match_starts_at_once_and_respects_the_limit() {
        let names = |streams: &[(Stream, Facts)]| -> Vec<String> {
            streams.iter().map(|(stream, _)| stream.name.clone().unwrap()).collect()
        };
        let mut streams = vec![
            stream("dead 4K", "👤 1", true),
            stream("torrent 1080p", "👤 90", true),
            stream("web 720p", "", false),
            stream("web 4K", "", false),
            stream("cam 1080p", "CAM", false),
        ];
        sort(&mut streams, 0, 0, None);
        assert_eq!(names(&streams), ["web 4K", "web 720p", "torrent 1080p", "dead 4K", "cam 1080p"]);
        sort(&mut streams, 1080, 0, None);
        assert_eq!(names(&streams)[0], "web 720p");
    }

    #[test]
    fn colours_the_screen_can_show_come_first() {
        let order = |hdr, dolby_vision| {
            let mut streams = vec![
                stream("4K DV", "", false),
                stream("4K HDR", "", false),
                stream("4K", "", false),
                stream("4K DV HDR", "", false),
                stream("1080p", "", false),
            ];
            sort(&mut streams, 0, 0, Some(Hdr { hdr, dolby_vision }));
            streams.iter().map(|(stream, _)| stream.name.clone().unwrap()).collect::<Vec<_>>()
        };
        assert_eq!(order(false, false), ["4K", "4K HDR", "4K DV HDR", "4K DV", "1080p"]);
        assert_eq!(order(true, false), ["4K HDR", "4K DV HDR", "4K", "4K DV", "1080p"]);
        assert_eq!(order(true, true), ["4K DV", "4K HDR", "4K DV HDR", "4K", "1080p"]);
    }

    #[test]
    fn the_viewer_orders_and_searches_the_list() {
        let stream = |name: &str| {
            let stream = Stream { name: Some(name.into()), addon_name: "Shelf".into(), ..Stream::default() };
            let facts = Facts::read(&stream);
            (stream, facts)
        };
        let found = [
            stream("1080p 2 GB 👤 9"),
            stream("4K HDR 20 GB 👤 3"),
            stream("720p"),
            stream("CAM 1 GB"),
            stream("720p 900 MB"),
        ];
        let ordered = |order: Order| {
            let mut shown: Vec<usize> = (0..found.len()).collect();
            order.apply(&mut shown, &found);
            shown
        };
        assert_eq!(ordered(Order::Best), [0, 1, 2, 4, 3]);
        assert_eq!(ordered(Order::Largest), [1, 0, 4, 2, 3]);
        assert_eq!(ordered(Order::Smallest), [4, 0, 1, 2, 3]);
        assert_eq!(ordered(Order::Shared), [0, 1, 2, 4, 3]);
        assert_eq!(Order::Smallest.next(false), Order::Best);
        let fits = |wanted: &str| found.iter().filter(|(stream, facts)| mentions(stream, facts, wanted)).count();
        assert_eq!((fits(""), fits("hdr 4k"), fits("shelf"), fits("720p mb"), fits("flac")), (5, 1, 5, 1, 0));
    }
}
