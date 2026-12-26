//! A silent piece of the trailer behind the title that is shown large, once someone has looked at it for a moment.
//! Only on computers: mpv draws it into a picture of its own, and the window lays it over the title's art.

use std::cell::Cell;
use std::ffi::{CStr, c_void};
use std::time::{Duration, Instant};

use slint::{ComponentHandle, TimerMode};

use crate::app::{App, post, with};
use crate::canvas::Canvas;
use crate::player::{PlayRequest, Player};
use crate::titles::Title;
use crate::{MainWindow, Screen, Ui};

/// How long a title is looked at before its trailer is asked for.
const RESTS: Duration = Duration::from_millis(1800);
const TICK: Duration = Duration::from_millis(200);
/// No preview is longer than this, so that what stands still can go to sleep.
const LONGEST: Duration = Duration::from_secs(75);
/// A trailer that hasn't begun by then is given up.
const PATIENCE: Duration = Duration::from_secs(20);
/// The start of a trailer is often a rating or a logo.
const BEGINS_AT: f64 = 4.0;

thread_local! {
    /// Nobody can see the window.
    static HIDDEN: Cell<bool> = const { Cell::new(false) };
}

/// The window went behind others, or came back.
pub fn hidden(is: bool) {
    HIDDEN.set(is);
}

/// A video to show instead of every trailer, for trying it out.
fn tried_out() -> Option<String> {
    std::env::var("NUVIO_MAX_PREVIEW").ok()
}

#[derive(Default)]
pub struct Preview {
    player: Option<Player>,
    /// Counts what was asked for, so that a late answer is left alone.
    turn: u64,
    timer: slint::Timer,
    title: Option<Title>,
    playing: Option<Instant>,
    shown: bool,
    painter: Option<Painter>,
    never: bool,
}

impl Preview {
    /// Whether it moves now, so that the titles at the top of Home wait for it.
    pub fn is_shown(&self) -> bool {
        self.shown
    }
}

impl App {
    /// A title is shown large. Its trailer follows if someone stays there.
    pub fn preview(&mut self, title: &Title) {
        if self.preview.title.as_ref().is_some_and(|known| known.id == title.id) {
            return;
        }
        self.end_preview();
        if self.tv || self.preview.never {
            return;
        }
        self.preview.title = Some(title.clone());
        self.preview.timer.start(TimerMode::SingleShot, RESTS, || with(App::ask_preview));
    }

    /// Lets go of the preview. The art behind it comes back.
    pub fn end_preview(&mut self) {
        let preview = &mut self.preview;
        preview.turn += 1;
        preview.title = None;
        preview.timer.stop();
        if preview.playing.take().is_some()
            && let Some(player) = &mut preview.player
        {
            player.stop();
        }
        if std::mem::take(&mut preview.shown) {
            self.ui(|ui| ui.set_preview_on(false));
        }
    }

    /// Whether a preview may be there now.
    fn may_preview(&self) -> bool {
        let settings = &self.store.data.settings;
        settings.previews
            && !settings.reduce_motion
            && !self.preview.never
            && !HIDDEN.get()
            && (!crate::wallpaper::is_slow() || tried_out().is_some())
            && match self.screen {
                Screen::Home => !self.past_top,
                Screen::Details => self.sheet.is_none(),
                _ => false,
            }
            && self.menu.is_none()
            && self.player.is_none()
            && !(self.has_music() && !self.music.sound.paused)
            && !self.ui(|ui| ui.get_resting() || ui.get_opening()).unwrap_or(true)
    }

    fn ask_preview(&mut self) {
        let Some(title) = self.preview.title.clone() else { return };
        if !self.may_preview() {
            // Someone may close the menu, or stop the music, and still look at it.
            self.preview.timer.start(TimerMode::SingleShot, RESTS, || with(App::ask_preview));
            return;
        }
        let known = self.known_details(&title).map(|details| details.trailer.clone());
        match known {
            Some(Some(id)) => self.find_preview(id),
            // It has none.
            Some(None) => {}
            None => self.look_up(title),
        }
    }

    /// More is known about a title, perhaps the one that waits for its trailer.
    pub fn preview_learned(&mut self, title: &Title) {
        let waits = self.preview.title.as_ref().is_some_and(|known| known.id == title.id);
        if waits && self.preview.playing.is_none() && !self.preview.timer.running() {
            self.ask_preview();
        }
    }

    fn find_preview(&mut self, id: String) {
        self.preview.turn += 1;
        let (turn, client) = (self.preview.turn, self.client.clone());
        self.spawn(async move {
            let link = match tried_out() {
                Some(link) => Ok(link),
                None => crate::trailers::find(&client, &id).await,
            };
            post(move |app| match link {
                Ok(link) if app.preview.turn == turn => app.begin_preview(link),
                Ok(_) => {}
                // The art stays, which is no failure to tell about.
                Err(error) => eprintln!("There is no preview: {error}"),
            });
        });
    }

    fn begin_preview(&mut self, link: String) {
        if !self.may_preview() {
            return;
        }
        if self.preview.player.is_none() {
            let window = self.window.clone();
            let redraw = move || {
                let _ = window.upgrade_in_event_loop(|window| window.window().request_redraw());
            };
            match Player::for_preview(redraw) {
                Ok(player) => self.preview.player = Some(player),
                Err(error) => {
                    eprintln!("Previews aren't possible here: {error}");
                    self.preview.never = true;
                    return;
                }
            }
        }
        let Some(player) = &mut self.preview.player else { return };
        player.play(&PlayRequest { url: link, start: BEGINS_AT, ..PlayRequest::default() });
        self.preview.playing = Some(Instant::now());
        self.preview.timer.start(TimerMode::Repeated, TICK, || with(App::tick_preview));
    }

    fn tick_preview(&mut self) {
        let Some(began) = self.preview.playing else { return };
        let Some(state) = self.preview.player.as_mut().map(Player::state) else { return };
        let moves = state.position > BEGINS_AT / 2.0 && !state.waiting;
        let over = state.ended || state.error.is_some() || began.elapsed() > LONGEST;
        let late = !self.preview.shown && began.elapsed() > PATIENCE;
        if over || late || !self.may_preview() {
            // The same title doesn't begin again by itself.
            let title = self.preview.title.take();
            self.end_preview();
            self.preview.title = title;
            return;
        }
        let drawn = self.preview.painter.as_ref().is_some_and(|painter| painter.drawn > 2);
        if moves && drawn && !self.preview.shown {
            self.preview.shown = true;
            self.ui(|ui| ui.set_preview_on(true));
        }
    }

    /// Draws the newest picture of the trailer. The window's OpenGL context must be current.
    pub fn draw_preview(&mut self, window: &MainWindow, loader: &dyn Fn(&CStr) -> *const c_void) {
        let preview = &mut self.preview;
        if preview.playing.is_none() || preview.never {
            return;
        }
        let Some(player) = &mut preview.player else { return };
        let drawn = player.attach(loader).map_err(|error| error.to_string()).and_then(|()| {
            if preview.painter.is_none() {
                preview.painter = Some(Painter::new(loader)?);
            }
            preview.painter.as_mut().expect("it was made above").paint(player, window);
            Ok(())
        });
        if let Err(reason) = drawn {
            eprintln!("Previews aren't possible here: {reason}");
            preview.never = true;
        }
    }

    /// Frees what lives in the window's OpenGL context, which must be current.
    pub fn free_preview(&mut self) {
        if let Some(painter) = self.preview.painter.take() {
            painter.canvas.delete();
        }
        if let Some(player) = &mut self.preview.player {
            player.detach();
        }
        self.preview.playing = None;
    }
}

/// The size of the picture. YouTube's playlists go no higher.
const SIZE: (i32, i32) = (1920, 1080);
/// Pictures between two looks for black bars.
const LOOK_EVERY: u32 = 20;

struct Painter {
    canvas: Canvas,
    drawn: u32,
    given: bool,
    bar: f32,
}

impl Painter {
    fn new(loader: &dyn Fn(&CStr) -> *const c_void) -> Result<Self, String> {
        Ok(Self { canvas: Canvas::new(loader, SIZE)?, drawn: 0, given: false, bar: 0.5 })
    }

    fn paint(&mut self, player: &Player, window: &MainWindow) {
        let (new, ui) = (self.canvas.paint(player, window), window.global::<Ui>());
        if new {
            self.drawn += 1;
            if self.drawn % LOOK_EVERY == 1
                && let Some(bar) = self.look(window)
                && bar < self.bar
            {
                self.bar = bar;
                ui.set_preview_zoom(1.0 / (1.0 - 2.0 * bar));
            }
        }
        if !self.given {
            self.given = true;
            ui.set_preview(self.canvas.picture());
        }
    }

    /// The share of the height that black bars take at the top and at the bottom.
    fn look(&self, window: &MainWindow) -> Option<f32> {
        let columns = [SIZE.0 / 4, SIZE.0 / 2, SIZE.0 * 3 / 4].map(|x| bar(&self.canvas.column(x, window)));
        columns.into_iter().flatten().reduce(f32::min)
    }
}

/// How much of a column of pixels is black at both ends. None for one that is black altogether, as between scenes.
fn bar(column: &[u8]) -> Option<f32> {
    let (pixels, _) = column.as_chunks::<4>();
    let lit = |pixel: &[u8; 4]| pixel[..3].iter().any(|channel| *channel > 20);
    let first = pixels.iter().position(lit)?;
    let last = pixels.iter().rev().position(lit)?;
    let share = first.min(last) as f32 / pixels.len() as f32;
    // More than this is a dark scene, not the shape of the film.
    Some(if share < 0.01 { 0.0 } else { share.min(0.14) })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn column(rows: usize, lit: std::ops::Range<usize>) -> Vec<u8> {
        (0..rows).flat_map(|row| if lit.contains(&row) { [90, 80, 70, 255] } else { [2, 2, 2, 255] }).collect()
    }

    #[test]
    fn bars_are_as_high_as_the_smaller_one() {
        assert_eq!(bar(&column(1000, 0..1000)), Some(0.0));
        assert_eq!(bar(&column(1000, 125..875)), Some(0.125));
        // A dark sky isn't a bar.
        assert_eq!(bar(&column(1000, 500..1000)), Some(0.0));
        assert_eq!(bar(&column(1000, 400..600)), Some(0.14));
        assert_eq!(bar(&column(1000, 0..0)), None);
    }
}
