//! The pictures in the cards: which are wanted, where they go, and showing them a few at a time.

use std::time::Duration;

use slint::{ComponentHandle, Image, TimerMode, VecModel};

use super::{App, post, with};
use crate::art::{self, Shape};
use crate::home::Item;
use crate::pictures::{self, Key, Pictures};
use crate::{Card, Screen, Ui};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Place {
    Shelf(usize, usize),
    Grid(usize),
    Idea(usize),
    /// A title in the pictures of the themes: its poster, and its wide art.
    Example(usize),
    ExampleWide(usize),
    Episode(usize),
    Addon(usize),
    Cast(usize),
    Similar(usize),
    Profile(usize),
    /// Who is watching, beside the menu.
    Me,
    /// Only read, for a page that is going to show it.
    Nowhere,
    Channel(usize),
    Download(usize),
    Person(usize),
    Logo,
    /// What the library picked.
    Pick,
    // Music: a cover in a row, a song of an album, the album's own cover, an artist's albums, the queue, what plays.
    Tune(usize, usize),
    TuneRow(usize),
    PageArt,
    PageAlbum(usize),
    Queued(usize),
    Cover,
}

impl App {
    /// Drops every picture, for a theme that wants them cut differently.
    pub fn forget_pictures(&mut self) {
        self.pictures = Pictures::new(self.pictures.folder.clone(), self.pictures.keep);
        self.arrived.clear();
        self.places.clear();
        self.scenes.clear();
        self.scene_shown.clear();
    }

    pub fn pictures_folder(&self) -> std::path::PathBuf {
        self.pictures.folder.clone()
    }

    pub fn forget_places(&mut self, gone: impl Fn(&Place) -> bool) {
        self.places.retain(|_, places| {
            places.retain(|place| !gone(place));
            !places.is_empty()
        });
    }

    /// Shows a picture in a card, loading it first if `load` is set and it isn't there yet.
    pub fn picture(&mut self, key: Key, place: Place, load: bool) {
        if let Some(image) = self.pictures.get(&key) {
            self.place(place, Some(image));
        } else if load && self.pictures.claim(&key) {
            let unit = self
                .window
                .upgrade()
                .map_or(1.0, |window| window.global::<Ui>().get_u() * window.window().scale_factor());
            // Bigger than the card, because the focused one grows and the grid's are wider.
            let width = match key.1 {
                Shape::Poster => 185.0,
                Shape::Wide => 285.0,
                Shape::Large => 560.0,
                Shape::Square => 192.0,
                Shape::Face => 124.0,
                Shape::Cover => 420.0,
                Shape::Logo => 440.0,
                Shape::Mark => 150.0,
            } * unit.clamp(0.8, 2.6);
            let (client, gates, folder) =
                (self.client.clone(), self.pictures.gates.clone(), self.pictures.folder.clone());
            let wanted = key.clone();
            self.spawn(async move {
                let picture = pictures::load(&client, &gates, &folder, &wanted, width as u32).await.ok();
                post(move |app| app.picture_arrived(wanted, picture));
            });
        }
        let places = self.places.entry(key).or_default();
        if !places.contains(&place) {
            places.push(place);
        }
    }

    /// Pictures are shown a few at a time. Handing many to the graphics card at once would make a slide stutter.
    fn picture_arrived(&mut self, key: Key, picture: Option<art::Picture>) {
        self.arrived.push_back((key, picture));
        if !self.unpacker.running() {
            self.unpacker.start(TimerMode::Repeated, Duration::from_millis(12), || with(App::unpack));
        }
    }

    fn unpack(&mut self) {
        for _ in 0..if self.tv { 1 } else { 3 } {
            match self.arrived.pop_front() {
                Some((key, picture)) => self.show_picture(key, picture),
                None => return self.unpacker.stop(),
            }
        }
    }

    fn show_picture(&mut self, key: Key, picture: Option<art::Picture>) {
        for old in self.pictures.arrived(key.clone(), picture) {
            for place in self.places.remove(&old).unwrap_or_default() {
                self.place(place, None);
            }
        }
        if let Some(image) = self.pictures.get(&key) {
            for place in self.places.get(&key).cloned().unwrap_or_default() {
                self.place(place, Some(image.clone()));
            }
        }
    }

    fn place(&mut self, place: Place, image: Option<Image>) {
        use slint::Model;
        let set_card = |cards: &VecModel<Card>, index: usize| {
            if let Some(mut card) = cards.row_data(index) {
                card.has_art = image.is_some();
                card.art = image.clone().unwrap_or_default();
                cards.set_row_data(index, card);
            }
        };
        let set_song = |rows: &VecModel<crate::SongRow>, index: usize| {
            if let Some(mut row) = rows.row_data(index) {
                row.has_art = image.is_some();
                row.art = image.clone().unwrap_or_default();
                rows.set_row_data(index, row);
            }
        };
        match place {
            Place::Tune(row, col) => {
                if let Some(cards) = self.music.shelf_cards.get(row) {
                    set_card(cards, col);
                }
            }
            Place::PageAlbum(col) => set_card(&self.music.page_cards, col),
            Place::TuneRow(at) => set_song(&self.music.rows, at),
            Place::Queued(at) => set_song(&self.music.queue_rows, at),
            Place::Cover | Place::PageArt => {
                self.ui_tunes(|tunes| {
                    let there = image.is_some();
                    let image = image.unwrap_or_default();
                    if place == Place::Cover {
                        tunes.set_has_cover(there);
                        tunes.set_cover(image);
                    } else {
                        tunes.set_page_has_art(there);
                        tunes.set_page_art(image);
                    }
                });
            }
            Place::Shelf(row, col) => {
                if let Some(cards) = self.shelf_cards.get(row) {
                    set_card(cards, col);
                }
            }
            Place::Grid(index) => set_card(&self.grid_cards, index),
            Place::Idea(index) => set_card(&self.ideas.cards, index),
            Place::Example(index) => set_card(&self.ideas.examples.0, index),
            Place::ExampleWide(index) => set_card(&self.ideas.examples.1, index),
            Place::Episode(index) => set_card(&self.episode_cards, index),
            Place::Cast(index) => set_card(&self.cast_cards, index),
            Place::Similar(index) => set_card(&self.similar_cards, index),
            Place::Profile(index) => set_card(&self.account.cards, index),
            Place::Nowhere => {}
            Place::Me => {
                self.ui(|ui| {
                    ui.set_profile_has_art(image.is_some());
                    ui.set_profile_art(image.unwrap_or_default());
                });
            }
            Place::Channel(at) => self.logo_arrived(at, image),
            Place::Person(at) => self.person_arrived(at, image),
            Place::Addon(index) => {
                if let Some(mut row) = self.addon_rows.row_data(index) {
                    row.has_logo = image.is_some();
                    row.logo = image.unwrap_or_default();
                    self.addon_rows.set_row_data(index, row);
                }
            }
            Place::Download(index) => {
                if let Some(mut row) = self.download_rows.row_data(index) {
                    row.has_art = image.is_some();
                    row.art = image.unwrap_or_default();
                    self.download_rows.set_row_data(index, row);
                }
            }
            Place::Pick => {
                self.ui(|ui| {
                    let mut picked = ui.get_picked();
                    picked.has_art = image.is_some();
                    picked.art = image.unwrap_or_default();
                    ui.set_picked(picked);
                });
            }
            Place::Logo => {
                self.ui(|ui| {
                    let mut hero = ui.get_hero();
                    hero.has_logo = image.is_some();
                    hero.logo = image.unwrap_or_default();
                    ui.set_hero(hero);
                });
            }
        }
    }

    /// Asks for the pictures in and just around the window.
    pub fn load_visible(&mut self) {
        // The desktop's cards ask for their pictures themselves.
        if !self.tv && !matches!(self.screen, Screen::Friends | Screen::Song) {
            return;
        }
        let mut wanted: Vec<(Key, Place)> = Vec::new();
        let mut want = |item: &Item, shape: Shape, place: Place| {
            wanted.extend(item.art(shape).map(|url| ((url, shape), place)));
        };
        let left = self.theme().left();
        match self.screen {
            Screen::Home | Screen::Splash => {
                for (row, shelf) in self.shelves.iter().enumerate().skip(self.shelf_scroll.saturating_sub(1)).take(4) {
                    let count = self.fit(left, shelf.step()) + 5;
                    let first = shelf.scroll.saturating_sub(2);
                    for (col, item) in shelf.items.iter().enumerate().skip(first).take(count) {
                        want(item, shelf.shape, Place::Shelf(row, col));
                    }
                }
            }
            Screen::Search | Screen::Library | Screen::Folder | Screen::Friends => {
                let columns = self.columns();
                let first = self.grid_scroll.saturating_sub(1) * columns;
                for (index, item) in self.grid.iter().enumerate().skip(first).take(columns * 5) {
                    want(item, Shape::Poster, Place::Grid(index));
                }
            }
            Screen::Details => {
                let first = self.episode_scroll.saturating_sub(2);
                for (index, episode) in self.episodes.iter().enumerate().skip(first).take(self.episodes_fit() + 5) {
                    if let Some(art) = episode.still.clone().or_else(|| self.title.backdrop.clone()) {
                        wanted.push(((art, Shape::Wide), Place::Episode(index)));
                    }
                }
                if let Some(details) = &self.details {
                    let first = self.cast_scroll.saturating_sub(2);
                    let near = details.cast.iter().enumerate().skip(first).take(self.cast_fit() + 5);
                    wanted.extend(near.filter_map(|(index, person)| {
                        Some(((person.photo.clone()?, Shape::Face), Place::Cast(index)))
                    }));
                    let first = self.similar_scroll.saturating_sub(2);
                    let near = details.similar.iter().enumerate().skip(first).take(self.similar_fit() + 5);
                    wanted.extend(near.filter_map(|(index, title)| {
                        Some(((crate::posters::of(title)?, Shape::Poster), Place::Similar(index)))
                    }));
                }
            }
            Screen::Music | Screen::Song => wanted = self.music_in_view(),
            _ => {}
        }
        wanted.extend(
            self.ideas_in_view()
                .filter_map(|(index, item)| Some(((item.art(Shape::Poster)?, Shape::Poster), Place::Idea(index)))),
        );
        for (key, place) in wanted {
            if !self.places.get(&key).is_some_and(|places| places.contains(&place)) {
                self.picture(key, place, true);
            }
        }
    }
}
