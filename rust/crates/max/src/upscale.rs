//! AI upscaling on desktop: which model mpv runs, so that the picture stays smooth.
//!
//! `docs/upscaling.md` has the rules and the models' licences. On Android TV, `Upscaler.kt` follows
//! the same rules.

use serde::{Deserialize, Serialize};

use crate::titles::Title;

/// How much of each frame's time the graphics card may spend on the picture.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Mode {
    #[default]
    Off,
    Saver,
    Balanced,
    Best,
}

impl Mode {
    pub const ALL: [Self; 4] = [Self::Off, Self::Saver, Self::Balanced, Self::Best];

    pub fn name(self) -> &'static str {
        match self {
            Self::Off => "Off",
            Self::Saver => "Battery saver",
            Self::Balanced => "Balanced",
            Self::Best => "Best picture",
        }
    }

    #[cfg(not(target_os = "android"))]
    fn frame_share(self) -> f64 {
        match self {
            Self::Off => 0.0,
            Self::Saver => 0.15,
            Self::Balanced => 0.35,
            Self::Best => 0.6,
        }
    }
}

/// Anime gets models that learned from drawings.
pub fn is_anime(title: &Title) -> bool {
    ["kitsu:", "mal:", "anilist:"].iter().any(|start| title.id.starts_with(start))
        || title.genres.iter().any(|genre| genre.eq_ignore_ascii_case("anime"))
}

#[cfg(not(target_os = "android"))]
pub use desktop::{Picture, Upscaler};

#[cfg(not(target_os = "android"))]
mod desktop {
    use std::collections::HashMap;
    use std::io;
    use std::path::{Path, PathBuf};
    use std::sync::Arc;

    use super::Mode;
    use crate::models::Set;

    /// The models double the picture, which only shows when it is stretched by more than this.
    const MIN_SCALE: f64 = 1.3;

    /// The most of one shown picture's time that a frame may take while others are filled in.
    const FILLED_SHARE: f64 = 0.5;

    /// The playing video, as mpv sees it.
    #[derive(Debug, Clone, Copy, PartialEq)]
    pub struct Picture {
        pub width: f64,
        pub height: f64,
        /// Zero when unknown.
        pub frame_rate: f64,
        /// Pictures a second while some are filled in between the frames. Zero when none are.
        pub pictures: f64,
        pub hdr: bool,
        pub view_width: f64,
        pub view_height: f64,
    }

    /// Starts with the lightest model and moves to the best one that fits, going by measured times.
    pub struct Upscaler {
        models: Arc<Set>,
        current: Option<usize>,
        /// Milliseconds per million video pixels, for the models that ran, by their file's checksum.
        measured: HashMap<String, f64>,
    }

    impl Default for Upscaler {
        fn default() -> Self {
            Self { models: Arc::new(Set::built_in()), current: None, measured: HashMap::new() }
        }
    }

    impl Upscaler {
        /// Call about once a second while a video plays. `spent` is the graphics card's time for one
        /// frame with the current model, in milliseconds, once it is known. Returns whether the model changed.
        pub fn choose(&mut self, mode: Mode, anime: bool, picture: Picture, spent: Option<f64>) -> bool {
            let million_pixels = picture.width * picture.height / 1e6;
            if let (Some(model), Some(spent)) = (self.current, spent)
                && million_pixels > 0.0
            {
                self.measured.insert(self.models.models[model].sum.clone(), spent / million_pixels);
            }
            let next = self.best(mode, anime, picture, million_pixels);
            let changed = next != self.current;
            if changed {
                self.current = next;
            }
            changed
        }

        /// A new video starts without a model. What was measured stays.
        pub fn restart(&mut self) {
            self.current = None;
        }

        /// Takes newer models, unless one is in use.
        pub fn take_models(&mut self, models: &Arc<Set>) {
            if self.current.is_none() {
                self.models = models.clone();
            }
        }

        /// Whether a model runs that didn't come with the app.
        pub fn newer(&self) -> bool {
            self.on() && self.models.folder.is_some()
        }

        /// The number of the set in use.
        pub fn set(&self) -> u32 {
            self.models.number
        }

        pub fn on(&self) -> bool {
            self.current.is_some()
        }

        /// The current model as a file that mpv can read.
        pub fn file(&self, folder: &Path) -> io::Result<Option<PathBuf>> {
            self.current.map(|model| self.models.path(model, folder)).transpose()
        }

        fn best(&self, mode: Mode, anime: bool, picture: Picture, million_pixels: f64) -> Option<usize> {
            let scale = (picture.view_width / picture.width).min(picture.view_height / picture.height);
            if mode == Mode::Off || picture.hdr || million_pixels <= 0.0 || scale <= MIN_SCALE {
                return None;
            }
            let rate = if picture.frame_rate > 0.0 { picture.frame_rate } else { 30.0 };
            let usual = 1000.0 / rate * mode.frame_share();
            // Each frame is upscaled once. If that took longer than half a picture, the filled in ones would come late.
            let most = if picture.pictures > 0.0 { 1000.0 / picture.pictures * FILLED_SHARE } else { usual };
            let budget = usual.min(most) / million_pixels;
            let models = if anime { &self.models.anime } else { &self.models.film };
            let lightest = models.last();
            // Without any time yet, only the lightest is safe to try.
            let fits = |model: usize| self.time(model).map_or(Some(&model) == lightest, |time| time <= budget);
            models.iter().copied().find(|model| fits(*model))
        }

        /// Measured, or guessed from the model with the closest amount of work that was.
        fn time(&self, model: usize) -> Option<f64> {
            let models = &self.models.models;
            let wanted = &models[model];
            let apart = |work: f64| (work / wanted.work).ln().abs();
            models
                .iter()
                .filter_map(|known| Some((known, self.measured.get(&known.sum)?)))
                .min_by(|(one, _), (other, _)| apart(one.work).total_cmp(&apart(other.work)))
                .map(|(known, time)| time * wanted.work / known.work)
        }
    }

    #[cfg(test)]
    mod tests {
        use super::*;
        use std::fs;

        const HD: Picture = Picture {
            width: 1280.0,
            height: 720.0,
            frame_rate: 24.0,
            pictures: 0.0,
            hdr: false,
            view_width: 2560.0,
            view_height: 1440.0,
        };

        fn name(upscaler: &Upscaler) -> Option<String> {
            upscaler.current.map(|model| upscaler.models.models[model].file.clone())
        }

        /// Runs a graphics card that needs `speed` milliseconds per million multiplied pixels.
        fn settle(upscaler: &mut Upscaler, mode: Mode, anime: bool, speed: f64) -> Option<String> {
            for _ in 0..20 {
                let spent = upscaler.current.map(|model| upscaler.models.models[model].work * speed * 1.28 * 0.72);
                upscaler.choose(mode, anime, HD, spent);
            }
            name(upscaler)
        }

        #[test]
        fn a_faster_card_gets_a_better_model() {
            let film = |speed| settle(&mut Upscaler::default(), Mode::Balanced, false, speed).unwrap_or_default();
            assert_eq!(film(0.0001), "FSRCNNX_x2_16-0-4-1.glsl");
            assert_eq!(film(0.005), "FSRCNNX_x2_8-0-4-1.glsl");
            assert_eq!(film(0.01), "Anime4K_Upscale_CNN_x2_S.glsl");
            assert_eq!(film(0.1), "");
            let anime = settle(&mut Upscaler::default(), Mode::Balanced, true, 0.0001);
            assert_eq!(anime.as_deref(), Some("ArtCNN_C4F16.glsl"));
        }

        #[test]
        fn leaves_time_for_the_pictures_in_between() {
            let mut upscaler = Upscaler::default();
            settle(&mut upscaler, Mode::Best, false, 0.005);
            let alone = upscaler.current.map(|model| upscaler.models.models[model].work);
            upscaler.choose(Mode::Best, false, Picture { pictures: 240.0, ..HD }, None);
            let shared = upscaler.current.map(|model| upscaler.models.models[model].work);
            assert!(shared < alone, "{shared:?} {alone:?}");
        }

        #[test]
        fn starts_light_and_stays_there_without_times() {
            let mut upscaler = Upscaler::default();
            for turn in 0..10 {
                assert_eq!(upscaler.choose(Mode::Best, false, HD, None), turn == 0);
            }
            assert_eq!(name(&upscaler).as_deref(), Some("Anime4K_Upscale_CNN_x2_S.glsl"));
        }

        #[test]
        fn leaves_hdr_and_pictures_that_fit_alone() {
            let mut upscaler = Upscaler::default();
            assert!(!upscaler.choose(Mode::Best, false, Picture { hdr: true, ..HD }, None));
            assert!(!upscaler.choose(Mode::Best, false, Picture { view_width: 1400.0, ..HD }, None));
            assert!(!upscaler.choose(Mode::Off, false, HD, None));
            assert!(upscaler.choose(Mode::Best, false, HD, None));
        }

        #[test]
        fn a_changed_model_file_is_written_again() {
            let folder = std::env::temp_dir().join(format!("nuvio-max-models-{}", std::process::id()));
            let mut upscaler = Upscaler::default();
            upscaler.choose(Mode::Best, false, HD, None);
            let file = upscaler.file(&folder).unwrap().unwrap();
            fs::write(&file, "half").unwrap();
            upscaler.file(&folder).unwrap();
            assert!(fs::read_to_string(&file).unwrap().len() > 10_000);
            fs::remove_dir_all(folder).unwrap();
        }
    }
}
