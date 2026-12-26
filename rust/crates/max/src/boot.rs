//! The logo's start-up animation, drawn by the graphics card at the screen's own size and refresh rate.
//!
//! Slint can't run a shader itself, so this draws over the finished frame. Without a shader the still
//! logo stays up for the same time.

use std::ffi::{CStr, c_char, c_int, c_void};
use std::time::Instant;

use slint::ComponentHandle;

use crate::{MainWindow, Ui};

/// When the glass has formed and caught the light, in the animation's own seconds.
const END: f32 = 1.5;
/// It plays a little faster than it was drawn, as nobody opens the app for its logo.
const SPEED: f32 = 1.3;
/// The most one frame moves the animation on, so a busy start slows it down instead of skipping ahead.
const LONGEST_STEP: f32 = 1.0 / 12.0;
/// Whatever happens, the app goes on after this.
pub const LONGEST: f32 = 2.6;
/// The logo's picture is 1014 px tall where the shape's unit is 525 px, and the shape sits a little to the right.
const UNITS: f32 = 525.0 / 1014.0;
const SHIFT: f32 = 0.054;

const VERTEX: &str = "IN vec2 corner;\nvoid main() { gl_Position = vec4(corner, 0.0, 1.0); }\n";
const FRAGMENT: &str = include_str!("boot.glsl");
/// From the back of the glass to its tip.
const COLORS: [u32; 6] = [0xA8EDFF, 0x45A3FF, 0x2945FF, 0x802BFF, 0xFF4580, 0xFF9E54];

macro_rules! gl_functions {
    ($($name:ident = $symbol:literal ($($kind:ty),*) $(-> $result:ty)?;)*) => {
        struct Gl { $($name: unsafe extern "system" fn($($kind),*) $(-> $result)?,)* }
        impl Gl {
            fn read(loader: &dyn Fn(&CStr) -> *const c_void) -> Option<Self> {
                Some(Self { $($name: {
                    let address = loader($symbol);
                    if address.is_null() { return None }
                    // SAFETY: this is the signature OpenGL gives the function.
                    unsafe { std::mem::transmute::<*const c_void, unsafe extern "system" fn($($kind),*) $(-> $result)?>(address) }
                },)* })
            }
        }
    };
}

pub(crate) use gl_functions as gl;

gl! {
    get_string = c"glGetString"(u32) -> *const c_char;
    create_shader = c"glCreateShader"(u32) -> u32;
    shader_source = c"glShaderSource"(u32, c_int, *const *const c_char, *const c_int);
    compile_shader = c"glCompileShader"(u32);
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
    uniform3 = c"glUniform3fv"(c_int, c_int, *const f32);
    gen_buffers = c"glGenBuffers"(c_int, *mut u32);
    delete_buffers = c"glDeleteBuffers"(c_int, *const u32);
    bind_buffer = c"glBindBuffer"(u32, u32);
    buffer_data = c"glBufferData"(u32, isize, *const c_void, u32);
    vertex_pointer = c"glVertexAttribPointer"(u32, c_int, u32, u8, c_int, *const c_void);
    enable_vertices = c"glEnableVertexAttribArray"(u32);
    disable_vertices = c"glDisableVertexAttribArray"(u32);
    bind_framebuffer = c"glBindFramebuffer"(u32, u32);
    viewport = c"glViewport"(c_int, c_int, c_int, c_int);
    enable = c"glEnable"(u32);
    disable = c"glDisable"(u32);
    blend = c"glBlendFuncSeparate"(u32, u32, u32, u32);
    color_mask = c"glColorMask"(u8, u8, u8, u8);
    draw = c"glDrawArrays"(u32, c_int, c_int);
}

/// Vertex arrays, which new versions of desktop OpenGL can't draw without and OpenGL ES 2 doesn't have.
pub struct Arrays {
    pub generate: unsafe extern "system" fn(c_int, *mut u32),
    pub bind: unsafe extern "system" fn(u32),
    pub delete: unsafe extern "system" fn(c_int, *const u32),
}

impl Arrays {
    pub fn read(loader: &dyn Fn(&CStr) -> *const c_void) -> Option<Self> {
        let find = |name: &CStr| Some(loader(name)).filter(|address| !address.is_null());
        // SAFETY: these are the signatures OpenGL gives these functions.
        unsafe {
            Some(Self {
                generate: std::mem::transmute::<*const c_void, unsafe extern "system" fn(c_int, *mut u32)>(find(
                    c"glGenVertexArrays",
                )?),
                bind: std::mem::transmute::<*const c_void, unsafe extern "system" fn(u32)>(find(c"glBindVertexArray")?),
                delete: std::mem::transmute::<*const c_void, unsafe extern "system" fn(c_int, *const u32)>(find(
                    c"glDeleteVertexArrays",
                )?),
            })
        }
    }
}

/// The first lines of a shader for what `glGetString(GL_VERSION)` says, for its vertex or fragment part.
pub fn first_lines(version: &str, fragment: bool) -> String {
    let embedded = version.contains("OpenGL ES");
    let number =
        version.split(|c: char| !c.is_ascii_digit() && c != '.').find(|part| part.contains('.')).unwrap_or("2.0");
    let mut parts = number.split('.').map(|part| part.parse::<u32>().unwrap_or(0));
    let number = (parts.next().unwrap_or(2), parts.next().unwrap_or(0));
    let (name, modern) = match (embedded, number) {
        (true, (3.., _)) => ("300 es", true),
        (true, _) => ("100", false),
        (false, (4.., _) | (3, 2..)) => ("150", true),
        (false, _) => ("120", false),
    };
    let mut lines = format!("#version {name}\n");
    if embedded && fragment {
        lines += "precision highp float;\n";
    }
    lines += match (fragment, modern) {
        (false, true) => "#define IN in\n",
        (false, false) => "#define IN attribute\n",
        (true, true) => "out vec4 color;\n",
        (true, false) => "#define color gl_FragColor\n",
    };
    lines
}

/// A shader, ready to draw in the window's OpenGL context.
pub struct Glass {
    gl: Gl,
    arrays: Option<Arrays>,
    program: u32,
    buffer: u32,
    array: u32,
}

const ARRAY_BUFFER: u32 = 0x8892;
/// What macOS calls drawing with the processor.
pub const APPLE_SOFTWARE: &str = "Apple Software Renderer";

impl Glass {
    pub fn new(loader: &dyn Fn(&CStr) -> *const c_void, picture: &str) -> Option<Self> {
        const VERSION: u32 = 0x1F02;
        const RENDERER: u32 = 0x1F01;
        const LINKED: u32 = 0x8B82;
        const STATIC: u32 = 0x88E4;
        let gl = Gl::read(loader)?;
        let arrays = Arrays::read(loader);
        // SAFETY: the context is current, and every pointer outlives its call.
        unsafe {
            let version = (gl.get_string)(VERSION);
            if version.is_null() {
                return None;
            }
            let version = CStr::from_ptr(version).to_string_lossy();
            // A Mac without a graphics card needs more than a second for one of these.
            let name = (gl.get_string)(RENDERER);
            if !name.is_null() && CStr::from_ptr(name).to_string_lossy().contains(APPLE_SOFTWARE) {
                return None;
            }
            let program = (gl.create_program)();
            for (kind, fragment, body) in [(0x8B31, false, VERTEX), (0x8B30, true, picture)] {
                let source = first_lines(&version, fragment) + body;
                let shader = (gl.create_shader)(kind);
                (gl.shader_source)(shader, 1, &source.as_ptr().cast(), &(source.len() as c_int));
                (gl.compile_shader)(shader);
                (gl.attach_shader)(program, shader);
                // The program keeps it until it is deleted itself.
                (gl.delete_shader)(shader);
            }
            (gl.bind_attribute)(program, 0, c"corner".as_ptr());
            (gl.link_program)(program);
            let mut linked = 0;
            (gl.get_program)(program, LINKED, &mut linked);
            if linked == 0 {
                (gl.delete_program)(program);
                return None;
            }
            let (mut buffer, mut array) = (0, 0);
            let corners: [f32; 8] = [-1.0, -1.0, 1.0, -1.0, -1.0, 1.0, 1.0, 1.0];
            (gl.gen_buffers)(1, &mut buffer);
            (gl.bind_buffer)(ARRAY_BUFFER, buffer);
            (gl.buffer_data)(ARRAY_BUFFER, size_of_val(&corners) as isize, corners.as_ptr().cast(), STATIC);
            (gl.bind_buffer)(ARRAY_BUFFER, 0);
            if let Some(arrays) = &arrays {
                (arrays.generate)(1, &mut array);
            }
            Some(Self { gl, arrays, program, buffer, array })
        }
    }

    /// Draws in a square at `x`, `y` with sides of `side` pixels.
    pub fn draw(&self, window: (f32, f32), (x, y, side): (f32, f32, f32), values: &[(&CStr, &[f32])]) {
        const BLEND: u32 = 0x0BE2;
        const FRAMEBUFFER: u32 = 0x8D40;
        const FLOAT: u32 = 0x1406;
        const TRIANGLE_STRIP: u32 = 5;
        const ONE: u32 = 1;
        const ONE_MINUS_ALPHA: u32 = 0x0303;
        let gl = &self.gl;
        // SAFETY: the context is current, and every pointer outlives its call.
        unsafe {
            let uniform = |name: &CStr| (gl.uniform_location)(self.program, name.as_ptr());
            (gl.bind_framebuffer)(FRAMEBUFFER, 0);
            // Culling, depth, stencil and scissor.
            for feature in [0x0B44, 0x0B71, 0x0B90, 0x0C11] {
                (gl.disable)(feature);
            }
            (gl.color_mask)(1, 1, 1, 1);
            (gl.enable)(BLEND);
            (gl.blend)(ONE, ONE_MINUS_ALPHA, ONE, ONE_MINUS_ALPHA);
            // Only the square, as the rest of the window has nothing to compute.
            (gl.viewport)(x as c_int, (window.1 - y - side) as c_int, side.ceil() as c_int, side.ceil() as c_int);
            (gl.use_program)(self.program);
            (gl.uniform1)(uniform(c"uHeight"), window.1);
            for (name, value) in values {
                match value {
                    [one] => (gl.uniform1)(uniform(name), *one),
                    [one, two] => (gl.uniform2)(uniform(name), *one, *two),
                    colors => (gl.uniform3)(uniform(name), (colors.len() / 3) as c_int, colors.as_ptr()),
                }
            }
            if let Some(arrays) = &self.arrays {
                (arrays.bind)(self.array);
            }
            (gl.bind_buffer)(ARRAY_BUFFER, self.buffer);
            (gl.enable_vertices)(0);
            (gl.vertex_pointer)(0, 2, FLOAT, 0, 0, std::ptr::null());
            (gl.draw)(TRIANGLE_STRIP, 0, 4);
            (gl.disable_vertices)(0);
            (gl.bind_buffer)(ARRAY_BUFFER, 0);
            if let Some(arrays) = &self.arrays {
                (arrays.bind)(0);
            }
            (gl.use_program)(0);
            (gl.disable)(BLEND);
            (gl.viewport)(0, 0, window.0 as c_int, window.1 as c_int);
        }
    }

    pub fn delete(self) {
        // SAFETY: the context is current, and nothing uses these any more.
        unsafe {
            (self.gl.delete_program)(self.program);
            (self.gl.delete_buffers)(1, &self.buffer);
            if let Some(arrays) = &self.arrays {
                (arrays.delete)(1, &self.array);
            }
        }
    }
}

/// The red, green and blue of "0xRRGGBB", from 0 to 1.
fn channels(color: u32) -> [f32; 3] {
    [16, 8, 0].map(|shift| (color >> shift & 0xFF) as f32 / 255.0)
}

#[derive(Default)]
pub struct Boot {
    glass: Option<Glass>,
    /// When the first and the latest frame were drawn.
    frames: Option<(Instant, Instant)>,
    time: f32,
}

impl Boot {
    /// Draws the next frame over the start screen. True once the animation is over.
    pub fn draw(&mut self, window: &MainWindow, loader: &dyn Fn(&CStr) -> *const c_void) -> bool {
        let ui = window.global::<Ui>();
        let now = Instant::now();
        if let Some((_, last)) = self.frames {
            self.time += now.duration_since(last).as_secs_f32().min(LONGEST_STEP) * SPEED;
        } else {
            self.glass = Glass::new(loader, FRAGMENT);
            ui.set_mark_still(self.glass.is_none());
        }
        let first = self.frames.map_or(now, |(first, _)| first);
        self.frames = Some((first, now));
        let over = self.time >= END || now.duration_since(first).as_secs_f32() > LONGEST;
        if over {
            self.time = END;
        }
        if let Some(glass) = &self.glass {
            let (size, scale) = (window.window().size(), window.window().scale_factor());
            let side = ui.get_mark_size() * scale;
            let place = ((size.width as f32 - side) / 2.0, ui.get_mark_top() * scale, side);
            let unit = side * UNITS;
            let colors: Vec<f32> = COLORS.iter().flat_map(|color| channels(*color)).collect();
            glass.draw(
                (size.width as f32, size.height as f32),
                place,
                &[
                    (c"uUnit", &[unit]),
                    (c"uTime", &[self.time]),
                    (c"uCenter", &[place.0 + side / 2.0 + SHIFT * unit, place.1 + side / 2.0]),
                    (c"uColor", &colors),
                ],
            );
        }
        // The name follows, and asks for the next frame.
        ui.set_mark_time(self.time);
        window.window().request_redraw();
        over
    }

    /// Frees what the animation used, while the window's context is current.
    pub fn end(&mut self) {
        if let Some(glass) = self.glass.take() {
            glass.delete();
        }
    }
}

#[cfg(test)]
mod tests {
    use super::first_lines;

    #[test]
    fn picks_the_shader_language() {
        for (version, name) in [
            ("OpenGL ES 3.2 Mesa 24.0", "300 es"),
            ("OpenGL ES 2.0 (ANGLE 2.1)", "100"),
            ("4.6 (Compatibility Profile) Mesa 24.0", "150"),
            ("3.1 Mesa 24.0", "120"),
            ("2.1 Metal - 88", "120"),
        ] {
            assert!(first_lines(version, true).starts_with(&format!("#version {name}\n")), "{version}");
        }
    }
}
