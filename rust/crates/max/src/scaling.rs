//! How finely mpv stretches the picture to the window and smooths its colour gradients, so that the graphics
//! card always keeps up.

/// From the lightest to the finest.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, PartialOrd, Ord)]
pub enum Scaling {
    Light,
    #[default]
    Good,
    Finest,
}

/// The share of a frame's time that a finer step may be expected to take, and the most that one may really take.
const TRY_BELOW: f64 = 0.35;
const LEAVE_ABOVE: f64 = 0.6;
/// The finest scaler reads about three times as many pixels as the good one.
const FINEST_COSTS: f64 = 3.0;

impl Scaling {
    pub fn name(self) -> &'static str {
        match self {
            Self::Light => "Light",
            Self::Good => "Good",
            Self::Finest => "Finest",
        }
    }

    /// mpv's options for it. All of them set the same ones, so any can follow any other.
    pub fn options(self) -> [(&'static str, &'static str); 7] {
        let (scale, dscale, fine, deband) = match self {
            Self::Light => ("bilinear", "bilinear", "no", "no"),
            Self::Good => ("lanczos", "hermite", "yes", "yes"),
            Self::Finest => ("ewa_lanczossharp", "hermite", "yes", "yes"),
        };
        [
            ("scale", scale),
            ("cscale", scale),
            ("dscale", dscale),
            ("correct-downscaling", fine),
            ("linear-downscaling", fine),
            // Rings around hard edges stay out of bright pictures.
            ("sigmoid-upscaling", fine),
            // Dark skies and fades lose their steps.
            ("deband", deband),
        ]
    }

    /// The step to go on with, when a frame took `spent` milliseconds and there are `frame` for each.
    pub fn next(self, spent: f64, frame: f64, gave_up: bool) -> Self {
        match self {
            Self::Finest if spent > frame * LEAVE_ABOVE => Self::Good,
            Self::Good if spent > frame * LEAVE_ABOVE => Self::Light,
            Self::Good if !gave_up && spent * FINEST_COSTS < frame * TRY_BELOW => Self::Finest,
            same => same,
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// Where a card ends up that needs this many milliseconds for each frame with the good scaler.
    fn settle(good: f64) -> Scaling {
        let (mut scaling, mut gave_up) = (Scaling::default(), false);
        for _ in 0..10 {
            let spent = match scaling {
                Scaling::Light => good / 4.0,
                Scaling::Good => good,
                // More than was expected.
                Scaling::Finest => good * 6.0,
            };
            let next = scaling.next(spent, 1000.0 / 24.0, gave_up);
            gave_up |= next < scaling;
            scaling = next;
        }
        scaling
    }

    #[test]
    fn each_card_gets_what_it_can_draw_in_time() {
        assert_eq!(settle(1.0), Scaling::Finest);
        // It looked fast enough and wasn't, so it steps back and stays there.
        assert_eq!(settle(4.7), Scaling::Good);
        assert_eq!(settle(15.0), Scaling::Good);
        assert_eq!(settle(40.0), Scaling::Light);
    }

    #[test]
    fn every_step_sets_the_same_options() {
        let names = |scaling: Scaling| scaling.options().map(|(name, _)| name);
        assert_eq!(names(Scaling::Light), names(Scaling::Good));
        assert_eq!(names(Scaling::Good), names(Scaling::Finest));
    }
}
