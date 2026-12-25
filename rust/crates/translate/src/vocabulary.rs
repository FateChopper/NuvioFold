//! Cuts text into the pieces a model knows and joins them again: a reader for SentencePiece's unigram models.

use std::collections::HashMap;

use anyhow::{Context, Result, ensure};

/// Ends every sentence.
pub const END: u32 = 0;
pub const UNKNOWN: u32 = 1;

const SPACE: char = '\u{2581}';
/// How much less likely than the rarest piece a character is that no piece covers.
const UNKNOWN_PENALTY: f32 = 10.0;

#[derive(Debug, Clone, Copy, PartialEq)]
enum Kind {
    Normal,
    Unknown,
    Control,
    UserDefined,
    Unused,
    Byte,
}

pub struct Vocabulary {
    pieces: Vec<(String, f32, Kind)>,
    ids: HashMap<String, u32>,
    /// The longest piece, in bytes.
    longest: usize,
    lowest: f32,
    bytes: Option<Box<[u32; 256]>>,
    rules: Rules,
}

impl Vocabulary {
    pub fn read(data: &[u8]) -> Result<Self> {
        let mut pieces = Vec::new();
        let mut rules = Rules::default();
        for field in Fields(data) {
            match field? {
                (1, Value::Bytes(piece)) => pieces.push(read_piece(piece)?),
                (3, Value::Bytes(spec)) => rules = Rules::read(spec)?,
                _ => {}
            }
        }
        ensure!(pieces.len() > 2, "This vocabulary is empty");
        let usable = |kind| matches!(kind, Kind::Normal | Kind::UserDefined);
        let ids: HashMap<_, _> = pieces
            .iter()
            .enumerate()
            .filter(|(_, (_, _, kind))| usable(*kind))
            .map(|(id, (piece, _, _))| (piece.clone(), id as u32))
            .collect();
        let normal = || pieces.iter().filter(|(_, _, kind)| *kind == Kind::Normal).map(|(_, score, _)| *score);
        let lowest = normal().fold(f32::INFINITY, f32::min);
        let highest = normal().fold(f32::NEG_INFINITY, f32::max);
        let longest = ids.keys().map(String::len).max().unwrap_or(1);
        for (piece, score, kind) in &mut pieces {
            if *kind == Kind::UserDefined {
                *score = piece.len() as f32 * highest - 0.1;
            }
        }
        let first_byte = pieces.iter().position(|(_, _, kind)| *kind == Kind::Byte);
        let bytes = first_byte.map(|_| {
            let mut table = Box::new([UNKNOWN; 256]);
            for (id, (piece, _, kind)) in pieces.iter().enumerate() {
                if *kind == Kind::Byte
                    && let Some(byte) = byte_of(piece)
                {
                    table[usize::from(byte)] = id as u32;
                }
            }
            table
        });
        Ok(Self { pieces, ids, longest, lowest, bytes, rules })
    }

    pub fn len(&self) -> usize {
        self.pieces.len()
    }

    /// The likeliest way to cut `text` into pieces, without the end of the sentence.
    pub fn encode(&self, text: &str) -> Vec<u32> {
        let text = self.rules.apply(text);
        // For each position, the best way there: its score, where its last piece starts and which one that is.
        let mut best: Vec<Option<(f32, usize, u32)>> = vec![None; text.len() + 1];
        best[0] = Some((0.0, 0, UNKNOWN));
        for (start, letter) in text.char_indices() {
            let Some((score, ..)) = best[start] else { continue };
            let mut offer = |end: usize, score: f32, id: u32| {
                if best[end].is_none_or(|(known, ..)| score > known) {
                    best[end] = Some((score, start, id));
                }
            };
            let single = start + letter.len_utf8();
            let mut covered = false;
            let mut end = start;
            for letter in text[start..].chars() {
                end += letter.len_utf8();
                if end - start > self.longest {
                    break;
                }
                if let Some(&id) = self.ids.get(&text[start..end]) {
                    covered |= end == single;
                    offer(end, score + self.pieces[id as usize].1, id);
                }
            }
            if !covered {
                offer(single, score + self.lowest - UNKNOWN_PENALTY, UNKNOWN);
            }
        }
        let mut parts = Vec::new();
        let mut end = text.len();
        while end > 0 {
            let Some((_, start, id)) = best[end] else { break };
            parts.push((id, start..end));
            end = start;
        }
        let mut ids = Vec::with_capacity(parts.len());
        for (id, range) in parts.into_iter().rev() {
            match &self.bytes {
                Some(bytes) if id == UNKNOWN => ids.extend(text[range].bytes().map(|byte| bytes[usize::from(byte)])),
                // Unknown letters in a row count as one.
                _ if id == UNKNOWN && ids.last() == Some(&UNKNOWN) => {}
                _ => ids.push(id),
            }
        }
        ids
    }

    pub fn decode(&self, ids: &[u32]) -> String {
        let mut text = Vec::new();
        for &id in ids {
            match self.pieces.get(id as usize) {
                Some((piece, _, Kind::Byte)) => text.extend(byte_of(piece)),
                Some((piece, _, Kind::Normal | Kind::UserDefined)) => text.extend_from_slice(piece.as_bytes()),
                _ => {}
            }
        }
        String::from_utf8_lossy(&text).replace(SPACE, " ").trim().to_owned()
    }
}

/// The byte that a piece such as `<0x0A>` stands for.
fn byte_of(piece: &str) -> Option<u8> {
    u8::from_str_radix(piece.strip_prefix("<0x")?.strip_suffix('>')?, 16).ok()
}

fn read_piece(data: &[u8]) -> Result<(String, f32, Kind)> {
    let (mut piece, mut score, mut kind) = (String::new(), 0.0, Kind::Normal);
    for field in Fields(data) {
        match field? {
            (1, Value::Bytes(text)) => piece = String::from_utf8(text.to_vec())?,
            (2, Value::Four(bits)) => score = f32::from_bits(bits),
            (3, Value::Number(number)) => {
                kind = match number {
                    2 => Kind::Unknown,
                    3 => Kind::Control,
                    4 => Kind::UserDefined,
                    5 => Kind::Unused,
                    6 => Kind::Byte,
                    _ => Kind::Normal,
                }
            }
            _ => {}
        }
    }
    Ok((piece, score, kind))
}

/// How text is tidied before it is cut: other ways to write the same letter become one, spaces are joined.
struct Rules {
    /// A trie of what is replaced, as in the Darts library.
    trie: Vec<u32>,
    /// What replaces it, each ending with a zero.
    replacements: Vec<u8>,
    space_first: bool,
    join_spaces: bool,
}

impl Default for Rules {
    fn default() -> Self {
        Self { trie: Vec::new(), replacements: Vec::new(), space_first: true, join_spaces: true }
    }
}

impl Rules {
    fn read(data: &[u8]) -> Result<Self> {
        let mut rules = Self::default();
        for field in Fields(data) {
            match field? {
                (2, Value::Bytes(map)) if !map.is_empty() => {
                    let (size, rest) = map.split_first_chunk::<4>().context("The spelling rules are cut off")?;
                    let size = u32::from_le_bytes(*size) as usize;
                    let trie = rest.get(..size).context("The spelling rules are cut off")?;
                    rules.trie = trie.as_chunks::<4>().0.iter().map(|unit| u32::from_le_bytes(*unit)).collect();
                    rules.replacements = rest[size..].to_vec();
                }
                (3, Value::Number(on)) => rules.space_first = on != 0,
                (4, Value::Number(on)) => rules.join_spaces = on != 0,
                _ => {}
            }
        }
        Ok(rules)
    }

    /// The longest start of `text` that is replaced: its length and the replacement.
    fn longest(&self, text: &[u8]) -> Option<(usize, &str)> {
        let offset = |unit: u32| ((unit >> 10) << ((unit & (1 << 9)) >> 6)) as usize;
        let mut found = None;
        let mut at = offset(*self.trie.first()?);
        for (index, &byte) in text.iter().enumerate() {
            if byte == 0 {
                break;
            }
            at ^= usize::from(byte);
            let Some(&unit) = self.trie.get(at) else { break };
            if unit & (1 << 31 | 0xFF) != u32::from(byte) {
                break;
            }
            at ^= offset(unit);
            if unit >> 8 & 1 == 1
                && let Some(leaf) = self.trie.get(at)
            {
                found = Some((index + 1, (leaf & 0x7FFF_FFFF) as usize));
            }
        }
        let (length, start) = found?;
        let rest = self.replacements.get(start..)?;
        let end = rest.iter().position(|byte| *byte == 0)?;
        Some((length, std::str::from_utf8(&rest[..end]).ok()?))
    }

    fn apply(&self, text: &str) -> String {
        let mut plain = String::with_capacity(text.len());
        let mut rest = text;
        while let Some(letter) = rest.chars().next() {
            match self.longest(rest.as_bytes()).filter(|(length, _)| rest.is_char_boundary(*length)) {
                Some((length, replacement)) => {
                    plain.push_str(replacement);
                    rest = &rest[length..];
                }
                None => {
                    plain.push(letter);
                    rest = &rest[letter.len_utf8()..];
                }
            }
        }
        let mut tidy = String::with_capacity(plain.len() + 3);
        if self.space_first && !plain.trim_matches(' ').is_empty() {
            tidy.push(SPACE);
        }
        let plain = if self.join_spaces { plain.trim_matches(' ') } else { &plain };
        for letter in plain.chars() {
            match letter {
                ' ' if self.join_spaces && tidy.ends_with(SPACE) => {}
                ' ' => tidy.push(SPACE),
                _ => tidy.push(letter),
            }
        }
        tidy
    }
}

enum Value<'a> {
    Number(u64),
    Four(u32),
    Bytes(&'a [u8]),
    Eight,
}

/// The fields of a protocol buffer message, by number.
struct Fields<'a>(&'a [u8]);

impl<'a> Fields<'a> {
    fn number(&mut self) -> Option<u64> {
        let mut value = 0;
        for shift in (0..64).step_by(7) {
            let (&byte, rest) = self.0.split_first()?;
            self.0 = rest;
            value |= u64::from(byte & 0x7F) << shift;
            if byte < 0x80 {
                return Some(value);
            }
        }
        None
    }

    fn take(&mut self, length: usize) -> Option<&'a [u8]> {
        let (taken, rest) = self.0.split_at_checked(length)?;
        self.0 = rest;
        Some(taken)
    }

    fn field(&mut self) -> Option<(u64, Value<'a>)> {
        let key = self.number()?;
        let value = match key & 7 {
            0 => Value::Number(self.number()?),
            1 => self.take(8).map(|_| Value::Eight)?,
            2 => {
                let length = usize::try_from(self.number()?).ok()?;
                Value::Bytes(self.take(length)?)
            }
            5 => Value::Four(u32::from_le_bytes(self.take(4)?.try_into().ok()?)),
            _ => return None,
        };
        Some((key >> 3, value))
    }
}

impl<'a> Iterator for Fields<'a> {
    type Item = Result<(u64, Value<'a>)>;

    fn next(&mut self) -> Option<Self::Item> {
        if self.0.is_empty() {
            return None;
        }
        let field = self.field().context("The vocabulary is damaged");
        if field.is_err() {
            self.0 = &[];
        }
        Some(field)
    }
}
