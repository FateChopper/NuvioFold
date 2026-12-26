//! Draws the pictures between two frames, in the window's own OpenGL context. `motion.glsl` explains the steps.

use std::ffi::{CStr, c_char, c_int, c_void};

use crate::boot::{Arrays, first_lines, gl};

gl! {
    get_string = c"glGetString"(u32) -> *const c_char;
    create_shader = c"glCreateShader"(u32) -> u32;
    shader_source = c"glShaderSource"(u32, c_int, *const *const c_char, *const c_int);
    compile_shader = c"glCompileShader"(u32);
    delete_shader = c"glDeleteShader"(u32);
    create_program = c"glCreateProgram"() -> u32;
    attach_shader = c"glAttachShader"(u32, u32);
    link_program = c"glLinkProgram"(u32);
    get_program = c"glGetProgramiv"(u32, u32, *mut c_int);
    program_log = c"glGetProgramInfoLog"(u32, c_int, *mut c_int, *mut c_char);
    use_program = c"glUseProgram"(u32);
    delete_program = c"glDeleteProgram"(u32);
    uniform_location = c"glGetUniformLocation"(u32, *const c_char) -> c_int;
    uniform_unit = c"glUniform1i"(c_int, c_int);
    uniform_number = c"glUniform1f"(c_int, f32);
    gen_textures = c"glGenTextures"(c_int, *mut u32);
    delete_textures = c"glDeleteTextures"(c_int, *const u32);
    active_texture = c"glActiveTexture"(u32);
    bind_texture = c"glBindTexture"(u32, u32);
    texture_parameter = c"glTexParameteri"(u32, u32, c_int);
    texture_image = c"glTexImage2D"(u32, c_int, c_int, c_int, c_int, c_int, u32, u32, *const c_void);
    generate_smaller = c"glGenerateMipmap"(u32);
    gen_framebuffers = c"glGenFramebuffers"(c_int, *mut u32);
    delete_framebuffers = c"glDeleteFramebuffers"(c_int, *const u32);
    bind_framebuffer = c"glBindFramebuffer"(u32, u32);
    framebuffer_texture = c"glFramebufferTexture2D"(u32, u32, u32, u32, c_int);
    framebuffer_status = c"glCheckFramebufferStatus"(u32) -> u32;
    viewport = c"glViewport"(c_int, c_int, c_int, c_int);
    disable = c"glDisable"(u32);
    color_mask = c"glColorMask"(u8, u8, u8, u8);
    draw = c"glDrawArrays"(u32, c_int, c_int);
}

const SHADERS: &str = include_str!("motion.glsl");
/// One triangle that covers everything.
const VERTEX: &str = "out vec2 at;
void main() {
    at = vec2(gl_VertexID == 1 ? 2.0 : 0.0, gl_VertexID == 2 ? 2.0 : 0.0);
    gl_Position = vec4(at * 2.0 - 1.0, 0.0, 1.0);
}
";

const TEXTURE: u32 = 0x0DE1;
const FRAMEBUFFER: u32 = 0x8D40;
const COLOR: u32 = 0x8CE0;
const RGBA8: c_int = 0x8058;
const RGBA16F: c_int = 0x881A;

/// How many full frames are kept: the two around the present, and those that came early.
pub const KEPT: usize = 4;
/// Sizes of the small frames, each half as large as the one before.
const LEVELS: usize = 4;
/// The largest of them, whatever the size of the window, so that the search costs the same.
const SEARCHED: (f32, f32) = (480.0, 270.0);

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Step {
    Marks,
    Grey,
    Half,
    Coarse,
    Finer,
    Exact,
    Settle,
    Whole,
    Through,
    Between,
}

const STEPS: [Step; 10] = [
    Step::Marks,
    Step::Grey,
    Step::Half,
    Step::Coarse,
    Step::Finer,
    Step::Exact,
    Step::Settle,
    Step::Whole,
    Step::Through,
    Step::Between,
];

#[derive(Debug, Clone, Copy, Default)]
struct Texture {
    id: u32,
    width: c_int,
    height: c_int,
}

#[derive(Clone, Copy, Default)]
struct Frame {
    picture: Texture,
    /// Where mpv draws it.
    framebuffer: u32,
    /// Whether subtitles are marked in it, in one pixel.
    marks: Texture,
    /// From large to small.
    grey: [Texture; LEVELS],
}

#[derive(Clone, Copy)]
struct Program {
    id: u32,
    inputs: [c_int; 4],
    time: c_int,
}

/// What was worked out last, so that a picture that is shown again costs little.
#[derive(Debug, Clone, Copy, Default, PartialEq)]
struct Known {
    pair: Option<(usize, usize)>,
    time: Option<f32>,
}

/// Everything on the graphics card. It only lives while films are smoothed.
pub struct Painter {
    gl: Gl,
    arrays: Arrays,
    array: u32,
    programs: [Program; STEPS.len()],
    framebuffer: u32,
    size: (c_int, c_int),
    /// Where the pictures go: the window.
    target: u32,
    frames: [Frame; KEPT],
    /// The guesses of every level, before and after they are settled.
    guesses: [[Texture; 2]; LEVELS],
    through: [Texture; 2],
    whole: Texture,
    known: Known,
}

impl Painter {
    /// `None` when this graphics card can't do it. The window's OpenGL context must be current, as for all others here.
    pub fn new(loader: &dyn Fn(&CStr) -> *const c_void, size: (u32, u32)) -> Option<Self> {
        const VERSION: u32 = 0x1F02;
        let gl = Gl::read(loader)?;
        let arrays = Arrays::read(loader)?;
        // SAFETY: the context is current, and the string lives as long as it.
        let version = unsafe {
            let version = (gl.get_string)(VERSION);
            if version.is_null() {
                return None;
            }
            CStr::from_ptr(version).to_string_lossy().into_owned()
        };
        // Older ones can't read a chosen size of a texture.
        if !["#version 150", "#version 300 es"].iter().any(|new| first_lines(&version, false).starts_with(new)) {
            return None;
        }
        let nothing = Program { id: 0, inputs: [-1; 4], time: -1 };
        let mut painter = Self {
            gl,
            arrays,
            array: 0,
            programs: [nothing; STEPS.len()],
            framebuffer: 0,
            size: (0, 0),
            target: 0,
            frames: Default::default(),
            guesses: Default::default(),
            through: Default::default(),
            whole: Texture::default(),
            known: Known::default(),
        };
        // SAFETY: the context is current, and the pointers outlive their calls.
        unsafe {
            (painter.arrays.generate)(1, &mut painter.array);
            (painter.gl.gen_framebuffers)(1, &mut painter.framebuffer);
        }
        let ready = painter.link(&version) && painter.resize(size);
        if !ready {
            painter.end();
            return None;
        }
        Some(painter)
    }

    fn link(&mut self, version: &str) -> bool {
        const VERTEX_SHADER: u32 = 0x8B31;
        const FRAGMENT_SHADER: u32 = 0x8B30;
        const LINKED: u32 = 0x8B82;
        let mut parts = SHADERS.split("//!STEP ");
        let shared = parts.next().unwrap_or_default();
        let mut parts: Vec<(&str, &str)> = parts.filter_map(|part| part.split_once('\n')).collect();
        for (at, step) in STEPS.iter().enumerate() {
            let name = format!("{step:?}");
            let Some(found) = parts.iter().position(|(called, _)| *called == name) else { return false };
            let body = parts.swap_remove(found).1;
            // What embedded OpenGL reads less exactly by itself would be too coarse for shifts.
            let exact = if version.contains("OpenGL ES") { "precision highp sampler2D;\n" } else { "" };
            let fragment = [&first_lines(version, true), exact, shared, body].concat();
            // SAFETY: the context is current, and every pointer outlives its call.
            unsafe {
                let gl = &self.gl;
                let program = (gl.create_program)();
                self.programs[at].id = program;
                for (kind, source) in
                    [(VERTEX_SHADER, first_lines(version, false) + VERTEX), (FRAGMENT_SHADER, fragment)]
                {
                    let shader = (gl.create_shader)(kind);
                    (gl.shader_source)(shader, 1, &source.as_ptr().cast(), &(source.len() as c_int));
                    (gl.compile_shader)(shader);
                    (gl.attach_shader)(program, shader);
                    // The program keeps it until it is deleted itself.
                    (gl.delete_shader)(shader);
                }
                (gl.link_program)(program);
                let mut linked = 0;
                (gl.get_program)(program, LINKED, &mut linked);
                if linked == 0 {
                    let mut said = [0_u8; 600];
                    (gl.program_log)(program, said.len() as c_int, std::ptr::null_mut(), said.as_mut_ptr().cast());
                    let said = CStr::from_bytes_until_nul(&said).unwrap_or_default().to_string_lossy().into_owned();
                    eprintln!("Films can't be smoothed here, {step:?}: {said}");
                    return false;
                }
                let place = |name: &CStr| (gl.uniform_location)(program, name.as_ptr());
                self.programs[at].inputs = [c"BEFORE", c"AFTER", c"GUESS", c"WHOLE"].map(place);
                self.programs[at].time = place(c"TIME");
            }
        }
        true
    }

    pub fn size(&self) -> (u32, u32) {
        (self.size.0 as u32, self.size.1 as u32)
    }

    /// Makes the textures for a window of this size. What they held is gone.
    pub fn resize(&mut self, size: (u32, u32)) -> bool {
        self.free_textures();
        let (width, height) = (size.0.max(1) as c_int, size.1.max(1) as c_int);
        self.size = (width, height);
        let small = (SEARCHED.0 / width as f32).min(SEARCHED.1 / height as f32).min(0.5);
        let level = |level: usize| {
            let part = small / (1 << level) as f32;
            (((width as f32 * part) as c_int).max(8), ((height as f32 * part) as c_int).max(8))
        };
        let mut good = true;
        for at in 0..KEPT {
            let picture = self.texture((width, height), RGBA8, true);
            let mut framebuffer = 0;
            // SAFETY: the context is current, and the pointer outlives its call.
            unsafe { (self.gl.gen_framebuffers)(1, &mut framebuffer) };
            let grey = std::array::from_fn(|at| self.texture(level(at), RGBA8, false));
            let marks = self.texture((1, 1), RGBA8, false);
            self.frames[at] = Frame { picture, framebuffer, marks, grey };
            good &= self.aim(framebuffer, picture);
        }
        self.guesses = std::array::from_fn(|at| [(); 2].map(|()| self.texture(level(at), RGBA16F, false)));
        self.through = [(); 2].map(|()| self.texture(level(0), RGBA16F, false));
        self.whole = self.texture((1, 1), RGBA16F, false);
        // Some older graphics cards can't draw numbers this exact.
        good &= self.aim(self.framebuffer, self.whole);
        // SAFETY: the context is current.
        unsafe { (self.gl.bind_framebuffer)(FRAMEBUFFER, 0) };
        self.known = Known::default();
        good
    }

    fn texture(&self, (width, height): (c_int, c_int), format: c_int, smaller: bool) -> Texture {
        const RGBA: u32 = 0x1908;
        const BYTES: u32 = 0x1401;
        const FLOAT: u32 = 0x1406;
        const LINEAR: c_int = 0x2601;
        const LINEAR_SMALLER: c_int = 0x2703;
        const TO_THE_EDGE: c_int = 0x812F;
        let gl = &self.gl;
        let mut id = 0;
        // SAFETY: the context is current, and no memory of ours is read.
        unsafe {
            (gl.gen_textures)(1, &mut id);
            (gl.bind_texture)(TEXTURE, id);
            let kind = if format == RGBA8 { BYTES } else { FLOAT };
            (gl.texture_image)(TEXTURE, 0, format, width, height, 0, RGBA, kind, std::ptr::null());
            let shrunk = if smaller { LINEAR_SMALLER } else { LINEAR };
            // Smaller, larger, across and down.
            for (name, value) in [(0x2801, shrunk), (0x2800, LINEAR), (0x2802, TO_THE_EDGE), (0x2803, TO_THE_EDGE)] {
                (gl.texture_parameter)(TEXTURE, name, value);
            }
            (gl.bind_texture)(TEXTURE, 0);
        }
        Texture { id, width, height }
    }

    fn aim(&self, framebuffer: u32, texture: Texture) -> bool {
        const COMPLETE: u32 = 0x8CD5;
        // SAFETY: the context is current.
        unsafe {
            (self.gl.bind_framebuffer)(FRAMEBUFFER, framebuffer);
            (self.gl.framebuffer_texture)(FRAMEBUFFER, COLOR, TEXTURE, texture.id, 0);
            (self.gl.framebuffer_status)(FRAMEBUFFER) == COMPLETE
        }
    }

    /// Where mpv draws the frame that goes to place `at`.
    pub fn framebuffer(&self, at: usize) -> u32 {
        self.frames[at].framebuffer
    }

    /// Call once the frame at place `at` is drawn.
    pub fn arrived(&mut self, at: usize) {
        self.begin();
        // SAFETY: the context is current.
        unsafe {
            (self.gl.bind_texture)(TEXTURE, self.frames[at].picture.id);
            (self.gl.generate_smaller)(TEXTURE);
        }
        let none = Texture::default();
        let Frame { picture, marks, grey, .. } = self.frames[at];
        self.step(Step::Marks, marks, [picture, none, none, none], 0.0);
        // The second input is only asked for its size, which is that of the result.
        self.step(Step::Grey, grey[0], [picture, self.guesses[0][0], none, marks], 0.0);
        for level in 1..LEVELS {
            self.step(Step::Half, grey[level], [grey[level - 1], none, none, none], 0.0);
        }
        self.finish();
        if self.known.pair.is_some_and(|(before, after)| before == at || after == at) {
            self.known = Known::default();
        }
    }

    /// Shows one frame as it is.
    pub fn show(&self, at: usize) {
        self.begin();
        let none = Texture::default();
        self.draw_window(Step::Half, [self.frames[at].picture, none, none, none], 0.0);
        self.finish();
    }

    /// Shows the picture at `time` between two frames, from 0 to 1.
    pub fn show_between(&mut self, before: usize, after: usize, time: f32) {
        self.begin();
        let none = Texture::default();
        let small = (self.frames[before].grey, self.frames[after].grey);
        if self.known.pair != Some((before, after)) {
            self.search(small, self.frames[after].marks);
            self.known = Known { pair: Some((before, after)), time: None };
        }
        if self.known.time != Some(time) {
            self.step(Step::Through, self.through[0], [small.0[0], small.1[0], self.guesses[0][1], none], time);
            self.step(Step::Settle, self.through[1], [none, none, self.through[0], none], 0.0);
            self.known.time = Some(time);
        }
        let frames = (self.frames[before].picture, self.frames[after].picture);
        self.draw_window(Step::Between, [frames.0, frames.1, self.through[1], self.whole], time);
        self.finish();
    }

    fn search(&self, (before, after): ([Texture; LEVELS], [Texture; LEVELS]), marks: Texture) {
        let none = Texture::default();
        for level in (0..LEVELS).rev() {
            let [raw, settled] = self.guesses[level];
            let small = (before[level], after[level]);
            if level == LEVELS - 1 {
                self.step(Step::Coarse, settled, [small.0, small.1, none, none], 0.0);
                continue;
            }
            self.step(Step::Finer, raw, [small.0, small.1, self.guesses[level + 1][1], none], 0.0);
            self.step(Step::Settle, settled, [none, none, raw, none], 0.0);
        }
        let [raw, settled] = self.guesses[0];
        self.step(Step::Exact, raw, [before[0], after[0], settled, none], 0.0);
        self.step(Step::Settle, settled, [none, none, raw, none], 0.0);
        self.step(Step::Whole, self.whole, [none, marks, settled, none], 0.0);
    }

    fn step(&self, step: Step, into: Texture, inputs: [Texture; 4], time: f32) {
        self.aim(self.framebuffer, into);
        self.run(step, (into.width, into.height), inputs, time);
    }

    fn draw_window(&self, step: Step, inputs: [Texture; 4], time: f32) {
        // SAFETY: the context is current.
        unsafe { (self.gl.bind_framebuffer)(FRAMEBUFFER, self.target) };
        self.run(step, self.size, inputs, time);
    }

    fn run(&self, step: Step, (width, height): (c_int, c_int), inputs: [Texture; 4], time: f32) {
        const TEXTURE0: u32 = 0x84C0;
        const TRIANGLES: u32 = 4;
        let (gl, program) = (&self.gl, &self.programs[step as usize]);
        // SAFETY: the context is current.
        unsafe {
            (gl.viewport)(0, 0, width, height);
            (gl.use_program)(program.id);
            for (unit, (input, place)) in inputs.iter().zip(program.inputs).enumerate() {
                (gl.active_texture)(TEXTURE0 + unit as u32);
                (gl.bind_texture)(TEXTURE, input.id);
                if place >= 0 {
                    (gl.uniform_unit)(place, unit as c_int);
                }
            }
            if program.time >= 0 {
                (gl.uniform_number)(program.time, time);
            }
            (gl.draw)(TRIANGLES, 0, 3);
        }
    }

    fn begin(&self) {
        // Blending, culling, depth, stencil and scissor.
        const FEATURES: [u32; 5] = [0x0BE2, 0x0B44, 0x0B71, 0x0B90, 0x0C11];
        const TEXTURE0: u32 = 0x84C0;
        // SAFETY: the context is current.
        unsafe {
            for feature in FEATURES {
                (self.gl.disable)(feature);
            }
            (self.gl.color_mask)(1, 1, 1, 1);
            (self.arrays.bind)(self.array);
            (self.gl.active_texture)(TEXTURE0);
        }
    }

    fn finish(&self) {
        const TEXTURE0: u32 = 0x84C0;
        let gl = &self.gl;
        // SAFETY: the context is current.
        unsafe {
            for unit in (0..4).rev() {
                (gl.active_texture)(TEXTURE0 + unit);
                (gl.bind_texture)(TEXTURE, 0);
            }
            (gl.use_program)(0);
            (self.arrays.bind)(0);
            (gl.bind_framebuffer)(FRAMEBUFFER, 0);
            (gl.viewport)(0, 0, self.size.0, self.size.1);
        }
    }

    fn free_textures(&mut self) {
        let frames = std::mem::take(&mut self.frames);
        let guesses = std::mem::take(&mut self.guesses);
        let through = std::mem::take(&mut self.through);
        let whole = std::mem::take(&mut self.whole);
        let small = frames.iter().flat_map(|frame| frame.grey.iter().chain([&frame.picture, &frame.marks]));
        let all = small.chain(guesses.iter().flatten()).chain(&through).chain([&whole]);
        let ids: Vec<u32> = all.map(|texture| texture.id).collect();
        let framebuffers: Vec<u32> = frames.iter().map(|frame| frame.framebuffer).collect();
        // SAFETY: the context is current, and the lists outlive their calls. A zero in them is passed over.
        unsafe {
            (self.gl.delete_textures)(ids.len() as c_int, ids.as_ptr());
            (self.gl.delete_framebuffers)(framebuffers.len() as c_int, framebuffers.as_ptr());
        }
    }

    /// Frees everything.
    pub fn end(mut self) {
        self.free_textures();
        // SAFETY: made by this context, and freed once.
        unsafe {
            for program in &self.programs {
                (self.gl.delete_program)(program.id);
            }
            (self.gl.delete_framebuffers)(1, &self.framebuffer);
            (self.arrays.delete)(1, &self.array);
        }
    }
}

#[cfg(test)]
pub mod tests {
    use std::ffi::{CStr, c_char, c_int, c_void};
    use std::ptr::{null, null_mut};

    use libloading::Library;

    use super::*;

    gl! {
        read = c"glReadPixels"(c_int, c_int, c_int, c_int, u32, u32, *mut c_void);
        write = c"glTexSubImage2D"(u32, c_int, c_int, c_int, c_int, c_int, u32, u32, *const c_void);
    }

    type Get = unsafe extern "C" fn(*const c_char) -> *const c_void;

    /// Makes an OpenGL context without a window current, and gives what finds its functions.
    fn context() -> impl Fn(&CStr) -> *const c_void {
        const SURFACELESS: u32 = 0x31DD;
        const OPENGL: u32 = 0x30A2;
        // SAFETY: these are EGL's own signatures, and the pointers outlive their calls. The library stays open.
        unsafe {
            let egl: &'static Library = Box::leak(Box::new(Library::new("libEGL.so.1").unwrap()));
            let get: Get = *egl.get(b"eglGetProcAddress\0").unwrap();
            macro_rules! egl {
                ($name:literal, $kind:ty) => {
                    std::mem::transmute::<*const c_void, $kind>(get($name.as_ptr()))
                };
            }
            type Display = *mut c_void;
            let display = egl!(
                c"eglGetPlatformDisplay",
                unsafe extern "C" fn(u32, *const c_void, *const isize) -> Display
            )(SURFACELESS, null(), null());
            egl!(c"eglInitialize", unsafe extern "C" fn(Display, *mut c_int, *mut c_int) -> u32)(
                display,
                null_mut(),
                null_mut(),
            );
            egl!(c"eglBindAPI", unsafe extern "C" fn(u32) -> u32)(OPENGL);
            // Version 3.2, the core of it.
            let wishes: [c_int; 7] = [0x3098, 3, 0x30FB, 2, 0x30FD, 1, 0x3038];
            let make = egl!(
                c"eglCreateContext",
                unsafe extern "C" fn(Display, *const c_void, *const c_void, *const c_int) -> *mut c_void
            );
            let context = make(display, null(), null(), wishes.as_ptr());
            assert!(!context.is_null(), "no OpenGL here");
            let current =
                egl!(c"eglMakeCurrent", unsafe extern "C" fn(Display, *mut c_void, *mut c_void, *mut c_void) -> u32);
            assert_eq!(current(display, null_mut(), null_mut(), context), 1);
            move |name: &CStr| get(name.as_ptr())
        }
    }

    const WIDTH: usize = 960;
    const HEIGHT: usize = 540;
    type Image = Vec<u8>;

    fn pattern(x: f32, y: f32, seed: f32) -> f32 {
        let wave = |scale: f32, turn: f32| ((x * turn.cos() + y * turn.sin()) / scale + seed).sin();
        0.5 + 0.16 * (wave(23.0, 0.4) + wave(11.0, 1.9) + wave(5.0, 2.7))
    }

    /// A background that glides to the left, a disc that flies to the right, and words that stay.
    fn scene(time: f32, words: bool) -> Image {
        let mut image = Vec::with_capacity(WIDTH * HEIGHT * 4);
        for row in 0..HEIGHT {
            for column in 0..WIDTH {
                let (x, y) = (column as f32 + 0.5, row as f32 + 0.5);
                let (across, down) = (x - 380.0 - 46.0 * time, y - 250.0 - 9.0 * time);
                let disc = (91.0 - across.hypot(down)).clamp(0.0, 1.0);
                let back = pattern(x + 17.5 * time, y, 0.3) * 0.6;
                let front = pattern(across, down, 2.0) * 0.5 + 0.45;
                let light = back + (front - back) * disc;
                let word = words && (440..480).contains(&row) && (300..660).contains(&column) && column / 9 % 2 == 0;
                let colour = if word { [1.0, 1.0, 1.0, 1.0] } else { [light, light * 0.9, light * 0.7, 0.0] };
                image.extend(colour.map(|part: f32| (part.clamp(0.0, 1.0) * 255.0).round() as u8));
            }
        }
        image
    }

    /// How close two pictures are in a part of them, in decibels.
    fn closeness(one: &Image, other: &Image, rows: std::ops::Range<usize>, columns: std::ops::Range<usize>) -> f64 {
        let (mut sum, mut count) = (0.0, 0.0);
        for row in rows {
            for at in columns.clone().flat_map(|column| (0..3).map(move |part| (row * WIDTH + column) * 4 + part)) {
                sum += (f64::from(one[at]) - f64::from(other[at])).powi(2);
                count += 1.0;
            }
        }
        10.0 * (255.0_f64.powi(2) / (sum / count).max(1e-6)).log10()
    }

    struct Bench {
        painter: Painter,
        gl: super::tests::Gl,
        shown: Texture,
    }

    impl Bench {
        fn new() -> Self {
            let loader = context();
            let mut painter = Painter::new(&loader, (WIDTH as u32, HEIGHT as u32)).expect("the shaders work");
            let shown = painter.texture(painter.size, RGBA8, false);
            let mut target = 0;
            // SAFETY: the context is current.
            unsafe { (painter.gl.gen_framebuffers)(1, &mut target) };
            assert!(painter.aim(target, shown));
            painter.target = target;
            Self { painter, gl: super::tests::Gl::read(&loader).unwrap(), shown }
        }

        fn put(&mut self, at: usize, image: &Image) {
            // SAFETY: the picture has as many bytes as its texture.
            unsafe {
                (self.painter.gl.bind_texture)(TEXTURE, self.painter.frames[at].picture.id);
                let (width, height) = self.painter.size;
                (self.gl.write)(TEXTURE, 0, 0, 0, width, height, 0x1908, 0x1401, image.as_ptr().cast());
            }
            self.painter.arrived(at);
        }

        fn seen(&self) -> Image {
            let mut image = vec![0; WIDTH * HEIGHT * 4];
            assert!(self.painter.aim(self.painter.target, self.shown));
            // SAFETY: as above.
            unsafe {
                (self.gl.read)(0, 0, WIDTH as c_int, HEIGHT as c_int, 0x1908, 0x1401, image.as_mut_ptr().cast());
            }
            image
        }
    }

    #[test]
    #[ignore = "needs OpenGL"]
    fn pictures_in_between_are_like_the_real_ones() {
        let mut bench = Bench::new();
        let (first, second) = (scene(0.0, true), scene(1.0, true));
        bench.put(0, &first);
        bench.put(1, &second);
        for time in [0.2, 0.5, 0.8] {
            let real = scene(time, true);
            bench.painter.show_between(0, 1, time);
            let seen = bench.seen();
            let nearer = if time < 0.5 { &first } else { &second };
            let mix =
                first.iter().zip(&second).map(|(a, b)| (f32::from(*a) * (1.0 - time) + f32::from(*b) * time) as u8);
            let mix: Image = mix.collect();
            let all = |image| closeness(image, &real, 0..HEIGHT, 0..WIDTH);
            let words = closeness(&seen, &real, 442..478, 300..655);
            eprintln!(
                "at {time}: {:.1} dB, repeated {:.1}, mixed {:.1}, words {words:.1}",
                all(&seen),
                all(nearer),
                all(&mix)
            );
            if let Ok(folder) = std::env::var("NUVIO_MAX_PICTURES") {
                for (name, image) in [("seen", &seen), ("real", &real), ("mixed", &mix)] {
                    let file = format!("{folder}/{name}-{time}.png");
                    let rgb = image.chunks(4).flat_map(|pixel| pixel[..3].to_vec()).collect();
                    image::RgbImage::from_raw(WIDTH as u32, HEIGHT as u32, rgb).unwrap().save(file).unwrap();
                }
            }
            assert!(all(&seen) > all(&mix) + 3.0 && all(&seen) > all(nearer) + 3.0);
        }
    }

    #[test]
    #[ignore = "needs OpenGL"]
    fn a_cut_shows_the_nearer_frame() {
        let mut bench = Bench::new();
        let mut other = scene(0.0, false);
        for pixel in other.chunks_mut(4) {
            pixel.swap(0, 2);
            pixel[1] = 255 - pixel[1];
        }
        let first = scene(0.0, false);
        bench.put(0, &first);
        bench.put(1, &other);
        for (time, near) in [(0.3, &first), (0.7, &other)] {
            bench.painter.show_between(0, 1, time);
            assert!(closeness(&bench.seen(), near, 0..HEIGHT, 0..WIDTH) > 40.0);
        }
    }

    #[test]
    #[ignore = "needs OpenGL"]
    fn unmarked_subtitles_leave_the_film_moving() {
        let mut bench = Bench::new();
        let unmarked = |time| {
            let mut image = scene(time, false);
            image.iter_mut().skip(3).step_by(4).for_each(|alpha| *alpha = 255);
            image
        };
        bench.put(0, &unmarked(0.0));
        bench.put(1, &unmarked(1.0));
        bench.painter.show_between(0, 1, 0.5);
        assert!(closeness(&bench.seen(), &unmarked(0.5), 0..HEIGHT, 0..WIDTH) > 24.0);
    }
}
