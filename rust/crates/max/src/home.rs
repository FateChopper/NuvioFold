//! Home: Continue Watching, the add-ons' catalogs and the collections.

use std::collections::HashMap;
use std::rc::Rc;

use slint::VecModel;

use crate::app::{App, Place, post};
use crate::art::Shape;
use crate::browse::Folder;
use crate::collections::{self, List, Tile};
use crate::coming::Coming;
use crate::sources::{self, CatalogRequest};
use crate::store::Progress;
use crate::titles::Title;
use crate::{Card, Hero, Screen, Shelf};

/// How many titles of a catalog Home shows before "See all".
const IN_A_ROW: usize = 30;

pub struct ShelfData {
    /// What stays the same for this row between runs, for hiding it and for keeping its place.
    pub key: String,
    pub name: String,
    pub kind: String,
    pub items: Vec<Item>,
    pub col: usize,
    pub scroll: usize,
    pub shape: Shape,
    /// The names stand under the pictures.
    pub captioned: bool,
}

/// A card on Home or in a grid.
#[derive(Clone)]
pub enum Item {
    Title(Title),
    Resume(Progress),
    /// An episode of a series the viewer follows.
    Coming(Coming),
    /// What was watched of a title on one day.
    Seen(crate::history::Seen),
    Tile(&'static collections::Folder),
    /// The rest of a catalog.
    All(CatalogRequest),
}

impl Item {
    pub fn title(&self) -> Option<&Title> {
        match self {
            Self::Title(title) => Some(title),
            Self::Resume(progress) => Some(&progress.title),
            Self::Coming(coming) => Some(&coming.title),
            Self::Seen(seen) => Some(&seen.title),
            _ => None,
        }
    }

    /// The picture that suits a card of this shape best.
    pub fn art(&self, shape: Shape) -> Option<String> {
        if let Self::Tile(folder) = self {
            return Some(format!("{}{}", crate::pictures::COVER, folder.id));
        }
        let still = match self {
            Self::Resume(progress) => progress.still.clone(),
            Self::Coming(coming) => coming.still.clone(),
            _ => None,
        };
        let title = self.title()?;
        let backdrop = title.backdrop.clone();
        let poster = if shape == Shape::Poster { crate::posters::of(title) } else { title.poster.clone() };
        if shape == Shape::Wide { still.or(backdrop).or(poster) } else { poster.or(backdrop) }
    }

    /// `ratings` asks for the score in the corner. A poster that already tells it needs none.
    pub fn card(&self, ratings: bool, shape: Shape) -> Card {
        let title = match self {
            Self::Title(title) => title,
            Self::Resume(progress) => {
                let left = match progress.duration > 0.0 {
                    true => format!("{} left", crate::playback::minutes(progress.duration - progress.position)),
                    false => "Up next".to_owned(),
                };
                let place = if progress.code.is_empty() { String::new() } else { format!("{} · ", progress.code) };
                return Card {
                    id: progress.video.as_str().into(),
                    title: progress.title.name.as_str().into(),
                    caption: format!("{place}{left}").into(),
                    progress: progress.share(),
                    ..Card::default()
                };
            }
            Self::Coming(coming) => return coming.card(),
            Self::Seen(seen) => return seen.card(),
            Self::Tile(folder) => {
                return Card {
                    id: folder.id.into(),
                    title: folder.title.into(),
                    tile: true,
                    branded: crate::covers::has_logo(folder.id),
                    ..Card::default()
                };
            }
            Self::All(_) => return Card { title: "See all".into(), ..Card::default() },
        };
        Card {
            id: title.id.as_str().into(),
            title: title.name.as_str().into(),
            caption: title.year.trim_end_matches(['-', '–']).into(),
            rating: if ratings && !(shape == Shape::Poster && crate::posters::rates(title)) {
                title.rating.as_str().into()
            } else {
                "".into()
            },
            ..Card::default()
        }
    }
}

impl ShelfData {
    /// `room` is what lies between two panes of glass, when the rows have them.
    fn height(&self, room: f32) -> f32 {
        self.shape.size().1 + if self.captioned { 112.0 } else { 74.0 } + room
    }

    /// From one card to the next.
    pub fn step(&self) -> f32 {
        self.shape.size().0 + 20.0
    }
}

pub fn kind_name(kind: &str) -> &str {
    match kind {
        "movie" => "films",
        "series" => "series",
        "tv" | "channel" => "channels",
        other => other,
    }
}

/// The new rows, where those that are in view keep their places. One that arrives later goes below them.
fn stay_put(before: &[ShelfData], mut new: Vec<ShelfData>, lowest: usize) -> Vec<ShelfData> {
    let mut rows: Vec<ShelfData> = Vec::with_capacity(new.len());
    for old in before.iter().take(lowest + 1) {
        if let Some(at) = new.iter().position(|shelf| shelf.key == old.key) {
            rows.push(new.remove(at));
        }
    }
    rows.extend(new);
    rows
}

impl App {
    pub fn reload_sources(&mut self) {
        let data = &mut self.store.data;
        data.servers.retain(|server| data.addons.iter().any(|addon| addon.url == server.url()));
        crate::servers::know(&data.servers);
        self.sources = sources::enabled(&self.store.data.addons);
        self.know_plugins();
        self.know_usenet();
        self.forget_details();
        let file = self.data_folder.join("home.json");
        let mut before: HashMap<String, Vec<Title>> =
            std::fs::read(&file).ok().and_then(|bytes| serde_json::from_slice(&bytes).ok()).unwrap_or_default();
        self.catalogs = sources::home_catalogs(&self.sources)
            .into_iter()
            .map(|request| {
                let titles = before.remove(&request.key());
                (request, titles)
            })
            .collect();
        for (index, (request, _)) in self.catalogs.iter().enumerate() {
            let (client, request) = (self.client.clone(), request.clone());
            self.spawn(async move {
                let titles = sources::catalog(&client, &request, None).await;
                post(move |app| {
                    // Ignore an answer for an earlier set of add-ons.
                    let Some(slot) = app.catalogs.get_mut(index).filter(|slot| slot.0 == request) else { return };
                    let titles = match titles {
                        Ok(titles) => titles,
                        // Without a connection, what was there last time is better than nothing.
                        Err(_) => slot.1.take().unwrap_or_default(),
                    };
                    let changed = slot.1.as_ref() != Some(&titles);
                    slot.1 = Some(titles);
                    app.keep_home();
                    app.fill_ideas();
                    if changed && app.screen == Screen::Home {
                        app.show_home();
                        app.show_focus();
                    }
                });
            });
        }
    }

    /// Keeps Home on the disk once it is complete, so it is there at once next time.
    fn keep_home(&self) {
        if self.catalogs.iter().any(|(_, titles)| titles.is_none()) {
            return;
        }
        let rows: HashMap<String, &Vec<Title>> =
            self.catalogs.iter().filter_map(|(request, titles)| Some((request.key(), titles.as_ref()?))).collect();
        let Ok(bytes) = serde_json::to_vec(&rows) else { return };
        let file = self.data_folder.join("home.json");
        self.runtime.spawn_blocking(move || {
            let next = file.with_extension("json.new");
            let _ = crate::store::write_private(&next, &bytes).and_then(|()| std::fs::rename(&next, &file));
        });
    }

    /// The key and name of every row that Home could show below Continue Watching.
    pub fn home_rows(&self) -> Vec<(String, String)> {
        let rows = self.rows().into_iter();
        std::iter::once(("coming".to_owned(), "New and coming up".to_owned()))
            .chain(rows.map(|shelf| (shelf.key, format!("{} {}", shelf.name, shelf.kind).trim().to_owned())))
            .collect()
    }

    pub fn rows(&self) -> Vec<ShelfData> {
        let theme = self.theme();
        let shelf = |key: String, name: &str, kind: &str, items: Vec<Item>, shape, captioned| ShelfData {
            key,
            name: name.into(),
            kind: kind.into(),
            items,
            col: 0,
            scroll: 0,
            shape,
            captioned,
        };
        let mut catalogs = self.catalogs.iter().map(|(request, titles)| {
            let titles = titles.as_deref().unwrap_or_default();
            let mut items: Vec<Item> = titles.iter().take(IN_A_ROW).cloned().map(Item::Title).collect();
            if titles.len() >= 20 {
                items.push(Item::All(request.clone()));
            }
            shelf(request.key(), &request.name, &request.of(), items, theme.cards, true)
        });
        let (tmdb, today) = (!self.store.data.settings.tmdb_key.is_empty(), crate::titles::today());
        let mut collections = collections::ALL.iter().filter(|collection| collection.is_on(&today)).map(|collection| {
            let shape = match collection.tile {
                Tile::Poster => Shape::Poster,
                Tile::Wide => Shape::Wide,
                Tile::Square => Shape::Square,
            };
            let items = collection.filled(&self.sources, tmdb, &today).into_iter().map(Item::Tile).collect();
            shelf(collection.id.into(), collection.name.0, collection.name.1, items, shape, false)
        });
        let own = self.personal_rows();
        let mut personal = own.into_iter().map(|row| {
            let items = row.titles.into_iter().map(Item::Title).collect();
            shelf(row.key.into(), &row.name.0, &row.name.1, items, theme.cards, true)
        });
        // Three rows made for the viewer, two catalogs, the season and what is trending. After that two catalogs, a row
        // for the viewer and a collection in turn.
        let mut rows: Vec<ShelfData> = personal.by_ref().take(3).collect();
        rows.extend(catalogs.by_ref().take(2));
        rows.extend(personal.next());
        rows.extend(collections.by_ref().take(2));
        loop {
            let before = rows.len();
            rows.extend(catalogs.by_ref().take(2));
            rows.extend(personal.next());
            rows.extend(collections.by_ref().find(|shelf| !shelf.items.is_empty()));
            if rows.len() == before {
                return rows;
            }
        }
    }

    pub fn show_home(&mut self) {
        self.look_ahead();
        self.fill_personal();
        let focused = self.shelves.get(self.home_row).map(|shelf| shelf.key.clone());
        let old: HashMap<String, (usize, usize)> =
            self.shelves.iter().map(|shelf| (shelf.key.clone(), (shelf.col, shelf.scroll))).collect();
        let resume = self.store.data.continue_watching().into_iter().take(20).cloned().map(Item::Resume).collect();
        let mut shelves = vec![ShelfData {
            key: "continue".into(),
            name: "Continue".into(),
            kind: "watching".into(),
            items: resume,
            col: 0,
            scroll: 0,
            shape: Shape::Wide,
            captioned: true,
        }];
        shelves.push(ShelfData {
            key: "coming".into(),
            name: "New".into(),
            kind: "and coming up".into(),
            items: self.coming_soon(),
            col: 0,
            scroll: 0,
            shape: Shape::Wide,
            captioned: true,
        });
        shelves.extend(self.rows());
        let hidden = &self.store.data.settings.hidden_rows;
        shelves.retain(|shelf| !shelf.items.is_empty() && !hidden.contains(&shelf.key));
        for shelf in &mut shelves {
            if let Some((col, scroll)) = old.get(&shelf.key) {
                shelf.col = (*col).min(shelf.items.len() - 1);
                shelf.scroll = (*scroll).min(shelf.col);
            }
        }
        if !self.home_opens {
            shelves = stay_put(&self.shelves, shelves, self.lowest_shelf());
        }
        self.home_opens = false;
        self.shelves = shelves;
        // Shelves arrive in any order. Stay on the same one, unless nobody has moved yet.
        let same =
            focused.filter(|_| self.touched).and_then(|key| self.shelves.iter().position(|shelf| shelf.key == key));
        self.home_row = same.unwrap_or(0);
        self.shelf_scroll = self.home_row;

        self.forget_places(|place| matches!(place, Place::Shelf(..)));
        self.shelf_cards.clear();
        let mut rows = Vec::new();
        let mut y = 0.0;
        let room = self.theme().room(self.tv);
        let ratings = self.store.data.settings.ratings;
        let ranked = self.shelves.iter().position(|shelf| {
            self.theme().ranks && shelf.captioned && shelf.key != "continue" && shelf.key != "coming"
        });
        for (row, shelf) in self.shelves.iter().enumerate() {
            let card = |(at, item): (usize, &Item)| {
                let mut card = item.card(ratings, shelf.shape);
                if ranked == Some(row) && at < 10 && item.title().is_some() {
                    card.rank = (at + 1).to_string().into();
                }
                card
            };
            let cards = Rc::new(VecModel::from(shelf.items.iter().enumerate().map(card).collect::<Vec<_>>()));
            self.shelf_cards.push(cards.clone());
            let (card_w, art_h) = shelf.shape.size();
            rows.push(Shelf {
                name: shelf.name.as_str().into(),
                kind: shelf.kind.as_str().into(),
                card_w,
                art_h,
                captioned: shelf.captioned,
                y,
                scroll: shelf.scroll as i32,
                cards: cards.into(),
            });
            y += shelf.height(room);
        }
        self.shelf_model.set_vec(rows);
        let loading = self.catalogs.iter().any(|(_, titles)| titles.is_none());
        let notice = if !self.shelves.is_empty() {
            ""
        } else if self.store.data.addons.is_empty() {
            "Bring your own films and series. Add-ons fill this page with their catalogs. Add your first one, and everything it knows shows here."
        } else if loading {
            "Loading your catalogs…"
        } else {
            "Your add-ons sent no catalogs. Check your connection, or add one that has catalogs."
        };
        let (headline, notice) = notice.split_once(". ").unwrap_or((notice, ""));
        self.ui(|ui| {
            ui.set_notice_headline(headline.into());
            ui.set_notice(notice.into());
        });
        self.scroll_home();
        if !self.tv {
            self.see_again(0);
            if self.screen == Screen::Home || self.screen == Screen::Splash {
                (self.row, self.col) = (self.home_row, self.shelves.get(self.home_row).map_or(0, |shelf| shelf.col));
                self.show_picks();
            }
            return;
        }
        if self.screen == Screen::Home || self.screen == Screen::Splash {
            self.row = self.home_row;
            self.col = self.shelves.get(self.row).map_or(0, |shelf| shelf.col);
            self.hero_from_focus();
        }
    }

    /// The last row that the viewer sees now.
    fn lowest_shelf(&self) -> usize {
        if self.tv {
            return self.shelf_scroll + 1;
        }
        self.in_view.iter().filter(|place| place.0 == 0).map(|place| place.1).max().unwrap_or(0)
    }

    /// Moves the shelves so the focused card is in view.
    pub fn scroll_home(&mut self) {
        use slint::Model;
        let room = self.theme().room(self.tv);
        let y: f32 = self.shelves.iter().take(self.shelf_scroll).map(|shelf| shelf.height(room)).sum();
        self.ui(|ui| ui.set_shelf_scroll(y));
        for (index, shelf) in self.shelves.iter().enumerate() {
            if let Some(mut row) = self.shelf_model.row_data(index)
                && row.scroll != shelf.scroll as i32
            {
                row.scroll = shelf.scroll as i32;
                self.shelf_model.set_row_data(index, row);
            }
        }
    }

    pub fn hero_from_focus(&mut self) {
        // A desktop shows its own picks at the top, whatever the mouse is over.
        if !self.tv {
            return;
        }
        let item = self.shelves.get(self.row).and_then(|shelf| shelf.items.get(self.col)).cloned();
        let words = match &item {
            Some(Item::Tile(folder)) => {
                (folder.title.to_owned(), "Open it to see every film and series inside.".to_owned())
            }
            Some(Item::All(request)) => {
                (format!("{} {}", request.name, request.of()), "Everything in this list, and its genres.".into())
            }
            Some(item) => {
                if let Some(title) = item.title().cloned() {
                    self.hero(title, self.hero_title.is_none());
                }
                return;
            }
            None => (String::new(), String::new()),
        };
        self.leave_hero();
        let hero = Hero { title: words.0.into(), overview: words.1.into(), ..Hero::default() };
        self.ui(|ui| ui.set_hero(hero));
        let art = if let Some(Item::Tile(folder)) = &item { folder.art() } else { None };
        self.scene_from(art, false);
    }

    /// Opens the card on Home, or in a grid, that is `item`.
    pub fn open_item(&mut self, item: Item) {
        match item {
            Item::Title(title) if title.kind == crate::channels::KIND => self.watch_id(&title.id),
            Item::Title(title) => self.open_title(title),
            Item::Resume(progress) => self.open_title(progress.title),
            Item::Coming(coming) => self.open_title(coming.title),
            Item::Seen(seen) => self.open_title(seen.title),
            Item::Tile(folder) => {
                let tmdb = !self.store.data.settings.tmdb_key.is_empty();
                let lists = folder.lists(&self.sources, tmdb, &crate::titles::today());
                self.leave_a_step();
                self.show_folder(Folder::new(folder.title.to_owned(), lists).with_art(folder.art()));
                self.show_focus();
            }
            Item::All(request) => {
                let name = format!("{} {}", request.name, request.of());
                let catalog = self
                    .sources
                    .iter()
                    .filter(|source| source.manifest.transport_url == request.addon)
                    .flat_map(|source| &source.manifest.catalogs)
                    .find(|catalog| catalog.id == request.id && catalog.r#type == request.kind);
                let genres = catalog
                    .into_iter()
                    .flat_map(|catalog| &catalog.extra)
                    .filter(|extra| extra.name == "genre")
                    .flat_map(|extra| extra.options.iter().take(60).cloned());
                let mut lists = vec![("All".to_owned(), List::AddOn(request.clone()))];
                lists.extend(genres.map(|genre| {
                    (genre.clone(), List::AddOn(CatalogRequest { genre: Some(genre), ..request.clone() }))
                }));
                self.leave_a_step();
                self.show_folder(Folder::new(name, lists));
                self.show_focus();
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_row_that_arrives_later_goes_below_what_is_in_view() {
        let shelf = |key: &str| ShelfData {
            key: key.into(),
            name: String::new(),
            kind: String::new(),
            items: Vec::new(),
            col: 0,
            scroll: 0,
            shape: Shape::Poster,
            captioned: true,
        };
        let before = ["continue", "films", "series", "tiles"].map(shelf);
        let new = ["continue", "for you", "films", "series", "tiles"].map(shelf).into_iter().collect();
        let keys: Vec<_> = stay_put(&before, new, 1).into_iter().map(|shelf| shelf.key).collect();
        assert_eq!(keys, ["continue", "films", "for you", "series", "tiles"]);
    }
}
