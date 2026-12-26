//! The screen of Music: its pages with rows of covers, the search, and what is inside an album, an artist or a podcast.

use std::rc::Rc;
use std::time::{Duration, Instant};

use anyhow::Result;
use slint::{Model, VecModel};

use super::catalogue::{self, Found, GENRES, List, STATIONS};
use super::offline::{HERE, Stand};
use super::song::{Album, Entry, Group, Kind, Song, clock};
use crate::app::{App, Place, model, post, texts};
use crate::art::Shape;
use crate::input::follow;
use crate::sites::{self, Link, Site};
use crate::titles::Title;
use crate::{Card, Screen, Shelf, SongRow};

pub const TABS: [&str; 7] = ["Music", "Podcasts", "Audiobooks", "Radio", "Your music", "Videos & live", "Search"];
/// YouTube, Twitch and Kick.
const VIDEOS: usize = 5;
pub const SEARCH: usize = 6;
/// How long a list counts as fresh.
const FRESH: Duration = Duration::from_secs(30 * 60);
/// The width of a row's keys on a TV, which stand beside what was found.
const KEYS: f32 = 382.0;
/// The space under the covers of a row, down to the next.
const BELOW: f32 = 128.0;
/// Rows that are made for a list. Podcasts can have hundreds of episodes.
pub const MOST_ROWS: usize = 300;

/// A row of covers.
#[derive(Clone)]
pub struct Row {
    key: String,
    name: String,
    kind: String,
    entries: Vec<Entry>,
    pub col: usize,
    pub scroll: usize,
}

impl Row {
    fn new(name: &str, kind: &str, entries: Vec<Entry>) -> Self {
        let key = format!("{name} {kind}");
        Self { key, name: name.into(), kind: kind.into(), entries, col: 0, scroll: 0 }
    }

    pub fn len(&self) -> usize {
        self.entries.len()
    }

    pub fn entry(&self, col: usize) -> Option<&Entry> {
        self.entries.get(col)
    }
}

/// Something that is open, with its songs.
pub struct Page {
    pub album: Album,
    pub songs: Vec<Song>,
    /// The albums of an artist, below the songs.
    albums: Vec<Entry>,
    pub scroll: usize,
    loaded: bool,
    /// Where the focus was on the screen before it.
    from: (usize, usize, usize),
}

/// What a button of an open page does.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Act {
    Play,
    Shuffle,
    Keep,
    Download,
    Undownload,
    Delete,
}

fn shape(entry: &Entry) -> Shape {
    if matches!(entry, Entry::Album(album) if album.group == Group::Artist) { Shape::Face } else { Shape::Square }
}

fn card(entry: &Entry) -> Card {
    let (title, caption) = match entry {
        Entry::Song(song) => (&song.title, song.artist.clone()),
        Entry::Album(album) => {
            (&album.title, if album.group == Group::Artist { String::new() } else { album.artist.clone() })
        }
        Entry::Link(link) => (&link.title, link.note.clone()),
    };
    let person = shape(entry) == Shape::Face;
    Card {
        id: title.as_str().into(),
        title: title.as_str().into(),
        caption: caption.into(),
        // A person without a picture shows their first letter.
        badge: match entry {
            _ if person => title.chars().next().map(String::from).unwrap_or_default().into(),
            Entry::Link(link) if link.live => "Live".into(),
            _ => "".into(),
        },
        person,
        ..Card::default()
    }
}

impl App {
    pub fn show_music(&mut self) {
        self.leave_hero();
        let query = self.music.query.clone();
        self.ui(|ui| ui.set_query(query.into()));
        let tabs: Vec<&str> = TABS.iter().copied().take(if self.tv { TABS.len() } else { SEARCH }).collect();
        let keys = texts(self.search_keys());
        if self.tv {
            self.ui(|ui| ui.set_keys(keys));
        }
        self.ui_tunes(|tunes| tunes.set_tabs(texts(tabs)));
        if self.page_open() {
            self.zone = 2;
            return self.show_page();
        }
        self.col = self.music.tab;
        self.fill_music();
        self.scene_of(None, false);
    }

    /// Starts again at the first page, as from the navigation.
    pub fn reset_music(&mut self) {
        self.close_pages();
        self.music.query.clear();
        if self.music.tab == SEARCH {
            self.music.tab = 0;
        }
    }

    /// Whether the user has a place where songs of the charts can come from.
    fn has_song_source(&self) -> bool {
        let addons = self.music.kept.addons.iter().any(|addon| addon.enabled && !addon.books);
        addons || !crate::debrid::accounts(&self.store.data.settings).is_empty()
    }

    fn wanted_lists(&self) -> Vec<(List, String, &'static str)> {
        let named = |list: List, name: &str, kind: &'static str| (list, name.to_owned(), kind);
        match self.music.tab {
            0 => {
                let free = [
                    named(List::FreeSongs, "Free songs", "from their artists"),
                    named(List::FreeAlbums, "Free albums", "from small labels"),
                    named(List::Concerts, "Concerts", "recorded live"),
                ];
                let mut charts = vec![named(List::TopSongs, "Top", "songs"), named(List::TopAlbums, "Top", "albums")];
                charts.extend((0..GENRES.len()).map(|at| named(List::Genre(at), GENRES[at].0, "songs")));
                // What plays at once comes first for someone without an account.
                if self.has_song_source() {
                    charts.into_iter().chain(free).collect()
                } else {
                    free.into_iter().chain(charts).collect()
                }
            }
            1 => vec![named(List::Podcasts, "Top", "podcasts")],
            2 => vec![
                named(List::FreeBooks, "Free books", "read by volunteers"),
                named(List::Books, "Top", "audiobooks"),
            ],
            3 => {
                let mut lists = vec![named(List::Stations, "Popular", "stations")];
                lists.extend(STATIONS.iter().enumerate().map(|(at, name)| {
                    let mut name = (*name).to_owned();
                    name[..1].make_ascii_uppercase();
                    (List::StationsOf(at), name, "stations")
                }));
                lists
            }
            _ => Vec::new(),
        }
    }

    /// The rows of the user's own that a page starts with.
    fn own_rows(&self) -> Vec<Row> {
        let kept = &self.music.kept;
        let songs = |songs: &[Song]| songs.iter().cloned().map(Entry::Song).collect::<Vec<_>>();
        let albums = |group: &[Group]| {
            let albums = kept.albums.iter().filter(|album| group.contains(&album.group));
            albums.cloned().map(Entry::Album).collect::<Vec<_>>()
        };
        let begun = |podcasts: bool| {
            let begun = kept.begun().into_iter().filter(|song| song.id.starts_with("podcast:") == podcasts);
            begun.map(Entry::Song).collect::<Vec<_>>()
        };
        let held = |books: usize| self.music.held[books].clone().unwrap_or_default();
        match self.music.tab {
            0 => {
                let recent = kept.recent.iter().filter(|song| song.kind == Kind::Song).cloned().collect::<Vec<_>>();
                vec![Row::new("Recently", "played", songs(&recent))]
            }
            1 => vec![
                Row::new("Continue", "listening", begun(true)),
                Row::new("Your", "podcasts", albums(&[Group::Podcast])),
                Row::new("On this device", "", self.music.offline.albums(Group::Podcast)),
            ],
            2 => vec![
                Row::new("Continue", "listening", begun(false)),
                Row::new("Your", "books", albums(&[Group::Book])),
                Row::new("On this device", "", self.music.offline.albums(Group::Book)),
                Row::new("In your cloud", "", held(1)),
            ],
            3 => vec![Row::new("Your", "stations", songs(&kept.stations))],
            VIDEOS => {
                let links = |links: Vec<Link>| links.into_iter().map(Entry::Link).collect::<Vec<_>>();
                let mut rows: Vec<Row> =
                    sites::rows().into_iter().map(|(name, kind, found)| Row::new(name, kind, links(found))).collect();
                rows.insert(1, Row::new("Your", "videos and channels", links(kept.sites.clone())));
                rows
            }
            _ => {
                let playlists = kept.playlists.iter().map(|list| {
                    Entry::Album(Album {
                        id: list.id.clone(),
                        group: Group::Playlist,
                        title: list.name.clone(),
                        artist: match list.songs.len() {
                            1 => "1 song".to_owned(),
                            count => format!("{count} songs"),
                        },
                        art: list.songs.iter().find_map(|song| song.art.clone()),
                    })
                });
                vec![
                    Row::new("Saved", "songs", songs(&kept.songs)),
                    Row::new("On this device", "", self.music.offline.songs()),
                    Row::new("Your", "playlists", playlists.collect()),
                    Row::new("Saved", "albums", albums(&[Group::Album])),
                    Row::new("Your", "artists", albums(&[Group::Artist])),
                    Row::new("In your cloud", "", held(0)),
                    Row::new("Your", "stations", songs(&kept.stations)),
                    Row::new("Recently", "played", songs(&kept.recent)),
                ]
            }
        }
    }

    /// Makes the rows of the page that is open from what is there, and asks for the rest.
    pub fn fill_music(&mut self) {
        self.ask_for_lists();
        let wanted = self.wanted_lists();
        let mut rows =
            if self.music.tab == SEARCH { self.music.found.clone().unwrap_or_default() } else { self.own_rows() };
        let mut waits = false;
        for (list, name, kind) in &wanted {
            match self.music.lists.get(list) {
                Some((_, Some(entries))) => rows.push(Row::new(name, kind, entries.clone())),
                _ => waits = true,
            }
        }
        rows.retain(|row| !row.entries.is_empty());
        for row in &mut rows {
            if let Some(old) = self.music.shelves.iter().find(|old| old.key == row.key) {
                row.col = old.col.min(row.entries.len() - 1);
                row.scroll = old.scroll.min(row.col);
            }
        }
        // Rows arrive in any order. The focus stays on the same one.
        let here = self.screen == Screen::Music && self.zone == 1 && self.music.pages.is_empty();
        let key = self.music.shelves.get(if here { self.row } else { self.music.scroll }).map(|row| row.key.clone());
        // At the top it stays at the top, whatever arrives there.
        let moved = here || self.music.scroll > 0;
        let at = rows.iter().position(|row| moved && Some(&row.key) == key.as_ref()).unwrap_or(0);
        self.music.scroll = at;
        if here {
            self.row = at;
            match rows.get(at) {
                Some(row) => self.col = self.col.min(row.len() - 1),
                None => (self.zone, self.row, self.col) = (0, 0, self.music.tab),
            }
        }
        let empty = rows.is_empty();
        self.music.shelves = rows;
        self.show_shelves();
        let note = match self.music.tab {
            _ if !empty => String::new(),
            SEARCH if self.music.query.trim().is_empty() => {
                "Search songs, artists, podcasts, books and stations.".to_owned()
            }
            SEARCH if self.music.found.is_none() => "Searching…".to_owned(),
            SEARCH => format!("Nothing found for \u{201c}{}\u{201d}", self.music.query.trim()),
            4 => "Hold OK on a song or an album to save it here.".to_owned(),
            _ if waits => "Loading…".to_owned(),
            _ => "The lists couldn't be loaded. Check your connection and try again.".to_owned(),
        };
        let note = if self.tv { note } else { note.replace("Hold OK on", "Right-click") };
        let (tab, searching) = (self.music.tab as i32, self.music.tab == SEARCH);
        self.ui_tunes(|tunes| {
            tunes.set_tab(tab);
            tunes.set_searching(searching);
            tunes.set_note(note.into());
        });
    }

    fn show_shelves(&mut self) {
        self.forget_places(|place| matches!(place, Place::Tune(..)));
        self.music.shelf_cards.clear();
        let links = self.music.shelves.iter().any(|row| matches!(row.entries.first(), Some(Entry::Link(_))));
        let tints: Vec<_> = sites::ALL
            .iter()
            .filter(|_| links)
            .map(|site| (*site, slint::Image::from_rgba8(crate::art::tint(site.colour(), 256))))
            .collect();
        let (_, high) = Shape::Square.size();
        let rows: Vec<Shelf> = self
            .music
            .shelves
            .iter()
            .enumerate()
            .map(|(at, row)| {
                let mut cards: Vec<Card> = row.entries.iter().map(card).collect();
                for (card, entry) in cards.iter_mut().zip(&row.entries) {
                    if let Entry::Link(link) = entry
                        && link.art.is_none()
                        && let Some((_, tint)) = tints.iter().find(|(site, _)| Site::of(&link.url) == Some(*site))
                    {
                        (card.tile, card.has_art, card.art) = (true, true, tint.clone());
                    }
                    if let Entry::Song(song) = entry
                        && let Some(place) =
                            self.music.kept.places.get(&song.id).filter(|place| place.song.seconds > 0.0)
                    {
                        card.progress = (place.seconds / place.song.seconds) as f32;
                    }
                }
                let cards = Rc::new(VecModel::from(cards));
                self.music.shelf_cards.push(cards.clone());
                Shelf {
                    name: row.name.as_str().into(),
                    kind: row.kind.as_str().into(),
                    card_w: high,
                    art_h: high,
                    captioned: true,
                    y: at as f32 * (high + BELOW),
                    scroll: row.scroll as i32,
                    cards: cards.into(),
                }
            })
            .collect();
        self.ui_tunes(|tunes| tunes.set_shelves(model(rows)));
        self.scroll_music();
        if !self.tv {
            self.see_again(1);
        }
    }

    pub fn scroll_music(&self) {
        let (_, high) = Shape::Square.size();
        let y = self.music.scroll as f32 * (high + BELOW);
        self.ui_tunes(|tunes| {
            tunes.set_scroll(y);
            let shelves = tunes.get_shelves();
            for (at, row) in self.music.shelves.iter().enumerate() {
                if let Some(mut shelf) = shelves.row_data(at)
                    && shelf.scroll != row.scroll as i32
                {
                    shelf.scroll = row.scroll as i32;
                    shelves.set_row_data(at, shelf);
                }
            }
        });
    }

    /// Asks for the lists of the open page that are missing or old, a few at a time.
    fn ask_for_lists(&mut self) {
        for (books, tab) in [(false, 4), (true, 2)] {
            if self.music.tab == tab && self.music.held[usize::from(books)].is_none() {
                self.music.held[usize::from(books)] = Some(Vec::new());
                let finder = self.finder();
                self.spawn(async move {
                    let entries = finder.shelf(books).await;
                    post(move |app| {
                        app.music.held[usize::from(books)] = Some(entries);
                        app.music_changed();
                    });
                });
            }
        }
        let lists = &self.music.lists;
        let old = |list: &List| lists.get(list).is_none_or(|(when, _)| when.elapsed() > FRESH);
        let wanted: Vec<List> = self.wanted_lists().into_iter().map(|(list, ..)| list).filter(old).collect();
        for list in &wanted {
            let entry = self.music.lists.entry(*list).or_insert((Instant::now(), None));
            entry.0 = Instant::now();
        }
        // The first two rows are what someone sees, so they don't wait for each other.
        for part in
            [wanted.iter().copied().step_by(2).collect::<Vec<_>>(), wanted.iter().copied().skip(1).step_by(2).collect()]
        {
            let client = self.client.clone();
            self.spawn(async move {
                for list in part {
                    let found = catalogue::list(&client, list).await;
                    post(move |app| app.entries_arrived(list, found));
                }
            });
        }
    }

    fn entries_arrived(&mut self, list: List, found: Result<Vec<Entry>>) {
        match found {
            Ok(entries) => {
                self.music.lists.insert(list, (Instant::now(), Some(entries)));
            }
            Err(_) => {
                // What is there already is better than nothing. Otherwise the next visit asks again.
                if self.music.lists.get(&list).is_some_and(|(_, entries)| entries.is_none()) {
                    let ago = Instant::now().checked_sub(FRESH).unwrap_or_else(Instant::now);
                    self.music.lists.insert(list, (ago, Some(Vec::new())));
                }
            }
        }
        if self.wanted_lists().iter().any(|(wanted, ..)| *wanted == list) {
            self.music_changed();
        }
    }

    /// Something that the open page may show is different now.
    pub fn music_changed(&mut self) {
        if self.screen != Screen::Music {
            return;
        }
        if self.music.pages.is_empty() {
            self.fill_music();
        } else {
            self.show_page_actions();
        }
        self.show_focus();
    }

    pub fn pick_music_tab(&mut self, tab: usize) {
        if tab >= TABS.len() || (tab == self.music.tab && self.music.pages.is_empty()) {
            return;
        }
        self.close_pages();
        self.music.sites_first = tab == SEARCH && self.music.tab == VIDEOS;
        self.music.tab = tab;
        self.music.shelves.clear();
        self.music.scroll = 0;
        self.in_view.clear();
        self.fill_music();
    }

    /// The row and the card at a place of the page.
    pub fn music_entry(&self, zone: usize, row: usize, col: usize) -> Option<Entry> {
        match zone {
            1 => self.music.shelves.get(row)?.entry(col).cloned(),
            3 => self.music.pages.last()?.songs.get(row).cloned().map(Entry::Song),
            4 => self.music.pages.last()?.albums.get(col).cloned(),
            _ => None,
        }
    }

    pub fn shelf_len(&self, row: usize) -> usize {
        self.music.shelves.get(row).map_or(0, Row::len)
    }

    pub fn shelf_count(&self) -> usize {
        self.music.shelves.len()
    }

    pub fn music_col(&self, row: usize) -> usize {
        self.music.shelves.get(row).map_or(0, |shelf| shelf.col)
    }

    pub fn music_moved(&mut self) {
        let left = self.theme().left() + if self.music.tab == SEARCH { KEYS } else { 0.0 };
        let shown = self.fit(left, Shape::Square.size().0 + 20.0);
        let (row, col) = (self.row, self.col);
        if let Some(shelf) = self.music.shelves.get_mut(row) {
            shelf.col = col;
            shelf.scroll = follow(shelf.scroll, col, shown);
        }
        self.music.scroll = row;
        self.scroll_music();
        let art = self.music_entry(1, row, col).and_then(|entry| entry.art().cloned());
        self.music_scene(art);
    }

    /// The light of a cover behind the page.
    fn music_scene(&mut self, art: Option<String>) {
        let title = art.map(|art| Title { poster: Some(art), ..Title::default() });
        self.scene_of(title.as_ref(), true);
    }

    pub fn now_playing_scene(&mut self) {
        let art = self.music.queue.now().and_then(|song| song.art.clone());
        self.music_scene(art);
    }

    // Search

    pub fn music_search_open(&self) -> bool {
        self.music.tab == SEARCH && !self.page_open()
    }

    pub fn search_music_for(&mut self, words: &str) {
        self.close_now_playing();
        if self.screen != Screen::Music {
            self.leave_a_step();
            self.open(Screen::Music);
        }
        self.pick_music_tab(SEARCH);
        self.search_music(words.to_owned());
        self.zone = 0;
        self.col = SEARCH;
        self.show_focus();
    }

    /// Searches once typing pauses.
    pub fn search_music(&mut self, query: String) {
        self.music.query.clone_from(&query);
        if let Some(search) = self.music.searching.take() {
            search.abort();
        }
        self.ui(|ui| {
            if ui.get_query() != query.as_str() {
                ui.set_query(query.as_str().into());
            }
        });
        let words = query.trim().to_owned();
        if !self.tv {
            // The field in the bar opens and closes this page.
            if words.is_empty() && self.music.tab == SEARCH {
                return self.pick_music_tab(0);
            }
            if !words.is_empty() && self.music.tab != SEARCH {
                self.pick_music_tab(SEARCH);
            }
        }
        self.close_pages();
        self.music.found = None;
        self.fill_music();
        if words.chars().count() < 2 {
            return;
        }
        // Someone who typed the address of a page, or comes from the sites, wants those.
        let first = self.music.sites_first || Site::of(&words).is_some();
        let finder = self.finder();
        let addons = self.music.kept.addons.iter().filter(|addon| addon.enabled).cloned().collect::<Vec<_>>();
        self.music.searching = Some(self.spawn(async move {
            // Apple answers about 20 questions a minute.
            tokio::time::sleep(Duration::from_millis(450)).await;
            let theirs = futures_util::future::join_all(addons.iter().map(async |addon| {
                let asked = addon.search(&finder.client, &words);
                let found = tokio::time::timeout(Duration::from_secs(8), asked).await.ok()?.ok()?;
                Some((addon.name.clone(), found))
            }));
            let (found, theirs) = tokio::join!(catalogue::search(&finder.client, &words), theirs);
            let failed = found.failed;
            let mut rows = found_rows(found);
            for (name, found) in theirs.into_iter().flatten() {
                rows.push(Row::new(
                    "Songs",
                    &format!("from {name}"),
                    found.songs.into_iter().map(Entry::Song).collect(),
                ));
                let albums = found.albums.into_iter().map(Entry::Album).collect();
                rows.push(Row::new("More", &format!("from {name}"), albums));
            }
            rows.retain(|row| !row.entries.is_empty());
            let unreached = failed && rows.is_empty();
            let mut links = sites::found(&words);
            let row = if Site::of(&words).is_some() {
                if let Some(name) = sites::name_of(&finder.client, &words).await {
                    links[0].title = name;
                }
                ("This", "page")
            } else {
                ("Look", "on the sites")
            };
            let row = Row::new(row.0, row.1, links.into_iter().map(Entry::Link).collect());
            let at = if first { 0 } else { rows.len() };
            rows.insert(at, row);
            post(move |app| {
                app.music.found = Some(rows);
                app.music_changed();
                if unreached {
                    app.toast("Nobody answers. Check your connection and try again");
                }
            });
        }));
    }

    // What is inside

    /// Plays a song together with the list it stands in.
    pub fn play_entry(&mut self, song: &Song) {
        let list = match (self.zone, self.music.pages.last()) {
            (3, Some(page)) => page.songs.clone(),
            _ => {
                let row = self.music.shelves.get(self.row).map(|row| row.entries.as_slice()).unwrap_or_default();
                let songs = row
                    .iter()
                    .filter_map(|entry| if let Entry::Song(song) = entry { Some(song.clone()) } else { None });
                songs.collect()
            }
        };
        let at = list.iter().position(|known| known.id == song.id);
        match at {
            Some(at) => self.play_songs(list, at),
            None => self.play_songs(vec![song.clone()], 0),
        }
        self.show_what_plays();
    }

    pub fn open_entry(&mut self, entry: Entry) {
        match entry {
            Entry::Song(song) => self.play_entry(&song),
            Entry::Album(album) => self.open_album(album),
            Entry::Link(link) => self.open_site(&link.url),
        }
    }

    pub fn open_album(&mut self, album: Album) {
        let from = (self.zone, self.row, self.col);
        self.music.pages.push(Page { album, songs: Vec::new(), albums: Vec::new(), scroll: 0, loaded: false, from });
        (self.zone, self.row, self.col) = (2, 0, 0);
        self.show_page();
        self.load_page();
        self.show_focus();
    }

    fn load_page(&mut self) {
        self.music.page_turn += 1;
        let turn = self.music.page_turn;
        let Some(album) = self.music.pages.last().map(|page| page.album.clone()) else { return };
        if album.group == Group::Playlist {
            let list = self.music.kept.playlists.iter().find(|list| list.id == album.id);
            let songs = list.map(|list| list.songs.clone()).unwrap_or_default();
            return self.songs_arrived(Ok(songs), Vec::new());
        }
        let here = self.music.offline.songs_of(&album.id);
        if album.id.starts_with(HERE) {
            return self.songs_arrived(Ok(here), Vec::new());
        }
        let finder = self.finder();
        self.spawn(async move {
            let (songs, albums) = tokio::join!(finder.songs(&album), catalogue::albums(&finder.client, &album));
            post(move |app| {
                if app.music.page_turn == turn {
                    // Without a connection there is still what was kept.
                    let songs = if here.is_empty() { songs } else { songs.or(Ok(here)) };
                    app.songs_arrived(songs, albums);
                }
            });
        });
    }

    fn songs_arrived(&mut self, songs: Result<Vec<Song>>, albums: Vec<Entry>) {
        let Some(page) = self.music.pages.last_mut() else { return };
        let note = match &songs {
            Ok(songs) if songs.is_empty() && page.album.group == Group::Playlist => {
                "Nothing here yet. Add songs from their menu.".to_owned()
            }
            Ok(songs) if songs.is_empty() => "There is nothing to play here.".to_owned(),
            Ok(_) => String::new(),
            Err(error) => error.to_string(),
        };
        (page.songs, page.albums, page.loaded) = (songs.unwrap_or_default(), albums, true);
        // Lists without covers of their own use the album's.
        for song in &mut page.songs {
            song.art = song.art.take().or_else(|| page.album.art.clone());
        }
        self.show_page();
        self.ui_tunes(|tunes| tunes.set_page_note(note.into()));
        self.show_focus();
    }

    /// Reads the open page again, such as after a song was taken out.
    pub fn reload_page(&mut self) {
        self.load_page();
        let count = self.music.pages.last().map_or(0, |page| page.songs.len());
        if self.zone == 3 && self.row >= count {
            (self.zone, self.row, self.col) = if count == 0 { (2, 0, 0) } else { (3, count - 1, 0) };
        }
        self.show_focus();
    }

    pub fn open_playlist(&self) -> Option<String> {
        let page = self.music.pages.last().filter(|_| self.zone == 3)?;
        (page.album.group == Group::Playlist).then(|| page.album.id.clone())
    }

    pub fn page_acts(&self) -> Vec<(Act, &'static str)> {
        let Some(page) = self.music.pages.last() else { return Vec::new() };
        let group = page.album.group;
        let mut acts = vec![(Act::Play, "Play")];
        if !matches!(group, Group::Podcast | Group::Book) {
            acts.push((Act::Shuffle, "Shuffle"));
        }
        match group {
            Group::Playlist => acts.push((Act::Delete, "Delete")),
            _ if page.album.id.starts_with(HERE) => {}
            _ => acts.push((Act::Keep, if self.music.kept.has_album(&page.album) { "Saved" } else { "Save" })),
        }
        match self.music.offline.stand_of(&page.songs) {
            Stand::Here => acts.push((Act::Undownload, "Remove download")),
            Stand::Coming(_) => acts.push((Act::Undownload, "Stop download")),
            // A podcast can have hundreds of episodes, so those are kept one by one.
            Stand::Away if !matches!(group, Group::Podcast | Group::Artist) => {
                if page.songs.iter().any(|song| self.may_keep_offline(song)) {
                    acts.push((Act::Download, "Download"));
                }
            }
            Stand::Away => {}
        }
        acts
    }

    pub fn show_page_actions(&self) {
        let acts: Vec<&str> = self.page_acts().into_iter().map(|(_, name)| name).collect();
        self.ui_tunes(|tunes| tunes.set_actions(texts(acts)));
    }

    fn show_page(&mut self) {
        self.forget_places(|place| matches!(place, Place::TuneRow(_) | Place::PageArt | Place::PageAlbum(_)));
        let Some(page) = self.music.pages.last() else {
            self.ui_tunes(|tunes| tunes.set_page(false));
            return;
        };
        let album = page.album.clone();
        let (kind, count) = (
            match album.group {
                Group::Album => "Album",
                Group::Artist => "Artist",
                Group::Podcast => "Podcast",
                Group::Book => "Audiobook",
                Group::Playlist => "Playlist",
            },
            page.songs.len(),
        );
        let what = match album.group {
            Group::Podcast => ["episode", "episodes"],
            Group::Book => ["chapter", "chapters"],
            _ => ["song", "songs"],
        };
        let whole: f64 = page.songs.iter().map(|song| song.seconds).sum();
        let mut facts = Vec::new();
        if count > 0 {
            facts.push(format!("{count} {}", what[usize::from(count != 1)]));
        }
        if whole > 0.0 && album.group != Group::Artist {
            facts.push(length(whole));
        }
        // On an album every cover is the same, so the numbers say more.
        let numbered = matches!(album.group, Group::Album | Group::Book);
        let songs: Vec<Song> = page.songs.iter().take(MOST_ROWS).cloned().collect();
        let rows = songs.iter().enumerate().map(|(at, song)| {
            let detail = match album.group {
                Group::Podcast | Group::Artist => song.album.clone(),
                Group::Album if song.artist == album.artist => String::new(),
                Group::Book => String::new(),
                _ => song.artist.clone(),
            };
            self.song_row(song, if numbered { at + 1 } else { 0 }, detail)
        });
        let rows: Vec<SongRow> = rows.collect();
        self.music.rows.set_vec(rows);
        let page = self.music.pages.last().expect("it is open");
        let albums: Vec<Card> = page.albums.iter().map(card).collect();
        let (loaded, scroll, row_model) = (page.loaded, page.scroll as i32, self.music.rows.clone());
        self.music.page_cards.set_vec(albums);
        let cards = self.music.page_cards.clone();
        self.ui_tunes(|tunes| {
            tunes.set_page(true);
            tunes.set_page_kind(kind.into());
            tunes.set_page_title(album.title.as_str().into());
            let by = if album.group == Group::Playlist { "" } else { album.artist.as_str() };
            tunes.set_page_by(by.into());
            tunes.set_page_facts(facts.join("  ·  ").into());
            tunes.set_page_round(album.group == Group::Artist);
            tunes.set_page_has_art(false);
            tunes.set_page_note(if loaded { "" } else { "Loading…" }.into());
            tunes.set_rows(row_model.into());
            tunes.set_row_scroll(scroll);
            tunes.set_page_albums(cards.into());
        });
        self.show_page_actions();
        let shape = if album.group == Group::Artist { Shape::Face } else { Shape::Cover };
        let art = album.art.clone().or_else(|| self.music.pages.last()?.songs.iter().find_map(|song| song.art.clone()));
        if let Some(art) = &art {
            self.picture((art.clone(), shape), Place::PageArt, true);
        }
        self.music_scene(art);
        if !self.tv {
            self.in_view.retain(|place| place.0 != 3 && place.0 != 4);
        }
    }

    fn song_row(&self, song: &Song, number: usize, detail: String) -> SongRow {
        let kept = &self.music.kept;
        let place = kept.places.get(&song.id).filter(|place| place.song.seconds > 0.0);
        SongRow {
            number: number as i32,
            title: song.title.as_str().into(),
            detail: detail.into(),
            length: if song.seconds > 0.0 { clock(song.seconds).into() } else { "".into() },
            playing: self.music.queue.now().is_some_and(|now| now.id == song.id),
            saved: kept.has(song),
            kept: self.kept_percent(song),
            share: place.map_or(0.0, |place| (place.seconds / place.song.seconds) as f32),
            ..SongRow::default()
        }
    }

    /// 100 when it is on this device, and 0 when it isn't and won't be.
    fn kept_percent(&self, song: &Song) -> i32 {
        match self.music.offline.stand(&song.id) {
            Stand::Away => 0,
            Stand::Coming(percent) => i32::from(percent.max(1)),
            Stand::Here => 100,
        }
    }

    /// The podcast, book or album on show that a song is from.
    pub fn open_album_of(&self, song: &Song) -> Option<Album> {
        let page = self.music.pages.last().filter(|page| page.songs.iter().any(|known| known.id == song.id))?;
        Some(page.album.clone())
    }

    /// Shows in the lists what is on this device now.
    pub fn offline_changed(&mut self) {
        let songs = self.music.pages.last().map(|page| page.songs.as_slice()).unwrap_or_default();
        for (list, rows) in [(songs, &self.music.rows), (&self.music.queue.songs, &self.music.queue_rows)] {
            for (at, song) in list.iter().enumerate().take(rows.row_count()) {
                let kept = self.kept_percent(song);
                if let Some(mut row) = rows.row_data(at).filter(|row| row.kept != kept) {
                    row.kept = kept;
                    rows.set_row_data(at, row);
                }
            }
        }
        if self.screen != Screen::Music {
            return;
        }
        let acts = self.page_acts().len();
        self.show_page_actions();
        if self.zone == 2 && self.col >= acts {
            self.col = acts.saturating_sub(1);
            self.show_focus();
        }
    }

    pub fn use_page_act(&mut self, col: usize) {
        let Some((act, _)) = self.page_acts().get(col).copied() else { return };
        let Some(page) = self.music.pages.last() else { return };
        let (album, songs) = (page.album.clone(), page.songs.clone());
        match act {
            Act::Play => self.play_all(songs, false),
            Act::Shuffle => self.play_all(songs, true),
            Act::Keep => self.toggle_kept(&Entry::Album(album)),
            Act::Download => self.keep_offline(&songs, Some(album)),
            Act::Undownload => {
                let here: Vec<String> = songs.into_iter().map(|song| song.id).collect();
                self.drop_offline(&here);
            }
            Act::Delete => {
                if !std::mem::replace(&mut self.confirm, true) {
                    return self.toast("Press again to delete this playlist");
                }
                self.confirm = false;
                self.music.kept.playlists.retain(|list| list.id != album.id);
                self.music.kept.save();
                self.close_page();
            }
        }
    }

    /// Plays a whole list: from its start, mixed, or where a book was left.
    pub fn play_all(&mut self, songs: Vec<Song>, mixed: bool) {
        if songs.is_empty() {
            return;
        }
        if self.music.queue.shuffle != mixed && songs[0].kind == Kind::Song {
            self.music.queue.shuffle = mixed;
        }
        let begun =
            songs.iter().enumerate().filter_map(|(at, song)| Some((self.music.kept.places.get(&song.id)?.updated, at)));
        let at = if mixed { rand::random_range(0..songs.len()) } else { begun.max().map_or(0, |(_, at)| at) };
        self.play_songs(songs, at);
        self.show_what_plays();
    }

    /// A TV shows what plays in the full view, because it has no bar for it.
    fn show_what_plays(&mut self) {
        if self.tv {
            self.open_now_playing();
        }
    }

    /// Plays something that isn't open.
    pub fn play_album(&mut self, album: Album, mixed: bool) {
        if let Some(list) = self.music.kept.playlists.iter().find(|list| list.id == album.id) {
            return self.play_all(list.songs.clone(), mixed);
        }
        let finder = self.finder();
        self.toast("Getting it ready…");
        self.spawn(async move {
            let songs = finder.songs(&album).await;
            post(move |app| match songs {
                Ok(mut songs) => {
                    for song in &mut songs {
                        song.art = song.art.take().or_else(|| album.art.clone());
                    }
                    if songs.is_empty() {
                        app.toast("There is nothing to play here");
                    }
                    app.play_all(songs, mixed);
                }
                Err(error) => app.toast(&error.to_string()),
            });
        });
    }

    fn close_pages(&mut self) {
        self.music.pages.clear();
        self.music.page_turn += 1;
        self.ui_tunes(|tunes| tunes.set_page(false));
    }

    /// Back from an album. False when none is open.
    pub fn close_page(&mut self) -> bool {
        let Some(page) = self.music.pages.pop() else { return false };
        self.music.page_turn += 1;
        (self.zone, self.row, self.col) = page.from;
        self.show_page();
        if self.music.pages.is_empty() {
            self.fill_music();
            if self.zone == 1 {
                self.music_moved();
            }
        } else if !self.music.pages.last().is_some_and(|page| page.loaded) {
            self.load_page();
        }
        true
    }

    pub fn page_open(&self) -> bool {
        !self.music.pages.is_empty()
    }

    /// How many songs and how many albums the open page shows.
    pub fn page_parts(&self) -> (usize, usize) {
        self.music.pages.last().map_or((0, 0), |page| (page.songs.len().min(MOST_ROWS), page.albums.len()))
    }

    pub fn page_moved(&mut self) {
        let shown = (((self.height() - 150.0) / 76.0) as usize).max(1);
        let (zone, row) = (self.zone, self.row);
        let Some(page) = self.music.pages.last_mut() else { return };
        page.scroll = match zone {
            3 => follow(page.scroll, row, shown),
            4 => page.songs.len().min(MOST_ROWS).saturating_sub(shown.saturating_sub(4)),
            _ => 0,
        };
        let (scroll, albums) = (page.scroll as i32, if zone == 4 { self.col } else { 0 });
        self.ui_tunes(|tunes| {
            tunes.set_row_scroll(scroll);
            tunes.set_album_scroll(albums.saturating_sub(2) as i32);
        });
    }

    /// Marks the song that plays in the lists on show.
    pub fn mark_playing(&self) {
        let now = self.music.queue.now().map(|song| &song.id);
        let songs = self.music.pages.last().map(|page| page.songs.as_slice()).unwrap_or_default();
        for (list, rows) in [(songs, &self.music.rows), (&self.music.queue.songs, &self.music.queue_rows)] {
            for (at, song) in list.iter().enumerate().take(rows.row_count()) {
                let playing = Some(&song.id) == now;
                if let Some(mut row) = rows.row_data(at).filter(|row| row.playing != playing) {
                    row.playing = playing;
                    rows.set_row_data(at, row);
                }
            }
        }
    }

    pub fn show_queue(&mut self) {
        self.forget_places(|place| matches!(place, Place::Queued(_)));
        let songs = self.music.queue.songs.iter().take(MOST_ROWS);
        let rows: Vec<SongRow> = songs.map(|song| self.song_row(song, 0, song.artist.clone())).collect();
        self.music.queue_rows.set_vec(rows);
        let (at, count) = (self.music.queue.at as i32, self.music.queue.songs.len() as i32);
        self.music.queue_scroll = self.music.queue.at.saturating_sub(1);
        let (scroll, rows) = (self.music.queue_scroll as i32, self.music.queue_rows.clone());
        self.ui_tunes(|tunes| {
            tunes.set_queue(rows.into());
            tunes.set_queue_at(at);
            tunes.set_queue_count(count);
            tunes.set_queue_scroll(scroll);
        });
        self.mark_playing();
        if self.tv {
            self.load_visible();
        } else {
            self.see_again(12);
        }
    }

    pub fn queue_moved(&mut self) {
        let shown = (((self.height() - 200.0) / 76.0) as usize).max(1);
        self.music.queue_scroll = follow(self.music.queue_scroll, self.row, shown);
        let scroll = self.music.queue_scroll as i32;
        self.ui_tunes(|tunes| tunes.set_queue_scroll(scroll));
    }

    /// The picture for a place of these screens, for a card that came into view.
    pub fn music_picture(&self, zone: usize, row: usize, col: usize) -> Option<((String, Shape), Place)> {
        let entry = self.music_entry(zone, row, col);
        let place = match zone {
            1 => Place::Tune(row, col),
            3 => Place::TuneRow(row),
            4 => Place::PageAlbum(col),
            12 => {
                let art = self.music.queue.songs.get(row)?.art.clone()?;
                return Some(((art, Shape::Square), Place::Queued(row)));
            }
            _ => return None,
        };
        let entry = entry?;
        Some(((entry.art()?.clone(), shape(&entry)), place))
    }

    /// The pictures in and around the TV's window.
    pub fn music_in_view(&self) -> Vec<((String, Shape), Place)> {
        let mut places = Vec::new();
        if self.screen == Screen::Song {
            let first = self.music.queue_scroll.saturating_sub(2);
            places.extend((first..first + 14).map(|row| (12, row, 0)));
        } else if let Some(page) = self.music.pages.last() {
            let first = page.scroll.saturating_sub(2);
            if !matches!(page.album.group, Group::Album | Group::Book) {
                places.extend((first..first + 14).map(|row| (3, row, 0)));
            }
            places.extend((0..page.albums.len().min(self.col + 12)).map(|col| (4, 0, col)));
        } else {
            let count = self.fit(self.theme().left(), Shape::Square.size().0 + 20.0) + 4;
            for (row, shelf) in self.music.shelves.iter().enumerate().skip(self.music.scroll.saturating_sub(1)).take(4)
            {
                let first = shelf.scroll.saturating_sub(2);
                places.extend((first..first + count).map(|col| (1, row, col)));
            }
        }
        places.into_iter().filter_map(|(zone, row, col)| self.music_picture(zone, row, col)).collect()
    }
}

fn found_rows(found: Found) -> Vec<Row> {
    let mut rows = vec![
        Row::new("Songs", "", found.songs),
        Row::new("Artists", "", found.artists),
        Row::new("Albums", "", found.albums),
        Row::new("Free songs", "from their artists", found.free),
        Row::new("Podcasts", "", found.podcasts),
        Row::new("Audiobooks", "", found.books),
        Row::new("Stations", "", found.stations),
    ];
    rows.retain(|row| !row.entries.is_empty());
    rows
}

/// "46 min", or "2 h 5 min".
fn length(seconds: f64) -> String {
    let minutes = (seconds / 60.0).round() as u64;
    if minutes < 60 { format!("{} min", minutes.max(1)) } else { format!("{} h {} min", minutes / 60, minutes % 60) }
}
