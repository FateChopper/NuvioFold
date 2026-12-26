//! Ray-traced glass and global illumination, drawn by the graphics card in the window's own OpenGL context.
//!
//! Slint draws the screens. Before each frame this makes two pictures for it: the panes of glass, each traced ray
//! by ray, and the light that posters throw on the background. The light comes from the frame before, so whatever
//! is on the screen shines, without the screens having to describe it.

use std::cell::RefCell;
use std::collections::HashMap;
use std::ffi::{CStr, c_char, c_int, c_void};
use std::time::{Duration, Instant};

use slint::{BorrowedOpenGLTextureBuilder, Color, ComponentHandle, Image, Rgba8Pixel, SharedPixelBuffer};

use crate::boot::{Arrays, first_lines, gl};
use crate::{Look, MainWindow, Screen, Top, Ui};

const VERTEX: &str = "IN vec2 corner;\nvoid main() { gl_Position = vec4(corner, 0.0, 1.0); }\n";
const SHADER: &str = include_str!("light.glsl");
/// The most panes at once, as in the shader.
const MOST: usize = 10;
/// Frames after the last change until the light has settled.
const SETTLE: u32 = 26;
const FADE: f32 = 0.42;

/// A pane of glass on the screen, in the window's logical pixels.
#[derive(Clone, Copy)]
struct Pane {
    id: i32,
    place: [f32; 4],
    radius: f32,
    depth: f32,
    /// The turn it last answered in. See [`Light::after`].
    turn: i32,
}

/// A poster or cover, which light meets on its way. In logical pixels, like the panes.
#[derive(Clone, Copy)]
struct Solid {
    id: i32,
    place: [f32; 4],
    radius: f32,
    turn: i32,
}

#[derive(Default)]
struct Shared {
    solids: Vec<Solid>,
    panes: Vec<Pane>,
    next: i32,
    turn: i32,
    /// The scene and its blurred copy, not yet given to the graphics card.
    scene: Option<(Image, Image)>,
}

thread_local! {
    static SHARED: RefCell<Shared> = RefCell::default();
}

/// The scene that is shown from now on.
pub fn scene(picture: &Image, glass: &Image) {
    SHARED.with_borrow_mut(|shared| shared.scene = Some((picture.clone(), glass.clone())));
}

/// The newest pane has gone. Those that lie on others say so, because it would stay on the screen for a moment otherwise.
pub fn newest_left() {
    SHARED.with_borrow_mut(|shared| {
        let newest = shared.panes.iter().map(|pane| pane.id).max();
        shared.panes.retain(|pane| Some(pane.id) != newest);
    });
}

pub fn connect(window: &MainWindow) {
    let ui = window.global::<Ui>();
    ui.on_new_pane(|| {
        SHARED.with_borrow_mut(|shared| {
            shared.next += 1;
            shared.next
        })
    });
    ui.on_pane(|id, x, y, w, h, radius, depth| {
        SHARED.with_borrow_mut(|shared| {
            let pane = Pane { id, place: [x, y, w, h], radius, depth, turn: shared.turn };
            match shared.panes.iter_mut().find(|known| known.id == id) {
                Some(known) => *known = pane,
                None => shared.panes.push(pane),
            }
        });
    });
    ui.on_solid(|id, x, y, w, h, radius| {
        SHARED.with_borrow_mut(|shared| {
            let solid = Solid { id, place: [x, y, w, h], radius, turn: shared.turn };
            match shared.solids.iter_mut().find(|known| known.id == id) {
                Some(known) => *known = solid,
                None => shared.solids.push(solid),
            }
        });
    });
}

gl! {
    get_string = c"glGetString"(u32) -> *const c_char;
    create_shader = c"glCreateShader"(u32) -> u32;
    shader_source = c"glShaderSource"(u32, c_int, *const *const c_char, *const c_int);
    compile_shader = c"glCompileShader"(u32);
    get_shader = c"glGetShaderiv"(u32, u32, *mut c_int);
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
    uniform_int = c"glUniform1i"(c_int, c_int);
    uniform1 = c"glUniform1f"(c_int, f32);
    uniform2 = c"glUniform2f"(c_int, f32, f32);
    uniform3 = c"glUniform3f"(c_int, f32, f32, f32);
    uniform4 = c"glUniform4fv"(c_int, c_int, *const f32);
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
    copy_texture = c"glCopyTexSubImage2D"(u32, c_int, c_int, c_int, c_int, c_int, c_int, c_int);
    generate_mipmap = c"glGenerateMipmap"(u32);
    pixel_store = c"glPixelStorei"(u32, c_int);
    viewport = c"glViewport"(c_int, c_int, c_int, c_int);
    scissor = c"glScissor"(c_int, c_int, c_int, c_int);
    enable = c"glEnable"(u32);
    disable = c"glDisable"(u32);
    clear_color = c"glClearColor"(f32, f32, f32, f32);
    clear = c"glClear"(u32);
    color_mask = c"glColorMask"(u8, u8, u8, u8);
    draw = c"glDrawArrays"(u32, c_int, c_int);
}

const ARRAY_BUFFER: u32 = 0x8892;
const TEXTURE: u32 = 0x0DE1;
const FRAMEBUFFER: u32 = 0x8D40;
const SCISSOR: u32 = 0x0C11;
const RGBA: u32 = 0x1908;
const RGB: u32 = 0x1907;
const BYTES: u32 = 0x1401;
const RGBA8: c_int = 0x8058;
const RGB8: c_int = 0x8051;
const RGB10_A2: c_int = 0x8059;
const PACKED: u32 = 0x8368;

type Blit = unsafe extern "system" fn(c_int, c_int, c_int, c_int, c_int, c_int, c_int, c_int, u32, u32);

/// A picture on the graphics card.
#[derive(Clone, Copy, Default)]
struct Texture {
    id: u32,
    size: (i32, i32),
}

struct Program {
    id: u32,
    places: HashMap<&'static CStr, c_int>,
}

/// The pictures that depend on the window's size.
#[derive(Default)]
struct Canvas {
    window: (i32, i32),
    /// The frame before this one, at half its size.
    last: Texture,
    /// What shines in it.
    emit: Texture,
    /// The light that arrives at each place, and the one before.
    gather: [Texture; 2],
    glow: Texture,
    glass: Texture,
    /// Where the posters are.
    cards: Texture,
}

struct Tracer {
    gl: Gl,
    arrays: Option<Arrays>,
    blit: Option<Blit>,
    cards: Program,
    emit: Program,
    gather: Program,
    glow: Program,
    glass: Program,
    buffer: u32,
    array: u32,
    framebuffer: u32,
    canvas: Canvas,
    /// The two latest scenes with their blurred copies, and which is the newer one.
    scenes: [[Texture; 2]; 2],
    newer: usize,
    changed: Instant,
    scene_ready: bool,
    frame: u32,
    /// Which of the two pictures with the gathered light is the newer one.
    fresh: usize,
    page: Screen,
    /// Counts down after a change of page.
    turned: u32,
    /// How many more frames the light needs.
    settle: u32,
    ours: bool,
    asked: Instant,
    /// The light is worked out every so many frames. A slow TV gets fewer, and keeps its motion smooth.
    pace: u32,
    /// When the frame before was drawn, and the usual time between two in milliseconds.
    drawn: Instant,
    usual: f32,
    /// Where the panes were, to see whether they move.
    placed: Vec<[f32; 4]>,
}

impl Tracer {
    fn new(loader: &dyn Fn(&CStr) -> *const c_void, tv: bool) -> Result<Self, String> {
        let gl = Gl::read(loader).ok_or("OpenGL is too old")?;
        let arrays = Arrays::read(loader);
        let blit = loader(c"glBlitFramebuffer");
        // SAFETY: this is the signature OpenGL gives the function.
        let blit = (!blit.is_null()).then(|| unsafe { std::mem::transmute::<*const c_void, Blit>(blit) });
        // SAFETY: the context is current.
        let version = unsafe {
            let version = (gl.get_string)(0x1F02);
            if version.is_null() {
                return Err("OpenGL has no version".into());
            }
            CStr::from_ptr(version).to_string_lossy().into_owned()
        };
        let program = |pass: u32| Program::new(&gl, &version, pass, if tv { 6 } else { 10 });
        let (cards, emit, gather, glow, glass) = (program(0)?, program(1)?, program(2)?, program(3)?, program(4)?);
        let (mut buffer, mut array, mut framebuffer) = (0, 0, 0);
        let corners: [f32; 8] = [-1.0, -1.0, 1.0, -1.0, -1.0, 1.0, 1.0, 1.0];
        // SAFETY: the context is current, and every pointer outlives its call.
        unsafe {
            (gl.gen_buffers)(1, &mut buffer);
            (gl.bind_buffer)(ARRAY_BUFFER, buffer);
            (gl.buffer_data)(ARRAY_BUFFER, size_of_val(&corners) as isize, corners.as_ptr().cast(), 0x88E4);
            (gl.bind_buffer)(ARRAY_BUFFER, 0);
            (gl.gen_framebuffers)(1, &mut framebuffer);
            if let Some(arrays) = &arrays {
                (arrays.generate)(1, &mut array);
            }
        }
        Ok(Self {
            gl,
            arrays,
            blit,
            cards,
            emit,
            gather,
            glow,
            glass,
            buffer,
            array,
            framebuffer,
            canvas: Canvas::default(),
            scenes: Default::default(),
            newer: 0,
            changed: Instant::now(),
            scene_ready: false,
            frame: 0,
            fresh: 0,
            page: Screen::Splash,
            turned: 0,
            settle: SETTLE,
            ours: false,
            asked: Instant::now(),
            pace: if tv { 2 } else { 1 },
            drawn: Instant::now(),
            usual: 12.0,
            placed: Vec::new(),
        })
    }

    /// An empty picture, or one with these pixels.
    fn texture(
        &self,
        (width, height): (i32, i32),
        format: (c_int, u32, u32),
        smaller: bool,
        pixels: Option<&[u8]>,
    ) -> Texture {
        let gl = &self.gl;
        let mut id = 0;
        // SAFETY: the context is current, and the pixels outlive the call and fill the size.
        unsafe {
            (gl.gen_textures)(1, &mut id);
            (gl.bind_texture)(TEXTURE, id);
            let filter = if smaller { 0x2703 } else { 0x2601 };
            for (name, value) in [(0x2801, filter), (0x2800, 0x2601), (0x2802, 0x812F), (0x2803, 0x812F)] {
                (gl.texture_parameter)(TEXTURE, name, value);
            }
            (gl.pixel_store)(0x0CF5, 1);
            let data = pixels.map_or(std::ptr::null(), |pixels| pixels.as_ptr().cast());
            (gl.texture_image)(TEXTURE, 0, format.0, width, height, 0, format.1, format.2, data);
            (gl.pixel_store)(0x0CF5, 4);
            if smaller {
                (gl.generate_mipmap)(TEXTURE);
            }
        }
        Texture { id, size: (width, height) }
    }

    fn drop_texture(&self, texture: Texture) {
        if texture.id != 0 {
            // SAFETY: the context is current, and Slint keeps no use of it past this frame's start.
            unsafe { (self.gl.delete_textures)(1, &texture.id) };
        }
    }

    /// Makes the pictures for a new window size. False when the graphics card can't draw into them.
    fn fit(&mut self, window: (i32, i32), tv: bool) -> bool {
        if self.canvas.window == window {
            return true;
        }
        let old = std::mem::take(&mut self.canvas);
        for texture in [old.last, old.emit, old.gather[0], old.gather[1], old.glow, old.glass, old.cards] {
            self.drop_texture(texture);
        }
        let part = |by: i32| ((window.0 / by).max(8), (window.1 / by).max(8));
        let bytes = (RGBA8, RGBA, BYTES);
        let deep = (RGB10_A2, RGBA, PACKED);
        let few = if tv { 10 } else { 8 };
        self.canvas = Canvas {
            window,
            last: self.texture(if self.blit.is_some() { part(2) } else { window }, (RGB8, RGB, BYTES), true, None),
            emit: self.texture(part(few), bytes, true, None),
            gather: [self.texture(part(few), deep, false, None), self.texture(part(few), deep, false, None)],
            glow: self.texture(part(if tv { 3 } else { 2 }), bytes, false, None),
            glass: self.texture(window, bytes, false, None),
            cards: self.texture(part(if tv { 3 } else { 2 }), bytes, true, None),
        };
        self.settle = SETTLE;
        let canvas = &self.canvas;
        let [first, second] = canvas.gather;
        let ready = [canvas.last, canvas.emit, first, second, canvas.glow, canvas.glass, canvas.cards].into_iter().all(
            |texture| {
                self.draw_to(texture);
                // SAFETY: the context is current.
                unsafe {
                    (self.gl.clear_color)(0.0, 0.0, 0.0, 0.0);
                    (self.gl.clear)(0x4000);
                    (self.gl.check_framebuffer)(FRAMEBUFFER) == 0x8CD5
                }
            },
        );
        self.rest();
        ready
    }

    fn draw_to(&self, texture: Texture) {
        // SAFETY: the context is current.
        unsafe {
            (self.gl.bind_framebuffer)(FRAMEBUFFER, self.framebuffer);
            (self.gl.framebuffer_texture)(FRAMEBUFFER, 0x8CE0, TEXTURE, texture.id, 0);
            (self.gl.viewport)(0, 0, texture.size.0, texture.size.1);
        }
    }

    /// Leaves the context as Slint expects it.
    fn rest(&self) {
        let gl = &self.gl;
        // SAFETY: the context is current.
        unsafe {
            for unit in (0..10).rev() {
                (gl.active_texture)(0x84C0 + unit);
                (gl.bind_texture)(TEXTURE, 0);
            }
            (gl.disable)(SCISSOR);
            (gl.use_program)(0);
            (gl.bind_buffer)(ARRAY_BUFFER, 0);
            if let Some(arrays) = &self.arrays {
                (arrays.bind)(0);
            }
            (gl.bind_framebuffer)(FRAMEBUFFER, 0);
            (gl.viewport)(0, 0, self.canvas.window.0, self.canvas.window.1);
        }
    }

    fn take_scene(&mut self, (picture, glass): (Image, Image)) {
        let upload = |image: &Image, smaller: bool| -> Option<Texture> {
            let pixels: SharedPixelBuffer<Rgba8Pixel> = image.to_rgba8()?;
            let size = (pixels.width() as i32, pixels.height() as i32);
            Some(self.texture(size, (RGBA8, RGBA, BYTES), smaller, Some(pixels.as_bytes())))
        };
        let (Some(picture), Some(glass)) = (upload(&picture, true), upload(&glass, false)) else { return };
        let next = 1 - self.newer;
        let old = std::mem::replace(&mut self.scenes[next], [picture, glass]);
        for texture in old {
            self.drop_texture(texture);
        }
        if !self.scene_ready {
            // There is nothing to fade from yet.
            self.scene_ready = true;
            self.newer = next;
            self.changed = Instant::now() - Duration::from_secs(5);
            return;
        }
        self.newer = next;
        self.changed = Instant::now();
    }

    /// Draws the pictures for this frame.
    fn before(&mut self, window: &MainWindow, wallpaper: Option<u32>) {
        let (ui, look) = (window.global::<Ui>(), window.global::<Look>());
        if let Some(scene) = SHARED.with_borrow_mut(|shared| shared.scene.take()) {
            self.take_scene(scene);
        }
        if !self.scene_ready {
            return;
        }
        if !self.ours {
            self.settle = SETTLE;
        }
        let scale = window.window().scale_factor();
        let unit = ui.get_u() * scale;
        let (rays, bounce) = (ui.get_rays(), ui.get_bounce());
        let fade = if ui.get_reduce_motion() { 0.01 } else { FADE };
        let since = self.changed.elapsed().as_secs_f32();
        let shown = (since / fade).min(1.0);
        let shown = shown * shown * (3.0 - 2.0 * shown);
        let mut panes = SHARED.with_borrow(|shared| shared.panes.clone());
        if !rays {
            panes.clear();
        }
        // The newest lies on top of the others, and has to be there.
        let skip = panes.len().saturating_sub(MOST);
        let panes: Vec<([f32; 4], [f32; 4])> = panes[skip..]
            .iter()
            .map(|pane| {
                let place = pane.place.map(|at| at * scale);
                let radius = (pane.radius * scale).min(place[2].min(place[3]) / 2.0);
                (place, [radius, pane.depth, 1.0, 0.0])
            })
            .collect();
        self.frame = self.frame.wrapping_add(1);
        let took = self.drawn.elapsed().as_secs_f32() * 1000.0;
        self.drawn = Instant::now();
        // Longer pauses are rests, not slow frames.
        if took < 120.0 && crate::pace::now() == crate::pace::Pace::Full {
            self.usual += (took - self.usual) * 0.05;
            if self.usual > 21.0 && self.pace < 4 && self.frame.is_multiple_of(32) {
                self.pace += 1;
            } else if self.usual < 17.5 && self.pace > 1 && self.frame.is_multiple_of(600) {
                self.pace -= 1;
            }
        }
        let due = self.frame.is_multiple_of(self.pace) || self.settle == SETTLE && self.pace < 3;
        let moved = panes.iter().map(|pane| pane.0).ne(self.placed.iter().copied());
        self.placed = panes.iter().map(|pane| pane.0).collect();
        let screen = ui.get_screen();
        if screen != self.page {
            (self.page, self.turned) = (screen, 7);
        }
        let living = if !ui.get_alive() || wallpaper.is_some() {
            0.0
        } else if matches!(screen, Screen::Home | Screen::Details) {
            0.34
        } else {
            0.62
        };
        let gl = &self.gl;
        let canvas = &self.canvas;
        // SAFETY: the context is current, and every pointer outlives its call.
        unsafe {
            for feature in [0x0B44, 0x0B71, 0x0B90, SCISSOR, 0x0BE2] {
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
        let (flat_places, flat_more): (Vec<f32>, Vec<f32>) =
            (panes.iter().flat_map(|pane| pane.0).collect(), panes.iter().flat_map(|pane| pane.1).collect());
        if due {
            self.fresh = 1 - self.fresh;
        }
        let fresh = self.fresh;
        let start = |program: &Program, out: Texture| {
            self.draw_to(out);
            let older = &self.scenes[1 - self.newer];
            let older = if older[0].id == 0 { &self.scenes[self.newer] } else { older };
            let newer = &self.scenes[self.newer];
            let inputs = [
                (c"uSceneA", older[0]),
                (c"uSceneB", newer[0]),
                (c"uSoftA", older[1]),
                (c"uSoftB", newer[1]),
                (c"uLast", canvas.last),
                (c"uEmit", canvas.emit),
                (c"uGlow", canvas.glow),
                (c"uCards", canvas.cards),
                (c"uWall", Texture { id: wallpaper.unwrap_or_default(), size: canvas.window }),
                // What this pass draws into can't be read at the same time.
                (
                    c"uGather",
                    canvas.gather
                        [if [canvas.emit.id, canvas.gather[fresh].id].contains(&out.id) { 1 - fresh } else { fresh }],
                ),
            ];
            // SAFETY: the context is current, and every pointer outlives its call.
            unsafe {
                (gl.use_program)(program.id);
                for (unit, (name, texture)) in inputs.into_iter().enumerate() {
                    (gl.active_texture)(0x84C0 + unit as u32);
                    let read = if texture.id == out.id { 0 } else { texture.id };
                    (gl.bind_texture)(TEXTURE, read);
                    (gl.uniform_int)(program.place(name), unit as c_int);
                }
                (gl.active_texture)(0x84C0);
                let one = |name: &'static CStr, value: f32| (gl.uniform1)(program.place(name), value);
                let three = |name: &'static CStr, value: Color| {
                    let part = |channel: u8| f32::from(channel) / 255.0;
                    (gl.uniform3)(program.place(name), part(value.red()), part(value.green()), part(value.blue()));
                };
                (gl.uniform2)(program.place(c"uWindow"), canvas.window.0 as f32, canvas.window.1 as f32);
                (gl.uniform2)(program.place(c"uOut"), out.size.0 as f32, out.size.1 as f32);
                (gl.uniform2)(program.place(c"uLean"), ui.get_lean_x(), ui.get_lean_y());
                one(c"uUnit", unit);
                one(c"uFrame", (self.frame % 4096) as f32);
                one(c"uShown", shown);
                one(c"uPlain", f32::from(u8::from(look.get_top() == Top::Framed && screen == Screen::Home)));
                // Only these two darken their picture. The others leave what the last one set.
                let veiled = !ui.get_tv() && matches!(screen, Screen::Home | Screen::Details);
                one(c"uVeil", if veiled { ui.get_veil() } else { 0.0 });
                one(c"uLight", f32::from(u8::from(look.get_light())));
                one(c"uLiving", living);
                one(c"uWallShare", if wallpaper.is_some() { ui.get_wallpaper_share() } else { 0.0 });
                one(c"uDrift", ui.get_drift());
                one(c"uBounce", f32::from(u8::from(bounce)));
                // The first thing a slow graphics card goes without. They would also lag behind the posters there.
                one(c"uPolish", f32::from(u8::from(rays && self.pace < 3)));
                // The light of the page before has to go at once.
                one(
                    c"uKeep",
                    if self.turned > 0 {
                        0.45
                    } else if self.settle > SETTLE - 5 {
                        0.75
                    } else {
                        0.88
                    },
                );
                one(c"uCalm", if since < fade + 0.1 { 0.14 } else { 0.0 });
                one(c"uPanes", panes.len() as f32);
                one(c"uClear", f32::from(u8::from(look.get_panes())));
                three(c"uBack", look.get_background());
                three(c"uBackEnd", look.get_background_end());
                three(c"uTintA", ui.get_tint_a());
                three(c"uTintB", ui.get_tint_b());
                three(c"uSurface", look.get_surface());
                if !panes.is_empty() {
                    (gl.uniform4)(program.place(c"uPane"), panes.len() as c_int, flat_places.as_ptr());
                    (gl.uniform4)(program.place(c"uPaneMore"), panes.len() as c_int, flat_more.as_ptr());
                }
            }
        };
        // SAFETY: the context is current.
        let fill = || unsafe { (gl.draw)(5, 0, 4) };
        if due {
            start(&self.cards, canvas.cards);
            // SAFETY: the context is current.
            unsafe {
                (gl.clear_color)(0.0, 0.0, 0.0, 0.0);
                (gl.clear)(0x4000);
                (gl.enable)(SCISSOR);
            }
            let share = canvas.cards.size.0 as f32 / canvas.window.0 as f32;
            for (place, radius) in SHARED.with_borrow(|shared| solids(shared, scale, canvas.window)) {
                let [x, y, w, h] = place.map(|at| at * share);
                // SAFETY: the context is current, and every pointer outlives its call.
                unsafe {
                    (gl.scissor)(
                        x.floor() as c_int - 1,
                        y.floor() as c_int - 1,
                        w.ceil() as c_int + 3,
                        h.ceil() as c_int + 3,
                    );
                    (gl.uniform4)(self.cards.place(c"uRect"), 1, place.as_ptr());
                    (gl.uniform4)(self.cards.place(c"uMore"), 1, [radius, 0.0, 0.0, 0.0].as_ptr());
                }
                fill();
            }
            // SAFETY: the context is current.
            unsafe {
                (gl.disable)(SCISSOR);
                (gl.bind_texture)(TEXTURE, canvas.cards.id);
                (gl.generate_mipmap)(TEXTURE);
            }
        }
        if due && (rays || bounce) {
            start(&self.emit, canvas.emit);
            fill();
            // SAFETY: the context is current.
            unsafe {
                (gl.bind_texture)(TEXTURE, canvas.emit.id);
                (gl.generate_mipmap)(TEXTURE);
            }
        }
        if due && bounce {
            start(&self.gather, canvas.gather[fresh]);
            fill();
        }
        if due || moved {
            start(&self.glow, canvas.glow);
            fill();
        }
        if (due || moved || since < fade + 0.1) && !panes.is_empty() {
            start(&self.glass, canvas.glass);
            for (place, more) in &panes {
                let from = (place[0].floor() as c_int - 1, place[1].floor() as c_int - 1);
                // SAFETY: the context is current, and every pointer outlives its call.
                unsafe {
                    (gl.enable)(SCISSOR);
                    (gl.scissor)(from.0, from.1, place[2].ceil() as c_int + 3, place[3].ceil() as c_int + 3);
                    (gl.uniform4)(self.glass.place(c"uRect"), 1, place.as_ptr());
                    (gl.uniform4)(self.glass.place(c"uMore"), 1, more.as_ptr());
                }
                fill();
            }
        }
        // SAFETY: the context is current.
        unsafe { (gl.disable_vertices)(0) };
        self.rest();
    }

    /// Keeps the finished frame as the light for the next one, and asks for more frames until it has settled.
    fn after(&mut self, window: &MainWindow) {
        let gl = &self.gl;
        let (last, size) = (self.canvas.last, self.canvas.window);
        // SAFETY: the context is current.
        let keep = || unsafe {
            if let Some(blit) = self.blit {
                self.draw_to(last);
                // From the window into the picture.
                (gl.bind_framebuffer)(0x8CA8, 0);
                blit(0, 0, size.0, size.1, 0, 0, last.size.0, last.size.1, 0x4000, 0x2601);
            } else {
                (gl.bind_framebuffer)(FRAMEBUFFER, 0);
            }
            (gl.bind_texture)(TEXTURE, last.id);
            if self.blit.is_none() {
                (gl.copy_texture)(TEXTURE, 0, 0, 0, 0, 0, size.0, size.1);
            }
            (gl.generate_mipmap)(TEXTURE);
        };
        if self.pace < 3 || (self.frame + 1).is_multiple_of(self.pace) {
            keep();
        }
        self.rest();
        if self.frame.is_multiple_of(self.pace) {
            self.settle = self.settle.saturating_sub(1);
            self.turned = self.turned.saturating_sub(1);
        }
        self.ours = self.settle > 0;
        if self.ours {
            window.window().request_redraw();
        }
        // Panes don't say when they go. Whoever doesn't answer a call is gone.
        if self.asked.elapsed() > Duration::from_millis(180) {
            self.asked = Instant::now();
            let turn = SHARED.with_borrow_mut(|shared| {
                let now = shared.turn;
                shared.panes.retain(|pane| pane.turn == now);
                shared.solids.retain(|solid| solid.turn == now);
                shared.turn += 1;
                shared.turn
            });
            window.global::<Ui>().set_pane_turn(turn);
        }
    }

    fn delete(mut self) {
        let textures = [
            self.canvas.last,
            self.canvas.emit,
            self.canvas.gather[0],
            self.canvas.gather[1],
            self.canvas.glow,
            self.canvas.glass,
            self.canvas.cards,
        ]
        .into_iter()
        .chain(self.scenes.iter().flatten().copied())
        .collect::<Vec<_>>();
        for texture in textures {
            self.drop_texture(texture);
        }
        self.canvas = Canvas::default();
        // SAFETY: the context is current, and nothing uses these any more.
        unsafe {
            for program in [&self.cards, &self.emit, &self.gather, &self.glow, &self.glass] {
                (self.gl.delete_program)(program.id);
            }
            (self.gl.delete_buffers)(1, &self.buffer);
            (self.gl.delete_framebuffers)(1, &self.framebuffer);
            if let Some(arrays) = &self.arrays {
                (arrays.delete)(1, &self.array);
            }
        }
    }
}

impl Program {
    fn new(gl: &Gl, version: &str, pass: u32, rays: u32) -> Result<Self, String> {
        // SAFETY: the context is current, and every pointer outlives its call.
        unsafe {
            let id = (gl.create_program)();
            for (kind, fragment, body) in [(0x8B31, false, VERTEX), (0x8B30, true, SHADER)] {
                let first = first_lines(version, fragment);
                let lod = if first.contains("300 es") || first.contains("150") {
                    "#define LOD textureLod\n"
                } else {
                    "#define LOD texture2DLod\n"
                };
                // Extensions have to come right after the version.
                let first = if lod.contains("2D") && fragment {
                    first.replacen('\n', "\n#extension GL_ARB_shader_texture_lod : enable\n", 1)
                } else {
                    first
                };
                let source = format!("{first}{lod}#define PASS {pass}\n#define RAYS {rays}\n{body}");
                let shader = (gl.create_shader)(kind);
                (gl.shader_source)(shader, 1, &source.as_ptr().cast(), &(source.len() as c_int));
                (gl.compile_shader)(shader);
                let mut fine = 0;
                (gl.get_shader)(shader, 0x8B81, &mut fine);
                if fine == 0 {
                    let mut log = vec![0u8; 2000];
                    let mut length = 0;
                    (gl.shader_log)(shader, 2000, &mut length, log.as_mut_ptr().cast());
                    log.truncate(length.max(0) as usize);
                    return Err(format!("pass {pass}: {}", String::from_utf8_lossy(&log)));
                }
                (gl.attach_shader)(id, shader);
                (gl.delete_shader)(shader);
            }
            (gl.bind_attribute)(id, 0, c"corner".as_ptr());
            (gl.link_program)(id);
            let mut linked = 0;
            (gl.get_program)(id, 0x8B82, &mut linked);
            if linked == 0 {
                return Err(format!("pass {pass} can't be linked"));
            }
            let names = [
                c"uWindow",
                c"uOut",
                c"uUnit",
                c"uFrame",
                c"uSceneA",
                c"uSceneB",
                c"uSoftA",
                c"uSoftB",
                c"uShown",
                c"uPlain",
                c"uBack",
                c"uBackEnd",
                c"uVeil",
                c"uLight",
                c"uTintA",
                c"uTintB",
                c"uLiving",
                c"uWall",
                c"uWallShare",
                c"uDrift",
                c"uLast",
                c"uEmit",
                c"uGather",
                c"uGlow",
                c"uCards",
                c"uLean",
                c"uPolish",
                c"uKeep",
                c"uCalm",
                c"uBounce",
                c"uPanes",
                c"uRect",
                c"uMore",
                c"uSurface",
                c"uClear",
                c"uPane",
                c"uPaneMore",
            ];
            let places = names.into_iter().map(|name| (name, (gl.uniform_location)(id, name.as_ptr()))).collect();
            Ok(Self { id, places })
        }
    }

    fn place(&self, name: &'static CStr) -> c_int {
        self.places.get(name).copied().unwrap_or(-1)
    }
}

/// The posters that show in the window, in its real pixels, with the radius of their corners.
fn solids(shared: &Shared, scale: f32, window: (i32, i32)) -> Vec<([f32; 4], f32)> {
    let shows = |[x, y, w, h]: [f32; 4]| x + w > 0.0 && y + h > 0.0 && x < window.0 as f32 && y < window.1 as f32;
    let real = |solid: &Solid| {
        let place = solid.place.map(|at| at * scale);
        (place, (solid.radius * scale).min(place[2].min(place[3]) / 2.0))
    };
    shared.solids.iter().map(real).filter(|(place, _)| shows(*place)).collect()
}

#[derive(Default)]
pub struct Light {
    tracer: Option<Tracer>,
    /// This graphics card can't do it. The screens then have their usual glass.
    never: bool,
    shown: Option<(i32, i32)>,
}

impl Light {
    pub fn before(&mut self, window: &MainWindow, loader: &dyn Fn(&CStr) -> *const c_void, wallpaper: Option<u32>) {
        let ui = window.global::<Ui>();
        let wanted = (ui.get_rays() || ui.get_bounce())
            && !matches!(ui.get_screen(), Screen::Splash | Screen::Player | Screen::Wall | Screen::Site);
        if self.never || !wanted {
            return;
        }
        let tv = ui.get_tv();
        let mut tracer = match self.tracer.take().map_or_else(|| Tracer::new(loader, tv), Ok) {
            Ok(tracer) => tracer,
            Err(reason) => {
                eprintln!("Ray tracing isn't possible here: {reason}");
                self.never = true;
                return;
            }
        };
        let size = window.window().size();
        let size = (size.width as i32, size.height as i32);
        if size.0 < 16 || size.1 < 16 {
            self.tracer = Some(tracer);
            return;
        }
        if !tracer.fit(size, tv) {
            eprintln!("Ray tracing isn't possible here: the graphics card can't draw into its pictures");
            tracer.delete();
            self.never = true;
            ui.set_traced(false);
            return;
        }
        tracer.before(window, wallpaper);
        if self.shown != Some(size) && tracer.scene_ready {
            self.shown = Some(size);
            let borrow = |texture: Texture| {
                let id = std::num::NonZeroU32::new(texture.id).expect("the picture exists");
                let size = (texture.size.0 as u32, texture.size.1 as u32).into();
                // SAFETY: it lives as long as the context, or until the next one replaces it here.
                unsafe { BorrowedOpenGLTextureBuilder::new_gl_2d_rgba_texture(id, size) }.build()
            };
            ui.set_glass_rays(borrow(tracer.canvas.glass));
            ui.set_glow(borrow(tracer.canvas.glow));
            ui.set_traced(true);
        }
        self.tracer = Some(tracer);
    }

    pub fn after(&mut self, window: &MainWindow) {
        let ui = window.global::<Ui>();
        if matches!(ui.get_screen(), Screen::Splash | Screen::Player | Screen::Wall | Screen::Site)
            || !(ui.get_rays() || ui.get_bounce())
        {
            return;
        }
        if let Some(tracer) = self.tracer.as_mut().filter(|tracer| tracer.canvas.window.0 > 0) {
            tracer.after(window);
        }
    }

    /// Frees everything, while the window's context is current.
    pub fn end(&mut self, window: &MainWindow) {
        if let Some(tracer) = self.tracer.take() {
            tracer.delete();
        }
        self.shown = None;
        window.global::<Ui>().set_traced(false);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn only_posters_in_the_window_meet_the_light() {
        let solid = |id, x, y| Solid { id, place: [x, y, 100.0, 150.0], radius: 400.0, turn: 0 };
        let placed = vec![solid(1, 10.0, 20.0), solid(2, 10.0, 500.0), solid(3, -200.0, 20.0), solid(4, -50.0, 20.0)];
        let shared = Shared { solids: placed, ..Shared::default() };
        let seen = solids(&shared, 2.0, (800, 600));
        // In the window's real pixels, and no rounder than a circle.
        assert_eq!(seen, [([20.0, 40.0, 200.0, 300.0], 100.0), ([-100.0, 40.0, 200.0, 300.0], 100.0)]);
    }
}
