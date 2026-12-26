//! What a TV remote can do besides the four arrows, OK and Back.
//!
//! Holding OK opens a menu for what is highlighted, the play key plays it, the channel keys and fast forward jump a page,
//! and the search key opens Search, or listens there. Everything can be reached without them too.

use crate::Screen;
use crate::app::App;
use crate::input::Press;

/// The key of the TV's keyboard that listens.
pub const SPEAK: &str = "Speak";

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Remote {
    /// OK held down, or the menu key.
    Hold,
    Play,
    Search,
    /// The channel keys: a page up or down.
    Page(bool),
    /// Fast forward and rewind: a page sideways.
    Skip(bool),
}

impl App {
    pub fn remote(&mut self, key: Remote) {
        if self.stir() || self.screen == Screen::Player {
            return;
        }
        // An open menu, recap or list of streams has nothing further to offer.
        if self.menu.is_some() || self.recap_open || self.sheet.is_some() {
            return match key {
                Remote::Hold if self.menu.is_some() => self.menu_press(Press::Back),
                Remote::Hold | Remote::Play if self.menu.is_some() => self.menu_press(Press::Ok),
                Remote::Hold | Remote::Play => self.press(Press::Ok, false),
                Remote::Page(down) => self.jump(if down { Press::Down } else { Press::Up }, 5),
                _ => {}
            };
        }
        match key {
            Remote::Hold => {
                if !self.dock_focused {
                    self.open_menu_here();
                }
                if self.menu.is_none() {
                    self.press(Press::Ok, false);
                }
            }
            Remote::Play => self.play_here(),
            Remote::Search if self.screen == Screen::Search => self.listen(),
            Remote::Search if self.screen == Screen::Music => self.search_music_for(""),
            Remote::Search => self.open_root(Screen::Search),
            Remote::Page(down) => {
                let rows = match self.screen {
                    Screen::Music if self.zone == 1 => 1,
                    Screen::Search | Screen::Library | Screen::Folder => 2,
                    Screen::Home | Screen::Details => 1,
                    _ => 7,
                };
                self.jump(if down { Press::Down } else { Press::Up }, rows);
            }
            Remote::Skip(on) if self.screen == Screen::Song => {
                if on {
                    self.next_song()
                } else {
                    self.previous_song()
                }
            }
            Remote::Skip(on) => self.jump(if on { Press::Right } else { Press::Left }, 5),
        }
    }

    /// The menu of what is highlighted, in the middle of the screen.
    fn open_menu_here(&mut self) {
        let zone = if self.screen == Screen::Live && self.zone == 2 { 1 } else { self.zone };
        let row = if self.screen == Screen::Live { self.live.focus } else { self.row };
        self.open_menu(zone, row, self.col, 0.0, 0.0);
    }

    /// Plays what is highlighted without opening its page first.
    fn play_here(&mut self) {
        if self.dock_focused || self.screen == Screen::Song {
            return self.toggle_music();
        }
        match (self.screen, self.zone) {
            (Screen::Music, _) => {
                if !self.play_tune_here() {
                    self.toggle_music();
                }
            }
            (Screen::Live, 1 | 2) | (Screen::Details, 2) | (Screen::Downloads, _) => self.press(Press::Ok, false),
            (Screen::Details, 0..=3) => self.play_title(false),
            _ => {
                if let Some(title) = self.title_at(self.zone, self.row, self.col) {
                    self.play_now(title);
                } else {
                    self.toggle_music();
                }
            }
        }
    }

    /// Several steps at once, which end where this part of the screen does.
    fn jump(&mut self, press: Press, steps: usize) {
        for _ in 0..steps {
            let edge = match press {
                Press::Left => self.col == 0,
                Press::Up => self.row == 0 && self.sheet.is_none() && self.screen != Screen::Details,
                _ => false,
            };
            let before = (self.zone, self.row, self.col);
            if edge || self.dock_focused {
                break;
            }
            self.press(press, true);
            if before == (self.zone, self.row, self.col) || before.0 != self.zone {
                break;
            }
        }
    }

    /// Back goes to the start of a long list first. True when it did.
    pub fn back_to_start(&mut self) -> bool {
        if !self.tv {
            return false;
        }
        match (self.screen, self.zone) {
            (Screen::Settings, 1) => (self.zone, self.row) = (0, self.section),
            (Screen::Search | Screen::Library, 1) if self.row > 0 => {
                (self.row, self.col) = (0, 0);
                self.grid_moved();
            }
            (Screen::Live, 1 | 2) => return self.back_to_groups(),
            _ => return false,
        }
        true
    }

    /// Lets Android's own screen listen. What was said comes back as a search.
    pub fn listen(&mut self) {
        #[cfg(target_os = "android")]
        crate::android::listen();
    }

    /// Searches for what was said, and goes to the first result.
    #[cfg(target_os = "android")]
    pub fn heard(&mut self, words: String) {
        if self.screen == Screen::Music {
            return self.search_music_for(&words);
        }
        if self.screen != Screen::Search {
            self.open_root(Screen::Search);
        }
        self.search(words);
        (self.zone, self.row, self.col) = (1, 0, 0);
        self.show_focus();
    }

    /// The keys of the TV's keyboard. Only some TVs can listen.
    pub fn search_keys(&self) -> impl Iterator<Item = &'static str> + use<> {
        let speak = self.can_listen.then_some(SPEAK);
        crate::input::SEARCH_KEYS.iter().copied().chain(speak)
    }
}
