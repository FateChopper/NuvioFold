//! What the viewer watched, day by day, with a chart of the last twelve months. All of it is worked out on the
//! device, from the marks that say when a film or episode was watched.

use std::collections::{BTreeMap, BTreeSet};

use chrono::{DateTime, Datelike, Days, Local, NaiveDate};

use crate::app::{App, model};
use crate::home::Item;
use crate::sync::unmark;
use crate::titles::Title;
use crate::{Card, Column, Total};

const MONTHS: i32 = 12;
/// More cards than anyone scrolls through.
const MOST: usize = 600;

/// What was watched of one title on one day.
#[derive(Debug, Clone, PartialEq)]
pub struct Seen {
    pub title: Title,
    pub day: NaiveDate,
    /// Season and number, in order.
    episodes: Vec<(i64, i64)>,
    last: u64,
}

#[derive(Debug, Default, PartialEq)]
pub struct History {
    films: usize,
    episodes: usize,
    series: usize,
    /// How many days in a row, until today or yesterday, and the longest there was.
    streak: usize,
    longest: usize,
    /// How much was watched in each month, as year and month, from the oldest.
    months: Vec<((i32, u32), usize)>,
    pub seen: Vec<Seen>,
}

fn month_before((year, month): (i32, u32), back: i32) -> (i32, u32) {
    let months = year * 12 + month as i32 - 1 - back;
    (months.div_euclid(12), months.rem_euclid(12) as u32 + 1)
}

fn streak_until(day: NaiveDate, days: &BTreeSet<NaiveDate>) -> usize {
    (0..).take_while(|back| day.checked_sub_days(Days::new(*back)).is_some_and(|day| days.contains(&day))).count()
}

impl History {
    /// `title_of` knows the title of an id, and `day_of` the day of a moment where the viewer lives.
    pub fn of<'a>(
        marks: &BTreeMap<String, u64>,
        title_of: impl Fn(&str) -> Option<&'a Title>,
        day_of: impl Fn(u64) -> Option<NaiveDate>,
        today: NaiveDate,
    ) -> Self {
        let mut history = Self::default();
        let mut series = BTreeSet::new();
        let mut by_month: BTreeMap<(i32, u32), usize> = BTreeMap::new();
        let mut days = BTreeSet::new();
        let mut seen: BTreeMap<(NaiveDate, &str), Seen> = BTreeMap::new();
        for (mark, when) in marks {
            let (id, place) = unmark(mark);
            let title = title_of(id);
            match place {
                Some(_) => {
                    history.episodes += 1;
                    series.insert(id);
                }
                // A mark on a whole series adds nothing to those on its episodes.
                None if title.is_some_and(Title::is_series) => continue,
                None => history.films += 1,
            }
            let Some(day) = Some(*when).filter(|when| *when > 0).and_then(&day_of) else { continue };
            *by_month.entry((day.year(), day.month())).or_default() += 1;
            days.insert(day);
            let Some(title) = title.filter(|title| !title.name.is_empty()) else { continue };
            let row = seen.entry((day, id)).or_insert_with(|| Seen {
                title: title.clone(),
                day,
                episodes: Vec::new(),
                last: 0,
            });
            row.episodes.extend(place);
            row.last = row.last.max(*when);
        }
        history.series = series.len();
        history.streak = match days.contains(&today) {
            true => streak_until(today, &days),
            false => today.pred_opt().map_or(0, |yesterday| streak_until(yesterday, &days)),
        };
        history.longest = days
            .iter()
            .filter(|day| day.succ_opt().is_none_or(|next| !days.contains(&next)))
            .map(|day| streak_until(*day, &days))
            .max()
            .unwrap_or(0);
        let this = (today.year(), today.month());
        history.months = (0..MONTHS)
            .rev()
            .map(|back| month_before(this, back))
            .map(|month| (month, by_month.get(&month).copied().unwrap_or(0)))
            .collect();
        history.seen = seen.into_values().collect();
        for row in &mut history.seen {
            row.episodes.sort_unstable();
        }
        history.seen.sort_by_key(|row| std::cmp::Reverse((row.day, row.last)));
        history.seen.truncate(MOST);
        history
    }

    fn totals(&self) -> Vec<Total> {
        let total = |name: &str, value: usize, note: String| Total {
            name: name.into(),
            value: value.to_string().into(),
            note: note.into(),
        };
        let best = if self.longest > self.streak { format!("best {}", self.longest) } else { String::new() };
        vec![
            total("Films", self.films, String::new()),
            total("Episodes", self.episodes, String::new()),
            total("Series", self.series, String::new()),
            total("Days in a row", self.streak, best),
        ]
    }

    fn columns(&self) -> Vec<Column> {
        let most = self.months.iter().map(|(_, count)| *count).max().unwrap_or(0).max(1);
        self.months
            .iter()
            .map(|((year, month), count)| Column {
                name: NaiveDate::from_ymd_opt(*year, *month, 1)
                    .map_or(String::new(), |day| day.format("%b").to_string())
                    .into(),
                count: *count as i32,
                share: *count as f32 / most as f32,
            })
            .collect()
    }
}

impl Seen {
    pub fn card(&self) -> Card {
        let what = self.what();
        let when = when(self.day, Local::now().date_naive());
        Card {
            id: self.title.id.as_str().into(),
            title: self.title.name.as_str().into(),
            caption: if what.is_empty() { when } else { format!("{when} · {what}") }.into(),
            ..Card::default()
        }
    }

    /// "S1 E2-E5" for episodes in a row, and their number when they aren't.
    fn what(&self) -> String {
        let (Some(first), Some(last)) = (self.episodes.first(), self.episodes.last()) else { return String::new() };
        let row = first.0 == last.0 && (last.1 - first.1) as usize + 1 == self.episodes.len();
        match self.episodes.len() {
            1 => format!("S{} E{}", first.0, first.1),
            _ if row => format!("S{} E{}-E{}", first.0, first.1, last.1),
            many => format!("{many} episodes"),
        }
    }
}

fn when(day: NaiveDate, today: NaiveDate) -> String {
    match (today - day).num_days() {
        0 => "Today".into(),
        1 => "Yesterday".into(),
        2..=6 => day.format("%A").to_string(),
        _ if day.year() == today.year() => day.format("%-d %b").to_string(),
        _ => day.format("%-d %b %Y").to_string(),
    }
}

impl App {
    /// The cards of the history. Its totals and chart go to the screen.
    pub fn history(&self) -> Vec<Item> {
        let data = &self.store.data;
        let mut known: BTreeMap<&str, &Title> = data.names.iter().map(|title| (title.id.as_str(), title)).collect();
        // These have the newer pictures.
        known.extend(
            data.saved.iter().chain(data.progress.iter().map(|row| &row.title)).map(|title| (title.id.as_str(), title)),
        );
        let day_of = |when: u64| Some(DateTime::from_timestamp(when as i64, 0)?.with_timezone(&Local).date_naive());
        let today = Local::now().date_naive();
        let history = History::of(&data.marks, |id| known.get(id).copied(), day_of, today);
        let shown = !data.marks.is_empty();
        self.ui(|ui| {
            ui.set_totals(model(if shown { history.totals() } else { Vec::new() }));
            ui.set_months(model(if shown { history.columns() } else { Vec::new() }));
        });
        history.seen.into_iter().map(Item::Seen).collect()
    }

    pub fn hide_history(&self) {
        self.ui(|ui| {
            ui.set_totals(model(Vec::new()));
            ui.set_months(model(Vec::new()));
        });
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const DAY: u64 = 86_400;

    fn day(number: u64) -> Option<NaiveDate> {
        Some(DateTime::from_timestamp((number * DAY) as i64, 0)?.date_naive())
    }

    #[test]
    fn a_history_has_its_days_totals_and_months() {
        let show = Title { id: "s".into(), kind: "series".into(), name: "Show".into(), ..Title::default() };
        let film = Title { id: "f".into(), kind: "movie".into(), name: "Film".into(), ..Title::default() };
        let marks: BTreeMap<String, u64> = [
            ("s|1|10", 100 * DAY + 5),
            ("s|1|9", 100 * DAY + 3),
            ("s|1|11", 100 * DAY + 9),
            ("s|1|1", 60 * DAY),
            ("s|2|4", 60 * DAY),
            ("s", 60 * DAY),
            ("f", 99 * DAY),
            ("stranger", 0),
        ]
        .map(|(mark, when)| (mark.to_owned(), when))
        .into();
        let title_of = |id: &str| [&show, &film].into_iter().find(|title| title.id == id);
        let history = History::of(&marks, title_of, |when| day(when / DAY), day(101).unwrap());
        assert_eq!((history.films, history.episodes, history.series), (2, 5, 1));
        assert_eq!((history.streak, history.longest), (2, 2));
        let rows: Vec<_> = history.seen.iter().map(|row| (row.title.id.as_str(), row.what())).collect();
        assert_eq!(rows, [("s", "S1 E9-E11".into()), ("f", String::new()), ("s", "2 episodes".into())]);
        // Day 101 is in April 1970, and day 60 in March.
        assert_eq!(history.months.len(), 12);
        assert_eq!(history.months[10..], [((1970, 3), 2), ((1970, 4), 4)]);
        assert_eq!(history.columns()[11].share, 1.0);
    }

    #[test]
    fn a_streak_ends_when_a_day_is_missed() {
        let marks: BTreeMap<String, u64> =
            [("a".into(), 10 * DAY), ("b".into(), 11 * DAY), ("c".into(), 14 * DAY)].into();
        let of = |today| History::of(&marks, |_| None, |when| day(when / DAY), day(today).unwrap());
        assert_eq!((of(14).streak, of(15).streak, of(16).streak, of(16).longest), (1, 1, 0, 2));
        assert_eq!(when(day(9).unwrap(), day(10).unwrap()), "Yesterday");
    }
}
