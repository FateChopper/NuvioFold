//! Turns the finished frame into the screen's own colours, on wide screens whose system doesn't.
//!
//! Nothing is drawn or copied on any other screen.

use std::ffi::{CStr, c_int, c_void};

use crate::boot::{Glass, gl};
use crate::screen::{Range, matrix};

gl! {
    gen_textures = c"glGenTextures"(c_int, *mut u32);
    delete_textures = c"glDeleteTextures"(c_int, *const u32);
    active_texture = c"glActiveTexture"(u32);
    bind_texture = c"glBindTexture"(u32, u32);
    texture_parameter = c"glTexParameteri"(u32, u32, c_int);
    texture_image = c"glTexImage2D"(u32, c_int, c_int, c_int, c_int, c_int, u32, u32, *const c_void);
    copy_texture = c"glCopyTexSubImage2D"(u32, c_int, c_int, c_int, c_int, c_int, c_int, c_int);
    bind_framebuffer = c"glBindFramebuffer"(u32, u32);
}

const TEXTURE: u32 = 0x0DE1;

struct Pass {
    gl: Gl,
    glass: Glass,
    frame: u32,
    size: (u32, u32),
}

#[derive(Default)]
pub struct Tint {
    pass: Option<Pass>,
    /// The graphics card can't do it, so it isn't tried for every frame.
    failed: bool,
}

impl Tint {
    /// Call after everything else was drawn. The window's OpenGL context must be current.
    pub fn draw(&mut self, loader: &dyn Fn(&CStr) -> *const c_void, size: (u32, u32), range: Range) {
        if range == Range::Standard || self.failed || size.0 == 0 || size.1 == 0 {
            return;
        }
        if self.pass.is_none() {
            self.pass = Pass::new(loader);
            self.failed = self.pass.is_none();
        }
        if let Some(pass) = &mut self.pass {
            pass.draw(size, range);
        }
    }

    /// Frees what it used, while the window's context is current.
    pub fn end(&mut self) {
        if let Some(pass) = self.pass.take() {
            // SAFETY: made by this context, and freed once.
            unsafe { (pass.gl.delete_textures)(1, &pass.frame) };
            pass.glass.delete();
        }
        self.failed = false;
    }
}

impl Pass {
    fn new(loader: &dyn Fn(&CStr) -> *const c_void) -> Option<Self> {
        const NEAREST: c_int = 0x2600;
        const TO_THE_EDGE: c_int = 0x812F;
        let gl = Gl::read(loader)?;
        let glass = Glass::new(loader, include_str!("tint.glsl"))?;
        let mut frame = 0;
        // SAFETY: the context is current, and the pointer outlives its call.
        unsafe {
            (gl.gen_textures)(1, &mut frame);
            (gl.bind_texture)(TEXTURE, frame);
            // Smaller, larger, across and down.
            for (name, value) in [(0x2801, NEAREST), (0x2800, NEAREST), (0x2802, TO_THE_EDGE), (0x2803, TO_THE_EDGE)] {
                (gl.texture_parameter)(TEXTURE, name, value);
            }
            (gl.bind_texture)(TEXTURE, 0);
        }
        Some(Self { gl, glass, frame, size: (0, 0) })
    }

    fn draw(&mut self, size: (u32, u32), range: Range) {
        const RGBA: u32 = 0x1908;
        const BYTES: u32 = 0x1401;
        const FIRST_TEXTURE: u32 = 0x84C0;
        const FRAMEBUFFER: u32 = 0x8D40;
        let (width, height) = (size.0 as c_int, size.1 as c_int);
        let gl = &self.gl;
        // SAFETY: the context is current, and no memory of ours is read.
        unsafe {
            (gl.bind_framebuffer)(FRAMEBUFFER, 0);
            (gl.active_texture)(FIRST_TEXTURE);
            (gl.bind_texture)(TEXTURE, self.frame);
            if self.size != size {
                (gl.texture_image)(TEXTURE, 0, RGBA as c_int, width, height, 0, RGBA, BYTES, std::ptr::null());
                self.size = size;
            }
            (gl.copy_texture)(TEXTURE, 0, 0, 0, 0, 0, width, height);
        }
        let window = (size.0 as f32, size.1 as f32);
        // `Glass` draws squares, and what is outside the window costs nothing.
        let square = (0.0, window.1 - window.0.max(window.1), window.0.max(window.1));
        self.glass.draw(window, square, &[(c"uSize", &[window.0, window.1]), (c"uRows", &matrix(range))]);
        // SAFETY: as above.
        unsafe { (gl.bind_texture)(TEXTURE, 0) };
    }
}
