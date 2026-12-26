//! The title at the top of a screen: its facts, its ratings, and the scene and lights made from its art.

use std::sync::atomic::{AtomicU64, Ordering};
use std::time::Duration;

use slint::{ComponentHandle, Image, ModelRc};

use super::{App, Lights, Place, model, post, texts};
use crate::art::{self, Scene, Shape};
use crate::pictures;
use crate::sources;
use crate::titles::{Details, Title};
use crate::{Hero, Screen};

/// Counts the scenes that were asked for, so that only the newest is made.
static NEWEST: AtomicU64 = AtomicU64::new(0);

fn half(own: [u8; 3], new: [u8; 3]) -> [u8; 3] {
    [0, 1, 2].map(|at| own[at].midpoint(new[at]))
}

impl App {
    /// Shows a title at the top once the focus rests on it, so moving quickly stays smooth.
    pub fn hero(&mut self, title: Title, now: bool) {
        if self.hero_title.as_ref() == Some(&title) {
            return;
        }
        self.hero_turn += 1;
        self.hero_title = Some(title.clone());
        if now {
            self.set_hero(&title);
            return;
        }
        let turn = self.hero_turn;
        self.spawn(async move {
            tokio::time::sleep(Duration::from_millis(170)).await;
            post(move |app| {
                if app.hero_turn == turn {
                    app.set_hero(&title);
                }
            });
        });
    }

    /// Stops showing a title's art at the top, and one that was about to be shown.
    pub fn leave_hero(&mut self) {
        self.hero_turn += 1;
        self.hero_title = None;
        self.followed = None;
        #[cfg(not(target_os = "android"))]
        self.end_preview();
    }

    pub fn forget_details(&mut self) {
        self.known.clear();
        self.enriched.clear();
    }

    /// What is known of the title's ratings.
    fn scores(&self, title: &Title) -> ModelRc<crate::Score> {
        let known = self.known.get(&(title.kind.clone(), title.id.clone()));
        let known = known.or(self.details.as_ref().filter(|details| details.title.id == title.id));
        let mut scores = known.map(|details| details.scores.clone()).unwrap_or_default();
        if !title.rating.is_empty() && !scores.iter().any(|score| score.name == "IMDb") {
            scores.insert(0, crate::mdblist::Score::imdb(&title.rating));
        }
        let scores = scores.iter().map(|score| crate::Score {
            name: score.name.into(),
            value: score.value.as_str().into(),
            colour: slint::Color::from_argb_encoded(0xff00_0000 | score.colour),
            dark: score.dark,
        });
        model(scores.collect())
    }

    /// Shows ratings that came after the title itself.
    pub fn show_scores(&self, title: &Title) {
        let scores = self.scores(title);
        self.ui(|ui| {
            let mut hero = ui.get_hero();
            hero.scores = scores;
            ui.set_hero(hero);
        });
    }

    pub fn set_hero(&mut self, title: &Title) {
        self.draw_hero(title);
        // Lists often leave out the wide art and the story. The title's own page has them.
        if title.backdrop.is_none() || title.overview.is_empty() {
            self.look_up(title.clone());
        }
    }

    /// Shows a title at the top without asking for more of it. What was looked up already may still lack a picture.
    pub fn draw_hero(&mut self, title: &Title) {
        #[cfg(not(target_os = "android"))]
        self.preview(title);
        self.forget_places(|place| *place == Place::Logo);
        let hero = Hero {
            title: title.name.as_str().into(),
            meta: texts(title.facts()),
            scores: self.scores(title),
            overview: title.overview.as_str().into(),
            ..Hero::default()
        };
        self.ui(|ui| ui.set_hero(hero));
        if let Some(logo) = &title.logo {
            self.picture((logo.clone(), Shape::Logo), Place::Logo, true);
        }
        self.scene_of(Some(title), false);
    }

    /// Loads a title's details once, then updates whatever shows it.
    pub fn look_up(&mut self, title: Title) {
        let key = (title.kind.clone(), title.id.clone());
        if self.known.contains_key(&key) {
            self.learned(&title);
            return;
        }
        let (client, sources) = (self.client.clone(), self.sources.clone());
        let tmdb = self.store.data.settings.tmdb_key.clone();
        self.spawn(async move {
            let mut asked = title.clone();
            if !tmdb.is_empty() {
                asked.id = crate::tmdb::known_id(&client, &tmdb, &title).await;
            }
            let details = sources::details(&client, &sources, &asked).await;
            post(move |app| {
                let details = details.unwrap_or_else(|| Details { title: asked, ..Details::default() });
                if app.known.len() > 60 {
                    app.known.clear();
                    app.enriched.clear();
                }
                app.known.insert(key, details);
                app.learned(&title);
            });
        });
    }

    /// Replaces what is known about a title.
    pub fn know(&mut self, title: &Title, details: Details) {
        self.known.insert((title.kind.clone(), title.id.clone()), details);
    }

    /// What is known about a title already.
    #[cfg(not(target_os = "android"))]
    pub fn known_details(&self, title: &Title) -> Option<&Details> {
        self.known.get(&(title.kind.clone(), title.id.clone()))
    }

    fn learned(&mut self, title: &Title) {
        #[cfg(not(target_os = "android"))]
        self.preview_learned(title);
        let Some(details) = self.known.get(&(title.kind.clone(), title.id.clone())).cloned() else { return };
        if self.screen == Screen::Details {
            if self.title.id == title.id {
                self.show_details(details, title);
            }
        } else if self.hero_title.as_ref().is_some_and(|shown| shown.id == title.id) && details.title != *title {
            // Keep what the list said, so the same title isn't looked up again.
            let mut full = details.title;
            full.overview = if full.overview.is_empty() { " ".into() } else { full.overview };
            full.backdrop = full.backdrop.or_else(|| full.poster.clone());
            if full.backdrop.is_some() {
                self.draw_hero(&full);
            }
        }
    }

    /// Puts the picture made from a title's art behind everything. `quiet` keeps only its colours.
    pub fn scene_of(&mut self, title: Option<&Title>, quiet: bool) {
        self.scene_from(title.and_then(|title| title.backdrop.clone().or_else(|| title.poster.clone())), quiet);
    }

    /// The same for a picture that belongs to no title, such as a collection's.
    pub fn scene_from(&mut self, url: Option<String>, quiet: bool) {
        let width = pictures::scene_width(self.tv, self.window.upgrade().map_or(0, |it| it.window().size().width));
        let key = format!("{width}{} {}", if quiet { " quiet" } else { "" }, url.as_deref().unwrap_or_default());
        if self.scene_shown == key && !self.scenes.is_empty() {
            return;
        }
        self.scene_shown = key.clone();
        if let Some((_, picture, glass, lights)) = self.scenes.iter().find(|scene| scene.0 == key).cloned() {
            self.show_lights(lights);
            self.show_scene(picture, glass);
            return;
        }
        let turn = NEWEST.fetch_add(1, Ordering::Relaxed) + 1;
        let (client, folder) = (self.client.clone(), self.pictures.folder.clone());
        self.spawn(async move {
            let bytes = match &url {
                Some(url) => pictures::wide_art(&client, &folder, url, width).await.ok(),
                None => None,
            };
            let made = pictures::by_hand(move || {
                // The viewer moved on while this one waited.
                if NEWEST.load(Ordering::Relaxed) != turn {
                    return None;
                }
                let art = bytes.and_then(|bytes| art::scene(&bytes, width, quiet).ok());
                Some(art.unwrap_or_else(|| art::brand_scene(width)))
            });
            let Ok(Some(Scene { picture, glass, lights })) = made.await else { return };
            post(move |app| {
                let (picture, glass) = (Image::from_rgb8(picture), Image::from_rgb8(glass));
                app.scenes.push_back((key.clone(), picture.clone(), glass.clone(), lights));
                // One for a 4K screen is as large as four others.
                while app.scenes.len() > if width > 1920 { 3 } else { 4 } {
                    app.scenes.pop_front();
                }
                if app.scene_shown == key {
                    app.show_lights(lights);
                    app.show_scene(picture, glass);
                }
            });
        });
    }

    /// The picture behind the page isn't still being made.
    pub fn scene_is_there(&self) -> bool {
        self.scenes.iter().any(|scene| scene.0 == self.scene_shown)
    }

    /// Colours the moving lights like the art. A theme with colours of its own keeps half of them.
    fn show_lights(&self, lights: Lights) {
        let own = self.theme().lights();
        let [a, b] = match (own, lights) {
            (None, None) => [[58, 79, 208], [138, 79, 224]],
            (None, Some(lights)) => lights,
            (Some(own), None) => own,
            (Some(own), Some(lights)) => [half(own[0], lights[0]), half(own[1], lights[1])],
        };
        let colour = |[red, green, blue]: [u8; 3]| slint::Color::from_rgb_u8(red, green, blue);
        self.ui(|ui| {
            ui.set_tint_a(colour(a));
            ui.set_tint_b(colour(b));
        });
    }

    fn show_scene(&mut self, picture: Image, glass: Image) {
        crate::light::scene(&picture, &glass);
        crate::wallpaper::picture(&picture, &glass);
        self.scene_front = !self.scene_front;
        let front = self.scene_front;
        self.ui(|ui| {
            if front {
                ui.set_scene_b(picture);
            } else {
                ui.set_scene_a(picture);
            }
            ui.set_scene_front(front);
            ui.set_glass(glass);
        });
    }
}
