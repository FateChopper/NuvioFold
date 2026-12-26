//! The themes. Their names and colours are in `ui/themes.json`, the file every app shares.

use std::borrow::Cow;
use std::sync::OnceLock;

use serde::Deserialize;
use slint::{Color, ComponentHandle};

use crate::app::{App, model};
use crate::art::{self, Shape, Style};
use crate::own_theme::{Own, ink_on, is_light, mix};
use crate::store::Settings;
use crate::{Look, Nav, ThemeRow, Top};

/// The id of the viewer's own theme.
pub const OWN: &str = "own/";

#[derive(Deserialize)]
struct File {
    themes: Vec<Entry>,
}

#[derive(Deserialize)]
struct Entry {
    id: String,
    name: String,
    tagline: String,
    #[serde(default)]
    glass: bool,
    typeface: String,
    corners: Corners,
    palettes: Vec<Palette>,
}

#[derive(Deserialize, Clone, Copy)]
struct Corners {
    card: f32,
    button: f32,
    poster: f32,
}

#[derive(Deserialize, Clone)]
#[serde(rename_all = "camelCase")]
struct Palette {
    name: String,
    background: String,
    background_end: Option<String>,
    surface: String,
    ink: String,
    ink_soft: String,
    accent: String,
    on_accent: String,
    accent_alt: String,
    border: String,
    #[serde(default)]
    light: bool,
}

/// One look: a theme in one of its palettes.
#[derive(Clone)]
pub struct Theme {
    /// Such as "handheld/Black".
    pub id: String,
    pub name: String,
    tagline: String,
    glass: bool,
    fonts: (&'static str, &'static str),
    corners: Corners,
    /// None keeps the app's own colours, which follow the art.
    palette: Option<Palette>,
    nav: Nav,
    top: Top,
    pub cards: Shape,
    /// Big numbers on the first row.
    pub ranks: bool,
}

/// How a theme arranges the navigation and Home on a wide screen.
fn arrange(id: &str) -> (Nav, Top, Shape, bool) {
    match id {
        "liquid-glass" => (Nav::Capsule, Top::Full, Shape::Poster, false),
        "plaza" => (Nav::Capsule, Top::Compact, Shape::Square, false),
        "handheld" => (Nav::Capsule, Top::Compact, Shape::Square, false),
        "binge-night" => (Nav::Tabs, Top::Framed, Shape::Poster, true),
        "blue-hour" => (Nav::Tabs, Top::Full, Shape::Wide, false),
        "storybook" => (Nav::Rail, Top::Framed, Shape::Poster, false),
        "channels" => (Nav::Rail, Top::Compact, Shape::Wide, false),
        "spotlight" => (Nav::Tabs, Top::Full, Shape::Square, false),
        "mosaic" => (Nav::Tabs, Top::Compact, Shape::Square, false),
        "swipe" => (Nav::Dock, Top::Full, Shape::Poster, false),
        "mixtape" => (Nav::Rail, Top::Compact, Shape::Square, false),
        "rewind" => (Nav::Tabs, Top::Framed, Shape::Poster, true),
        "bubbles" => (Nav::Capsule, Top::Full, Shape::Square, false),
        "screening" => (Nav::Capsule, Top::Full, Shape::Wide, true),
        "tonal" => (Nav::Rail, Top::Framed, Shape::Poster, false),
        "marquee" => (Nav::Tabs, Top::Full, Shape::Poster, true),
        "greenroom" => (Nav::Tabs, Top::Framed, Shape::Wide, false),
        "uploads" => (Nav::Rail, Top::Compact, Shape::Wide, false),
        _ => (Nav::Dock, Top::Full, Shape::Poster, false),
    }
}

fn fonts(typeface: &str) -> (&'static str, &'static str) {
    match typeface {
        "Glass" => ("Inter", "Inter"),
        "Condensed" => ("Roboto Condensed", "Roboto Condensed"),
        "Source" => ("Skin Sans", "Skin Sans"),
        "Commissioner" => ("Commissioner Thin", "Commissioner Thin"),
        "Plain" => ("M PLUS 1p", "M PLUS 1p"),
        "Rounded" => ("Rounded Mplus 1c Medium", "Rounded Mplus 1c ExtraBold"),
        _ => ("JetBrains Sans", "JetBrains Sans"),
    }
}

impl Theme {
    /// The files of its two fonts, for Android's own screens.
    #[cfg(target_os = "android")]
    pub fn font_files(&self) -> (&'static str, &'static str) {
        match self.fonts.0 {
            "Inter" => ("skin_glass_regular.ttf", "skin_glass_bold.ttf"),
            "Roboto Condensed" => ("skin_condensed_regular.ttf", "skin_condensed_bold.ttf"),
            "Skin Sans" => ("skin_source_regular.ttf", "skin_source_bold.ttf"),
            "Commissioner Thin" => ("skin_commissioner_regular.ttf", "skin_commissioner_bold.ttf"),
            "M PLUS 1p" => ("skin_plain_regular.ttf", "skin_plain_bold.ttf"),
            "Rounded Mplus 1c Medium" => ("skin_rounded_regular.ttf", "skin_rounded_bold.ttf"),
            _ => ("jetbrains_sans_regular.ttf", "jetbrains_sans_bold.ttf"),
        }
    }
}

pub fn all() -> &'static [Theme] {
    static ALL: OnceLock<Vec<Theme>> = OnceLock::new();
    ALL.get_or_init(|| {
        let file: File = serde_json::from_str(include_str!("../ui/themes.json")).expect("the themes are valid");
        let mut themes = Vec::new();
        for entry in file.themes {
            let (nav, top, cards, ranks) = arrange(&entry.id);
            let several = entry.palettes.len() > 1;
            let palettes: Vec<Option<Palette>> =
                if entry.palettes.is_empty() { vec![None] } else { entry.palettes.into_iter().map(Some).collect() };
            for palette in palettes {
                let part = palette.as_ref().map_or("", |palette| palette.name.as_str());
                themes.push(Theme {
                    id: format!("{}/{part}", entry.id),
                    name: if several { format!("{} {part}", entry.name) } else { entry.name.clone() },
                    tagline: entry.tagline.clone(),
                    glass: entry.glass,
                    fonts: fonts(&entry.typeface),
                    corners: Corners {
                        poster: if entry.id == "bubbles" { 89.0 } else { entry.corners.poster },
                        ..entry.corners
                    },
                    palette,
                    nav,
                    top,
                    cards,
                    ranks,
                });
            }
        }
        themes
    })
}

/// The theme with this id, or else the app's own.
pub fn by_id(id: &str) -> (usize, &'static Theme) {
    let at = all().iter().position(|theme| theme.id == id).unwrap_or(0);
    (at, &all()[at])
}

/// The viewer's own theme.
fn own(own: &Own) -> Theme {
    use crate::own_theme::LETTERS;
    let hex = |colour: u32| format!("#FF{colour:06X}");
    let ink = ink_on(own.background);
    let accent = own.readable(own.accent);
    let corner = |sizes: [f32; 4]| sizes[own.corners.min(3)];
    Theme {
        id: OWN.into(),
        name: "Your own".into(),
        tagline: "Colours, letters and shapes that you choose".into(),
        glass: own.glass,
        fonts: fonts(LETTERS.get(own.letters).map_or("App", |letters| letters.0)),
        corners: Corners {
            card: corner([2.0, 10.0, 22.0, 34.0]),
            button: corner([2.0, 8.0, 16.0, 40.0]),
            poster: corner([0.0, 6.0, 14.0, 26.0]),
        },
        palette: Some(Palette {
            name: String::new(),
            background: hex(own.background),
            background_end: Some(hex(own.end())),
            surface: hex(mix(own.background, ink, 0.09)),
            ink: hex(ink),
            ink_soft: hex(mix(ink, own.background, 0.24)),
            accent: hex(accent),
            on_accent: hex(ink_on(accent)),
            accent_alt: hex(own.accent_alt),
            border: format!("#50{ink:06X}"),
            light: is_light(own.background),
        }),
        nav: [Nav::Dock, Nav::Rail, Nav::Tabs, Nav::Capsule][own.navigation.min(3)],
        top: [Top::Full, Top::Framed, Top::Compact][own.top.min(2)],
        cards: [Shape::Poster, Shape::Wide, Shape::Square][own.covers.min(2)],
        ranks: own.ranks,
    }
}

/// The theme that is chosen, and its place on the page of themes.
pub fn chosen(settings: &Settings) -> (usize, Cow<'static, Theme>) {
    if settings.theme == OWN {
        return (all().len(), Cow::Owned(own(&settings.own_theme)));
    }
    let (at, theme) = by_id(&settings.theme);
    (at, Cow::Borrowed(theme))
}

/// How many the page of themes shows.
pub fn count() -> usize {
    all().len() + 1
}

/// Reads "#AARRGGBB".
fn colour(text: &str) -> Color {
    Color::from_argb_encoded(u32::from_str_radix(text.trim_start_matches('#'), 16).unwrap_or(0xFFFF_00FF))
}

fn channels(colour: Color) -> [u8; 3] {
    [colour.red(), colour.green(), colour.blue()]
}

impl Theme {
    /// Where shelves start on Home, and how many units a row of it is moved by the navigation.
    pub fn left(&self) -> f32 {
        if matches!(self.nav, Nav::Dock | Nav::Rail) { 128.0 } else { 72.0 }
    }

    /// The theme's own colours for the lights behind the screens. Without them they are the art's.
    pub fn lights(&self) -> Option<[[u8; 3]; 2]> {
        let palette = self.palette.as_ref()?;
        Some([&palette.accent, &palette.accent_alt].map(|text| channels(colour(text))))
    }

    /// Rows of Home lie on panes of glass in one look, only on a TV.
    pub fn room(&self, tv: bool) -> f32 {
        if tv && self.id.starts_with("liquid-glass") { 26.0 } else { 0.0 }
    }

    pub fn side_nav(&self) -> bool {
        matches!(self.nav, Nav::Dock | Nav::Rail)
    }

    pub fn heading(&self) -> f32 {
        if self.side_nav() { 52.0 } else { 104.0 }
    }

    fn row(&self) -> ThemeRow {
        let palette = self.palette.as_ref();
        let get = |pick: fn(&Palette) -> &String, own: u32| {
            palette.map_or(Color::from_argb_encoded(own), |palette| colour(pick(palette)))
        };
        // The app's own looks mark a choice in white, as the phone's do.
        let (plain, white) = (palette.is_none() || self.glass, Color::from_rgb_u8(255, 255, 255));
        let background = get(|palette| &palette.background, 0xFF14_1030);
        ThemeRow {
            name: self.name.as_str().into(),
            tagline: self.tagline.as_str().into(),
            background,
            background_end: palette.and_then(|palette| palette.background_end.as_deref()).map_or(background, colour),
            surface: get(|palette| &palette.surface, 0xFF2B_2747),
            ink: get(|palette| &palette.ink, 0xFFFF_FFFF),
            accent: get(|palette| &palette.accent, 0xFF46_E0F5),
            accent_alt: get(|palette| &palette.accent_alt, 0xFF7A_5CFF),
            focus: if plain { white } else { get(|palette| &palette.accent, 0) },
            on_focus: if plain { Color::from_rgb_u8(12, 10, 18) } else { get(|palette| &palette.on_accent, 0) },
            corner: if palette.is_none() { 14.0 } else { self.corners.poster },
            card_corner: self.corners.card,
            button_corner: if plain { 40.0 } else { self.corners.button },
            font: self.fonts.1.into(),
            glass: self.glass,
            nav: self.nav,
            top: self.top,
            wide: self.cards == Shape::Wide,
            square: self.cards == Shape::Square,
            ranks: self.ranks,
        }
    }
}

impl App {
    pub fn theme(&self) -> Cow<'static, Theme> {
        chosen(&self.store.data.settings).1
    }

    /// Dresses the app in the chosen theme.
    pub fn wear(&mut self) {
        let theme = self.theme();
        let Some(window) = self.window.upgrade() else { return };
        let look = window.global::<Look>();
        let white = |alpha: u8| Color::from_argb_u8(alpha, 255, 255, 255);
        let row = theme.row();
        let palette = theme.palette.as_ref();
        look.set_background(palette.map_or(Color::from_rgb_u8(10, 9, 17), |_| row.background));
        look.set_background_end(palette.map_or(Color::from_rgb_u8(10, 9, 17), |_| row.background_end));
        look.set_surface(palette.map_or(Color::from_rgb_u8(18, 17, 24), |_| row.surface));
        look.set_ink(row.ink);
        look.set_ink_soft(palette.map_or(white(0xD6), |palette| colour(&palette.ink_soft)));
        look.set_accent(row.accent);
        look.set_accent_alt(row.accent_alt);
        look.set_focus(row.focus);
        look.set_on_focus(row.on_focus);
        look.set_ring(row.focus);
        look.set_border(palette.map_or(white(0x52), |palette| colour(&palette.border)));
        look.set_light(palette.is_some_and(|palette| palette.light));
        look.set_glass(theme.glass);
        look.set_panes(theme.id.starts_with("liquid-glass"));
        look.set_card_corner(theme.corners.card);
        look.set_button_corner(row.button_corner);
        let poster = row.corner;
        look.set_poster_corner(poster);
        look.set_nav(theme.nav);
        look.set_top(theme.top);
        look.set_font(theme.fonts.0.into());
        look.set_font_bold(theme.fonts.1.into());
        look.set_left(theme.left());
        look.set_heading(theme.heading());
        let (hero, shelf) = match theme.top {
            Top::Full => (372.0, 396.0),
            Top::Framed => (400.0, 456.0),
            Top::Compact => (theme.heading() + 164.0, theme.heading() + 190.0),
        };
        look.set_hero_bottom(hero);
        look.set_shelf_top(shelf);
        art::set_style(Style {
            corner: poster,
            field: palette.map(|_| (channels(row.background), channels(row.background_end))),
            light: palette.is_some_and(|palette| palette.light),
        });
        if let Some(palette) = palette {
            self.ui(|ui| {
                ui.set_tint_a(colour(&palette.accent));
                ui.set_tint_b(colour(&palette.accent_alt));
            });
        }
        crate::wallpaper::show(crate::wallpaper::Scene::of(&theme.id));
        self.forget_pictures();
    }

    pub fn show_themes(&mut self) {
        let (at, _) = chosen(&self.store.data.settings);
        (self.row, self.col) = (at / 4, at % 4);
        self.theme_scroll = self.row.saturating_sub(1);
        let mine = own(&self.store.data.settings.own_theme);
        let rows = all().iter().chain([&mine]).map(Theme::row).collect();
        self.ui(|ui| ui.set_themes(model(rows)));
        self.show_examples();
        self.show_theme_place();
    }

    pub fn show_theme_place(&self) {
        let (now, scroll) = (chosen(&self.store.data.settings).0, self.theme_scroll);
        self.ui(|ui| {
            ui.set_theme_now(now as i32);
            ui.set_theme_scroll(scroll as i32);
        });
    }

    pub fn pick_theme(&mut self, at: usize) {
        let id = all().get(at).map_or(OWN, |theme| &theme.id);
        self.store.data.settings.theme = id.to_owned();
        self.store.save();
        self.wear();
        self.scene_of(None, false);
        self.show_theme_place();
        self.show_examples();
        if self.store.data.settings.theme == OWN {
            // To where it is put together.
            self.section = crate::settings::SECTIONS.iter().position(|name| *name == "Your own theme").unwrap_or(1);
            self.leave_a_step();
            self.open(crate::Screen::Settings);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_theme_can_be_worn() {
        assert_eq!(all()[0].id, "nuvio/");
        assert!(all().len() >= 24);
        for theme in all() {
            if let Some(palette) = &theme.palette {
                for text in [&palette.background, &palette.surface, &palette.ink, &palette.accent, &palette.on_accent] {
                    assert!(text.len() == 9 && u32::from_str_radix(&text[1..], 16).is_ok(), "{} has {text}", theme.id);
                }
            }
        }
        assert_eq!(by_id("gone").0, 0);
    }
}
