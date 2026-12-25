//! "Where was I?": what happened in a series before a long break. It never tells anything of an episode that wasn't
//! finished.

use crate::app::{App, model};
use crate::store::{Data, Progress, now};
use crate::titles::{Details, Episode};
use crate::{Told, input::Press};

const DAY: u64 = 86_400;
const LONG_BREAK: u64 = 14;
const EPISODES: usize = 3;

#[derive(Debug, PartialEq)]
pub struct Recap {
    days: u64,
    /// The last episodes that were watched, the oldest first.
    episodes: Vec<Episode>,
    /// The code of the episode that was started, and after how many minutes it was left.
    left: Option<(String, u64)>,
}

impl Recap {
    /// None without a long break before `next`, the episode that Play starts.
    pub fn of(data: &Data, details: &Details, next: &Episode, now: u64) -> Option<Self> {
        let id = &details.title.id;
        let rows = || data.progress.iter().filter(|row| row.title.id == *id);
        let place = |episode: &Episode| Some((episode.season, episode.number));
        let marked =
            details.episodes.iter().filter_map(|episode| data.marks.get(&crate::store::mark(id, place(episode))));
        let last = marked.copied().chain(rows().map(|row| row.updated)).max().filter(|last| *last > 0)?;
        let days = now.saturating_sub(last) / DAY;
        if days < LONG_BREAK {
            return None;
        }
        let mut before: Vec<&Episode> = details
            .episodes
            .iter()
            .filter(|episode| episode.season > 0 && (episode.season, episode.number) < (next.season, next.number))
            .filter(|episode| !episode.overview.trim().is_empty() && data.is_watched(id, place(episode)))
            .collect();
        before.sort_by_key(|episode| (episode.season, episode.number));
        let episodes: Vec<Episode> = before[before.len().saturating_sub(EPISODES)..].iter().copied().cloned().collect();
        let unfinished = |row: &&Progress| row.video == next.id && !row.watched && row.position >= 60.0;
        let left = rows().find(unfinished).map(|row| (next.code(), (row.position / 60.0) as u64));
        (!episodes.is_empty()).then_some(Self { days, episodes, left })
    }

    fn away(&self) -> String {
        let ago = match self.days {
            days @ 0..=59 => format!("{} weeks", days / 7),
            days @ 60..=729 => format!("{} months", days / 30),
            days => format!("{} years", days / 365),
        };
        match &self.left {
            Some((code, 1)) => format!("You last watched {ago} ago and stopped a minute into {code}."),
            Some((code, minutes)) => format!("You last watched {ago} ago and stopped {minutes} minutes into {code}."),
            None => format!("You last watched {ago} ago."),
        }
    }
}

impl App {
    pub fn recap(&self) -> Option<Recap> {
        let details = self.details.as_ref().filter(|details| details.title.is_series())?;
        Recap::of(&self.store.data, details, self.resume_episode(details)?, now())
    }

    pub fn open_recap(&mut self) {
        let Some(recap) = self.recap() else { return };
        self.recap_open = true;
        let told = recap.episodes.iter().map(|episode| Told {
            name: format!("{}  {}", episode.code(), episode.name).trim_end().into(),
            text: episode.overview.trim().into(),
        });
        let told = told.collect();
        self.ui(|ui| {
            ui.set_recap_away(recap.away().into());
            ui.set_recap(model(told));
        });
    }

    pub fn close_recap(&mut self) {
        if std::mem::take(&mut self.recap_open) {
            self.ui(|ui| ui.set_recap(model(Vec::new())));
        }
    }

    pub fn recap_press(&mut self, press: Press) {
        if matches!(press, Press::Ok | Press::Back) {
            self.close_recap();
            self.show_focus();
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::titles::Title;

    #[test]
    fn a_recap_needs_a_long_break_and_tells_only_what_was_seen() {
        let episode = |number| Episode {
            id: format!("s:1:{number}"),
            season: 1,
            number,
            name: format!("Part {number}"),
            overview: format!("Story {number}"),
            ..Episode::default()
        };
        let title = Title { id: "s".into(), kind: "series".into(), ..Title::default() };
        let details = Details { title: title.clone(), episodes: (1..=6).map(episode).collect(), ..Details::default() };
        let mut data = Data::default();
        for number in [1, 2, 3, 4, 6] {
            data.marks.insert(format!("s|1|{number}"), 100 * DAY);
        }
        data.progress.push(Progress {
            title,
            video: "s:1:5".into(),
            position: 725.0,
            duration: 3000.0,
            updated: 101 * DAY,
            ..Progress::default()
        });
        let next = &details.episodes[4];
        assert_eq!(Recap::of(&data, &details, next, 110 * DAY), None);
        let recap = Recap::of(&data, &details, next, 122 * DAY).unwrap();
        let told: Vec<_> = recap.episodes.iter().map(|episode| episode.number).collect();
        assert_eq!(told, [2, 3, 4]);
        assert_eq!(recap.away(), "You last watched 3 weeks ago and stopped 12 minutes into S1 E5.");
        // Nothing was seen before the first episode.
        assert_eq!(Recap::of(&data, &details, &details.episodes[0], 122 * DAY), None);
    }
}
