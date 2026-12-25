//! Finds what is on now in a TV guide (an XMLTV file). Those hold up to a gigabyte of programmes,
//! of which the app needs a day for the channels in its playlist.

use std::collections::{HashMap, HashSet};
use std::fs::File;
use std::io::{self, BufRead, BufReader, BufWriter, Read, Write};
use std::path::Path;
use std::sync::LazyLock;

use encoding_rs::{Encoding, UTF_8};
use flate2::bufread::MultiGzDecoder;
use memchr::memmem;
use quick_xml::escape::resolve_predefined_entity;
use quick_xml::events::{BytesStart, Event};
use quick_xml::{Reader, XmlVersion};
use regex::Regex;

use crate::text::{is_space, trim};

/// Damaged or hostile files stop here.
const MAX_UNPACKED: u64 = 1 << 30;

/// Which part of a guide to keep.
#[derive(Debug, Clone, uniffi::Record)]
pub struct GuideRequest {
    /// The guide ids of the playlist's channels in lower case, one per line.
    pub ids: String,
    /// The channels' names as [`guide_name`] writes them, one per line.
    pub names: String,
    pub now_ms: i64,
    pub ahead_ms: i64,
    pub max_per_channel: u32,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Programme {
    pub title: String,
    pub start_ms: i64,
    pub end_ms: i64,
}

#[derive(Debug, Default, PartialEq, Eq)]
pub struct Guide {
    /// By guide id in lower case, in time order.
    pub programmes: HashMap<String, Vec<Programme>>,
    /// Guide ids by channel name, for channels without a usable id.
    pub ids_by_name: HashMap<String, String>,
}

impl Guide {
    /// Reads the guide in the file at `path`, zipped or not. What comes before damage is kept.
    pub fn read_file(path: &Path, request: &GuideRequest) -> io::Result<Self> {
        let mut file = BufReader::with_capacity(1 << 16, File::open(path)?);
        if !file.fill_buf()?.starts_with(&[0x1f, 0x8b]) {
            return Ok(Self::read(file.take(MAX_UNPACKED), request));
        }
        let mut unpacked = BufReader::with_capacity(1 << 16, MultiGzDecoder::new(file).take(MAX_UNPACKED));
        unpacked.fill_buf()?;
        Ok(Self::read(unpacked, request))
    }

    pub fn read(xml: impl BufRead, request: &GuideRequest) -> Self {
        let mut collector = Collector::new(request);
        // An error means that the rest is damaged.
        let _ = collector.read(xml);
        collector.guide()
    }

    /// Writes the guide as lines, after `header`.
    pub fn write_file(&self, path: &Path, header: &str) -> io::Result<()> {
        let mut out = BufWriter::new(File::create(path)?);
        writeln!(out, "{header}")?;
        for (name, id) in &self.ids_by_name {
            writeln!(out, "n\t{name}\t{}", on_one_line(id))?;
        }
        for (id, programmes) in &self.programmes {
            writeln!(out, "c\t{}", on_one_line(id))?;
            for programme in programmes {
                writeln!(out, "{}\t{}\t{}", programme.start_ms, programme.end_ms, on_one_line(&programme.title))?;
            }
        }
        out.flush()
    }
}

fn on_one_line(text: &str) -> String {
    if text.contains(['\t', '\n', '\r']) { text.replace(is_space, " ") } else { text.to_owned() }
}

struct Collector<'a> {
    request: &'a GuideRequest,
    ids: HashSet<&'a str>,
    names: HashSet<&'a str>,
    ids_from_names: HashSet<String>,
    guide: Guide,
}

impl<'a> Collector<'a> {
    fn new(request: &'a GuideRequest) -> Self {
        Self {
            request,
            ids: request.ids.lines().collect(),
            names: request.names.lines().collect(),
            ids_from_names: HashSet::new(),
            guide: Guide::default(),
        }
    }

    fn guide(mut self) -> Guide {
        for programmes in self.guide.programmes.values_mut() {
            programmes.sort_by_key(|programme| programme.start_ms);
        }
        self.guide
    }

    fn read(&mut self, xml: impl BufRead) -> quick_xml::Result<()> {
        let mut xml = Reader::from_reader(Utf8::new(xml)?);
        let config = xml.config_mut();
        config.check_end_names = false;
        config.allow_dangling_amp = true;
        let mut buffer = Vec::new();
        loop {
            buffer.clear();
            let element = match xml.read_event_into(&mut buffer)? {
                Event::Start(element) => element,
                Event::Eof => return Ok(()),
                _ => continue,
            };
            match element.name().as_ref() {
                "channel" => {
                    let id = attribute(&element, "id").unwrap_or_default();
                    for name in child_texts(&mut xml, "display-name")? {
                        self.add_channel(trim(&id), &name);
                    }
                }
                "programme" => {
                    let id = attribute(&element, "channel").unwrap_or_default();
                    let id = trim(&id).to_lowercase();
                    let is_wanted = self.ids.contains(id.as_str()) || self.ids_from_names.contains(&id);
                    let time = |name| attribute(&element, name).as_deref().and_then(guide_time);
                    let times = if is_wanted { time("start").zip(time("stop")) } else { None };
                    match times.filter(|&(start_ms, end_ms)| self.is_coming(start_ms, end_ms)) {
                        Some((start_ms, end_ms)) => {
                            if let Some(title) = child_texts(&mut xml, "title")?.into_iter().next() {
                                self.add_programme(id, Programme { title, start_ms, end_ms });
                            }
                        }
                        // Most of a guide is not needed, so this decides how long reading takes.
                        None => xml.get_mut().skip_to(b"</programme")?,
                    }
                }
                _ => {}
            }
        }
    }

    fn add_channel(&mut self, id: &str, display_name: &str) {
        let name = guide_name(display_name);
        if name.is_empty() || !self.names.contains(name.as_str()) || self.guide.ids_by_name.contains_key(&name) {
            return;
        }
        let id = id.to_lowercase();
        self.ids_from_names.insert(id.clone());
        self.guide.ids_by_name.insert(name, id);
    }

    fn is_coming(&self, start_ms: i64, end_ms: i64) -> bool {
        let GuideRequest { now_ms, ahead_ms, .. } = *self.request;
        end_ms > start_ms && end_ms > now_ms && start_ms < now_ms + ahead_ms
    }

    fn add_programme(&mut self, id: String, programme: Programme) {
        let programmes = self.guide.programmes.entry(id).or_default();
        if programmes.len() >= self.request.max_per_channel as usize {
            // Guides are usually in time order. If not, the earliest programmes stay.
            let latest = programmes.iter().enumerate().rev().max_by_key(|(_, programme)| programme.start_ms);
            match latest.map(|(index, latest)| (index, latest.start_ms)) {
                Some((index, start_ms)) if start_ms > programme.start_ms => programmes.remove(index),
                _ => return,
            };
        }
        programmes.push(programme);
    }
}

fn attribute(element: &BytesStart, name: &str) -> Option<String> {
    let attribute = element.try_get_attribute(name).ok()??;
    // A bare `&`, as in a link, is not valid. It stays as it is.
    let value = attribute.normalized_value(XmlVersion::Implicit1_0).unwrap_or(attribute.value);
    Some(value.into_owned())
}

/// From an element's start to its end: the texts of its direct children called `child`.
fn child_texts(xml: &mut Reader<impl BufRead>, child: &str) -> quick_xml::Result<Vec<String>> {
    let mut texts = Vec::new();
    let mut buffer = Vec::new();
    let mut depth = 0;
    let mut text: Option<String> = None;
    loop {
        buffer.clear();
        let event = xml.read_event_into(&mut buffer)?;
        match &event {
            Event::Start(element) => {
                if depth == 0 && element.name().as_ref() == child {
                    text = Some(String::new());
                }
                depth += 1;
            }
            Event::End(_) if depth == 0 => return Ok(texts),
            Event::End(_) => {
                depth -= 1;
                if depth == 0
                    && let Some(text) = text.take()
                {
                    texts.extend(Some(trim(&text).to_owned()).filter(|text| !text.is_empty()));
                }
            }
            Event::Eof => return Ok(texts),
            event => {
                let Some(text) = &mut text else { continue };
                match event {
                    Event::Text(part) => text.push_str(&part.xml10_content()),
                    Event::CData(part) => text.push_str(&part.xml10_content()),
                    Event::GeneralRef(name) => {
                        if let Some(character) = name.resolve_char_ref()? {
                            text.push(character);
                        } else {
                            match resolve_predefined_entity(name) {
                                Some(value) => text.push_str(value),
                                None => text.extend(["&", name, ";"]),
                            }
                        }
                    }
                    _ => {}
                }
            }
        }
    }
}

/// A document as UTF-8, whatever its encoding. What does not fit the encoding becomes `U+FFFD`.
struct Utf8<R> {
    source: R,
    decoder: encoding_rs::Decoder,
    text: Vec<u8>,
    read: usize,
    filled: usize,
}

impl<R: BufRead> Utf8<R> {
    fn new(mut source: R) -> io::Result<Self> {
        let encoding = declared_encoding(source.fill_buf()?);
        let decoder = encoding.unwrap_or(UTF_8).new_decoder();
        Ok(Self { source, decoder, text: vec![0; 1 << 16], read: 0, filled: 0 })
    }
}

impl<R: BufRead> Utf8<R> {
    /// Reads more behind what is still unread. Returns whether there was more.
    fn read_more(&mut self) -> io::Result<bool> {
        self.text.copy_within(self.read..self.filled, 0);
        (self.read, self.filled) = (0, self.filled - self.read);
        loop {
            let bytes = self.source.fill_buf()?;
            let is_last = bytes.is_empty();
            let (_, used, written, _) = self.decoder.decode_to_utf8(bytes, &mut self.text[self.filled..], is_last);
            self.source.consume(used);
            self.filled += written;
            if is_last {
                // A decoder can't be used again after its end.
                self.decoder = UTF_8.new_decoder_without_bom_handling();
            }
            if written > 0 || is_last {
                return Ok(written > 0);
            }
        }
    }

    /// Passes over everything before `target`, or everything if it does not come.
    fn skip_to(&mut self, target: &[u8]) -> io::Result<()> {
        loop {
            let unread = &self.text[self.read..self.filled];
            if let Some(position) = memmem::find(unread, target) {
                self.read += position;
                return Ok(());
            }
            // The end can be the start of `target`.
            self.read += unread.len().saturating_sub(target.len() - 1);
            if !self.read_more()? {
                self.read = self.filled;
                return Ok(());
            }
        }
    }
}

impl<R: BufRead> BufRead for Utf8<R> {
    fn fill_buf(&mut self) -> io::Result<&[u8]> {
        if self.read == self.filled {
            self.read_more()?;
        }
        Ok(&self.text[self.read..self.filled])
    }

    fn consume(&mut self, amount: usize) {
        self.read += amount;
    }
}

impl<R: BufRead> Read for Utf8<R> {
    fn read(&mut self, buffer: &mut [u8]) -> io::Result<usize> {
        let count = self.fill_buf()?.read(buffer)?;
        self.consume(count);
        Ok(count)
    }
}

/// The encoding that the XML declaration names. A byte order mark is the decoder's to find.
fn declared_encoding(start: &[u8]) -> Option<&'static Encoding> {
    static DECLARATION: LazyLock<regex::bytes::Regex> = LazyLock::new(|| {
        regex::bytes::Regex::new(r#"^\s*<\?xml[^>]*?\sencoding\s*=\s*["']([^"']+)"#).expect("valid pattern")
    });
    Encoding::for_label(DECLARATION.captures(start)?.get(1)?.as_bytes())
}

/// A channel name without case, spacing, punctuation or a quality mark, so "BBC One HD" finds
/// "BBC One".
pub fn guide_name(name: &str) -> String {
    static QUALITY: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"\b(sd|hd|fhd|uhd|4k|hevc|h265|1080p|720p)\b").expect("valid pattern"));
    static OTHER: LazyLock<Regex> =
        LazyLock::new(|| Regex::new(r"[^\p{L}\p{Nd}]|[\x{10000}-\x{10FFFF}]").expect("valid pattern"));
    let name = name.to_lowercase();
    OTHER.replace_all(&QUALITY.replace_all(&name, " "), "").into_owned()
}

/// An XMLTV time such as `20261224203000 +0100`, in UTC when it names no zone.
pub fn guide_time(text: &str) -> Option<i64> {
    let text = trim(text);
    let length = text.bytes().take_while(u8::is_ascii_digit).count();
    let (digits, zone) = text.split_at(length);
    if length != 12 && length != 14 {
        return None;
    }
    let part = |from: usize, to: usize| digits.get(from..to).map_or(Some(0), |part| part.parse::<i64>().ok());
    let (year, month, day) = (part(0, 4)?, part(4, 6)?, part(6, 8)?);
    if !(1..=12).contains(&month) || !(1..=31).contains(&day) {
        return None;
    }
    let seconds =
        days_since_epoch(year, month, day) * 86_400 + part(8, 10)? * 3_600 + part(10, 12)? * 60 + part(12, 14)?;
    Some((seconds - zone_offset(trim(zone))) * 1_000)
}

fn zone_offset(zone: &str) -> i64 {
    let digits: String = zone.chars().skip(1).filter(char::is_ascii_digit).collect();
    let (4, Ok(number)) = (digits.len(), digits.parse::<i64>()) else { return 0 };
    let seconds = number / 100 * 3_600 + number % 100 * 60;
    if zone.starts_with('-') { -seconds } else { seconds }
}

/// Days from 1970-01-01 in the Gregorian calendar (Howard Hinnant's `days_from_civil`).
fn days_since_epoch(year: i64, month: i64, day: i64) -> i64 {
    let year = if month <= 2 { year - 1 } else { year };
    let era = year.div_euclid(400);
    let year_of_era = year.rem_euclid(400);
    let day_of_year = (153 * ((month + 9) % 12) + 2) / 5 + day - 1;
    era * 146_097 + year_of_era * 365 + year_of_era / 4 - year_of_era / 100 + day_of_year - 719_468
}

#[cfg(test)]
mod tests {
    use super::*;

    const NOW: i64 = 1_766_620_800_000; // 2025-12-25 00:00 UTC

    fn request(ids: &str, names: &str) -> GuideRequest {
        GuideRequest {
            ids: ids.to_owned(),
            names: names.to_owned(),
            now_ms: NOW,
            ahead_ms: 24 * 3_600_000,
            max_per_channel: 4,
        }
    }

    fn programme(id: &str, start: &str, stop: &str, title: &str) -> String {
        format!(
            r#"<programme start="{start} +0000" stop="{stop} +0000" channel="{id}"><title>{title}</title></programme>"#
        )
    }

    fn titles(guide: &Guide, id: &str) -> Vec<String> {
        guide.programmes.get(id).into_iter().flatten().map(|programme| programme.title.clone()).collect()
    }

    #[test]
    fn keeps_what_is_on_for_the_channels_in_the_playlist() {
        let xml = [
            programme("BBC1.uk", "20251225010000", "20251225020000", "Later"),
            programme(
                "BBC1.uk",
                "20251224230000",
                "20251225010000",
                "<b>Now</b> &amp; <![CDATA[then]]> &#33; &eacute;",
            ),
            programme("BBC1.uk", "20251224220000", "20251224230000", "Over"),
            programme("BBC1.uk", "20251226000000", "20251226010000", "Tomorrow"),
            programme("other", "20251225010000", "20251225020000", "Other"),
            "<programme channel='bbc1.uk'/>".to_owned(),
        ]
        .concat();
        let guide = Guide::read(format!("<tv>{xml}</tv>").as_bytes(), &request("bbc1.uk", ""));
        assert_eq!(titles(&guide, "bbc1.uk"), ["Now & then ! &eacute;", "Later"]);
        assert_eq!(guide.programmes.len(), 1);
    }

    #[test]
    fn finds_channels_by_name() {
        let xml = format!(
            "<tv><channel id=' One.id '><display-name></display-name><display-name>BBC One HD</display-name>\
             <icon src='http://x/?a=1&b=2'/></channel><channel id='two'><display-name>bbc-one</display-name></channel>{}</tv>",
            programme("ONE.ID", "20251225010000", "20251225020000", "Found"),
        );
        let guide = Guide::read(xml.as_bytes(), &request("", "bbcone"));
        assert_eq!(guide.ids_by_name, HashMap::from([("bbcone".to_owned(), "one.id".to_owned())]));
        assert_eq!(titles(&guide, "one.id"), ["Found"]);
    }

    #[test]
    fn a_full_channel_keeps_its_earliest_programmes() {
        let xml: String = [5, 3, 6, 4, 2, 7, 1]
            .map(|hour| {
                programme("a", &format!("202512250{hour}0000"), &format!("202512250{hour}3000"), &hour.to_string())
            })
            .concat();
        let guide = Guide::read(format!("<tv>{xml}</tv>").as_bytes(), &request("a", ""));
        assert_eq!(titles(&guide, "a"), ["1", "2", "3", "4"]);
    }

    #[test]
    fn skips_over_what_is_not_needed() {
        // Longer than one read, so that ends and characters fall between two.
        let other = programme("other", "20251225010000", "20251225020000", "é".repeat(99).as_str()).repeat(3_000);
        let wanted =
            |minute: u32| programme("a", &format!("2025122501{minute}00"), "20251225020000", &minute.to_string());
        let xml = format!("<tv>{}{other}<programme channel='b'/>{}{other}{}</tv>", wanted(11), wanted(22), wanted(33));
        let guide = Guide::read(BufReader::with_capacity(1_001, xml.as_bytes()), &request("a", ""));
        assert_eq!(titles(&guide, "a"), ["11", "22", "33"]);
    }

    #[test]
    fn keeps_what_comes_before_damage() {
        let xml =
            format!("<tv>{}<programme channel=\"a\"><tit", programme("a", "20251225010000", "20251225020000", "Kept"));
        assert_eq!(titles(&Guide::read(xml.as_bytes(), &request("a", "")), "a"), ["Kept"]);
    }

    #[test]
    fn reads_other_encodings() {
        let body = programme("a", "20251225010000", "20251225020000", "Café");
        let latin = format!("<?xml version='1.0' encoding='ISO-8859-1'?><tv>{body}</tv>");
        let latin: Vec<u8> = latin.chars().map(|character| character as u8).collect();
        assert_eq!(titles(&Guide::read(latin.as_slice(), &request("a", "")), "a"), ["Café"]);

        let wide: Vec<u8> = format!("\u{feff}<tv>{body}</tv>").encode_utf16().flat_map(u16::to_le_bytes).collect();
        assert_eq!(titles(&Guide::read(wide.as_slice(), &request("a", "")), "a"), ["Café"]);

        let damaged = format!("<tv>{body}</tv>").replace("é", "~").into_bytes();
        let damaged: Vec<u8> = damaged.into_iter().map(|byte| if byte == b'~' { 0xe9 } else { byte }).collect();
        assert_eq!(titles(&Guide::read(damaged.as_slice(), &request("a", "")), "a"), ["Caf\u{fffd}"]);
    }

    #[test]
    fn reads_zipped_files_and_refuses_damaged_ones() {
        let folder = std::env::temp_dir().join(format!("nuvio-guide-{}", std::process::id()));
        std::fs::create_dir_all(&folder).unwrap();
        let (source, saved) = (folder.join("guide"), folder.join("saved"));
        let xml = format!("<tv>{}</tv>", programme("a", "20251225010000", "20251225020000", "A\ttitle"));
        let mut zip = flate2::write::GzEncoder::new(File::create(&source).unwrap(), flate2::Compression::fast());
        zip.write_all(xml.as_bytes()).unwrap();
        zip.finish().unwrap();

        Guide::read_file(&source, &request("a", "")).unwrap().write_file(&saved, "header").unwrap();
        let lines = std::fs::read_to_string(&saved).unwrap();
        std::fs::write(&source, [0x1f, 0x8b, 9, 9]).unwrap();
        let damaged = Guide::read_file(&source, &request("a", ""));
        std::fs::remove_dir_all(&folder).unwrap();

        assert_eq!(lines, "header\nc\ta\n1766624400000\t1766628000000\tA title\n");
        assert!(damaged.is_err());
    }

    #[test]
    fn reads_times() {
        assert_eq!(guide_time("20251225000000 +0000"), Some(NOW));
        assert_eq!(guide_time("202512250130 +0130"), Some(NOW));
        assert_eq!(guide_time(" 20251224190000 -0500"), Some(NOW));
        assert_eq!(guide_time("20251225000000"), Some(NOW));
        for invalid in ["", "20251325000000", "2025122500", "2025-12-25"] {
            assert_eq!(guide_time(invalid), None, "{invalid}");
        }
    }

    #[test]
    fn compares_names_without_quality_marks() {
        assert_eq!(guide_name("UK: BBC One (FHD) 4K"), "ukbbcone");
        assert_eq!(guide_name("ÉTÉ-2 HDTV"), "été2hdtv");
    }
}
