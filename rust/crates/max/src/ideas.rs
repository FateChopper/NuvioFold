//! A row of titles from the viewer's own catalogs, for pages with little of their own: Search before anything is
//! typed, and a library or downloads that are still empty.

use crate::app::{App, Place};
use crate::art::Shape;
use crate::home::Item;
use crate::input::{Press, follow};
use crate::titles::Title;
use crate::{Card, Screen};
use slint::VecModel;
use std::rc::Rc;

/// What the screens call the row.
pub const ZONE: usize = 4;
/// The keys of Search on a TV take this much of the width.
pub const KEYBOARD: f32 = 382.0;
const MOST: usize = 24;
/// Titles in the pictures of the themes.
const EXAMPLES: usize = 11;

#[derive(Default)]
pub struct Ideas {
    /// The open page has room for them.
    wanted: bool,
    pub titles: Vec<Title>,
    pub cards: Rc<VecModel<Card>>,
    scroll: usize,
    /// The posters and the wide art in the pictures of the themes.
    pub examples: (Rc<VecModel<Card>>, Rc<VecModel<Card>>),
}

/// One title of each catalog in turn, without those the viewer knows.
fn mixed(catalogs: &[&[Title]], known: impl Fn(&Title) -> bool) -> Vec<Title> {
    let longest = catalogs.iter().map(|titles| titles.len()).max().unwrap_or(0);
    let mut mixed: Vec<Title> = Vec::new();
    for title in (0..longest).flat_map(|at| catalogs.iter().filter_map(move |titles| titles.get(at))) {
        if mixed.len() == MOST {
            break;
        }
        if !known(title) && !mixed.iter().any(|other| other.id == title.id) {
            mixed.push(title.clone());
        }
    }
    mixed
}

impl App {
    /// Shows the row on the open page, or takes it away.
    pub fn show_ideas(&mut self, wanted: bool) {
        self.ideas.wanted = wanted;
        self.fill_ideas();
    }

    /// Also called when a catalog arrives after the page was opened.
    pub fn fill_ideas(&mut self) {
        let titles = if self.ideas.wanted {
            let catalogs: Vec<&[Title]> =
                self.catalogs.iter().filter_map(|(_, titles)| titles.as_deref()).filter(|t| !t.is_empty()).collect();
            let data = &self.store.data;
            mixed(&catalogs[..catalogs.len().min(4)], |title| data.is_saved(title) || data.is_watched(&title.id, None))
        } else {
            Vec::new()
        };
        if titles == self.ideas.titles {
            return;
        }
        self.forget_places(|place| matches!(place, Place::Idea(_)));
        let ratings = self.store.data.settings.ratings;
        let cards = titles.iter().map(|title| Item::Title(title.clone()).card(ratings, Shape::Poster));
        self.ideas.cards.set_vec(cards.collect::<Vec<_>>());
        (self.ideas.titles, self.ideas.scroll) = (titles, 0);
        let cards = self.ideas.cards.clone();
        self.ui(|ui| {
            ui.set_ideas(cards.into());
            ui.set_idea_scroll(0);
        });
        if !self.tv {
            self.see_again(ZONE);
        }
    }

    /// Puts titles from Home into the pictures of the themes.
    pub fn show_examples(&mut self) {
        self.forget_places(|place| matches!(place, Place::Example(_) | Place::ExampleWide(_)));
        let catalogs: Vec<&[Title]> = self.catalogs.iter().filter_map(|(_, titles)| titles.as_deref()).collect();
        let mut titles = mixed(&catalogs, |title| title.poster.is_none() || title.backdrop.is_none());
        titles.truncate(EXAMPLES);
        let cards =
            |shape| titles.iter().map(|title| Item::Title(title.clone()).card(false, shape)).collect::<Vec<_>>();
        let (posters, wides) = self.ideas.examples.clone();
        posters.set_vec(cards(Shape::Poster));
        wides.set_vec(cards(Shape::Wide));
        self.ui(|ui| {
            ui.set_examples(posters.into());
            ui.set_example_wides(wides.into());
        });
        for (index, title) in titles.into_iter().enumerate() {
            if let Some(poster) = title.poster {
                self.picture((poster, Shape::Poster), Place::Example(index), true);
            }
            if let Some(art) = title.backdrop {
                self.picture((art, Shape::Large), Place::ExampleWide(index), true);
            }
        }
    }

    /// The ideas in and just around the window of a TV.
    pub fn ideas_in_view(&self) -> impl Iterator<Item = (usize, Item)> {
        let first = self.ideas.scroll.saturating_sub(2);
        self.ideas.titles.iter().cloned().map(Item::Title).enumerate().skip(first).take(self.ideas_fit() + 5)
    }

    fn ideas_fit(&self) -> usize {
        let beside = if self.screen == Screen::Search { KEYBOARD } else { 0.0 };
        self.fit(self.theme().left() + beside, 132.0 + 20.0)
    }

    /// Moves along the row, or opens what is chosen. False when the arrows leave it.
    pub fn ideas_press(&mut self, press: Press) -> bool {
        match press {
            Press::Left if self.col > 0 => self.col -= 1,
            Press::Right => self.col = (self.col + 1).min(self.ideas.titles.len().saturating_sub(1)),
            Press::Ok => {
                if let Some(title) = self.ideas.titles.get(self.col).cloned() {
                    self.open_item(Item::Title(title));
                }
                return true;
            }
            _ => return false,
        }
        self.ideas.scroll = follow(self.ideas.scroll, self.col, self.ideas_fit());
        let scroll = self.ideas.scroll as i32;
        self.ui(|ui| ui.set_idea_scroll(scroll));
        true
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn titles(ids: &[&str]) -> Vec<Title> {
        ids.iter().map(|id| Title { id: (*id).into(), ..Title::default() }).collect()
    }

    #[test]
    fn takes_one_of_each_catalog_in_turn() {
        let (films, series) = (titles(&["a", "b", "c"]), titles(&["x", "a", "y"]));
        let mixed = mixed(&[&films, &series], |title| title.id == "b");
        assert_eq!(mixed.iter().map(|title| title.id.as_str()).collect::<Vec<_>>(), ["a", "x", "c", "y"]);
    }

    #[test]
    fn stops_at_a_full_row() {
        let ids: Vec<String> = (0..60).map(|id| id.to_string()).collect();
        let many = titles(&ids.iter().map(String::as_str).collect::<Vec<_>>());
        assert_eq!(mixed(&[&many], |_| false).len(), MOST);
    }
}
