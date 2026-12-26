//! What an app that nobody touches for a while shows: large art of the viewer's own titles, with a clock.
//! The words change their corner with every title, so that nothing burns into an OLED screen.

use std::time::{Duration, Instant};

use rand::seq::SliceRandom;
use slint::{Image, Timer, TimerMode};

use crate::app::{App, post, with};
use crate::art;
use crate::pictures;
use crate::titles::Title;
use crate::{Rest, Screen};

const TITLE_STAYS: Duration = Duration::from_secs(26);
/// TVs start their own screensaver after five minutes.
const TV_WAITS: Duration = Duration::from_secs(3 * 60);
const WINDOW_WAITS: Duration = Duration::from_secs(5 * 60);
const MOST: usize = 40;

pub struct Resting {
    beat: Timer,
    /// The last button, click or move.
    stirred: Instant,
    /// The same, but not put off by screens that never rest.
    touched: Instant,
    since: Option<Instant>,
    titles: Vec<Title>,
    at: usize,
    turn: u64,
    waits: Duration,
}

impl Resting {
    pub fn new(tv: bool) -> Self {
        // For trying it out.
        let asked = std::env::var("NUVIO_MAX_RESTS_AFTER").ok().and_then(|seconds| seconds.parse().ok());
        let usual = if tv { TV_WAITS } else { WINDOW_WAITS };
        Self {
            beat: Timer::default(),
            stirred: Instant::now(),
            touched: Instant::now(),
            since: None,
            titles: Vec::new(),
            at: 0,
            turn: 0,
            waits: asked.map_or(usual, Duration::from_secs),
        }
    }

    /// Someone uses the mouse, a finger or a key somewhere in the window.
    #[cfg(not(target_os = "android"))]
    pub fn near(&mut self) {
        self.touched = Instant::now();
    }

    /// How long nobody has touched anything.
    pub fn untouched(&self) -> Duration {
        self.touched.elapsed()
    }

    pub fn on(&self) -> bool {
        self.since.is_some()
    }
}

/// Titles with wide art, or those with a poster when there are none.
fn worth_showing(titles: impl Iterator<Item = Title> + Clone) -> Vec<Title> {
    let mut chosen: Vec<Title> = titles.clone().filter(|title| title.backdrop.is_some()).collect();
    if chosen.is_empty() {
        chosen = titles.filter(|title| title.poster.is_some()).collect();
    }
    let mut seen = std::collections::HashSet::new();
    chosen.retain(|title| seen.insert(title.id.clone()));
    chosen
}

impl App {
    pub fn watch_for_rest(&self) {
        self.resting.beat.start(TimerMode::Repeated, Duration::from_secs(4), || with(App::rest_beat));
    }

    fn rest_beat(&mut self) {
        // Someone reads a code, types, or waits for these.
        let busy = matches!(
            self.screen,
            Screen::Player
                | Screen::Wall
                | Screen::Site
                | Screen::Splash
                | Screen::Welcome
                | Screen::Account
                | Screen::Party
                | Screen::Addons
                | Screen::Song
        ) || self.typing_key;
        if busy || !self.store.data.settings.resting {
            self.resting.stirred = Instant::now();
            return;
        }
        match self.resting.since {
            None if self.resting.stirred.elapsed() > self.resting.waits => self.begin_rest(),
            Some(_) => {
                let time = crate::clock::now();
                self.ui(|ui| {
                    if ui.get_rest_clock() != time.as_str() {
                        ui.set_rest_clock(time.into());
                    }
                });
            }
            None => {}
        }
    }

    fn begin_rest(&mut self) {
        let shelves = self.shelves.iter().flat_map(|shelf| shelf.items.iter()).filter_map(|item| item.title().cloned());
        let mut titles = worth_showing(shelves);
        if titles.is_empty() {
            // Nothing to show yet, so it looks again later.
            self.resting.stirred = Instant::now();
            return;
        }
        titles.shuffle(&mut rand::rng());
        titles.truncate(MOST);
        (self.resting.titles, self.resting.at) = (titles, 0);
        self.resting.since = Some(Instant::now());
        self.next_rest();
    }

    /// Loads the next title's art, and shows it once it is there.
    fn next_rest(&mut self) {
        self.resting.turn += 1;
        let turn = self.resting.turn;
        let index = self.resting.at;
        let Some(title) = self.resting.titles.get(index % self.resting.titles.len().max(1)).cloned() else { return };
        self.resting.at += 1;
        let width = if self.tv { 1280 } else { 1920 };
        let (client, folder) = (self.client.clone(), self.pictures_folder());
        self.spawn(async move {
            let load = async |url: Option<String>| pictures::download(&client, &folder, &url?).await.ok();
            let art = load(title.backdrop.clone().or_else(|| title.poster.clone())).await;
            let logo = load(title.logo.clone()).await;
            let made = tokio::task::spawn_blocking(move || {
                let logo = logo.and_then(|bytes| art::picture(&bytes, art::Shape::Logo, 640).ok());
                Some((art::whole(&art?, width).ok()?, logo))
            });
            let made = made.await.ok().flatten();
            let shown = made.is_some();
            post(move |app| {
                if app.resting.turn == turn
                    && app.resting.on()
                    && let Some((art, logo)) = made
                {
                    let logo = logo.map(Image::from_rgba8);
                    app.show_rest(&title, Image::from_rgb8(art), logo, index);
                }
            });
            tokio::time::sleep(if shown { TITLE_STAYS } else { Duration::from_secs(2) }).await;
            post(move |app| {
                if app.resting.turn == turn && app.resting.on() {
                    app.next_rest();
                }
            });
        });
    }

    fn show_rest(&mut self, title: &Title, art: Image, logo: Option<Image>, index: usize) {
        let first = self.ui(|ui| !ui.get_resting()).unwrap_or(true);
        let rest = Rest {
            title: title.name.as_str().into(),
            facts: title.facts().join("  ·  ").into(),
            has_logo: logo.is_some(),
            logo: logo.unwrap_or_default(),
            art,
            corner: (index % 4) as i32,
        };
        self.ui(|ui| {
            let front = !ui.get_rest_front();
            if front {
                ui.set_rest_b(rest)
            } else {
                ui.set_rest_a(rest)
            }
            ui.set_rest_front(front);
            ui.set_rest_clock(crate::clock::now().into());
            ui.set_resting(true);
        });
        if first {
            // What moves behind it can stop.
            self.live();
        }
    }

    /// Someone is there. True when the app was resting, so that the button that woke it does nothing else.
    pub fn stir(&mut self) -> bool {
        self.resting.stirred = Instant::now();
        self.resting.touched = Instant::now();
        crate::wallpaper::hands_on();
        crate::pace::touched();
        if self.resting.since.take().is_none() {
            return false;
        }
        self.resting.turn += 1;
        self.resting.titles.clear();
        let shown = self.ui(|ui| {
            let shown = ui.get_resting();
            ui.set_resting(false);
            shown
        });
        self.live();
        // Its art is large. It goes once the screen has faded in again.
        Timer::single_shot(Duration::from_secs(1), || {
            with(|app| {
                if !app.resting.on() {
                    app.ui(|ui| {
                        ui.set_rest_a(Rest::default());
                        ui.set_rest_b(Rest::default());
                    });
                }
            });
        });
        shown == Some(true)
    }

    /// The pointer moved over the resting screen. It also counts as moved when that appears under it.
    pub fn rest_pointer(&mut self) {
        if self.resting.since.is_some_and(|since| since.elapsed() > Duration::from_secs(3)) {
            self.stir();
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn shows_wide_art_first_and_each_title_once() {
        let title = |id: &str, poster: bool, backdrop: bool| Title {
            id: id.into(),
            poster: poster.then(|| "p".into()),
            backdrop: backdrop.then(|| "b".into()),
            ..Title::default()
        };
        let ids = |titles: Vec<Title>| {
            worth_showing(titles.into_iter()).into_iter().map(|title| title.id).collect::<Vec<_>>().join(" ")
        };
        assert_eq!(ids(vec![title("a", true, false), title("b", true, true), title("b", true, true)]), "b");
        assert_eq!(ids(vec![title("a", true, false), title("c", false, false)]), "a");
        assert_eq!(ids(vec![title("c", false, false)]), "");
    }
}
