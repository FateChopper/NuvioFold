//! Smooth motion: how many pictures a second a film is shown with.
//!
//! On computers mpv draws every frame of the film once, with all that sharpens it, into a texture. The pictures in
//! between are worked out from two of those, for the moment the screen shows them. This part decides which picture is
//! due and when the graphics card needs less to do, `motion/draw.rs` draws. On Android TV `MotionVideoEffect.kt` does
//! both.

#[cfg(not(target_os = "android"))]
mod draw;
#[cfg(not(target_os = "android"))]
mod fill;

#[cfg(not(target_os = "android"))]
pub use fill::{Filler, WORDS};

use crate::store::Settings;

/// Offered by name. Any other number is the viewer's own.
const RATES: [u32; 3] = [60, 120, 240];
/// What the viewer's own number may be.
const OWN: std::ops::RangeInclusive<u32> = 30..=500;
/// The viewer's own number before they chose one.
pub const FIRST_OWN: u32 = 90;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Smooth {
    Off,
    /// Every frame stays equally long, and no pictures are added.
    Even,
    /// Pictures are filled in, up to this many a second.
    Fill(u32),
}

impl Smooth {
    pub fn of(settings: &Settings) -> Self {
        match (settings.smooth_motion, settings.motion_rate) {
            (false, _) => Self::Off,
            (true, 0) => Self::Even,
            (true, rate) => Self::Fill(rate.clamp(*OWN.start(), *OWN.end())),
        }
    }

    fn keep(self, settings: &mut Settings) {
        settings.smooth_motion = self != Self::Off;
        settings.motion_rate = self.rate();
    }

    /// 0 when no pictures are filled in.
    pub fn rate(self) -> u32 {
        if let Self::Fill(rate) = self { rate } else { 0 }
    }

    pub fn name(self) -> String {
        match self {
            Self::Off => "Off".to_owned(),
            Self::Even => "Even pace".to_owned(),
            Self::Fill(rate) if self.is_own() => format!("Your own: {rate}"),
            Self::Fill(rate) => format!("{rate} a second"),
        }
    }

    /// Whether it is a number of the viewer's own.
    pub fn is_own(self) -> bool {
        matches!(self, Self::Fill(rate) if !RATES.contains(&rate))
    }
}

/// All there is to choose from. The viewer's own number is the last.
pub fn choices(settings: &Settings) -> Vec<Smooth> {
    let mut all = vec![Smooth::Off, Smooth::Even];
    all.extend(RATES.map(Smooth::Fill));
    all.push(Smooth::Fill(settings.own_rate));
    all
}

/// The next or previous choice.
pub fn step(settings: &mut Settings, forward: bool) {
    let all = choices(settings);
    let now = Smooth::of(settings);
    let at = all.iter().position(|choice| *choice == now).unwrap_or(all.len() - 1);
    all[(at + if forward { 1 } else { all.len() - 1 }) % all.len()].keep(settings);
}

/// Takes a number that was typed. False when it isn't one that can be used.
pub fn type_own(settings: &mut Settings, text: &str) -> bool {
    let Some(rate) = text.trim().parse().ok().filter(|rate| OWN.contains(rate)) else { return false };
    if !RATES.contains(&rate) {
        settings.own_rate = rate;
    }
    Smooth::Fill(rate).keep(settings);
    true
}

/// Every how many pictures of the screen a new one is shown, so that each stays up equally long.
#[cfg(not(target_os = "android"))]
pub fn every(screen: f64, wanted: u32) -> u32 {
    let ratio = screen / f64::from(wanted.max(1));
    if ratio <= 1.0 {
        return 1;
    }
    // The nearer one, as a ratio.
    let (fewer, more) = (ratio.floor(), ratio.ceil());
    if ratio / fewer <= more / ratio { fewer as u32 } else { more as u32 }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_choices_go_round_and_keep_the_viewers_own() {
        let mut settings = Settings::default();
        let mut seen = Vec::new();
        for _ in 0..6 {
            seen.push(Smooth::of(&settings).name());
            step(&mut settings, true);
        }
        assert_eq!(seen, ["Off", "Even pace", "60 a second", "120 a second", "240 a second", "Your own: 90"]);
        assert_eq!(Smooth::of(&settings), Smooth::Off);
        step(&mut settings, false);
        assert_eq!(Smooth::of(&settings), Smooth::Fill(90));
        // What was on before there were numbers stays what it was.
        assert_eq!(Smooth::of(&Settings { smooth_motion: true, ..Settings::default() }), Smooth::Even);
    }

    #[test]
    fn numbers_of_ones_own() {
        let mut settings = Settings::default();
        assert!(type_own(&mut settings, " 144 "));
        assert_eq!(Smooth::of(&settings).name(), "Your own: 144");
        assert!(type_own(&mut settings, "120"));
        assert_eq!((Smooth::of(&settings), settings.own_rate), (Smooth::Fill(120), 144));
        assert!(!type_own(&mut settings, "9000") && !type_own(&mut settings, "fast"));
    }

    #[cfg(not(target_os = "android"))]
    #[test]
    fn pictures_stay_up_equally_long() {
        assert_eq!(every(60.0, 60), 1);
        assert_eq!(every(59.94, 60), 1);
        assert_eq!(every(60.0, 240), 1);
        assert_eq!(every(144.0, 60), 2);
        assert_eq!(every(143.98, 48), 3);
        assert_eq!(every(240.0, 120), 2);
        assert_eq!(every(165.0, 120), 1);
    }
}
