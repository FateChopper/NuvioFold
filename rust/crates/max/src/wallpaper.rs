//! The living background behind the screens: the art of what one is on, with depth and under a slow light.
//!
//! The graphics card works it out for every pixel of the window and for every frame the screen shows, so on a 4K
//! screen with 120 Hz it has that size and that pace. Each theme adds a moving light of its own. That is drawn small
//! and has no edges, so that it stays behind the films. The phone app has the same ones.

mod depth;
pub mod hands;

use std::cell::{Cell, RefCell};
use std::ffi::{CStr, c_char, c_int, c_void};
use std::path::{Path, PathBuf};
use std::time::{Duration, Instant};

use slint::{BorrowedOpenGLTextureBuilder, Color, ComponentHandle, Image, Rgb8Pixel, SharedPixelBuffer};

use crate::boot::{Arrays, first_lines, gl};
use crate::pace::Pace;
use crate::{Look, MainWindow, Screen, Ui};

const VERTEX: &str = "IN vec2 corner;\nvoid main() { gl_Position = vec4(corner, 0.0, 1.0); }\n";
const AIR: &str = include_str!("wallpapers/air.glsl");
const STAGE: &str = include_str!("wallpapers/stage.glsl");
/// A theme's light is this many times smaller than the window, as it has no edges.
const SMALLER: i32 = 6;
/// How far the eye wanders by itself and leans after a hand, as a share of the picture.
const WANDERS: [f32; 2] = [0.044, 0.028];
const LEANS: [f32; 2] = [0.016, 0.012];
/// Seconds from one picture to the next.
const CHANGES: f32 = 1.1;
/// Seconds in which the picture steps back behind posters, or comes forward again.
const SETTLES: f32 = 0.45;
/// Frames that take longer than this are late, in milliseconds.
const LATE: f32 = 21.0;
/// Frames that take less than this leave time for more.
const ON_TIME: f32 = 17.5;
/// How long after a key a slow card draws most frames without a new wallpaper, so that the focus moves smoothly.
const HANDS_ON: Duration = Duration::from_millis(400);

/// How a theme's light lies.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum Scene {
    #[default]
    Ribbons,
    TwoRibbons,
    Stars,
    Aurora,
    Orbs,
    Discs,
    Shapes,
    Beams,
    Silk,
    Dots,
    Hills,
    Waves,
}

impl Scene {
    /// The scene of the theme with this id, the same as on the phone.
    pub fn of(theme: &str) -> Self {
        match theme.split('/').next().unwrap_or_default() {
            "swipe" | "greenroom" => Self::TwoRibbons,
            "storybook" => Self::Stars,
            "spotlight" | "rewind" | "coverflow" | "picks" => Self::Aurora,
            "mosaic" => Self::Orbs,
            "plaza" => Self::Discs,
            "tonal" => Self::Shapes,
            "marquee" => Self::Beams,
            "crossbar" => Self::Silk,
            "dual" => Self::Dots,
            "spatial" => Self::Hills,
            "bubbles" => Self::Waves,
            _ => Self::Ribbons,
        }
    }

    /// Which way it runs, how much of it fits on the page, and where it begins: the numbers of the phone app.
    fn lie(self) -> [f32; 4] {
        match self {
            Self::Waves => [0.3, 3.0, 0.9, 0.0],
            Self::Stars => [1.6, 1.8, 0.8, 1.3],
            Self::Aurora => [3.0, 0.5, 0.9, 2.1],
            Self::Orbs => [2.2, 2.0, 1.1, 3.4],
            Self::Ribbons => [0.9, 2.7, 1.0, 4.2],
            Self::TwoRibbons => [-0.9, 2.7, 1.0, 5.5],
            Self::Discs => [1.8, 2.4, 1.1, 6.1],
            Self::Shapes => [2.4, -1.6, 0.9, 7.7],
            Self::Beams => [3.2, 1.0, 0.9, 8.3],
            Self::Silk => [1.4, 2.6, 1.2, 9.6],
            Self::Dots => [2.0, 2.0, 1.0, 10.4],
            Self::Hills => [0.2, 3.2, 0.8, 11.9],
        }
    }
}

thread_local! {
    static SCENE: Cell<Scene> = const { Cell::new(Scene::Ribbons) };
    static SLOW: Cell<bool> = const { Cell::new(false) };
    /// The newest picture and its copy out of focus, not yet given to the graphics card.
    static ART: RefCell<Option<(Image, Image)>> = const { RefCell::new(None) };
    static TOUCHED: Cell<Option<Instant>> = const { Cell::new(None) };
}

/// The scene that is shown from now on.
pub fn show(scene: Scene) {
    SCENE.set(scene);
}

/// The art that is shown from now on.
pub fn picture(art: &Image, soft: &Image) {
    ART.set(Some((art.clone(), soft.clone())));
}

/// Whether this graphics card can't keep up with the wallpaper alone, so nothing more should move.
#[cfg_attr(target_os = "android", allow(dead_code))]
pub fn is_slow() -> bool {
    SLOW.get()
}

/// Someone pressed a key or moved the mouse.
pub fn hands_on() {
    TOUCHED.set(Some(Instant::now()));
}

gl! {
    get_string = c"glGetString"(u32) -> *const c_char;
    create_shader = c"glCreateShader"(u32) -> u32;
    shader_source = c"glShaderSource"(u32, c_int, *const *const c_char, *const c_int);
    compile_shader = c"glCompileShader"(u32);
    shader_log = c"glGetShaderInfoLog"(u32, c_int, *mut c_int, *mut c_char);
    delete_shader = c"glDeleteShader"(u32);
    create_program = c"glCreateProgram"() -> u32;
    attach_shader = c"glAttachShader"(u32, u32);
    bind_attribute = c"glBindAttribLocation"(u32, u32, *const c_char);
    link_program = c"glLinkProgram"(u32);
    get_program = c"glGetProgramiv"(u32, u32, *mut c_int);
    use_program = c"glUseProgram"(u32);
    delete_program = c"glDeleteProgram"(u32);
    uniform1i = c"glUniform1i"(c_int, c_int);
    pixel_store = c"glPixelStorei"(u32, c_int);
    uniform_location = c"glGetUniformLocation"(u32, *const c_char) -> c_int;
    uniform1 = c"glUniform1f"(c_int, f32);
    uniform2 = c"glUniform2f"(c_int, f32, f32);
    uniform3 = c"glUniform3f"(c_int, f32, f32, f32);
    uniform4 = c"glUniform4f"(c_int, f32, f32, f32, f32);
    gen_buffers = c"glGenBuffers"(c_int, *mut u32);
    delete_buffers = c"glDeleteBuffers"(c_int, *const u32);
    bind_buffer = c"glBindBuffer"(u32, u32);
    buffer_data = c"glBufferData"(u32, isize, *const c_void, u32);
    vertex_pointer = c"glVertexAttribPointer"(u32, c_int, u32, u8, c_int, *const c_void);
    enable_vertices = c"glEnableVertexAttribArray"(u32);
    disable_vertices = c"glDisableVertexAttribArray"(u32);
    gen_framebuffers = c"glGenFramebuffers"(c_int, *mut u32);
    delete_framebuffers = c"glDeleteFramebuffers"(c_int, *const u32);
    bind_framebuffer = c"glBindFramebuffer"(u32, u32);
    framebuffer_texture = c"glFramebufferTexture2D"(u32, u32, u32, u32, c_int);
    check_framebuffer = c"glCheckFramebufferStatus"(u32) -> u32;
    gen_textures = c"glGenTextures"(c_int, *mut u32);
    delete_textures = c"glDeleteTextures"(c_int, *const u32);
    active_texture = c"glActiveTexture"(u32);
    bind_texture = c"glBindTexture"(u32, u32);
    texture_parameter = c"glTexParameteri"(u32, u32, c_int);
    texture_image = c"glTexImage2D"(u32, c_int, c_int, c_int, c_int, c_int, u32, u32, *const c_void);
    generate_mipmap = c"glGenerateMipmap"(u32);
    viewport = c"glViewport"(c_int, c_int, c_int, c_int);
    disable = c"glDisable"(u32);
    color_mask = c"glColorMask"(u8, u8, u8, u8);
    draw = c"glDrawArrays"(u32, c_int, c_int);
}

/// Red, green and blue from 0 to 1.
fn channels(colour: Color) -> [f32; 3] {
    [colour.red(), colour.green(), colour.blue()].map(|channel| f32::from(channel) / 255.0)
}

const ARRAY_BUFFER: u32 = 0x8892;
const TEXTURE: u32 = 0x0DE1;
const FRAMEBUFFER: u32 = 0x8D40;

/// How the background answers in this frame.
#[derive(Clone, Copy, Default)]
struct Answer {
    hands: hands::Hands,
    colours: [[f32; 3]; 2],
    /// 1 where posters and words lie on the picture, 0 where it is the page.
    calm: f32,
}

/// The art on the graphics card, in and out of focus.
#[derive(Clone, Copy, Default)]
struct Art {
    sharp: u32,
    soft: u32,
}

/// What a program was made for.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum Made {
    Air,
    Stage,
}

struct Painter {
    gl: Gl,
    arrays: Option<Arrays>,
    version: String,
    buffer: u32,
    array: u32,
    framebuffer: u32,
    texture: u32,
    size: (i32, i32),
    /// The theme's light, and its size.
    air: u32,
    air_size: (i32, i32),
    light: Option<u32>,
    stage: Option<u32>,
    /// The two latest pictures, which of them is the newer one, and when it came.
    arts: [Art; 2],
    newer: usize,
    changed: Option<Instant>,
}

impl Painter {
    fn new(loader: &dyn Fn(&CStr) -> *const c_void) -> Result<Self, String> {
        let gl = Gl::read(loader).ok_or("OpenGL is too old")?;
        let arrays = Arrays::read(loader);
        let corners: [f32; 8] = [-1.0, -1.0, 1.0, -1.0, -1.0, 1.0, 1.0, 1.0];
        let (mut buffer, mut array, mut framebuffer) = (0, 0, 0);
        // SAFETY: the context is current, and every pointer outlives its call.
        let version = unsafe {
            let version = (gl.get_string)(0x1F02);
            if version.is_null() {
                return Err("OpenGL has no version".into());
            }
            (gl.gen_buffers)(1, &mut buffer);
            (gl.bind_buffer)(ARRAY_BUFFER, buffer);
            (gl.buffer_data)(ARRAY_BUFFER, size_of_val(&corners) as isize, corners.as_ptr().cast(), 0x88E4);
            (gl.bind_buffer)(ARRAY_BUFFER, 0);
            (gl.gen_framebuffers)(1, &mut framebuffer);
            if let Some(arrays) = &arrays {
                (arrays.generate)(1, &mut array);
            }
            CStr::from_ptr(version).to_string_lossy().into_owned()
        };
        Ok(Self {
            gl,
            arrays,
            version,
            buffer,
            array,
            framebuffer,
            texture: 0,
            size: (0, 0),
            air: 0,
            air_size: (0, 0),
            light: None,
            stage: None,
            arts: Default::default(),
            newer: 0,
            changed: None,
        })
    }

    /// An empty picture, or one of `pixels`. With `mipmaps` it can be shown smaller and out of focus.
    fn texture(&self, size: (i32, i32), format: (c_int, u32), pixels: Option<&[u8]>, mipmaps: bool) -> u32 {
        let gl = &self.gl;
        let mut id = 0;
        // SAFETY: the context is current, and the pixels are as many as the size and the format say.
        unsafe {
            (gl.gen_textures)(1, &mut id);
            (gl.bind_texture)(TEXTURE, id);
            let smaller = if mipmaps { 0x2703 } else { 0x2601 };
            for (name, value) in [(0x2801, smaller), (0x2800, 0x2601), (0x2802, 0x812F), (0x2803, 0x812F)] {
                (gl.texture_parameter)(TEXTURE, name, value);
            }
            (gl.pixel_store)(0x0CF5, 1);
            let pixels = pixels.map_or(std::ptr::null(), |pixels| pixels.as_ptr().cast());
            (gl.texture_image)(TEXTURE, 0, format.0, size.0, size.1, 0, format.1, 0x1401, pixels);
            (gl.pixel_store)(0x0CF5, 4);
            if mipmaps {
                (gl.generate_mipmap)(TEXTURE);
            }
        }
        id
    }

    /// Makes the pictures for a new size. False when the graphics card can't draw into them.
    fn fit(&mut self, size: (i32, i32)) -> bool {
        if self.size == size {
            return true;
        }
        // SAFETY: the context is current, and Slint is given the new picture before it draws.
        unsafe {
            (self.gl.delete_textures)(1, &self.texture);
            (self.gl.delete_textures)(1, &self.air);
        }
        self.air_size = ((size.0 / SMALLER).max(16), (size.1 / SMALLER).max(9));
        self.air = self.texture(self.air_size, (0x8058, 0x1908), None, true);
        self.texture = self.texture(size, (0x8058, 0x1908), None, true);
        self.size = size;
        self.draw_to(self.texture, size)
    }

    fn draw_to(&self, texture: u32, size: (i32, i32)) -> bool {
        let gl = &self.gl;
        // SAFETY: the context is current.
        unsafe {
            (gl.bind_framebuffer)(FRAMEBUFFER, self.framebuffer);
            (gl.framebuffer_texture)(FRAMEBUFFER, 0x8CE0, TEXTURE, texture, 0);
            (gl.viewport)(0, 0, size.0, size.1);
            (gl.check_framebuffer)(FRAMEBUFFER) == 0x8CD5
        }
    }

    /// Takes in the newest art.
    fn take_art(&mut self) {
        let Some((art, soft)) = ART.take() else { return };
        let (Some(art), Some(soft)) = (art.to_rgb8(), soft.to_rgb8()) else { return };
        let size = |picture: &SharedPixelBuffer<Rgb8Pixel>| (picture.width() as i32, picture.height() as i32);
        let near: Vec<[u8; 3]> = soft.as_slice().iter().map(|pixel| [pixel.r, pixel.g, pixel.b]).collect();
        let near = depth::with_depth(&near, soft.width() as usize, soft.height() as usize);
        let made = Art {
            sharp: self.texture(size(&art), (0x8051, 0x1907), Some(art.as_bytes()), true),
            soft: self.texture(size(&soft), (0x8058, 0x1908), Some(&near), false),
        };
        self.newer = 1 - self.newer;
        let old = std::mem::replace(&mut self.arts[self.newer], made);
        // SAFETY: the context is current, and nothing shows the oldest picture any more.
        unsafe { (self.gl.delete_textures)(2, [old.sharp, old.soft].as_ptr()) };
        // The first one has nothing to change from.
        let first = self.arts[1 - self.newer].sharp == 0;
        self.changed = (!first).then(Instant::now);
    }

    /// How much of the newer picture shows.
    fn arrived(&mut self) -> f32 {
        let Some(since) = self.changed.map(|changed| changed.elapsed().as_secs_f32() / CHANGES) else { return 1.0 };
        if since >= 1.0 {
            self.changed = None;
        }
        let since = since.min(1.0);
        since * since * (3.0 - 2.0 * since)
    }

    fn program(&mut self, made: Made) -> Result<u32, String> {
        let known = match made {
            Made::Air => self.light,
            Made::Stage => self.stage,
        };
        if let Some(id) = known {
            return Ok(id);
        }
        let gl = &self.gl;
        let first = first_lines(&self.version, true);
        let samples = if first.contains("300 es") || first.contains("150") { "texture" } else { "texture2D" };
        let fragment = match made {
            Made::Air => AIR.to_owned(),
            Made::Stage => format!("#define TEX {samples}\n#define TEX_SOFT {samples}\n{STAGE}"),
        };
        // SAFETY: the context is current, and every pointer outlives its call.
        let id = unsafe {
            let id = (gl.create_program)();
            let mut log = vec![0u8; 2000];
            for (kind, first, body) in
                [(0x8B31, first_lines(&self.version, false), VERTEX), (0x8B30, first, fragment.as_str())]
            {
                let source = format!("{first}{body}");
                let shader = (gl.create_shader)(kind);
                (gl.shader_source)(shader, 1, &source.as_ptr().cast(), &(source.len() as c_int));
                (gl.compile_shader)(shader);
                let mut length = 0;
                (gl.shader_log)(shader, 2000, &mut length, log.as_mut_ptr().cast());
                log.truncate(length.max(0) as usize);
                (gl.attach_shader)(id, shader);
                (gl.delete_shader)(shader);
            }
            (gl.bind_attribute)(id, 0, c"corner".as_ptr());
            (gl.link_program)(id);
            let mut linked = 0;
            (gl.get_program)(id, 0x8B82, &mut linked);
            if linked == 0 {
                (gl.delete_program)(id);
                return Err(format!("{made:?}: {}", String::from_utf8_lossy(&log)));
            }
            id
        };
        match made {
            Made::Air => self.light = Some(id),
            Made::Stage => self.stage = Some(id),
        }
        Ok(id)
    }

    /// Sends the corners, with nothing left over from what was drawn before.
    fn ready(&self) {
        let gl = &self.gl;
        // SAFETY: the context is current.
        unsafe {
            for feature in [0x0B44, 0x0B71, 0x0B90, 0x0C11, 0x0BE2] {
                (gl.disable)(feature);
            }
            (gl.color_mask)(1, 1, 1, 1);
            if let Some(arrays) = &self.arrays {
                (arrays.bind)(self.array);
            }
            (gl.bind_buffer)(ARRAY_BUFFER, self.buffer);
            (gl.enable_vertices)(0);
            (gl.vertex_pointer)(0, 2, 0x1406, 0, 0, std::ptr::null());
        }
    }

    /// The theme's own light, small.
    fn paint_light(&self, program: u32, scene: Scene, time: f32, window: &MainWindow, answer: &Answer) {
        let gl = &self.gl;
        let ui = window.global::<Ui>();
        let full = window.window().size();
        let unit = ui.get_u() * window.window().scale_factor();
        let hands = &answer.hands;
        self.draw_to(self.air, self.air_size);
        // SAFETY: the context is current, and every pointer outlives its call.
        unsafe {
            (gl.use_program)(program);
            let place = |name: &CStr| (gl.uniform_location)(program, name.as_ptr());
            (gl.uniform2)(place(c"size"), self.air_size.0 as f32, self.air_size.1 as f32);
            (gl.uniform2)(place(c"window"), full.width as f32, full.height as f32);
            (gl.uniform1)(place(c"density"), unit * 1.3);
            (gl.uniform1)(place(c"time"), time);
            (gl.uniform2)(place(c"tilt"), hands.lean[0], hands.lean[1]);
            (gl.uniform2)(place(c"touched"), hands.centre[0], hands.centre[1]);
            (gl.uniform1)(place(c"ripple"), hands.ring);
            let lie = scene.lie();
            (gl.uniform4)(place(c"lie"), lie[0], lie[1], lie[2], lie[3]);
            let [accent, other] = answer.colours;
            (gl.uniform3)(place(c"accent"), accent[0], accent[1], accent[2]);
            (gl.uniform3)(place(c"other"), other[0], other[1], other[2]);
            (gl.draw)(5, 0, 4);
            (gl.bind_texture)(TEXTURE, self.air);
            (gl.generate_mipmap)(TEXTURE);
        }
    }

    /// The theme's own background, above and below.
    fn grounds(&self, program: u32, window: &MainWindow) {
        let look = window.global::<Look>();
        for (name, colour) in [(c"sky", look.get_background()), (c"ground", look.get_background_end())] {
            let [red, green, blue] = channels(colour);
            // SAFETY: the context is current, and the program is in use.
            unsafe { (self.gl.uniform3)((self.gl.uniform_location)(program, name.as_ptr()), red, green, blue) };
        }
    }

    /// Everything together, in the size of the window.
    fn paint(&mut self, program: u32, time: f32, window: &MainWindow, answer: &Answer, depth: bool) {
        let shown = self.arrived();
        let gl = &self.gl;
        let (ui, look) = (window.global::<Ui>(), window.global::<Look>());
        let full = window.window().size();
        let (newer, older) = (self.arts[self.newer], self.arts[1 - self.newer]);
        let older = if older.sharp == 0 { newer } else { older };
        self.draw_to(self.texture, self.size);
        // SAFETY: the context is current, and every pointer outlives its call.
        unsafe {
            (gl.use_program)(program);
            let place = |name: &CStr| (gl.uniform_location)(program, name.as_ptr());
            let pictures = [
                (c"artA", older.sharp),
                (c"artB", newer.sharp),
                (c"softA", older.soft),
                (c"softB", newer.soft),
                (c"air", self.air),
            ];
            for (unit, (name, id)) in pictures.into_iter().enumerate() {
                (gl.active_texture)(0x84C0 + unit as u32);
                (gl.bind_texture)(TEXTURE, id);
                (gl.uniform1i)(place(name), unit as c_int);
            }
            (gl.uniform2)(place(c"size"), self.size.0 as f32, self.size.1 as f32);
            (gl.uniform2)(place(c"window"), full.width as f32, full.height as f32);
            (gl.uniform1)(place(c"time"), time);
            let eye = eye(time, answer.hands.lean);
            (gl.uniform2)(place(c"eye"), eye[0], eye[1]);
            (gl.uniform1)(place(c"shown"), shown);
            (gl.uniform1)(place(c"flat_"), f32::from(u8::from(!depth)));
            (gl.uniform1)(place(c"calm"), answer.calm);
            let plain = newer.sharp == 0;
            (gl.uniform1)(place(c"plain"), f32::from(u8::from(plain)));
            (gl.uniform1)(place(c"bright"), f32::from(u8::from(look.get_light())));
            (gl.uniform1)(place(c"airy"), 0.20 + 0.22 * answer.calm);
            self.grounds(program, window);
            (gl.draw)(5, 0, 4);
            (gl.disable_vertices)(0);
            (gl.bind_framebuffer)(FRAMEBUFFER, 0);
            for unit in (0..5).rev() {
                (gl.active_texture)(0x84C0 + unit);
                (gl.bind_texture)(TEXTURE, 0);
            }
            if ui.get_rays() {
                // For the glass, which shows it out of focus.
                (gl.bind_texture)(TEXTURE, self.texture);
                (gl.generate_mipmap)(TEXTURE);
            }
        }
        self.rest(full.width as i32, full.height as i32);
    }

    /// Leaves the context as Slint expects it.
    fn rest(&self, width: i32, height: i32) {
        let gl = &self.gl;
        // SAFETY: the context is current.
        unsafe {
            (gl.bind_texture)(TEXTURE, 0);
            (gl.use_program)(0);
            (gl.bind_buffer)(ARRAY_BUFFER, 0);
            if let Some(arrays) = &self.arrays {
                (arrays.bind)(0);
            }
            (gl.viewport)(0, 0, width, height);
        }
    }

    fn delete(self) {
        // SAFETY: the context is current, and nothing uses these any more.
        unsafe {
            for id in self.light.into_iter().chain(self.stage) {
                (self.gl.delete_program)(id);
            }
            let [older, newer] = self.arts;
            let pictures = [self.texture, self.air, older.sharp, older.soft, newer.sharp, newer.soft];
            (self.gl.delete_textures)(pictures.len() as c_int, pictures.as_ptr());
            (self.gl.delete_framebuffers)(1, &self.framebuffer);
            (self.gl.delete_buffers)(1, &self.buffer);
            if let Some(arrays) = &self.arrays {
                (arrays.delete)(1, &self.array);
            }
        }
    }
}

/// Where the eye is after some seconds. Its ways across and up and down never meet, so it doesn't seem to go in circles.
fn eye(time: f32, lean: [f32; 2]) -> [f32; 2] {
    let across = 0.72 * (time * 0.48).sin() + 0.28 * (time * 0.147 + 1.3).sin();
    let up = 0.70 * (time * 0.37 + 0.8).sin() + 0.30 * (time * 0.121).cos();
    [across * WANDERS[0] + lean[0] * LEANS[0], up * WANDERS[1] - lean[1] * LEANS[1]]
}

/// What a graphics card can keep up with. The art is as sharp as the window at every level: first its depth goes and every
/// other frame, then all frames but those of the app's slower clock.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct Effort {
    /// Near parts of the art move further than far ones. Without it all of it glides as one.
    depth: bool,
    /// Frames follow each other at the screen's pace. Without it the app's slower clock asks for them.
    every: bool,
}

impl Effort {
    const FULL: Self = Self { depth: true, every: true };
    const LESS: Self = Self { depth: false, every: true };
    const LEAST: Self = Self { depth: false, every: false };
}

struct Governor {
    effort: Effort,
    /// Whether this card has been found out, so that it isn't tried again.
    sure: bool,
    drawn: Instant,
    usual: f32,
    seen: u32,
}

impl Governor {
    /// Goes on with what was `known`. A TV begins with less, so that its first seconds are smooth.
    fn new(known: Option<Effort>, tv: bool) -> Self {
        let effort = known.unwrap_or(if tv { Effort::LESS } else { Effort::FULL });
        Self { effort, sure: known.is_some(), drawn: Instant::now(), usual: 12.0, seen: 0 }
    }

    /// Takes in how long the last frame took, in milliseconds. True when that changed what is known.
    fn took(&mut self, milliseconds: f32) -> bool {
        // Longer pauses are rests, not slow frames.
        if !self.effort.every || milliseconds > 250.0 {
            return false;
        }
        self.usual += (milliseconds - self.usual) * 0.05;
        self.seen += 1;
        // The first second goes to loading pictures.
        let next = if self.seen < 90 {
            return false;
        } else if self.usual > LATE {
            self.sure = true;
            if self.effort == Effort::FULL { Effort::LESS } else { Effort::LEAST }
        } else if self.effort == Effort::LESS && !self.sure && self.seen > 300 && self.usual < ON_TIME {
            Effort::FULL
        } else {
            return false;
        };
        (self.effort, self.seen, self.usual) = (next, 0, 12.0);
        self.sure
    }
}

/// What this graphics card managed the last time, so that a slow one doesn't have to be found out at every start.
struct Memory(PathBuf);

impl Memory {
    const VERSION: &str = env!("CARGO_PKG_VERSION");

    /// Nothing after an update, which can have made the wallpapers lighter.
    fn read(&self) -> Option<Effort> {
        let text = std::fs::read_to_string(&self.0).ok()?;
        let (version, effort) = text.split_once(' ')?;
        [("less", Effort::LESS), ("least", Effort::LEAST)]
            .into_iter()
            .find_map(|(name, known)| (version == Self::VERSION && effort.trim() == name).then_some(known))
    }

    fn write(&self, effort: Effort) {
        let name = if effort == Effort::LEAST { "least" } else { "less" };
        // Without it the next start only finds it out again.
        let _ = std::fs::write(&self.0, format!("{} {name}", Self::VERSION));
    }
}

pub struct Wallpaper {
    painter: Option<Painter>,
    /// This graphics card can't do it. The screens then have their slow lights.
    never: bool,
    shown: (i32, i32),
    governor: Governor,
    began: Instant,
    memory: Memory,
    frame: u32,
    asked: Instant,
    answer: Answer,
}

impl Wallpaper {
    pub fn new(data: &Path, tv: bool) -> Self {
        let memory = Memory(data.join("wallpaper-pace"));
        Self {
            painter: None,
            never: false,
            shown: (0, 0),
            governor: Governor::new(memory.read(), tv),
            began: Instant::now(),
            memory,
            frame: 0,
            asked: Instant::now(),
            answer: Answer::default(),
        }
    }

    /// Whether this frame can do with the last picture: on a slow card every other one, and two of three while someone
    /// moves about.
    fn may_wait(&mut self) -> bool {
        self.frame = self.frame.wrapping_add(1);
        let busy = TOUCHED.get().is_some_and(|touched| touched.elapsed() < HANDS_ON);
        match self.governor.effort {
            Effort::FULL => false,
            _ if busy => !self.frame.is_multiple_of(3),
            // The slower clock leaves out enough by itself.
            effort => effort.every && !self.frame.is_multiple_of(2),
        }
    }

    /// Whether there is one on this screen.
    fn wanted(&self, window: &MainWindow) -> bool {
        let ui = window.global::<Ui>();
        !self.never
            && ui.get_alive()
            && !matches!(ui.get_screen(), Screen::Splash | Screen::Player | Screen::Wall | Screen::Site)
    }

    /// Moves on what answers to the mouse, the remote and the title, and with it the art, which every theme has.
    fn answer(&mut self, ui: &Ui) {
        if !ui.get_alive() {
            return;
        }
        let passed = self.asked.elapsed();
        self.asked = Instant::now();
        let (hands, colours) = hands::now(passed, [channels(ui.get_tint_a()), channels(ui.get_tint_b())]);
        let wanted = f32::from(u8::from(match ui.get_screen() {
            Screen::Home => ui.get_past_top(),
            Screen::Details | Screen::Song | Screen::Welcome => false,
            _ => true,
        }));
        let share = 1.0 - (-passed.as_secs_f32().min(0.1) / SETTLES).exp();
        let calm = self.answer.calm + (wanted - self.answer.calm) * share;
        self.answer = Answer { hands, colours, calm };
        let [across, up] = hands.lean;
        if (ui.get_lean_x(), ui.get_lean_y()) != (across, up) {
            ui.set_lean_x(across);
            ui.set_lean_y(up);
        }
    }

    pub fn before(&mut self, window: &MainWindow, loader: &dyn Fn(&CStr) -> *const c_void) {
        let ui = window.global::<Ui>();
        self.answer(&ui);
        if !self.wanted(window) {
            if ui.get_wallpapered() {
                ui.set_wallpapered(false);
            }
            return;
        }
        if let Err(reason) = self.paint(window, loader) {
            eprintln!("Moving wallpapers aren't possible here: {reason}");
            self.never = true;
            ui.set_wallpapered(false);
        }
    }

    fn paint(&mut self, window: &MainWindow, loader: &dyn Fn(&CStr) -> *const c_void) -> Result<(), String> {
        let full = window.window().size();
        if full.width < 16 || full.height < 16 {
            return Ok(());
        }
        let took = self.governor.drawn.elapsed().as_secs_f32() * 1000.0;
        self.governor.drawn = Instant::now();
        if crate::pace::now() == Pace::Full && self.governor.took(took) {
            self.memory.write(self.governor.effort);
        }
        SLOW.set(self.governor.effort != Effort::FULL);
        let size = (full.width as i32, full.height as i32);
        if self.painter.is_none() {
            self.painter = Some(Painter::new(loader)?);
        }
        let painter = self.painter.as_mut().expect("it was made above");
        if !painter.fit(size) {
            return Err("the graphics card can't draw into its picture".into());
        }
        if self.shown == size && self.may_wait() {
            return Ok(());
        }
        let painter = self.painter.as_mut().expect("it was made above");
        let scene = SCENE.get();
        painter.take_art();
        let (light, stage) = (painter.program(Made::Air)?, painter.program(Made::Stage)?);
        let ui = window.global::<Ui>();
        let time = self.began.elapsed().as_secs_f32();
        painter.ready();
        if !window.global::<Look>().get_light() {
            painter.paint_light(light, scene, time, window, &self.answer);
        }
        painter.paint(stage, time, window, &self.answer, self.governor.effort.depth);
        if self.shown != size {
            self.shown = size;
            let id = std::num::NonZeroU32::new(painter.texture).ok_or("there is no picture")?;
            // SAFETY: it lives as long as the context, or until the next one replaces it here.
            let picture = unsafe {
                BorrowedOpenGLTextureBuilder::new_gl_2d_rgba_texture(id, (size.0 as u32, size.1 as u32).into())
            };
            ui.set_wallpaper(picture.build());
        }
        if !ui.get_wallpapered() {
            ui.set_wallpapered(true);
        }
        Ok(())
    }

    /// The picture on the graphics card, for the glass in front of it.
    pub fn texture(&self, window: &MainWindow) -> Option<u32> {
        self.painter.as_ref().map(|painter| painter.texture).filter(|id| *id != 0 && self.wanted(window))
    }

    /// Asks for the next frame, which comes when the screen shows it.
    pub fn after(&self, window: &MainWindow) {
        let every = self.governor.effort.every && crate::pace::now() == Pace::Full;
        if every && self.wanted(window) && window.global::<Ui>().get_wallpapered() {
            window.window().request_redraw();
        }
    }

    /// Frees everything, while the window's context is current.
    pub fn end(&mut self, window: &MainWindow) {
        if let Some(painter) = self.painter.take() {
            painter.delete();
        }
        self.shown = (0, 0);
        window.global::<Ui>().set_wallpapered(false);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_eye_always_moves_and_never_shows_an_edge() {
        for second in 0..600 {
            let (now, later) = (eye(second as f32, [1.0, -1.0]), eye(second as f32 + 1.5, [1.0, -1.0]));
            // On a 4K screen a near thing moves by some pixels, even where the eye turns round.
            assert!((now[0] - later[0]).hypot(now[1] - later[1]) * 3840.0 > 3.0, "{second}");
            // The picture is enlarged by at least 13.7 percent, glides by at most 0.9 of the eye's way and flows a little.
            assert!(now.iter().all(|way| way.abs() * 0.9 + 0.0104 < 0.5 - 0.5 / 1.137 + 0.004), "{now:?}");
        }
    }

    #[test]
    fn themes_have_the_scenes_of_the_phone() {
        assert_eq!(Scene::of("nuvio/"), Scene::Ribbons);
        assert_eq!(Scene::of("spatial/Dusk"), Scene::Hills);
        assert_eq!(Scene::of(crate::look::OWN), Scene::Ribbons);
        for theme in
            ["swipe", "storybook", "spotlight", "mosaic", "plaza", "tonal", "marquee", "bubbles", "greenroom", "rewind"]
        {
            assert!(crate::look::all().iter().any(|known| known.id.starts_with(&format!("{theme}/"))), "{theme}");
            assert_ne!(Scene::of(theme), Scene::Ribbons, "{theme}");
        }
    }

    fn after(governor: &mut Governor, frames: usize, milliseconds: f32) -> Effort {
        for _ in 0..frames {
            governor.took(milliseconds);
        }
        governor.effort
    }

    #[test]
    fn a_fast_card_keeps_every_pixel_and_frame() {
        let mut governor = Governor::new(None, false);
        after(&mut governor, 5000, 8.3);
        assert_eq!(after(&mut governor, 5000, 16.7), Effort::FULL);
    }

    #[test]
    fn a_slow_card_gets_fewer_pixels_and_then_fewer_frames() {
        let mut governor = Governor::new(None, false);
        assert_eq!(after(&mut governor, 100, 30.0), Effort::LESS);
        assert_eq!(after(&mut governor, 100, 30.0), Effort::LEAST);
    }

    #[test]
    fn a_tv_begins_with_less_and_tries_more_once() {
        let mut governor = Governor::new(None, true);
        assert_eq!(after(&mut governor, 200, 16.7), Effort::LESS);
        assert_eq!(after(&mut governor, 200, 16.7), Effort::FULL);
        assert_eq!(after(&mut governor, 60, 30.0), Effort::LESS);
        assert_eq!(after(&mut governor, 5000, 16.7), Effort::LESS);
    }

    #[test]
    fn a_rest_is_not_a_slow_frame() {
        let mut governor = Governor::new(None, false);
        assert_eq!(after(&mut governor, 500, 5000.0), Effort::FULL);
    }

    #[test]
    fn a_slow_card_is_known_at_the_next_start() {
        let folder = tempfile::tempdir().unwrap();
        let memory = Memory(folder.path().join("pace"));
        assert_eq!(memory.read(), None);
        for effort in [Effort::LESS, Effort::LEAST] {
            memory.write(effort);
            assert_eq!(memory.read(), Some(effort));
        }
        std::fs::write(&memory.0, "0.1.0 least").unwrap();
        assert_eq!(memory.read(), None);
    }
}
