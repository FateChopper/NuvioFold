//! A JSON reader for addon responses.
//!
//! Addons send values strict readers refuse, such as `NaN` from Python or raw line breaks inside
//! strings. The Kotlin app reads those, so this does too: a primitive keeps its raw text and
//! whether it was quoted, and is only interpreted when a field is read.

use std::borrow::Cow;
use std::fmt;

const MAX_DEPTH: usize = 256;

#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Error(pub(crate) String);

impl Error {
    pub(crate) fn new(message: impl Into<String>) -> Self {
        Self(message.into())
    }
}

impl fmt::Display for Error {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str(&self.0)
    }
}

impl std::error::Error for Error {}

pub type Result<T> = std::result::Result<T, Error>;

#[derive(Debug, Clone, PartialEq)]
pub enum Json<'a> {
    Null,
    Primitive { text: Cow<'a, str>, quoted: bool },
    Array(Vec<Json<'a>>),
    Object(Object<'a>),
}

impl<'a> Json<'a> {
    pub fn parse(input: &'a str) -> Result<Self> {
        let mut reader = Reader { input, position: 0 };
        let value = reader.value(0)?;
        match reader.next_token() {
            None => Ok(value),
            Some(_) => Err(reader.unexpected()),
        }
    }

    pub fn as_object(&self) -> Option<&Object<'a>> {
        match self {
            Json::Object(object) => Some(object),
            _ => None,
        }
    }

    pub fn as_array(&self) -> Option<&[Json<'a>]> {
        match self {
            Json::Array(items) => Some(items),
            _ => None,
        }
    }

    /// The text of any primitive; `None` for null, objects and arrays.
    pub fn text(&self) -> Option<&str> {
        match self {
            Json::Primitive { text, .. } => Some(text),
            _ => None,
        }
    }

    /// The text of a quoted string only.
    pub fn quoted_text(&self) -> Option<&str> {
        match self {
            Json::Primitive { text, quoted: true } => Some(text),
            _ => None,
        }
    }

    pub fn bool(&self) -> Option<bool> {
        let text = self.text()?;
        if text.eq_ignore_ascii_case("true") {
            Some(true)
        } else if text.eq_ignore_ascii_case("false") {
            Some(false)
        } else {
            None
        }
    }

    /// A whole number, also from an exponent such as `1e3`.
    pub fn long(&self) -> Option<i64> {
        let text = self.text()?.trim_matches([' ', '\n', '\r', '\t']);
        let Some((mantissa, exponent)) = text.split_once(['e', 'E']) else {
            return whole_number(text);
        };
        let value = whole_number(mantissa)? as f64 * 10f64.powi(exponent.parse().ok()?);
        (value.fract() == 0.0 && value.abs() < i64::MAX as f64).then_some(value as i64)
    }

    pub fn int(&self) -> Option<i32> {
        self.long()?.try_into().ok()
    }

    /// The text of a primitive. An object or array here makes the whole response invalid.
    pub(crate) fn strict_text(&self) -> Result<Option<&str>> {
        match self {
            Json::Array(_) | Json::Object(_) => Err(Error::new("Expected a single value, found a list or object")),
            _ => Ok(self.text()),
        }
    }
}

/// Digits with an optional minus sign. Unlike `str::parse`, a plus sign is refused.
fn whole_number(text: &str) -> Option<i64> {
    if text.starts_with('+') { None } else { text.parse().ok() }
}

#[derive(Debug, Clone, Default, PartialEq)]
pub struct Object<'a>(Vec<(Cow<'a, str>, Json<'a>)>);

impl<'a> Object<'a> {
    pub fn get(&self, name: &str) -> Option<&Json<'a>> {
        self.0.iter().find(|(key, _)| key == name).map(|(_, value)| value)
    }

    pub fn entries(&self) -> impl Iterator<Item = (&str, &Json<'a>)> {
        self.0.iter().map(|(key, value)| (key.as_ref(), value))
    }

    /// A repeated key keeps its place and takes the last value.
    fn insert(&mut self, name: Cow<'a, str>, value: Json<'a>) {
        match self.0.iter_mut().find(|(key, _)| *key == name) {
            Some((_, existing)) => *existing = value,
            None => self.0.push((name, value)),
        }
    }

    pub(crate) fn object(&self, name: &str) -> Option<&Object<'a>> {
        self.get(name)?.as_object()
    }

    pub(crate) fn array(&self, name: &str) -> &[Json<'a>] {
        self.get(name).and_then(Json::as_array).unwrap_or_default()
    }

    fn strict(&self, name: &str) -> Result<Option<&Json<'a>>> {
        let value = self.get(name);
        if let Some(value) = value {
            value.strict_text()?;
        }
        Ok(value)
    }

    pub(crate) fn text(&self, name: &str) -> Result<Option<&str>> {
        Ok(self.strict(name)?.and_then(Json::text))
    }

    pub(crate) fn string(&self, name: &str) -> Result<Option<String>> {
        Ok(self.text(name)?.map(str::to_owned))
    }

    pub(crate) fn bool(&self, name: &str) -> Result<Option<bool>> {
        Ok(self.strict(name)?.and_then(Json::bool))
    }

    /// A whole number, also accepting a leading plus sign.
    pub(crate) fn signed_int(&self, name: &str) -> Result<Option<i32>> {
        Ok(self.strict(name)?.and_then(|value| value.int().or_else(|| value.text()?.parse().ok())))
    }

    /// Like [`Object::signed_int`], for sizes past 2 GB.
    pub(crate) fn signed_long(&self, name: &str) -> Result<Option<i64>> {
        Ok(self.strict(name)?.and_then(|value| value.long().or_else(|| value.text()?.parse().ok())))
    }

    /// The non-blank texts of a list; empty when the field isn't a list.
    pub(crate) fn strings(&self, name: &str) -> Result<Vec<String>> {
        strings(self.array(name))
    }
}

pub(crate) fn strings(items: &[Json]) -> Result<Vec<String>> {
    items
        .iter()
        .filter_map(|item| match item.strict_text() {
            Ok(text) => text.filter(crate::text::not_blank).map(|text| Ok(text.to_owned())),
            Err(error) => Some(Err(error)),
        })
        .collect()
}

struct Reader<'a> {
    input: &'a str,
    /// Always on a character boundary.
    position: usize,
}

impl<'a> Reader<'a> {
    fn bytes(&self) -> &'a [u8] {
        &self.input.as_bytes()[self.position..]
    }

    /// Skips whitespace and returns the next byte without consuming it.
    fn next_token(&mut self) -> Option<u8> {
        let bytes = self.bytes();
        let blank = bytes.iter().take_while(|b| matches!(b, b' ' | b'\n' | b'\r' | b'\t')).count();
        self.position += blank;
        bytes.get(blank).copied()
    }

    fn take(&mut self, expected: u8) -> Result<()> {
        if self.next_token() != Some(expected) {
            return Err(self.unexpected());
        }
        self.position += 1;
        Ok(())
    }

    fn value(&mut self, depth: usize) -> Result<Json<'a>> {
        if depth > MAX_DEPTH {
            return Err(Error::new("JSON is nested too deeply"));
        }
        match self.next_token() {
            Some(b'{') => self.object(depth),
            Some(b'[') => self.array(depth),
            Some(b'"') => Ok(Json::Primitive { text: self.string()?, quoted: true }),
            _ => self.literal(),
        }
    }

    fn object(&mut self, depth: usize) -> Result<Json<'a>> {
        self.take(b'{')?;
        let mut object = Object::default();
        if self.next_token() == Some(b'}') {
            self.position += 1;
            return Ok(Json::Object(object));
        }
        loop {
            let key = self.string()?;
            self.take(b':')?;
            object.insert(key, self.value(depth + 1)?);
            if self.end_of_items(b'}')? {
                return Ok(Json::Object(object));
            }
        }
    }

    fn array(&mut self, depth: usize) -> Result<Json<'a>> {
        self.take(b'[')?;
        let mut items = Vec::new();
        if self.next_token() == Some(b']') {
            self.position += 1;
            return Ok(Json::Array(items));
        }
        loop {
            items.push(self.value(depth + 1)?);
            if self.end_of_items(b']')? {
                return Ok(Json::Array(items));
            }
        }
    }

    /// Consumes a comma (false) or the closing character (true).
    fn end_of_items(&mut self, close: u8) -> Result<bool> {
        match self.next_token() {
            Some(found) if found == b',' || found == close => {
                self.position += 1;
                Ok(found == close)
            }
            _ => Err(self.unexpected()),
        }
    }

    fn literal(&mut self) -> Result<Json<'a>> {
        let ends = |b: &u8| *b <= b' ' || matches!(b, b',' | b':' | b'{' | b'}' | b'[' | b']' | b'"' | b'\\');
        let text = self.take_until(ends);
        match text {
            "" => Err(self.unexpected()),
            "null" => Ok(Json::Null),
            _ => Ok(Json::Primitive { text: Cow::Borrowed(text), quoted: false }),
        }
    }

    /// The text up to the first byte that `ends` it, which must be ASCII, or up to the end.
    fn take_until(&mut self, ends: impl Fn(&u8) -> bool) -> &'a str {
        let bytes = self.bytes();
        let start = self.position;
        self.position += bytes.iter().position(ends).unwrap_or(bytes.len());
        &self.input[start..self.position]
    }

    /// Borrows from the input unless the string has escapes.
    fn string(&mut self) -> Result<Cow<'a, str>> {
        self.take(b'"')?;
        let is_special = |b: &u8| matches!(b, b'"' | b'\\');
        let mut text = Cow::Borrowed(self.take_until(is_special));
        // \u escapes are UTF-16 units; characters outside the BMP arrive as two of them.
        let mut units: Vec<u16> = Vec::new();
        loop {
            match self.bytes().first() {
                Some(b'"') => {
                    flush(&mut units, &mut text);
                    self.position += 1;
                    return Ok(text);
                }
                Some(_) => match self.escape()? {
                    Escape::Unit(unit) => units.push(unit),
                    Escape::Char(c) => {
                        flush(&mut units, &mut text);
                        text.to_mut().push(c);
                    }
                },
                None => return Err(self.unexpected()),
            }
            let plain = self.take_until(is_special);
            if !plain.is_empty() {
                flush(&mut units, &mut text);
                text.to_mut().push_str(plain);
            }
        }
    }

    /// Reads an escape, starting at its backslash.
    fn escape(&mut self) -> Result<Escape> {
        let c = match self.bytes().get(1) {
            Some(c @ (b'"' | b'\\' | b'/')) => *c as char,
            Some(b'b') => '\u{8}',
            Some(b'f') => '\u{c}',
            Some(b'n') => '\n',
            Some(b'r') => '\r',
            Some(b't') => '\t',
            Some(b'u') => {
                let digits = self.bytes().get(2..6).filter(|digits| digits.iter().all(u8::is_ascii_hexdigit));
                let digits = digits.ok_or_else(|| Error::new("Invalid \\u escape in JSON"))?;
                self.position += 6;
                let unit = digits.iter().fold(0, |unit, digit| unit * 16 + (*digit as char).to_digit(16).unwrap_or(0));
                return Ok(Escape::Unit(unit as u16));
            }
            _ => return Err(Error::new("Invalid escape in JSON")),
        };
        self.position += 2;
        Ok(Escape::Char(c))
    }

    fn unexpected(&self) -> Error {
        match self.input[self.position..].chars().next() {
            Some(c) => Error::new(format!("Unexpected '{c}' in JSON")),
            None => Error::new("JSON ended early"),
        }
    }
}

enum Escape {
    Unit(u16),
    Char(char),
}

fn flush(units: &mut Vec<u16>, text: &mut Cow<'_, str>) {
    if !units.is_empty() {
        text.to_mut().push_str(&String::from_utf16_lossy(units));
        units.clear();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn text(input: &str) -> Option<String> {
        Json::parse(input).unwrap().text().map(str::to_owned)
    }

    #[test]
    fn keeps_the_raw_text_of_numbers_and_python_literals() {
        assert_eq!(text("1.0").as_deref(), Some("1.0"));
        assert_eq!(text("NaN").as_deref(), Some("NaN"));
        assert_eq!(Json::parse("null"), Ok(Json::Null));
        assert_eq!(text("\"null\"").as_deref(), Some("null"));
    }

    #[test]
    fn reads_escapes_raw_line_breaks_and_surrogate_pairs() {
        assert_eq!(text("\"a\\n\\u00e9\nb\"").as_deref(), Some("a\né\nb"));
        assert_eq!(text(r#""\ud83c\udfac""#).as_deref(), Some("🎬"));
    }

    #[test]
    fn a_repeated_key_takes_the_last_value() {
        let json = Json::parse(r#"{"a": 1, "b": 2, "a": 3}"#).unwrap();
        let entries: Vec<_> = json.as_object().unwrap().entries().map(|(k, v)| (k, v.int())).collect();
        assert_eq!(entries, [("a", Some(3)), ("b", Some(2))]);
    }

    #[test]
    fn whole_numbers() {
        let long = |input: &str| Json::parse(input).unwrap().long();
        assert_eq!(long("1e3"), Some(1000));
        assert_eq!(long("\"42\""), Some(42));
        assert_eq!(long("\" 12 \""), Some(12));
        assert_eq!(long("1.5"), None);
        assert_eq!(long("15e-1"), None);
        assert_eq!(Json::parse("3000000000").unwrap().int(), None);
    }

    #[test]
    fn refuses_broken_json_without_overflowing() {
        for input in ["", "{", "[1,]", "{a:1}", "{\"a\":1,}", "[1] 2", "\"\\x\"", "{\"a\" 1}"] {
            assert!(Json::parse(input).is_err(), "{input}");
        }
        assert!(Json::parse(&"[".repeat(1_000_000)).is_err());
    }
}
