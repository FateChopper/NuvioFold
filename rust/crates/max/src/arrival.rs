//! From the start screen to the first page. The page opens unseen behind the start screen, and shows itself once its
//! pictures are there, while the logo flies to its place in the menu.

use std::time::{Duration, Instant};

use slint::{Timer, TimerMode};

use crate::Screen;
use crate::app::{App, Place, with};

/// The page needs a few frames to say which pictures it wants.
const SHORTEST: Duration = Duration::from_millis(90);
/// Pictures that take longer than this arrive while the page is already there.
const LONGEST: Duration = Duration::from_millis(550);
/// A little more than `Veil` in arrival.slint takes to lift.
const LIFTS: Duration = Duration::from_millis(720);
/// The part of Home that fills the first view, whose pictures are read during the logo's animation.
const ROWS: usize = 3;
const CARDS: usize = 9;

#[derive(Default)]
pub struct Arrival {
    began: Option<Instant>,
    beat: Timer,
}

impl App {
    /// Reads the pictures that Home is going to show first.
    pub fn warm_up_home(&mut self) {
        let shelves = self.rows().into_iter().filter(|shelf| !shelf.items.is_empty()).take(ROWS);
        let wanted: Vec<_> = shelves
            .flat_map(|shelf| {
                let shape = shelf.shape;
                shelf.items.into_iter().take(CARDS).filter_map(move |item| Some((item.art(shape)?, shape)))
            })
            .collect();
        for key in wanted {
            self.picture(key, Place::Nowhere, true);
        }
    }

    pub fn leave_splash(&mut self) {
        if self.screen != Screen::Splash {
            return;
        }
        let still = self.store.data.settings.reduce_motion;
        self.ui(|ui| {
            ui.set_veil_scene(if ui.get_scene_front() { ui.get_scene_b() } else { ui.get_scene_a() });
            ui.set_veiled(!still);
        });
        self.open(if self.store.data.addons.is_empty() { Screen::Welcome } else { Screen::Home });
        if !still {
            self.arrival.began = Some(Instant::now());
            self.arrival.beat.start(TimerMode::Repeated, Duration::from_millis(16), || with(App::lift_the_veil));
        }
    }

    fn lift_the_veil(&mut self) {
        let waited = self.arrival.began.map_or(LONGEST, |began| began.elapsed());
        let ready = waited >= SHORTEST && self.pictures.settled() && self.scene_is_there();
        if !ready && waited < LONGEST {
            return;
        }
        self.arrival.beat.stop();
        self.ui(|ui| ui.set_veil_lifts(true));
        Timer::single_shot(LIFTS, || {
            with(|app| {
                app.ui(|ui| {
                    ui.set_veiled(false);
                    ui.set_veil_scene(slint::Image::default());
                })
            });
        });
    }
}
