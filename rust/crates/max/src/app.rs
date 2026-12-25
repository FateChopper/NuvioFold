//! The app's state, which lives on the UI thread, and the screens' contents.

use std::cell::RefCell;
use std::collections::{HashMap, VecDeque};
use std::rc::Rc;
use std::sync::Arc;
use std::time::Duration;

use reqwest::Client;
use slint::{ComponentHandle, Image, ModelRc, SharedString, Timer, VecModel};
use tokio::runtime::Runtime;
use tokio::sync::mpsc;
use tokio::task::JoinHandle;

use crate::art::{self, Scene, Shape};
use crate::pictures::{self, Key, Pictures};
use crate::playback::{Playing, Sheet};
use crate::settings::{self, Setting};
use crate::setup::Setup;
use crate::sources::{self, CatalogRequest, Source};
use crate::store::{Progress, Store};
use crate::titles::{Details, Episode, Title};
use crate::torrents::Torrents;
use crate::{AddonRow, Card, Hero, MainWindow, Platform, Screen, Shelf, Ui};

thread_local! {
    static APP: RefCell<Option<App>> = const { RefCell::new(None) };
}

/// Runs on the app's state. Ignored while the app is closing, or if the state is already in use.
pub fn with<T: Default>(action: impl FnOnce(&mut App) -> T) -> T {
    APP.with(|app| match app.try_borrow_mut() {
        Ok(mut app) => app.as_mut().map(action).unwrap_or_default(),
        Err(_) => T::default(),
    })
}

/// Like [`with`], from any thread.
pub fn post(action: impl FnOnce(&mut App) + Send + 'static) {
    let _ = slint::invoke_from_event_loop(move || with(action));
}

pub struct App {
    pub window: slint::Weak<MainWindow>,
    pub runtime: Arc<Runtime>,
    pub client: Client,
    pub store: Store,
    #[cfg_attr(target_os = "android", allow(dead_code))]
    pub data_folder: std::path::PathBuf,
    pub sources: Vec<Source>,
    pub tv: bool,
    pub torrents: Arc<Torrents>,

    pub screen: Screen,
    /// Where Back goes from a title: the screen, and its zone, row and column.
    pub origin: (Screen, usize, usize, usize),
    pub dock_focused: bool,
    pub dock_index: usize,
    pub zone: usize,
    pub row: usize,
    pub col: usize,
    pub wheel: (f32, f32),

    pictures: Pictures,
    /// Which cards wait for or show a picture.
    places: HashMap<Key, Vec<Place>>,
    scenes: VecDeque<(String, Image, Image)>,
    scene_shown: String,
    scene_front: bool,
    hero_turn: u64,
    pub hero_title: Option<Title>,

    catalogs: Vec<(CatalogRequest, Option<Vec<Title>>)>,
    pub shelves: Vec<ShelfData>,
    pub shelf_scroll: usize,
    shelf_cards: Vec<Rc<VecModel<Card>>>,
    shelf_model: Rc<VecModel<Shelf>>,
    pub touched: bool,

    pub query: String,
    search_turn: u64,
    pub grid: Vec<Title>,
    grid_cards: Rc<VecModel<Card>>,
    pub grid_scroll: usize,
    pub library_tab: usize,

    known: HashMap<(String, String), Details>,
    pub title: Title,
    pub details: Option<Details>,
    pub season: usize,
    pub season_scroll: usize,
    pub episodes: Vec<Episode>,
    episode_cards: Rc<VecModel<Card>>,
    pub episode_scroll: usize,
    pub actions: Vec<Action>,

    pub sheet: Option<Sheet>,
    pub sheet_turn: u64,
    pub playing: Option<Playing>,
    pub player: Option<crate::player::Player>,
    #[cfg(not(target_os = "android"))]
    pub upscaler: crate::upscale::Upscaler,
    pub ticker: Timer,

    setup: Option<Setup>,
    links: mpsc::Sender<crate::setup::Incoming>,
    pub addon_scroll: usize,
    addon_rows: Rc<VecModel<AddonRow>>,
    pub settings: Vec<Setting>,
    pub setting_scroll: usize,
    pub confirm: bool,
    toast_turn: u64,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Place {
    Shelf(usize, usize),
    Grid(usize),
    Episode(usize),
    Addon(usize),
    Logo,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Action {
    Play,
    StartOver,
    Save,
}

pub struct ShelfData {
    name: String,
    kind: String,
    pub items: Vec<Item>,
    pub col: usize,
    pub scroll: usize,
}

/// A card on Home: a title, and the video to resume when it is in Continue Watching.
#[derive(Clone)]
pub struct Item {
    pub title: Title,
    pub resume: Option<Progress>,
}

impl ShelfData {
    pub fn wide(&self) -> bool {
        self.items.first().is_some_and(|item| item.resume.is_some())
    }

    fn height(&self) -> f32 {
        if self.wide() { 262.0 } else { 334.0 }
    }

    fn key(&self) -> (&str, &str) {
        (&self.name, &self.kind)
    }
}

pub fn model<T: Clone + 'static>(items: Vec<T>) -> ModelRc<T> {
    ModelRc::new(VecModel::from(items))
}

pub fn texts<S: AsRef<str>>(items: impl IntoIterator<Item = S>) -> ModelRc<SharedString> {
    model(items.into_iter().map(|item| item.as_ref().into()).collect())
}

pub fn start(window: &MainWindow, platform: Platform) {
    #[cfg(not(target_os = "android"))]
    let mut link = platform.link;
    let runtime = Runtime::new().expect("the system can start threads");
    let pictures_folder = platform.cache.join("pictures");
    let tidy = pictures_folder.clone();
    runtime.spawn_blocking(move || pictures::tidy(&tidy));
    let (links, mut incoming) = mpsc::channel::<crate::setup::Incoming>(4);
    runtime.spawn(async move {
        while let Some((link, reply)) = incoming.recv().await {
            post(move |app| app.install(link, Some(reply)));
        }
    });

    let shelf_model = Rc::new(VecModel::default());
    let grid_cards = Rc::new(VecModel::default());
    let episode_cards = Rc::new(VecModel::default());
    let addon_rows = Rc::new(VecModel::default());
    let ui = window.global::<Ui>();
    ui.set_tv(platform.tv);
    ui.set_shelves(shelf_model.clone().into());
    ui.set_grid(grid_cards.clone().into());
    ui.set_episodes(episode_cards.clone().into());
    ui.set_addons(addon_rows.clone().into());
    ui.set_version(format!("Version {} (test)", env!("CARGO_PKG_VERSION")).into());
    ui.set_grid_tabs(texts(["Saved", "Watched"]));

    let app = App {
        window: window.as_weak(),
        client: {
            let _inside = runtime.enter();
            sources::client()
        },
        runtime: Arc::new(runtime),
        store: Store::open(&platform.data),
        data_folder: platform.data.clone(),
        sources: Vec::new(),
        tv: platform.tv,
        torrents: Arc::new(Torrents::new(platform.cache.join("torrents"))),
        screen: Screen::Splash,
        origin: (Screen::Home, 0, 0, 0),
        dock_focused: false,
        dock_index: 0,
        zone: 0,
        row: 0,
        col: 0,
        wheel: (0.0, 0.0),
        pictures: Pictures::new(pictures_folder, if platform.tv { 160 } else { 500 }),
        places: HashMap::new(),
        scenes: VecDeque::new(),
        scene_shown: String::new(),
        scene_front: false,
        hero_turn: 0,
        hero_title: None,
        catalogs: Vec::new(),
        shelves: Vec::new(),
        shelf_scroll: 0,
        shelf_cards: Vec::new(),
        shelf_model,
        touched: false,
        query: String::new(),
        search_turn: 0,
        grid: Vec::new(),
        grid_cards,
        grid_scroll: 0,
        library_tab: 0,
        known: HashMap::new(),
        title: Title::default(),
        details: None,
        season: 0,
        season_scroll: 0,
        episodes: Vec::new(),
        episode_cards,
        episode_scroll: 0,
        actions: Vec::new(),
        sheet: None,
        sheet_turn: 0,
        playing: None,
        player: None,
        #[cfg(not(target_os = "android"))]
        upscaler: crate::upscale::Upscaler::default(),
        ticker: Timer::default(),
        setup: None,
        links,
        addon_scroll: 0,
        addon_rows,
        settings: settings::list(platform.tv),
        setting_scroll: 0,
        confirm: false,
        toast_turn: 0,
    };
    let (reduce_motion, fullscreen) = (app.store.data.settings.reduce_motion, app.store.data.settings.fullscreen);
    ui.set_reduce_motion(reduce_motion);
    if fullscreen && !platform.tv {
        window.set_full(true);
    }
    APP.with(|slot| *slot.borrow_mut() = Some(app));
    crate::input::connect(window);
    crate::playback::connect(window);
    with(|app| {
        app.scene_of(None, false);
        app.reload_sources();
    });
    #[cfg(not(target_os = "android"))]
    if let Some(link) = link.take() {
        return Timer::single_shot(Duration::from_millis(100), move || with(|app| app.play_link(link)));
    }
    // The animation ends the start screen. This is for a window that isn't drawn, such as a hidden one.
    let longest = if reduce_motion { 0.4 } else { crate::boot::LONGEST + 1.0 };
    Timer::single_shot(Duration::from_secs_f32(longest), || with(App::leave_splash));
}

/// Keeps the position of the video that was playing, and removes a torrent's files.
pub fn finish() {
    let app = APP.with(|app| app.borrow_mut().take());
    if let Some(mut app) = app {
        app.keep_position();
        app.player = None;
        let torrents = app.torrents.clone();
        app.runtime.block_on(async move {
            let _ = tokio::time::timeout(Duration::from_secs(3), torrents.stop()).await;
        });
    }
}

impl App {
    pub fn leave_splash(&mut self) {
        if self.screen == Screen::Splash {
            self.open(if self.store.data.addons.is_empty() { Screen::Addons } else { Screen::Home });
        }
    }

    pub fn ui<T>(&self, change: impl FnOnce(Ui) -> T) -> Option<T> {
        self.window.upgrade().map(|window| change(window.global::<Ui>()))
    }

    pub fn spawn(&self, task: impl Future<Output = ()> + Send + 'static) -> JoinHandle<()> {
        self.runtime.spawn(task)
    }

    pub fn toast(&mut self, text: &str) {
        self.toast_turn += 1;
        let turn = self.toast_turn;
        self.ui(|ui| ui.set_toast(text.into()));
        self.spawn(async move {
            tokio::time::sleep(Duration::from_millis(3200)).await;
            post(move |app| {
                if app.toast_turn == turn {
                    app.ui(|ui| ui.set_toast("".into()));
                }
            });
        });
    }

    // Screens and focus

    pub fn open(&mut self, screen: Screen) {
        self.screen = screen;
        self.dock_focused = false;
        (self.zone, self.row, self.col) = (0, 0, 0);
        self.confirm = false;
        if screen != Screen::Addons {
            self.setup = None;
        }
        let dock = match screen {
            Screen::Home => Some(0),
            Screen::Search => Some(1),
            Screen::Library => Some(2),
            Screen::Addons => Some(3),
            Screen::Settings => Some(4),
            _ => None,
        };
        if let Some(index) = dock {
            self.dock_index = index;
            self.ui(|ui| ui.set_dock_screen(index as i32));
        }
        match screen {
            Screen::Home => self.show_home(),
            Screen::Search => self.show_search(),
            Screen::Library => self.show_library(),
            Screen::Addons => self.show_addons(),
            Screen::Settings => self.show_settings(),
            _ => {}
        }
        self.ui(|ui| ui.set_screen(screen));
        self.show_focus();
    }

    /// Tells the screens where the focus is, and loads the pictures around it.
    pub fn show_focus(&mut self) {
        let typing = !self.tv
            && !self.dock_focused
            && ((self.screen == Screen::Search && self.zone == 0)
                || (self.screen == Screen::Addons && self.zone == 1 && self.col == 0));
        self.ui(|ui| {
            ui.set_dock_focused(self.dock_focused);
            ui.set_dock_index(self.dock_index as i32);
            ui.set_zone(self.zone as i32);
            ui.set_row(self.row as i32);
            ui.set_col(self.col as i32);
            ui.set_typing(typing);
        });
        self.load_visible();
    }

    /// How many cards with this width fit beside each other, in design units.
    pub fn fit(&self, left: f32, step: f32) -> usize {
        let width = self.ui(|ui| ui.get_win_w() / ui.get_u().max(0.1)).unwrap_or(1440.0);
        (((width - left - 24.0) / step) as usize).max(1)
    }

    pub fn height(&self) -> f32 {
        self.ui(|ui| ui.get_win_h() / ui.get_u().max(0.1)).unwrap_or(810.0)
    }

    // Add-ons

    pub fn reload_sources(&mut self) {
        self.sources = sources::enabled(&self.store.data.addons);
        self.known.clear();
        self.catalogs = sources::home_catalogs(&self.sources).into_iter().map(|request| (request, None)).collect();
        for (index, (request, _)) in self.catalogs.iter().enumerate() {
            let (client, request) = (self.client.clone(), request.clone());
            self.spawn(async move {
                let titles = sources::catalog(&client, &request, None).await.unwrap_or_default();
                post(move |app| {
                    // Ignore an answer for an earlier set of add-ons.
                    if let Some(slot) = app.catalogs.get_mut(index).filter(|slot| slot.0 == request) {
                        slot.1 = Some(titles);
                        if app.screen == Screen::Home {
                            app.show_home();
                            app.show_focus();
                        }
                    }
                });
            });
        }
    }

    pub fn install(&mut self, typed: String, reply: Option<tokio::sync::oneshot::Sender<String>>) {
        self.ui(|ui| ui.set_addon_note("Checking the link…".into()));
        let client = self.client.clone();
        self.spawn(async move {
            let result = sources::install(&client, &typed).await;
            post(move |app| {
                let text = match result {
                    Ok(addon) => {
                        let name = sources::enabled(std::slice::from_ref(&addon))
                            .pop()
                            .map_or_else(String::new, |source| source.manifest.name);
                        let addons = &mut app.store.data.addons;
                        let known = addons.iter().position(|known| known.url == addon.url);
                        let text = if known.is_some() { format!("Updated {name}") } else { format!("Added {name}") };
                        match known {
                            Some(index) => addons[index] = addon,
                            None => addons.push(addon),
                        }
                        app.store.save();
                        app.reload_sources();
                        app.ui(|ui| ui.set_addon_url("".into()));
                        if app.screen == Screen::Addons {
                            app.show_addon_rows();
                        }
                        text
                    }
                    Err(error) => format!("Not added. {error}"),
                };
                app.ui(|ui| ui.set_addon_note(text.as_str().into()));
                if let Some(reply) = reply {
                    let _ = reply.send(text);
                }
            });
        });
    }

    fn show_addons(&mut self) {
        self.hero_title = None;
        self.scene_of(None, false);
        self.show_addon_rows();
        // With nothing to manage yet, start at the link field.
        self.zone = usize::from(self.store.data.addons.is_empty());
        self.ui(|ui| {
            ui.set_keys(texts(crate::input::LINK_KEYS));
            ui.set_addon_note("".into());
            ui.set_setup_address("Starting…".into());
            ui.set_setup_code("".into());
        });
        let links = self.links.clone();
        self.spawn(async move {
            let setup = Setup::start(links).await;
            post(move |app| match setup {
                Ok(setup) if app.screen == Screen::Addons => {
                    app.ui(|ui| {
                        ui.set_setup_address(setup.address.trim_start_matches("http://").into());
                        ui.set_setup_code(format!("Code {} {}", &setup.code[..3], &setup.code[3..]).into());
                        ui.set_setup_qr(qr(&setup.link()));
                    });
                    app.setup = Some(setup);
                }
                Ok(_) => {}
                Err(error) => {
                    app.ui(|ui| {
                        ui.set_setup_address(error.to_string().into());
                        ui.set_setup_qr(Image::default());
                    });
                }
            });
        });
    }

    pub fn show_addon_rows(&mut self) {
        self.places.retain(|_, places| {
            places.retain(|place| !matches!(place, Place::Addon(_)));
            !places.is_empty()
        });
        let mut rows = Vec::new();
        let mut logos = Vec::new();
        for (index, addon) in self.store.data.addons.iter().enumerate() {
            let mut always = addon.clone();
            always.enabled = true;
            let Some(source) = sources::enabled(&[always]).pop() else { continue };
            let manifest = source.manifest;
            let gives: Vec<&str> =
                [("catalog", "catalogs"), ("meta", "details"), ("stream", "streams"), ("subtitles", "subtitles")]
                    .into_iter()
                    .filter(|(name, _)| manifest.resources.iter().any(|resource| resource.name == *name))
                    .map(|(_, text)| text)
                    .collect();
            let detail =
                if gives.is_empty() { manifest.description.clone() } else { format!("Brings {}", gives.join(", ")) };
            if let Some(logo) = manifest.logo_url.filter(|url| url.starts_with("http")) {
                logos.push((index, logo));
            }
            rows.push(AddonRow {
                name: manifest.name.into(),
                detail: detail.into(),
                enabled: addon.enabled,
                ..AddonRow::default()
            });
        }
        self.row = self.row.min(rows.len().saturating_sub(1));
        self.addon_rows.set_vec(rows);
        for (index, logo) in logos {
            self.picture((logo, Shape::Logo), Place::Addon(index), true);
        }
    }

    // Home

    pub fn show_home(&mut self) {
        let focused = self.shelves.get(self.row).map(|shelf| (shelf.name.clone(), shelf.kind.clone()));
        let old: HashMap<_, _> = self
            .shelves
            .iter()
            .map(|shelf| ((shelf.name.clone(), shelf.kind.clone()), (shelf.col, shelf.scroll)))
            .collect();
        let resume: Vec<Item> = self
            .store
            .data
            .continue_watching()
            .into_iter()
            .take(20)
            .map(|progress| Item { title: progress.title.clone(), resume: Some(progress.clone()) })
            .collect();
        let shelf = |name: &str, kind: &str, items: Vec<Item>| ShelfData {
            name: name.into(),
            kind: kind.into(),
            items,
            col: 0,
            scroll: 0,
        };
        let mut shelves = vec![shelf("Continue", "watching", resume)];
        for (request, titles) in &self.catalogs {
            let items = titles.iter().flatten().map(|title| Item { title: title.clone(), resume: None }).collect();
            shelves.push(shelf(&request.name, kind_name(&request.kind), items));
        }
        shelves.retain(|shelf| !shelf.items.is_empty());
        for shelf in &mut shelves {
            if let Some((col, scroll)) = old.get(&(shelf.name.clone(), shelf.kind.clone())) {
                shelf.col = (*col).min(shelf.items.len() - 1);
                shelf.scroll = (*scroll).min(shelf.col);
            }
        }
        self.shelves = shelves;
        // Shelves arrive in any order. Stay on the same one, unless nobody has moved yet.
        let same = focused
            .filter(|_| self.touched)
            .and_then(|(name, kind)| self.shelves.iter().position(|shelf| shelf.key() == (&name, &kind)));
        self.row = same.unwrap_or(0);
        self.shelf_scroll = self.row;
        self.col = self.shelves.get(self.row).map_or(0, |shelf| shelf.col);

        self.places.retain(|_, places| {
            places.retain(|place| !matches!(place, Place::Shelf(..)));
            !places.is_empty()
        });
        self.shelf_cards.clear();
        let mut rows = Vec::new();
        let mut y = 0.0;
        for shelf in &self.shelves {
            let cards = Rc::new(VecModel::from(shelf.items.iter().map(card).collect::<Vec<_>>()));
            self.shelf_cards.push(cards.clone());
            rows.push(Shelf {
                name: shelf.name.as_str().into(),
                kind: shelf.kind.as_str().into(),
                wide: shelf.wide(),
                y,
                scroll: shelf.scroll as i32,
                cards: cards.into(),
            });
            y += shelf.height();
        }
        self.shelf_model.set_vec(rows);
        let loading = self.catalogs.iter().any(|(_, titles)| titles.is_none());
        let notice = if !self.shelves.is_empty() {
            ""
        } else if self.store.data.addons.is_empty() {
            "Your catalogs will show here. Open Add-ons to add your first one."
        } else if loading {
            "Loading your catalogs…"
        } else {
            "Your add-ons didn't send any catalogs. Check your connection, or add one that has catalogs."
        };
        self.ui(|ui| ui.set_notice(notice.into()));
        self.scroll_home();
        if self.screen == Screen::Home || self.screen == Screen::Splash {
            self.hero_from_focus();
        }
    }

    /// Moves the shelves so the focused card is in view.
    pub fn scroll_home(&mut self) {
        let y: f32 = self.shelves.iter().take(self.shelf_scroll).map(ShelfData::height).sum();
        self.ui(|ui| ui.set_shelf_scroll(y));
        let model = self.shelf_model.clone();
        for (index, shelf) in self.shelves.iter().enumerate() {
            use slint::Model;
            if let Some(mut row) = model.row_data(index)
                && row.scroll != shelf.scroll as i32
            {
                row.scroll = shelf.scroll as i32;
                model.set_row_data(index, row);
            }
        }
    }

    pub fn hero_from_focus(&mut self) {
        match self.shelves.get(self.row).and_then(|shelf| shelf.items.get(self.col)).map(|item| item.title.clone()) {
            Some(title) => self.hero(title, self.hero_title.is_none()),
            None => {
                self.hero_title = None;
                self.ui(|ui| ui.set_hero(Hero::default()));
                self.scene_of(None, false);
            }
        }
    }

    /// Shows a title at the top once the focus rests on it, so moving quickly stays smooth.
    pub fn hero(&mut self, title: Title, now: bool) {
        if self.hero_title.as_ref() == Some(&title) {
            return;
        }
        self.hero_turn += 1;
        self.hero_title = Some(title.clone());
        if now {
            self.set_hero(&title);
            return;
        }
        let turn = self.hero_turn;
        self.spawn(async move {
            tokio::time::sleep(Duration::from_millis(170)).await;
            post(move |app| {
                if app.hero_turn == turn {
                    app.set_hero(&title);
                }
            });
        });
    }

    fn set_hero(&mut self, title: &Title) {
        self.places.retain(|_, places| {
            places.retain(|place| *place != Place::Logo);
            !places.is_empty()
        });
        let hero = Hero {
            title: title.name.as_str().into(),
            meta: texts(title.facts()),
            rating: title.rating.as_str().into(),
            overview: title.overview.as_str().into(),
            ..Hero::default()
        };
        self.ui(|ui| ui.set_hero(hero));
        if let Some(logo) = &title.logo {
            self.picture((logo.clone(), Shape::Logo), Place::Logo, true);
        }
        self.scene_of(Some(title), false);
        // Lists often leave out the wide art and the story. The title's own page has them.
        if title.backdrop.is_none() || title.overview.is_empty() {
            self.look_up(title.clone());
        }
    }

    /// Loads a title's details once, then updates whatever shows it.
    pub fn look_up(&mut self, title: Title) {
        let key = (title.kind.clone(), title.id.clone());
        if self.known.contains_key(&key) {
            self.learned(&title);
            return;
        }
        let (client, sources) = (self.client.clone(), self.sources.clone());
        self.spawn(async move {
            let details = sources::details(&client, &sources, &title).await;
            post(move |app| {
                let details = details.unwrap_or_else(|| Details { title: title.clone(), ..Details::default() });
                if app.known.len() > 60 {
                    app.known.clear();
                }
                app.known.insert(key, details);
                app.learned(&title);
            });
        });
    }

    fn learned(&mut self, title: &Title) {
        let Some(details) = self.known.get(&(title.kind.clone(), title.id.clone())).cloned() else { return };
        if self.screen == Screen::Details {
            if self.title.id == title.id {
                self.show_details(details);
            }
        } else if self.hero_title.as_ref().is_some_and(|shown| shown.id == title.id) && details.title != *title {
            // Keep what the list said, so the same title isn't looked up again.
            let mut full = details.title;
            full.overview = if full.overview.is_empty() { " ".into() } else { full.overview };
            full.backdrop = full.backdrop.or_else(|| full.poster.clone());
            if full.backdrop.is_some() {
                self.set_hero(&full);
            }
        }
    }

    /// Puts the picture made from a title's art behind everything. `quiet` keeps only its colours.
    pub fn scene_of(&mut self, title: Option<&Title>, quiet: bool) {
        let url = title.and_then(|title| title.backdrop.clone().or_else(|| title.poster.clone()));
        let key = format!("{}{}", if quiet { "quiet " } else { "" }, url.as_deref().unwrap_or_default());
        if self.scene_shown == key && !self.scenes.is_empty() {
            return;
        }
        self.scene_shown = key.clone();
        if let Some((_, picture, glass)) = self.scenes.iter().find(|scene| scene.0 == key).cloned() {
            self.show_scene(picture, glass);
            return;
        }
        let width = if self.tv { 1280 } else { 1920 };
        let (client, folder) = (self.client.clone(), self.pictures.folder.clone());
        self.spawn(async move {
            let bytes = match &url {
                Some(url) => pictures::download(&client, &folder, url).await.ok(),
                None => None,
            };
            let made = tokio::task::spawn_blocking(move || match bytes {
                Some(bytes) => art::scene(&bytes, width, quiet).unwrap_or_else(|_| art::brand_scene(width)),
                None => art::brand_scene(width),
            });
            let Ok(Scene { picture, glass }) = made.await else { return };
            post(move |app| {
                let (picture, glass) = (Image::from_rgb8(picture), Image::from_rgb8(glass));
                app.scenes.push_back((key.clone(), picture.clone(), glass.clone()));
                while app.scenes.len() > 6 {
                    app.scenes.pop_front();
                }
                if app.scene_shown == key {
                    app.show_scene(picture, glass);
                }
            });
        });
    }

    fn show_scene(&mut self, picture: Image, glass: Image) {
        self.scene_front = !self.scene_front;
        let front = self.scene_front;
        self.ui(|ui| {
            if front {
                ui.set_scene_b(picture);
            } else {
                ui.set_scene_a(picture);
            }
            ui.set_scene_front(front);
            ui.set_glass(glass);
        });
    }

    // Pictures

    /// Shows a picture in a card, loading it first if `load` is set and it isn't there yet.
    fn picture(&mut self, key: Key, place: Place, load: bool) {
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
                Shape::Logo => 440.0,
            } * unit.clamp(0.8, 2.6);
            let (client, gate, folder) =
                (self.client.clone(), self.pictures.gate.clone(), self.pictures.folder.clone());
            let wanted = key.clone();
            self.spawn(async move {
                let picture = pictures::load(&client, &gate, &folder, &wanted, width as u32).await.ok();
                post(move |app| app.picture_arrived(wanted, picture));
            });
        }
        let places = self.places.entry(key).or_default();
        if !places.contains(&place) {
            places.push(place);
        }
    }

    fn picture_arrived(&mut self, key: Key, picture: Option<art::Picture>) {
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
        match place {
            Place::Shelf(row, col) => {
                if let Some(cards) = self.shelf_cards.get(row) {
                    set_card(cards, col);
                }
            }
            Place::Grid(index) => set_card(&self.grid_cards, index),
            Place::Episode(index) => set_card(&self.episode_cards, index),
            Place::Addon(index) => {
                if let Some(mut row) = self.addon_rows.row_data(index) {
                    row.has_logo = image.is_some();
                    row.logo = image.unwrap_or_default();
                    self.addon_rows.set_row_data(index, row);
                }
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
        let mut wanted: Vec<(Key, Place)> = Vec::new();
        match self.screen {
            Screen::Home | Screen::Splash => {
                for (row, shelf) in self.shelves.iter().enumerate().skip(self.shelf_scroll.saturating_sub(1)).take(4) {
                    let wide = shelf.wide();
                    let count = self.fit(128.0, if wide { 288.0 } else { 168.0 }) + 3;
                    for (col, item) in
                        shelf.items.iter().enumerate().skip(shelf.scroll.saturating_sub(2)).take(count + 2)
                    {
                        let key = if wide {
                            let still = item.resume.as_ref().and_then(|resume| resume.still.clone());
                            let art =
                                still.or_else(|| item.title.backdrop.clone()).or_else(|| item.title.poster.clone());
                            art.map(|url| (url, Shape::Wide))
                        } else {
                            item.title.poster.clone().map(|url| (url, Shape::Poster))
                        };
                        wanted.extend(key.map(|key| (key, Place::Shelf(row, col))));
                    }
                }
            }
            Screen::Search | Screen::Library => {
                let columns = self.columns();
                let shown =
                    self.grid.iter().enumerate().skip(self.grid_scroll.saturating_sub(1) * columns).take(columns * 5);
                wanted.extend(
                    shown.filter_map(|(index, title)| {
                        Some(((title.poster.clone()?, Shape::Poster), Place::Grid(index)))
                    }),
                );
            }
            Screen::Details => {
                let shown = self
                    .episodes
                    .iter()
                    .enumerate()
                    .skip(self.episode_scroll.saturating_sub(2))
                    .take(self.fit(72.0, 288.0) + 5);
                let backdrop = self.title.backdrop.clone();
                wanted.extend(shown.filter_map(|(index, episode)| {
                    let art = episode.still.clone().or_else(|| backdrop.clone())?;
                    Some(((art, Shape::Wide), Place::Episode(index)))
                }));
            }
            _ => {}
        }
        for (key, place) in wanted {
            if !self.places.get(&key).is_some_and(|places| places.contains(&place)) {
                self.picture(key, place, true);
            }
        }
    }

    // Search and Library

    pub fn columns(&self) -> usize {
        let (left, right) = if self.tv && self.screen == Screen::Search { (510.0, 72.0) } else { (128.0, 72.0) };
        let width = self.ui(|ui| ui.get_win_w() / ui.get_u().max(0.1)).unwrap_or(1440.0);
        (((width - left - right + 22.0) / 176.0) as usize).max(2)
    }

    pub fn fill_grid(&mut self, titles: Vec<Title>, note: &str) {
        self.places.retain(|_, places| {
            places.retain(|place| !matches!(place, Place::Grid(_)));
            !places.is_empty()
        });
        self.grid = titles;
        self.grid_scroll = 0;
        self.grid_cards.set_vec(
            self.grid.iter().map(|title| card(&Item { title: title.clone(), resume: None })).collect::<Vec<_>>(),
        );
        let columns = self.columns() as i32;
        self.ui(|ui| {
            ui.set_grid_columns(columns);
            ui.set_grid_scroll(0);
            ui.set_grid_note(note.into());
        });
    }

    fn show_search(&mut self) {
        self.hero_title = None;
        self.scene_of(None, false);
        self.ui(|ui| {
            ui.set_query_hint("Search films and series".into());
            ui.set_keys(texts(crate::input::SEARCH_KEYS));
        });
        // Coming back to a search keeps its results.
        self.search(self.query.clone());
    }

    /// Searches once typing pauses.
    pub fn search(&mut self, query: String) {
        self.query = query.clone();
        self.search_turn += 1;
        let turn = self.search_turn;
        let shown: SharedString = query.as_str().into();
        self.ui(|ui| {
            if ui.get_query() != shown {
                ui.set_query(shown);
            }
        });
        let query = query.trim().to_owned();
        let requests = sources::search_catalogs(&self.sources);
        if query.chars().count() < 2 {
            self.fill_grid(Vec::new(), "");
            return;
        }
        if requests.is_empty() {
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
                        let note = if found.is_empty() {
                            format!("Nothing found for \u{201c}{query}\u{201d}")
                        } else {
                            String::new()
                        };
                        let (zone, row, col) = (app.zone, app.row, app.col);
                        app.fill_grid(found, &note);
                        (app.zone, app.row, app.col) = (zone, row, col);
                        app.show_focus();
                    }
                });
            }
        });
    }

    pub fn show_library(&mut self) {
        let titles: Vec<Title> = if self.library_tab == 0 {
            self.store.data.saved.clone()
        } else {
            let mut titles: Vec<Title> = Vec::new();
            for progress in &self.store.data.progress {
                if !titles.iter().any(|title| title.id == progress.title.id) {
                    titles.push(progress.title.clone());
                }
            }
            titles
        };
        let note = match (titles.is_empty(), self.library_tab) {
            (false, _) => "",
            (true, 0) => "Nothing saved yet. Open a title and choose Save to keep it here.",
            (true, _) => "Titles you watch will show here.",
        };
        self.hero_title = None;
        self.scene_of(titles.first().cloned().as_ref(), true);
        self.fill_grid(titles, note);
        let tab = self.library_tab as i32;
        self.ui(|ui| ui.set_grid_tab(tab));
    }

    fn show_settings(&mut self) {
        self.hero_title = None;
        self.scene_of(None, false);
        self.setting_scroll = 0;
        self.show_setting_rows();
    }

    pub fn show_setting_rows(&mut self) {
        let rows = self.settings.iter().map(|setting| {
            let mut row = settings::row(*setting, &self.store.data);
            if *setting == Setting::ClearHistory && self.confirm {
                row.value = "Press again to clear".into();
            }
            row
        });
        let (rows, scroll) = (model(rows.collect()), self.setting_scroll as i32);
        self.ui(|ui| {
            ui.set_settings(rows);
            ui.set_setting_scroll(scroll);
        });
    }

    // Title page

    pub fn open_title(&mut self, title: Title) {
        if self.screen != Screen::Details {
            self.origin = (self.screen, self.zone, self.row, self.col);
        }
        self.title = title.clone();
        self.details = None;
        self.sheet = None;
        self.season = 0;
        self.season_scroll = 0;
        self.episodes.clear();
        self.episode_scroll = 0;
        self.episode_cards.set_vec(Vec::new());
        self.hero_turn += 1;
        self.hero_title = Some(title.clone());
        self.set_hero(&title);
        let note = if title.is_series() { "Loading episodes…" } else { "" };
        self.ui(|ui| {
            ui.set_seasons(ModelRc::default());
            ui.set_cast("".into());
            ui.set_sheet_open(false);
            ui.set_episode_note(note.into());
        });
        self.screen = Screen::Details;
        self.dock_focused = false;
        (self.zone, self.row, self.col) = (0, 0, 0);
        self.show_actions();
        self.ui(|ui| ui.set_screen(Screen::Details));
        self.show_focus();
        self.look_up(title);
    }

    pub fn show_details(&mut self, details: Details) {
        self.title = details.title.clone();
        self.hero_title = Some(details.title.clone());
        let hero = details.title.clone();
        if self.details.is_none() {
            self.set_hero(&Title {
                overview: if hero.overview.is_empty() { " ".into() } else { hero.overview.clone() },
                backdrop: hero.backdrop.clone().or(hero.poster.clone()),
                ..hero
            });
        }
        let seasons = details.seasons();
        let current = self.resume_episode(&details).map(|episode| episode.season);
        self.season = current.and_then(|season| seasons.iter().position(|known| *known == season)).unwrap_or(0);
        self.season_scroll = self.season.saturating_sub(2);
        let names =
            seasons.iter().map(|season| if *season == 0 { "Specials".to_owned() } else { format!("Season {season}") });
        let cast = details.cast.iter().take(6).cloned().collect::<Vec<_>>().join(", ");
        let note = if details.title.is_series() && details.episodes.is_empty() {
            "No add-on has this title's episodes."
        } else {
            ""
        };
        let (season_scroll, names) = (self.season_scroll as i32, texts(names));
        self.ui(|ui| {
            ui.set_seasons(names);
            ui.set_season_scroll(season_scroll);
            ui.set_cast(if cast.is_empty() { "".into() } else { format!("With {cast}").into() });
            ui.set_episode_note(note.into());
        });
        self.details = Some(details);
        self.show_season(true);
        self.show_actions();
        self.show_focus();
    }

    /// The episode to continue with: the one being watched, the one after the last watched, or the first.
    pub fn resume_episode<'a>(&self, details: &'a Details) -> Option<&'a Episode> {
        let last = self.store.data.progress.iter().filter(|progress| progress.title.id == details.title.id).find_map(
            |progress| Some((progress.watched, details.episodes.iter().find(|episode| episode.id == progress.video)?)),
        );
        match last {
            Some((true, episode)) => details.after(&episode.id).or(details.episodes.first()),
            Some((false, episode)) => Some(episode),
            None => details.episodes.first(),
        }
    }

    pub fn show_season(&mut self, to_resume: bool) {
        self.places.retain(|_, places| {
            places.retain(|place| !matches!(place, Place::Episode(_)));
            !places.is_empty()
        });
        let Some(details) = &self.details else { return };
        let season = details.seasons().get(self.season).copied();
        self.episodes = details.episodes.iter().filter(|episode| Some(episode.season) == season).cloned().collect();
        let at = self
            .resume_episode(details)
            .and_then(|resume| self.episodes.iter().position(|episode| episode.id == resume.id));
        self.episode_scroll = if to_resume { at.unwrap_or(0) } else { 0 };
        let last = self.episodes.len().saturating_sub(self.fit(72.0, 288.0));
        self.episode_scroll = self.episode_scroll.min(last);
        let cards = self.episodes.iter().map(|episode| {
            let progress = self.store.data.progress_of(&episode.id);
            Card {
                id: episode.id.as_str().into(),
                title: format!("{}. {}", episode.number, episode.name).into(),
                caption: episode.overview.as_str().into(),
                badge: if progress.is_some_and(|progress| progress.watched) { "Watched".into() } else { "".into() },
                progress: progress.filter(|progress| !progress.watched).map_or(0.0, Progress::share),
                ..Card::default()
            }
        });
        self.episode_cards.set_vec(cards.collect::<Vec<_>>());
        let (season, scroll) = (self.season as i32, self.episode_scroll as i32);
        self.ui(|ui| {
            ui.set_season(season);
            ui.set_episode_scroll(scroll);
        });
    }

    pub fn show_actions(&mut self) {
        let mut names = Vec::new();
        self.actions.clear();
        let episode = self.details.as_ref().and_then(|details| self.resume_episode(details));
        let video = episode.map_or(self.title.id.as_str(), |episode| episode.id.as_str());
        let started =
            self.store.data.progress_of(video).filter(|progress| !progress.watched && progress.position > 30.0);
        let code = episode.map(|episode| format!(" {}", episode.code())).unwrap_or_default();
        if !self.title.is_series() || episode.is_some() {
            self.actions.push(Action::Play);
            names.push(match started {
                Some(progress) => format!("Resume{code} from {}", crate::playback::clock(progress.position)),
                None => format!("Play{code}"),
            });
            if started.is_some() {
                self.actions.push(Action::StartOver);
                names.push("Start over".into());
            }
        }
        self.actions.push(Action::Save);
        names.push(if self.store.data.is_saved(&self.title) { "Saved".into() } else { "Save".into() });
        self.ui(|ui| ui.set_actions(texts(names)));
    }

    /// Leaves a title for the screen it was opened from.
    pub fn close_title(&mut self) {
        let (screen, zone, row, col) = self.origin;
        self.hero_title = None;
        let scroll = self.grid_scroll;
        self.open(screen);
        match screen {
            Screen::Search | Screen::Library => {
                (self.zone, self.row, self.col) =
                    if screen == Screen::Library && self.grid.len() <= row * self.columns() + col {
                        (0, 0, 0)
                    } else {
                        (zone, row, col)
                    };
                self.grid_scroll = if self.grid.is_empty() { 0 } else { scroll };
                let scroll = self.grid_scroll as i32;
                self.ui(|ui| ui.set_grid_scroll(scroll));
            }
            _ => {}
        }
        self.show_focus();
    }
}

fn card(item: &Item) -> Card {
    let title = &item.title;
    match &item.resume {
        Some(progress) => {
            let left = match progress.duration > 0.0 {
                true => format!("{} left", crate::playback::minutes(progress.duration - progress.position)),
                false => "Up next".to_owned(),
            };
            let place = if progress.code.is_empty() { String::new() } else { format!("{} · ", progress.code) };
            Card {
                id: progress.video.as_str().into(),
                title: title.name.as_str().into(),
                caption: format!("{place}{left}").into(),
                progress: progress.share(),
                ..Card::default()
            }
        }
        None => Card {
            id: title.id.as_str().into(),
            title: title.name.as_str().into(),
            caption: title.year.trim_end_matches(['-', '–']).into(),
            ..Card::default()
        },
    }
}

fn kind_name(kind: &str) -> &str {
    match kind {
        "movie" => "films",
        "series" => "series",
        "tv" | "channel" => "channels",
        other => other,
    }
}

fn qr(link: &str) -> Image {
    let Ok(code) = qrcode::QrCode::new(link) else { return Image::default() };
    let size = code.width() as u32;
    let mut picture = art::Backdrop::new(size, size);
    for (pixel, colour) in picture.make_mut_slice().iter_mut().zip(code.to_colors()) {
        let light = colour.select(0u8, 255);
        *pixel = slint::Rgb8Pixel::new(light, light, light);
    }
    Image::from_rgb8(picture)
}
