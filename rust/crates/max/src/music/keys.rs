//! The buttons of a remote or keyboard, and the mouse, on the screens of music.
//!
//! Zones of the page: 0 tabs, 1 rows of covers, 2 buttons of an album, 3 its songs, 4 albums of an artist, 5 letters.
//! Zones of what plays: 10 buttons, 11 how far the song is, 12 the queue.

use std::time::Duration;

use slint::ComponentHandle;

use super::page::{SEARCH, TABS};
use super::play::JUMP;
use super::song::{Entry, Kind};
use crate::app::{App, model, with};
use crate::input::{Press, step};
use crate::{MainWindow, Screen, Tunes};

const KEY_COLUMNS: usize = 6;
/// The controls fade after this long without a button.
const FADES: Duration = Duration::from_secs(14);

/// The buttons for what plays. `Tunes` in music-state.slint knows them by these numbers.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Tool {
    Shuffle = 0,
    Previous,
    Play,
    Next,
    Repeat,
    Save,
    Queue,
    Sleep,
    Speed,
    More,
    Full,
    Mute,
    Stop,
    Back,
    On,
    Lyrics,
}

const ALL: [Tool; 16] = [
    Tool::Shuffle,
    Tool::Previous,
    Tool::Play,
    Tool::Next,
    Tool::Repeat,
    Tool::Save,
    Tool::Queue,
    Tool::Sleep,
    Tool::Speed,
    Tool::More,
    Tool::Full,
    Tool::Mute,
    Tool::Stop,
    Tool::Back,
    Tool::On,
    Tool::Lyrics,
];

pub fn connect(window: &MainWindow) {
    let tunes = window.global::<Tunes>();
    tunes.on_tool(|tool| {
        with(|app| {
            app.stir();
            app.done_searching();
            if let Some(tool) = usize::try_from(tool).ok().and_then(|at| ALL.get(at)) {
                app.use_music_tool(*tool);
            }
        });
    });
    tunes.on_seek(|share| with(|app| app.seek_music(f64::from(share) * app.music.sound.state.duration)));
    tunes.on_loud(|share| with(|app| app.set_music_volume(f64::from(share) * 100.0)));
    tunes.on_pick(|at| with(|app| app.play_at(at as usize)));
    tunes.on_sing(|line| with(|app| app.sing_from(line as usize)));
    tunes.on_about(|at, x, y| with(|app| app.open_queue_menu(at as usize, x, y)));
}

impl App {
    /// The buttons of the full view, from the left.
    fn tools(&self) -> &'static [Tool] {
        match self.music.queue.now().map(|song| song.kind) {
            Some(Kind::Spoken) => {
                &[Tool::Previous, Tool::Back, Tool::Play, Tool::On, Tool::Next, Tool::Speed, Tool::Sleep, Tool::Save]
            }
            Some(Kind::Station) => &[Tool::Previous, Tool::Play, Tool::Next, Tool::Save, Tool::Sleep],
            _ => &[
                Tool::Shuffle,
                Tool::Previous,
                Tool::Play,
                Tool::Next,
                Tool::Repeat,
                Tool::Save,
                Tool::Lyrics,
                Tool::Sleep,
                Tool::More,
            ],
        }
    }

    pub fn show_tools(&mut self) {
        let tools = self.tools();
        if self.screen == Screen::Song && self.zone == 10 && self.col >= tools.len() {
            self.col = tools.len() - 1;
        }
        let shown: Vec<i32> = tools.iter().map(|tool| *tool as i32).collect();
        self.ui_tunes(|tunes| tunes.set_tools(model(shown)));
    }

    fn use_music_tool(&mut self, tool: Tool) {
        // The menus of the desktop open above the bar.
        let (x, y) = (self.width() - 290.0, self.height() - 330.0);
        match tool {
            Tool::Shuffle => {
                self.music.queue.toggle_shuffle();
                self.show_song();
                self.show_queue();
            }
            Tool::Previous => self.previous_song(),
            Tool::Play => self.toggle_music(),
            Tool::Next => self.next_song(),
            Tool::Repeat => {
                self.music.queue.next_repeat();
                self.show_song();
            }
            Tool::Save => self.toggle_song_saved(),
            Tool::Queue => {
                self.ui_tunes(|tunes| tunes.set_listing(!tunes.get_listing()));
            }
            Tool::Sleep => self.open_sleep_menu(x, y),
            Tool::Speed => self.open_speed_menu(x, y),
            Tool::More => {
                if let Some(song) = self.music.queue.now().cloned() {
                    self.open_song_menu(Entry::Song(song), x, y);
                }
            }
            Tool::Full => self.open_now_playing(),
            Tool::Mute => {
                let quiet = self.music.kept.volume <= 1;
                let volume = if quiet { self.music.loud } else { 1 };
                if !quiet {
                    self.music.loud = self.music.kept.volume;
                }
                self.set_music_volume(f64::from(volume));
            }
            Tool::Stop => self.stop_music(),
            Tool::Back => self.seek_music_by(-JUMP),
            Tool::On => self.seek_music_by(JUMP),
            Tool::Lyrics => self.toggle_lyrics(),
        }
    }

    /// The desktop's bar opens the full view for them.
    fn toggle_lyrics(&mut self) {
        let shown = self.screen == Screen::Song && !self.music.kept.without_lyrics;
        self.music.kept.without_lyrics = shown;
        self.music.kept.save();
        self.open_now_playing();
        self.follow_lyrics();
        if self.zone == 12 {
            (self.zone, self.col) = (10, 0);
        }
    }

    // What plays, over the whole screen

    pub fn open_now_playing(&mut self) {
        if !self.has_music() || self.screen == Screen::Song {
            return;
        }
        self.leave_a_step();
        self.open(Screen::Song);
        let play = self.tools().iter().position(|tool| *tool == Tool::Play).unwrap_or(0);
        (self.zone, self.row, self.col) = (10, self.music.queue.at, play);
        self.show_focus();
    }

    /// What `open` calls for this screen.
    pub fn show_now_playing(&mut self) {
        self.ui_tunes(|tunes| tunes.set_quiet(false));
        self.show_tools();
        self.show_queue();
        self.now_playing_scene();
        self.follow_lyrics();
    }

    pub fn close_now_playing(&mut self) {
        if self.screen == Screen::Song {
            self.step_back();
        }
    }

    /// Lets the controls fade when nobody uses them.
    pub fn quiet_down(&self) {
        let quiet = self.screen == Screen::Song && self.menu.is_none() && self.resting.untouched() > FADES;
        self.ui_tunes(|tunes| {
            if tunes.get_quiet() != quiet {
                tunes.set_quiet(quiet);
            }
        });
    }

    pub fn now_playing_press(&mut self, press: Press) {
        let quiet = self.ui_tunes(|tunes| tunes.get_quiet()).unwrap_or(false);
        self.ui_tunes(|tunes| tunes.set_quiet(false));
        // The first arrow only brings the controls back.
        if quiet && !matches!(press, Press::Ok | Press::Back) {
            return;
        }
        let (tools, songs) = (self.tools(), self.music.queue.songs.len());
        let into_queue = |app: &mut Self| (app.zone, app.row) = (12, app.music.queue.at);
        match (self.zone, press) {
            (_, Press::Back) => return self.close_now_playing(),
            (10, Press::Left) => drop(step(&mut self.col, false, tools.len())),
            (10, Press::Right) if self.col + 1 >= tools.len() && songs > 1 && !self.shows_lyrics() => into_queue(self),
            (10, Press::Right) => drop(step(&mut self.col, true, tools.len())),
            (10, Press::Up) if !self.on_station() => self.zone = 11,
            (10, Press::Ok) => {
                if let Some(tool) = tools.get(self.col) {
                    self.use_music_tool(*tool);
                }
                // The menu, or the end of the music, has shown the focus already.
                if self.menu.is_some() || self.screen != Screen::Song {
                    return;
                }
            }
            (11, Press::Left) => self.seek_music_by(-10.0),
            (11, Press::Right) => self.seek_music_by(10.0),
            (11, Press::Ok) => self.toggle_music(),
            (11, Press::Down) => self.zone = 10,
            (12, Press::Left) => {
                (self.zone, self.col) = (10, self.col.min(tools.len() - 1));
                self.show_queue();
            }
            (12, Press::Up | Press::Down) => {
                step(&mut self.row, press == Press::Down, songs.min(super::page::MOST_ROWS));
                self.queue_moved();
            }
            (12, Press::Ok) if self.row == self.music.queue.at => self.toggle_music(),
            (12, Press::Ok) => self.play_at(self.row),
            _ => {}
        }
        self.show_focus();
    }

    // The page

    pub fn music_press(&mut self, press: Press) {
        if press == Press::Back {
            return self.leave_music();
        }
        match self.zone {
            0 => self.tabs_press(press),
            1 => self.shelves_press(press),
            5 => self.letters_press(press),
            _ => self.album_press(press),
        }
    }

    fn leave_music(&mut self) {
        if self.close_page() {
            return;
        }
        let top = self.zone == 1 && self.tv;
        if top && self.row > 0 {
            (self.row, self.col) = (0, self.music_col(0));
            self.music_moved();
        } else if top || self.zone == 5 {
            (self.zone, self.row, self.col) = (0, 0, self.music.tab);
        } else {
            self.leave();
        }
    }

    fn enter_shelves(&mut self) {
        if self.shelf_count() > 0 {
            let row = self.music.scroll.min(self.shelf_count() - 1);
            (self.zone, self.row, self.col) = (1, row, self.music_col(row));
            self.music_moved();
        }
    }

    fn tabs_press(&mut self, press: Press) {
        // After the tabs stands what plays.
        let tabs = if self.tv { TABS.len() + usize::from(self.has_music()) } else { SEARCH };
        match press {
            Press::Left | Press::Right => {
                if !step(&mut self.col, press == Press::Right, tabs) {
                    return self.press_from_dock(press);
                }
                if self.col < TABS.len() {
                    self.pick_music_tab(self.col);
                }
            }
            Press::Ok if self.col >= TABS.len() => self.open_now_playing(),
            Press::Ok if self.music.tab != self.col => self.pick_music_tab(self.col),
            Press::Down | Press::Ok if self.music.tab == SEARCH && self.tv => {
                (self.zone, self.row, self.col) = (5, 0, 0)
            }
            Press::Down | Press::Ok => self.enter_shelves(),
            _ => self.press_from_dock(press),
        }
    }

    fn shelves_press(&mut self, press: Press) {
        match press {
            Press::Left | Press::Right => {
                let count = self.shelf_len(self.row);
                if !step(&mut self.col, press == Press::Right, count) {
                    if press == Press::Left && self.music.tab == SEARCH && self.tv {
                        (self.zone, self.row, self.col) = (5, 0, KEY_COLUMNS - 1);
                        return;
                    }
                    return self.press_from_dock(press);
                }
            }
            Press::Up if self.row == 0 && self.music.tab == SEARCH && !self.tv => return self.focus_search(),
            Press::Up if self.row == 0 => {
                (self.zone, self.col) = (0, self.music.tab);
                return;
            }
            Press::Up | Press::Down => {
                let count = self.shelf_count();
                if step(&mut self.row, press == Press::Down, count) {
                    self.col = self.music_col(self.row);
                }
            }
            Press::Ok => {
                if let Some(entry) = self.music_entry(1, self.row, self.col) {
                    self.open_entry(entry);
                }
                return;
            }
            Press::Back => {}
        }
        self.music_moved();
    }

    fn letters_press(&mut self, press: Press) {
        let keys: Vec<&str> = self.search_keys().collect();
        let at = self.row * KEY_COLUMNS + self.col;
        match press {
            Press::Ok => {
                if let Some(key) = keys.get(at) {
                    self.type_key(key);
                }
            }
            Press::Up if self.row == 0 => (self.zone, self.col) = (0, SEARCH),
            Press::Left if self.col == 0 => self.press_from_dock(press),
            Press::Right if self.col + 1 == KEY_COLUMNS || at + 1 >= keys.len() => self.enter_shelves(),
            _ => self.keyboard_move(press, KEY_COLUMNS, keys.len().div_ceil(KEY_COLUMNS), keys.len()),
        }
    }

    /// Inside an album. The TV has its buttons below the cover at the left, the desktop above the songs.
    fn album_press(&mut self, press: Press) {
        let (songs, albums) = self.page_parts();
        let acts = self.page_acts().len();
        let songs_from = |app: &mut Self, row: usize| {
            if songs > 0 {
                (app.zone, app.row, app.col) = (3, row, 0);
            } else if albums > 0 {
                (app.zone, app.row, app.col) = (4, 0, 0);
            }
        };
        match (self.zone, press) {
            (2, Press::Ok) => {
                self.use_page_act(self.col);
                if self.zone != 2 || self.confirm {
                    return;
                }
            }
            (2, Press::Up | Press::Down) if self.tv => {
                if !step(&mut self.col, press == Press::Down, acts) {
                    self.press_from_dock(press);
                }
            }
            (2, Press::Right) if self.tv => {
                let row = self.music.pages.last().map_or(0, |page| page.scroll);
                songs_from(self, row);
            }
            (2, Press::Left | Press::Right) if !self.tv => {
                if !step(&mut self.col, press == Press::Right, acts) {
                    self.press_from_dock(press);
                }
            }
            (2, Press::Down) => songs_from(self, 0),
            (3, Press::Ok) => {
                if let Some(Entry::Song(song)) = self.music_entry(3, self.row, 0) {
                    self.play_entry(&song);
                }
                return;
            }
            (3, Press::Up) if self.row == 0 && !self.tv => (self.zone, self.col) = (2, 0),
            (3, Press::Down) if self.row + 1 >= songs && albums > 0 => (self.zone, self.row, self.col) = (4, 0, 0),
            (3, Press::Up | Press::Down) => drop(step(&mut self.row, press == Press::Down, songs)),
            (3, Press::Left) if self.tv => (self.zone, self.row, self.col) = (2, 0, 0),
            (4, Press::Up) if songs > 0 => (self.zone, self.row, self.col) = (3, songs - 1, 0),
            (4, Press::Left) if self.col == 0 && self.tv => (self.zone, self.row, self.col) = (2, 0, 0),
            (4, Press::Left | Press::Right) => drop(step(&mut self.col, press == Press::Right, albums)),
            (4, Press::Ok) => {
                if let Some(entry) = self.music_entry(4, 0, self.col) {
                    self.open_entry(entry);
                }
                return;
            }
            (_, Press::Up) => self.press_from_dock(press),
            (_, Press::Left) => self.press_from_dock(press),
            _ => {}
        }
        self.confirm = false;
        self.page_moved();
    }

    /// Plays what is highlighted, by the remote's play key. False when nothing is.
    pub fn play_tune_here(&mut self) -> bool {
        match self.music_entry(self.zone, self.row, self.col) {
            Some(Entry::Song(song)) => self.play_entry(&song),
            Some(Entry::Album(album)) => self.play_album(album, false),
            Some(Entry::Link(link)) => self.open_site(&link.url),
            _ if self.zone == 2 => self.use_page_act(0),
            _ => return false,
        }
        true
    }

    /// The menu for a place of these screens. True when there is one.
    pub fn music_menu(&mut self, zone: usize, row: usize, col: usize, x: f32, y: f32) -> bool {
        match (self.screen, zone) {
            (Screen::Song, 12) => self.open_queue_menu(row, x, y),
            (Screen::Song, _) => self.use_music_tool(Tool::More),
            (Screen::Music, _) => {
                if let Some(entry) = self.music_entry(zone, row, col) {
                    self.open_song_menu(entry, x, y);
                }
            }
            _ => return false,
        }
        true
    }

    /// The wheel of a mouse on a TV.
    pub fn music_wheel(&mut self, x: isize, y: isize) {
        let press = match (x, y) {
            (0, 0) => return,
            (0, y) if y > 0 => Press::Down,
            (0, _) => Press::Up,
            (x, _) if x > 0 => Press::Right,
            _ => Press::Left,
        };
        if matches!(self.zone, 1 | 3 | 12) {
            self.press(press, true);
        }
    }
}
