//! What the computer's player bar shows beyond the television's: chapters on the line, the volume and the speed.

use std::time::{Duration, Instant};

use slint::{ComponentHandle, Model};

use crate::app::{App, model, with};
use crate::panels::Panel;
use crate::player::{Chapter, Player};
use crate::{MainWindow, Mark, Ui};

/// Chapters shorter than this share of the film would only be specks on the line.
const SHORTEST: f64 = 0.002;

pub fn connect(window: &MainWindow) {
    let ui = window.global::<Ui>();
    ui.on_player_loud(|percent| with(|app| app.set_loudness(f64::from(percent))));
    ui.on_player_mute(|| with(App::mute));
    ui.on_seek_now(|| with(App::seek_now));
    ui.on_leave_film(|| with(App::leave_player));
}

/// The chapters as pieces of a line from 0 to 1. A film without any is one piece.
fn marks(chapters: &[Chapter], duration: f64) -> Vec<Mark> {
    let mut starts: Vec<(f64, &str)> = Vec::new();
    if duration > 0.0 {
        for chapter in chapters {
            let start = (chapter.start / duration).max(0.0);
            if start < 1.0 - SHORTEST && starts.last().is_none_or(|(last, _)| start - last >= SHORTEST) {
                starts.push((start, &chapter.title));
            }
        }
    }
    match starts.first_mut() {
        // The first may begin a moment into the film.
        Some(first) if first.0 < SHORTEST => first.0 = 0.0,
        _ => starts.insert(0, (0.0, "")),
    }
    let ends = starts.iter().skip(1).map(|(start, _)| *start).chain([1.0]);
    let mark = |(&(start, title), end): (&(f64, &str), f64)| Mark {
        start: start as f32,
        end: end as f32,
        title: title.trim().into(),
    };
    starts.iter().zip(ends).map(mark).collect()
}

/// Such as "1.5×", or nothing at the usual speed.
fn speed_word(speed: f64) -> String {
    let speed = (speed * 100.0).round() / 100.0;
    if speed <= 0.0 || speed == 1.0 { String::new() } else { format!("{speed}×") }
}

/// The button that opened a list, by its number.
pub fn tool_of(panel: Panel) -> i32 {
    match panel {
        Panel::Audio => 4,
        Panel::Subtitles => 5,
        #[cfg(not(target_os = "android"))]
        Panel::Languages | Panel::Words | Panel::Meaning => 5,
        Panel::Speed => 6,
        Panel::Episodes => 7,
        Panel::Still => -1,
        _ => 9,
    }
}

impl App {
    /// Tells the bar what it shows. The rest comes from `show_player`.
    pub fn show_bar(&self) {
        let (Some(playing), Some(player)) = (&self.playing, &self.player) else { return };
        let duration = if self.is_live() { 0.0 } else { playing.state.duration };
        let marks = marks(&playing.chapters, duration);
        let settings = &self.store.data.settings;
        let tool = playing.panel.map(tool_of);
        let (volume, muted, speed) = (player.volume(), player.is_muted(), speed_word(player.speed()));
        self.ui(|ui| {
            ui.set_player_duration(duration as f32);
            if ui.get_player_marks().iter().ne(marks.iter().cloned()) {
                ui.set_player_marks(model(marks));
            }
            // A list that closes shrinks back to where it came from.
            if let Some(tool) = tool {
                ui.set_player_panel_tool(tool);
            }
            ui.set_player_step(settings.seek as i32);
            ui.set_player_loudest(settings.loudest as f32);
            ui.set_player_volume(volume as f32);
            ui.set_player_muted(muted);
            ui.set_player_speed(speed.into());
        });
    }

    /// The arrows on the bar turn with every jump.
    pub fn tell_jump(&self, ahead: bool) {
        self.ui(|ui| {
            if ahead {
                ui.set_player_jumps_on(ui.get_player_jumps_on() + 1);
            } else {
                ui.set_player_jumps_back(ui.get_player_jumps_back() + 1);
            }
        });
    }

    fn set_loudness(&mut self, percent: f64) {
        let most = f64::from(self.store.data.settings.loudest);
        if let Some(player) = &self.player {
            player.set_volume(percent.clamp(0.0, most).round() as u32);
            if player.is_muted() {
                player.toggle_mute();
            }
        }
        self.show_controls();
        self.show_bar();
    }

    fn mute(&mut self) {
        self.player.as_ref().map(Player::toggle_mute);
        self.show_controls();
        self.show_bar();
    }

    /// The line was let go, so the film goes there without waiting for another move.
    fn seek_now(&mut self) {
        if let Some(seek) = self.playing.as_mut().and_then(|playing| playing.seek.as_mut()) {
            seek.1 = Instant::now().checked_sub(Duration::from_secs(1)).unwrap_or(seek.1);
        }
    }

    /// Whether the mouse rests on the controls, or drags one of them.
    pub fn bar_is_held(&self) -> bool {
        self.ui(|ui| ui.get_player_held() && !ui.get_fingers()).unwrap_or(false)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn chapter(title: &str, start: f64) -> Chapter {
        Chapter { title: title.into(), start }
    }

    fn pieces(chapters: &[Chapter], duration: f64) -> Vec<(f32, f32, String)> {
        marks(chapters, duration).into_iter().map(|mark| (mark.start, mark.end, mark.title.into())).collect()
    }

    #[test]
    fn a_film_without_chapters_is_one_piece() {
        assert_eq!(pieces(&[], 100.0), [(0.0, 1.0, String::new())]);
        assert_eq!(pieces(&[chapter("One", 0.0)], 0.0), [(0.0, 1.0, String::new())]);
    }

    #[test]
    fn chapters_fill_the_whole_line() {
        let chapters =
            [chapter("Cold open", 0.1), chapter("Intro ", 25.0), chapter("Speck", 25.01), chapter("Late", 100.0)];
        assert_eq!(pieces(&chapters, 100.0), [(0.0, 0.25, "Cold open".into()), (0.25, 1.0, "Intro".into())]);
        // What comes before the first one has no name.
        assert_eq!(pieces(&[chapter("Part", 50.0)], 100.0), [(0.0, 0.5, String::new()), (0.5, 1.0, "Part".into())]);
    }

    #[test]
    fn only_an_unusual_speed_is_said() {
        assert_eq!(speed_word(1.0), "");
        assert_eq!(speed_word(1.25), "1.25×");
        assert_eq!(speed_word(2.0), "2×");
    }
}
