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
    /// Everything the card can do: also a second model, sharper colours and AMD's FSR.
    Maximum,
}

impl Mode {
    pub const ALL: [Self; 5] = [Self::Off, Self::Saver, Self::Balanced, Self::Best, Self::Maximum];

    pub fn name(self) -> &'static str {
        match self {
            Self::Off => "Off",
            Self::Saver => "Battery saver",
            Self::Balanced => "Balanced",
            Self::Best => "Best picture",
            Self::Maximum => "Maximum",
        }
    }

    #[cfg(not(target_os = "android"))]
    fn frame_share(self) -> f64 {
        match self {
            Self::Off => 0.0,
            Self::Saver => 0.15,
            Self::Balanced => 0.35,
            Self::Best => 0.6,
            Self::Maximum => 0.8,
        }
    }
}

/// How much FSR sharpens the finished picture.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum Sharpness {
    /// The strongest while upscaling is set to the maximum, and otherwise none.
    #[default]
    Auto,
    Off,
    Low,
    Medium,
    Strongest,
}

impl Sharpness {
    pub const ALL: [Self; 5] = [Self::Auto, Self::Off, Self::Low, Self::Medium, Self::Strongest];

    pub fn name(self) -> &'static str {
        match self {
            Self::Auto => "Automatic",
            Self::Off => "Off",
            Self::Low => "Low",
            Self::Medium => "Medium",
            Self::Strongest => "Strongest",
        }
    }

    /// In percent of what FSR can do. `stretched` is whether the video is smaller than its place on the screen.
    #[cfg(not(target_os = "android"))]
    pub fn percent(self, mode: Mode, anime: bool, stretched: bool) -> u32 {
        match self {
            // The model for anime sharpens by itself.
            Self::Auto if mode == Mode::Maximum && stretched => {
                if anime {
                    40
                } else {
                    100
                }
            }
            Self::Auto | Self::Off => 0,
            Self::Low => 40,
            Self::Medium => 60,
            Self::Strongest => 100,
        }
    }
}

/// Anime gets models that learned from drawings.
pub fn is_anime(title: &Title) -> bool {
    ["kitsu:", "mal:", "anilist:"].iter().any(|start| title.id.starts_with(start))
        || title.genres.iter().any(|genre| genre.eq_ignore_ascii_case("anime"))
}

#[cfg(not(target_os = "android"))]
pub use desktop::{Picture, Upscaler, sharpener};

#[cfg(not(target_os = "android"))]
mod desktop {
    use std::collections::HashMap;
    use std::io;
    use std::path::{Path, PathBuf};
    use std::sync::Arc;

    use super::Mode;
    use crate::models::{Set, written};

    /// The models double the picture, which only shows when it is stretched by more than this.
    const MIN_SCALE: f64 = 1.3;
    /// Below this, the picture isn't really stretched.
    const SAME_SIZE: f64 = 1.01;
    /// Roughly what FSR and the colour step do, counted like a model's work.
    const FSR_WORK: f64 = 400.0;

    const COLOUR: &str = include_str!("picture/colour.glsl");
    const FSR_UPSCALE: &str = include_str!("picture/fsr-upscale.glsl");
    const FSR_SHARPEN: &str = include_str!("picture/fsr-sharpen.glsl");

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

    impl Picture {
        fn scale(&self) -> f64 {
            (self.view_width / self.width).min(self.view_height / self.height)
        }

        pub fn stretched(&self) -> bool {
            self.scale() > SAME_SIZE
        }
    }

    /// FSR's sharpening as a file that mpv can read.
    pub fn sharpener(percent: u32, folder: &Path) -> io::Result<Option<PathBuf>> {
        if percent == 0 {
            return Ok(None);
        }
        let text = FSR_SHARPEN
            .replace("#define SHARPNESS 1.0", &format!("#define SHARPNESS {:.2}", f64::from(percent) / 100.0));
        written(folder, &format!("fsr-sharpen-{percent}.glsl"), &text).map(Some)
    }

    /// What runs for one video: models one after the other, as places in the set. With the highest quality, FSR and
    /// the colour step come with them, and an empty one is those alone.
    #[derive(Debug, Clone, PartialEq)]
    struct Plan {
        models: Vec<usize>,
        maximum: bool,
    }

    /// Starts with the lightest plan and moves to the best one that fits, going by measured times.
    pub struct Upscaler {
        models: Arc<Set>,
        current: Option<Plan>,
        /// The work of the plans that ran and their milliseconds per million video pixels, by their files' checksums.
        measured: HashMap<String, (f64, f64)>,
        /// The graphics card refused a shader of the app, so only the plain models are left.
        plain: bool,
    }

    impl Default for Upscaler {
        fn default() -> Self {
            Self { models: Arc::new(Set::built_in()), current: None, measured: HashMap::new(), plain: false }
        }
    }

    impl Upscaler {
        /// Call about once a second while a video plays. `spent` is the graphics card's time for one
        /// frame with the current plan, in milliseconds, once it is known. Returns whether the plan changed.
        pub fn choose(&mut self, mode: Mode, anime: bool, picture: Picture, spent: Option<f64>) -> bool {
            let million_pixels = picture.width * picture.height / 1e6;
            if let (Some(plan), Some(spent)) = (&self.current, spent)
                && million_pixels > 0.0
            {
                self.measured.insert(self.name(plan), (self.work(plan), spent / million_pixels));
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

        /// Leaves out everything but the plain models from now on.
        pub fn go_plain(&mut self) {
            self.plain = true;
        }

        pub fn plain(&self) -> bool {
            self.plain
        }

        /// The number of the set in use.
        pub fn set(&self) -> u32 {
            self.models.number
        }

        pub fn on(&self) -> bool {
            self.current.is_some()
        }

        /// The current plan as files that mpv can read, in the order they run.
        pub fn files(&self, folder: &Path) -> io::Result<Vec<PathBuf>> {
            let Some(plan) = &self.current else { return Ok(Vec::new()) };
            let mut files = Vec::new();
            if plan.maximum {
                files.push(written(folder, "colour.glsl", COLOUR)?);
            }
            for model in &plan.models {
                files.push(self.models.path(*model, folder)?);
            }
            if plan.maximum {
                // It takes over what the models leave, and skips a picture that is large enough by then.
                files.push(written(folder, "fsr-upscale.glsl", FSR_UPSCALE)?);
            }
            Ok(files)
        }

        fn best(&self, mode: Mode, anime: bool, picture: Picture, million_pixels: f64) -> Option<Plan> {
            if mode == Mode::Off || million_pixels <= 0.0 {
                return None;
            }
            let rate = if picture.frame_rate > 0.0 { picture.frame_rate } else { 30.0 };
            let usual = 1000.0 / rate * mode.frame_share();
            // Each frame is upscaled once. If that took longer than half a picture, the filled in ones would come late.
            let most = if picture.pictures > 0.0 { 1000.0 / picture.pictures * FILLED_SHARE } else { usual };
            let budget = usual.min(most) / million_pixels;
            let plans = self.plans(mode, anime, picture);
            let lightest = plans.last();
            // Without any time yet, only the lightest is safe to try.
            let fits = |plan: &&Plan| self.time(plan).map_or(Some(*plan) == lightest, |time| time <= budget);
            plans.iter().find(fits).cloned()
        }

        /// What makes sense for this video, best first.
        fn plans(&self, mode: Mode, anime: bool, picture: Picture) -> Vec<Plan> {
            let set = &self.models;
            let scale = picture.scale();
            let models = scale > MIN_SCALE && !picture.hdr;
            if mode != Mode::Maximum || self.plain {
                let single = if anime { &set.anime } else { &set.film };
                return single
                    .iter()
                    .filter(|_| models)
                    .map(|model| Plan { models: vec![*model], maximum: false })
                    .collect();
            }
            let chains = if anime { &set.maximum_anime } else { &set.maximum_film };
            // Every model doubles the picture, and the last one has to have something left to do.
            let useful = |chain: &&Vec<usize>| models && scale / 2f64.powi(chain.len() as i32 - 1) > MIN_SCALE;
            let fsr = picture.stretched().then(Vec::new);
            chains.iter().filter(useful).cloned().chain(fsr).map(|models| Plan { models, maximum: true }).collect()
        }

        fn name(&self, plan: &Plan) -> String {
            let start = if plan.maximum { "maximum" } else { "" };
            plan.models.iter().fold(start.to_owned(), |name, model| name + " " + &self.models.models[*model].sum)
        }

        /// Multiplications per video pixel. Every model gets four times the pixels of the one before.
        fn work(&self, plan: &Plan) -> f64 {
            let extra = if plan.maximum { FSR_WORK } else { 0.0 };
            let models = plan.models.iter().zip(0..);
            extra + models.map(|(model, step)| self.models.models[*model].work * 4f64.powi(step)).sum::<f64>()
        }

        /// Measured, or guessed from the plan with the closest amount of work that was.
        fn time(&self, plan: &Plan) -> Option<f64> {
            if let Some((_, time)) = self.measured.get(&self.name(plan)) {
                return Some(*time);
            }
            let wanted = self.work(plan);
            let apart = |work: f64| (work / wanted).ln().abs();
            self.measured
                .values()
                .min_by(|(one, _), (other, _)| apart(*one).total_cmp(&apart(*other)))
                .map(|(work, time)| time * wanted / work)
        }
    }

    #[cfg(test)]
    mod tests {
        use std::fs;

        use super::super::Sharpness;
        use super::*;

        const HD: Picture = Picture {
            width: 1280.0,
            height: 720.0,
            frame_rate: 24.0,
            pictures: 0.0,
            hdr: false,
            view_width: 2560.0,
            view_height: 1440.0,
        };

        const SD: Picture = Picture { width: 720.0, height: 405.0, ..HD };

        /// The files of the models, with a plus between them.
        fn name(upscaler: &Upscaler) -> Option<String> {
            let file = |model: &usize| upscaler.models.models[*model].file.clone();
            upscaler.current.as_ref().map(|plan| plan.models.iter().map(file).collect::<Vec<_>>().join("+"))
        }

        /// Runs a graphics card that needs `speed` milliseconds per million multiplied pixels.
        fn settle(upscaler: &mut Upscaler, mode: Mode, anime: bool, speed: f64) -> Option<String> {
            settle_on(upscaler, mode, anime, speed, HD)
        }

        fn settle_on(up: &mut Upscaler, mode: Mode, anime: bool, speed: f64, picture: Picture) -> Option<String> {
            let pixels = picture.width * picture.height / 1e6;
            for _ in 0..20 {
                let spent = up.current.as_ref().map(|plan| up.work(plan) * speed * pixels);
                up.choose(mode, anime, picture, spent);
            }
            name(up)
        }

        #[test]
        fn the_maximum_runs_as_many_models_as_the_stretch_and_the_card_allow() {
            let run = |speed, anime, picture| settle_on(&mut Upscaler::default(), Mode::Maximum, anime, speed, picture);
            let film = |speed, picture| run(speed, false, picture);
            assert_eq!(film(0.0001, SD).as_deref(), Some("FSRCNNX_x2_16-0-4-1.glsl+FSRCNNX_x2_8-0-4-1.glsl"));
            // Twice the size needs one.
            assert_eq!(film(0.0001, HD).as_deref(), Some("FSRCNNX_x2_16-0-4-1.glsl"));
            assert_eq!(film(0.01, SD).as_deref(), Some("FSRCNNX_x2_16-0-4-1.glsl"));
            let anime = run(0.0001, true, SD);
            assert_eq!(anime.as_deref(), Some("ArtCNN_C4F16_DS.glsl+Anime4K_Upscale_CNN_x2_M.glsl"));
            // FSR alone, and nothing at all.
            assert_eq!(film(0.05, HD).as_deref(), Some(""));
            assert_eq!(film(0.5, HD), None);
        }

        #[test]
        fn fsr_takes_what_the_models_leave_alone() {
            let mut upscaler = Upscaler::default();
            assert_eq!(
                settle_on(&mut upscaler, Mode::Maximum, false, 0.0001, Picture { hdr: true, ..HD }).as_deref(),
                Some("")
            );
            let nearly = Picture { view_width: 1400.0, ..HD };
            assert_eq!(settle_on(&mut upscaler, Mode::Maximum, false, 0.0001, nearly).as_deref(), Some(""));
            let same = Picture { view_width: 1280.0, view_height: 720.0, ..HD };
            assert_eq!(settle_on(&mut upscaler, Mode::Maximum, false, 0.0001, same), None);
        }

        #[test]
        fn a_card_that_refuses_a_shader_keeps_the_plain_models() {
            let folder = tempfile::tempdir().unwrap();
            let mut upscaler = Upscaler::default();
            settle(&mut upscaler, Mode::Maximum, false, 0.0001);
            assert_eq!(upscaler.files(folder.path()).unwrap().len(), 3);
            upscaler.go_plain();
            assert_eq!(
                settle(&mut upscaler, Mode::Maximum, false, 0.0001).as_deref(),
                Some("FSRCNNX_x2_16-0-4-1.glsl")
            );
            assert_eq!(upscaler.files(folder.path()).unwrap().len(), 1);
        }

        #[test]
        fn sharpens_as_much_as_asked() {
            let folder = tempfile::tempdir().unwrap();
            assert_eq!(Sharpness::Auto.percent(Mode::Maximum, false, true), 100);
            assert_eq!(Sharpness::Auto.percent(Mode::Maximum, false, false), 0);
            assert_eq!(Sharpness::Auto.percent(Mode::Best, false, true), 0);
            assert_eq!(Sharpness::Low.percent(Mode::Off, false, false), 40);
            assert!(sharpener(0, folder.path()).unwrap().is_none());
            for (percent, wanted) in [(40, "SHARPNESS 0.40\n"), (100, "SHARPNESS 1.00\n")] {
                let file = sharpener(percent, folder.path()).unwrap().unwrap();
                assert!(fs::read_to_string(file).unwrap().contains(wanted));
            }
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
            let alone = upscaler.current.as_ref().map(|plan| upscaler.work(plan));
            upscaler.choose(Mode::Best, false, Picture { pictures: 240.0, ..HD }, None);
            let shared = upscaler.current.as_ref().map(|plan| upscaler.work(plan));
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
            let file = upscaler.files(&folder).unwrap().remove(0);
            fs::write(&file, "half").unwrap();
            upscaler.files(&folder).unwrap();
            assert!(fs::read_to_string(&file).unwrap().len() > 10_000);
            fs::remove_dir_all(folder).unwrap();
        }
    }
}
