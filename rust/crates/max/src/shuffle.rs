//! The episodes of a series in no order, for series that can be watched so.

use crate::app::App;
use crate::titles::Episode;

pub struct Shuffle {
    /// The series.
    title: String,
    /// What was played, the latest last.
    played: Vec<String>,
    next: Option<Episode>,
}

/// One of the episodes that wasn't played yet, and as long as there is one that wasn't watched, one of those.
fn pick(aired: &[Episode], played: &[String], watched: impl Fn(&Episode) -> bool) -> Option<Episode> {
    let left: Vec<&Episode> = aired.iter().filter(|episode| !played.contains(&episode.id)).collect();
    let new: Vec<&Episode> = left.iter().copied().filter(|episode| !watched(episode)).collect();
    let from = if new.is_empty() { left } else { new };
    (!from.is_empty()).then(|| from[rand::random_range(0..from.len())].clone())
}

impl App {
    pub fn can_shuffle(&self) -> bool {
        self.title.is_series() && self.aired().len() > 2
    }

    /// Plays any episode, and after it any other.
    pub fn play_shuffled(&mut self) {
        let next = self.pick_shuffled(&[]);
        self.shuffle = Some(Shuffle { title: self.title.id.clone(), played: Vec::new(), next: next.clone() });
        if next.is_some() {
            self.open_sheet(next, true);
        }
    }

    fn pick_shuffled(&self, played: &[String]) -> Option<Episode> {
        let watched =
            |episode: &Episode| self.store.data.is_watched(&self.title.id, Some((episode.season, episode.number)));
        pick(&self.aired(), played, watched)
    }

    /// An episode starts. Says what comes after it while the series is shuffled. Choosing another one ends that.
    pub fn shuffled_after(&mut self, episode: Option<&Episode>) -> Option<Episode> {
        let mut shuffle = self.shuffle.take().filter(|shuffle| shuffle.title == self.title.id)?;
        let id = &episode?.id;
        if shuffle.next.as_ref().is_some_and(|next| next.id == *id) {
            shuffle.played.push(id.clone());
            shuffle.next = self.pick_shuffled(&shuffle.played);
        } else if shuffle.played.last() != Some(id) {
            return None;
        }
        let next = shuffle.next.clone();
        self.shuffle = Some(shuffle);
        next
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn new_episodes_come_first_and_none_comes_twice() {
        let aired: Vec<Episode> =
            (1..=6).map(|number| Episode { id: number.to_string(), season: 1, number, ..Episode::default() }).collect();
        let mut played = Vec::new();
        while let Some(next) = pick(&aired, &played, |episode| episode.number <= 2) {
            assert!(!played.contains(&next.id));
            assert_eq!(next.number <= 2, played.len() >= 4, "the watched ones are the last");
            played.push(next.id);
        }
        assert_eq!(played.len(), 6);
    }
}
