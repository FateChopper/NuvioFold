//! The glass under the player's controls on computers. Slint can't blur a picture that moves, so the graphics card
//! draws the panes over the film before the controls are drawn: it keeps a small copy of each frame for them.

use std::ffi::{CStr, c_int, c_void};

use slint::{ComponentHandle, Model};

use crate::boot::{Glass, gl};
use crate::{Film, MainWindow, Screen, Ui};

gl! {
    gen_framebuffers = c"glGenFramebuffers"(c_int, *mut u32);
    delete_framebuffers = c"glDeleteFramebuffers"(c_int, *const u32);
    bind_framebuffer = c"glBindFramebuffer"(u32, u32);
    framebuffer_texture = c"glFramebufferTexture2D"(u32, u32, u32, u32, c_int);
    check_framebuffer = c"glCheckFramebufferStatus"(u32) -> u32;
    blit = c"glBlitFramebuffer"(c_int, c_int, c_int, c_int, c_int, c_int, c_int, c_int, u32, u32);
    gen_textures = c"glGenTextures"(c_int, *mut u32);
    delete_textures = c"glDeleteTextures"(c_int, *const u32);
    active_texture = c"glActiveTexture"(u32);
    bind_texture = c"glBindTexture"(u32, u32);
    texture_parameter = c"glTexParameteri"(u32, u32, c_int);
    texture_image = c"glTexImage2D"(u32, c_int, c_int, c_int, c_int, c_int, u32, u32, *const c_void);
    enable = c"glEnable"(u32);
    disable = c"glDisable"(u32);
    scissor = c"glScissor"(c_int, c_int, c_int, c_int);
    get_error = c"glGetError"() -> u32;
}

const TEXTURE: u32 = 0x0DE1;
const FIRST_TEXTURE: u32 = 0x84C0;
const FRAMEBUFFER: u32 = 0x8D40;
const READ: u32 = 0x8CA8;
const WRITE: u32 = 0x8CA9;
const SCISSOR: u32 = 0x0C11;
const LINEAR: c_int = 0x2601;
/// Each copy has half the sides of the one before, so that no pixel is left out and nothing flickers.
const COPIES: usize = 4;
/// How many pixels of the window one pixel of the smallest copy stands for, along a side.
const STEP: i32 = 1 << COPIES;
/// Room around a pane for its shadow, in design units.
const SHADOW: f32 = 36.0;
/// How far around a pane the film shines into it: the blur, and what the round edge bends.
const REACH: f32 = 60.0;

/// The sizes of the copies of a window.
fn sizes(window: (i32, i32)) -> [(i32, i32); COPIES] {
    std::array::from_fn(|step| ((window.0 >> (step + 1)).max(1), (window.1 >> (step + 1)).max(1)))
}

/// The rows of the window that the panes need, from the bottom up as OpenGL counts, without overlaps. They begin
/// and end on whole pixels of the smallest copy.
fn rows(panes: impl Iterator<Item = (f32, f32)>, height: i32) -> Vec<(i32, i32)> {
    let mut rows: Vec<(i32, i32)> = panes
        .map(|(top, bottom)| {
            let low = ((height as f32 - bottom) as i32).clamp(0, height) / STEP * STEP;
            let high = ((height as f32 - top).ceil() as i32).clamp(0, height);
            (low, (high + STEP - 1) / STEP * STEP)
        })
        .collect();
    rows.sort_unstable();
    rows.dedup_by(|next, kept| {
        let touch = next.0 <= kept.1;
        if touch {
            kept.1 = kept.1.max(next.1);
        }
        touch
    });
    rows
}

struct Panes {
    gl: Gl,
    glass: Glass,
    textures: [u32; COPIES],
    framebuffers: [u32; COPIES],
    size: (i32, i32),
}

#[derive(Default)]
pub struct FilmGlass {
    panes: Option<Panes>,
    /// The graphics card can't do it, so the controls lie on plain dark shapes.
    failed: bool,
}

impl FilmGlass {
    /// Call when the film's picture is drawn and nothing else is. The window's OpenGL context must be current.
    pub fn draw(&mut self, window: &MainWindow, loader: &dyn Fn(&CStr) -> *const c_void) {
        let (ui, film) = (window.global::<Ui>(), window.global::<Film>());
        if self.failed || ui.get_tv() || ui.get_screen() != Screen::Player || ui.get_opening() {
            return;
        }
        let shown: Vec<_> = film
            .get_panes()
            .iter()
            .filter(|pane| pane.shown > 0.004 && pane.width > 1.0 && pane.height > 1.0)
            .collect();
        if shown.is_empty() {
            return;
        }
        let size = window.window().size();
        let size = (size.width as i32, size.height as i32);
        if self.panes.is_none() {
            self.panes = Panes::new(loader);
        }
        let scale = window.window().scale_factor();
        let unit = ui.get_u() * scale;
        let reach = REACH * unit;
        let spans = shown.iter().map(|pane| (pane.y * scale - reach, (pane.y + pane.height) * scale + reach));
        let rows = rows(spans, size.1);
        let copied = self.panes.as_mut().is_some_and(|panes| panes.copy(size, &rows));
        if !copied {
            self.failed = true;
            film.set_frosted(false);
            return;
        }
        let Some(panes) = &self.panes else { return };
        film.set_frosted(true);
        let whole = (size.0 as f32, size.1 as f32);
        let smallest = sizes(size)[COPIES - 1];
        let copied = [(smallest.0 * STEP) as f32, (smallest.1 * STEP) as f32];
        // SAFETY: the context is current.
        unsafe {
            (panes.gl.active_texture)(FIRST_TEXTURE);
            (panes.gl.bind_texture)(TEXTURE, panes.textures[COPIES - 1]);
            (panes.gl.enable)(SCISSOR);
        }
        for pane in shown {
            let (width, height) = (pane.width * scale, pane.height * scale);
            let middle = [pane.x * scale + width / 2.0, pane.y * scale + height / 2.0];
            let room = SHADOW * unit;
            // `Glass` draws squares, and most of a long pane's square is nowhere near it.
            let side = width.max(height) + 2.0 * room;
            let (left, low) = (pane.x * scale - room, whole.1 - (pane.y * scale + height + room));
            // SAFETY: as above.
            unsafe {
                (panes.gl.scissor)(
                    left.floor() as c_int,
                    low.floor() as c_int,
                    (width + 2.0 * room).ceil() as c_int + 1,
                    (height + 2.0 * room).ceil() as c_int + 1,
                );
            }
            panes.glass.draw(
                whole,
                (middle[0] - side / 2.0, middle[1] - side / 2.0, side),
                &[
                    (c"uCopied", &copied),
                    (c"uMiddle", &middle),
                    (c"uHalf", &[width / 2.0, height / 2.0]),
                    (c"uRadius", &[(pane.radius * scale).min(width.min(height) / 2.0)]),
                    (c"uUnit", &[unit]),
                    (c"uShown", &[pane.shown.min(1.0)]),
                ],
            );
        }
        // SAFETY: as above.
        unsafe {
            (panes.gl.disable)(SCISSOR);
            (panes.gl.bind_texture)(TEXTURE, 0);
        }
    }

    /// Frees what it used, while the window's context is current.
    pub fn end(&mut self) {
        if let Some(panes) = self.panes.take() {
            // SAFETY: made by this context, and freed once.
            unsafe {
                (panes.gl.delete_framebuffers)(COPIES as c_int, panes.framebuffers.as_ptr());
                (panes.gl.delete_textures)(COPIES as c_int, panes.textures.as_ptr());
            }
            panes.glass.delete();
        }
        self.failed = false;
    }
}

impl Panes {
    fn new(loader: &dyn Fn(&CStr) -> *const c_void) -> Option<Self> {
        const TO_THE_EDGE: c_int = 0x812F;
        let gl = Gl::read(loader)?;
        let glass = Glass::new(loader, include_str!("film_glass.glsl"))?;
        let (mut textures, mut framebuffers) = ([0; COPIES], [0; COPIES]);
        // SAFETY: the context is current, and every pointer outlives its call.
        unsafe {
            (gl.gen_textures)(COPIES as c_int, textures.as_mut_ptr());
            (gl.gen_framebuffers)(COPIES as c_int, framebuffers.as_mut_ptr());
            (gl.active_texture)(FIRST_TEXTURE);
            for texture in textures {
                (gl.bind_texture)(TEXTURE, texture);
                for (name, value) in [(0x2801, LINEAR), (0x2800, LINEAR), (0x2802, TO_THE_EDGE), (0x2803, TO_THE_EDGE)]
                {
                    (gl.texture_parameter)(TEXTURE, name, value);
                }
            }
            (gl.bind_texture)(TEXTURE, 0);
        }
        Some(Self { gl, glass, textures, framebuffers, size: (0, 0) })
    }

    /// Keeps these rows of the window's picture in ever smaller copies. False when the graphics card can't.
    fn copy(&mut self, window: (i32, i32), rows: &[(i32, i32)]) -> bool {
        const COMPLETE: u32 = 0x8CD5;
        const FIRST: u32 = 0x8CE0;
        const COLORS: u32 = 0x4000;
        let (gl, sizes) = (&self.gl, sizes(window));
        // SAFETY: the context is current, and no memory of ours is read.
        unsafe {
            let fresh = self.size != window;
            if fresh {
                // What went wrong before isn't this one's.
                for _ in 0..16 {
                    if (gl.get_error)() == 0 {
                        break;
                    }
                }
                for step in 0..COPIES {
                    let (width, height) = sizes[step];
                    (gl.active_texture)(FIRST_TEXTURE);
                    (gl.bind_texture)(TEXTURE, self.textures[step]);
                    (gl.texture_image)(TEXTURE, 0, 0x8058, width, height, 0, 0x1908, 0x1401, std::ptr::null());
                    (gl.bind_framebuffer)(FRAMEBUFFER, self.framebuffers[step]);
                    (gl.framebuffer_texture)(FRAMEBUFFER, FIRST, TEXTURE, self.textures[step], 0);
                    if (gl.check_framebuffer)(FRAMEBUFFER) != COMPLETE {
                        (gl.bind_framebuffer)(FRAMEBUFFER, 0);
                        return false;
                    }
                }
                (gl.bind_texture)(TEXTURE, 0);
                self.size = window;
            }
            (gl.disable)(SCISSOR);
            let mut from = 0;
            for (step, (framebuffer, small)) in self.framebuffers.into_iter().zip(sizes).enumerate() {
                (gl.bind_framebuffer)(READ, from);
                (gl.bind_framebuffer)(WRITE, framebuffer);
                for (low, high) in rows {
                    // Always two to one, so a row or column that is left over at the edge doesn't blur the rest.
                    let (low, high) = (low >> (step + 1), (high >> (step + 1)).min(small.1));
                    let (width, colors, linear) = (small.0, COLORS, LINEAR as u32);
                    (gl.blit)(0, low * 2, width * 2, high * 2, 0, low, width, high, colors, linear);
                }
                from = framebuffer;
            }
            (gl.bind_framebuffer)(FRAMEBUFFER, 0);
            // Asking waits for the graphics card, so only the first copy of a size does.
            !fresh || (gl.get_error)() == 0
        }
    }
}

#[cfg(test)]
mod tests {
    use super::{rows, sizes};

    #[test]
    fn copies_halve_and_never_vanish() {
        assert_eq!(sizes((1920, 1080)), [(960, 540), (480, 270), (240, 135), (120, 67)]);
        assert_eq!(sizes((9, 1)), [(4, 1), (2, 1), (1, 1), (1, 1)]);
    }

    #[test]
    fn only_the_rows_around_the_panes_are_copied() {
        let bar = [(700.0, 860.0), (690.0, 800.0)];
        assert_eq!(rows(bar.into_iter(), 810), [(0, 128)]);
        assert_eq!(rows(bar.into_iter().chain([(-20.0, 100.0)]), 810), [(0, 128), (704, 816)]);
        assert_eq!(rows([].into_iter(), 810), []);
    }
}
