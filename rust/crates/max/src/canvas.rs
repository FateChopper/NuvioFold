//! A picture on the graphics card that mpv draws into, for videos that are only a part of a screen.

use std::ffi::{CStr, c_int, c_void};
use std::num::NonZeroU32;

use slint::{BorrowedOpenGLTextureBuilder, ComponentHandle, Image};

use crate::MainWindow;
use crate::boot::gl;
use crate::player::Player;

gl! {
    gen_framebuffers = c"glGenFramebuffers"(c_int, *mut u32);
    delete_framebuffers = c"glDeleteFramebuffers"(c_int, *const u32);
    bind_framebuffer = c"glBindFramebuffer"(u32, u32);
    framebuffer_texture = c"glFramebufferTexture2D"(u32, u32, u32, u32, c_int);
    check_framebuffer = c"glCheckFramebufferStatus"(u32) -> u32;
    gen_textures = c"glGenTextures"(c_int, *mut u32);
    delete_textures = c"glDeleteTextures"(c_int, *const u32);
    bind_texture = c"glBindTexture"(u32, u32);
    texture_parameter = c"glTexParameteri"(u32, u32, c_int);
    texture_image = c"glTexImage2D"(u32, c_int, c_int, c_int, c_int, c_int, u32, u32, *const c_void);
    read_pixels = c"glReadPixels"(c_int, c_int, c_int, c_int, u32, u32, *mut c_void);
    viewport = c"glViewport"(c_int, c_int, c_int, c_int);
}

const TEXTURE: u32 = 0x0DE1;
const FRAMEBUFFER: u32 = 0x8D40;

pub struct Canvas {
    gl: Gl,
    framebuffer: u32,
    texture: NonZeroU32,
    size: (i32, i32),
}

impl Canvas {
    /// The window's OpenGL context must be current, here and in everything below.
    pub fn new(loader: &dyn Fn(&CStr) -> *const c_void, size: (i32, i32)) -> Result<Self, String> {
        let gl = Gl::read(loader).ok_or("OpenGL is too old")?;
        let (mut framebuffer, mut texture) = (0, 0);
        // SAFETY: the context is current, and every pointer outlives its call.
        let ready = unsafe {
            (gl.gen_textures)(1, &mut texture);
            (gl.bind_texture)(TEXTURE, texture);
            for (name, value) in [(0x2801, 0x2601), (0x2800, 0x2601), (0x2802, 0x812F), (0x2803, 0x812F)] {
                (gl.texture_parameter)(TEXTURE, name, value);
            }
            (gl.texture_image)(TEXTURE, 0, 0x8058, size.0, size.1, 0, 0x1908, 0x1401, std::ptr::null());
            (gl.bind_texture)(TEXTURE, 0);
            (gl.gen_framebuffers)(1, &mut framebuffer);
            (gl.bind_framebuffer)(FRAMEBUFFER, framebuffer);
            (gl.framebuffer_texture)(FRAMEBUFFER, 0x8CE0, TEXTURE, texture, 0);
            let ready = (gl.check_framebuffer)(FRAMEBUFFER) == 0x8CD5;
            (gl.bind_framebuffer)(FRAMEBUFFER, 0);
            ready
        };
        let texture = NonZeroU32::new(texture).ok_or("there is no picture")?;
        let canvas = Self { gl, framebuffer, texture, size };
        if ready {
            Ok(canvas)
        } else {
            canvas.delete();
            Err("the graphics card can't draw into its picture".into())
        }
    }

    /// Draws the player's newest picture. False when there was none.
    pub fn paint(&self, player: &Player, window: &MainWindow) -> bool {
        let new = player.draw_into(self.framebuffer as c_int, self.size.0, self.size.1);
        self.back_to(window);
        new
    }

    fn back_to(&self, window: &MainWindow) {
        let full = window.window().size();
        // SAFETY: the context is current.
        unsafe {
            (self.gl.bind_framebuffer)(FRAMEBUFFER, 0);
            (self.gl.viewport)(0, 0, full.width as i32, full.height as i32);
        }
    }

    /// For the screens. It changes by itself, and may not be shown any more once this is deleted.
    pub fn picture(&self) -> Image {
        let size = (self.size.0 as u32, self.size.1 as u32).into();
        // SAFETY: it lives as long as the context, or until `delete`.
        unsafe { BorrowedOpenGLTextureBuilder::new_gl_2d_rgba_texture(self.texture, size) }.build()
    }

    /// One column of its pixels, of four bytes each.
    pub fn column(&self, x: i32, window: &MainWindow) -> Vec<u8> {
        let mut column = vec![0u8; self.size.1 as usize * 4];
        // SAFETY: the context is current, and the buffer holds one column of four bytes a pixel.
        unsafe {
            (self.gl.bind_framebuffer)(FRAMEBUFFER, self.framebuffer);
            (self.gl.read_pixels)(x, 0, 1, self.size.1, 0x1908, 0x1401, column.as_mut_ptr().cast());
        }
        self.back_to(window);
        column
    }

    pub fn delete(self) {
        // SAFETY: the context is current, and nothing uses these any more.
        unsafe {
            (self.gl.delete_framebuffers)(1, &self.framebuffer);
            (self.gl.delete_textures)(1, &self.texture.get());
        }
    }
}
