//! The mouse, and remotes that move a pointer: what lies under it, clicks and the wheel.

use slint::Model;

use super::Press;
use crate::Screen;
use crate::app::App;

impl App {
    pub fn hover(&mut self, zone: usize, row: usize, col: usize) {
        // The desktop's cards light up by themselves, and the focus stays where the keys left it.
        if !self.tv && self.screen == Screen::Live && zone == 1 {
            return self.over_channel(row);
        }
        if self.screen == Screen::Live && zone == 6 {
            return self.guide_point(row, col, false);
        }
        #[cfg(not(target_os = "android"))]
        if self.screen == Screen::Wall {
            return self.stir_wall();
        }
        if self.screen == Screen::Site {
            return;
        }
        self.follow(zone, row, col);
        if !self.tv
            && !matches!(
                self.screen,
                Screen::Player | Screen::Account | Screen::Party | Screen::Friends | Screen::Welcome
            )
        {
            return;
        }
        if (self.sheet.is_some() && zone < 10) || (self.typing_key && zone < 20) {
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
        if typing && !self.typing_key {
            return;
        }
        self.dock_focused = false;
        self.confirm = false;
        (self.zone, self.row, self.col) = (zone, row, col);
        if self.screen == Screen::Home {
            self.touched = true;
            self.home_row = row;
            if let Some(shelf) = self.shelves.get_mut(row) {
                shelf.col = col;
            }
            self.hero_from_focus();
        }
        self.show_focus();
    }

    pub fn click(&mut self, zone: usize, row: usize, col: usize) {
        if self.screen == Screen::Player {
            return self.player_click(zone, row, col);
        }
        #[cfg(not(target_os = "android"))]
        if self.screen == Screen::Wall {
            return self.wall_click(zone, col);
        }
        #[cfg(any(windows, target_os = "macos"))]
        if self.screen == Screen::Site {
            return self.site_click(col);
        }
        if (self.sheet.is_some() && zone < 10) || (self.typing_key && zone < 20) {
            return;
        }
        if !self.tv {
            self.by_keys(false);
            if self.ui(|ui| ui.get_searching()).unwrap_or(false) {
                self.leave_search_field();
            }
            if self.desk_click(zone, col) {
                return;
            }
        }
        self.dock_focused = false;
        (self.zone, self.row, self.col) = (zone, row, col);
        match (self.screen, zone) {
            // The text fields take the focus, and need no press.
            (Screen::Addons, 1) if col == 0 && !self.tv => self.show_focus(),
            (Screen::Details, 1) => {
                self.pick_season(col);
                self.show_focus();
            }
            (Screen::Live, 4) => {
                // The star on a channel's line.
                self.zone = 1;
                if let Some((at, _)) = self.channel_at(row) {
                    self.toggle_favourite(at);
                }
            }
            (Screen::Live, 6) => {
                self.guide_point(row, col, true);
                self.show_focus();
            }
            (Screen::Live, 7) => self.guide_now(),
            (Screen::Party, zone) => self.party_click(zone),
            (Screen::Friends, zone) => self.friends_click(zone),
            (Screen::Live, 2) if col > 0 => self.press(Press::Ok, false),
            (Screen::Live, 0) => {
                self.pick_group(row);
                self.show_focus();
            }
            (Screen::Music, 0) if col < crate::music::TABS.len() => {
                self.pick_music_tab(col);
                self.show_focus();
            }
            (Screen::Settings, 0) => {
                self.show_section(row);
                self.show_focus();
            }
            _ => self.press(Press::Ok, false),
        }
    }

    pub fn wheel(&mut self, x: f32, y: f32) {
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
        if self.screen == Screen::Live && self.guide_is_open() {
            return self.guide_wheel(x, y);
        }
        if self.screen == Screen::Friends {
            return self.friends_wheel(y);
        }
        if !self.tv {
            return;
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
            Screen::Search | Screen::Library | Screen::Folder => {
                self.grid_scroll = shift(self.grid_scroll, y.signum(), self.grid.len().div_ceil(self.columns()), 1);
                let scroll = self.grid_scroll as i32;
                self.ui(|ui| ui.set_grid_scroll(scroll));
                if self.screen == Screen::Folder && (self.grid_scroll + 4) * self.columns() >= self.grid.len() {
                    self.load_more();
                }
            }
            Screen::Details => {
                // Up and down move through the page, sideways through the row with the focus.
                if y != 0 {
                    self.details_press(if y > 0 { Press::Down } else { Press::Up });
                    return self.show_focus();
                }
                let (cast, similar) =
                    self.details.as_ref().map_or((0, 0), |details| (details.cast.len(), details.similar.len()));
                match self.zone {
                    3 => self.cast_scroll = shift(self.cast_scroll, x, cast, self.cast_fit()),
                    4 => self.similar_scroll = shift(self.similar_scroll, x, similar, self.similar_fit()),
                    _ => self.episode_scroll = shift(self.episode_scroll, x, self.episodes.len(), self.episodes_fit()),
                }
                let (episode, cast, similar) =
                    (self.episode_scroll as i32, self.cast_scroll as i32, self.similar_scroll as i32);
                self.ui(|ui| {
                    ui.set_episode_scroll(episode);
                    ui.set_cast_scroll(cast);
                    ui.set_similar_scroll(similar);
                });
            }
            Screen::Music | Screen::Song => return self.music_wheel(x, y),
            Screen::Themes => {
                self.theme_scroll = shift(self.theme_scroll, y.signum(), crate::look::count().div_ceil(4), 2);
                self.show_theme_place();
            }
            Screen::Addons => {
                self.addon_scroll = shift(self.addon_scroll, y, self.addon_rows.row_count(), 6);
                let scroll = self.addon_scroll as i32;
                self.ui(|ui| ui.set_addon_scroll(scroll));
            }
            Screen::Downloads => {
                self.downloads.scroll = shift(self.downloads.scroll, y, self.downloads.list.len(), 4);
                let scroll = self.downloads.scroll as i32;
                self.ui(|ui| ui.set_download_scroll(scroll));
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
