//! Which words can follow from the words of a sentence. Choosing among a few hundred instead of all 32,000 is most of
//! what makes these models fast.

use anyhow::{Result, ensure};

use crate::vocabulary::END;

const MAGIC: u64 = 0xF11A_48D5_0134_17F5;
const HEADER: usize = 6 * 8;

pub struct Shortlist {
    /// The most frequent words, which always take part.
    common: u32,
    /// Where each word's list starts in `lists`, and one more for the end of the last.
    starts: Vec<u64>,
    lists: Vec<u32>,
}

impl Shortlist {
    pub fn read(data: &[u8]) -> Result<Self> {
        ensure!(data.len() >= HEADER, "The word list is cut off");
        let numbers: Vec<u64> =
            data[..HEADER].as_chunks::<8>().0.iter().map(|part| u64::from_le_bytes(*part)).collect();
        ensure!(numbers[0] == MAGIC, "This isn't a word list");
        let (starts, lists) = (numbers[4] as usize, numbers[5] as usize);
        let size = starts.checked_mul(8).and_then(|bytes| bytes.checked_add(lists.checked_mul(4)?));
        ensure!(size == Some(data.len() - HEADER), "The word list is cut off");
        let (first, second) = data[HEADER..].split_at(starts * 8);
        let starts: Vec<_> = first.as_chunks::<8>().0.iter().map(|part| u64::from_le_bytes(*part)).collect();
        let lists: Vec<_> = second.as_chunks::<4>().0.iter().map(|part| u32::from_le_bytes(*part)).collect();
        ensure!(
            starts.is_sorted() && starts.last().is_none_or(|end| *end <= lists.len() as u64),
            "The word list is damaged"
        );
        Ok(Self { common: numbers[2] as u32, starts, lists })
    }

    /// The words that can appear in the translation, in order. `shared` says that both languages use one vocabulary,
    /// so that names can stay as they are.
    pub fn choose(&self, sentence: &[u32], shared: bool, words: usize) -> Vec<u32> {
        let mut chosen: Vec<u32> = (0..self.common).collect();
        for &word in sentence.iter().chain([&END]) {
            if shared {
                chosen.push(word);
            }
            if let [start, end] = self.starts.get(word as usize..word as usize + 2).unwrap_or_default() {
                chosen.extend_from_slice(&self.lists[*start as usize..*end as usize]);
            }
        }
        chosen.sort_unstable();
        chosen.dedup();
        chosen.retain(|word| (*word as usize) < words);
        chosen
    }
}
