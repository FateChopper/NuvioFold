//! The screens with a grid: search, the library, and everything in a collection or catalog.

use std::time::Duration;

use anyhow::Result;
use reqwest::Client;
use slint::{Model, SharedString};

use crate::app::{App, Place, post, texts};
use crate::collections::{self, List};
use crate::home::Item;
use crate::sources::{self, Source};
use crate::titles::Title;
use crate::{Screen, tmdb};

/// A collection or catalog that is open, with what was loaded of it.
pub struct Folder {
    name: String,
    pub lists: Vec<(String, List)>,
    pub tab: usize,
    pub tab_scroll: usize,
    titles: Vec<Title>,
    /// How many entries or pages to skip for the next part. None at the end.
    next: Option<u32>,
    loading: bool,
    /// The collection's picture, for behind the screen.
    art: Option<String>,
}

impl Folder {
    pub fn new(name: String, lists: Vec<(String, List)>) -> Self {
        Self { name, lists, tab: 0, tab_scroll: 0, titles: Vec::new(), next: Some(0), loading: false, art: None }
    }

    pub fn with_art(self, art: Option<String>) -> Self {
        Self { art, ..self }
    }
}

struct Part {
    titles: Vec<Title>,
    next: Option<u32>,
    /// The same list, once TMDB's number for its word is known.
    list: Option<List>,
}

/// One part of a list, counted from 0.
pub async fn titles(client: &Client, sources: &[Source], key: &str, list: &List, at: u32) -> Result<Vec<Title>> {
    Ok(part(client, sources, key, list, at).await?.titles)
}

async fn part(client: &Client, sources: &[Source], key: &str, list: &List, at: u32) -> Result<Part> {
    let more = |titles: Vec<Title>| {
        let next = (!titles.is_empty()).then_some(at + 1);
        Part { titles, next, list: None }
    };
    match list {
        List::Known(titles) => Ok(Part { titles: titles.clone(), next: None, list: None }),
        List::Tmdb(list) => Ok(more(tmdb::list(client, key, list, at as usize + 1).await?)),
        List::Keyword(word, list) => {
            let mut list = list.clone();
            if let Some(id) = tmdb::keyword(client, key, word).await {
                list.filters.push(("with_keywords", id.to_string()));
            }
            let titles = tmdb::list(client, key, &list, at as usize + 1).await?;
            Ok(Part { list: Some(List::Tmdb(list)), ..more(titles) })
        }
        List::AddOn(request) => {
            let paged = sources
                .iter()
                .filter(|source| source.manifest.transport_url == request.addon)
                .flat_map(|source| &source.manifest.catalogs)
                .any(|catalog| {
                    catalog.id == request.id && catalog.r#type == request.kind && catalog.supports_pagination()
                });
            let (titles, sent) = sources::page(client, request, None, at, None).await?;
            Ok(Part { titles, next: (paged && sent > 0).then_some(at + sent), list: None })
        }
    }
}

/// Everything in a list from the start, for a row.
pub async fn first(client: &Client, sources: &[Source], key: &str, list: &List) -> Vec<Title> {
    part(client, sources, key, list, 0).await.map(|part| part.titles).unwrap_or_default()
}

impl App {
    pub fn columns(&self) -> usize {
        if !self.tv || self.screen == Screen::Friends {
            return self.ui(|ui| ui.get_grid_columns()).unwrap_or(6).max(2) as usize;
        }
        // The keys of Search and the totals of the history stand to the left of the posters.
        let beside = match self.screen {
            Screen::Search => crate::ideas::KEYBOARD,
            Screen::Library if self.library_tab == 3 && !self.store.data.marks.is_empty() => crate::ideas::KEYBOARD,
            _ => 0.0,
        };
        let left = self.theme().left() + beside;
        (((self.width() - left - 72.0 + 22.0) / 176.0) as usize).max(2)
    }

    pub fn fill_grid(&mut self, items: Vec<Item>, note: &str) {
        self.forget_places(|place| matches!(place, Place::Grid(_)));
        self.grid = items;
        self.grid_scroll = 0;
        let ratings = self.store.data.settings.ratings;
        self.grid_cards
            .set_vec(self.grid.iter().map(|item| item.card(ratings, crate::art::Shape::Poster)).collect::<Vec<_>>());
        let columns = self.columns() as i32;
        self.ui(|ui| {
            ui.set_grid_columns(columns);
            ui.set_grid_scroll(0);
        });
        self.grid_note(note);
        if !self.tv {
            self.see_again(1);
        }
    }

    /// Says why the grid is empty: the first sentence large, the rest below it.
    fn grid_note(&self, note: &str) {
        let (headline, note) = note.split_once(". ").unwrap_or((note, ""));
        self.ui(|ui| {
            ui.set_grid_headline(headline.into());
            ui.set_grid_note(note.into());
        });
    }

    pub fn show_search(&mut self) {
        #[cfg(not(target_os = "android"))]
        self.tell_asking();
        self.leave_hero();
        self.scene_of(None, false);
        self.load_live();
        let keys = texts(self.search_keys());
        self.ui(|ui| {
            ui.set_query_hint("Search films and series".into());
            ui.set_keys(keys);
        });
        // Coming back to a search keeps its results.
        self.search(self.query.clone());
    }

    /// What Search shows before anything is typed: the latest searches and the genres.
    fn search_ideas(&mut self) {
        let (tmdb, today) = (!self.store.data.settings.tmdb_key.is_empty(), crate::titles::today());
        let genres = collections::ALL.iter().find(|collection| collection.id == "genres");
        let tiles = genres.map(|genres| genres.filled(&self.sources, tmdb, &today)).unwrap_or_default();
        self.fill_grid(tiles.into_iter().map(Item::Tile).collect(), "");
    }

    /// Searches once typing pauses.
    pub fn search(&mut self, query: String) {
        self.query = query.clone();
        self.search_turn += 1;
        #[cfg(not(target_os = "android"))]
        if self.shows_asking() {
            return self.asking_edited();
        }
        let turn = self.search_turn;
        let shown: SharedString = query.as_str().into();
        let query = query.trim().to_owned();
        let recent = if query.is_empty() { texts(&self.store.data.recent) } else { texts::<&str>([]) };
        self.ui(|ui| {
            if ui.get_query() != shown {
                ui.set_query(shown);
            }
            ui.set_recent(recent);
        });
        if query.is_empty() {
            self.show_ideas(true);
            return self.search_ideas();
        }
        self.show_ideas(false);
        let requests = sources::search_catalogs(&self.sources);
        if query.chars().count() < 2 {
            self.fill_grid(Vec::new(), "");
            return;
        }
        // Channels are found at once. They stand before the titles.
        let live: Vec<Item> = self.found_channels(&query, 12).into_iter().map(Item::Title).collect();
        if !live.is_empty() {
            self.fill_grid(live.clone(), "");
        }
        if requests.is_empty() && live.is_empty() {
            self.fill_grid(Vec::new(), "None of your add-ons can search. Add one that can in Add-ons.");
            return;
        }
        let client = self.client.clone();
        self.spawn(async move {
            tokio::time::sleep(Duration::from_millis(350)).await;
            let tasks: Vec<_> = requests
                .into_iter()
                .map(|request| {
                    let (client, query) = (client.clone(), query.clone());
                    tokio::spawn(
                        async move { sources::catalog(&client, &request, Some(&query)).await.unwrap_or_default() },
                    )
                })
                .collect();
            let mut found: Vec<Title> = Vec::new();
            for task in tasks {
                for title in task.await.unwrap_or_default() {
                    if !found.iter().any(|known| known.id == title.id && known.kind == title.kind) {
                        found.push(title);
                    }
                }
                let (found, query) = (found.clone(), query.clone());
                post(move |app| {
                    if app.search_turn == turn && app.screen == Screen::Search {
                        let live = app.found_channels(&query, 12).into_iter();
                        let note = if found.is_empty() && live.len() == 0 {
                            format!("Nothing found for \u{201c}{query}\u{201d}")
                        } else {
                            String::new()
                        };
                        app.fill_grid(live.chain(found).map(Item::Title).collect(), &note);
                        app.show_focus();
                    }
                });
            }
        });
    }

    pub fn show_library(&mut self) {
        self.look_ahead();
        self.library_tab = self.library_tab.min(self.library_pages().len() - 1);
        let items: Vec<Item> = match self.library_tab {
            0 => self.store.data.saved.iter().cloned().map(Item::Title).collect(),
            1 => {
                let mut titles: Vec<Title> = Vec::new();
                for progress in &self.store.data.progress {
                    if !titles.iter().any(|title| title.id == progress.title.id) {
                        titles.push(progress.title.clone());
                    }
                }
                titles.into_iter().map(Item::Title).collect()
            }
            crate::picker::TAB => Vec::new(),
            crate::cloud::TAB => self.cloud_items(),
            2 => self.coming().into_iter().map(Item::Coming).collect(),
            _ => self.history(),
        };
        if self.library_tab != 3 {
            self.hide_history();
        }
        if !self.picking() {
            self.hide_picker();
        }
        let cloud = self.cloud_note();
        let note = match (items.is_empty(), self.library_tab) {
            (false, _) => "",
            (true, crate::picker::TAB) => "",
            (true, crate::cloud::TAB) => &cloud,
            (true, 0) => "Nothing saved yet. Open a title and choose Save to keep it here.",
            (true, 1) => "Nothing watched yet. Titles you start show here, so you can go back to them.",
            (true, 2) => {
                "No new episodes yet. Save or watch a series, and its next episodes show here with their days."
            }
            (true, _) => "No history yet. What you finish shows here, day by day.",
        };
        self.leave_hero();
        self.scene_of(items.first().and_then(|item| item.title()).cloned().as_ref(), true);
        self.show_ideas(items.is_empty() && !matches!(self.library_tab, crate::picker::TAB | crate::cloud::TAB));
        self.fill_grid(items, note);
        let (tab, pages) = (self.library_tab as i32, texts(self.library_pages()));
        self.ui(|ui| {
            ui.set_grid_title("Library".into());
            ui.set_grid_tabs(pages);
            ui.set_grid_tab(tab);
            ui.set_grid_tab_scroll(0);
        });
        if self.picking() {
            self.open_picker();
        }
    }

    // A collection or catalog

    pub fn show_folder(&mut self, folder: Folder) {
        self.folder_turn += 1;
        self.show_ideas(false);
        self.hide_history();
        self.hide_picker();
        self.leave_hero();
        self.scene_from(folder.art.clone(), true);
        self.screen = Screen::Folder;
        self.dock_focused = false;
        (self.zone, self.row, self.col) = (0, 0, folder.tab);
        let tabs = if folder.lists.len() > 1 {
            folder.lists.iter().map(|(name, _)| name.clone()).collect()
        } else {
            Vec::new()
        };
        // With nothing to choose above it, the grid has the focus.
        if tabs.is_empty() {
            (self.zone, self.col) = (1, 0);
        }
        let (name, tab, scroll) = (folder.name.clone(), folder.tab as i32, folder.tab_scroll as i32);
        self.ui(|ui| {
            ui.set_grid_title(name.into());
            ui.set_grid_tabs(texts(tabs));
            ui.set_grid_tab(tab);
            ui.set_grid_tab_scroll(scroll);
            ui.set_screen(Screen::Folder);
        });
        let items = folder.titles.iter().cloned().map(Item::Title).collect();
        let fresh = folder.titles.is_empty();
        self.folder = Some(Folder { loading: false, ..folder });
        self.fill_grid(items, if fresh { "Loading…" } else { "" });
        if fresh {
            self.load_more();
        }
    }

    pub fn pick_folder_tab(&mut self, tab: usize) {
        let shown = self.fit(self.theme().left(), 132.0);
        let Some(folder) = self.folder.as_mut().filter(|folder| tab < folder.lists.len()) else { return };
        folder.tab_scroll = crate::input::follow(folder.tab_scroll, tab, shown);
        let (scroll, same) = (folder.tab_scroll as i32, folder.tab == tab);
        if !same {
            (folder.tab, folder.next, folder.loading) = (tab, Some(0), false);
            folder.titles.clear();
        }
        self.ui(|ui| ui.set_grid_tab_scroll(scroll));
        if same {
            return;
        }
        self.folder_turn += 1;
        self.ui(|ui| ui.set_grid_tab(tab as i32));
        self.fill_grid(Vec::new(), "Loading…");
        self.load_more();
    }

    /// Loads the next part of the open folder, unless it is on its way or there is none.
    pub fn load_more(&mut self) {
        let Some(folder) = self.folder.as_mut().filter(|folder| !folder.loading) else { return };
        let (Some(at), Some((_, list))) = (folder.next, folder.lists.get(folder.tab)) else { return };
        folder.loading = true;
        let (turn, list) = (self.folder_turn, list.clone());
        let (client, sources) = (self.client.clone(), self.sources.clone());
        let key = self.store.data.settings.tmdb_key.clone();
        self.spawn(async move {
            // Moving quickly along the tabs asks only for the one it ends on.
            if at == 0 {
                tokio::time::sleep(Duration::from_millis(180)).await;
            }
            if !crate::app::still(move |app| app.folder_turn == turn).await {
                return;
            }
            let part = part(&client, &sources, &key, &list, at).await;
            post(move |app| {
                if app.folder_turn == turn && app.folder.is_some() {
                    app.part_arrived(part);
                }
            });
        });
    }

    fn part_arrived(&mut self, part: Result<Part>) {
        let ratings = self.store.data.settings.ratings;
        let columns = self.columns();
        let Some(folder) = &mut self.folder else { return };
        folder.loading = false;
        let mut failed = false;
        let before = folder.titles.len();
        match part {
            Ok(part) => {
                for title in part.titles {
                    if !folder.titles.iter().any(|known| known.id == title.id) {
                        folder.titles.push(title);
                    }
                }
                // An add-on that repeats itself has no more to give.
                folder.next = part.next.filter(|_| folder.titles.len() > before);
                if let (Some(list), Some(slot)) = (part.list, folder.lists.get_mut(folder.tab)) {
                    slot.1 = list;
                }
            }
            Err(_) => (folder.next, failed) = (None, true),
        }
        let new: Vec<Item> = folder.titles[before..].iter().cloned().map(Item::Title).collect();
        let few = folder.titles.len() < columns * 4;
        let note = match (folder.titles.is_empty(), failed) {
            (false, _) => "",
            (true, true) => "This list couldn't be loaded. Check your connection and try again.",
            (true, false) => "There is nothing in this list",
        };
        for item in new {
            self.grid_cards.push(item.card(ratings, crate::art::Shape::Poster));
            self.grid.push(item);
        }
        debug_assert_eq!(self.grid_cards.row_count(), self.grid.len());
        self.grid_note(note);
        self.show_focus();
        if !self.tv && before == 0 {
            self.see_again(1);
        }
        if few {
            self.load_more();
        }
    }
}
