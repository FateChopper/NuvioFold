//! Keys and remotes. Every screen works with four arrows, OK and Back.

mod mouse;

use slint::platform::Key;
use slint::{ComponentHandle, SharedString};

use crate::app::{App, with};
use crate::ideas;
use crate::remote::Remote;
use crate::settings;
use crate::wallpaper::hands;
use crate::{MainWindow, Screen, Ui};

pub const SEARCH_KEYS: &[&str] = &[
    "a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k", "l", "m", "n", "o", "p", "q", "r", "s", "t", "u", "v", "w",
    "x", "y", "z", "1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "Space", "Del", "Clear",
];
pub const LINK_KEYS: &[&str] = &[
    "1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "-", "_", "a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k",
    "l", "m", "n", "o", "p", "q", "r", "s", "t", "u", "v", "w", "x", "y", "z", ".", "/", ":", "?", "=", "&", "%",
    "Del", "Clear",
];
/// For keys of services.
pub const CODE_KEYS: &[&str] = &[
    "1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k", "l", "m",
    "n", "o", "p", "q", "r", "s", "t", "u", "v", "w", "x", "y", "z", "-", "ABC", "Del", ".", ":", "/", "@", "_", "!",
    "?", "#", "$", "%", "&", "+", "=",
];
const CODE_COLUMNS: usize = 13;
const PIN_KEYS: &[&str] = &["1", "2", "3", "4", "5", "6", "7", "8", "9", "Del", "0", "OK"];
const SEARCH_COLUMNS: usize = 6;
const LINK_COLUMNS: usize = 12;
pub const DOCK: [Screen; 8] = [
    Screen::Home,
    Screen::Search,
    Screen::Live,
    Screen::Music,
    Screen::Library,
    Screen::Downloads,
    Screen::Addons,
    Screen::Settings,
];

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Press {
    Up,
    Down,
    Left,
    Right,
    Ok,
    Back,
}

/// The window's size in its own pixels.
fn window_size(window: &MainWindow) -> [f32; 2] {
    let size = window.window().size();
    [size.width as f32, size.height as f32]
}

/// Tells the background where the mouse, a finger or the focus is, and what is pressed.
fn connect_background(window: &MainWindow) {
    let weak = window.as_weak();
    window.global::<Ui>().on_spot(move |x, y, arrived| {
        let Some(window) = weak.upgrade() else { return };
        let scale = window.window().scale_factor();
        hands::step([x * scale, y * scale], window_size(&window), arrived);
    });
}

/// Passes on what the window's mouse and fingers do. A window has room for one listener, so whoever listens calls this.
#[cfg(not(target_os = "android"))]
pub fn window_event(window: &slint::Window, event: &slint::winit_030::winit::event::WindowEvent) {
    use slint::winit_030::winit::event::{ElementState, TouchPhase, WindowEvent};
    let size = window.size();
    let size = [size.width as f32, size.height as f32];
    match event {
        WindowEvent::CursorMoved { position, .. } => hands::reach([position.x as f32, position.y as f32], size),
        WindowEvent::Occluded(hidden) => crate::preview::hidden(*hidden),
        WindowEvent::Focused(focused) => crate::preview::hidden(!focused),
        WindowEvent::MouseInput { state: ElementState::Pressed, .. } => hands::press(size),
        WindowEvent::Touch(touch) => {
            hands::reach([touch.location.x as f32, touch.location.y as f32], size);
            if touch.phase == TouchPhase::Started {
                hands::press(size);
            }
        }
        _ => {}
    }
}

/// Listens to a window that nothing else listens to, as on a television's screen.
#[cfg(not(target_os = "android"))]
pub fn listen(window: &MainWindow) {
    use slint::winit_030::{EventResult, WinitWindowAccessor};
    window.window().on_winit_window_event(|window, event| {
        window_event(window, event);
        EventResult::Propagate
    });
}

pub fn connect(window: &MainWindow) {
    connect_background(window);
    let ui = window.global::<Ui>();
    ui.on_key(|text, repeat, control, alt| with(|app| app.key(&text, repeat, control, alt)));
    ui.on_dock_click(|index| {
        with(|app| {
            if let Some(screen) = DOCK.get(index as usize) {
                app.open_root(*screen);
            }
        });
    });
    ui.on_rest_pointer(|| with(App::rest_pointer));
    ui.on_hover(|zone, row, col| {
        with(|app| {
            app.stir();
            app.hover(zone as usize, row as usize, col as usize);
        });
    });
    ui.on_click(|zone, row, col| {
        with(|app| {
            app.stir();
            app.click(zone as usize, row as usize, col as usize);
        });
    });
    ui.on_recap_close(|| with(|app| app.recap_press(Press::Back)));
    ui.on_wheel(|x, y| {
        with(|app| {
            app.stir();
            app.wheel(x, y);
        });
    });
    ui.on_back(|| with(|app| app.press(Press::Back, false)));
    ui.on_edited(|text| with(|app| app.typed_in_bar(text.into())));
    #[cfg(not(target_os = "android"))]
    {
        crate::playback::bar::connect(window);
        ui.on_seek(|share| with(|app| app.seek_to_share(f64::from(share))));
        // A finger's tap also moves the pointer, and then says itself what it wants.
        ui.on_pointer_moved(|| {
            with(|app| {
                if !app.ui(|ui| ui.get_fingers()).unwrap_or(false) {
                    app.by_keys(false);
                    app.show_controls();
                }
            });
        });
    }
    ui.on_resized(|| {
        with(|app| {
            #[cfg(any(windows, target_os = "macos"))]
            app.place_site();
            if !app.tv {
                return;
            }
            if matches!(app.screen, Screen::Search | Screen::Library | Screen::Folder) {
                let columns = app.columns() as i32;
                app.ui(|ui| ui.set_grid_columns(columns));
            }
            app.load_visible();
        });
    });
}

/// Moves `value` by one within `count`, and says whether it moved.
pub fn step(value: &mut usize, forward: bool, count: usize) -> bool {
    let next = if forward { *value + 1 } else { value.wrapping_sub(1) };
    let moved = next < count;
    if moved {
        *value = next;
    }
    moved
}

/// The scroll that keeps `focus` inside a window of `shown` items.
pub fn follow(scroll: usize, focus: usize, shown: usize) -> usize {
    scroll.clamp((focus + 1).saturating_sub(shown), focus)
}

impl App {
    /// The background answers to a press of the remote or the keyboard.
    fn feel(&self, press: Press) {
        match press {
            Press::Up => hands::nudge(0.0, 1.0),
            Press::Down => hands::nudge(0.0, -1.0),
            Press::Left => hands::nudge(-1.0, 0.0),
            Press::Right => hands::nudge(1.0, 0.0),
            Press::Ok => {
                self.ui(|ui| ui.set_pulse(ui.get_pulse().wrapping_add(1)));
                if let Some(window) = self.window.upgrade() {
                    hands::press(window_size(&window));
                }
            }
            Press::Back => {}
        }
    }

    fn key(&mut self, text: &SharedString, repeat: bool, control: bool, alt: bool) -> bool {
        let is = |key: Key| *text == SharedString::from(key);
        self.wake_up();
        if self.stir() {
            return true;
        }
        // The TV's remote sends more of these by itself (tv_window.rs).
        let remote = [
            (Key::Menu, Remote::Hold),
            (Key::PageUp, Remote::Page(false)),
            (Key::PageDown, Remote::Page(true)),
            (Key::Home, Remote::Skip(false)),
            (Key::End, Remote::Skip(true)),
            (Key::F2, Remote::Play),
            (Key::F3, Remote::Search),
        ];
        let remote = remote.into_iter().find_map(|(key, remote)| (self.tv && is(key)).then_some(remote));
        if let Some(remote) = remote {
            if !(repeat && remote == Remote::Hold) {
                self.remote(remote);
            }
            return true;
        }
        if is(Key::F11) {
            self.toggle_fullscreen();
            return true;
        }
        // Shortcuts such as Ctrl+V belong to the text field or the system.
        if control || alt {
            return !self.tv && self.desk_key(text, control, alt);
        }
        let searching = !self.tv && self.ui(|ui| ui.get_searching()).unwrap_or(false);
        let typing = self.in_a_text_field();
        let press = [
            (Key::UpArrow, Press::Up),
            (Key::DownArrow, Press::Down),
            (Key::LeftArrow, Press::Left),
            (Key::RightArrow, Press::Right),
            (Key::Return, Press::Ok),
            (Key::Escape, Press::Back),
            (Key::Back, Press::Back),
        ]
        .into_iter()
        .find_map(|(key, press)| is(key).then_some(press));
        if let Some(press) = press {
            self.feel(press);
            if self.menu.is_some() {
                self.menu_press(press);
                return true;
            }
            if !self.tv {
                self.by_keys(true);
            }
            if searching {
                if matches!(press, Press::Left | Press::Right) {
                    return false;
                }
                self.leave_search_field();
                if press != Press::Back && self.screen == Screen::Live {
                    self.zone = self.channel_zone();
                    self.live_press(Press::Up);
                    self.dock_focused = false;
                    self.show_focus();
                    return true;
                }
                if press != Press::Back && self.screen == Screen::Music {
                    (self.zone, self.col) = (0, 0);
                    self.press(Press::Down, false);
                    return true;
                }
                if press == Press::Back || self.screen != Screen::Search {
                    return true;
                }
                #[cfg(not(target_os = "android"))]
                if self.asking.on {
                    (self.zone, self.row, self.col) = (0, 0, 0);
                    match press {
                        Press::Ok => self.ask_typed(),
                        _ => drop(self.asking_press(press)),
                    }
                    self.show_focus();
                    return true;
                }
                if !self.grid.is_empty() {
                    (self.zone, self.row, self.col) = (1, 0, 0);
                }
                self.show_focus();
                return true;
            }
            // The arrows move the text cursor until it reaches the start.
            let has_text = typing
                && !self
                    .ui(|ui| match self.screen {
                        Screen::Search => ui.get_query(),
                        Screen::Addons => ui.get_addon_url(),
                        _ => ui.get_field_text(),
                    })
                    .unwrap_or_default()
                    .is_empty();
            if has_text && matches!(press, Press::Left | Press::Right) {
                return false;
            }
            if is(Key::Return) && self.typing_key && !self.tv {
                self.close_field(true);
                self.show_setting_rows();
                self.show_focus();
                return true;
            }
            self.press(press, repeat);
            return true;
        }
        if self.screen == Screen::Player {
            return self.player_key(text, repeat);
        }
        if typing || searching {
            return false;
        }
        if self.screen == Screen::Account && self.typing_key {
            return self.type_pin(if is(Key::Backspace) { "Del" } else { text });
        }
        // Typing over the list of streams searches it.
        if self.screen == Screen::Details && self.sheet.is_some() {
            let mut letters = text.chars();
            let one = letters.next().filter(|_| letters.next().is_none());
            if is(Key::Backspace) {
                if self.sheet_type(|query| query.truncate(query.char_indices().next_back().map_or(0, |(at, _)| at))) {
                    return true;
                }
            } else if let Some(one) = one.filter(|one| !one.is_control() && (*one as u32) < 0xF700) {
                self.sheet_type(|query| query.push(one));
                return true;
            }
        }
        // A keyboard connected to the TV types straight into the field.
        if self.tv && !self.dock_focused {
            let mut characters = text.chars();
            let one = characters.next().filter(|_| characters.next().is_none());
            if is(Key::Backspace) {
                return self.type_key("Del");
            }
            if let Some(character) = one.filter(|character| !character.is_control() && (*character as u32) < 0xF700) {
                return self.type_key(&character.to_string());
            }
        }
        if is(Key::Backspace) && self.screen != Screen::Splash {
            self.press(Press::Back, repeat);
            return true;
        }
        if text == " " && !self.tv && self.has_music() {
            self.toggle_music();
            return true;
        }
        if text == "/" && self.sheet.is_none() && self.screen != Screen::Account {
            if self.tv {
                self.open_root(Screen::Search);
            } else {
                self.focus_search();
            }
            return true;
        }
        let mut letters = text.chars();
        if let (false, Some(letter), None) = (self.tv, letters.next(), letters.next())
            && !letter.is_control()
            && (letter as u32) < 0xF700
        {
            return self.typed_nowhere(letter);
        }
        false
    }

    pub fn type_key(&mut self, key: &str) -> bool {
        if key == crate::remote::SPEAK {
            self.listen();
            return true;
        }
        let edit = |mut text: String| {
            match key {
                "Space" => text.push(' '),
                "Del" => drop(text.pop()),
                "Clear" => text.clear(),
                key => text.push_str(key),
            }
            text
        };
        match self.screen {
            Screen::Search => {
                let text = edit(self.query.clone());
                self.search(text);
                true
            }
            Screen::Music if self.music_search_open() => {
                let text = edit(self.music.query.clone());
                self.search_music(text);
                true
            }
            Screen::Addons => {
                self.ui(|ui| ui.set_addon_url(edit(ui.get_addon_url().into()).into()));
                true
            }
            Screen::Settings if self.typing_key => {
                if key == "ABC" {
                    self.capitals = !self.capitals;
                    let shown = CODE_KEYS.iter().map(|key| match *key {
                        "ABC" if self.capitals => "abc".to_owned(),
                        letter if self.capitals && letter.len() == 1 => letter.to_uppercase(),
                        key => key.to_owned(),
                    });
                    let shown: Vec<String> = shown.collect();
                    self.ui(|ui| ui.set_keys(crate::app::texts(shown.iter().map(String::as_str))));
                    return true;
                }
                let key = if self.capitals && key.len() == 1 { key.to_uppercase() } else { key.to_owned() };
                let edit = |mut text: String| {
                    if key == "Del" {
                        text.pop();
                    } else {
                        text.push_str(&key);
                    }
                    text
                };
                self.ui(|ui| ui.set_field_text(edit(ui.get_field_text().into()).into()));
                true
            }
            Screen::Friends => {
                self.type_for_friends(if key == " " { "Space" } else { key });
                true
            }
            Screen::Party => {
                self.type_in_party(if key == " " { "Space" } else { key });
                true
            }
            _ => false,
        }
    }

    pub fn press(&mut self, press: Press, repeat: bool) {
        // Holding a button moves, but never opens or closes more than one thing.
        if repeat && matches!(press, Press::Ok | Press::Back) {
            return;
        }
        match self.screen {
            Screen::Splash => return self.leave_splash(),
            Screen::Player => return self.player_press(press, repeat),
            #[cfg(not(target_os = "android"))]
            Screen::Wall => return self.wall_press(press),
            #[cfg(target_os = "android")]
            Screen::Wall => {}
            #[cfg(any(windows, target_os = "macos"))]
            Screen::Site => return self.site_press(press),
            #[cfg(not(any(windows, target_os = "macos")))]
            Screen::Site => {}
            Screen::Details if self.recap_open => return self.recap_press(press),
            Screen::Details if self.sheet.is_some() => return self.sheet_press(press),
            Screen::Details => self.details_press(press),
            _ if self.dock_focused => return self.dock_press(press),
            Screen::Settings if self.typing_key => self.field_press(press),
            Screen::Account => self.account_press(press),
            Screen::Party => {
                self.party_press(press);
                if self.screen != Screen::Party {
                    return;
                }
            }
            Screen::Friends => {
                self.friends_press(press);
                if self.screen != Screen::Friends {
                    return;
                }
            }
            Screen::Song => return self.now_playing_press(press),
            Screen::Music => {
                self.music_press(press);
                if self.screen != Screen::Music {
                    return;
                }
            }
            _ if press == Press::Back => self.leave(),
            Screen::Home => self.home_press(press),
            Screen::Search | Screen::Library | Screen::Folder => self.grid_press(press),
            Screen::Live => self.live_press(press),
            Screen::Addons => self.addons_press(press),
            Screen::Downloads => self.downloads_press(press),
            Screen::Settings => self.settings_press(press),
            Screen::Themes => self.themes_press(press),
            Screen::Welcome => match press {
                Press::Left | Press::Right => {
                    step(&mut self.col, press == Press::Right, 3);
                }
                Press::Ok => return self.choose_welcome(),
                _ => {}
            },
        }
        self.show_focus();
    }

    fn dock_press(&mut self, press: Press) {
        // On top of the screen it is moved through sideways, and left downwards.
        let press = match (self.theme().side_nav(), press) {
            (false, Press::Left) => Press::Up,
            (false, Press::Right) => Press::Down,
            (false, Press::Up) => Press::Left,
            (false, Press::Down) => Press::Right,
            (_, press) => press,
        };
        match press {
            Press::Up | Press::Down => {
                step(&mut self.dock_index, press == Press::Down, DOCK.len());
            }
            Press::Ok => return self.open_root(DOCK[self.dock_index]),
            Press::Right => self.dock_focused = false,
            Press::Back if self.screen != Screen::Home => return self.open_root(Screen::Home),
            Press::Back => {
                // Back on Home's dock leaves the app, as Android TV expects. Desktops have a window button.
                if self.tv {
                    self.leave_app();
                }
            }
            Press::Left => {}
        }
        self.show_focus();
    }

    /// Leaves the content for the navigation, if that lies in this direction.
    pub fn press_from_dock(&mut self, press: Press) {
        let there = if self.theme().side_nav() { Press::Left } else { Press::Up };
        if press == there && self.screen != Screen::Folder {
            self.enter_dock();
        }
    }

    fn enter_dock(&mut self) {
        self.dock_focused = true;
        self.dock_index = DOCK.iter().position(|screen| *screen == self.screen).unwrap_or(0);
    }

    pub fn leave(&mut self) {
        if !self.trail.is_empty() {
            self.step_back();
        } else if self.back_to_start() {
            self.show_focus();
        } else if self.screen == Screen::Home && (self.row, self.col) != (0, 0) {
            // First back to the top, then to the dock.
            if let Some(shelf) = self.shelves.get_mut(0) {
                (shelf.col, shelf.scroll) = (0, 0);
            }
            (self.row, self.col) = (0, 0);
            self.home_moved();
        } else {
            self.enter_dock();
        }
    }

    fn home_press(&mut self, press: Press) {
        if self.zone == 5 {
            match press {
                Press::Left | Press::Right => {
                    if !step(&mut self.col, press == Press::Right, 2) {
                        self.press_from_dock(press);
                    }
                }
                Press::Down if !self.shelves.is_empty() => {
                    (self.zone, self.row, self.col) = (0, 0, self.shelves[0].col)
                }
                Press::Up => self.press_from_dock(press),
                Press::Ok => drop(self.desk_click(5, self.col)),
                _ => {}
            }
            return;
        }
        if press == Press::Up && self.row == 0 && !self.tv && !self.picks.is_empty() {
            (self.zone, self.col) = (5, 0);
            return;
        }
        let Some(count) = self.shelves.get(self.row).map(|shelf| shelf.items.len()) else {
            if press == Press::Ok {
                return self.open_root(Screen::Addons);
            }
            return self.press_from_dock(press);
        };
        self.touched = true;
        match press {
            Press::Left | Press::Right => {
                if !step(&mut self.col, press == Press::Right, count) {
                    return self.press_from_dock(press);
                }
            }
            Press::Up | Press::Down => {
                if !step(&mut self.row, press == Press::Down, self.shelves.len()) {
                    return self.press_from_dock(press);
                }
                self.col = self.shelves[self.row].col;
            }
            Press::Ok => return self.open_card(),
            Press::Back => {}
        }
        self.home_moved();
    }

    fn home_moved(&mut self) {
        let shown = self.shelf_fit(self.row);
        let col = self.col;
        if let Some(shelf) = self.shelves.get_mut(self.row) {
            shelf.col = col;
            shelf.scroll = follow(shelf.scroll, col, shown);
        }
        self.home_row = self.row;
        self.shelf_scroll = self.row;
        self.scroll_home();
        self.hero_from_focus();
    }

    fn shelf_fit(&self, row: usize) -> usize {
        self.shelves.get(row).map_or(1, |shelf| self.fit(self.theme().left(), shelf.step()))
    }

    fn open_card(&mut self) {
        if let Some(item) = self.shelves.get(self.row).and_then(|shelf| shelf.items.get(self.col)).cloned() {
            self.open_item(item);
        }
    }

    fn grid_press(&mut self, press: Press) {
        if self.picking() && self.zone > 0 {
            return self.picker_press(press);
        }
        #[cfg(not(target_os = "android"))]
        if self.screen == Screen::Search && !self.tv && self.asking_press(press) {
            return;
        }
        let columns = self.columns();
        let keyboard = self.screen == Screen::Search && self.tv;
        let recent =
            if self.screen == Screen::Search && self.query.is_empty() { self.store.data.recent.len() } else { 0 };
        let tabs = match self.screen {
            Screen::Library => self.library_pages().len(),
            Screen::Folder => self.folder.as_ref().map_or(0, |folder| folder.lists.len()),
            _ => 0,
        };
        let above = |app: &mut Self| {
            if recent > 0 {
                (app.zone, app.row, app.col) = (2, 0, 0);
            } else if app.screen == Screen::Search && !keyboard {
                app.above_search();
            } else if tabs > 1 {
                let tab = if app.screen == Screen::Library {
                    app.library_tab
                } else {
                    app.folder.as_ref().map_or(0, |folder| folder.tab)
                };
                (app.zone, app.row, app.col) = (0, 0, tab);
            } else {
                app.press_from_dock(Press::Up);
            }
        };
        let into_grid = |app: &mut Self| {
            if app.picking() {
                (app.zone, app.row, app.col) = (1, 0, 0);
            } else if app.zone != ideas::ZONE && !app.ideas.titles.is_empty() {
                (app.zone, app.row, app.col) = (ideas::ZONE, 0, 0);
            } else if !app.grid.is_empty() {
                (app.zone, app.row, app.col) = (1, app.grid_scroll, 0);
            }
        };
        if self.zone == ideas::ZONE {
            if self.ideas_press(press) {
                return;
            }
            return match press {
                Press::Down => into_grid(self),
                Press::Up => above(self),
                Press::Left if keyboard => (self.zone, self.row, self.col) = (0, 0, SEARCH_COLUMNS - 1),
                _ => self.press_from_dock(press),
            };
        }
        if self.zone == 1 {
            let index = self.row * columns + self.col;
            match press {
                Press::Left => {
                    if self.col > 0 {
                        self.col -= 1;
                    } else if keyboard {
                        (self.zone, self.row, self.col) = (0, 0, SEARCH_COLUMNS - 1);
                    } else {
                        self.press_from_dock(press);
                    }
                }
                Press::Right if self.col + 1 < columns && index + 1 < self.grid.len() => self.col += 1,
                Press::Down if (self.row + 1) * columns < self.grid.len() => {
                    self.row += 1;
                    self.col = self.col.min(self.grid.len() - 1 - self.row * columns);
                }
                Press::Up if self.row > 0 => self.row -= 1,
                Press::Up if !self.ideas.titles.is_empty() => (self.zone, self.row, self.col) = (ideas::ZONE, 0, 0),
                Press::Up => above(self),
                Press::Ok => {
                    if let Some(item) = self.grid.get(index).cloned() {
                        if self.screen == Screen::Search && item.title().is_some() {
                            self.store.data.remember_search(&self.query);
                            self.store.save();
                        }
                        self.open_item(item);
                    }
                    return;
                }
                _ => {}
            }
            if self.zone == 1 {
                self.grid_moved();
            }
            return;
        }
        if self.zone == 2 {
            match press {
                Press::Left if self.col == 0 && keyboard => {
                    (self.zone, self.row, self.col) = (0, 0, SEARCH_COLUMNS - 1)
                }
                Press::Left | Press::Right => {
                    if !step(&mut self.col, press == Press::Right, recent) {
                        self.press_from_dock(press);
                    }
                }
                Press::Down => into_grid(self),
                Press::Up if keyboard => self.press_from_dock(press),
                Press::Up => self.above_search(),
                Press::Ok => {
                    if let Some(query) = self.store.data.recent.get(self.col).cloned() {
                        (self.zone, self.row, self.col) = (if keyboard { 1 } else { 0 }, 0, 0);
                        self.search(query);
                    }
                }
                Press::Back => {}
            }
            return;
        }
        let from_field =
            |app: &mut Self| if recent > 0 { (app.zone, app.row, app.col) = (2, 0, 0) } else { into_grid(app) };
        match self.screen {
            Screen::Search if keyboard => {
                let keys: Vec<&str> = self.search_keys().collect();
                let rows = keys.len().div_ceil(SEARCH_COLUMNS);
                match press {
                    Press::Ok => {
                        if let Some(key) = keys.get(self.row * SEARCH_COLUMNS + self.col) {
                            self.type_key(key);
                        }
                    }
                    Press::Right
                        if self.row * SEARCH_COLUMNS + self.col + 1 >= keys.len() || self.col + 1 == SEARCH_COLUMNS =>
                    {
                        from_field(self)
                    }
                    Press::Left if self.col == 0 => self.press_from_dock(press),
                    Press::Up if self.row == 0 => self.press_from_dock(press),
                    _ => self.keyboard_move(press, SEARCH_COLUMNS, rows, keys.len()),
                }
            }
            Screen::Search => match press {
                Press::Down | Press::Ok => from_field(self),
                _ => self.press_from_dock(press),
            },
            _ => match press {
                Press::Left | Press::Right => {
                    if step(&mut self.col, press == Press::Right, tabs) {
                        self.pick_tab();
                    } else {
                        self.press_from_dock(press);
                    }
                }
                Press::Ok => self.pick_tab(),
                Press::Down => into_grid(self),
                _ => self.press_from_dock(press),
            },
        }
    }

    /// What is above the page of Search: the button for AI search where there is one, or the field.
    fn above_search(&mut self) {
        #[cfg(not(target_os = "android"))]
        if self.asking.offered {
            (self.zone, self.row, self.col) = (crate::asking::SWITCH, 0, 0);
            return;
        }
        self.focus_search();
    }

    fn pick_tab(&mut self) {
        if self.screen == Screen::Folder {
            self.pick_folder_tab(self.col);
        } else if self.library_tab != self.col {
            self.library_tab = self.col;
            self.show_library();
        }
    }

    pub fn keyboard_move(&mut self, press: Press, columns: usize, rows: usize, count: usize) {
        match press {
            Press::Left | Press::Right => {
                step(&mut self.col, press == Press::Right, columns);
            }
            Press::Up | Press::Down => {
                step(&mut self.row, press == Press::Down, rows);
            }
            _ => {}
        }
        self.col = self.col.min(count - 1 - self.row * columns);
    }

    pub fn grid_moved(&mut self) {
        // One row of posters and most of the next fit under the heading.
        self.grid_scroll = follow(self.grid_scroll, self.row, 2);
        let scroll = self.grid_scroll as i32;
        self.ui(|ui| ui.set_grid_scroll(scroll));
        let columns = self.columns();
        if let Some(title) = self.grid.get(self.row * columns + self.col).and_then(|item| item.title()).cloned() {
            self.scene_of(Some(&title), true);
        }
        if self.screen == Screen::Folder && (self.row + 4) * columns >= self.grid.len() {
            self.load_more();
        }
    }

    fn details_press(&mut self, press: Press) {
        if press == Press::Back {
            return self.step_back();
        }
        let seasons = self.details.as_ref().map_or(0, |details| details.seasons().len());
        let (cast, similar) =
            self.details.as_ref().map_or((0, 0), |details| (details.cast.len(), details.similar.len()));
        match (self.zone, press) {
            (_, Press::Up | Press::Down) => {
                // The parts of the page that are there, from top to bottom.
                let parts =
                    [(0, true), (1, seasons > 1), (2, !self.episodes.is_empty()), (3, cast > 0), (4, similar > 0)];
                let there = |(zone, there): &(usize, bool)| {
                    *there && if press == Press::Down { *zone > self.zone } else { *zone < self.zone }
                };
                let next = if press == Press::Down {
                    parts.iter().find(|part| there(part))
                } else {
                    parts.iter().rfind(|part| there(part))
                };
                match next.map(|(zone, _)| *zone) {
                    Some(1) => (self.zone, self.col) = (1, self.season),
                    Some(2) if press == Press::Down => self.enter_episodes(),
                    Some(2) => (self.zone, self.col) = (2, self.episode_scroll),
                    Some(3) => (self.zone, self.col) = (3, self.cast_scroll),
                    Some(4) => (self.zone, self.col) = (4, self.similar_scroll),
                    Some(zone) => (self.zone, self.col) = (zone, 0),
                    None => {}
                }
                self.scroll_page();
            }
            (0, Press::Left | Press::Right) => {
                step(&mut self.col, press == Press::Right, self.actions.len());
            }
            (0, Press::Ok) => self.act(),
            (1, Press::Left | Press::Right) => {
                if step(&mut self.col, press == Press::Right, seasons) {
                    self.pick_season(self.col);
                }
            }
            (1, Press::Ok) => self.enter_episodes(),
            (2, Press::Left | Press::Right) => {
                if step(&mut self.col, press == Press::Right, self.episodes.len()) {
                    self.episode_scroll = follow(self.episode_scroll, self.col, self.episodes_fit());
                    let scroll = self.episode_scroll as i32;
                    self.ui(|ui| ui.set_episode_scroll(scroll));
                }
            }
            (2, Press::Ok) => {
                if let Some(episode) = self.episodes.get(self.col).cloned() {
                    self.open_sheet(Some(episode), false);
                }
            }
            (3, Press::Left | Press::Right) => {
                step(&mut self.col, press == Press::Right, cast);
                self.cast_scroll = follow(self.cast_scroll, self.col, self.cast_fit());
                let scroll = self.cast_scroll as i32;
                self.ui(|ui| ui.set_cast_scroll(scroll));
            }
            (3, Press::Ok) => self.open_person(),
            (4, Press::Left | Press::Right) => {
                step(&mut self.col, press == Press::Right, similar);
                self.similar_scroll = follow(self.similar_scroll, self.col, self.similar_fit());
                let scroll = self.similar_scroll as i32;
                self.ui(|ui| ui.set_similar_scroll(scroll));
            }
            (4, Press::Ok) => {
                let title = self.details.as_ref().and_then(|details| details.similar.get(self.col)).cloned();
                if let Some(title) = title {
                    self.open_title(title);
                }
            }
            _ => {}
        }
    }

    fn enter_episodes(&mut self) {
        let resume =
            self.details.as_ref().and_then(|details| self.resume_episode(details)).map(|episode| episode.id.clone());
        let at = self.episodes.iter().position(|episode| Some(&episode.id) == resume.as_ref()).unwrap_or(0);
        (self.zone, self.col) = (2, at.max(self.episode_scroll));
    }

    fn pick_season(&mut self, season: usize) {
        self.season = season;
        self.season_scroll = follow(self.season_scroll, season, self.fit(72.0, 124.0));
        let scroll = self.season_scroll as i32;
        self.ui(|ui| ui.set_season_scroll(scroll));
        self.show_season(false);
    }

    fn addons_press(&mut self, press: Press) {
        let count = self.addon_count();
        match (self.zone, press) {
            (0, Press::Up | Press::Down) => {
                if !step(&mut self.row, press == Press::Down, count) {
                    self.press_from_dock(press);
                }
                self.addon_moved();
            }
            (0, Press::Left) if self.col == 0 => self.press_from_dock(press),
            (0, Press::Right) if self.col == 2 => (self.zone, self.col) = (1, 0),
            (0, Press::Left | Press::Right) => {
                step(&mut self.col, press == Press::Right, 3);
            }
            (0, Press::Ok) => self.change_addon(),
            (1, Press::Down) if self.col == 0 => self.col = 1,
            (1, Press::Down) if self.tv => (self.zone, self.row, self.col) = (2, 0, 0),
            (1, Press::Up) if self.col == 0 => self.press_from_dock(press),
            (1, Press::Up) => self.col = 0,
            (1, Press::Left) if self.col == 2 => self.col = 1,
            (1, Press::Left) if count > 0 => (self.zone, self.row, self.col) = (0, self.addon_scroll, 2),
            (1, Press::Left) => self.press_from_dock(press),
            (1, Press::Ok) if self.col == 0 && self.tv => (self.zone, self.row, self.col) = (2, 1, 0),
            (1, Press::Right) if self.col == 1 && !self.tv => self.col = 2,
            (1, Press::Ok) if self.col == 2 => {
                // The page for phones has the fields for a TV provider's login too.
                match self.setup.as_ref().map(crate::setup::Setup::link) {
                    Some(link) => crate::playback::open_outside(&link),
                    None => self.toast("Connect this computer to a network first"),
                }
            }
            (1, Press::Ok) => {
                let link = self.ui(|ui| ui.get_addon_url()).unwrap_or_default();
                self.install(link.into(), None);
            }
            (2, Press::Up) if self.row == 0 => (self.zone, self.col) = (1, 1),
            (2, Press::Left) if self.col == 0 => {
                (self.zone, self.row, self.col) = if count > 0 { (0, self.addon_scroll, 2) } else { (1, 0, 0) }
            }
            (2, Press::Ok) => {
                if let Some(key) = LINK_KEYS.get(self.row * LINK_COLUMNS + self.col) {
                    self.type_key(key);
                }
            }
            (2, _) => self.keyboard_move(press, LINK_COLUMNS, LINK_KEYS.len().div_ceil(LINK_COLUMNS), LINK_KEYS.len()),
            _ => {}
        }
    }

    pub fn addon_moved(&mut self) {
        let shown = ((self.height() - 150.0) / 96.0) as usize;
        self.addon_scroll = follow(self.addon_scroll, self.row, shown.max(1));
        let scroll = self.addon_scroll as i32;
        self.ui(|ui| ui.set_addon_scroll(scroll));
        self.confirm = false;
    }

    fn settings_press(&mut self, press: Press) {
        match (self.zone, press) {
            (0, Press::Up | Press::Down) => {
                if step(&mut self.row, press == Press::Down, settings::SECTIONS.len()) {
                    self.show_section(self.row);
                } else {
                    self.press_from_dock(press);
                }
                return;
            }
            (0, Press::Left) => return self.press_from_dock(press),
            (0, Press::Right | Press::Ok) => {
                if !self.settings.is_empty() {
                    (self.zone, self.row) = (1, 0);
                }
            }
            (_, Press::Up | Press::Down) => {
                step(&mut self.row, press == Press::Down, self.settings.len());
                self.confirm = false;
                self.follow_setting();
            }
            (_, Press::Left | Press::Right | Press::Ok) => {
                let choices = self.settings.get(self.row).is_some_and(|setting| settings::has_choices(*setting));
                if press == Press::Left && !choices {
                    (self.zone, self.row) = (0, self.section);
                } else if press == Press::Ok && choices && self.tv {
                    // Going through all choices one by one takes long with a remote.
                    return self.open_choices(0.0, 0.0);
                } else if press == Press::Ok || choices {
                    self.use_setting(press != Press::Left);
                    // It may have opened another screen, or a field.
                    if self.screen != Screen::Settings {
                        return;
                    }
                }
            }
            _ => {}
        }
        self.show_setting_rows();
    }

    fn follow_setting(&mut self) {
        let shown = ((self.height() - self.theme().heading() - 144.0) / 74.0) as usize;
        self.setting_scroll = follow(self.setting_scroll, self.row, shown.max(1));
    }

    fn field_press(&mut self, press: Press) {
        match (self.zone, press) {
            (_, Press::Back) => self.close_field(false),
            (20, Press::Left | Press::Right) => {
                step(&mut self.col, press == Press::Right, 2);
            }
            (20, Press::Ok) => {
                self.close_field(self.col == 0);
                self.show_setting_rows();
            }
            (20, Press::Down) if self.tv => (self.zone, self.row, self.col) = (21, 0, 0),
            (21, Press::Up) if self.row == 0 => (self.zone, self.col) = (20, 0),
            (21, Press::Ok) => {
                if let Some(key) = CODE_KEYS.get(self.row * CODE_COLUMNS + self.col) {
                    self.type_key(key);
                }
            }
            (21, _) => self.keyboard_move(press, CODE_COLUMNS, CODE_KEYS.len().div_ceil(CODE_COLUMNS), CODE_KEYS.len()),
            _ => {}
        }
    }

    fn themes_press(&mut self, press: Press) {
        let count = crate::look::count();
        match press {
            Press::Left | Press::Right => {
                step(&mut self.col, press == Press::Right, 4.min(count - self.row * 4));
            }
            Press::Up | Press::Down => {
                step(&mut self.row, press == Press::Down, count.div_ceil(4));
                self.col = self.col.min(count - 1 - self.row * 4);
                self.theme_scroll = follow(self.theme_scroll, self.row, 2);
                self.show_theme_place();
            }
            Press::Ok => self.pick_theme(self.row * 4 + self.col),
            Press::Back => {}
        }
    }

    /// The buttons, the profiles, and the keys for a profile's PIN.
    fn account_press(&mut self, press: Press) {
        if self.typing_key {
            match press {
                Press::Back => self.close_pin(),
                Press::Ok => {
                    if let Some(key) = PIN_KEYS.get(self.row * 3 + self.col) {
                        self.type_pin(key);
                    }
                }
                _ => self.keyboard_move(press, 3, 4, PIN_KEYS.len()),
            }
            return;
        }
        let (buttons, profiles) = self.account_parts();
        match (self.zone, press) {
            (_, Press::Back) => {
                self.stop_signing_in();
                self.step_back();
            }
            (_, Press::Left | Press::Right) => {
                step(&mut self.col, press == Press::Right, if self.zone == 0 { buttons } else { profiles });
            }
            (0, Press::Up) if profiles > 0 => (self.zone, self.row, self.col) = (1, 0, 0),
            (1, Press::Down) if buttons > 0 => (self.zone, self.row, self.col) = (0, 0, 0),
            (0, Press::Ok) => self.use_account_button(self.col),
            (_, Press::Ok) => self.pick_profile(self.col),
            _ => {}
        }
    }

    pub fn set_fullscreen(&self, on: bool) {
        // Later, because changing the window can call back into the app at once.
        let window = self.window.clone();
        let _ = slint::invoke_from_event_loop(move || {
            if let Some(window) = window.upgrade() {
                window.set_full(on);
            }
        });
    }

    pub fn toggle_fullscreen(&self) {
        if !self.tv {
            let on = self.window.upgrade().is_some_and(|window| window.get_full());
            self.set_fullscreen(!on);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn scrolling_follows_the_focus_only_at_the_edges() {
        assert_eq!(follow(0, 3, 5), 0);
        assert_eq!(follow(0, 5, 5), 1);
        assert_eq!(follow(4, 2, 5), 2);
        assert_eq!(follow(4, 6, 5), 4);
    }

    #[test]
    fn steps_stop_at_the_ends() {
        let mut at = 0;
        assert!(!step(&mut at, false, 3));
        assert!(step(&mut at, true, 3));
        assert_eq!(at, 1);
        assert!(!step(&mut at, true, 2));
        assert!(!step(&mut at, true, 0));
    }
}
