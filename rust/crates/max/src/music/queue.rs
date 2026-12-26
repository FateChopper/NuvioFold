//! The songs that play one after the other.

use rand::seq::SliceRandom;

use super::song::{Kind, Song};

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub enum Repeat {
    #[default]
    Off,
    All,
    One,
}

#[derive(Debug, Clone, Default)]
pub struct Queue {
    pub songs: Vec<Song>,
    pub at: usize,
    pub shuffle: bool,
    pub repeat: Repeat,
    /// The songs' ids in the order they had before they were shuffled.
    order: Vec<String>,
}

impl Queue {
    /// Puts a list in place of what was there, and starts at one of its songs.
    pub fn fill(&mut self, songs: Vec<Song>, at: usize) {
        let mut seen = std::collections::HashSet::new();
        let first = songs.get(at).map(|song| song.id.clone());
        self.songs = songs.into_iter().filter(|song| seen.insert(song.id.clone())).collect();
        self.at = self.songs.iter().position(|song| Some(&song.id) == first.as_ref()).unwrap_or(0);
        self.order = self.songs.iter().map(|song| song.id.clone()).collect();
        if self.shuffle && self.can_mix() {
            self.mix();
        }
    }

    pub fn now(&self) -> Option<&Song> {
        self.songs.get(self.at)
    }

    /// Books, podcasts and stations are heard in their order.
    pub fn can_mix(&self) -> bool {
        self.now().is_none_or(|song| song.kind == Kind::Song)
    }

    /// The current song first, then the rest in any order.
    fn mix(&mut self) {
        if self.songs.is_empty() {
            return;
        }
        self.songs.swap(0, self.at);
        self.at = 0;
        self.songs[1..].shuffle(&mut rand::rng());
    }

    pub fn toggle_shuffle(&mut self) {
        self.shuffle = !self.shuffle;
        if self.shuffle {
            self.order = self.songs.iter().map(|song| song.id.clone()).collect();
            return self.mix();
        }
        let now = self.now().map(|song| song.id.clone());
        // Songs that were added since then stay at the end.
        let place = |song: &Song| self.order.iter().position(|id| *id == song.id).unwrap_or(usize::MAX);
        let mut songs = std::mem::take(&mut self.songs);
        songs.sort_by_key(place);
        self.songs = songs;
        self.at = self.songs.iter().position(|song| Some(&song.id) == now.as_ref()).unwrap_or(0);
    }

    pub fn next_repeat(&mut self) {
        self.repeat = match self.repeat {
            Repeat::Off => Repeat::All,
            Repeat::All => Repeat::One,
            Repeat::One => Repeat::Off,
        };
    }

    /// Adds a song right after the current one, or at the end. One that is there already moves.
    pub fn add(&mut self, song: Song, next: bool) {
        if self.now().is_some_and(|now| now.id == song.id) {
            return;
        }
        if let Some(old) = self.songs.iter().position(|known| known.id == song.id) {
            self.take(old);
        }
        let to = if next { (self.at + 1).min(self.songs.len()) } else { self.songs.len() };
        self.songs.insert(to, song);
    }

    /// Takes a song out. The current one stays.
    pub fn take(&mut self, at: usize) {
        if at >= self.songs.len() || at == self.at {
            return;
        }
        self.songs.remove(at);
        if at < self.at {
            self.at -= 1;
        }
    }

    /// The song that follows. `ended` when the last one played to its end, and nobody pressed a button.
    pub fn following(&self, ended: bool) -> Option<usize> {
        if ended && self.repeat == Repeat::One {
            return Some(self.at);
        }
        if self.at + 1 < self.songs.len() {
            return Some(self.at + 1);
        }
        (self.repeat != Repeat::Off && !self.songs.is_empty()).then_some(0)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn queue(ids: &str, at: usize) -> Queue {
        let mut queue = Queue::default();
        queue.fill(ids.chars().map(|id| Song { id: id.into(), ..Song::default() }).collect(), at);
        queue
    }

    fn ids(queue: &Queue) -> String {
        queue.songs.iter().map(|song| song.id.as_str()).collect()
    }

    #[test]
    fn songs_are_added_once() {
        let mut queue = queue("abcad", 1);
        assert_eq!(ids(&queue), "abcd");
        let song = |id: &str| Song { id: id.into(), ..Song::default() };
        queue.add(song("d"), true);
        assert_eq!(ids(&queue), "abdc");
        queue.add(song("a"), false);
        assert_eq!((ids(&queue).as_str(), queue.at), ("bdca", 0));
        queue.add(song("b"), false);
        assert_eq!(ids(&queue), "bdca");
        queue.take(0);
        queue.take(1);
        assert_eq!(ids(&queue), "bca");
    }

    #[test]
    fn shuffling_keeps_the_song_and_finds_back() {
        let mut queue = queue("abcdefgh", 3);
        queue.toggle_shuffle();
        assert_eq!((queue.at, queue.now().unwrap().id.as_str()), (0, "d"));
        queue.add(Song { id: "z".into(), ..Song::default() }, true);
        queue.toggle_shuffle();
        assert_eq!((ids(&queue).as_str(), queue.at), ("abcdefghz", 3));
    }

    #[test]
    fn repeating_decides_what_follows_the_last_song() {
        let mut queue = queue("ab", 1);
        assert_eq!(queue.following(true), None);
        queue.next_repeat();
        assert_eq!(queue.following(true), Some(0));
        queue.next_repeat();
        assert_eq!((queue.following(true), queue.following(false)), (Some(1), Some(0)));
    }
}
