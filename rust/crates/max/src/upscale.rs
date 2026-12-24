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
    use std::path::{Path, PathBuf};
    use std::{fs, io};

    use super::Mode;

    struct Model {
        file: &'static str,
        text: &'static str,
        /// Multiplications per video pixel, for guessing its time from another model's.
        work: f64,
    }

    macro_rules! model {
        ($file:literal, $work:literal) => {
            Model { file: $file, text: include_str!(concat!("../models/", $file)), work: $work }
        };
    }

    const MODELS: [Model; 5] = [
        model!("Anime4K_Upscale_CNN_x2_S.glsl", 1008.0),
        model!("Anime4K_Upscale_CNN_x2_M.glsl", 2096.0),
        model!("FSRCNNX_x2_8-0-4-1.glsl", 2568.0),
        model!("FSRCNNX_x2_16-0-4-1.glsl", 9872.0),
        model!("ArtCNN_C4F16.glsl", 12240.0),
    ];
    /// Best first, as places in `MODELS`. The lightest one also beats plain scaling on film.
    const FILM: [usize; 3] = [3, 2, 0];
    const ANIME: [usize; 3] = [4, 1, 0];

    /// The models double the picture, which only shows when it is stretched by more than this.
    const MIN_SCALE: f64 = 1.3;

    /// The playing video, as mpv sees it.
    #[derive(Debug, Clone, Copy, PartialEq)]
    pub struct Picture {
        pub width: f64,
        pub height: f64,
        /// Zero when unknown.
        pub frame_rate: f64,
        pub hdr: bool,
        pub view_width: f64,
        pub view_height: f64,
    }

    /// Starts with the lightest model and moves to the best one that fits, going by measured times.
    #[derive(Default)]
    pub struct Upscaler {
        current: Option<usize>,
        /// Milliseconds per million video pixels, for the models that ran.
        measured: [Option<f64>; MODELS.len()],
    }

    impl Upscaler {
        /// Call about once a second while a video plays. `spent` is the graphics card's time for one
        /// frame with the current model, in milliseconds, once it is known. Returns whether the model changed.
        pub fn choose(&mut self, mode: Mode, anime: bool, picture: Picture, spent: Option<f64>) -> bool {
            let million_pixels = picture.width * picture.height / 1e6;
            if let (Some(model), Some(spent)) = (self.current, spent)
                && million_pixels > 0.0
            {
                self.measured[model] = Some(spent / million_pixels);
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

        pub fn on(&self) -> bool {
            self.current.is_some()
        }

        /// The current model as a file that mpv can read.
        pub fn file(&self, folder: &Path) -> io::Result<Option<PathBuf>> {
            let Some(model) = self.current.map(|model| &MODELS[model]) else { return Ok(None) };
            let file = folder.join(model.file);
            // Also replaces a file from another version or an interrupted write.
            if fs::read(&file).ok().as_deref() != Some(model.text.as_bytes()) {
                fs::create_dir_all(folder)?;
                fs::write(&file, model.text)?;
            }
            Ok(Some(file))
        }

        fn best(&self, mode: Mode, anime: bool, picture: Picture, million_pixels: f64) -> Option<usize> {
            let scale = (picture.view_width / picture.width).min(picture.view_height / picture.height);
            if mode == Mode::Off || picture.hdr || million_pixels <= 0.0 || scale <= MIN_SCALE {
                return None;
            }
            let rate = if picture.frame_rate > 0.0 { picture.frame_rate } else { 30.0 };
            let budget = 1000.0 / rate * mode.frame_share() / million_pixels;
            let models = if anime { ANIME } else { FILM };
            let lightest = models[models.len() - 1];
            // Without any time yet, only the lightest is safe to try.
            models.into_iter().find(|model| self.time(*model).map_or(*model == lightest, |time| time <= budget))
        }

        /// Measured, or guessed from the closest model that was.
        fn time(&self, model: usize) -> Option<f64> {
            self.measured[model].or_else(|| {
                let (known, time) = self
                    .measured
                    .iter()
                    .enumerate()
                    .filter_map(|(known, time)| Some((known, (*time)?)))
                    .min_by_key(|(known, _)| known.abs_diff(model))?;
                Some(time * MODELS[model].work / MODELS[known].work)
            })
        }
    }

    #[cfg(test)]
    mod tests {
        use super::*;

        const HD: Picture = Picture {
            width: 1280.0,
            height: 720.0,
            frame_rate: 24.0,
            hdr: false,
            view_width: 2560.0,
            view_height: 1440.0,
        };

        /// Runs a graphics card that needs `speed` milliseconds per million multiplied pixels.
        fn settle(upscaler: &mut Upscaler, mode: Mode, anime: bool, speed: f64) -> Option<&'static str> {
            for _ in 0..20 {
                let spent = upscaler.current.map(|model| MODELS[model].work * speed * 1.28 * 0.72);
                upscaler.choose(mode, anime, HD, spent);
            }
            upscaler.current.map(|model| MODELS[model].file)
        }

        #[test]
        fn a_faster_card_gets_a_better_model() {
            let film = |speed| settle(&mut Upscaler::default(), Mode::Balanced, false, speed);
            assert_eq!(film(0.0001), Some("FSRCNNX_x2_16-0-4-1.glsl"));
            assert_eq!(film(0.005), Some("FSRCNNX_x2_8-0-4-1.glsl"));
            assert_eq!(film(0.01), Some("Anime4K_Upscale_CNN_x2_S.glsl"));
            assert_eq!(film(0.1), None);
            let anime = settle(&mut Upscaler::default(), Mode::Balanced, true, 0.0001);
            assert_eq!(anime, Some("ArtCNN_C4F16.glsl"));
        }

        #[test]
        fn starts_light_and_stays_there_without_times() {
            let mut upscaler = Upscaler::default();
            for turn in 0..10 {
                assert_eq!(upscaler.choose(Mode::Best, false, HD, None), turn == 0);
            }
            assert_eq!(upscaler.current, Some(0));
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
            assert_eq!(fs::read_to_string(&file).unwrap(), MODELS[0].text);
            fs::remove_dir_all(folder).unwrap();
        }
    }
}
