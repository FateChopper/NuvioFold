//! The app's state, which lives on the UI thread, and the screens' contents.

use std::cell::RefCell;
use std::collections::{HashMap, HashSet, VecDeque};
use std::rc::Rc;
use std::sync::Arc;
use std::time::{Duration, Instant};

use reqwest::Client;
use slint::{ComponentHandle, Image, ModelRc, SharedString, Timer, TimerMode, VecModel};
use tokio::runtime::Runtime;
use tokio::sync::mpsc;
use tokio::task::JoinHandle;

use crate::art::{self, Scene, Shape};
use crate::browse::Folder;
use crate::home::{Item, ShelfData};
use crate::page::Action;
use crate::pictures::{self, Key, Pictures};
use crate::playback::{Playing, Sheet};
use crate::settings::Setting;
use crate::setup::Setup;
use crate::sources::{self, CatalogRequest, Source};
use crate::store::Store;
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

/// Asks the app something from a task.
pub async fn still(question: impl FnOnce(&App) -> bool + Send + 'static) -> bool {
    let (reply, answer) = tokio::sync::oneshot::channel();
    post(move |app| {
        let _ = reply.send(question(app));
    });
    answer.await.unwrap_or(false)
}

/// The colours of the moving lights, when the art gives any.
type Lights = Option<[[u8; 3]; 2]>;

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
    /// The screens Back returns to, the latest last.
    pub trail: Vec<Step>,
    pub dock_focused: bool,
    pub dock_index: usize,
    pub zone: usize,
    pub row: usize,
    pub col: usize,
    pub wheel: (f32, f32),

    pictures: Pictures,
    /// Loaded pictures that wait to be shown.
    arrived: VecDeque<(Key, Option<art::Picture>)>,
    unpacker: Timer,
    /// Which cards wait for or show a picture.
    places: HashMap<Key, Vec<Place>>,
    scenes: VecDeque<(String, Image, Image, Lights)>,
    scene_shown: String,
    scene_front: bool,
    hero_turn: u64,
    pub hero_title: Option<Title>,

    pub catalogs: Vec<(CatalogRequest, Option<Vec<Title>>)>,
    pub shelves: Vec<ShelfData>,
    pub home_row: usize,
    pub shelf_scroll: usize,
    pub shelf_cards: Vec<Rc<VecModel<Card>>>,
    pub shelf_model: Rc<VecModel<Shelf>>,
    pub touched: bool,
    // The desktop's own: see `desktop.rs`.
    /// The titles that take turns at the top of Home.
    pub picks: Vec<Title>,
    pub pick: usize,
    pub stage: Timer,
    pub menu: Option<crate::desktop::Menu>,
    pub menu_row: usize,
    /// Start the title of the open page once its episodes are known.
    pub play_when_known: bool,
    /// Counts that put the cursor into the search field, and take it away.
    pub nudges: (i32, i32),
    /// Every card that was drawn, by zone, row and column.
    pub in_view: HashSet<(usize, usize, usize)>,

    pub query: String,
    pub search_turn: u64,
    pub grid: Vec<Item>,
    pub grid_cards: Rc<VecModel<Card>>,
    pub grid_scroll: usize,
    pub library_tab: usize,
    pub picker: crate::picker::Picker,
    pub cloud: crate::cloud::Cloud,
    /// "Where was I?" lies over the title's page.
    pub recap_open: bool,
    pub folder: Option<Folder>,
    pub folder_turn: u64,

    known: HashMap<(String, String), Details>,
    /// Titles whose page was already filled with similar titles and photos.
    pub enriched: HashSet<(String, String)>,
    pub title: Title,
    pub details: Option<Details>,
    pub season: usize,
    pub season_scroll: usize,
    pub episodes: Vec<Episode>,
    pub episode_cards: Rc<VecModel<Card>>,
    pub episode_scroll: usize,
    pub cast_cards: Rc<VecModel<Card>>,
    pub cast_scroll: usize,
    pub similar_cards: Rc<VecModel<Card>>,
    pub similar_scroll: usize,
    pub actions: Vec<Action>,

    pub sheet: Option<Sheet>,
    pub sheet_turn: u64,
    pub playing: Option<Playing>,
    pub player: Option<crate::player::Player>,
    pub sleep: Option<crate::panels::Sleep>,
    /// Episodes that started by themselves since the last button.
    pub unattended: u32,
    #[cfg(not(target_os = "android"))]
    pub upscaler: crate::upscale::Upscaler,
    pub ticker: Timer,

    pub setup: Option<Setup>,
    pub links: mpsc::Sender<crate::setup::Incoming>,
    pub addon_scroll: usize,
    pub addon_rows: Rc<VecModel<AddonRow>>,
    pub updates: crate::updates::Updates,
    #[cfg(not(target_os = "android"))]
    pub desktop: Option<crate::media_keys::Desktop>,
    /// The size of the window before it became the small player.
    #[cfg(not(target_os = "android"))]
    pub large: Option<slint::PhysicalSize>,
    pub downloads: crate::downloads::Downloads,
    pub download_rows: Rc<VecModel<crate::DownloadRow>>,
    pub section: usize,
    pub settings: Vec<Setting>,
    pub setting_scroll: usize,
    pub theme_scroll: usize,
    /// A dialog with a text field is open.
    pub typing_key: bool,
    /// The setting whose key is being typed, and whether in capitals.
    pub key_for: crate::settings::Setting,
    pub capitals: bool,
    /// Moves the lights and the clock.
    life: Timer,
    born: Instant,
    pub confirm: bool,
    toast_turn: u64,
    pub account: crate::account::Account,
    pub live: crate::channels::Live,
    pub calendar: crate::coming::Calendar,
    pub together: crate::together::Together,
    pub people: crate::people::People,
}

/// A screen to return to, as it was left.
pub struct Step {
    pub screen: Screen,
    pub zone: usize,
    pub row: usize,
    pub col: usize,
    pub scroll: usize,
    pub title: Option<Title>,
    pub folder: Option<Folder>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Place {
    Shelf(usize, usize),
    Grid(usize),
    Episode(usize),
    Addon(usize),
    Cast(usize),
    Similar(usize),
    Profile(usize),
    Channel(usize),
    Download(usize),
    Person(usize),
    Logo,
    /// What the library picked.
    Pick,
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
            post(move |app| {
                let answer = match link.as_str() {
                    crate::backup::SAVE => app.backup_text(false),
                    crate::backup::SAVE_WITH_LINKS => app.backup_text(true),
                    link if link.starts_with(crate::backup::BRING) => {
                        app.bring_backup(&link[crate::backup::BRING.len()..])
                    }
                    _ => return app.install(link, Some(reply)),
                };
                let _ = reply.send(answer);
            });
        }
    });

    let shelf_model = Rc::new(VecModel::default());
    let grid_cards = Rc::new(VecModel::default());
    let episode_cards = Rc::new(VecModel::default());
    let addon_rows = Rc::new(VecModel::default());
    let download_rows = Rc::new(VecModel::default());
    let cast_cards = Rc::new(VecModel::default());
    let similar_cards = Rc::new(VecModel::default());
    let ui = window.global::<Ui>();
    ui.set_tv(platform.tv);
    ui.set_shelves(shelf_model.clone().into());
    ui.set_grid(grid_cards.clone().into());
    ui.set_episodes(episode_cards.clone().into());
    ui.set_downloads(download_rows.clone().into());
    ui.set_addons(addon_rows.clone().into());
    ui.set_version(format!("Version {} (test)", env!("CARGO_PKG_VERSION")).into());
    ui.set_cast(cast_cards.clone().into());
    ui.set_similar(similar_cards.clone().into());
    ui.set_sections(texts(crate::settings::SECTIONS));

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
        trail: Vec::new(),
        dock_focused: false,
        dock_index: 0,
        zone: 0,
        row: 0,
        col: 0,
        wheel: (0.0, 0.0),
        pictures: Pictures::new(pictures_folder, if platform.tv { 160 } else { 500 }),
        arrived: VecDeque::new(),
        unpacker: Timer::default(),
        places: HashMap::new(),
        scenes: VecDeque::new(),
        scene_shown: String::new(),
        scene_front: false,
        hero_turn: 0,
        hero_title: None,
        catalogs: Vec::new(),
        shelves: Vec::new(),
        home_row: 0,
        shelf_scroll: 0,
        shelf_cards: Vec::new(),
        shelf_model,
        touched: false,
        picks: Vec::new(),
        pick: 0,
        stage: Timer::default(),
        menu: None,
        menu_row: 0,
        play_when_known: false,
        nudges: (0, 0),
        in_view: HashSet::new(),
        query: String::new(),
        search_turn: 0,
        grid: Vec::new(),
        grid_cards,
        grid_scroll: 0,
        library_tab: 0,
        cloud: Default::default(),
        picker: Default::default(),
        recap_open: false,
        folder: None,
        folder_turn: 0,
        known: HashMap::new(),
        enriched: HashSet::new(),
        title: Title::default(),
        details: None,
        season: 0,
        season_scroll: 0,
        episodes: Vec::new(),
        episode_cards,
        episode_scroll: 0,
        cast_cards,
        cast_scroll: 0,
        similar_cards,
        similar_scroll: 0,
        actions: Vec::new(),
        sheet: None,
        sheet_turn: 0,
        playing: None,
        player: None,
        sleep: None,
        unattended: 0,
        #[cfg(not(target_os = "android"))]
        upscaler: crate::upscale::Upscaler::default(),
        ticker: Timer::default(),
        setup: None,
        links,
        addon_scroll: 0,
        addon_rows,
        updates: crate::updates::Updates::default(),
        #[cfg(not(target_os = "android"))]
        desktop: None,
        #[cfg(not(target_os = "android"))]
        large: None,
        downloads: crate::downloads::Downloads::open(&platform.data),
        download_rows,
        section: 1,
        settings: Vec::new(),
        setting_scroll: 0,
        theme_scroll: 0,
        typing_key: false,
        key_for: crate::settings::Setting::TmdbKey,
        capitals: false,
        life: Timer::default(),
        born: Instant::now(),
        confirm: false,
        toast_turn: 0,
        account: crate::account::Account::default(),
        live: crate::channels::Live::default(),
        calendar: crate::coming::Calendar::open(&platform.data),
        together: Default::default(),
        people: crate::people::People::open(&platform.data),
    };
    let (reduce_motion, fullscreen) = (app.store.data.settings.reduce_motion, app.store.data.settings.fullscreen);
    ui.set_reduce_motion(reduce_motion);
    if fullscreen && !platform.tv {
        window.set_full(true);
    }
    APP.with(|slot| *slot.borrow_mut() = Some(app));
    crate::input::connect(window);
    crate::desktop::connect(window);
    crate::light::connect(window);
    crate::playback::connect(window);
    with(|app| {
        app.wear();
        app.apply_zoom();
        app.apply_light();
        app.live();
        app.scene_of(None, false);
        app.reload_sources();
        app.open_account();
        app.run_downloads();
        app.look_for_updates_soon();
        app.watch_reminders();
        app.watch_friends();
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
            self.open(if self.store.data.addons.is_empty() { Screen::Welcome } else { Screen::Home });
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

    /// Opens a screen from the navigation, where Back has nowhere else to go.
    pub fn open_root(&mut self, screen: Screen) {
        self.trail.clear();
        if !self.tv && screen != Screen::Search {
            self.leave_search_field();
            self.query.clear();
            self.ui(|ui| ui.set_query("".into()));
        }
        self.open(screen);
    }

    /// Remembers this screen, so Back returns to it.
    pub fn leave_a_step(&mut self) {
        let details = self.screen == Screen::Details;
        self.trail.push(Step {
            screen: self.screen,
            zone: self.zone,
            row: self.row,
            col: self.col,
            scroll: self.grid_scroll,
            title: details.then(|| self.title.clone()),
            folder: if self.screen == Screen::Folder { self.folder.take() } else { None },
        });
    }

    /// Returns to the screen before this one.
    pub fn step_back(&mut self) {
        self.close_recap();
        let Some(step) = self.trail.pop() else { return self.open(Screen::Home) };
        self.hero_title = None;
        if let Some(title) = step.title {
            return self.show_title(title);
        }
        if let Some(folder) = step.folder {
            self.show_folder(folder);
        } else {
            self.open(step.screen);
        }
        let in_grid = step.zone != 1 || step.row * self.columns() + step.col < self.grid.len();
        if matches!(step.screen, Screen::Search | Screen::Library | Screen::Folder) && in_grid {
            (self.zone, self.row, self.col) = (step.zone, step.row, step.col);
            self.grid_scroll = if self.grid.is_empty() { 0 } else { step.scroll };
            let scroll = self.grid_scroll as i32;
            self.ui(|ui| ui.set_grid_scroll(scroll));
        } else if screen_keeps_row(step.screen) {
            (self.zone, self.row, self.col) = (step.zone, step.row, step.col);
        }
        self.show_focus();
    }

    pub fn open(&mut self, screen: Screen) {
        self.screen = screen;
        self.dock_focused = false;
        (self.zone, self.row, self.col) = (0, 0, 0);
        self.confirm = false;
        self.play_when_known = false;
        if screen != Screen::Addons {
            self.setup = None;
        }
        if let Some(index) = crate::input::DOCK.iter().position(|known| *known == screen) {
            self.dock_index = index;
            self.ui(|ui| ui.set_dock_screen(index as i32));
        }
        match screen {
            Screen::Home => self.show_home(),
            Screen::Search => self.show_search(),
            Screen::Library => {
                // The arrows start at the page that is open.
                self.col = self.library_tab;
                self.show_library();
            }
            Screen::Live => self.show_live(),
            Screen::Addons => self.show_addons(),
            Screen::Downloads => self.show_downloads(),
            Screen::Settings => self.show_settings(),
            Screen::Themes => self.show_themes(),
            Screen::Account => self.show_account(),
            Screen::Party => self.show_party(),
            Screen::Friends => self.show_friends(),
            Screen::Welcome => self.scene_of(None, false),
            _ => {}
        }
        self.ui(|ui| ui.set_screen(screen));
        self.show_focus();
    }

    /// Starts or stops what moves by itself: the lights behind the screens, and the clock.
    pub fn live(&mut self) {
        let settings = &self.store.data.settings;
        let alive = crate::settings::moving(settings, self.tv) && self.screen != Screen::Player;
        let clock = settings.clock && self.screen != Screen::Player;
        let tell = move |app: &App| {
            let time = if clock { crate::playback::local_time() } else { String::new() };
            let drift = app.born.elapsed().as_secs_f32();
            app.ui(|ui| {
                if ui.get_clock() != time.as_str() {
                    ui.set_clock(time.into());
                }
                if alive {
                    ui.set_drift(drift);
                }
            });
        };
        tell(self);
        self.ui(|ui| ui.set_alive(alive));
        let pause = if alive { Duration::from_millis(33) } else { Duration::from_secs(5) };
        if alive || clock {
            self.life.start(TimerMode::Repeated, pause, move || with(|app| tell(app)));
        } else {
            self.life.stop();
        }
    }

    pub fn apply_light(&self) {
        let (rays, bounce) = (self.store.data.settings.rays, self.store.data.settings.bounce);
        self.ui(|ui| {
            ui.set_rays(rays);
            ui.set_bounce(bounce);
        });
    }

    /// Drops every picture, for a theme that wants them cut differently.
    pub fn forget_pictures(&mut self) {
        self.pictures = Pictures::new(self.pictures.folder.clone(), self.pictures.keep);
        self.arrived.clear();
        self.places.clear();
        self.scenes.clear();
        self.scene_shown.clear();
    }

    /// Tells the screens where the focus is, and loads the pictures around it.
    pub fn show_focus(&mut self) {
        let typing = !self.tv
            && !self.dock_focused
            && ((self.screen == Screen::Addons && self.zone == 1 && self.col == 0)
                || (matches!(self.screen, Screen::Party | Screen::Friends) && self.zone == 2)
                || (self.typing_key && self.screen != Screen::Account));
        let back = !self.trail.is_empty();
        self.ui(|ui| {
            ui.set_can_go_back(back);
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

    /// Stops showing a title's art at the top, and one that was about to be shown.
    pub fn leave_hero(&mut self) {
        self.hero_turn += 1;
        self.hero_title = None;
    }

    pub fn forget_details(&mut self) {
        self.known.clear();
        self.enriched.clear();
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

    /// What is known of the title's ratings.
    fn scores(&self, title: &Title) -> ModelRc<crate::Score> {
        let known = self.known.get(&(title.kind.clone(), title.id.clone()));
        let known = known.or(self.details.as_ref().filter(|details| details.title.id == title.id));
        let mut scores = known.map(|details| details.scores.clone()).unwrap_or_default();
        if !title.rating.is_empty() && !scores.iter().any(|score| score.name == "IMDb") {
            scores.insert(0, crate::mdblist::Score::imdb(&title.rating));
        }
        let scores = scores.iter().map(|score| crate::Score {
            name: score.name.into(),
            value: score.value.as_str().into(),
            colour: slint::Color::from_argb_encoded(0xff00_0000 | score.colour),
            dark: score.dark,
        });
        model(scores.collect())
    }

    /// Shows ratings that came after the title itself.
    pub fn show_scores(&self, title: &Title) {
        let scores = self.scores(title);
        self.ui(|ui| {
            let mut hero = ui.get_hero();
            hero.scores = scores;
            ui.set_hero(hero);
        });
    }

    pub fn set_hero(&mut self, title: &Title) {
        self.draw_hero(title);
        // Lists often leave out the wide art and the story. The title's own page has them.
        if title.backdrop.is_none() || title.overview.is_empty() {
            self.look_up(title.clone());
        }
    }

    /// Shows a title at the top without asking for more of it. What was looked up already may still lack a picture.
    pub fn draw_hero(&mut self, title: &Title) {
        self.forget_places(|place| *place == Place::Logo);
        let hero = Hero {
            title: title.name.as_str().into(),
            meta: texts(title.facts()),
            scores: self.scores(title),
            overview: title.overview.as_str().into(),
            ..Hero::default()
        };
        self.ui(|ui| ui.set_hero(hero));
        if let Some(logo) = &title.logo {
            self.picture((logo.clone(), Shape::Logo), Place::Logo, true);
        }
        self.scene_of(Some(title), false);
    }

    /// Loads a title's details once, then updates whatever shows it.
    pub fn look_up(&mut self, title: Title) {
        let key = (title.kind.clone(), title.id.clone());
        if self.known.contains_key(&key) {
            self.learned(&title);
            return;
        }
        let (client, sources) = (self.client.clone(), self.sources.clone());
        let tmdb = self.store.data.settings.tmdb_key.clone();
        self.spawn(async move {
            let mut asked = title.clone();
            if !tmdb.is_empty() {
                asked.id = crate::tmdb::known_id(&client, &tmdb, &title).await;
            }
            let details = sources::details(&client, &sources, &asked).await;
            post(move |app| {
                let details = details.unwrap_or_else(|| Details { title: asked, ..Details::default() });
                if app.known.len() > 60 {
                    app.known.clear();
                    app.enriched.clear();
                }
                app.known.insert(key, details);
                app.learned(&title);
            });
        });
    }

    /// Replaces what is known about a title.
    pub fn know(&mut self, title: &Title, details: Details) {
        self.known.insert((title.kind.clone(), title.id.clone()), details);
    }

    fn learned(&mut self, title: &Title) {
        let Some(details) = self.known.get(&(title.kind.clone(), title.id.clone())).cloned() else { return };
        if self.screen == Screen::Details {
            if self.title.id == title.id {
                self.show_details(details, title);
            }
        } else if self.hero_title.as_ref().is_some_and(|shown| shown.id == title.id) && details.title != *title {
            // Keep what the list said, so the same title isn't looked up again.
            let mut full = details.title;
            full.overview = if full.overview.is_empty() { " ".into() } else { full.overview };
            full.backdrop = full.backdrop.or_else(|| full.poster.clone());
            if full.backdrop.is_some() {
                self.draw_hero(&full);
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
        if let Some((_, picture, glass, lights)) = self.scenes.iter().find(|scene| scene.0 == key).cloned() {
            self.show_lights(lights);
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
            let made = tokio::task::spawn_blocking(move || {
                let lights = bytes.as_deref().and_then(art::lights);
                let scene = match bytes {
                    Some(bytes) => art::scene(&bytes, width, quiet).unwrap_or_else(|_| art::brand_scene(width)),
                    None => art::brand_scene(width),
                };
                (scene, lights)
            });
            let Ok((Scene { picture, glass }, lights)) = made.await else { return };
            post(move |app| {
                let (picture, glass) = (Image::from_rgb8(picture), Image::from_rgb8(glass));
                app.scenes.push_back((key.clone(), picture.clone(), glass.clone(), lights));
                while app.scenes.len() > 6 {
                    app.scenes.pop_front();
                }
                if app.scene_shown == key {
                    app.show_lights(lights);
                    app.show_scene(picture, glass);
                }
            });
        });
    }

    /// Colours the moving lights like the art, unless the theme has its own colours.
    fn show_lights(&self, lights: Lights) {
        if self.theme().has_colours() {
            return;
        }
        let [a, b] = lights.unwrap_or([[58, 79, 208], [138, 79, 224]]);
        let colour = |[red, green, blue]: [u8; 3]| slint::Color::from_rgb_u8(red, green, blue);
        self.ui(|ui| {
            ui.set_tint_a(colour(a));
            ui.set_tint_b(colour(b));
        });
    }

    fn show_scene(&mut self, picture: Image, glass: Image) {
        crate::light::scene(&picture, &glass);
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
                Shape::Logo => 440.0,
                Shape::Mark => 150.0,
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
        match place {
            Place::Shelf(row, col) => {
                if let Some(cards) = self.shelf_cards.get(row) {
                    set_card(cards, col);
                }
            }
            Place::Grid(index) => set_card(&self.grid_cards, index),
            Place::Episode(index) => set_card(&self.episode_cards, index),
            Place::Cast(index) => set_card(&self.cast_cards, index),
            Place::Similar(index) => set_card(&self.similar_cards, index),
            Place::Profile(index) => set_card(&self.account.cards, index),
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
        if !self.tv && self.screen != Screen::Friends {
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
                for (index, episode) in self.episodes.iter().enumerate().skip(first).take(self.fit(72.0, 288.0) + 5) {
                    if let Some(art) = episode.still.clone().or_else(|| self.title.backdrop.clone()) {
                        wanted.push(((art, Shape::Wide), Place::Episode(index)));
                    }
                }
                if let Some(details) = &self.details {
                    let first = self.cast_scroll.saturating_sub(2);
                    let near = details.cast.iter().enumerate().skip(first).take(self.fit(72.0, 142.0) + 5);
                    wanted.extend(near.filter_map(|(index, person)| {
                        Some(((person.photo.clone()?, Shape::Face), Place::Cast(index)))
                    }));
                    let first = self.similar_scroll.saturating_sub(2);
                    let near = details.similar.iter().enumerate().skip(first).take(self.fit(72.0, 168.0) + 5);
                    wanted.extend(near.filter_map(|(index, title)| {
                        Some(((title.poster.clone()?, Shape::Poster), Place::Similar(index)))
                    }));
                }
            }
            _ => {}
        }
        for (key, place) in wanted {
            if !self.places.get(&key).is_some_and(|places| places.contains(&place)) {
                self.picture(key, place, true);
            }
        }
    }
}

/// Screens whose focus is worth restoring, besides the ones with a grid.
fn screen_keeps_row(screen: Screen) -> bool {
    matches!(screen, Screen::Settings | Screen::Addons | Screen::Downloads | Screen::Friends)
}

pub fn qr(link: &str) -> Image {
    let Ok(code) = qrcode::QrCode::new(link) else { return Image::default() };
    let size = code.width() as u32;
    let mut picture = art::Backdrop::new(size, size);
    for (pixel, colour) in picture.make_mut_slice().iter_mut().zip(code.to_colors()) {
        let light = colour.select(0u8, 255);
        *pixel = slint::Rgb8Pixel::new(light, light, light);
    }
    Image::from_rgb8(picture)
}
