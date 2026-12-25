//! Keys, remotes and the mouse. Every screen works with four arrows, OK and Back.

use slint::platform::Key;
use slint::{ComponentHandle, SharedString};

use crate::app::{Action, App, with};
use crate::settings::{self, Setting};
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
const SEARCH_COLUMNS: usize = 6;
const LINK_COLUMNS: usize = 12;
const DOCK: [Screen; 5] = [Screen::Home, Screen::Search, Screen::Library, Screen::Addons, Screen::Settings];

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Press {
    Up,
    Down,
    Left,
    Right,
    Ok,
    Back,
}

pub fn connect(window: &MainWindow) {
    let ui = window.global::<Ui>();
    ui.on_key(|text, repeat, command| with(|app| app.key(&text, repeat, command)));
    ui.on_dock_click(|index| {
        with(|app| {
            if let Some(screen) = DOCK.get(index as usize) {
                app.open(*screen);
            }
        });
    });
    ui.on_hover(|zone, row, col| with(|app| app.hover(zone as usize, row as usize, col as usize)));
    ui.on_click(|zone, row, col| with(|app| app.click(zone as usize, row as usize, col as usize)));
    ui.on_wheel(|x, y| with(|app| app.wheel(x, y)));
    ui.on_back(|| with(|app| app.press(Press::Back, false)));
    ui.on_edited(|text| with(|app| app.search(text.into())));
    ui.on_resized(|| {
        with(|app| {
            if matches!(app.screen, Screen::Search | Screen::Library) {
                let columns = app.columns() as i32;
                app.ui(|ui| ui.set_grid_columns(columns));
            }
            app.load_visible();
        });
    });
}

/// Moves `value` by one within `count`, and says whether it moved.
fn step(value: &mut usize, forward: bool, count: usize) -> bool {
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
    fn key(&mut self, text: &SharedString, repeat: bool, command: bool) -> bool {
        let is = |key: Key| *text == SharedString::from(key);
        if is(Key::F11) {
            self.toggle_fullscreen();
            return true;
        }
        // Shortcuts such as Ctrl+V belong to the text field or the system.
        if command {
            return false;
        }
        let typing = self.ui(|ui| ui.get_typing()).unwrap_or(false);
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
            // The arrows move the text cursor until it reaches the start.
            let has_text = typing
                && !self
                    .ui(|ui| if self.screen == Screen::Search { ui.get_query() } else { ui.get_addon_url() })
                    .unwrap_or_default()
                    .is_empty();
            if has_text && matches!(press, Press::Left | Press::Right) {
                return false;
            }
            self.press(press, repeat);
            return true;
        }
        if self.screen == Screen::Player {
            return self.player_key(text, repeat);
        }
        if typing {
            return false;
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
        if text == "/" && self.sheet.is_none() {
            self.open(Screen::Search);
            return true;
        }
        false
    }

    fn type_key(&mut self, key: &str) -> bool {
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
            Screen::Addons => {
                self.ui(|ui| ui.set_addon_url(edit(ui.get_addon_url().into()).into()));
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
            Screen::Details if self.sheet.is_some() => return self.sheet_press(press),
            Screen::Details => self.details_press(press),
            _ if self.dock_focused => return self.dock_press(press),
            _ if press == Press::Back => self.leave(),
            Screen::Home => self.home_press(press),
            Screen::Search | Screen::Library => self.grid_press(press),
            Screen::Addons => self.addons_press(press),
            Screen::Settings => self.settings_press(press),
        }
        self.show_focus();
    }

    fn dock_press(&mut self, press: Press) {
        match press {
            Press::Up | Press::Down => {
                step(&mut self.dock_index, press == Press::Down, DOCK.len());
            }
            Press::Ok => return self.open(DOCK[self.dock_index]),
            Press::Right => self.dock_focused = false,
            Press::Back if self.screen != Screen::Home => return self.open(Screen::Home),
            Press::Back => {
                // Back on Home's dock leaves the app, as Android TV expects. Desktops have a window button.
                if self.tv {
                    let _ = slint::quit_event_loop();
                }
            }
            Press::Left => {}
        }
        self.show_focus();
    }

    fn enter_dock(&mut self) {
        self.dock_focused = true;
        self.dock_index = DOCK.iter().position(|screen| *screen == self.screen).unwrap_or(0);
    }

    fn leave(&mut self) {
        if self.screen == Screen::Home && (self.row, self.col) != (0, 0) {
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
        let Some(count) = self.shelves.get(self.row).map(|shelf| shelf.items.len()) else {
            if press == Press::Left {
                self.enter_dock();
            }
            return;
        };
        self.touched = true;
        match press {
            Press::Left | Press::Right => {
                if !step(&mut self.col, press == Press::Right, count) && press == Press::Left {
                    self.enter_dock();
                    return;
                }
            }
            Press::Up | Press::Down => {
                if step(&mut self.row, press == Press::Down, self.shelves.len()) {
                    self.col = self.shelves[self.row].col;
                }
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
        self.shelf_scroll = self.row;
        self.scroll_home();
        self.hero_from_focus();
    }

    fn shelf_fit(&self, row: usize) -> usize {
        let wide = self.shelves.get(row).is_some_and(|shelf| shelf.wide());
        self.fit(128.0, if wide { 288.0 } else { 168.0 })
    }

    fn open_card(&mut self) {
        let Some(item) = self.shelves.get(self.row).and_then(|shelf| shelf.items.get(self.col)).cloned() else {
            return;
        };
        self.open_title(item.title);
    }

    fn grid_press(&mut self, press: Press) {
        let columns = self.columns();
        let keyboard = self.screen == Screen::Search && self.tv;
        if self.zone == 1 {
            let index = self.row * columns + self.col;
            match press {
                Press::Left => {
                    if self.col > 0 {
                        self.col -= 1;
                    } else if keyboard {
                        (self.zone, self.row, self.col) = (0, 0, SEARCH_COLUMNS - 1);
                    } else {
                        self.enter_dock();
                    }
                }
                Press::Right if self.col + 1 < columns && index + 1 < self.grid.len() => self.col += 1,
                Press::Down if (self.row + 1) * columns < self.grid.len() => {
                    self.row += 1;
                    self.col = self.col.min(self.grid.len() - 1 - self.row * columns);
                }
                Press::Up if self.row > 0 => self.row -= 1,
                Press::Up if !keyboard => (self.zone, self.row, self.col) = (0, 0, self.library_tab),
                Press::Ok => {
                    if let Some(title) = self.grid.get(index).cloned() {
                        self.open_title(title);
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
        let into_grid = |app: &mut Self| {
            if !app.grid.is_empty() {
                (app.zone, app.row, app.col) = (1, app.grid_scroll, 0);
            }
        };
        match self.screen {
            Screen::Search if keyboard => {
                let rows = SEARCH_KEYS.len().div_ceil(SEARCH_COLUMNS);
                match press {
                    Press::Ok => {
                        if let Some(key) = SEARCH_KEYS.get(self.row * SEARCH_COLUMNS + self.col) {
                            self.type_key(key);
                        }
                    }
                    Press::Right
                        if self.row * SEARCH_COLUMNS + self.col + 1 >= SEARCH_KEYS.len()
                            || self.col + 1 == SEARCH_COLUMNS =>
                    {
                        into_grid(self)
                    }
                    Press::Left if self.col == 0 => self.enter_dock(),
                    _ => self.keyboard_move(press, SEARCH_COLUMNS, rows, SEARCH_KEYS.len()),
                }
            }
            Screen::Search => match press {
                Press::Down | Press::Ok => into_grid(self),
                Press::Left => self.enter_dock(),
                _ => {}
            },
            _ => match press {
                Press::Left if self.col == 0 => self.enter_dock(),
                Press::Left | Press::Right => {
                    step(&mut self.col, press == Press::Right, 2);
                    self.pick_tab();
                }
                Press::Ok => self.pick_tab(),
                Press::Down => into_grid(self),
                _ => {}
            },
        }
    }

    fn pick_tab(&mut self) {
        if self.library_tab != self.col {
            self.library_tab = self.col;
            self.show_library();
        }
    }

    fn keyboard_move(&mut self, press: Press, columns: usize, rows: usize, count: usize) {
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

    fn grid_moved(&mut self) {
        // One row of posters and most of the next fit under the heading.
        self.grid_scroll = follow(self.grid_scroll, self.row, 2);
        let scroll = self.grid_scroll as i32;
        self.ui(|ui| ui.set_grid_scroll(scroll));
        if let Some(title) = self.grid.get(self.row * self.columns() + self.col).cloned() {
            self.scene_of(Some(&title), true);
        }
    }

    fn details_press(&mut self, press: Press) {
        if press == Press::Back {
            return self.close_title();
        }
        let has_seasons = self.details.as_ref().map_or(0, |details| details.seasons().len()) > 1;
        match (self.zone, press) {
            (0, Press::Left | Press::Right) => {
                step(&mut self.col, press == Press::Right, self.actions.len());
            }
            (0, Press::Ok) => match self.actions.get(self.col) {
                Some(Action::Play) => self.play_title(false),
                Some(Action::StartOver) => self.play_title(true),
                Some(Action::Save) => {
                    self.store.data.toggle_saved(&self.title);
                    self.store.save();
                    self.show_actions();
                }
                None => {}
            },
            (0, Press::Down) if has_seasons => (self.zone, self.col) = (1, self.season),
            (0 | 1, Press::Down) if !self.episodes.is_empty() => self.enter_episodes(),
            (1, Press::Up) | (2, Press::Up) if self.zone == 1 || !has_seasons => (self.zone, self.col) = (0, 0),
            (2, Press::Up) => (self.zone, self.col) = (1, self.season),
            (1, Press::Left | Press::Right) => {
                let count = self.details.as_ref().map_or(0, |details| details.seasons().len());
                if step(&mut self.col, press == Press::Right, count) {
                    self.pick_season(self.col);
                }
            }
            (1, Press::Ok) => self.enter_episodes(),
            (2, Press::Left | Press::Right) => {
                if step(&mut self.col, press == Press::Right, self.episodes.len()) {
                    self.episode_scroll = follow(self.episode_scroll, self.col, self.fit(72.0, 288.0));
                    let scroll = self.episode_scroll as i32;
                    self.ui(|ui| ui.set_episode_scroll(scroll));
                }
            }
            (2, Press::Ok) => {
                if let Some(episode) = self.episodes.get(self.col).cloned() {
                    self.open_sheet(Some(episode), false);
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
        let count = self.store.data.addons.len();
        match (self.zone, press) {
            (0, Press::Up | Press::Down) => {
                step(&mut self.row, press == Press::Down, count);
                self.addon_moved();
            }
            (0, Press::Left) if self.col == 0 => self.enter_dock(),
            (0, Press::Right) if self.col == 2 => (self.zone, self.col) = (1, 0),
            (0, Press::Left | Press::Right) => {
                step(&mut self.col, press == Press::Right, 3);
            }
            (0, Press::Ok) => self.change_addon(),
            (1, Press::Down) if self.col == 0 => self.col = 1,
            (1, Press::Down) if self.tv => (self.zone, self.row, self.col) = (2, 0, 0),
            (1, Press::Up) => self.col = 0,
            (1, Press::Left) if count > 0 => (self.zone, self.row, self.col) = (0, self.addon_scroll, 2),
            (1, Press::Left) => self.enter_dock(),
            (1, Press::Ok) if self.col == 0 && self.tv => (self.zone, self.row, self.col) = (2, 1, 0),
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

    fn addon_moved(&mut self) {
        let shown = ((self.height() - 150.0) / 96.0) as usize;
        self.addon_scroll = follow(self.addon_scroll, self.row, shown.max(1));
        let scroll = self.addon_scroll as i32;
        self.ui(|ui| ui.set_addon_scroll(scroll));
        self.confirm = false;
    }

    fn change_addon(&mut self) {
        let addons = &mut self.store.data.addons;
        if self.row >= addons.len() {
            return;
        }
        match self.col {
            0 => addons[self.row].enabled = !addons[self.row].enabled,
            1 if self.row > 0 => {
                addons.swap(self.row, self.row - 1);
                self.row -= 1;
            }
            2 if !self.confirm => {
                self.confirm = true;
                return self.toast("Press again to remove this add-on");
            }
            2 => {
                self.confirm = false;
                addons.remove(self.row);
                if addons.is_empty() {
                    (self.zone, self.row, self.col) = (1, 0, 0);
                }
            }
            _ => return,
        }
        self.store.save();
        self.reload_sources();
        self.show_addon_rows();
        self.addon_moved();
    }

    fn settings_press(&mut self, press: Press) {
        match press {
            Press::Up | Press::Down => {
                step(&mut self.row, press == Press::Down, self.settings.len());
                self.confirm = false;
                let shown = ((self.height() - 190.0) / 78.0) as usize;
                self.setting_scroll = follow(self.setting_scroll, self.row, shown.max(1));
            }
            Press::Left | Press::Right | Press::Ok => {
                let setting = self.settings[self.row];
                let choices = matches!(
                    setting,
                    Setting::MaxQuality
                        | Setting::Upscaling
                        | Setting::SubtitleSize
                        | Setting::AudioLanguage
                        | Setting::SubtitleLanguage
                );
                if press == Press::Left && !choices {
                    return self.enter_dock();
                }
                if press == Press::Right && !choices {
                    return;
                }
                if setting == Setting::ClearHistory {
                    if self.confirm {
                        self.store.data.progress.clear();
                    }
                    self.confirm = !self.confirm;
                } else {
                    settings::step(setting, &mut self.store.data.settings, press != Press::Left);
                }
                self.store.save();
                self.apply(setting);
            }
            Press::Back => {}
        }
        self.show_setting_rows();
    }

    fn apply(&mut self, setting: Setting) {
        let settings = self.store.data.settings.clone();
        match setting {
            Setting::ReduceMotion => {
                self.ui(|ui| ui.set_reduce_motion(settings.reduce_motion));
            }
            Setting::Fullscreen => self.set_fullscreen(settings.fullscreen),
            _ => {}
        }
    }

    fn set_fullscreen(&self, on: bool) {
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

    // Mouse

    fn hover(&mut self, zone: usize, row: usize, col: usize) {
        if self.sheet.is_some() && zone < 10 {
            return;
        }
        // Text fields and settings change only when clicked.
        if (self.screen == Screen::Search && zone == 0) || (self.screen == Screen::Addons && zone == 1 && col == 0) {
            return;
        }
        if !self.dock_focused && (self.zone, self.row, self.col) == (zone, row, col) {
            return;
        }
        let typing = self.ui(|ui| ui.get_typing()).unwrap_or(false);
        if typing {
            return;
        }
        self.dock_focused = false;
        self.confirm = false;
        (self.zone, self.row, self.col) = (zone, row, col);
        if self.screen == Screen::Home {
            self.touched = true;
            if let Some(shelf) = self.shelves.get_mut(row) {
                shelf.col = col;
            }
            self.hero_from_focus();
        }
        self.show_focus();
    }

    fn click(&mut self, zone: usize, row: usize, col: usize) {
        if self.screen == Screen::Player {
            return self.player_click(zone, row, col);
        }
        if self.sheet.is_some() && zone < 10 {
            return;
        }
        self.dock_focused = false;
        (self.zone, self.row, self.col) = (zone, row, col);
        match (self.screen, zone) {
            // The text fields take the focus, and need no press.
            (Screen::Search, 0) if !self.tv => self.show_focus(),
            (Screen::Addons, 1) if col == 0 && !self.tv => self.show_focus(),
            (Screen::Details, 1) => {
                self.pick_season(col);
                self.show_focus();
            }
            _ => self.press(Press::Ok, false),
        }
    }

    fn wheel(&mut self, x: f32, y: f32) {
        // Touchpads send many small steps, mice few large ones.
        self.wheel.0 -= x;
        self.wheel.1 -= y;
        let take = |sum: &mut f32| {
            let steps = (*sum / 60.0).trunc();
            *sum -= steps * 60.0;
            steps as isize
        };
        let (x, y) = (take(&mut self.wheel.0), take(&mut self.wheel.1));
        if self.screen == Screen::Player {
            return self.player_wheel(y);
        }
        let shift = |scroll: usize, by: isize, count: usize, shown: usize| {
            scroll.saturating_add_signed(by).min(count.saturating_sub(shown))
        };
        if self.sheet.is_some() {
            return self.sheet_wheel(y);
        }
        match self.screen {
            Screen::Home => {
                if x != 0 {
                    let shown = self.shelf_fit(self.row);
                    if let Some(shelf) = self.shelves.get_mut(self.row) {
                        shelf.scroll = shift(shelf.scroll, x, shelf.items.len(), shown);
                    }
                }
                if y != 0 {
                    self.shelf_scroll = shift(self.shelf_scroll, y.signum(), self.shelves.len(), 1);
                }
                if x != 0 || y != 0 {
                    self.scroll_home();
                }
            }
            Screen::Search | Screen::Library => {
                self.grid_scroll = shift(self.grid_scroll, y.signum(), self.grid.len().div_ceil(self.columns()), 1);
                let scroll = self.grid_scroll as i32;
                self.ui(|ui| ui.set_grid_scroll(scroll));
            }
            Screen::Details => {
                self.episode_scroll =
                    shift(self.episode_scroll, if x == 0 { y } else { x }, self.episodes.len(), self.fit(72.0, 288.0));
                let scroll = self.episode_scroll as i32;
                self.ui(|ui| ui.set_episode_scroll(scroll));
            }
            Screen::Addons => {
                self.addon_scroll = shift(self.addon_scroll, y, self.store.data.addons.len(), 6);
                let scroll = self.addon_scroll as i32;
                self.ui(|ui| ui.set_addon_scroll(scroll));
            }
            Screen::Settings => {
                self.setting_scroll = shift(self.setting_scroll, y, self.settings.len(), 7);
                self.show_setting_rows();
            }
            _ => {}
        }
        self.load_visible();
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
