//! What only the desktop's own screens need: the mouse, menus, the picks at the top of Home, and typing in the bar.

use std::time::Duration;

use slint::platform::Key;
use slint::{ComponentHandle, SharedString, Timer, TimerMode};

use crate::app::{App, Place, model, with};
use crate::art::Shape;
use crate::home::Item;
use crate::input::Press;
use crate::settings;
use crate::titles::Title;
use crate::trackers::Kind;
use crate::{Hero, MainWindow, Screen, TrackRow, Ui};

/// How many titles take turns at the top of Home.
const PICKS: usize = 6;
/// The picture of who is watching, on every screen.
const PROFILE: usize = 30;
/// How long the mouse rests on a card before the background follows it.
const OVER: Duration = Duration::from_millis(190);
const NEXT_PICK: Duration = Duration::from_secs(11);

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Pick {
    Play,
    Details,
    Save,
    Watched,
    Forget,
    Watch(usize),
    Favourite(usize),
    /// Puts a channel beside others, or takes it away.
    Wall(usize),
    /// A tile of the channels side by side.
    #[cfg(not(target_os = "android"))]
    Unwall(usize),
    #[cfg(not(target_os = "android"))]
    Large(usize),
    /// How many steps forward the setting has to move.
    Setting(usize),
    /// An episode of the open season: play it, choose its stream, or mark it, alone or with all before it.
    Episode(usize),
    Streams(usize),
    Seen(usize),
    SeenUpTo(usize),
    Music(crate::music::Choice),
    /// Who watches from now on.
    Profile(usize),
    Open(Screen),
}

pub struct Menu {
    picks: Vec<Pick>,
    title: Option<Title>,
    /// The video in Continue Watching.
    video: String,
}

pub fn connect(window: &MainWindow) {
    let ui = window.global::<Ui>();
    ui.on_pointer(|| with(|app| app.by_keys(false)));
    ui.on_context(|zone, row, col, x, y| with(|app| app.open_menu(zone as usize, row as usize, col as usize, x, y)));
    ui.on_menu_pick(|index| with(|app| app.menu_pick(usize::try_from(index).ok())));
    ui.on_quick(|zone, row, col, _| {
        with(|app| {
            app.done_searching();
            if app.screen == Screen::Music {
                (app.zone, app.row, app.col) = (zone as usize, row as usize, col as usize);
                app.play_tune_here();
            } else if let Some(title) = app.title_at(zone as usize, row as usize, col as usize) {
                app.play_now(title);
            }
        });
    });
    ui.on_topped(|past| {
        slint::Timer::single_shot(Duration::ZERO, move || with(|app| app.topped(past)));
    });
    ui.on_near_end(|| {
        // A page tells this while it is being laid out, when the app may be in use.
        slint::Timer::single_shot(Duration::ZERO, || {
            with(|app| {
                if !app.tv && app.screen == Screen::Folder {
                    app.load_more();
                }
            });
        });
    });
    // Once a page came to rest, the mouse is told again where it is, so that what it lies on now lights up.
    let (rest, weak) = (slint::Timer::default(), window.as_weak());
    ui.on_wheeled(move |x, y| {
        let weak = weak.clone();
        rest.start(TimerMode::SingleShot, Duration::from_millis(380), move || {
            if let Some(window) = weak.upgrade() {
                let position = slint::LogicalPosition::new(x, y);
                window.window().dispatch_event(slint::platform::WindowEvent::PointerMoved { position });
            }
        });
    });
    ui.on_seen(|zone, row, col| {
        let place = (zone as usize, row as usize, col as usize);
        slint::Timer::single_shot(Duration::ZERO, move || with(|app| app.seen(place.0, place.1, place.2)));
    });
}

impl App {
    /// Whether the arrows are in use, which shows where the focus is.
    pub fn by_keys(&self, on: bool) {
        self.ui(|ui| {
            if ui.get_by_keys() != on {
                ui.set_by_keys(on);
            }
        });
    }

    fn item_at(&self, zone: usize, row: usize, col: usize) -> Option<Item> {
        match (self.screen, zone) {
            (Screen::Home, 0) => self.shelves.get(row)?.items.get(col).cloned(),
            (Screen::Search | Screen::Library | Screen::Folder, 1) => {
                self.grid.get(row * self.columns() + col).cloned()
            }
            (Screen::Search | Screen::Library | Screen::Downloads, crate::ideas::ZONE) => {
                self.ideas.titles.get(col).cloned().map(Item::Title)
            }
            (Screen::Details, 4) => self.details.as_ref()?.similar.get(col).cloned().map(Item::Title),
            _ => None,
        }
    }

    /// The mouse or the arrows came to a card. Once they rest there, the background takes its picture and colours.
    pub fn follow(&mut self, zone: usize, row: usize, col: usize) {
        if self.tv || self.followed == Some((zone, row, col)) {
            return;
        }
        self.followed = Some((zone, row, col));
        self.over.start(TimerMode::SingleShot, OVER, || with(App::followed_now));
    }

    fn followed_now(&mut self) {
        let Some((zone, row, col)) = self.followed else { return };
        // The top of Home has its own picture, and a title's page keeps the title's.
        let follows = match self.screen {
            Screen::Home => self.past_top,
            screen => matches!(screen, Screen::Search | Screen::Library | Screen::Folder),
        };
        if !follows || self.menu.is_some() {
            return;
        }
        match self.item_at(zone, row, col) {
            Some(Item::Tile(folder)) => self.scene_from(folder.art(), true),
            Some(item) => {
                if let Some(title) = item.title().cloned() {
                    self.scene_of(Some(&title), true);
                }
            }
            None => {}
        }
    }

    /// Home was scrolled away from the picture at its top, or back to it.
    fn topped(&mut self, past: bool) {
        if self.past_top == past {
            return;
        }
        self.past_top = past;
        self.ui(|ui| ui.set_past_top(past));
        if self.screen != Screen::Home {
            return;
        }
        if past {
            let pick = self.picks.get(self.pick).cloned();
            self.scene_of(pick.as_ref(), true);
            self.followed_now();
        } else {
            self.followed = None;
            self.hero_title = None;
            self.show_pick(self.pick);
        }
    }

    pub fn title_at(&self, zone: usize, row: usize, col: usize) -> Option<Title> {
        self.item_at(zone, row, col)?.title().cloned()
    }

    /// Loads the picture of a card that came into view.
    pub fn seen(&mut self, zone: usize, row: usize, col: usize) {
        if self.screen == Screen::Live {
            return self.channel_seen(row);
        }
        self.in_view.insert((zone, row, col));
        if self.screen == Screen::Music || zone == 12 {
            if let Some((key, place)) = self.music_picture(zone, row, col) {
                self.picture(key, place, true);
            }
            return;
        }
        let (place, shape) = match (self.screen, zone) {
            (Screen::Home, 0) => {
                (Place::Shelf(row, col), self.shelves.get(row).map_or(Shape::Poster, |shelf| shelf.shape))
            }
            (Screen::Search | Screen::Library | Screen::Folder, 1) => {
                (Place::Grid(row * self.columns() + col), Shape::Poster)
            }
            (Screen::Search | Screen::Library | Screen::Downloads, crate::ideas::ZONE) => {
                (Place::Idea(col), Shape::Poster)
            }
            (Screen::Details, 2) => (Place::Episode(col), Shape::Wide),
            (Screen::Details, 3) => (Place::Cast(col), Shape::Face),
            (Screen::Details, 4) => (Place::Similar(col), Shape::Poster),
            _ => return,
        };
        let art = match place {
            Place::Episode(at) => {
                self.episodes.get(at).and_then(|episode| episode.still.clone()).or_else(|| self.title.backdrop.clone())
            }
            Place::Cast(at) => self.details.as_ref().and_then(|details| details.cast.get(at)?.photo.clone()),
            _ => self.item_at(zone, row, col).and_then(|item| item.art(shape)),
        };
        if let Some(art) = art {
            self.picture((art, shape), place, true);
        }
    }

    /// Asks again for the pictures of the cards in view, after new ones took their places.
    pub fn see_again(&mut self, zone: usize) {
        for (zone, row, col) in self.in_view.iter().filter(|place| place.0 == zone).copied().collect::<Vec<_>>() {
            self.seen(zone, row, col);
        }
    }

    // The top of Home

    pub fn show_picks(&mut self) {
        let mut picks: Vec<Title> = Vec::new();
        for (_, titles) in &self.catalogs {
            // Some of each of the first catalogs, films and series.
            picks.extend(titles.iter().flatten().filter(|title| title.backdrop.is_some()).take(2).cloned());
        }
        if picks.len() < 2 {
            picks = self.catalogs.iter().flat_map(|(_, titles)| titles.iter().flatten().take(2).cloned()).collect();
        }
        picks.dedup_by(|a, b| a.id == b.id);
        picks.truncate(PICKS);
        if picks != self.picks {
            self.pick = 0;
            self.picks = picks;
        }
        let count = self.picks.len() as i32;
        self.ui(|ui| ui.set_featured_count(count));
        self.show_pick(self.pick);
    }

    pub fn show_pick(&mut self, at: usize) {
        let Some(title) = self.picks.get(at).cloned() else {
            self.leave_hero();
            self.ui(|ui| ui.set_hero(Hero::default()));
            return self.scene_of(None, false);
        };
        self.pick = at;
        self.ui(|ui| ui.set_featured(at as i32));
        self.hero(title, true);
        self.stage.start(TimerMode::SingleShot, NEXT_PICK, || {
            with(|app| {
                // Only while someone looks at the top of Home, and nothing lies over it.
                if app.screen == Screen::Home && app.menu.is_none() && app.picks.len() > 1 && !app.past_top {
                    app.next_pick();
                }
            });
        });
    }

    /// The next title at the top of Home, once the trailer of this one is over.
    fn next_pick(&mut self) {
        #[cfg(not(target_os = "android"))]
        if self.preview.is_shown() {
            self.stage.start(TimerMode::SingleShot, Duration::from_secs(2), || with(App::next_pick));
            return;
        }
        if self.screen == Screen::Home && !self.past_top && !self.picks.is_empty() {
            self.show_pick((self.pick + 1) % self.picks.len());
        }
    }

    /// Clicks on the parts that only the desktop has. False when the click is for the screen itself.
    pub fn desk_click(&mut self, zone: usize, col: usize) -> bool {
        match (self.screen, zone) {
            (Screen::Home, 5) => {
                if let Some(title) = self.picks.get(self.pick).cloned() {
                    if col == 0 { self.play_now(title) } else { self.open_title(title) }
                }
            }
            (Screen::Home, 6) => self.show_pick(col),
            #[cfg(not(target_os = "android"))]
            (Screen::Search, crate::asking::BUTTONS) => self.ask_button(col),
            #[cfg(not(target_os = "android"))]
            (Screen::Search, crate::asking::SWITCH) => self.switch_asking(),
            (_, 8) => self.press(Press::Back, false),
            (_, 9) => self.open_root(Screen::Addons),
            (Screen::Details, 12) => self.close_sheet(),
            _ => return false,
        }
        true
    }

    /// Opens a title and starts it, as soon as its episodes are known.
    pub fn play_now(&mut self, title: Title) {
        if title.kind == crate::channels::KIND {
            return self.watch_id(&title.id);
        }
        if title.kind == crate::cloud::KIND {
            return self.open_cloud(title);
        }
        let film = !title.is_series();
        self.open_title(title);
        if film || self.details.is_some() {
            self.play_title(false);
        } else {
            self.play_when_known = true;
        }
    }

    // Menus

    pub fn open_menu(&mut self, zone: usize, row: usize, col: usize, x: f32, y: f32) {
        if zone == PROFILE {
            return self.open_profile_menu(x, y);
        }
        if self.music_menu(zone, row, col, x, y) {
            return;
        }
        if self.screen == Screen::Settings {
            (self.zone, self.row) = (zone, row);
            return self.open_choices(x, y);
        }
        if self.screen == Screen::Live && zone == 1 {
            let Some((at, favourite)) = self.channel_at(row) else { return };
            let text = if favourite { "In your favourites" } else { "Add to favourites" };
            let rows = vec![
                (Pick::Watch(at), "Watch".to_owned(), false),
                (Pick::Favourite(at), text.to_owned(), favourite),
                (Pick::Wall(at), "Side by side with others".to_owned(), self.is_on_wall(at)),
            ];
            return self.show_menu(rows, None, String::new(), x, y);
        }
        #[cfg(not(target_os = "android"))]
        if self.screen == Screen::Wall {
            let rows = vec![
                (Pick::Large(col), "Watch it large".to_owned(), false),
                (Pick::Unwall(col), "Take it away".to_owned(), false),
            ];
            return self.show_menu(rows, None, String::new(), x, y);
        }
        if self.screen == Screen::Details && zone == 2 {
            return self.open_episode_menu(col, x, y);
        }
        let Some(item) = self.item_at(zone, row, col) else { return };
        let Some(title) = item.title().cloned() else { return };
        if title.kind == crate::channels::KIND {
            return self.show_menu(vec![(Pick::Play, "Watch".to_owned(), false)], Some(title), String::new(), x, y);
        }
        if title.kind == crate::cloud::KIND {
            let mut rows = vec![(Pick::Play, "Open".to_owned(), false)];
            let mut video = String::new();
            if let Item::Resume(progress) = &item {
                rows.push((Pick::Forget, "Remove from Continue watching".into(), false));
                video.clone_from(&progress.video);
            }
            return self.show_menu(rows, Some(title), video, x, y);
        }
        let data = &self.store.data;
        let mut rows = vec![(Pick::Play, "Play".to_owned(), false), (Pick::Details, "Details".to_owned(), false)];
        rows.push((
            Pick::Save,
            if data.is_saved(&title) { "In your library" } else { "Save to library" }.into(),
            data.is_saved(&title),
        ));
        if !title.is_series() {
            rows.push((Pick::Watched, "Watched".into(), data.is_watched(&title.id, None)));
        }
        let mut video = String::new();
        if let Item::Resume(progress) = &item {
            rows.push((Pick::Forget, "Remove from Continue watching".into(), false));
            video.clone_from(&progress.video);
        }
        self.show_menu(rows, Some(title), video, x, y);
    }

    fn open_episode_menu(&mut self, at: usize, x: f32, y: f32) {
        let Some(episode) = self.episodes.get(at) else { return };
        let seen = self.store.data.is_watched(&self.title.id, Some((episode.season, episode.number)));
        let mut rows = vec![
            (Pick::Episode(at), "Play".to_owned(), false),
            (Pick::Streams(at), "Choose a stream".to_owned(), false),
            (Pick::Seen(at), "Watched".to_owned(), seen),
        ];
        if at > 0 && !seen {
            rows.push((Pick::SeenUpTo(at), "Watched up to here".to_owned(), false));
        }
        self.show_menu(rows, None, String::new(), x, y);
    }

    /// Marks episodes of the open season as watched, or not.
    fn mark_episodes(&mut self, which: std::ops::RangeInclusive<usize>, watched: bool) {
        self.store.data.know(&self.title);
        let episodes = self.episodes.get(which).unwrap_or_default();
        let places: Vec<_> = episodes.iter().map(|episode| Some((episode.season, episode.number))).collect();
        self.set_watched(&places, watched);
        self.store.save();
        self.fill_episodes();
        self.show_actions();
        self.show_focus();
    }

    /// The choices of a setting, found by going through all of them once.
    pub fn open_choices(&mut self, x: f32, y: f32) {
        let Some(setting) = self.settings.get(self.row).copied() else { return };
        let rows = self.around(|around| {
            let mut data = self.store.data.clone();
            let first = settings::row(setting, &data, around).value;
            let mut rows = vec![(Pick::Setting(0), first.to_string(), true)];
            for steps in 1..60 {
                settings::step(setting, &mut data.settings, true, around);
                let value = settings::row(setting, &data, around).value;
                if value == first {
                    break;
                }
                rows.push((Pick::Setting(steps), value.to_string(), false));
            }
            rows
        });
        self.show_menu(rows, None, String::new(), x, y);
    }

    pub fn show_menu(&mut self, rows: Vec<(Pick, String, bool)>, title: Option<Title>, video: String, x: f32, y: f32) {
        let picks = rows.iter().map(|row| row.0).collect();
        let heading = self.menu_heading(title.as_ref());
        self.menu = Some(Menu { picks, title, video });
        self.menu_row = rows.iter().position(|row| row.2 && matches!(row.0, Pick::Setting(_))).unwrap_or(0);
        let row = self.menu_row as i32;
        let rows = rows
            .into_iter()
            .map(|(_, title, selected)| TrackRow { title: title.into(), selected, ..TrackRow::default() })
            .collect();
        self.ui(|ui| {
            ui.set_menu_heading(heading.into());
            ui.set_menu_row(row);
            ui.set_menu(model(rows));
            ui.set_menu_x(x);
            ui.set_menu_y(y);
        });
    }

    /// What the menu is about, which a TV writes above it.
    fn menu_heading(&self, title: Option<&Title>) -> String {
        if let Some(title) = title {
            return title.name.clone();
        }
        match self.screen {
            Screen::Settings => {
                let setting = self.settings.get(self.row).copied();
                let row = setting.map(|setting| self.around(|around| settings::row(setting, &self.store.data, around)));
                row.map(|row| row.title.into()).unwrap_or_default()
            }
            Screen::Details => self.episodes.get(self.col).map(|episode| episode.name.clone()).unwrap_or_default(),
            _ => String::new(),
        }
    }

    pub fn menu_pick(&mut self, at: Option<usize>) {
        let Some(menu) = self.menu.take() else { return };
        crate::light::newest_left();
        self.ui(|ui| ui.set_menu(model(Vec::new())));
        let Some(pick) = at.and_then(|at| menu.picks.get(at)) else { return };
        match (pick, menu.title) {
            (Pick::Play, Some(title)) => return self.play_now(title),
            (Pick::Details, Some(title)) => return self.open_title(title),
            (Pick::Save, Some(title)) => {
                self.store.data.toggle_saved(&title);
                let saved = self.store.data.is_saved(&title);
                self.tell_trackers(Kind::Saved, &title, &[None], saved);
                self.toast(if saved { "Saved to your library" } else { "Removed from your library" });
            }
            (Pick::Watched, Some(title)) => {
                let watched = self.store.data.is_watched(&title.id, None);
                self.store.data.set_watched(&title.id, None, !watched);
                self.tell_trackers(Kind::Watched, &title, &[None], !watched);
                self.store.data.know(&title);
                self.toast(if watched { "Not watched any more" } else { "Marked as watched" });
            }
            (Pick::Forget, _) => self.store.data.progress.retain(|progress| progress.video != menu.video),
            (Pick::Music(choice), _) => {
                self.music_choice(*choice);
                return self.show_focus();
            }
            (Pick::Profile(at), _) => return self.switch_profile(*at),
            (Pick::Open(Screen::Account), _) => return self.go_to_account(),
            (Pick::Open(screen), _) => {
                self.leave_a_step();
                return self.open(*screen);
            }
            (Pick::Watch(at), _) => return self.watch(*at),
            (Pick::Favourite(at), _) => return self.toggle_favourite(*at),
            (Pick::Wall(at), _) => return self.toggle_wall(*at),
            #[cfg(not(target_os = "android"))]
            (Pick::Unwall(tile), _) => return self.wall_remove(*tile),
            #[cfg(not(target_os = "android"))]
            (Pick::Large(tile), _) => return self.wall_click(1, *tile),
            (Pick::Episode(at), _) => {
                if let Some(episode) = self.episodes.get(*at).cloned() {
                    self.open_sheet(Some(episode), false);
                }
                return;
            }
            (Pick::Streams(at), _) => {
                if let Some(episode) = self.episodes.get(*at).cloned() {
                    self.show_streams(Some(episode), false, None);
                }
                return;
            }
            (Pick::Seen(at), _) => {
                let watched = self.episodes.get(*at).is_some_and(|episode| {
                    self.store.data.is_watched(&self.title.id, Some((episode.season, episode.number)))
                });
                return self.mark_episodes(*at..=*at, !watched);
            }
            (Pick::SeenUpTo(at), _) => return self.mark_episodes(0..=*at, true),
            (Pick::Setting(steps), _) => {
                for _ in 0..*steps {
                    self.use_setting(true);
                }
                return self.show_setting_rows();
            }
            _ => return,
        }
        self.store.save();
        match self.screen {
            Screen::Home => self.show_home(),
            Screen::Library => self.show_library(),
            _ => {}
        }
        self.show_focus();
    }

    // Typing in the bar

    /// Opens Search as soon as something is typed, from any screen.
    pub fn typed_in_bar(&mut self, text: String) {
        if self.screen == Screen::Live {
            return self.filter_live(text);
        }
        if self.screen == Screen::Music {
            return self.search_music(text);
        }
        if self.screen != Screen::Search {
            if text.trim().is_empty() {
                self.query = text;
                return;
            }
            self.query.clone_from(&text);
            self.leave_a_step();
            self.open(Screen::Search);
            return;
        }
        self.search(text);
    }

    /// A letter typed while no field has the cursor. It begins a search, or a link on the page of add-ons.
    pub fn typed_nowhere(&mut self, letter: char) -> bool {
        if letter.is_whitespace() || self.sheet.is_some() || self.menu.is_some() {
            return false;
        }
        match self.screen {
            Screen::Addons => {
                self.ui(|ui| ui.set_addon_url(format!("{}{letter}", ui.get_addon_url()).into()));
            }
            Screen::Home | Screen::Search | Screen::Library | Screen::Downloads | Screen::Live | Screen::Music => {
                self.ui(|ui| ui.set_query(letter.to_string().into()));
                self.typed_in_bar(letter.to_string());
            }
            _ => return false,
        }
        self.nudges.0 += 1;
        let turn = self.nudges.0;
        self.ui(|ui| ui.set_to_end(turn));
        true
    }

    /// Whether the page's own text field takes the letters itself.
    pub fn in_a_text_field(&self) -> bool {
        // The add-ons page can start at its field before the field has the text cursor.
        let waits = !self.tv && self.screen == Screen::Addons;
        self.ui(|ui| ui.get_typing() && (!waits || ui.get_in_link())).unwrap_or(false)
    }

    pub fn focus_search(&mut self) {
        self.nudges.0 += 1;
        let turn = self.nudges.0;
        self.ui(|ui| ui.set_to_search(turn));
    }

    pub fn leave_search_field(&mut self) {
        self.nudges.1 += 1;
        let turn = self.nudges.1;
        self.ui(|ui| {
            // A field that goes away with its page can't say so itself.
            ui.set_searching(false);
            ui.set_to_keys(turn);
        });
    }

    /// A click somewhere else ends the typing in the bar.
    pub fn done_searching(&mut self) {
        if self.ui(|ui| ui.get_searching()).unwrap_or(false) {
            self.leave_search_field();
        }
    }

    /// The window is in front again. Unless someone was typing, the keys belong to the page.
    #[cfg(not(target_os = "android"))]
    pub fn keys_again(&mut self) {
        if self.ui(|ui| !ui.get_typing() && !ui.get_searching()).unwrap_or(false) {
            self.leave_search_field();
        }
    }

    pub fn zoom(&mut self, larger: bool) {
        let now = self.store.data.settings.zoom;
        let next = if larger {
            settings::ZOOMS.iter().copied().find(|size| *size > now)
        } else {
            settings::ZOOMS.iter().copied().rfind(|size| *size < now)
        };
        if let Some(size) = next {
            self.store.data.settings.zoom = size;
            self.store.save();
            self.apply_zoom();
            self.toast(&format!("Size {size}%"));
        }
    }

    /// Makes the window a small one that stays on top while a video plays, or large again.
    #[cfg(not(target_os = "android"))]
    pub fn toggle_mini(&mut self) {
        if self.tv || (self.large.is_none() && self.screen != Screen::Player) {
            return;
        }
        let Some(window) = self.window.upgrade() else { return };
        let (large, scale) = (self.large.take(), window.window().scale_factor());
        let size = match large {
            Some(size) => size,
            None => {
                if window.get_full() {
                    self.set_fullscreen(false);
                }
                self.large = Some(window.window().size());
                slint::PhysicalSize::new((480.0 * scale) as u32, (270.0 * scale) as u32)
            }
        };
        let mini = self.large.is_some();
        let weak = self.window.clone();
        // Later, because changing the window can call back into the app at once.
        let _ = slint::invoke_from_event_loop(move || {
            let Some(window) = weak.upgrade() else { return };
            window.global::<Ui>().set_mini(mini);
            // The smallest size of the large window holds until the next picture is drawn.
            let weak = window.as_weak();
            Timer::single_shot(Duration::from_millis(80), move || {
                if let Some(window) = weak.upgrade() {
                    window.window().set_size(size);
                }
            });
        });
    }

    /// Shows the window above the others.
    #[cfg(not(target_os = "android"))]
    pub fn raise(&mut self) {
        if let Some(window) = self.window.upgrade() {
            window.window().set_minimized(false);
        }
    }

    pub fn apply_zoom(&self) {
        let zoom = self.store.data.settings.zoom as f32 / 100.0;
        self.ui(|ui| ui.set_zoom(zoom));
    }

    /// The keys that only a keyboard has. False when the key means something else.
    pub fn desk_key(&mut self, text: &str, control: bool, alt: bool) -> bool {
        let is = |key: Key| text == SharedString::from(key).as_str();
        if alt && !control {
            if is(Key::LeftArrow) && self.screen != Screen::Player {
                self.press(Press::Back, false);
                return true;
            }
            return false;
        }
        if !control || self.screen == Screen::Player {
            return false;
        }
        if self.has_music() && (is(Key::LeftArrow) || is(Key::RightArrow)) {
            if is(Key::RightArrow) {
                self.next_song()
            } else {
                self.previous_song()
            }
            return true;
        }
        let in_a_field = self.in_a_text_field() || self.ui(|ui| ui.get_searching()).unwrap_or(false);
        match text {
            "f" | "k" => self.focus_search(),
            "v" if self.screen == Screen::Addons && !in_a_field => {
                self.nudges.0 += 1;
                let turn = self.nudges.0;
                self.ui(|ui| ui.set_to_paste(turn));
            }
            "+" | "=" => self.zoom(true),
            "-" => self.zoom(false),
            "0" => {
                self.store.data.settings.zoom = 100;
                self.store.save();
                self.apply_zoom();
            }
            "1" | "2" | "3" | "4" | "5" | "6" | "7" | "8" => {
                self.open_root(crate::input::DOCK[usize::from(text.as_bytes()[0] - b'1')]);
            }
            "," => self.open_root(Screen::Settings),
            _ => return false,
        }
        true
    }

    /// The arrows while a menu is open.
    pub fn menu_press(&mut self, press: Press) {
        let count = self.menu.as_ref().map_or(0, |menu| menu.picks.len());
        match press {
            Press::Up => self.menu_row = self.menu_row.saturating_sub(1),
            Press::Down => self.menu_row = (self.menu_row + 1).min(count.saturating_sub(1)),
            Press::Ok => return self.menu_pick(Some(self.menu_row)),
            Press::Back => return self.menu_pick(None),
            _ => {}
        }
        let row = self.menu_row as i32;
        self.ui(|ui| ui.set_menu_row(row));
    }
}
