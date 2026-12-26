//! The moving wallpapers behind the screens, one for each kind of theme.
//!
//! The graphics card works them out for every pixel of the window and for every frame the screen shows, so on a 4K
//! screen with 120 Hz they have that size and that pace. The scenes are the phone app's.

pub mod hands;
mod parts;

use std::cell::Cell;
use std::ffi::{CStr, c_char, c_int, c_void};
use std::path::{Path, PathBuf};
use std::time::{Duration, Instant};

use parts::Page;
use slint::{BorrowedOpenGLTextureBuilder, Color, ComponentHandle};

use crate::boot::{Arrays, first_lines, gl};
use crate::pace::Pace;
use crate::{Look, MainWindow, Screen, Ui};

const VERTEX: &str = "IN vec2 corner;\nvoid main() { gl_Position = vec4(corner, 0.0, 1.0); }\n";
const START: &str = include_str!("wallpapers/start.glsl");
const MOTES: &str = include_str!("wallpapers/motes.glsl");
/// How much faster than the clock they move, as on the phone.
const PACE: f32 = 1.35;
/// Frames that take longer than this are late, in milliseconds.
const LATE: f32 = 21.0;
/// Frames that take less than this leave time for more.
const ON_TIME: f32 = 17.5;
/// How long after a key a slow card draws most frames without a new wallpaper, so that the focus moves smoothly.
const HANDS_ON: Duration = Duration::from_millis(400);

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

    fn source(self) -> &'static str {
        match self {
            Self::Ribbons | Self::TwoRibbons => include_str!("wallpapers/ribbons.glsl"),
            Self::Stars => include_str!("wallpapers/stars.glsl"),
            Self::Aurora => include_str!("wallpapers/aurora.glsl"),
            Self::Orbs => include_str!("wallpapers/orbs.glsl"),
            Self::Discs => include_str!("wallpapers/discs.glsl"),
            Self::Shapes => include_str!("wallpapers/shapes.glsl"),
            Self::Beams => include_str!("wallpapers/beams.glsl"),
            Self::Silk => include_str!("wallpapers/silk.glsl"),
            Self::Dots => include_str!("wallpapers/dots.glsl"),
            Self::Hills => include_str!("wallpapers/hills.glsl"),
            Self::Waves => include_str!("wallpapers/waves.glsl"),
        }
    }

    fn has_motes(self) -> bool {
        matches!(self, Self::Aurora | Self::Silk | Self::Hills)
    }

    fn fragment(self) -> String {
        let motes = self.has_motes();
        let over = if motes { "motes(p)" } else { "vec3(0.0)" };
        // Slint wants colours that aren't yet multiplied with how much they cover.
        format!(
            "{START}{}{}\nvoid main() {{\n    vec2 p = gl_FragCoord.xy * window / size;\n    vec4 all = scene(p);\n    \
             vec3 sum = min(all.rgb + {over}, 1.0);\n    float cover = max(all.a, max(sum.r, max(sum.g, sum.b)));\n    \
             color = vec4(sum / max(cover, 0.001), cover);\n}}\n",
            self.source(),
            if motes { MOTES } else { "" }
        )
    }
}

thread_local! {
    static SCENE: Cell<Scene> = const { Cell::new(Scene::Ribbons) };
    static SLOW: Cell<bool> = const { Cell::new(false) };
    static TOUCHED: Cell<Option<Instant>> = const { Cell::new(None) };
}

/// The scene that is shown from now on.
pub fn show(scene: Scene) {
    SCENE.set(scene);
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
    uniform_location = c"glGetUniformLocation"(u32, *const c_char) -> c_int;
    uniform1 = c"glUniform1f"(c_int, f32);
    uniform2 = c"glUniform2f"(c_int, f32, f32);
    uniform3 = c"glUniform3f"(c_int, f32, f32, f32);
    uniforms3 = c"glUniform3fv"(c_int, c_int, *const f32);
    uniforms4 = c"glUniform4fv"(c_int, c_int, *const f32);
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
    program: Option<(Scene, u32)>,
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
        Ok(Self { gl, arrays, version, buffer, array, framebuffer, texture: 0, size: (0, 0), program: None })
    }

    /// Makes the picture for a new size. False when the graphics card can't draw into it.
    fn fit(&mut self, size: (i32, i32)) -> bool {
        if self.size == size {
            return true;
        }
        let gl = &self.gl;
        // SAFETY: the context is current, and Slint is given the new picture before it draws.
        unsafe {
            (gl.delete_textures)(1, &self.texture);
            (gl.gen_textures)(1, &mut self.texture);
            (gl.bind_texture)(TEXTURE, self.texture);
            for (name, value) in [(0x2801, 0x2703), (0x2800, 0x2601), (0x2802, 0x812F), (0x2803, 0x812F)] {
                (gl.texture_parameter)(TEXTURE, name, value);
            }
            (gl.texture_image)(TEXTURE, 0, 0x8058, size.0, size.1, 0, 0x1908, 0x1401, std::ptr::null());
            (gl.generate_mipmap)(TEXTURE);
            (gl.bind_framebuffer)(FRAMEBUFFER, self.framebuffer);
            (gl.framebuffer_texture)(FRAMEBUFFER, 0x8CE0, TEXTURE, self.texture, 0);
            let ready = (gl.check_framebuffer)(FRAMEBUFFER) == 0x8CD5;
            (gl.bind_framebuffer)(FRAMEBUFFER, 0);
            self.size = size;
            ready
        }
    }

    fn program(&mut self, scene: Scene) -> Result<u32, String> {
        if let Some((_, id)) = self.program.filter(|(made, _)| *made == scene) {
            return Ok(id);
        }
        let gl = &self.gl;
        // SAFETY: the context is current, and every pointer outlives its call.
        unsafe {
            if let Some((_, old)) = self.program.take() {
                (gl.delete_program)(old);
            }
            let id = (gl.create_program)();
            let fragment = format!("uniform vec2 size;\n{}", scene.fragment());
            let mut log = vec![0u8; 2000];
            for (kind, fragment, body) in [(0x8B31, false, VERTEX), (0x8B30, true, fragment.as_str())] {
                let source = format!("{}{body}", first_lines(&self.version, fragment));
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
                return Err(format!("{scene:?}: {}", String::from_utf8_lossy(&log)));
            }
            self.program = Some((scene, id));
            Ok(id)
        }
    }

    fn paint(&self, program: u32, scene: Scene, time: f32, window: &MainWindow, answer: &Answer) {
        let gl = &self.gl;
        let (ui, look) = (window.global::<Ui>(), window.global::<Look>());
        let full = window.window().size();
        let unit = ui.get_u() * window.window().scale_factor();
        let hands = &answer.hands;
        // SAFETY: the context is current, and every pointer outlives its call.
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
            (gl.bind_framebuffer)(FRAMEBUFFER, self.framebuffer);
            (gl.viewport)(0, 0, self.size.0, self.size.1);
            (gl.use_program)(program);
            let place = |name: &CStr| (gl.uniform_location)(program, name.as_ptr());
            let colour = |name: &CStr, value: Color| {
                let [red, green, blue] = channels(value);
                (gl.uniform3)(place(name), red, green, blue);
            };
            (gl.uniform2)(place(c"size"), self.size.0 as f32, self.size.1 as f32);
            (gl.uniform2)(place(c"window"), full.width as f32, full.height as f32);
            (gl.uniform1)(place(c"density"), unit * 1.3);
            (gl.uniform1)(place(c"time"), time * PACE);
            (gl.uniform2)(place(c"tilt"), hands.lean[0], hands.lean[1]);
            (gl.uniform2)(place(c"touched"), hands.centre[0], hands.centre[1]);
            (gl.uniform1)(place(c"ripple"), hands.ring);
            (gl.uniform1)(place(c"since"), hands.ring * 1.5);
            (gl.uniform1)(place(c"mixed"), f32::from(u8::from(scene == Scene::TwoRibbons)));
            let [accent, other] = answer.colours;
            (gl.uniform3)(place(c"accent"), accent[0], accent[1], accent[2]);
            (gl.uniform3)(place(c"other"), other[0], other[1], other[2]);
            colour(c"sky", look.get_background());
            colour(c"ground", look.get_background_end());
            let page =
                Page { width: full.width as f32, height: full.height as f32, density: unit * 1.3, time: time * PACE };
            for part in parts::of(scene, page, accent, other) {
                let send = if part.width == 4 { gl.uniforms4 } else { gl.uniforms3 };
                send(place(part.name), (part.values.len() / part.width) as c_int, part.values.as_ptr());
            }
            (gl.draw)(5, 0, 4);
            (gl.disable_vertices)(0);
            (gl.bind_framebuffer)(FRAMEBUFFER, 0);
            (gl.active_texture)(0x84C0);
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
            if let Some((_, id)) = self.program {
                (self.gl.delete_program)(id);
            }
            (self.gl.delete_textures)(1, &self.texture);
            (self.gl.delete_framebuffers)(1, &self.framebuffer);
            (self.gl.delete_buffers)(1, &self.buffer);
            if let Some(arrays) = &self.arrays {
                (arrays.delete)(1, &self.array);
            }
        }
    }
}

/// What a graphics card can keep up with: first every pixel of every frame, then a quarter of the pixels, then fewer frames.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
struct Effort {
    /// One pixel of the picture is this many of the window, in both directions.
    coarse: i32,
    /// Frames follow each other at the screen's pace. Without it the app's slower clock asks for them.
    every: bool,
}

impl Effort {
    const FULL: Self = Self { coarse: 1, every: true };
    const LESS: Self = Self { coarse: 2, every: true };
    const LEAST: Self = Self { coarse: 2, every: false };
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

    /// Whether this frame can do with the last picture: on a slow card, two of three while someone moves about.
    fn may_wait(&mut self) -> bool {
        self.frame = self.frame.wrapping_add(1);
        let busy = TOUCHED.get().is_some_and(|touched| touched.elapsed() < HANDS_ON);
        busy && self.governor.effort != Effort::FULL && !self.frame.is_multiple_of(3)
    }

    /// Whether there is one on this screen. On a light theme it would take the dark letters their ground.
    fn wanted(&self, window: &MainWindow) -> bool {
        let ui = window.global::<Ui>();
        !self.never
            && ui.get_alive()
            && !window.global::<Look>().get_light()
            && !matches!(ui.get_screen(), Screen::Splash | Screen::Player)
    }

    /// Moves on what answers to the mouse, the remote and the title, and with it the art, which every theme has.
    fn answer(&mut self, ui: &Ui) {
        if !ui.get_alive() {
            return;
        }
        let passed = self.asked.elapsed();
        self.asked = Instant::now();
        let (hands, colours) = hands::now(passed, [channels(ui.get_tint_a()), channels(ui.get_tint_b())]);
        self.answer = Answer { hands, colours };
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
        let coarse = self.governor.effort.coarse;
        let size = (full.width as i32 / coarse, full.height as i32 / coarse);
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
        let program = painter.program(scene)?;
        let ui = window.global::<Ui>();
        painter.paint(program, scene, self.began.elapsed().as_secs_f32(), window, &self.answer);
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
