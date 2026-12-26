//! Keys and the mouse while a video plays.

use std::time::{Duration, Instant};

use slint::platform::Key;
use slint::{ComponentHandle, SharedString};

use crate::Ui;
use crate::app::App;
use crate::input::{Press, follow};
use crate::panels::{Panel, ROWS};
use crate::party;
use crate::playback::Playing;
use crate::player::{Player, skip};

/// How many buttons the player has.
const TOOLS: usize = 12;

/// Controls that are up for less long came with the same touch, which can last up to when it counts as held.
const RAISED_BY_THIS_TAP: Duration = Duration::from_millis(600);

impl App {
    #[cfg(not(target_os = "android"))]
    pub fn seek_to(&mut self, to: f64) {
        if let Some(playing) = &self.playing {
            self.seek_by(to - playing.state.position);
        }
    }

    pub fn seek_by(&mut self, seconds: f64) {
        let live = self.is_live();
        if !self.may_steer() {
            return;
        }
        if let Some(playing) = self.playing.as_mut().filter(|playing| playing.state.duration > 0.0 && !live) {
            let from = playing.seek.map_or(playing.state.position, |(target, _)| target);
            playing.seek = Some(((from + seconds).clamp(0.0, playing.state.duration - 1.0), Instant::now()));
            #[cfg(not(target_os = "android"))]
            self.tell_jump(seconds > 0.0);
            self.show_controls();
            self.show_player();
        }
    }

    #[cfg(not(target_os = "android"))]
    pub fn seek_to_share(&mut self, share: f64) {
        let live = self.is_live();
        if !self.may_steer() {
            return;
        }
        if let Some(playing) = self.playing.as_mut().filter(|playing| playing.state.duration > 0.0 && !live) {
            playing.seek = Some((share.clamp(0.0, 1.0) * (playing.state.duration - 1.0), Instant::now()));
            self.show_controls();
            self.show_player();
        }
    }

    /// Whether the party lets this device pause and seek. It says so if not.
    fn may_steer(&mut self) -> bool {
        let locked = party::seen().is_some_and(|seen| seen.in_step && !seen.in_control);
        if locked {
            self.player_notice(party::HOST_ONLY);
        }
        !locked
    }

    pub fn toggle_pause(&mut self) {
        let paused = self.playing.as_ref().is_some_and(|playing| !playing.state.paused);
        if !self.tell_party(Some(paused), None, None) {
            return;
        }
        if let (Some(player), Some(playing)) = (&self.player, &mut self.playing) {
            playing.state.paused = !playing.state.paused;
            player.set_paused(playing.state.paused);
        }
        self.show_controls();
        self.show_player();
    }

    fn use_tool(&mut self) {
        match self.col {
            0 => self.seek_by(-f64::from(self.store.data.settings.seek)),
            1 => self.toggle_pause(),
            2 => self.seek_by(f64::from(self.store.data.settings.seek)),
            3 => self.play_next(),
            4 => self.open_panel(Panel::Audio),
            5 => self.open_panel(Panel::Subtitles),
            6 => self.open_panel(Panel::Speed),
            7 => self.open_panel(Panel::Episodes),
            8 => self.change_stream(),
            9 => self.open_panel(Panel::More),
            #[cfg(not(target_os = "android"))]
            10 => self.toggle_mini(),
            11 => self.toggle_fullscreen(),
            _ => {}
        }
    }

    /// Back to the list of streams for the same video, which continues where this one stopped.
    pub fn change_stream(&mut self) {
        let episode = self.playing.as_ref().and_then(|playing| playing.episode.clone());
        self.leave_player();
        self.show_streams(episode, false, None);
    }

    pub fn player_press(&mut self, press: Press, repeat: bool) {
        let Some(playing) = &self.playing else { return };
        let live = self.is_live();
        let (panel, controls, has_next) = (playing.panel, playing.controls, live || playing.next.is_some());
        let has_episodes = live || playing.episode.is_some();
        let intro = skip(&playing.chapters, &playing.spans, playing.state.position).map(|intro| intro.to);
        let skip = self.ui(|ui| !ui.get_player_skip().is_empty()).unwrap_or(false).then_some(intro);
        self.unattended = 0;
        let jump = f64::from(self.store.data.settings.seek);
        if panel.is_some() {
            let rows = self.ui(|ui| slint::Model::row_count(&ui.get_player_tracks())).unwrap_or(0);
            match press {
                Press::Up => self.row = self.row.saturating_sub(1),
                Press::Down => self.row = (self.row + 1).min(rows.saturating_sub(1)),
                Press::Ok => return self.choose_row(),
                Press::Left | Press::Right if self.step_row(press == Press::Right) => {}
                Press::Back | Press::Left | Press::Right => return self.close_panel(),
            }
            let row = self.row;
            if let Some(playing) = &mut self.playing {
                playing.track_scroll = follow(playing.track_scroll, row, ROWS);
            }
            self.show_player();
            return self.show_focus();
        }
        if !controls {
            match press {
                Press::Back => return self.leave_player(),
                // Like a television: up and down change the channel.
                Press::Up | Press::Down if live => return self.zap(if press == Press::Up { 1 } else { -1 }),
                Press::Left | Press::Right if live => {
                    (self.zone, self.col) = (1, 1);
                    self.show_controls();
                    return self.show_focus();
                }
                Press::Left | Press::Right => {
                    self.zone = 0;
                    self.show_focus();
                    return self.seek_by(if press == Press::Left { -jump } else { jump });
                }
                Press::Ok if skip.is_none() => return self.toggle_pause(),
                Press::Ok => {}
                Press::Up | Press::Down => {
                    (self.zone, self.col) = if skip.is_some() { (3, 0) } else { (1, 1) };
                    self.show_controls();
                    return self.show_focus();
                }
            }
        }
        self.show_controls();
        let usable = |col: usize, tv: bool| {
            (col != 3 || has_next)
                && (col != 7 || has_episodes)
                && (col < 10 || !tv)
                && !(live && matches!(col, 0 | 2 | 6 | 8))
        };
        match (self.zone, press) {
            // Back hides the controls first while the video runs.
            (_, Press::Back) => {
                let hide = self
                    .playing
                    .as_mut()
                    .filter(|playing| playing.started && !playing.state.paused && !playing.finished);
                match hide {
                    Some(playing) => {
                        playing.controls = false;
                        self.show_player();
                    }
                    None => return self.leave_player(),
                }
            }
            (0, Press::Left | Press::Right) => {
                // Holding the button moves faster.
                let by = if repeat { jump * 3.0 } else { jump };
                self.seek_by(if press == Press::Left { -by } else { by });
            }
            (0, Press::Ok) => {
                // Go there now instead of waiting for the next press.
                match self.playing.as_mut().and_then(|playing| playing.seek.as_mut()) {
                    Some(seek) => seek.1 = Instant::now().checked_sub(Duration::from_secs(1)).unwrap_or(seek.1),
                    None => self.toggle_pause(),
                }
            }
            (0, Press::Down) => (self.zone, self.col) = (1, 1),
            (0, Press::Up) if skip.is_some() => self.zone = 3,
            (1, Press::Left) => {
                if let Some(col) = (0..self.col).rev().find(|col| usable(*col, self.tv)) {
                    self.col = col;
                }
            }
            (1, Press::Right) => {
                if let Some(col) = (self.col + 1..TOOLS).find(|col| usable(*col, self.tv)) {
                    self.col = col;
                }
            }
            (1, Press::Up) if !live => self.zone = 0,
            (1, Press::Ok) => return self.use_tool(),
            (3, Press::Ok) => {
                match skip.flatten() {
                    Some(end) => {
                        if self.tell_party(None, Some(end), None)
                            && let Some(player) = &self.player
                        {
                            player.seek(end);
                        }
                    }
                    None => return self.take_offer(),
                }
                (self.zone, self.col) = (1, 1);
            }
            (3, Press::Down) => self.zone = 0,
            _ => {}
        }
        self.show_focus();
    }

    pub fn player_key(&mut self, text: &SharedString, repeat: bool) -> bool {
        let is = |key: Key| *text == SharedString::from(key);
        if (text == " " || text == "k") && !repeat {
            self.toggle_pause();
        } else if text == "j" {
            self.seek_by(-10.0);
        } else if text == "l" {
            self.seek_by(10.0);
        } else if text == "p" && !repeat {
            #[cfg(not(target_os = "android"))]
            self.toggle_mini();
        } else if text == "f" && !repeat {
            self.toggle_fullscreen();
        } else if text == "m" && !repeat {
            let muted = self.player.as_ref().is_some_and(Player::toggle_mute);
            self.player_notice(if muted { "Sound off" } else { "Sound on" });
        } else if text == "." || text == "," {
            #[cfg(not(target_os = "android"))]
            self.step_picture(text == ".");
        } else if text == "r" && !repeat {
            #[cfg(not(target_os = "android"))]
            self.repeat_part();
        } else if text == "s" {
            self.open_panel(Panel::Subtitles);
        } else if text == "w" && !repeat {
            #[cfg(not(target_os = "android"))]
            self.open_words();
        } else if text == "c" && !repeat {
            #[cfg(not(target_os = "android"))]
            self.open_screens();
        } else if text == "a" {
            self.open_panel(Panel::Audio);
        } else if text == "e"
            && (self.is_live() || self.playing.as_ref().is_some_and(|playing| playing.episode.is_some()))
        {
            self.open_panel(Panel::Episodes);
        } else if text == "i" {
            self.open_panel(Panel::Info);
        } else if text == "?" && !self.tv {
            self.open_panel(Panel::Keys);
        } else if text == "n" && !repeat {
            self.play_next();
        } else if is(Key::PageUp) && self.is_live() {
            self.zap(1);
        } else if is(Key::PageDown) && self.is_live() {
            self.zap(-1);
        } else if is(Key::PageUp) || text == "+" || text == "=" {
            self.player_wheel(-1);
        } else if is(Key::PageDown) || text == "-" {
            self.player_wheel(1);
        } else {
            return false;
        }
        true
    }

    /// Whether this is a video that no one else watches along, and that can go back.
    #[cfg(not(target_os = "android"))]
    fn own_video(&mut self) -> bool {
        let shared = party::seen().is_some_and(|seen| seen.in_step);
        if shared {
            self.player_notice("Not while you watch together");
        }
        !shared && !self.is_live() && self.playing.as_ref().is_some_and(|playing| playing.started && !playing.finished)
    }

    /// Pauses and shows the next picture, or the one before.
    #[cfg(not(target_os = "android"))]
    fn step_picture(&mut self, forward: bool) {
        if self.own_video()
            && let (Some(player), Some(playing)) = (&self.player, &mut self.playing)
        {
            playing.state.paused = true;
            player.step(forward);
        }
    }

    /// Plays a part again and again, from one press to the next. The third ends it.
    #[cfg(not(target_os = "android"))]
    fn repeat_part(&mut self) {
        if self.own_video()
            && let Some(player) = &self.player
        {
            let notice = player.repeat_part();
            self.player_notice(notice);
        }
    }

    pub fn player_notice(&mut self, text: &str) {
        if let Some(playing) = &mut self.playing {
            playing.volume = Some((text.to_owned(), Instant::now()));
        }
        self.show_player();
    }

    /// The wheel changes the volume, up for louder.
    pub fn player_wheel(&mut self, by: isize) {
        if let Some(playing) = self.playing.as_mut().filter(|playing| playing.panel.is_some()) {
            let rows = self
                .window
                .upgrade()
                .map_or(0, |window| slint::Model::row_count(&window.global::<Ui>().get_player_tracks()));
            playing.track_scroll = playing.track_scroll.saturating_add_signed(by).min(rows.saturating_sub(ROWS));
            self.show_player();
        } else if by != 0
            && let Some(player) = &self.player
        {
            let volume = player.change_volume(-5.0 * by.signum() as f64, self.store.data.settings.loudest);
            self.player_notice(&format!("Volume {volume:.0}%"));
        }
    }

    pub fn player_click(&mut self, zone: usize, row: usize, col: usize) {
        // The button of a list that is open closes it.
        #[cfg(not(target_os = "android"))]
        if zone == 1
            && let Some(open) = self.playing.as_ref().and_then(|playing| playing.panel)
            && i32::try_from(col) == Ok(super::bar::tool_of(open))
        {
            return self.close_panel();
        }
        match zone {
            1 => {
                (self.zone, self.col) = (1, col);
                self.use_tool();
            }
            2 => {
                (self.zone, self.row) = (2, row);
                self.choose_row();
            }
            3 => {
                self.zone = 3;
                self.player_press(Press::Ok, false);
            }
            // A double click on the picture. Its two clicks already paused and continued.
            #[cfg(not(target_os = "android"))]
            _ if row == 1 && self.large.is_some() => self.toggle_mini(),
            _ if row == 1 => self.toggle_fullscreen(),
            _ if self.playing.as_ref().is_some_and(|playing| playing.panel.is_some()) => self.close_panel(),
            // A finger can't move over the picture to bring the buttons, so its tap does that.
            _ if self.ui(|ui| ui.get_fingers()).unwrap_or(false) => return self.toggle_controls(),
            _ => self.toggle_pause(),
        }
        self.show_focus();
    }

    /// A touch also moves the mouse, which brings the controls up a moment before the tap itself is known.
    fn toggle_controls(&mut self) {
        let up = |playing: &&mut Playing| playing.controls && playing.raised_at.elapsed() > RAISED_BY_THIS_TAP;
        if let Some(playing) = self.playing.as_mut().filter(up) {
            playing.controls = false;
            self.show_player();
        } else {
            self.show_controls();
        }
    }

    /// Two taps of a finger: back on the left, ahead on the right, and pause in the middle.
    #[cfg(not(target_os = "android"))]
    pub fn tapped_twice(&mut self, share: f32) {
        let step = f64::from(self.store.data.settings.seek);
        match share {
            ..0.35 => self.seek_by(-step),
            0.65.. => self.seek_by(step),
            _ => self.toggle_pause(),
        }
    }
}
