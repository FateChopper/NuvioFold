//! The viewer's own theme, put together in Settings.

use serde::{Deserialize, Serialize};

/// Names of colours for the background, dark ones first.
pub const BACKGROUNDS: &[(&str, u32)] = &[
    ("Black", 0x00_0000),
    ("Night", 0x0B_0D17),
    ("Ink blue", 0x0B_1B3A),
    ("Deep sea", 0x04_2A38),
    ("Forest", 0x0C_2618),
    ("Olive", 0x25_2810),
    ("Coffee", 0x2A_1A12),
    ("Wine", 0x33_0B1C),
    ("Plum", 0x28_0F3D),
    ("Indigo", 0x1B_1464),
    ("Slate", 0x26_2E3A),
    ("Graphite", 0x1E_1E22),
    ("Snow", 0xF7_F8FB),
    ("Cream", 0xFB_F3E2),
    ("Blush", 0xFC_E9EC),
    ("Mint", 0xE3_F5EC),
    ("Sky", 0xE1_EFFB),
    ("Lilac", 0xEE_E8FB),
];
pub const ACCENTS: &[(&str, u32)] = &[
    ("Cyan", 0x46_E0F5),
    ("Blue", 0x3D_8BFF),
    ("Violet", 0x8B_6CFF),
    ("Purple", 0xB3_4DFF),
    ("Magenta", 0xF5_3DD2),
    ("Pink", 0xFF_6FA5),
    ("Red", 0xF2_3645),
    ("Coral", 0xFF_7256),
    ("Orange", 0xFF_9330),
    ("Gold", 0xF5_C344),
    ("Yellow", 0xFF_E94A),
    ("Lime", 0xA9_E83C),
    ("Green", 0x2F_C96B),
    ("Teal", 0x16_B8A6),
    ("White", 0xFF_FFFF),
    ("Black", 0x11_1114),
];
/// The names the shared themes use for letters, with how they are shown.
pub const LETTERS: &[(&str, &str)] = &[
    ("App", "NUVIO"),
    ("Glass", "Clear"),
    ("Condensed", "Narrow"),
    ("Source", "Classic"),
    ("Commissioner", "Modern"),
    ("Plain", "Plain"),
    ("Rounded", "Rounded"),
];
pub const CORNERS: &[&str] = &["Square", "Slight", "Soft", "Round"];
pub const NAVIGATION: &[&str] = &["Dock at the side", "Bar at the side", "Tabs on top", "Capsule on top"];
pub const TOPS: &[&str] = &["Whole screen", "In a frame", "Small"];
pub const COVERS: &[&str] = &["Posters", "Wide pictures", "Squares"];

/// Everything but the colours is a place in the lists above.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Own {
    pub background: u32,
    /// The background fades into this one.
    pub background_end: u32,
    pub accent: u32,
    pub accent_alt: u32,
    pub letters: usize,
    pub corners: usize,
    pub navigation: usize,
    pub top: usize,
    pub covers: usize,
    pub glass: bool,
    pub ranks: bool,
}

impl Default for Own {
    fn default() -> Self {
        Self {
            background: 0x0B_1B3A,
            background_end: 0x28_0F3D,
            accent: 0xFF_9330,
            accent_alt: 0xF5_3DD2,
            letters: 0,
            corners: 2,
            navigation: 0,
            top: 0,
            covers: 0,
            glass: true,
            ranks: false,
        }
    }
}

pub fn mix(from: u32, to: u32, share: f32) -> u32 {
    let part = |shift: u32| {
        let (from, to) = ((from >> shift & 0xFF) as f32, (to >> shift & 0xFF) as f32);
        ((from + (to - from) * share).round() as u32) << shift
    };
    part(16) | part(8) | part(0)
}

/// How bright a colour looks, from 0 to 1.
fn brightness(colour: u32) -> f32 {
    let part = |shift: u32| ((colour >> shift & 0xFF) as f32 / 255.0).powf(2.2);
    0.2126 * part(16) + 0.7152 * part(8) + 0.0722 * part(0)
}

pub fn is_light(colour: u32) -> bool {
    brightness(colour) > 0.36
}

/// Letters that can be read on a colour.
pub fn ink_on(colour: u32) -> u32 {
    if is_light(colour) { 0x16_1620 } else { 0xFF_FFFF }
}

impl Own {
    /// Letters have to stay readable on the whole background, so both of its colours are light or both are dark.
    pub fn end(&self) -> u32 {
        if is_light(self.background) == is_light(self.background_end) {
            self.background_end
        } else {
            mix(self.background, self.background_end, 0.12)
        }
    }

    /// The accent, moved away from the background when it would disappear in it.
    pub fn readable(&self, accent: u32) -> u32 {
        let contrast = |a: u32, b: u32| {
            let (a, b) = (brightness(a) + 0.05, brightness(b) + 0.05);
            if a > b { a / b } else { b / a }
        };
        let ink = ink_on(self.background);
        let shares = [0.0, 0.15, 0.3, 0.45, 0.6];
        let tried = shares.map(|share| mix(accent, ink, share));
        tried.into_iter().find(|colour| contrast(*colour, self.background) >= 2.4).unwrap_or(ink)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_choice_can_be_read() {
        for (_, background) in BACKGROUNDS {
            for (_, end) in BACKGROUNDS {
                let own = Own { background: *background, background_end: *end, ..Own::default() };
                assert_eq!(is_light(own.end()), is_light(*background), "{background:06x} {end:06x}");
            }
            for (_, accent) in ACCENTS {
                let own = Own { background: *background, ..Own::default() };
                assert!((brightness(own.readable(*accent)) - brightness(*background)).abs() > 0.03);
            }
        }
        assert_eq!(mix(0x00_0000, 0xFF_FFFF, 0.5), 0x80_8080);
    }
}
