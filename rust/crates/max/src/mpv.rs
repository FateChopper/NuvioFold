//! mpv, drawn into the app's own window below the controls.
//!
//! libmpv is opened when the first video plays. A copy shipped with the app is preferred over the
//! system's.

use std::cell::{Cell, RefCell};
use std::collections::VecDeque;
use std::ffi::{CStr, CString, c_char, c_int, c_void};
use std::path::PathBuf;
use std::ptr::null_mut;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::{Duration, Instant};

use anyhow::{Context, Result, bail};
use libloading::Library;
use serde_json::Value;

use crate::boot::gl;
use crate::panels::{Picture as Fitting, Tuning};
use crate::scaling::Scaling;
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
const PARAM_BLOCK: c_int = 12;
const UPDATE_FRAME: u64 = 1;
const EVENT_NONE: c_int = 0;
const EVENT_LOG: c_int = 2;
const EVENT_END_FILE: c_int = 7;
const END_ERROR: c_int = 4;
const GENERIC: c_int = -20;
/// The link doesn't work, or isn't a video.
const UNREADABLE: [c_int; 3] = [-13, -17, -18];

const TIMED_FRAMES: usize = 5;
const TIME_EVERY: Duration = Duration::from_millis(500);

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
    mpv_command_async: fn(Handle, u64, *const *const c_char) -> c_int;
    mpv_wait_event: fn(Handle, f64) -> *mut Event;
    mpv_request_log_messages: fn(Handle, *const c_char) -> c_int;
    mpv_free: fn(*mut c_void);
    mpv_error_string: fn(c_int) -> *const c_char;
    mpv_render_context_create: fn(*mut Render, Handle, *mut Param) -> c_int;
    mpv_render_context_set_update_callback: fn(Render, Option<extern "C" fn(*mut c_void)>, *mut c_void);
    mpv_render_context_update: fn(Render) -> u64;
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
    /// The processor draws, which is too slow for any of the finer scalers.
    software: Cell<bool>,
    scaling: Cell<Option<Scaling>>,
    /// The graphics card was too slow for a finer step.
    stepped_back: Cell<bool>,
    /// What the sound goes through now.
    sound_filters: RefCell<String>,
    sound_only: bool,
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
        let mut library = Err(anyhow::anyhow!("mpv isn't installed"));
        for path in libraries() {
            // SAFETY: libmpv's start-up code has no requirements of its own.
            library = unsafe { Library::new(&path) }.map_err(Into::into);
            if library.is_ok() {
                break;
            }
        }
        // SAFETY: the signatures match mpv/client.h and mpv/render.h, version 2.
        let api = unsafe { Api::read(library.context("The video player (libmpv) can't be opened")?)? };
        // SAFETY: a plain constructor.
        let handle = unsafe { (api.mpv_create)() };
        if handle.is_null() {
            bail!("The video player can't start");
        }
        let player = Self {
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
            software: Cell::new(false),
            scaling: Cell::new(None),
            stepped_back: Cell::new(false),
            sound_filters: RefCell::default(),
            sound_only,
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
        if !self.render.is_null() {
            // SAFETY: created by `attach` and freed once.
            unsafe { (self.api.mpv_render_context_free)(self.render) };
            self.render = null_mut();
        }
    }

    /// Draws the current frame into the window. Its OpenGL context must be current.
    pub fn draw(&self, width: u32, height: u32) {
        if self.render.is_null() {
            return;
        }
        FRAME_DUE.store(false, Ordering::Release);
        if let Some(gl) = &self.gl {
            gl.reset();
        }
        let mut fbo = Fbo { fbo: 0, width: width as c_int, height: height as c_int, format: 0 };
        let (mut flip, mut block): (c_int, c_int) = (1, 0);
        let mut params = [
            Param { kind: PARAM_FBO, data: (&raw mut fbo).cast() },
            Param { kind: PARAM_FLIP, data: (&raw mut flip).cast() },
            Param { kind: PARAM_BLOCK, data: (&raw mut block).cast() },
            Param { kind: 0, data: null_mut() },
        ];
        // SAFETY: the render context is valid and the parameters outlive the call.
        unsafe {
            let new_frame = (self.api.mpv_render_context_update)(self.render) & UPDATE_FRAME != 0;
            // Waiting for the graphics card is the one way to time it that works everywhere, so only
            // a few frames do.
            let asked = self.has_shaders.get() || self.scaling.get().is_some();
            let due = new_frame && asked && self.timed.get().elapsed() > TIME_EVERY;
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

    pub fn play(&mut self, request: &PlayRequest) {
        self.failed = None;
        self.started = false;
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
        self.command(&["loadfile", &request.url, "replace"]);
    }

    /// Adds subtitles from add-ons once the video is open. mpv drops them if added earlier.
    pub fn add_subtitles(&self, request: &PlayRequest) {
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
        self.pending = None;
        self.command(&["stop"]);
        self.started = false;
    }

    pub fn set_paused(&self, paused: bool) {
        self.set("pause", if paused { "yes" } else { "no" });
    }

    pub fn seek(&self, position: f64) {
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
        let volume = (self.number("volume") + by).clamp(0.0, f64::from(most));
        self.set("volume", &volume.to_string());
        volume
    }

    pub fn set_volume(&self, percent: u32) {
        self.set("volume", &percent.to_string());
    }

    /// The song that a radio station plays now, when it says so.
    pub fn now_on_air(&self) -> Option<String> {
        let said = self.get("metadata/by-key/icy-title")?;
        let said = said.trim().trim_matches('-').trim();
        (!said.is_empty()).then(|| said.to_owned())
    }

    pub fn toggle_mute(&self) -> bool {
        let muted = self.get("mute").as_deref() != Some("yes");
        self.set("mute", if muted { "yes" } else { "no" });
        muted
    }

    pub fn set_speed(&self, speed: f64) {
        self.set("speed", &speed.to_string());
    }

    pub fn speed(&self) -> f64 {
        self.number("speed")
    }

    /// Everything the viewer can change while it plays.
    pub fn tune(&self, tuning: &Tuning, settings: &Settings, colour: &str) {
        self.set("panscan", if tuning.picture == Fitting::Fill { "1" } else { "0" });
        self.set("keepaspect", if tuning.picture == Fitting::Stretch { "no" } else { "yes" });
        self.set("secondary-sid", &tuning.top.map_or_else(|| "no".to_owned(), |id| id.to_string()));
        self.set("sub-delay", &format!("{:.2}", tuning.subtitle_delay));
        self.set("audio-delay", &format!("{:.2}", tuning.audio_delay));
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

    pub fn tune_sound(&self, settings: &Settings) {
        // Setting the same filters again would interrupt the sound.
        let filters = sound_filters(settings);
        if *self.sound_filters.borrow() != filters {
            self.set("af", &filters);
            *self.sound_filters.borrow_mut() = filters;
        }
    }

    /// Shows a mix of two frames where one ends and the next begins between two pictures of the screen, which
    /// shows this many each second. Without it some frames of a film stay longer than others.
    pub fn smooth(&self, screen: Option<f64>) {
        let rate = screen.unwrap_or_default();
        for name in ["display-fps-override", "override-display-fps"] {
            self.set(name, &format!("{rate:.3}"));
        }
        self.set("tscale", "oversample");
        self.set("interpolation", if screen.is_some() { "yes" } else { "no" });
        self.set("video-sync", if screen.is_some() { "display-resample" } else { "audio" });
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
        add("Sound channels", text("audio-params/channel-count"));
        add("Loaded ahead", rate("demuxer-cache-duration").map(|seconds| format!("{seconds:.0} seconds")));
        add("Scaling", self.scaling.get().map(|scaling| scaling.name().to_owned()));
        add("Frames left out", text("frame-drop-count"));
        facts
    }

    /// Selects a track, or turns subtitles off with `None`.
    pub fn select(&self, audio: bool, track: Option<i64>) {
        let id = track.map_or_else(|| "no".to_owned(), |id| id.to_string());
        self.set(if audio { "aid" } else { "sid" }, &id);
    }

    /// Upscaling or other picture shaders, used from the next frame on.
    pub fn shaders(&self, files: &[PathBuf]) {
        let separator = if cfg!(windows) { ";" } else { ":" };
        let files: Vec<String> = files.iter().map(|file| file.to_string_lossy().into_owned()).collect();
        self.set("glsl-shaders", &files.join(separator));
        self.has_shaders.set(!files.is_empty());
        self.frame_times.borrow_mut().clear();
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
                let language = text(track, "lang").unwrap_or_default();
                let name = (!language.is_empty()).then(|| language_name(&language));
                let parts: Vec<String> = [name, text(track, "title"), channels].into_iter().flatten().collect();
                let id = track.get("id")?.as_i64()?;
                Some(Track {
                    id,
                    audio,
                    title: if parts.is_empty() { format!("Track {id}") } else { parts.join(" · ") },
                    language,
                    forced: track.get("forced").and_then(Value::as_bool) == Some(true),
                    selected: track.get("selected").and_then(Value::as_bool) == Some(true),
                })
            })
            .collect()
    }

    pub fn chapters(&self) -> Vec<Chapter> {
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
            let (id, end, shader) = unsafe {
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
                (event.id, end, shader)
            };
            if id == EVENT_NONE {
                return;
            }
            self.shaders_failed |= shader && self.has_shaders.get();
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

    fn command(&self, words: &[&str]) {
        let words: Vec<CString> = words.iter().map(|word| c(word)).collect();
        let mut pointers: Vec<*const c_char> = words.iter().map(|word| word.as_ptr()).collect();
        pointers.push(null_mut());
        // SAFETY: mpv copies the words before it returns.
        unsafe { (self.api.mpv_command_async)(self.handle, 0, pointers.as_ptr()) };
    }
}

impl Drop for Player {
    fn drop(&mut self) {
        self.detach();
        // SAFETY: created by `new` and destroyed once, after its render context.
        unsafe { (self.api.mpv_terminate_destroy)(self.handle) };
    }
}

/// The filters for the sound, as mpv's `af`. Each comes with FFmpeg.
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

fn language_name(code: &str) -> String {
    crate::settings::LANGUAGES
        .iter()
        .find(|(_, codes)| codes.split(',').any(|known| known.eq_ignore_ascii_case(code)))
        .map_or_else(|| code.to_uppercase(), |(name, _)| (*name).to_owned())
}

#[cfg(test)]
mod tests {
    use super::*;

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
