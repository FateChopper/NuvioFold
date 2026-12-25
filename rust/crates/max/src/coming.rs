//! The calendar: which episodes of the viewer's series came out lately, and which come next.

use std::path::Path;

use chrono::{Datelike, Days, Local, NaiveDate};
use serde::{Deserialize, Serialize};

use crate::app::{App, post};
use crate::home::Item;
use crate::sources;
use crate::titles::{Episode, Title};
use crate::{Card, Screen};

/// How long an unseen episode counts as new, and how far the calendar looks ahead, in days.
const NEW_FOR: u64 = 7;
const AHEAD: u64 = 120;
/// Asking add-ons again sooner than this many seconds is of no use.
const FRESH: i64 = 6 * 3600;
const MOST: usize = 80;

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Coming {
    pub title: Title,
    pub video: String,
    /// Season and episode.
    pub place: (i64, i64),
    pub code: String,
    pub name: String,
    pub still: Option<String>,
    /// As year-month-day.
    pub day: String,
}

/// What was found, for which series, and when.
#[derive(Default, Serialize, Deserialize)]
#[serde(default)]
pub struct Calendar {
    list: Vec<Coming>,
    series: Vec<String>,
    asked: i64,
    #[serde(skip)]
    busy: bool,
}

impl Calendar {
    pub fn open(folder: &Path) -> Self {
        std::fs::read(folder.join("coming.json"))
            .ok()
            .and_then(|bytes| serde_json::from_slice(&bytes).ok())
            .unwrap_or_default()
    }
}

impl Coming {
    pub fn card(&self) -> Card {
        let today = Local::now().date_naive();
        Card {
            id: self.video.as_str().into(),
            title: self.title.name.as_str().into(),
            caption: format!("{} · {}", when(&self.day, today), self.code).into(),
            ..Card::default()
        }
    }
}

/// A day as people say it: "Today", "Friday" or "3 May".
fn when(day: &str, today: NaiveDate) -> String {
    let Ok(date) = NaiveDate::parse_from_str(day, "%Y-%m-%d") else { return day.to_owned() };
    match (date - today).num_days() {
        ..=-1 => "New".into(),
        0 => "Today".into(),
        1 => "Tomorrow".into(),
        2..=6 => date.format("%A").to_string(),
        _ if date.year() == today.year() => date.format("%-d %b").to_string(),
        _ => date.format("%-d %b %Y").to_string(),
    }
}

/// The episodes of a series between two days. Several on the same day count as one, the first.
fn between(title: &Title, episodes: &[Episode], from: &str, to: &str) -> Vec<Coming> {
    let mut found: Vec<Coming> = Vec::new();
    for episode in episodes.iter().filter(|episode| episode.season > 0) {
        let day = episode.released.as_str();
        if day.is_empty() || day < from || day > to || found.iter().any(|known| known.day == day) {
            continue;
        }
        found.push(Coming {
            title: title.clone(),
            video: episode.id.clone(),
            place: (episode.season, episode.number),
            code: episode.code(),
            name: episode.name.clone(),
            still: episode.still.clone(),
            day: day.to_owned(),
        });
    }
    found
}

fn days() -> (String, String) {
    let today = Local::now().date_naive();
    let from = today.checked_sub_days(Days::new(NEW_FOR)).unwrap_or(today);
    let to = today.checked_add_days(Days::new(AHEAD)).unwrap_or(today);
    (from.to_string(), to.to_string())
}

impl App {
    /// The viewer's series: saved, or watched lately.
    fn followed(&self) -> Vec<Title> {
        let data = &self.store.data;
        let mut all: Vec<Title> = Vec::new();
        for title in data.saved.iter().chain(data.progress.iter().map(|progress| &progress.title)) {
            if title.is_series() && all.len() < MOST && !all.iter().any(|known| known.id == title.id) {
                all.push(title.clone());
            }
        }
        all
    }

    /// Asks the add-ons for new dates, when the series changed or the last answer is old.
    pub fn look_ahead(&mut self) {
        let series = self.followed();
        let mut ids: Vec<String> = series.iter().map(|title| title.id.clone()).collect();
        ids.sort_unstable();
        let now = Local::now().timestamp();
        let known = self.calendar.series == ids && (now - self.calendar.asked).abs() < FRESH;
        if known || self.calendar.busy || self.sources.is_empty() {
            return;
        }
        self.calendar.busy = true;
        let (client, all) = (self.client.clone(), std::sync::Arc::new(self.sources.clone()));
        let key = self.store.data.settings.tmdb_key.clone();
        self.spawn(async move {
            let (from, to) = days();
            let mut list = Vec::new();
            // A few at a time, so an add-on isn't flooded.
            for some in series.chunks(6) {
                let tasks: Vec<_> = some
                    .iter()
                    .cloned()
                    .map(|title| {
                        let (client, all, key) = (client.clone(), all.clone(), key.clone());
                        let (from, to) = (from.clone(), to.clone());
                        tokio::spawn(async move {
                            let mut asked = title.clone();
                            if !key.is_empty() {
                                asked.id = crate::tmdb::known_id(&client, &key, &title).await;
                            }
                            let details = sources::details(&client, &all, &asked).await?;
                            let title = Title { id: title.id, ..details.title };
                            Some(between(&title, &details.episodes, &from, &to))
                        })
                    })
                    .collect();
                for task in tasks {
                    list.extend(task.await.ok().flatten().unwrap_or_default());
                }
            }
            list.sort_by(|a, b| (&a.day, &a.title.name).cmp(&(&b.day, &b.title.name)));
            post(move |app| app.dates_arrived(Calendar { list, series: ids, asked: now, busy: false }));
        });
    }

    fn dates_arrived(&mut self, calendar: Calendar) {
        let changed = self.calendar.list != calendar.list;
        self.calendar = calendar;
        if let Ok(bytes) = serde_json::to_vec(&self.calendar) {
            let file = self.data_folder.join("coming.json");
            self.runtime.spawn_blocking(move || {
                let next = file.with_extension("json.new");
                let _ = std::fs::write(&next, bytes).and_then(|()| std::fs::rename(&next, &file));
            });
        }
        if !changed {
            return;
        }
        match self.screen {
            Screen::Home => self.show_home(),
            Screen::Library if self.library_tab == 2 => self.show_library(),
            _ => return,
        }
        self.show_focus();
    }

    /// What came out lately and wasn't watched, then what comes next.
    pub fn coming(&self) -> Vec<Coming> {
        let ((from, _), today) = (days(), crate::titles::today());
        let followed: Vec<String> = self.followed().into_iter().map(|title| title.id).collect();
        self.calendar
            .list
            .iter()
            .filter(|coming| coming.day >= from && followed.contains(&coming.title.id))
            .filter(|coming| {
                coming.day > today || !self.store.data.is_watched(&coming.title.id, Some(coming.place))
            })
            .cloned()
            .collect()
    }

    /// One card for each series, for Home.
    pub fn coming_soon(&self) -> Vec<Item> {
        let mut found: Vec<Coming> = Vec::new();
        for coming in self.coming() {
            if !found.iter().any(|known| known.title.id == coming.title.id) {
                found.push(coming);
            }
        }
        found.into_iter().take(20).map(Item::Coming).collect()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn says_days_as_people_do() {
        let today = NaiveDate::from_ymd_opt(2026, 12, 25).unwrap();
        let said = |day| when(day, today);
        assert_eq!(said("2026-12-22"), "New");
        assert_eq!(said("2026-12-25"), "Today");
        assert_eq!(said("2026-12-26"), "Tomorrow");
        assert_eq!(said("2026-12-28"), "Monday");
        assert_eq!(said("2027-01-03"), "3 Jan 2027");
        assert_eq!(said("soon"), "soon");
    }

    #[test]
    fn finds_the_episodes_between_two_days() {
        let episode = |season, number, day: &str| Episode {
            id: format!("s:{season}:{number}"),
            season,
            number,
            released: day.into(),
            ..Episode::default()
        };
        let all = [
            episode(1, 1, "2026-01-01"),
            episode(2, 1, "2026-05-01"),
            episode(2, 2, "2026-05-01"),
            episode(2, 3, "2026-05-08"),
            episode(2, 4, ""),
            episode(0, 1, "2026-05-02"),
        ];
        let found = between(&Title::default(), &all, "2026-04-28", "2026-05-30");
        let codes: Vec<_> = found.iter().map(|coming| coming.code.as_str()).collect();
        assert_eq!(codes, ["S2 E1", "S2 E3"]);
    }
}
