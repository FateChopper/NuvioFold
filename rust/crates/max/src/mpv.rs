//! mpv, drawn into the app's own window below the controls.
//!
//! libmpv is opened when the first video plays. A copy shipped with the app is preferred over the
//! system's.

use std::cell::{Cell, OnceCell, RefCell};
use std::collections::VecDeque;
use std::ffi::{CStr, CString, c_char, c_int, c_void};
use std::path::{Path, PathBuf};
use std::ptr::null_mut;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::{Duration, Instant};

use anyhow::{Context, Result, bail};
use libloading::Library;
use nuvio_core::sync::fit::Fit;
use nuvio_translate::captions::Cue;
use serde_json::Value;

use crate::boot::gl;
use crate::motion::{Filler, Smooth, WORDS};
use crate::panels::{Picture as Fitting, Tuning};
use crate::scaling::Scaling;
use crate::screen::Range;
use crate::speakers::{Mix, SoundServer};
use crate::store::Settings;

use super::{Chapter, PlayRequest, State, Track};
use crate::upscale::Picture;

type Handle = *mut c_void;
type Render = *mut c_void;

#[repr(C)]
struct Param {
    kind: c_int,
    data: *mut c_void,
}

#[repr(C)]
struct GlInit {
    get_proc_address: extern "C" fn(*mut c_void, *const c_char) -> *mut c_void,
    context: *mut c_void,
}

#[repr(C)]
struct Fbo {
    fbo: c_int,
    width: c_int,
    height: c_int,
    format: c_int,
}

#[repr(C)]
#[derive(Default)]
struct FrameInfo {
    flags: u64,
    /// When it should be on the screen, by mpv's own clock.
    target: i64,
}

#[repr(C)]
struct Event {
    id: c_int,
    error: c_int,
    userdata: u64,
    data: *mut c_void,
}

#[repr(C)]
struct EndFile {
    reason: c_int,
    error: c_int,
}

const PARAM_API: c_int = 1;
const PARAM_GL_INIT: c_int = 2;
const PARAM_FBO: c_int = 3;
const PARAM_FLIP: c_int = 4;
const PARAM_NEXT_FRAME: c_int = 11;
const PARAM_BLOCK: c_int = 12;
const UPDATE_FRAME: u64 = 1;
/// The next frame is a new one, and not an old one that is drawn again or repeated.
const FRAME_IS_THERE: u64 = 1;
const FRAME_IS_OLD: u64 = 2 | 4;
const EVENT_NONE: c_int = 0;
const EVENT_LOG: c_int = 2;
const EVENT_REPLY: c_int = 5;
const EVENT_END_FILE: c_int = 7;
const EVENT_PROPERTY: c_int = 22;
const FORMAT_STRING: c_int = 1;
const END_ERROR: c_int = 4;
const GENERIC: c_int = -20;
/// The link doesn't work, or isn't a video.
const UNREADABLE: [c_int; 3] = [-13, -17, -18];

const TIMED_FRAMES: usize = 5;
/// How long a new output needs before the sound goes to it.
const SETTLES: Duration = Duration::from_millis(1500);
const TIME_EVERY: Duration = Duration::from_millis(500);
/// Waiting for the graphics card can hold up a picture, which shows when there are many.
const TIME_RARELY: Duration = Duration::from_secs(8);

/// How far ahead of the picture the video's own subtitles are read for translation, in seconds.
const LEAD: f64 = 12.0;
/// Marks the answer to the command that saves a piece of the video.
const PIECE: u64 = 1;

macro_rules! api {
    ($($name:ident: fn($($arg:ty),*) $(-> $ret:ty)?;)*) => {
        #[allow(non_snake_case)]
        struct Api {
            $($name: unsafe extern "C" fn($($arg),*) $(-> $ret)?,)*
            // Dropped last: the functions above live in it.
            _library: Library,
        }
        impl Api {
            unsafe fn read(library: Library) -> Result<Self> {
                Ok(Self {
                    $($name: *unsafe { library.get(concat!(stringify!($name), "\0").as_bytes()) }?,)*
                    _library: library,
                })
            }
        }
    };
}

api! {
    mpv_create: fn() -> Handle;
    mpv_initialize: fn(Handle) -> c_int;
    mpv_terminate_destroy: fn(Handle);
    mpv_set_option_string: fn(Handle, *const c_char, *const c_char) -> c_int;
    mpv_set_property_string: fn(Handle, *const c_char, *const c_char) -> c_int;
    mpv_get_property_string: fn(Handle, *const c_char) -> *mut c_char;
    mpv_command: fn(Handle, *const *const c_char) -> c_int;
    mpv_command_async: fn(Handle, u64, *const *const c_char) -> c_int;
    mpv_observe_property: fn(Handle, u64, *const c_char, c_int) -> c_int;
    mpv_wait_event: fn(Handle, f64) -> *mut Event;
    mpv_get_time_us: fn(Handle) -> i64;
    mpv_request_log_messages: fn(Handle, *const c_char) -> c_int;
    mpv_free: fn(*mut c_void);
    mpv_error_string: fn(c_int) -> *const c_char;
    mpv_render_context_create: fn(*mut Render, Handle, *mut Param) -> c_int;
    mpv_render_context_set_update_callback: fn(Render, Option<extern "C" fn(*mut c_void)>, *mut c_void);
    mpv_render_context_update: fn(Render) -> u64;
    mpv_render_context_get_info: fn(Render, Param) -> c_int;
    mpv_render_context_render: fn(Render, *mut Param) -> c_int;
    mpv_render_context_free: fn(Render);
}

// The OpenGL calls that undo what drawing the controls leaves behind. mpv expects a fresh context.
gl! {
    get_string = c"glGetString"(u32) -> *const c_char;
    disable = c"glDisable"(u32);
    pixel_store = c"glPixelStorei"(u32, c_int);
    bind_buffer = c"glBindBuffer"(u32, u32);
    bind_vertex_array = c"glBindVertexArray"(u32);
    bind_sampler = c"glBindSampler"(u32, u32);
    active_texture = c"glActiveTexture"(u32);
    color_mask = c"glColorMask"(u8, u8, u8, u8);
    finish = c"glFinish"();
}

impl Gl {
    /// Whether the processor draws, because the computer has no working graphics driver.
    fn is_software(&self) -> bool {
        const RENDERER: u32 = 0x1F01;
        // SAFETY: the context is current, and the string lives as long as it.
        let name = unsafe {
            let name = (self.get_string)(RENDERER);
            if name.is_null() { return false } else { CStr::from_ptr(name).to_string_lossy() }
        };
        ["llvmpipe", "softpipe", "SwiftShader", "Basic Render", crate::boot::APPLE_SOFTWARE]
            .iter()
            .any(|software| name.contains(software))
    }

    fn reset(&self) {
        const BLEND_CULL_DEPTH_STENCIL_SCISSOR: [u32; 5] = [0x0BE2, 0x0B44, 0x0B71, 0x0B90, 0x0C11];
        const UNPACK_ALIGNMENT: u32 = 0x0CF5;
        // Row length, skipped rows and skipped pixels.
        const UNPACK_LAYOUT: [u32; 3] = [0x0CF2, 0x0CF3, 0x0CF4];
        const ARRAY_AND_ELEMENT_BUFFERS: [u32; 2] = [0x8892, 0x8893];
        const TEXTURE0: u32 = 0x84C0;
        // SAFETY: the context is current, and these calls only set defaults.
        unsafe {
            for feature in BLEND_CULL_DEPTH_STENCIL_SCISSOR {
                (self.disable)(feature);
            }
            for layout in UNPACK_LAYOUT {
                (self.pixel_store)(layout, 0);
            }
            (self.pixel_store)(UNPACK_ALIGNMENT, 4);
            (self.bind_vertex_array)(0);
            for buffer in ARRAY_AND_ELEMENT_BUFFERS {
                (self.bind_buffer)(buffer, 0);
            }
            for unit in 0..8 {
                (self.bind_sampler)(unit, 0);
            }
            (self.active_texture)(TEXTURE0);
            (self.color_mask)(1, 1, 1, 1);
        }
    }
}

/// Set from mpv's thread when a new frame is due, and cleared when it is drawn.
static FRAME_DUE: AtomicBool = AtomicBool::new(false);

pub struct Player {
    /// The TV that plays instead.
    cast: Option<crate::cast::Session>,
    api: Api,
    handle: Handle,
    render: Render,
    gl: Option<Gl>,
    redraw: Box<Box<dyn Fn() + Send + Sync>>,
    failed: Option<String>,
    shaders_failed: bool,
    /// It failed after it was read, so decoding it another way may help.
    readable: bool,
    /// The graphics card is left out.
    processor: bool,
    started: bool,
    /// Waits for the window's OpenGL context. mpv gives up on the picture if it opens a video without one.
    pending: Option<PlayRequest>,
    /// Milliseconds for the latest timed frames.
    frame_times: RefCell<VecDeque<f64>>,
    timed: Cell<Instant>,
    has_shaders: Cell<bool>,
    /// Also the light ones.
    any_shaders: Cell<bool>,
    /// The processor draws, which is too slow for any of the finer scalers.
    software: Cell<bool>,
    scaling: Cell<Option<Scaling>>,
    range: Cell<Range>,
    smooth: Cell<Smooth>,
    /// Draws the pictures between the frames, when that is wanted.
    filler: RefCell<Option<Filler>>,
    /// The filler that isn't wanted any more, until it can be freed.
    filled: RefCell<Option<Filler>>,
    /// What the viewer's delay of the sound is, in seconds, and the shaders in use without the filler's own.
    sound_delay: Cell<f64>,
    filler_delay: Cell<f64>,
    shader_files: RefCell<Vec<PathBuf>>,
    /// Marks where the subtitles are, for the filler.
    words: RefCell<Option<PathBuf>>,
    /// The graphics card was too slow for a finer step.
    stepped_back: Cell<bool>,
    /// What the sound goes through now.
    sound_filters: RefCell<String>,
    /// The viewer's own filters among them.
    chosen_filters: RefCell<String>,
    output: Output,
    sound_only: bool,
    subtitles_hidden: Cell<bool>,
    /// The delay the viewer chose, in seconds.
    subtitle_delay: Cell<f64>,
    /// Where the lines of the chosen subtitle file belong.
    fit: Cell<Fit>,
    /// The subtitles at the top of the picture.
    top: Cell<Option<i64>>,
    /// How far ahead another subtitle track is read, in seconds.
    lead: Cell<f64>,
    piece_saved: bool,
    /// The app's own subtitle file, with the name and language that mpv forgets when it reads it again.
    own_file: RefCell<Option<(PathBuf, String, String)>>,
}

/// What is known about the speakers or headphones.
#[derive(Default)]
struct Output {
    mix: Cell<Mix>,
    /// Sound with up to this many channels is known to be mixed right.
    known: Cell<u32>,
    server: OnceCell<SoundServer>,
    /// The sound server's latest answer. It is `None` inside where only mpv can tell.
    answer: Cell<Option<Option<u32>>>,
    /// Since when mpv reports outputs that come and go. The first reports are only about the ones that are there.
    watched: Cell<Option<Instant>>,
    /// When to look again. An output needs a moment before sound goes to it.
    wait: Cell<Option<Instant>>,
    /// The viewer has a receiver that decodes Dolby and DTS.
    receiver: Cell<bool>,
    /// It didn't take them after all, or something else is connected.
    refused: Cell<bool>,
    /// Since when there is sound that no output takes.
    unheard: Cell<Option<Instant>>,
}

impl Api {
    fn open() -> Result<Self> {
        #[cfg(windows)]
        stand_in_for_vulkan();
        let mut library = Err(anyhow::anyhow!("mpv isn't installed"));
        for path in libraries() {
            // SAFETY: libmpv's start-up code has no requirements of its own.
            library = unsafe { Library::new(&path) }.map_err(Into::into);
            if library.is_ok() {
                break;
            }
        }
        // SAFETY: the signatures match mpv/client.h and mpv/render.h, version 2.
        unsafe { Self::read(library.context("The video player (libmpv) can't be opened")?) }
    }
}

/// libmpv asks for vulkan-1.dll by name, which only comes with a graphics driver. Windows takes the one that is
/// open already, so where there is none, the app's own opens first.
#[cfg(windows)]
fn stand_in_for_vulkan() {
    // SAFETY: neither library does anything when it opens.
    let system = unsafe { Library::new("vulkan-1.dll") };
    let spare = std::env::current_exe().ok().map(|exe| exe.with_file_name("spare").join("vulkan-1.dll"));
    // SAFETY: as above.
    let opened = system.or_else(|error| spare.map_or(Err(error), |spare| unsafe { Library::new(spare) }));
    if let Ok(library) = opened {
        // It stays open for as long as the app runs.
        std::mem::forget(library);
    }
}

/// The sound of a video file as one channel with this many samples a second. Call it on a thread of its own.
pub fn sound_of(file: &Path, rate: u32) -> Result<Vec<f32>> {
    const LONGEST: Duration = Duration::from_secs(60);
    let api = Api::open()?;
    // SAFETY: a plain constructor.
    let handle = unsafe { (api.mpv_create)() };
    if handle.is_null() {
        bail!("The video player can't start");
    }
    let out = file.with_extension("pcm");
    for (name, value) in [
        ("vid", "no"),
        ("sid", "no"),
        ("ytdl", "no"),
        ("load-scripts", "no"),
        ("ao", "pcm"),
        ("ao-pcm-file", &out.to_string_lossy()),
        ("ao-pcm-waveheader", "no"),
        ("audio-samplerate", &rate.to_string()),
        ("audio-channels", "mono"),
        ("audio-format", "s16"),
    ] {
        // SAFETY: the handle is valid and both strings end with a zero.
        unsafe { (api.mpv_set_option_string)(handle, c(name).as_ptr(), c(value).as_ptr()) };
    }
    let words = [c("loadfile"), c(&file.to_string_lossy())];
    let pointers = [words[0].as_ptr(), words[1].as_ptr(), null_mut()];
    let began = Instant::now();
    // SAFETY: the handle is valid until it is destroyed here, once. mpv copies the words.
    let done = unsafe {
        let started = (api.mpv_initialize)(handle) >= 0 && (api.mpv_command_async)(handle, 0, pointers.as_ptr()) >= 0;
        while started && began.elapsed() < LONGEST && (*(api.mpv_wait_event)(handle, 1.0)).id != EVENT_END_FILE {}
        // This also finishes the file.
        (api.mpv_terminate_destroy)(handle);
        started
    };
    if !done {
        bail!("The video player can't start");
    }
    let bytes = std::fs::read(&out)?;
    Ok(bytes.as_chunks().0.iter().map(|&sample| f32::from(i16::from_le_bytes(sample)) / 32768.0).collect())
}

fn libraries() -> Vec<PathBuf> {
    let names: &[&str] = if cfg!(windows) {
        &["libmpv-2.dll", "mpv-2.dll"]
    } else if cfg!(target_os = "macos") {
        &["libmpv.2.dylib", "libmpv.dylib"]
    } else {
        &["libmpv.so.2", "libmpv.so.1", "libmpv.so"]
    };
    let mut paths = Vec::new();
    if let Some(folder) = std::env::current_exe().ok().and_then(|exe| Some(exe.parent()?.to_owned())) {
        for near in ["", "../Frameworks", "../lib"] {
            paths.extend(names.iter().map(|name| folder.join(near).join(name)).filter(|path| path.exists()));
        }
    }
    if cfg!(target_os = "macos") {
        for folder in ["/opt/homebrew/lib", "/usr/local/lib"] {
            paths.extend(names.iter().map(|name| PathBuf::from(folder).join(name)).filter(|path| path.exists()));
        }
    }
    paths.extend(names.iter().map(PathBuf::from));
    paths
}

fn c(text: &str) -> CString {
    CString::new(text.replace('\0', "")).expect("the zeros are removed")
}

#[repr(C)]
struct LogLine {
    prefix: *const c_char,
    level: *const c_char,
    text: *const c_char,
}

extern "C" fn on_update(context: *mut c_void) {
    if !FRAME_DUE.swap(true, Ordering::AcqRel) {
        // SAFETY: `context` is the boxed callback, which outlives the render context.
        unsafe {
            let redraw = &*context.cast::<Box<dyn Fn() + Send + Sync>>();
            redraw();
        }
    }
}

extern "C" fn proc_address(context: *mut c_void, name: *const c_char) -> *mut c_void {
    // SAFETY: called only during `attach`, while the loader it points to is borrowed.
    unsafe {
        let loader = *context.cast::<&dyn Fn(&CStr) -> *const c_void>();
        loader(CStr::from_ptr(name)).cast_mut()
    }
}

impl Player {
    /// `redraw` is called from another thread whenever a new frame should be drawn.
    pub fn new(redraw: impl Fn() + Send + Sync + 'static) -> Result<Self> {
        let options = [
            ("vo", "libmpv"),
            ("hwdec", "auto-safe"),
            ("demuxer-max-bytes", "192MiB"),
            ("demuxer-max-back-bytes", "64MiB"),
            ("volume-max", "200"),
            ("sub-auto", "no"),
        ];
        Self::open(redraw, &options, false)
    }

    /// One for the silent previews behind a title.
    pub fn for_preview(redraw: impl Fn() + Send + Sync + 'static) -> Result<Self> {
        let options = [
            ("vo", "libmpv"),
            ("hwdec", "auto-safe"),
            // Without the sound the trailer's sound isn't even loaded.
            ("aid", "no"),
            ("sid", "no"),
            // Fills the picture, whatever the shape of the trailer.
            ("panscan", "1"),
            ("hls-bitrate", "9000000"),
            ("demuxer-max-bytes", "32MiB"),
            ("demuxer-max-back-bytes", "4MiB"),
            ("audio-client-name", "NUVIO MAX"),
        ];
        Self::open(redraw, &options, false)
    }

    /// One of several channels side by side, with less in memory than one alone.
    pub fn for_wall(redraw: impl Fn() + Send + Sync + 'static) -> Result<Self> {
        let options = [
            ("vo", "libmpv"),
            ("hwdec", "auto-safe"),
            ("sid", "no"),
            ("hls-bitrate", "5000000"),
            ("demuxer-max-bytes", "32MiB"),
            ("demuxer-max-back-bytes", "4MiB"),
            ("audio-client-name", "NUVIO MAX"),
        ];
        Self::open(redraw, &options, false)
    }

    /// One for music, which never opens a picture and needs no window.
    pub fn for_sound() -> Result<Self> {
        let options = [
            ("vo", "null"),
            ("vid", "no"),
            ("sid", "no"),
            ("audio-display", "no"),
            ("audio-client-name", "NUVIO MAX"),
            // Songs that say how loud they are play about as loud as each other.
            ("replaygain", "track"),
            ("demuxer-max-bytes", "48MiB"),
            ("demuxer-max-back-bytes", "16MiB"),
        ];
        Self::open(|| {}, &options, true)
    }

    fn open(redraw: impl Fn() + Send + Sync + 'static, options: &[(&str, &str)], sound_only: bool) -> Result<Self> {
        let api = Api::open()?;
        // SAFETY: a plain constructor.
        let handle = unsafe { (api.mpv_create)() };
        if handle.is_null() {
            bail!("The video player can't start");
        }
        let player = Self {
            cast: None,
            api,
            handle,
            render: null_mut(),
            gl: None,
            redraw: Box::new(Box::new(redraw)),
            failed: None,
            shaders_failed: false,
            readable: false,
            processor: false,
            started: false,
            pending: None,
            frame_times: RefCell::default(),
            timed: Cell::new(Instant::now()),
            has_shaders: Cell::new(false),
            any_shaders: Cell::new(false),
            software: Cell::new(false),
            scaling: Cell::new(None),
            range: Cell::default(),
            smooth: Cell::new(Smooth::Off),
            filler: RefCell::default(),
            filled: RefCell::default(),
            sound_delay: Cell::default(),
            filler_delay: Cell::default(),
            shader_files: RefCell::default(),
            words: RefCell::default(),
            stepped_back: Cell::new(false),
            sound_filters: RefCell::default(),
            chosen_filters: RefCell::default(),
            output: Output::default(),
            sound_only,
            subtitles_hidden: Cell::default(),
            subtitle_delay: Cell::default(),
            fit: Cell::default(),
            top: Cell::default(),
            lead: Cell::default(),
            piece_saved: false,
            own_file: RefCell::default(),
        };
        let shared = [
            // A video without sound is better than none, and `lost` notices what is missing.
            ("stop-playback-on-init-failure", "no"),
            ("keep-open", "yes"),
            // Otherwise the next video would start paused.
            ("keep-open-pause", "no"),
            ("idle", "yes"),
            ("osc", "no"),
            ("input-default-bindings", "no"),
            ("ytdl", "no"),
            ("load-scripts", "no"),
            // Add-ons send these addresses. They must not reach mpv's local file or device inputs.
            ("load-unsafe-playlists", "no"),
            ("network-timeout", "30"),
            ("cache", "yes"),
        ];
        for (name, value) in shared.iter().chain(options) {
            // Options that an older mpv doesn't know are skipped.
            // SAFETY: the handle is valid and both strings end with a zero.
            unsafe { (player.api.mpv_set_option_string)(player.handle, c(name).as_ptr(), c(value).as_ptr()) };
        }
        // For reports about videos that don't play.
        if let Ok(file) = std::env::var("NUVIO_MAX_PLAYER_LOG") {
            // SAFETY: as above.
            unsafe { (player.api.mpv_set_option_string)(player.handle, c"log-file".as_ptr(), c(&file).as_ptr()) };
        }
        // SAFETY: the handle is valid and not initialized yet.
        if unsafe { (player.api.mpv_initialize)(player.handle) } < 0 {
            bail!("The video player can't start");
        }
        // SAFETY: as above. Errors alone are few, and tell when a shader doesn't work here.
        unsafe { (player.api.mpv_request_log_messages)(player.handle, c"error".as_ptr()) };
        Ok(player)
    }

    /// Connects mpv to the window's OpenGL context, which must be current.
    pub fn attach(&mut self, loader: &dyn Fn(&CStr) -> *const c_void) -> Result<()> {
        if !self.render.is_null() {
            return Ok(());
        }
        self.gl = Gl::read(loader);
        if let Some(gl) = &self.gl {
            gl.reset();
            // mpv's better scalers are slow there, and draw black with some versions of Mesa.
            self.software.set(gl.is_software());
            if self.software.get() {
                for option in ["scale", "cscale", "dscale"] {
                    self.set(option, "bilinear");
                }
            }
        }
        let mut init = GlInit { get_proc_address: proc_address, context: (&raw const loader).cast_mut().cast() };
        let mut params = [
            Param { kind: PARAM_API, data: c"opengl".as_ptr().cast_mut().cast() },
            Param { kind: PARAM_GL_INIT, data: (&raw mut init).cast() },
            Param { kind: 0, data: null_mut() },
        ];
        // SAFETY: the parameters are valid for the call, and the callback's context is freed after
        // the render context.
        unsafe {
            let error = (self.api.mpv_render_context_create)(&raw mut self.render, self.handle, params.as_mut_ptr());
            if error < 0 {
                self.render = null_mut();
                bail!("Video can't be drawn here: {}", self.error_text(error));
            }
            let context = (&raw const *self.redraw).cast_mut().cast();
            (self.api.mpv_render_context_set_update_callback)(self.render, Some(on_update), context);
        }
        if let Some(request) = self.pending.take() {
            self.play(&request);
        }
        Ok(())
    }

    /// Lets go of the window's OpenGL context, which must be current.
    pub fn detach(&mut self) {
        for filler in self.filler.borrow_mut().iter_mut().chain(self.filled.borrow_mut().iter_mut()) {
            filler.end();
        }
        if !self.render.is_null() {
            // SAFETY: created by `attach` and freed once.
            unsafe { (self.api.mpv_render_context_free)(self.render) };
            self.render = null_mut();
        }
    }

    /// Draws a new frame into a picture whose first row is its top. False when there was none, and the last one stays.
    pub fn draw_into(&self, framebuffer: i32, width: i32, height: i32) -> bool {
        if self.render.is_null() {
            return false;
        }
        FRAME_DUE.store(false, Ordering::Release);
        // SAFETY: the render context is valid.
        if unsafe { (self.api.mpv_render_context_update)(self.render) } & UPDATE_FRAME == 0 {
            return false;
        }
        if let Some(gl) = &self.gl {
            gl.reset();
        }
        const RGBA8: c_int = 0x8058;
        let mut fbo = Fbo { fbo: framebuffer, width, height, format: RGBA8 };
        let (mut flip, mut block): (c_int, c_int) = (0, 0);
        let mut params = [
            Param { kind: PARAM_FBO, data: (&raw mut fbo).cast() },
            Param { kind: PARAM_FLIP, data: (&raw mut flip).cast() },
            Param { kind: PARAM_BLOCK, data: (&raw mut block).cast() },
            Param { kind: 0, data: null_mut() },
        ];
        // SAFETY: the render context is valid and the parameters outlive the call.
        unsafe { (self.api.mpv_render_context_render)(self.render, params.as_mut_ptr()) };
        true
    }

    /// Draws what is due into the window, whose OpenGL context must be current. True when it should be called again
    /// for the screen's next picture, even without a new frame.
    pub fn draw(&self, width: u32, height: u32, loader: &dyn Fn(&CStr) -> *const c_void) -> bool {
        if self.render.is_null() {
            return false;
        }
        FRAME_DUE.store(false, Ordering::Release);
        if let Some(mut old) = self.filled.take() {
            old.end();
        }
        let mut filler = self.filler.borrow_mut();
        let ready = filler.as_mut().is_some_and(|filler| filler.works() && filler.prepare(loader, (width, height)));
        let Some(filler) = filler.as_mut().filter(|_| ready) else {
            // SAFETY: the render context is valid.
            let new_frame = unsafe { (self.api.mpv_render_context_update)(self.render) } & UPDATE_FRAME != 0;
            self.draw_frame(0, (width, height), new_frame);
            return false;
        };
        let mut info = FrameInfo::default();
        // SAFETY: the render context is valid, and the pointer outlives its call.
        let (update, now) = unsafe {
            let update = (self.api.mpv_render_context_update)(self.render);
            let next = Param { kind: PARAM_NEXT_FRAME, data: (&raw mut info).cast() };
            (self.api.mpv_render_context_get_info)(self.render, next);
            (update, (self.api.mpv_get_time_us)(self.handle))
        };
        if update & UPDATE_FRAME != 0 {
            let draw = |framebuffer| self.draw_frame(framebuffer, (width, height), true);
            if info.flags & (FRAME_IS_THERE | FRAME_IS_OLD) == FRAME_IS_THERE {
                filler.add(now as f64 / 1e6, due(info.target, now), draw);
            } else if !filler.redo(draw) {
                filler.add(now as f64 / 1e6, now as f64 / 1e6, |framebuffer| {
                    self.draw_frame(framebuffer, (width, height), true)
                });
            }
        }
        // SAFETY: the handle is valid.
        let now = unsafe { (self.api.mpv_get_time_us)(self.handle) };
        if !filler.has_frames() {
            // The window changed its size, or this was just switched on.
            filler.add(now as f64 / 1e6, now as f64 / 1e6, |framebuffer| {
                self.draw_frame(framebuffer, (width, height), false)
            });
        }
        filler.show(now as f64 / 1e6)
    }

    /// Lets mpv draw its frame into one of the filler's, or into the window with 0.
    fn draw_frame(&self, framebuffer: u32, (width, height): (u32, u32), new_frame: bool) {
        // The subtitles are marked in what the filler gets, so its format matters.
        const RGBA8: c_int = 0x8058;
        if let Some(gl) = &self.gl {
            gl.reset();
        }
        let format = if framebuffer == 0 { 0 } else { RGBA8 };
        let mut fbo = Fbo { fbo: framebuffer as c_int, width: width as c_int, height: height as c_int, format };
        let (mut flip, mut block): (c_int, c_int) = (1, 0);
        let mut params = [
            Param { kind: PARAM_FBO, data: (&raw mut fbo).cast() },
            Param { kind: PARAM_FLIP, data: (&raw mut flip).cast() },
            Param { kind: PARAM_BLOCK, data: (&raw mut block).cast() },
            Param { kind: 0, data: null_mut() },
        ];
        // SAFETY: the render context is valid and the parameters outlive the call.
        unsafe {
            // Waiting for the graphics card is the one way to time it that works everywhere, so only
            // a few frames do.
            let asked = self.has_shaders.get() || self.scaling.get().is_some();
            let known = framebuffer != 0 && self.frame_times.borrow().len() == TIMED_FRAMES;
            let due = new_frame && asked && self.timed.get().elapsed() > if known { TIME_RARELY } else { TIME_EVERY };
            let timer = self.gl.as_ref().filter(|_| due).map(|gl| {
                (gl.finish)();
                (gl, Instant::now())
            });
            (self.api.mpv_render_context_render)(self.render, params.as_mut_ptr());
            if let Some((gl, start)) = timer {
                (gl.finish)();
                self.timed.set(Instant::now());
                let mut times = self.frame_times.borrow_mut();
                times.truncate(TIMED_FRAMES - 1);
                times.push_front(start.elapsed().as_secs_f64() * 1000.0);
            }
        }
    }

    pub fn cast(&self) -> Option<&crate::cast::Session> {
        self.cast.as_ref()
    }

    /// From the next video on, a TV plays instead, or not any more.
    pub fn set_cast(&mut self, cast: Option<crate::cast::Session>) {
        self.cast = cast;
    }

    pub fn play(&mut self, request: &PlayRequest) {
        if let Some(cast) = &self.cast {
            self.pending = None;
            self.failed = None;
            self.command(&["stop"]);
            return cast.play(request);
        }
        self.failed = None;
        self.started = false;
        if let Some(filler) = &mut *self.filler.borrow_mut() {
            filler.restart();
        }
        if self.render.is_null() && !self.sound_only {
            self.pending = Some(request.clone());
            (self.redraw)();
            return;
        }
        let headers: Vec<String> = request
            .headers
            .iter()
            // A comma separates headers in this list, so ones inside a value are escaped.
            .map(|(name, value)| {
                format!("{name}: {value}").replace(['\r', '\n'], "").replace('\\', "\\\\").replace(',', "\\,")
            })
            .collect();
        self.set("http-header-fields", &headers.join(","));
        // Even a start at zero is a jump, which some servers don't allow.
        self.set("start", &if request.start > 0.0 { format!("{:.1}", request.start) } else { "none".to_owned() });
        self.set("alang", &request.audio_language);
        self.set("slang", &request.subtitle_language);
        self.set("sid", if request.subtitle_language.is_empty() { "no" } else { "auto" });
        self.set("speed", "1");
        self.set("pause", "no");
        self.forget_part();
        self.read_ahead(None);
        self.fit(Fit::default());
        self.command(&["loadfile", &request.url, "replace"]);
    }

    /// Adds subtitles from add-ons once the video is open. mpv drops them if added earlier.
    pub fn add_subtitles(&self, request: &PlayRequest) {
        if self.cast.is_some() {
            return;
        }
        for subtitle in &request.subtitles {
            let wanted = !request.subtitle_language.is_empty()
                && request.subtitle_language.split(',').any(|language| language == subtitle.language);
            self.command(&[
                "sub-add",
                &subtitle.url,
                if wanted { "select" } else { "auto" },
                &subtitle.name,
                &subtitle.language,
            ]);
        }
    }

    pub fn stop(&mut self) {
        self.cast = None;
        self.pending = None;
        self.command(&["stop"]);
        self.started = false;
    }

    pub fn set_paused(&self, paused: bool) {
        if let Some(cast) = &self.cast {
            return cast.set_paused(paused);
        }
        self.set("pause", if paused { "yes" } else { "no" });
    }

    pub fn seek(&self, position: f64) {
        if let Some(cast) = &self.cast {
            return cast.seek(position);
        }
        self.command(&["seek", &format!("{position:.2}"), "absolute"]);
    }

    /// Stops at the next picture, or the one before.
    pub fn step(&self, forward: bool) {
        self.command(&[if forward { "frame-step" } else { "frame-back-step" }]);
    }

    /// Marks where a part begins, then where it ends to play it again and again, then goes on.
    pub fn repeat_part(&self) -> &'static str {
        let now = self.number("time-pos");
        let set = |name| self.get(name).is_some_and(|at| at != "no");
        match (set("ab-loop-a"), set("ab-loop-b")) {
            (false, _) => {
                self.set("ab-loop-a", &now.to_string());
                "The part begins here. Press R where it ends"
            }
            (true, false) => {
                self.set("ab-loop-b", &now.to_string());
                "Playing this part again and again. Press R to go on"
            }
            (true, true) => {
                self.forget_part();
                "Playing on"
            }
        }
    }

    fn forget_part(&self) {
        self.set("ab-loop-a", "no");
        self.set("ab-loop-b", "no");
    }

    /// Changes the volume, up to `most` percent.
    pub fn change_volume(&self, by: f64, most: u32) -> f64 {
        if let Some(cast) = &self.cast {
            return cast.set_volume(cast.volume() + by);
        }
        let volume = (self.number("volume") + by).clamp(0.0, f64::from(most));
        self.set("volume", &volume.to_string());
        volume
    }

    pub fn set_volume(&self, percent: u32) {
        if let Some(cast) = &self.cast {
            cast.set_volume(f64::from(percent));
            return;
        }
        self.set("volume", &percent.to_string());
    }

    pub fn volume(&self) -> f64 {
        if let Some(cast) = &self.cast {
            return cast.volume();
        }
        self.number("volume")
    }

    pub fn is_muted(&self) -> bool {
        if let Some(cast) = &self.cast {
            return cast.is_muted();
        }
        self.get("mute").as_deref() == Some("yes")
    }

    /// The song that a radio station plays now, when it says so.
    pub fn now_on_air(&self) -> Option<String> {
        let said = self.get("metadata/by-key/icy-title")?;
        let said = said.trim().trim_matches('-').trim();
        (!said.is_empty()).then(|| said.to_owned())
    }

    /// The lyrics that stand in the file of a song. Each kind of file names them a little differently.
    pub fn lyrics(&self) -> Option<String> {
        let count = self.number("metadata/list/count") as usize;
        let named = |at: usize| {
            let name = self.get(&format!("metadata/list/{at}/key"))?.to_lowercase();
            ["lyrics", "unsyncedlyrics", "syncedlyrics"].iter().any(|known| name.starts_with(known)).then_some(at)
        };
        (0..count.min(200)).filter_map(named).find_map(|at| self.get(&format!("metadata/list/{at}/value")))
    }

    pub fn silence(&self, on: bool) {
        self.set("mute", if on { "yes" } else { "no" });
    }

    pub fn toggle_mute(&self) -> bool {
        let muted = !self.is_muted();
        if let Some(cast) = &self.cast {
            cast.mute(muted);
            return muted;
        }
        self.set("mute", if muted { "yes" } else { "no" });
        muted
    }

    pub fn set_speed(&self, speed: f64) {
        if let Some(cast) = &self.cast {
            return cast.set_speed(speed);
        }
        self.set("speed", &speed.to_string());
    }

    pub fn speed(&self) -> f64 {
        if let Some(cast) = &self.cast {
            return cast.speed();
        }
        self.number("speed")
    }

    /// Everything the viewer can change while it plays.
    pub fn tune(&self, tuning: &Tuning, settings: &Settings, colour: &str) {
        self.set("panscan", if tuning.picture == Fitting::Fill { "1" } else { "0" });
        self.set("keepaspect", if tuning.picture == Fitting::Stretch { "no" } else { "yes" });
        self.top.set(tuning.top);
        self.show_top();
        self.subtitle_delay.set(tuning.subtitle_delay);
        self.time_subtitles();
        self.sound_delay.set(tuning.audio_delay);
        self.time_sound();
        self.set("sub-scale", &format!("{:.2}", f64::from(settings.subtitle_size) / 100.0));
        self.set("sub-color", colour);
        self.set(
            "sub-pos",
            &(100 - settings.subtitle_lift.min(60).max(if tuning.raised { 20 } else { 0 })).to_string(),
        );
        self.set("sub-back-color", if settings.subtitle_box { "#B0000000" } else { "#00000000" });
        self.set("sub-border-style", if settings.subtitle_box { "background-box" } else { "outline-and-shadow" });
        self.tune_sound(settings);
    }

    /// Films are drawn in the screen's own colours, so nothing else may turn them afterwards.
    pub fn draw_in(&self, range: Range) {
        if self.range.replace(range) != range {
            match range.in_mpv() {
                Some(name) => self.set("target-prim", name),
                None => self.reset("target-prim"),
            }
        }
    }

    pub fn tune_sound(&self, settings: &Settings) {
        *self.chosen_filters.borrow_mut() = sound_filters(settings);
        if self.output.receiver.replace(settings.receiver) != settings.receiver {
            self.output.refused.set(false);
        }
        self.set_sound_filters();
    }

    fn set_sound_filters(&self) {
        // Mixed down first, so that the others work on what is heard.
        let chosen = self.chosen_filters.borrow();
        let receiver = self.output.receiver.get() && !self.output.refused.get();
        // Sound that is sent on as it is can't be changed on the way.
        let untouched = if receiver && chosen.is_empty() { "ac3,eac3,dts-hd,truehd" } else { "" };
        if self.get("audio-spdif").is_some_and(|now| now != untouched) {
            self.set("audio-spdif", untouched);
        }
        let mix = self.output.mix.get();
        // An output that takes two channels, such as an optical one, still takes surround sound packed.
        let packs = receiver && mix == Mix::Stereo;
        let mix = if packs { Mix::Surround } else { mix };
        let filters: Vec<String> = mix
            .filter()
            .into_iter()
            .chain((!chosen.is_empty()).then(|| chosen.clone()))
            .chain(packs.then(|| DOLBY_DIGITAL.to_owned()))
            .collect();
        let filters = filters.join(",");
        // Setting the same filters again would interrupt the sound.
        if *self.sound_filters.borrow() != filters {
            self.set("af", &filters);
            *self.sound_filters.borrow_mut() = filters;
        }
    }

    /// Mixes surround sound down to what the output can play, also when that changes during a film.
    fn follow_output(&self) {
        let output = &self.output;
        let channels = self.number("audio-params/channel-count") as u32;
        if output.receiver.get() && !output.refused.get() {
            if channels == 0 || self.number("audio-out-params/channel-count") > 0.0 {
                output.unheard.set(None);
            } else if output.unheard.get().is_none() {
                output.unheard.set(Some(Instant::now()));
            } else if output.unheard.get().is_some_and(|since| since.elapsed() > SETTLES) {
                output.unheard.set(None);
                output.refused.set(true);
                self.set_sound_filters();
            }
        }
        if channels <= 2 {
            return;
        }
        if let Some(answer) = output.server.get_or_init(SoundServer::follow).news() {
            output.answer.set(Some(answer));
            output.known.set(0);
            output.refused.set(false);
        }
        let waits = output.wait.get().is_some_and(|until| Instant::now() < until);
        if waits || channels <= output.known.get() {
            return;
        }
        output.wait.set(None);
        let mix = match output.answer.get() {
            None => return,
            Some(Some(server)) => {
                output.known.set(u32::MAX);
                Mix::onto(server)
            }
            Some(None) => {
                self.watch_outputs();
                if output.mix.get() == Mix::None {
                    let taken = self.number("audio-out-params/channel-count") as u32;
                    if taken == 0 {
                        return;
                    }
                    let fits = taken >= channels;
                    output.known.set(if fits { channels } else { u32::MAX });
                    if fits { Mix::None } else { Mix::onto(taken) }
                } else {
                    // mpv tells what the output takes, but only without a mix.
                    output.wait.set(Some(Instant::now() + SETTLES));
                    Mix::None
                }
            }
        };
        output.mix.set(mix);
        self.set_sound_filters();
    }

    fn watch_outputs(&self) {
        if self.output.watched.get().is_some() {
            return;
        }
        self.output.watched.set(Some(Instant::now()));
        // mpv only looks for changes once the list was read, which asking for its text does. The other one also
        // reports that another output became the default, which leaves the text as it is.
        for format in [0, FORMAT_STRING] {
            // SAFETY: the handle is valid.
            unsafe { (self.api.mpv_observe_property)(self.handle, 0, c"audio-device-list".as_ptr(), format) };
        }
    }

    /// An output came or went, or another one became the default.
    fn output_changed(&self) {
        if self.output.watched.get().is_some_and(|since| since.elapsed() > SETTLES) {
            self.output.known.set(0);
            self.output.refused.set(false);
            self.output.wait.set(Some(Instant::now() + SETTLES));
        }
    }

    /// Shows a film with an even pace, or fills in pictures between its frames, on a screen that shows `screen` of them
    /// a second. Call it again when anything changes.
    pub fn smooth(&self, smooth: Smooth, screen: Option<f64>) {
        self.smooth.set(smooth);
        let wanted = match (smooth, screen) {
            (Smooth::Fill(rate), screen) => Some((rate, screen.unwrap_or(60.0))),
            _ => None,
        };
        let mut filler = self.filler.borrow_mut();
        let same = match (&*filler, wanted) {
            (Some(filler), Some((rate, screen))) => filler.is_for(rate, screen),
            (None, None) => true,
            _ => false,
        };
        if !same {
            let old = std::mem::replace(&mut *filler, wanted.map(|(rate, screen)| Filler::new(rate, screen)));
            // Freed with the next picture, while the window's OpenGL context is current.
            if old.is_some() {
                *self.filled.borrow_mut() = old;
            }
            drop(filler);
            self.use_shaders();
            (self.redraw)();
        } else {
            drop(filler);
        }
        self.pace(screen);
    }

    /// Tells mpv and the filler how fast frames and pictures come. Called again and again while a video plays.
    pub fn pace(&self, screen: Option<f64>) {
        let (mut filler, ahead) = (self.filler.borrow_mut(), "video-timing-offset");
        let filler = filler.as_mut().and_then(|filler| {
            filler.set_film(self.number("container-fps") * self.speed());
            filler.works().then_some(filler)
        });
        match &filler {
            Some(filler) => self.set_once(ahead, &format!("{:.3}", filler.ahead())),
            None => self.reset(ahead),
        }
        // Where nothing can be filled in, frames that stay equally long are the best there is.
        let even = screen.filter(|_| filler.is_none() && self.smooth.get() != Smooth::Off);
        if let Some(rate) = even {
            for name in ["display-fps-override", "override-display-fps"] {
                self.set(name, &format!("{rate:.3}"));
            }
            self.set_once("tscale", "oversample");
        }
        self.set_once("interpolation", if even.is_some() { "yes" } else { "no" });
        self.set_once("video-sync", if even.is_some() { "display-resample" } else { "audio" });
        let delay = filler.map_or(0.0, |filler| filler.delay());
        self.filler_delay.set(delay);
        self.time_sound();
    }

    /// The sound waits as long as the filler does.
    fn time_sound(&self) {
        self.set_once("audio-delay", &format!("{:.3}", self.sound_delay.get() + self.filler_delay.get()));
    }

    /// Where the shader that marks subtitles is, which mpv reads from a file.
    pub fn mark_words(&self, folder: &Path) {
        let file = folder.join("words.glsl");
        let written = std::fs::read_to_string(&file).is_ok_and(|text| text == WORDS)
            || std::fs::create_dir_all(folder).and_then(|()| std::fs::write(&file, WORDS)).is_ok();
        // Without it subtitles move a little with what is behind them.
        *self.words.borrow_mut() = written.then_some(file);
    }

    /// Pictures a second while some are filled in, or 0.
    pub fn pictures(&self) -> f64 {
        self.filler.borrow().as_ref().filter(|filler| filler.works()).map_or(0.0, Filler::pictures)
    }

    /// How films move now, for the facts about the video.
    fn motion(&self) -> Option<String> {
        let filler = self.filler.borrow();
        match (self.smooth.get(), &*filler) {
            (Smooth::Off, _) => None,
            (_, Some(filler)) if filler.works() => {
                let less = if filler.is_reduced() { ", as many as the graphics card can draw" } else { "" };
                Some(format!("Filled in to {:.0} per second{less}", filler.pictures()))
            }
            (_, Some(filler)) if filler.is_reduced() => {
                Some("Even pace, as the graphics card is too slow for more".to_owned())
            }
            (_, Some(_)) => Some("Even pace, as the screen shows no more".to_owned()),
            _ => Some("Even pace".to_owned()),
        }
    }

    /// What the picture and the sound are made of.
    pub fn facts(&self) -> Vec<(String, String)> {
        let text = |name: &str| self.get(name).filter(|text| !text.is_empty());
        let rate = |name: &str| text(name).and_then(|text| text.parse::<f64>().ok()).filter(|rate| *rate > 0.0);
        let mut facts = Vec::new();
        let mut add = |name: &str, value: Option<String>| facts.extend(value.map(|value| (name.to_owned(), value)));
        add(
            "Picture",
            text("video-params/w").zip(text("video-params/h")).map(|(width, height)| format!("{width} × {height}")),
        );
        add(
            "Shown at",
            rate("osd-width").zip(rate("osd-height")).map(|(width, height)| format!("{width:.0} × {height:.0}")),
        );
        add("Frames", rate("container-fps").map(|fps| format!("{fps:.2} per second")));
        add("Motion", self.motion());
        let hdr = match self.get("video-params/gamma").as_deref() {
            Some("pq") => "HDR10",
            Some("hlg") => "HLG",
            _ => "Standard",
        };
        add("Colours", Some(hdr.to_owned()));
        add("Video format", text("video-format").map(|name| name.to_uppercase()));
        let card = text("hwdec-current").is_some_and(|name| name != "no");
        add("Decoded by", Some(if card { "The graphics card" } else { "The processor" }.to_owned()));
        add("Video data", rate("video-bitrate").map(|rate| format!("{:.1} Mbit/s", rate / 1e6)));
        add("Sound format", text("audio-codec-name").map(|name| name.to_uppercase()));
        let mix = self.output.mix.get().name().filter(|_| self.number("audio-params/channel-count") > 2.0);
        add(
            "Sound channels",
            text("audio-params/channel-count")
                .map(|count| mix.map_or(count.clone(), |mix| format!("{count}, played as {mix}"))),
        );
        add("Loaded ahead", rate("demuxer-cache-duration").map(|seconds| format!("{seconds:.0} seconds")));
        add("Scaling", self.scaling.get().map(|scaling| scaling.name().to_owned()));
        add("Frames left out", text("frame-drop-count"));
        facts
    }

    // Subtitles that are translated or moved

    /// Moves the lines of the chosen subtitles to where they belong.
    pub fn fit(&self, fit: Fit) {
        self.fit.set(fit);
        self.time_subtitles();
    }

    fn time_subtitles(&self) {
        let (fit, lead) = (self.fit.get(), self.lead.get());
        let delay = self.subtitle_delay.get() + fit.shift_ms / 1000.0;
        self.set("sub-speed", &format!("{:.6}", fit.scale));
        if self.reads_apart() {
            self.set("sub-delay", &format!("{delay:.3}"));
            // The top is another file, which wasn't listened to.
            let second = if lead > 0.0 { delay - lead } else { self.subtitle_delay.get() };
            self.set("secondary-sub-delay", &format!("{second:.3}"));
        } else {
            self.set("sub-delay", &format!("{:.3}", delay - lead));
        }
    }

    /// Whether the second track has a delay of its own. Before mpv 0.39 both share one.
    fn reads_apart(&self) -> bool {
        self.get("secondary-sub-delay").is_some()
    }

    /// How much later than its own times a file has to be written to show at the right moment, in milliseconds.
    pub fn later(&self) -> i64 {
        if self.reads_apart() { 0 } else { (self.lead.get() * 1000.0) as i64 }
    }

    /// Reads one of the video's own subtitle tracks ahead of the picture, without showing it.
    pub fn read_ahead(&self, track: Option<i64>) {
        self.lead.set(if track.is_some() { LEAD } else { 0.0 });
        match track {
            Some(track) => {
                self.set("secondary-sub-visibility", "no");
                self.set("secondary-sid", &track.to_string());
            }
            None => self.show_top(),
        }
        self.time_subtitles();
    }

    /// Lines would lie under the words of the pause scene.
    pub fn hide_subtitles(&self, hidden: bool) {
        if self.subtitles_hidden.replace(hidden) != hidden {
            self.set("sub-visibility", if hidden { "no" } else { "yes" });
            self.show_top();
        }
    }

    /// mpv has one more track than the chosen one. The top does without it while it is read ahead.
    fn show_top(&self) {
        if self.lead.get() > 0.0 {
            return;
        }
        self.set("secondary-sub-visibility", if self.subtitles_hidden.get() { "no" } else { "yes" });
        self.set("secondary-sid", &self.top.get().map_or_else(|| "no".to_owned(), |id| id.to_string()));
    }

    /// The lines that came up in the track that is read ahead during the last `seconds`. More than that it doesn't
    /// read ahead, so more seconds give them all.
    pub fn coming(&self, seconds: f64) -> Vec<Cue> {
        /// Hardly any line is shorter.
        const STEP: f64 = 0.5;
        let lead = self.lead.get();
        let mut cues: Vec<Cue> = Vec::new();
        if seconds > STEP {
            let mut ahead = (lead - seconds).max(0.0);
            while ahead < lead {
                self.lead.set(ahead);
                self.time_subtitles();
                cues.extend(self.second_line().filter(|cue| cues.last() != Some(cue)));
                ahead += STEP;
            }
            self.lead.set(lead);
            self.time_subtitles();
        }
        cues.extend(self.second_line());
        cues
    }

    /// The line under the picture now, as text.
    pub fn line(&self) -> Option<String> {
        self.get("sub-text").filter(|line| !line.trim().is_empty())
    }

    fn second_line(&self) -> Option<Cue> {
        let text = self.get("secondary-sub-text").filter(|text| !text.trim().is_empty())?;
        let time = |name: &str| Some((self.get(name)?.parse::<f64>().ok()? * 1000.0) as i64);
        Some(Cue { start: time("secondary-sub-start")?, end: time("secondary-sub-end")?, text })
    }

    /// Shows a subtitle file of the app's own, or reads it again when it is there already.
    pub fn show_file(&self, file: &Path, name: &str, language: &str, track: Option<i64>) {
        match track {
            Some(track) => self.command(&["sub-reload", &track.to_string()]),
            None => {
                *self.own_file.borrow_mut() = Some((file.to_owned(), name.to_owned(), language.to_owned()));
                self.command(&["sub-add", &file.to_string_lossy(), "select", name, language]);
            }
        }
    }

    pub fn remove_file(&self, track: i64) {
        self.command(&["sub-remove", &track.to_string()]);
    }

    /// Whether no line is on the screen now.
    pub fn is_between_lines(&self) -> bool {
        self.get("sub-text").is_none_or(|text| text.trim().is_empty())
    }

    /// Bytes for each second of the video that is loaded ahead.
    pub fn weight(&self) -> Option<f64> {
        let state: Value = serde_json::from_str(&self.get("demuxer-cache-state")?).ok()?;
        let seconds = state.get("cache-duration")?.as_f64().filter(|seconds| *seconds > 1.0)?;
        Some(state.get("fw-bytes")?.as_f64()? / seconds)
    }

    /// Saves a part of the video that is loaded already, without asking its server again. Gives the time it really
    /// starts at. [`Player::piece_is_saved`] tells when it is there.
    pub fn save_piece(&mut self, from: f64, to: f64, file: &Path) -> Option<f64> {
        // The ends of a loop can be moved to where the video can be cut. It must never loop, though.
        self.set("ab-loop-count", "0");
        if self.get("ab-loop-count").as_deref() != Some("0") {
            return None;
        }
        self.set("ab-loop-a", &format!("{from:.3}"));
        self.set("ab-loop-b", &format!("{to:.3}"));
        // This one is quick, and its answer is needed at once.
        // SAFETY: the handle is valid, and the list ends with a null.
        unsafe { (self.api.mpv_command)(self.handle, [c"ab-loop-align-cache".as_ptr(), null_mut()].as_ptr()) };
        let start = self.get("ab-loop-a").and_then(|start| start.parse().ok());
        self.set("ab-loop-a", "no");
        self.set("ab-loop-b", "no");
        self.piece_saved = false;
        self.ask(PIECE, &["dump-cache", &format!("{from:.3}"), &format!("{to:.3}"), &file.to_string_lossy()]);
        start
    }

    pub fn piece_is_saved(&mut self) -> bool {
        self.read_events();
        std::mem::take(&mut self.piece_saved)
    }

    /// Selects a track, or turns subtitles off with `None`.
    pub fn select(&self, audio: bool, track: Option<i64>) {
        if let Some(cast) = &self.cast {
            if !audio {
                cast.select_subtitles(track);
            }
            return;
        }
        let id = track.map_or_else(|| "no".to_owned(), |id| id.to_string());
        self.set(if audio { "aid" } else { "sid" }, &id);
    }

    /// Upscaling or other picture shaders, used from the next frame on. `heavy` ones take a good part of the
    /// graphics card's time.
    pub fn shaders(&self, files: &[PathBuf], heavy: bool) {
        *self.shader_files.borrow_mut() = files.to_vec();
        self.has_shaders.set(heavy);
        self.any_shaders.set(!files.is_empty());
        self.use_shaders();
    }

    fn use_shaders(&self) {
        let separator = if cfg!(windows) { ";" } else { ":" };
        let (files, words) = (self.shader_files.borrow(), self.words.borrow());
        let mut filler = self.filler.borrow_mut();
        // It comes last, as others would take its marks for see-through parts of the picture.
        let all = files.iter().chain(words.iter().filter(|_| filler.is_some()));
        let all: Vec<_> = all.map(|file| file.to_string_lossy()).collect();
        self.set("glsl-shaders", &all.join(separator));
        self.frame_times.borrow_mut().clear();
        if let Some(filler) = &mut *filler {
            filler.rest();
        }
    }

    /// Stretches the picture as finely as the graphics card can in time, or as mpv does by itself. Called again
    /// and again while a video plays. `frame` is the time for each picture in milliseconds.
    pub fn scale_finely(&self, on: bool, frame: f64) {
        if self.software.get() {
            return;
        }
        let now = self.scaling.get();
        // The upscaler's models take most of the time that is measured then, and look after it themselves.
        let next = match (now, self.frame_time()) {
            _ if !on => None,
            (None, _) => Some(Scaling::default()),
            (Some(now), Some(spent)) if !self.has_shaders.get() => {
                Some(now.next(spent, frame, self.stepped_back.get()))
            }
            (now, _) => now,
        };
        if next == now {
            return;
        }
        self.stepped_back.set(self.stepped_back.get() || (next.is_some() && next < now));
        self.scaling.set(next);
        self.frame_times.borrow_mut().clear();
        match next {
            Some(scaling) => scaling.options().iter().for_each(|(name, value)| self.set(name, value)),
            None => Scaling::default().options().iter().for_each(|(name, _)| self.reset(name)),
        }
    }

    /// Gives an option the value mpv has by itself.
    fn reset(&self, name: &str) {
        if let Some(value) = self.get(&format!("option-info/{name}/default-value")) {
            self.set(name, &value);
        }
    }

    /// Whether the graphics card refused a shader since this was last asked.
    pub fn shaders_failed(&mut self) -> bool {
        std::mem::take(&mut self.shaders_failed)
    }

    /// Picture shaders need frames they can read. Some systems decode straight to finished RGB.
    pub fn copy_frames(&self, copy: bool) {
        let how = if copy { "auto-copy-safe" } else { "auto-safe" };
        self.set("hwdec", if self.processor { "no" } else { how });
    }

    /// Lets the processor decode, or the graphics card again. It works while a video plays, too.
    pub fn use_processor(&mut self, processor: bool) {
        if self.processor != processor {
            self.processor = processor;
            self.copy_frames(self.has_shaders.get());
        }
    }

    /// Whether the video that failed could be read.
    pub fn was_readable(&self) -> bool {
        self.readable
    }

    /// What it takes to decode this video, such as "hevc 2160". Empty without a picture.
    pub fn kind(&self) -> String {
        let height = self.number("current-tracks/video/demux-h");
        self.get("current-tracks/video/codec").map(|codec| format!("{codec} {height}")).unwrap_or_default()
    }

    /// What of this video mpv couldn't open: its picture and its sound. Covers of music don't count.
    pub fn lost(&self) -> (bool, bool) {
        if self.cast.is_some() {
            return (false, false);
        }
        let tracks: Value =
            self.get("track-list").and_then(|json| serde_json::from_str(&json).ok()).unwrap_or_default();
        let is = |track: &Value, name: &str| track.get(name).and_then(Value::as_bool) == Some(true);
        let of = |kind: &str| {
            let real = |track: &&Value| {
                track.get("type").and_then(Value::as_str) == Some(kind) && !is(track, "albumart") && !is(track, "image")
            };
            tracks.as_array().into_iter().flatten().filter(real).map(|track| is(track, "selected")).collect::<Vec<_>>()
        };
        let sound = of("audio");
        (!of("video").is_empty() && self.number("video-params/w") == 0.0, !sound.is_empty() && !sound.contains(&true))
    }

    /// The playing video and the space it is shown in, once both are known.
    pub fn picture(&self) -> Option<Picture> {
        let picture = Picture {
            width: self.number("video-params/w"),
            height: self.number("video-params/h"),
            frame_rate: self.number("container-fps"),
            pictures: self.pictures(),
            hdr: matches!(self.get("video-params/gamma").as_deref(), Some("pq" | "hlg")),
            view_width: self.number("osd-width"),
            view_height: self.number("osd-height"),
        };
        (picture.width > 0.0 && picture.height > 0.0 && picture.view_width > 0.0).then_some(picture)
    }

    /// What the graphics card spends on one new frame, in milliseconds. `None` without shaders,
    /// and until enough frames were drawn with the current ones.
    pub fn frame_time(&self) -> Option<f64> {
        let mut times: Vec<f64> = self.frame_times.borrow().iter().copied().collect();
        times.sort_by(f64::total_cmp);
        // The middle one, because the first frame also prepares the shaders.
        (times.len() == TIMED_FRAMES).then(|| times[TIMED_FRAMES / 2])
    }

    /// Bytes that arrive each second.
    pub fn line_speed(&self) -> f64 {
        self.number("cache-speed")
    }

    pub fn state(&mut self) -> State {
        self.read_events();
        if let Some(cast) = &self.cast {
            self.failed = None;
            return cast.state();
        }
        self.follow_output();
        let position = self.number("time-pos");
        let duration = self.number("duration");
        self.started |= duration > 0.0 || position > 0.0;
        State {
            position,
            duration,
            buffered: position + self.number("demuxer-cache-duration"),
            paused: self.get("pause").as_deref() == Some("yes"),
            waiting: self.failed.is_none() && (!self.started || self.get("paused-for-cache").as_deref() == Some("yes")),
            ended: self.started && self.get("eof-reached").as_deref() == Some("yes"),
            error: self.failed.clone(),
            // The app draws mpv's controls itself, so nothing is asked from here.
            ..State::default()
        }
    }

    pub fn tracks(&self) -> Vec<Track> {
        if let Some(cast) = &self.cast {
            return cast.tracks();
        }
        let tracks: Value =
            self.get("track-list").and_then(|json| serde_json::from_str(&json).ok()).unwrap_or_default();
        let text = |track: &Value, name: &str| track.get(name).and_then(Value::as_str).map(str::to_owned);
        tracks
            .as_array()
            .into_iter()
            .flatten()
            .filter_map(|track| {
                let audio = match track.get("type")?.as_str()? {
                    "audio" => true,
                    "sub" => false,
                    _ => return None,
                };
                let channels = track.get("demux-channel-count").and_then(Value::as_i64).filter(|_| audio);
                let channels = channels.map(|count| match count {
                    1 => "Mono".to_owned(),
                    2 => "Stereo".to_owned(),
                    6 => "5.1".to_owned(),
                    8 => "7.1".to_owned(),
                    count => format!("{count} channels"),
                });
                let file = text(track, "external-filename");
                let own = self.own_file.borrow();
                let own = own.as_ref().filter(|(own, ..)| file.as_deref().is_some_and(|file| *own == *file));
                let title = own.map(|(_, name, _)| name.clone()).or_else(|| text(track, "title"));
                let code = own.map(|(.., code)| code.clone()).or_else(|| text(track, "lang")).unwrap_or_default();
                let spoken = (!code.is_empty()).then(|| language_name(&code));
                let name = title.clone().unwrap_or_default().to_lowercase();
                let marked = track.get("forced").and_then(Value::as_bool) == Some(true);
                let part = ["forced", "sign", "song", "commentary"].iter().any(|word| name.contains(word));
                let codec = text(track, "codec").unwrap_or_default();
                let picture = ["pgs", "dvd", "dvb", "xsub", "vobsub"].iter().any(|kind| codec.contains(kind));
                let parts: Vec<String> = [spoken, title, channels].into_iter().flatten().collect();
                let id = track.get("id")?.as_i64()?;
                Some(Track {
                    id,
                    audio,
                    title: if parts.is_empty() { format!("Track {id}") } else { parts.join(" · ") },
                    language: code,
                    forced: marked,
                    // A second track, at the top or only read for its translation, isn't the chosen one.
                    selected: track.get("selected").and_then(Value::as_bool) == Some(true)
                        && track.get("main-selection").and_then(Value::as_i64).unwrap_or(0) == 0,
                    file,
                    whole: !marked && !part && !picture,
                })
            })
            .collect()
    }

    pub fn chapters(&self) -> Vec<Chapter> {
        if let Some(cast) = &self.cast {
            return cast.chapters();
        }
        let chapters: Value =
            self.get("chapter-list").and_then(|json| serde_json::from_str(&json).ok()).unwrap_or_default();
        chapters
            .as_array()
            .into_iter()
            .flatten()
            .map(|chapter| Chapter {
                title: chapter.get("title").and_then(Value::as_str).unwrap_or_default().to_owned(),
                start: chapter.get("time").and_then(Value::as_f64).unwrap_or_default(),
            })
            .collect()
    }

    fn read_events(&mut self) {
        loop {
            // SAFETY: the event stays valid until the next call.
            let (id, end, reply, shader) = unsafe {
                let event = &*(self.api.mpv_wait_event)(self.handle, 0.0);
                let end = (event.id == EVENT_END_FILE && !event.data.is_null()).then(|| {
                    let end = &*event.data.cast::<EndFile>();
                    (end.reason, end.error)
                });
                let shader = event.id == EVENT_LOG && !event.data.is_null() && {
                    let line = &*event.data.cast::<LogLine>();
                    CStr::from_ptr(line.prefix).to_bytes() == b"libmpv_render"
                        && CStr::from_ptr(line.text).to_string_lossy().contains("shader")
                };
                (event.id, end, (event.id == EVENT_REPLY).then_some(event.userdata), shader)
            };
            self.piece_saved |= reply == Some(PIECE);
            if id == EVENT_NONE {
                return;
            }
            if id == EVENT_PROPERTY {
                self.output_changed();
            }
            self.shaders_failed |= shader && self.any_shaders.get();
            if let Some((END_ERROR, error)) = end {
                self.failed = Some(match error {
                    // mpv only calls it "something happened", mostly when nothing can decode the picture.
                    GENERIC => "It can't be decoded here.".to_owned(),
                    _ => self.error_text(error),
                });
                self.readable = !UNREADABLE.contains(&error);
            }
        }
    }

    fn error_text(&self, error: c_int) -> String {
        // SAFETY: mpv returns a static string for every code.
        unsafe { CStr::from_ptr((self.api.mpv_error_string)(error)) }.to_string_lossy().into_owned()
    }

    fn number(&self, name: &str) -> f64 {
        self.get(name).and_then(|value| value.parse().ok()).unwrap_or_default()
    }

    fn get(&self, name: &str) -> Option<String> {
        // SAFETY: the handle is valid, and the result is copied before mpv frees it.
        unsafe {
            let value = (self.api.mpv_get_property_string)(self.handle, c(name).as_ptr());
            if value.is_null() {
                return None;
            }
            let text = CStr::from_ptr(value).to_string_lossy().into_owned();
            (self.api.mpv_free)(value.cast());
            Some(text)
        }
    }

    fn set(&self, name: &str, value: &str) {
        // SAFETY: the handle is valid and both strings end with a zero.
        unsafe { (self.api.mpv_set_property_string)(self.handle, c(name).as_ptr(), c(value).as_ptr()) };
    }

    /// Without interrupting anything when it is set already.
    fn set_once(&self, name: &str, value: &str) {
        let now = self.get(name);
        let same = match (now.as_deref().map(str::parse::<f64>), value.parse::<f64>()) {
            (Some(Ok(now)), Ok(value)) => (now - value).abs() < 0.0005,
            _ => now.as_deref() == Some(value),
        };
        if !same {
            self.set(name, value);
        }
    }

    fn command(&self, words: &[&str]) {
        self.ask(0, words);
    }

    /// A command whose end is reported with `answer`, unless that is 0.
    fn ask(&self, answer: u64, words: &[&str]) {
        let words: Vec<CString> = words.iter().map(|word| c(word)).collect();
        let mut pointers: Vec<*const c_char> = words.iter().map(|word| word.as_ptr()).collect();
        pointers.push(null_mut());
        // SAFETY: mpv copies the words before it returns.
        unsafe { (self.api.mpv_command_async)(self.handle, answer, pointers.as_ptr()) };
    }
}

impl Drop for Player {
    fn drop(&mut self) {
        self.detach();
        // SAFETY: created by `new` and destroyed once, after its render context.
        unsafe { (self.api.mpv_terminate_destroy)(self.handle) };
    }
}

/// When a frame is due, in seconds of the clock that says `now` in microseconds. mpv gives it in nanoseconds since 0.37,
/// and in microseconds before.
fn due(target: i64, now: i64) -> f64 {
    let near = |time: i64| (time - now).abs();
    let time = if near(target / 1000) < near(target) { target / 1000 } else { target };
    // A frame without a time of its own is due at once.
    if near(time) > 2_000_000 { now as f64 / 1e6 } else { time as f64 / 1e6 }
}

/// The filters for the sound, as mpv's `af`. Each comes with FFmpeg.
/// Packs three channels or more as AC-3 5.1, which is what an optical cable and the oldest receivers take.
const DOLBY_DIGITAL: &str = "lavcac3enc=tospdif=yes:bitrate=640:minch=3";

fn sound_filters(settings: &Settings) -> String {
    // About -16 LUFS, as `LoudnessLeveler.kt` on Android TV: at most 12 dB louder, and room noise stays. It looks
    // 1.4 seconds ahead, which mpv makes up for.
    let even = "lavfi=[dynaudnorm=f=250:g=11:r=0.12:p=0.89:m=4:t=0.004]";
    // Lifts quiet voices and holds loud scenes back.
    let night = "lavfi=[acompressor=threshold=0.06:ratio=5:attack=8:release=260:makeup=3.2,alimiter=limit=0.9]";
    let wanted = [(settings.even_volume, even), (settings.night_mode, night)];
    let filters: Vec<&str> = wanted.into_iter().filter_map(|(on, filter)| on.then_some(filter)).collect();
    filters.join(",")
}

pub fn language_name(code: &str) -> String {
    crate::settings::LANGUAGES
        .iter()
        .find(|(_, codes)| codes.split(',').any(|known| known.eq_ignore_ascii_case(code)))
        .map_or_else(|| code.to_uppercase(), |(name, _)| (*name).to_owned())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    #[ignore = "needs libmpv"]
    fn a_file_becomes_plain_sound() {
        let folder = tempfile::tempdir().unwrap();
        let file = folder.path().join("sound.wav");
        // One second of silence: 8000 samples of 16 bits each second, one channel.
        let mut wav =
            b"RIFF\xA4\x3E\0\0WAVEfmt \x10\0\0\0\x01\0\x01\0\x40\x1F\0\0\x80\x3E\0\0\x02\0\x10\0data\x80\x3E\0\0"
                .to_vec();
        wav.resize(44 + 16_000, 0);
        std::fs::write(&file, wav).unwrap();
        let sound = sound_of(&file, 16_000).unwrap();
        assert!((15_000..17_500).contains(&sound.len()), "{} samples", sound.len());
    }

    /// Needs PulseAudio with the outputs `two` and `six`, named after their channels, and `two` as the default.
    #[test]
    #[ignore = "needs libmpv and a sound server"]
    fn surround_follows_the_output() {
        let folder = tempfile::tempdir().unwrap();
        let file = folder.path().join("sound.wav");
        // Half a minute of silence: 48000 samples of 16 bits each second, eight channels.
        let size = 48_000 * 16 * 30_u32;
        let mut wav = b"RIFF\0\0\0\0WAVEfmt \x10\0\0\0\x01\0\x08\0".to_vec();
        for number in [48_000, 48_000 * 16] {
            wav.extend(u32::to_le_bytes(number));
        }
        wav.extend(b"\x10\0\x10\0data");
        wav.extend(size.to_le_bytes());
        wav.resize(44 + size as usize, 0);
        std::fs::write(&file, wav).unwrap();
        let mut player = Player::for_sound().unwrap();
        player.play(&PlayRequest { url: file.to_string_lossy().into_owned(), ..PlayRequest::default() });
        let mut reaches = |mix: Mix, channels: f64| {
            let began = Instant::now();
            while player.output.mix.get() != mix || player.number("audio-out-params/channel-count") != channels {
                assert!(began.elapsed() < Duration::from_secs(10), "not {mix:?}: {:?}", player.facts());
                player.state();
                std::thread::sleep(Duration::from_millis(20));
            }
        };
        let pactl =
            |words: &[&str]| assert!(std::process::Command::new("pactl").args(words).status().unwrap().success());
        reaches(Mix::Stereo, 2.0);
        // Another output is chosen, and the sound goes there.
        pactl(&["set-default-sink", "six"]);
        reaches(Mix::Surround, 6.0);
        pactl(&["set-default-sink", "two"]);
        reaches(Mix::Stereo, 2.0);
    }

    #[test]
    fn frames_are_due_by_either_clock() {
        assert_eq!(due(5_040_000, 5_000_000), 5.04);
        assert_eq!(due(5_040_000_000, 5_000_000), 5.04);
        assert_eq!(due(0, 5_000_000), 5.0);
    }

    #[test]
    fn the_volume_is_evened_out_before_night_mode_works_on_it() {
        let with =
            |even_volume, night_mode| sound_filters(&Settings { even_volume, night_mode, ..Settings::default() });
        assert_eq!(with(false, false), "");
        assert!(with(true, false).starts_with("lavfi=[dynaudnorm"));
        assert!(with(false, true).starts_with("lavfi=[acompressor"));
        assert_eq!(with(true, true), format!("{},{}", with(true, false), with(false, true)));
    }
}
