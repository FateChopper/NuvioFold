//! What is the same for every pixel of a frame: where the drops, discs, cookies, beams and specks of a wallpaper are.
//!
//! Worked out here once for each frame, because the graphics card would do it again for each of its millions of pixels. The
//! phone app does the same (WallpaperParts.kt).

use std::f32::consts::TAU;
use std::ffi::CStr;

use super::Scene;

const COOKIES: [Cookie; 5] = [
    Cookie { x: 0.92, y: 0.10, size: 0.36, bumps: 9.0 },
    Cookie { x: 0.04, y: 0.40, size: 0.25, bumps: 4.0 },
    Cookie { x: 0.86, y: 0.84, size: 0.34, bumps: 12.0 },
    Cookie { x: 0.44, y: 0.66, size: 0.14, bumps: 6.0 },
    Cookie { x: 0.34, y: 0.06, size: 0.12, bumps: 8.0 },
];

struct Cookie {
    x: f32,
    y: f32,
    size: f32,
    bumps: f32,
}

/// One `uniform vecN name[count]` of a wallpaper.
#[derive(Debug)]
pub struct Part {
    pub name: &'static CStr,
    /// How many numbers one of them has.
    pub width: usize,
    pub values: Vec<f32>,
}

impl Part {
    fn new<const N: usize>(name: &'static CStr, each: impl Iterator<Item = [f32; N]>) -> Self {
        Self { name, width: N, values: each.flatten().collect() }
    }
}

/// The page they are on.
#[derive(Clone, Copy, Debug)]
pub struct Page {
    pub width: f32,
    pub height: f32,
    pub density: f32,
    pub time: f32,
}

/// The parts of a scene in one frame. Many scenes have none.
pub fn of(scene: Scene, page: Page, accent: [f32; 3], other: [f32; 3]) -> Vec<Part> {
    match scene {
        Scene::Orbs => vec![Part::new(c"parts", (0..6).map(|index| page.orb(index as f32)))],
        Scene::Discs => {
            let discs: Vec<Disc> = (0..16).map(|index| page.disc(index as f32)).collect();
            let tint = |disc: &Disc| -> [f32; 3] {
                std::array::from_fn(|at| (accent[at] + (other[at] - accent[at]) * disc.mix) * disc.light)
            };
            vec![
                Part::new(c"parts", discs.iter().map(|disc| [disc.x, disc.y, disc.size, disc.edge])),
                Part::new(c"tints", discs.iter().map(tint)),
            ]
        }
        Scene::Shapes => vec![
            Part::new(c"parts", COOKIES.iter().enumerate().map(|(index, cookie)| page.cookie(index as f32, cookie))),
            Part::new(c"forms", COOKIES.iter().enumerate().map(|(index, cookie)| page.form(index as f32, cookie))),
        ],
        Scene::Beams => vec![Part::new(c"parts", (0..5).map(|index| page.beam(index as f32)))],
        scene if scene.has_motes() => vec![Part::new(c"specks", (0..18).map(|index| page.mote(index as f32)))],
        _ => Vec::new(),
    }
}

struct Disc {
    x: f32,
    y: f32,
    size: f32,
    /// How much of it is its soft edge.
    edge: f32,
    /// From the accent colour to the other one.
    mix: f32,
    light: f32,
}

impl Page {
    fn small(self) -> f32 {
        self.width.min(self.height)
    }

    /// Where it is, and its size.
    fn orb(self, n: f32) -> [f32; 3] {
        [
            self.width * (0.5 + 0.47 * (self.time * (0.19 - 0.018 * n) + n * 1.7).sin()),
            self.height * (0.5 + 0.44 * (self.time * (0.15 + 0.012 * n) + n * 2.6).sin()),
            self.small() * (0.17 + 0.025 * ((n * 3.0) % 5.0)),
        ]
    }

    fn disc(self, n: f32) -> Disc {
        let [a, b] = random(n + 3.0);
        let near = (a * 7.31 + b).fract();
        let size = self.small() * (0.035 + 0.115 * near);
        let climb = self.height + size * 2.4;
        let y = climb - (b * climb + self.time * (7.0 + 15.0 * near) * self.density) % climb - size * 1.2;
        let risen = smooth((self.height - y + size) / (2.0 * size));
        Disc {
            x: a * self.width + (self.time * (0.23 + 0.11 * b) + n).sin() * 16.0 * self.density,
            y,
            size,
            edge: (1.0 + 26.0 * near * near) * self.density / size,
            mix: b,
            light: 0.5 + (0.55 + 0.45 * (self.time * (0.4 + 0.3 * a) + n * 2.0).sin()) * risen,
        }
    }

    /// Where it is, its size and how far it has turned.
    fn cookie(self, n: f32, cookie: &Cookie) -> [f32; 4] {
        let turn = if n % 2.0 == 0.0 { 0.085 } else { -0.065 };
        [
            cookie.x * self.width,
            cookie.y * self.height + (self.time * (0.33 - 0.04 * n) + n * 2.0).sin() * 14.0 * self.density,
            cookie.size * self.small(),
            // A whole turn changes nothing, and small numbers stay exact on the graphics card.
            (self.time * turn) % TAU,
        ]
    }

    /// Its bumps, how deep they are and how it breathes.
    fn form(self, n: f32, cookie: &Cookie) -> [f32; 3] {
        [cookie.bumps, 0.30 / (cookie.bumps + 1.0) + 0.035, 1.0 + 0.02 * (self.time * 0.9 + n).sin()]
    }

    /// Where its lamp stands, and where it points.
    fn beam(self, n: f32) -> [f32; 3] {
        let lean = 0.40 * (self.time * (0.27 - 0.028 * n) + n * 2.1).sin() + (n - 2.0) * 0.12;
        [self.width / self.height * (0.06 + 0.22 * n), lean.sin(), -lean.cos()]
    }

    /// Where it is, its size and its light.
    fn mote(self, n: f32) -> [f32; 4] {
        let [a, b] = random(n + 41.0);
        let near = (a * 9.7 + b * 3.1).fract();
        let risen = (b * self.height + self.time * (5.0 + 12.0 * near) * self.density) % self.height;
        let y = self.height - risen;
        let edges = smooth(y / self.height / 0.1) * smooth((1.0 - y / self.height) / 0.1);
        [
            a * self.width + (self.time * 0.6 + n).sin() * 9.0 * self.density,
            y,
            (0.8 + near * 1.8) * self.density,
            (0.16 + 0.34 * near) * (0.6 + 0.4 * (self.time * (1.1 + near) + n * 2.0).sin()) * edges,
        ]
    }
}

/// Two numbers from 0 to 1, as good as random but always the same.
fn random(seed: f32) -> [f32; 2] {
    [127.1, 311.7].map(|factor: f64| (((f64::from(seed) * factor + 0.7).sin() * 43758.5453).rem_euclid(1.0)) as f32)
}

fn smooth(value: f32) -> f32 {
    let value = value.clamp(0.0, 1.0);
    value * value * (3.0 - 2.0 * value)
}

#[cfg(test)]
mod tests {
    use super::*;

    const EVERY: [Scene; 12] = [
        Scene::Ribbons,
        Scene::TwoRibbons,
        Scene::Stars,
        Scene::Aurora,
        Scene::Orbs,
        Scene::Discs,
        Scene::Shapes,
        Scene::Beams,
        Scene::Silk,
        Scene::Dots,
        Scene::Hills,
        Scene::Waves,
    ];

    fn page(time: f32) -> Page {
        Page { width: 1920.0, height: 1080.0, density: 2.0, time }
    }

    /// What a scene hands to its program must be as long as the program says, and nothing may be left out.
    #[test]
    fn they_fill_what_the_program_asks_for() {
        for scene in EVERY {
            let source = scene.fragment();
            let parts = of(scene, page(3.0), [1.0; 3], [0.0; 3]);
            for part in &parts {
                let (name, count) = (part.name.to_str().unwrap(), part.values.len() / part.width);
                assert!(source.contains(&format!("uniform vec{} {name}[{count}];", part.width)), "{scene:?} {name}");
            }
            let asked = source.lines().filter(|line| line.starts_with("uniform") && line.ends_with("];")).count();
            assert_eq!(asked, parts.len(), "{scene:?}");
        }
    }

    #[test]
    fn discs_and_specks_stay_on_the_page_for_hours() {
        for time in [0.0, 1.0, 700.0, 20_000.0] {
            let page = page(time);
            for n in 0..16 {
                let disc = page.disc(n as f32);
                assert!((-1.3 * disc.size..=page.height + 1.3 * disc.size).contains(&disc.y), "{}", disc.y);
                let [x, y, ..] = page.mote(n as f32);
                assert!((-20.0..=page.width + 20.0).contains(&x) && (0.0..=page.height).contains(&y), "{x} {y}");
            }
        }
    }
}
