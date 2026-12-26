//! Picks something to watch from what is saved and what Home shows, by kind, genre and length.

use std::collections::BTreeMap;

use crate::app::{App, Place, model, texts};
use crate::art::Shape;
use crate::store::Data;
use crate::titles::Title;
use crate::{Chip, Picked, Screen, input::Press};

const SHORT: u32 = 100;
const GENRES: usize = 7;
const KINDS: [&str; 5] = ["Anything", "Films", "Series", "Under 100 minutes", "Only what I saved"];
/// The page of the library that picks.
pub const TAB: usize = 4;

#[derive(Debug, Default, Clone, PartialEq)]
struct Wish {
    /// 0 for anything, 1 for films, 2 for series.
    kind: usize,
    short: bool,
    saved: bool,
    genre: Option<String>,
}

#[derive(Default)]
pub struct Picker {
    wish: Wish,
    /// Titles that can be offered, and whether they are saved.
    pool: Vec<(Title, bool)>,
    genres: Vec<String>,
    shown: Vec<String>,
    picked: Option<Title>,
}

/// Reads "1h 54m", "52m" or "114 min".
fn minutes(runtime: &str) -> Option<u32> {
    let (mut total, mut number, mut found) = (0, None::<u32>, false);
    for letter in runtime.chars() {
        match (letter.to_digit(10), number) {
            (Some(digit), _) => number = Some(number.unwrap_or(0).saturating_mul(10).saturating_add(digit)),
            (None, Some(count)) if matches!(letter, 'h' | 'm') => {
                total += if letter == 'h' { count.saturating_mul(60) } else { count };
                (number, found) = (None, true);
            }
            _ => {}
        }
    }
    found.then_some(total)
}

impl Wish {
    fn suits(&self, title: &Title, saved: bool) -> bool {
        (self.kind == 0 || (self.kind == 2) == title.is_series())
            && (!self.saved || saved)
            && (!self.short || minutes(&title.runtime).is_some_and(|minutes| minutes <= SHORT))
            && self.genre.as_ref().is_none_or(|genre| title.genres.iter().any(|own| own.eq_ignore_ascii_case(genre)))
    }
}

fn pictures(title: &Title) -> (bool, bool) {
    (title.backdrop.is_some(), title.poster.is_some())
}

/// What can be offered: saved titles first, and nothing that was watched.
fn pool<'a>(data: &'a Data, home: impl Iterator<Item = &'a Title>) -> Vec<(Title, bool)> {
    let mut pool: Vec<(Title, bool)> = Vec::new();
    for (title, saved) in data.saved.iter().map(|title| (title, true)).chain(home.map(|title| (title, false))) {
        let known = matches!(title.kind.as_str(), "movie" | "series") && !title.name.is_empty();
        if !known || data.is_watched(&title.id, None) {
            continue;
        }
        match pool.iter_mut().find(|(other, _)| other.id == title.id) {
            // An account saves only the name of a title. Home knows more.
            Some((other, _)) if pictures(title) > pictures(other) => *other = title.clone(),
            Some(_) => {}
            None => pool.push((title.clone(), saved)),
        }
    }
    pool
}

fn genres(pool: &[(Title, bool)]) -> Vec<String> {
    let mut counts: BTreeMap<&str, usize> = BTreeMap::new();
    for genre in pool.iter().flat_map(|(title, _)| &title.genres).filter(|genre| !genre.is_empty()) {
        *counts.entry(genre).or_default() += 1;
    }
    let mut counts: Vec<_> = counts.into_iter().collect();
    counts.sort_by_key(|(_, count)| std::cmp::Reverse(*count));
    counts.into_iter().take(GENRES).map(|(genre, _)| genre.to_owned()).collect()
}

/// A title that wasn't shown yet, better rated ones a little more often. `chance` lies between 0 and 1.
fn pick(suiting: &[&Title], shown: &[String], chance: f64) -> Option<Title> {
    let fresh: Vec<&Title> = suiting.iter().filter(|title| !shown.contains(&title.id)).copied().collect();
    let again: Vec<&Title> = suiting.iter().filter(|title| shown.last() != Some(&title.id)).copied().collect();
    let from = [&fresh[..], &again[..], suiting].into_iter().find(|titles| !titles.is_empty())?;
    let weight = |title: &Title| (title.rating.parse::<f64>().unwrap_or(6.5) - 4.0).clamp(1.0, 5.0);
    let mut at = chance * from.iter().map(|title| weight(title)).sum::<f64>();
    let found = from.iter().find(|title| {
        at -= weight(title);
        at < 0.0
    });
    found.or(from.last()).map(|title| (*title).clone())
}

impl Picker {
    fn suiting(&self) -> Vec<&Title> {
        self.pool.iter().filter(|(title, saved)| self.wish.suits(title, *saved)).map(|(title, _)| title).collect()
    }

    fn another(&mut self) {
        self.picked = pick(&self.suiting(), &self.shown, rand::random());
        self.shown.extend(self.picked.iter().map(|title| title.id.clone()));
    }

    fn actions(&self) -> Vec<&'static str> {
        match (&self.picked, self.suiting().len()) {
            (None, _) => vec!["Show everything"],
            (Some(_), 1) => vec!["Play", "Details"],
            _ => vec!["Play", "Details", "Something else"],
        }
    }
}

impl App {
    pub fn picking(&self) -> bool {
        self.screen == Screen::Library && self.library_tab == TAB
    }

    pub fn open_picker(&mut self) {
        let home = self.catalogs.iter().flat_map(|(_, titles)| titles.iter().flatten());
        self.picker.pool = pool(&self.store.data, home);
        self.picker.genres = genres(&self.picker.pool);
        self.show_picker();
    }

    /// Keeps what was picked as long as it suits.
    fn show_picker(&mut self) {
        let suits = self.picker.picked.as_ref().is_some_and(|picked| self.picker.suiting().contains(&picked));
        if !suits {
            self.picker.another();
        }
        let picker = &self.picker;
        let chip = |name: &str, on: bool| Chip { name: name.into(), on };
        let wish = &picker.wish;
        let on = [wish.kind == 0, wish.kind == 1, wish.kind == 2, wish.short, wish.saved];
        let kinds = KINDS.iter().zip(on).map(|(name, on)| chip(name, on)).collect();
        let genres = picker.genres.iter().map(|name| chip(name, wish.genre.as_ref() == Some(name))).collect();
        let count = picker.suiting().len();
        let shown = match &picker.picked {
            Some(title) => {
                let mut facts = vec![title.year.trim_end_matches(['-', '–']).to_owned(), title.runtime.clone()];
                facts.push(if title.rating.is_empty() { String::new() } else { format!("IMDb {}", title.rating) });
                facts.push(title.genres.iter().take(2).cloned().collect::<Vec<_>>().join(", "));
                facts.retain(|fact| !fact.is_empty());
                Picked {
                    title: title.name.as_str().into(),
                    facts: facts.join("  ·  ").into(),
                    overview: title.overview.as_str().into(),
                    note: if count == 1 { "The only title that suits".into() } else { format!("One of {count} titles that suit").into() },
                    ..Picked::default()
                }
            }
            None => Picked {
                title: "Nothing suits".into(),
                overview: "None of the titles you saved or that Home shows are like this. Take away a wish, or add more add-ons.".into(),
                ..Picked::default()
            },
        };
        let actions = texts(picker.actions());
        let picked = picker.picked.clone();
        self.forget_places(|place| *place == Place::Pick);
        self.ui(|ui| {
            ui.set_picking(true);
            ui.set_picked(shown);
            ui.set_pick_actions(actions);
            ui.set_pick_kinds(model(kinds));
            ui.set_pick_genres(model(genres));
        });
        self.scene_of(picked.as_ref(), true);
        if let Some(art) = picked.and_then(|title| title.backdrop.or(title.poster)) {
            self.picture((art, Shape::Large), Place::Pick, true);
        }
    }

    pub fn picker_press(&mut self, press: Press) {
        let count = |app: &Self, zone: usize| match zone {
            1 => app.picker.actions().len(),
            2 => KINDS.len(),
            _ => app.picker.genres.len(),
        };
        match press {
            Press::Left if self.col == 0 => self.press_from_dock(press),
            Press::Left => self.col -= 1,
            Press::Right => self.col = (self.col + 1).min(count(self, self.zone).saturating_sub(1)),
            Press::Up if self.zone == 1 => (self.zone, self.col) = (0, TAB),
            Press::Up => (self.zone, self.col) = (self.zone - 1, 0),
            Press::Down if self.zone < 3 && count(self, self.zone + 1) > 0 => {
                (self.zone, self.col) = (self.zone + 1, 0)
            }
            Press::Ok => self.picker_act(),
            _ => {}
        }
    }

    fn picker_act(&mut self) {
        let wish = &mut self.picker.wish;
        match (self.zone, self.col) {
            (1, _) if self.picker.picked.is_none() => *wish = Wish::default(),
            (1, 2) => self.picker.another(),
            (1, col) => {
                let Some(title) = self.picker.picked.clone() else { return };
                return if col == 0 { self.play_now(title) } else { self.open_title(title) };
            }
            (2, kind @ 0..=2) => wish.kind = kind,
            (2, 3) => wish.short = !wish.short,
            (2, _) => wish.saved = !wish.saved,
            (_, col) => {
                let genre = self.picker.genres.get(col).cloned();
                wish.genre = genre.filter(|genre| wish.genre.as_ref() != Some(genre));
            }
        }
        self.show_picker();
        if self.zone == 1 {
            self.col = self.col.min(self.picker.actions().len() - 1);
        }
    }

    pub fn hide_picker(&self) {
        self.ui(|ui| ui.set_picking(false));
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn title(id: &str, kind: &str, runtime: &str, rating: &str, genre: &str) -> Title {
        Title {
            id: id.into(),
            kind: kind.into(),
            name: id.into(),
            runtime: runtime.into(),
            rating: rating.into(),
            genres: vec![genre.into()],
            ..Title::default()
        }
    }

    #[test]
    fn a_wish_leaves_only_what_suits() {
        assert_eq!(
            (minutes("1h 54m"), minutes("52m"), minutes("114 min"), minutes("")),
            (Some(114), Some(52), Some(114), None)
        );
        let home = [
            title("long", "movie", "2h 10m", "9.0", "Drama"),
            title("short", "movie", "1h 30m", "5.0", "Comedy"),
            title("show", "series", "50m", "7", "Drama"),
            title("seen", "movie", "1h", "7", "Drama"),
            title("news", "tv", "", "", "Drama"),
        ];
        let mut data = Data::default();
        data.set_watched("seen", None, true);
        data.saved.push(home[0].clone());
        let mut picker = Picker { pool: pool(&data, home.iter()), ..Picker::default() };
        let ids = |picker: &Picker| picker.suiting().iter().map(|title| title.id.clone()).collect::<Vec<_>>();
        assert_eq!(ids(&picker), ["long", "short", "show"]);
        assert_eq!(genres(&picker.pool), ["Drama", "Comedy"]);
        picker.wish = Wish { kind: 1, short: true, ..Wish::default() };
        assert_eq!(ids(&picker), ["short"]);
        picker.wish = Wish { saved: true, genre: Some("drama".into()), ..Wish::default() };
        assert_eq!(ids(&picker), ["long"]);
        picker.wish.kind = 2;
        picker.another();
        assert!(picker.picked.is_none() && picker.actions() == ["Show everything"]);
    }

    #[test]
    fn picks_dont_repeat_until_all_were_shown() {
        let titles = ["a", "b", "c"].map(|id| title(id, "movie", "", "", ""));
        let all: Vec<&Title> = titles.iter().collect();
        let shown = |ids: &[&str]| ids.iter().map(|id| (*id).to_owned()).collect::<Vec<_>>();
        assert_eq!(pick(&all, &shown(&["a", "b"]), 0.1).unwrap().id, "c");
        assert_eq!(pick(&all, &shown(&["a", "b", "c"]), 0.99).unwrap().id, "b");
        assert_eq!(pick(&all[..1], &shown(&["a"]), 0.5).unwrap().id, "a");
        assert_eq!(pick(&[], &[], 0.5), None);
    }
}
