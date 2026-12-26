//! Pictures: posters with their corners already cut, and the scene behind each title.
//!
//! The scene is the title's art melting into its own blurred colour. It is made once, off the UI
//! thread, so drawing it costs a TV one picture instead of several blurred layers.

use std::io::Cursor;
use std::sync::RwLock;

use anyhow::Result;
use fast_image_resize::images::{Image, ImageRef};
use fast_image_resize::{FilterType, PixelType, ResizeAlg, ResizeOptions, Resizer};
use image::imageops;
use image::{ImageReader, Limits, Rgb, RgbImage, Rgba, RgbaImage};
use slint::{Rgb8Pixel, Rgba8Pixel, SharedPixelBuffer};

pub type Picture = SharedPixelBuffer<Rgba8Pixel>;
pub type Backdrop = SharedPixelBuffer<Rgb8Pixel>;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash)]
pub enum Shape {
    Poster,
    Wide,
    /// Wide, for a single picture that has the page to itself.
    Large,
    Square,
    Logo,
    /// A small logo in a list, in its own shape.
    Mark,
    /// A person's face, cut to a circle.
    Face,
    /// A large square, for the album that is open and the song that plays.
    Cover,
}

/// What the theme wants of every picture.
#[derive(Debug, Clone, Copy)]
pub struct Style {
    /// How round a card's corners are, in design units.
    pub corner: f32,
    /// The colours behind everything, or the art's own when there are none.
    pub field: Option<([u8; 3], [u8; 3])>,
    pub light: bool,
}

static STYLE: RwLock<Style> = RwLock::new(Style { corner: 14.0, field: None, light: false });

pub fn set_style(style: Style) {
    *STYLE.write().unwrap_or_else(std::sync::PoisonError::into_inner) = style;
}

fn style() -> Style {
    *STYLE.read().unwrap_or_else(std::sync::PoisonError::into_inner)
}

impl Shape {
    /// The card's width and its picture's height, in design units.
    pub fn size(self) -> (f32, f32) {
        match self {
            Self::Poster => (148.0, 222.0),
            Self::Wide | Self::Large => (268.0, 151.0),
            Self::Square => (178.0, 178.0),
            Self::Logo => (440.0, 220.0),
            Self::Mark => (150.0, 90.0),
            Self::Face => (116.0, 116.0),
            Self::Cover => (400.0, 400.0),
        }
    }
}

/// How much of the art is left behind a screen full of posters.
const TRACE: f32 = 0.42;

pub struct Scene {
    pub picture: Backdrop,
    /// The scene blurred, for the glass panels.
    pub glass: Backdrop,
    /// Two colours for the lights that move behind the screens, if the art has any.
    pub lights: Option<[[u8; 3]; 2]>,
}

fn decode(bytes: &[u8]) -> Result<image::DynamicImage> {
    let mut reader = ImageReader::new(Cursor::new(bytes)).with_guessed_format()?;
    let mut limits = Limits::default();
    limits.max_image_width = Some(8192);
    limits.max_image_height = Some(8192);
    limits.max_alloc = Some(256 * 1024 * 1024);
    reader.limits(limits);
    Ok(reader.decode()?)
}

/// The part of a picture from `left` and `top`, in another size.
struct Part {
    left: f64,
    top: f64,
    width: f64,
    height: f64,
}

/// Works out another size of a picture with the processor's vector instructions. A TV's processor would need a second
/// for each scene without them.
fn resized(
    pixels: &[u8],
    (width, height): (u32, u32),
    part: Option<Part>,
    (to_width, to_height): (u32, u32),
) -> Vec<u8> {
    let kind = if pixels.len() == (width * height * 4) as usize { PixelType::U8x4 } else { PixelType::U8x3 };
    let source = ImageRef::new(width, height, pixels, kind).expect("the pixels fit the size");
    let mut out = Image::new(to_width.max(1), to_height.max(1), kind);
    let options = ResizeOptions::new().resize_alg(ResizeAlg::Convolution(FilterType::Bilinear));
    let options = match part {
        Some(part) => options.crop(part.left, part.top, part.width, part.height),
        None => options,
    };
    Resizer::new().resize(&source, &mut out, &options).expect("the part lies inside the picture");
    out.into_vec()
}

fn resized_rgb(source: &RgbImage, part: Option<Part>, width: u32, height: u32) -> RgbImage {
    let pixels = resized(source.as_raw(), source.dimensions(), part, (width, height));
    RgbImage::from_raw(width.max(1), height.max(1), pixels).expect("the size matches")
}

fn resized_rgba(source: &RgbaImage, part: Option<Part>, width: u32, height: u32) -> RgbaImage {
    let pixels = resized(source.as_raw(), source.dimensions(), part, (width, height));
    RgbaImage::from_raw(width.max(1), height.max(1), pixels).expect("the size matches")
}

/// The part that fills a size, with `above` of what is cut off taken from the top.
fn filling(source: (u32, u32), (width, height): (u32, u32), above: f64) -> Part {
    let (source_w, source_h) = (f64::from(source.0), f64::from(source.1));
    let scale = (f64::from(width) / source_w).max(f64::from(height) / source_h);
    let (part_w, part_h) = ((f64::from(width) / scale).min(source_w), (f64::from(height) / scale).min(source_h));
    Part { left: (source_w - part_w) / 2.0, top: (source_h - part_h) * above, width: part_w, height: part_h }
}

/// The whole picture in its own shape, as large as fits.
fn fitted(source: &RgbaImage, width: u32, height: u32) -> RgbaImage {
    let (source_w, source_h) = (source.width() as f32, source.height() as f32);
    let scale = (width as f32 / source_w).min(height as f32 / source_h);
    resized_rgba(source, None, (source_w * scale).round() as u32, (source_h * scale).round() as u32)
}

/// A picture `width` pixels wide in its shape, filled and with round corners. Logos keep their own shape.
pub fn picture(bytes: &[u8], shape: Shape, width: u32) -> Result<Picture> {
    let source = decode(bytes)?;
    let picture = match shape {
        Shape::Logo => fitted(&source.into_rgba8(), width, width / 2),
        Shape::Mark => fitted(&source.into_rgba8(), width, width * 3 / 5),
        _ => {
            let (units, high) = shape.size();
            let height = (width as f32 * high / units).round() as u32;
            let source = if shape == Shape::Face { upper(source) } else { source };
            let source = source.into_rgba8();
            let part = filling(source.dimensions(), (width, height), 0.5);
            let mut filled = resized_rgba(&source, Some(part), width, height);
            let corner = if shape == Shape::Face { units } else { style().corner };
            round(&mut filled, (width as f32 * corner / units).min(width.min(height) as f32 / 2.0));
            filled
        }
    };
    Ok(Picture::clone_from_slice(picture.as_raw(), picture.width(), picture.height()))
}

/// A collection's cover: the part of a wide picture around `focus`, darker below, where the name or the logo lies.
pub fn collection(
    still: &[u8],
    focus: f64,
    logo: Option<&[u8]>,
    whiten: bool,
    shape: Shape,
    width: u32,
) -> Result<Picture> {
    let (units, high) = shape.size();
    let height = (width as f32 * high / units).round() as u32;
    let still = decode(still)?.into_rgba8();
    let mut part = filling(still.dimensions(), (width, height), 0.5);
    let furthest = f64::from(still.width()) - part.width;
    part.left = (f64::from(still.width()) * focus - part.width / 2.0).clamp(0.0, furthest.max(0.0));
    let mut card = resized_rgba(&still, Some(part), width, height);
    for (y, row) in card.enumerate_rows_mut() {
        let left = 1.0 - 0.82 * smooth(0.35, 1.0, y as f32 / height as f32);
        for (_, _, pixel) in row {
            for channel in &mut pixel.0[..3] {
                *channel = (f32::from(*channel) * left) as u8;
            }
        }
    }
    if let Some(logo) = logo {
        let mut logo = decode(logo)?.into_rgba8();
        if whiten {
            logo.pixels_mut().for_each(black_to_white);
        }
        let logo = fitted(&logo, width * 55 / 100, height * 36 / 100);
        let edge = (width as f32 * 16.0 / units).round() as i64;
        imageops::overlay(&mut card, &logo, edge, i64::from(height - logo.height()) - edge);
    }
    round(&mut card, (width as f32 * style().corner / units).min(width.min(height) as f32 / 2.0));
    Ok(Picture::clone_from_slice(card.as_raw(), width, height))
}

/// A square of one colour that lies in a light from above, for a card without a picture. Its name stands on it.
pub fn tint(colour: [u8; 3], width: u32) -> Picture {
    let mut card = RgbaImage::new(width, width);
    let size = width as f32;
    for (x, y, pixel) in card.enumerate_pixels_mut() {
        let (x, y) = (x as f32 / size, y as f32 / size);
        let light = 0.34 + 0.86 * (1.0 - smooth(0.0, 1.25, (x - 0.85).hypot(y + 0.05)));
        let [r, g, b] = colour.map(|channel| (f32::from(channel) * light).min(255.0) as u8);
        *pixel = Rgba([r, g, b, 255]);
    }
    round(&mut card, (size * style().corner / Shape::Square.size().0).min(size / 2.0));
    Picture::clone_from_slice(card.as_raw(), width, width)
}

/// Turns black white and leaves white and red as they are, which is all the dark logos have.
fn black_to_white(pixel: &mut Rgba<u8>) {
    let [r, g, b, alpha] = pixel.0;
    let other = |channel: u8| (255 - i16::from(r) + i16::from(channel)).clamp(0, 255) as u8;
    pixel.0 = [255, other(g), other(b), alpha];
}

/// The upper square of a portrait, where the face is.
fn upper(source: image::DynamicImage) -> image::DynamicImage {
    let side = source.width().min(source.height());
    source.crop_imm((source.width() - side) / 2, (source.height() - side) / 8, side, side)
}

fn round(picture: &mut RgbaImage, radius: f32) {
    let (width, height) = picture.dimensions();
    let edge = radius.ceil() as u32;
    for y in (0..edge.min(height)).chain(height.saturating_sub(edge)..height) {
        for x in (0..edge.min(width)).chain(width.saturating_sub(edge)..width) {
            let beyond = |at: u32, size: u32| {
                let at = at as f32 + 0.5;
                (radius - at).max(at - (size as f32 - radius)).max(0.0)
            };
            let cover = (radius - beyond(x, width).hypot(beyond(y, height)) + 0.5).clamp(0.0, 1.0);
            let alpha = &mut picture.get_pixel_mut(x, y).0[3];
            *alpha = (f32::from(*alpha) * cover) as u8;
        }
    }
}

fn smooth(from: f32, to: f32, at: f32) -> f32 {
    let t = ((at - from) / (to - from)).clamp(0.0, 1.0);
    t * t * (3.0 - 2.0 * t)
}

/// Fills the size with the middle of a picture.
fn cover(source: &RgbImage, width: u32, height: u32) -> RgbImage {
    // Faces are usually in the upper part.
    resized_rgb(source, Some(filling(source.dimensions(), (width, height), 0.25)), width, height)
}

/// Without wide art, the poster fills the right side and melts into its own colours.
fn poster_side(source: &RgbImage, field: &RgbImage, width: u32, height: u32) -> RgbImage {
    let start = width * 56 / 100;
    let poster = cover(source, width - start, height);
    let mut art = resized_rgb(field, None, width, height);
    for (x, y, pixel) in poster.enumerate_pixels() {
        let share = smooth(0.0, 0.40, x as f32 / poster.width() as f32);
        let out = art.get_pixel_mut(start + x, y);
        for (out, new) in out.0.iter_mut().zip(pixel.0) {
            *out = (f32::from(*out) + (f32::from(new) - f32::from(*out)) * share) as u8;
        }
    }
    art
}

/// The scene for a title's art. Text sits on the left and shelves along the bottom, so the art
/// melts away there. `quiet` leaves a faint trace of it, for screens full of posters and their names.
pub fn scene(bytes: &[u8], width: u32, quiet: bool) -> Result<Scene> {
    let height = width * 9 / 16;
    let source = decode(bytes)?;
    let wide = source.width() > source.height();
    let source = source.into_rgb8();
    let own = ambient(&source);
    let lights = lights(&own);
    let field = themed_field().unwrap_or(own);
    let art = if wide { cover(&source, width, height) } else { poster_side(&source, &field, width, height) };
    Ok(Scene { lights, ..finish(Some(&art), &field, width, height, quiet) })
}

/// The art alone, filling a wide screen, for when nothing lies on it.
pub fn whole(bytes: &[u8], width: u32) -> Result<Backdrop> {
    let height = width * 9 / 16;
    let source = decode(bytes)?.into_rgb8();
    let wide = source.width() > source.height();
    let art = if wide { cover(&source, width, height) } else { poster_side(&source, &ambient(&source), width, height) };
    Ok(Backdrop::clone_from_slice(art.as_raw(), width, height))
}

/// The scene shown before any art, in the app's own colours.
pub fn brand_scene(width: u32) -> Scene {
    let field = themed_field().unwrap_or_else(brand_field);
    finish(None, &field, width, width * 9 / 16, false)
}

/// Two colours of the art, from its small blurred copy.
fn lights(field: &RgbImage) -> Option<[[u8; 3]; 2]> {
    // Brighter than the background they lie on.
    let bright = |x: u32| {
        let pixel = field.get_pixel(x, 20).0.map(f32::from);
        let top = pixel.iter().copied().fold(1.0, f32::max);
        pixel.map(|channel| (channel * 200.0 / top) as u8)
    };
    // Grey art gives dull lights. The app's own colours suit it better.
    let vivid = |colour: &[u8; 3]| colour.iter().max() > colour.iter().min().map(|low| low.saturating_add(45)).as_ref();
    let pair = [bright(18), bright(78)];
    pair.iter().all(vivid).then_some(pair)
}

/// The theme's own background, corner to corner.
fn themed_field() -> Option<RgbImage> {
    let (from, to) = style().field?;
    Some(RgbImage::from_fn(96, 54, |x, y| {
        let share = (x as f32 / 96.0 * 0.25 + y as f32 / 54.0 * 0.75).clamp(0.0, 1.0);
        Rgb([0, 1, 2].map(|at| (f32::from(from[at]) + (f32::from(to[at]) - f32::from(from[at])) * share) as u8))
    }))
}

fn brand_field() -> RgbImage {
    RgbImage::from_fn(96, 54, |x, y| {
        let (x, y) = (x as f32 / 96.0, y as f32 / 54.0);
        let glow = |cx: f32, cy: f32, size: f32| (-((x - cx).powi(2) + (y - cy).powi(2) * 0.5) / size).exp();
        let (blue, violet, cyan) = (glow(0.15, 0.1, 0.16), glow(0.85, 0.55, 0.12), glow(0.55, -0.1, 0.05));
        let mix = |base: f32, b: f32, v: f32, c: f32| (base + blue * b + violet * v + cyan * c).min(255.0) as u8;
        Rgb([mix(8.0, 10.0, 62.0, 8.0), mix(8.0, 34.0, 18.0, 52.0), mix(18.0, 84.0, 92.0, 62.0)])
    })
}

/// The art's own colours: small, blurred, richer and dark enough for white text.
fn ambient(source: &RgbImage) -> RgbImage {
    let small = resized_rgb(source, None, 96, 54);
    let mut field = imageops::blur(&small, 9.0);
    for pixel in field.pixels_mut() {
        let [r, g, b] = pixel.0.map(f32::from);
        let grey = 0.299 * r + 0.587 * g + 0.114 * b;
        let rich = [r, g, b].map(|channel| (grey + (channel - grey) * 1.5).max(0.0) * 0.40);
        let light = 0.299 * rich[0] + 0.587 * rich[1] + 0.114 * rich[2];
        let cap = (74.0 / light.max(1.0)).min(1.0);
        pixel.0 = rich.map(|channel| (channel * cap).min(255.0) as u8);
    }
    field
}

fn finish(art: Option<&RgbImage>, field: &RgbImage, width: u32, height: u32, quiet: bool) -> Scene {
    let field = resized_rgb(field, None, width, height);
    let mut picture = Backdrop::new(width, height);
    let columns: Vec<f32> = (0..width)
        .map(|x| if quiet { 1.0 - TRACE } else { 0.86 * (1.0 - smooth(0.10, 0.62, x as f32 / width as f32)) })
        .collect();
    // Where the title and story sit, bright art is held down enough for white text.
    let caps: Vec<f32> = (0..width)
        .map(|x| if quiet { 78.0 } else { 96.0 + 160.0 * smooth(0.50, 0.74, x as f32 / width as f32) })
        .collect();
    let light = style().light;
    // How bright the art is around a place. Bright parts are turned down together, so that they keep their shapes.
    let around = art.map(|art| {
        let small = imageops::blur(&resized_rgb(art, None, 96, 54), 2.5);
        resized_rgb(&small, None, width, height)
    });
    let grey = |[r, g, b]: [f32; 3]| 0.299 * r + 0.587 * g + 0.114 * b;
    let mut seed = 0x9E37_79B9u32;
    for (y, row) in picture.make_mut_slice().chunks_exact_mut(width as usize).enumerate() {
        let down = if quiet { 0.0 } else { smooth(0.34, 0.74, y as f32 / height as f32) };
        for (x, out) in row.iter_mut().enumerate() {
            let base = field.get_pixel(x as u32, y as u32).0;
            let melt = 1.0 - (1.0 - columns[x]) * (1.0 - down);
            // A little noise hides the steps a smooth dark gradient would show on a TV.
            seed ^= seed << 13;
            seed ^= seed >> 17;
            seed ^= seed << 5;
            let noise = (seed & 0xFF) as f32 / 255.0;
            let mix = |channel: usize| {
                let base = f32::from(base[channel]);
                let art = art.map_or(base, |art| f32::from(art.get_pixel(x as u32, y as u32).0[channel]) * 0.94);
                art + (base - art) * melt
            };
            let [r, g, b] = [mix(0), mix(1), mix(2)];
            let brightness = grey([r, g, b]);
            let [r, g, b] = if light {
                // Dark text needs the opposite: dark art is lifted towards white.
                let floor = 256.0 - caps[x] * 0.9;
                let lift = ((floor - brightness) / (255.0 - brightness).max(1.0)).clamp(0.0, 1.0);
                [r, g, b].map(|channel| (channel + (255.0 - channel) * lift).min(254.0))
            } else {
                let nearby = around.as_ref().map_or(brightness, |around| {
                    let art = grey(around.get_pixel(x as u32, y as u32).0.map(f32::from));
                    art + (grey(base.map(f32::from)) - art) * melt
                });
                // Where no words lie, the art keeps its light.
                let knee = caps[x] * (0.80 + 0.19 * smooth(120.0, 250.0, caps[x]));
                let left = brightness * (knee / nearby.max(1.0)).min(1.0);
                // What still stands out is only bent down, not cut off.
                let room = caps[x] - knee;
                let bent = if left > knee { knee + room * (1.0 - ((knee - left) / room).exp()) } else { left };
                [r, g, b].map(|channel| channel * bent / brightness.max(1.0))
            };
            let [r, g, b] = [r, g, b].map(|channel| (channel + noise) as u8);
            *out = Rgb8Pixel::new(r, g, b);
        }
    }
    let flat = RgbImage::from_raw(width, height, picture.as_bytes().to_vec()).expect("the size matches");
    let mut glass = imageops::blur(&resized_rgb(&flat, None, 320, 180), 2.6);
    if !light {
        for channel in glass.iter_mut() {
            *channel = (f32::from(*channel) * 0.92 + 9.0) as u8;
        }
    }
    Scene { picture, glass: Backdrop::clone_from_slice(glass.as_raw(), 320, 180), lights: None }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn png(width: u32, height: u32, colour: [u8; 3]) -> Vec<u8> {
        let mut bytes = Vec::new();
        RgbImage::from_pixel(width, height, Rgb(colour))
            .write_to(&mut Cursor::new(&mut bytes), image::ImageFormat::Png)
            .unwrap();
        bytes
    }

    #[test]
    fn a_cover_shows_the_part_around_its_focus() {
        // Red at the left, blue at the right.
        let still = RgbImage::from_fn(160, 90, |x, _| if x < 80 { Rgb([200, 0, 0]) } else { Rgb([0, 0, 200]) });
        let mut bytes = Cursor::new(Vec::new());
        still.write_to(&mut bytes, image::ImageFormat::Png).unwrap();
        let middle = |focus: f64| {
            let card = collection(bytes.get_ref(), focus, None, false, Shape::Poster, 100).unwrap();
            assert_eq!((card.width(), card.height()), (100, 150));
            card.as_slice()[20 * 100 + 50]
        };
        assert!(middle(0.0).r > 150 && middle(0.0).b < 20);
        assert!(middle(1.0).b > 150 && middle(1.0).r < 20);
    }

    #[test]
    fn dark_logos_turn_white_and_keep_their_red() {
        let turned = |colour: [u8; 4]| {
            let mut pixel = Rgba(colour);
            black_to_white(&mut pixel);
            pixel.0
        };
        assert_eq!(turned([0, 0, 0, 90]), [255, 255, 255, 90]);
        assert_eq!(turned([255, 255, 255, 255]), [255, 255, 255, 255]);
        assert_eq!(turned([255, 0, 0, 255]), [255, 0, 0, 255]);
    }

    #[test]
    fn posters_are_filled_and_rounded() {
        let poster = picture(&png(300, 300, [200, 0, 0]), Shape::Poster, 100).unwrap();
        assert_eq!((poster.width(), poster.height()), (100, 150));
        assert_eq!(poster.as_slice()[0].a, 0);
        assert_eq!(poster.as_slice()[75 * 100 + 50].a, 255);
    }

    /// White text over the brightest possible art keeps a 4.5:1 contrast where text sits.
    #[test]
    fn text_stays_readable_on_white_art() {
        let scene = scene(&png(640, 360, [255, 255, 255]), 640, false).unwrap();
        let light = |x: usize, y: usize, white: f64| {
            let pixel = scene.picture.as_slice()[y * 640 + x];
            let linear = |channel: u8| (white + (1.0 - white) * f64::from(channel) / 255.0).powf(2.2);
            0.2126 * linear(pixel.r) + 0.7152 * linear(pixel.g) + 0.0722 * linear(pixel.b)
        };
        // The faintest text is white at 84 %. The spots are the title, the overview and the shelf names.
        for (x, y) in [(60, 80), (200, 150), (60, 190), (600, 280), (320, 340)] {
            let ratio = (light(x, y, 0.84) + 0.05) / (light(x, y, 0.0) + 0.05);
            assert!(ratio >= 4.5, "contrast is {ratio:.1} at {x},{y}");
        }
        assert!(light(600, 40, 0.0) > 0.6, "the art itself stays bright");
    }

    /// Names stand under posters all over a grid.
    #[test]
    fn names_stay_readable_everywhere_on_a_grid() {
        let scene = scene(&png(640, 360, [255, 255, 255]), 640, true).unwrap();
        for pixel in scene.picture.as_slice() {
            let light = |white: f64| {
                let linear = |channel: u8| (white + (1.0 - white) * f64::from(channel) / 255.0).powf(2.2);
                0.2126 * linear(pixel.r) + 0.7152 * linear(pixel.g) + 0.0722 * linear(pixel.b)
            };
            let ratio = (light(0.84) + 0.05) / (light(0.0) + 0.05);
            assert!(ratio >= 4.5, "contrast is {ratio:.1}");
        }
    }

    #[test]
    fn damaged_pictures_are_refused() {
        assert!(picture(b"not a picture", Shape::Poster, 100).is_err());
        assert!(scene(b"", 640, false).is_err());
    }
}
