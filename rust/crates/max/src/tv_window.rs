//! The window on Android TV: Slint drawn with OpenGL ES, the same renderer as on desktop.
//!
//! Slint's own Android backend draws with Skia, which has no ready build for the 32-bit systems
//! most Android TV devices still run.

use std::cell::{Cell, RefCell};
use std::error::Error;
use std::ffi::{CStr, CString, c_void};
use std::num::NonZeroU32;
use std::rc::{Rc, Weak};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use android_activity::input::{InputEvent, KeyAction, Keycode, MotionAction};
use android_activity::{AndroidApp, AndroidAppWaker, InputStatus, MainEvent, PollEvent};
use glutin::config::{Config, ConfigTemplateBuilder};
use glutin::context::{ContextApi, ContextAttributesBuilder, PossiblyCurrentContext, Version};
use glutin::display::{Display, DisplayApiPreference};
use glutin::prelude::*;
use glutin::surface::{Surface, SurfaceAttributesBuilder, WindowSurface};
use i_slint_renderer_femtovg::opengl::OpenGLInterface;
use i_slint_renderer_femtovg::{FemtoVGOpenGLRenderer, FemtoVGOpenGLRendererExt, FemtoVGRendererExt};
use raw_window_handle::{AndroidDisplayHandle, AndroidNdkWindowHandle, RawDisplayHandle, RawWindowHandle};
use slint::platform::{EventLoopProxy, Key, Platform, PointerEventButton, Renderer, WindowAdapter, WindowEvent};
use slint::{EventLoopError, LogicalPosition, PhysicalSize, PlatformError, SharedString, Window};

use crate::remote::Remote;

type Failure = Box<dyn Error + Send + Sync>;

struct Screen {
    context: PossiblyCurrentContext,
    surface: Surface<WindowSurface>,
    display: Display,
}

impl Screen {
    fn open(window: &ndk::native_window::NativeWindow) -> Result<Self, Failure> {
        let (width, height) = (window.width().max(1) as u32, window.height().max(1) as u32);
        // SAFETY: Android has one display, which is always there.
        let display =
            unsafe { Display::new(RawDisplayHandle::Android(AndroidDisplayHandle::new()), DisplayApiPreference::Egl)? };
        let template = ConfigTemplateBuilder::new().with_alpha_size(0).with_stencil_size(8).build();
        let better = |best: Config, next: Config| {
            if (next.alpha_size(), next.num_samples()) < (best.alpha_size(), best.num_samples()) { next } else { best }
        };
        // SAFETY: the display was just opened.
        let config = unsafe { display.find_configs(template)? }.reduce(better).ok_or("This TV has no OpenGL ES")?;
        let handle = RawWindowHandle::AndroidNdk(AndroidNdkWindowHandle::new(window.ptr().cast()));
        let versions = [Version::new(3, 0), Version::new(2, 0)];
        let context = versions
            .iter()
            .find_map(|version| {
                let attributes = ContextAttributesBuilder::new()
                    .with_context_api(ContextApi::Gles(Some(*version)))
                    .build(Some(handle));
                // SAFETY: the window lives until Android says it goes away, and the screen is closed then.
                unsafe { display.create_context(&config, &attributes) }.ok()
            })
            .ok_or("OpenGL ES didn't start")?;
        let size = |length| NonZeroU32::new(length).expect("at least 1");
        let attributes = SurfaceAttributesBuilder::<WindowSurface>::new().build(handle, size(width), size(height));
        // SAFETY: as above.
        let surface = unsafe { display.create_window_surface(&config, &attributes)? };
        let context = context.make_current(&surface)?;
        Ok(Self { context, surface, display })
    }
}

// SAFETY: every call goes to EGL for the context this owns.
unsafe impl OpenGLInterface for Screen {
    fn ensure_current(&self) -> Result<(), Failure> {
        if !self.context.is_current() {
            self.context.make_current(&self.surface)?;
        }
        Ok(())
    }

    /// Waits for the TV's next refresh, which paces the animations.
    fn swap_buffers(&self) -> Result<(), Failure> {
        Ok(self.surface.swap_buffers(&self.context)?)
    }

    fn resize(&self, width: NonZeroU32, height: NonZeroU32) -> Result<(), Failure> {
        self.surface.resize(&self.context, width, height);
        Ok(())
    }

    fn get_proc_address(&self, name: &CStr) -> *const c_void {
        self.display.get_proc_address(&CString::from(name))
    }
}

/// Whether OK is down, and whether it was held so long that it meant something else.
#[derive(Clone, Copy, Default, PartialEq)]
enum OkKey {
    #[default]
    Up,
    Down,
    Held,
}

struct TvWindow {
    window: Window,
    renderer: FemtoVGOpenGLRenderer,
    size: Cell<PhysicalSize>,
    open: Cell<bool>,
    dirty: Cell<bool>,
    ok: Cell<OkKey>,
}

impl WindowAdapter for TvWindow {
    fn window(&self) -> &Window {
        &self.window
    }

    fn size(&self) -> PhysicalSize {
        self.size.get()
    }

    fn renderer(&self) -> &dyn Renderer {
        &self.renderer
    }

    fn request_redraw(&self) {
        self.dirty.set(true);
    }
}

impl TvWindow {
    fn new() -> Rc<Self> {
        Rc::new_cyclic(|this: &Weak<Self>| Self {
            window: Window::new(this.clone()),
            renderer: FemtoVGOpenGLRenderer::new_suspended(),
            size: Cell::default(),
            open: Cell::new(false),
            dirty: Cell::new(true),
            ok: Cell::default(),
        })
    }

    fn send(&self, event: WindowEvent) -> Result<(), PlatformError> {
        self.window.dispatch_event_with_result(event).map(drop)
    }

    fn opened(&self, android: &AndroidApp) -> Result<(), PlatformError> {
        let Some(native) = android.native_window() else { return Ok(()) };
        let screen = Screen::open(&native).map_err(|error| PlatformError::Other(error.to_string()))?;
        self.renderer.set_opengl_context(screen)?;
        self.open.set(true);
        self.resized(android)?;
        self.send(WindowEvent::WindowActiveChanged(true))
    }

    fn resized(&self, android: &AndroidApp) -> Result<(), PlatformError> {
        let Some(native) = android.native_window() else { return Ok(()) };
        let size = PhysicalSize::new(native.width().max(1) as u32, native.height().max(1) as u32);
        self.size.set(size);
        self.dirty.set(true);
        self.send(WindowEvent::Resized { size: size.to_logical(1.0) })
    }

    fn closed(&self) -> Result<(), PlatformError> {
        if self.open.replace(false) {
            self.renderer.clear_graphics_context()?;
        }
        Ok(())
    }

    /// OK works when it is let go, because holding it opens a menu.
    fn ok_key(&self, down: bool, repeats: i32) {
        match (down, self.ok.get()) {
            (true, _) if repeats == 0 => self.ok.set(OkKey::Down),
            (true, OkKey::Down) => {
                self.ok.set(OkKey::Held);
                crate::app::with(|app| app.remote(Remote::Hold));
            }
            (false, OkKey::Down) => {
                self.ok.set(OkKey::Up);
                let text = SharedString::from(Key::Return);
                let _ = self.send(WindowEvent::KeyPressed { text: text.clone() });
                let _ = self.send(WindowEvent::KeyReleased { text });
            }
            (false, _) => self.ok.set(OkKey::Up),
            _ => {}
        }
    }

    fn input(&self, event: &InputEvent) -> InputStatus {
        match event {
            InputEvent::KeyEvent(key) => {
                if let Some(remote) = remote_key(key.key_code()) {
                    let first = key.repeat_count() == 0 || matches!(remote, Remote::Page(_) | Remote::Skip(_));
                    if key.action() == KeyAction::Down && first {
                        crate::app::with(|app| app.remote(remote));
                    }
                    return InputStatus::Handled;
                }
                if is_ok(key.key_code()) {
                    self.ok_key(key.action() == KeyAction::Down, key.repeat_count());
                    return InputStatus::Handled;
                }
                let Some(text) = key_text(key.key_code(), key.meta_state().shift_on()) else {
                    return InputStatus::Unhandled;
                };
                let _ = self.send(match key.action() {
                    KeyAction::Down if key.repeat_count() > 0 => WindowEvent::KeyPressRepeated { text },
                    KeyAction::Down => WindowEvent::KeyPressed { text },
                    _ => WindowEvent::KeyReleased { text },
                });
                InputStatus::Handled
            }
            // Remotes that move a pointer, mice and touch screens.
            InputEvent::MotionEvent(motion) => {
                let pointer = motion.pointer_at_index(0);
                let position = LogicalPosition::new(pointer.x(), pointer.y());
                let button = PointerEventButton::Left;
                let _ = self.send(WindowEvent::PointerMoved { position });
                match motion.action() {
                    MotionAction::Down => drop(self.send(WindowEvent::PointerPressed { position, button })),
                    MotionAction::Up => drop(self.send(WindowEvent::PointerReleased { position, button })),
                    MotionAction::Cancel | MotionAction::HoverExit => drop(self.send(WindowEvent::PointerExited)),
                    _ => {}
                }
                InputStatus::Handled
            }
            _ => InputStatus::Unhandled,
        }
    }
}

fn is_ok(code: Keycode) -> bool {
    matches!(code, Keycode::DpadCenter | Keycode::Enter | Keycode::NumpadEnter | Keycode::ButtonA)
}

/// The keys that only some remotes have.
fn remote_key(code: Keycode) -> Option<Remote> {
    Some(match code {
        Keycode::Menu | Keycode::ButtonY => Remote::Hold,
        Keycode::MediaPlayPause | Keycode::MediaPlay | Keycode::ButtonX => Remote::Play,
        Keycode::Search => Remote::Search,
        Keycode::ChannelUp | Keycode::PageUp => Remote::Page(false),
        Keycode::ChannelDown | Keycode::PageDown => Remote::Page(true),
        Keycode::MediaRewind | Keycode::ButtonL1 => Remote::Skip(false),
        Keycode::MediaFastForward | Keycode::ButtonR1 => Remote::Skip(true),
        _ => return None,
    })
}

/// What Slint calls a key. Volume and the like stay with Android.
fn key_text(code: Keycode, shift: bool) -> Option<SharedString> {
    let key = match code {
        Keycode::DpadUp => Key::UpArrow,
        Keycode::DpadDown => Key::DownArrow,
        Keycode::DpadLeft => Key::LeftArrow,
        Keycode::DpadRight => Key::RightArrow,
        Keycode::Back | Keycode::Escape | Keycode::ButtonB => Key::Back,
        Keycode::Del => Key::Backspace,
        _ => return letter(code, shift).map(SharedString::from),
    };
    Some(key.into())
}

fn letter(code: Keycode, shift: bool) -> Option<char> {
    // What links and searches need of a keyboard's upper row.
    let above = match code {
        Keycode::Semicolon => Some(':'),
        Keycode::Slash => Some('?'),
        Keycode::Minus => Some('_'),
        Keycode::Keycode5 => Some('%'),
        Keycode::Keycode7 => Some('&'),
        Keycode::Equals => Some('+'),
        _ => None,
    };
    if shift && above.is_some() {
        return above;
    }
    let code_of = u32::from;
    let from = |first: Keycode, start: char, count: u32| {
        let at = code_of(code).checked_sub(code_of(first)).filter(|at| *at < count)?;
        char::from_u32(start as u32 + at)
    };
    from(Keycode::Keycode0, '0', 10).or_else(|| from(Keycode::A, 'a', 26)).or(match code {
        Keycode::Space => Some(' '),
        Keycode::Period => Some('.'),
        Keycode::Slash => Some('/'),
        Keycode::Minus => Some('-'),
        Keycode::Equals => Some('='),
        _ => None,
    })
}

enum Task {
    Quit,
    Run(Box<dyn FnOnce() + Send>),
}

struct Proxy {
    tasks: Arc<Mutex<Vec<Task>>>,
    waker: AndroidAppWaker,
}

impl Proxy {
    fn push(&self, task: Task) {
        self.tasks.lock().unwrap_or_else(|poisoned| poisoned.into_inner()).push(task);
        self.waker.wake();
    }
}

impl EventLoopProxy for Proxy {
    fn quit_event_loop(&self) -> Result<(), EventLoopError> {
        self.push(Task::Quit);
        Ok(())
    }

    fn invoke_from_event_loop(&self, event: Box<dyn FnOnce() + Send>) -> Result<(), EventLoopError> {
        self.push(Task::Run(event));
        Ok(())
    }
}

struct TvPlatform {
    android: AndroidApp,
    window: Rc<TvWindow>,
    tasks: Arc<Mutex<Vec<Task>>>,
}

pub fn init(android: AndroidApp) -> Result<(), slint::platform::SetPlatformError> {
    slint::platform::set_platform(Box::new(TvPlatform { android, window: TvWindow::new(), tasks: Arc::default() }))
}

impl TvPlatform {
    /// Handles one event. True when the app is over.
    fn handle(&self, event: MainEvent) -> Result<bool, PlatformError> {
        match event {
            MainEvent::InitWindow { .. } => self.window.opened(&self.android)?,
            MainEvent::TerminateWindow { .. } => self.window.closed()?,
            MainEvent::WindowResized { .. } | MainEvent::RedrawNeeded { .. } | MainEvent::ConfigChanged { .. } => {
                self.window.resized(&self.android)?;
            }
            MainEvent::GainedFocus => self.window.send(WindowEvent::WindowActiveChanged(true))?,
            MainEvent::LostFocus => self.window.send(WindowEvent::WindowActiveChanged(false))?,
            MainEvent::Destroy => return Ok(true),
            MainEvent::InputAvailable => {
                if let Ok(mut events) = self.android.input_events_iter() {
                    while events.next(|event| self.window.input(event)) {}
                }
            }
            _ => {}
        }
        Ok(false)
    }
}

impl Platform for TvPlatform {
    fn create_window_adapter(&self) -> Result<Rc<dyn WindowAdapter>, PlatformError> {
        Ok(self.window.clone())
    }

    fn new_event_loop_proxy(&self) -> Option<Box<dyn EventLoopProxy>> {
        Some(Box::new(Proxy { tasks: self.tasks.clone(), waker: self.android.create_waker() }))
    }

    fn run_event_loop(&self) -> Result<(), PlatformError> {
        loop {
            let window = &self.window;
            let drawing = window.open.get() && (window.dirty.get() || window.window.has_active_animations());
            let wait = if drawing { Some(Duration::ZERO) } else { slint::platform::duration_until_next_timer_update() };
            let result = RefCell::new(Ok(false));
            self.android.poll_events(wait, |event| {
                if let PollEvent::Main(event) = event {
                    let handled = self.handle(event);
                    if !matches!(handled, Ok(false)) {
                        *result.borrow_mut() = handled;
                    }
                }
            });
            if result.into_inner()? {
                return Ok(());
            }
            slint::platform::update_timers_and_animations();
            let tasks = std::mem::take(&mut *self.tasks.lock().unwrap_or_else(|poisoned| poisoned.into_inner()));
            for task in tasks {
                match task {
                    Task::Quit => return Ok(()),
                    Task::Run(action) => action(),
                }
            }
            if window.open.get() && (window.dirty.take() || window.window.has_active_animations()) {
                window.renderer.render()?;
            }
        }
    }
}
