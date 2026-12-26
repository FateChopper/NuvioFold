//! Nothing between the viewer and the picture: a window without a frame, and menus that fade away while nobody uses
//! them.

use crate::app::{App, with};
use crate::{Screen, Ui, pace};
use slint::{Timer, TimerMode};
use std::time::{Duration, Instant};

const WINDOW_WAITS: Duration = Duration::from_secs(5);
/// From the sofa it takes longer to look around.
const TV_WAITS: Duration = Duration::from_secs(9);

pub struct Calm {
    beat: Timer,
    stirred: Instant,
    on: bool,
}

impl Default for Calm {
    fn default() -> Self {
        Self { beat: Timer::default(), stirred: Instant::now(), on: false }
    }
}

/// The screens that are worth looking at without their menus.
fn worth_a_look(screen: Screen) -> bool {
    matches!(screen, Screen::Home | Screen::Details | Screen::Song)
}

impl App {
    pub fn watch_for_calm(&self) {
        self.calm.beat.start(TimerMode::Repeated, Duration::from_secs(1), || with(App::calm_beat));
    }

    fn calm_beat(&mut self) {
        if pace::rest_began() {
            #[cfg(all(target_os = "linux", target_env = "gnu"))]
            self.runtime.spawn_blocking(pace::memory::give_back);
        }
        let busy = !self.store.data.settings.immersive
            || !worth_a_look(self.screen)
            || self.dock_focused
            || self.sheet.is_some()
            || self.menu.is_some()
            || self.recap_open
            || self.ui(|ui| ui.get_searching() || ui.get_typing()).unwrap_or(true);
        if busy {
            return self.wake_up();
        }
        let waits = if self.tv { TV_WAITS } else { WINDOW_WAITS };
        if !self.calm.on && self.calm.stirred.elapsed() > waits {
            self.be_calm(true);
        }
    }

    /// Something moved: the mouse, a key or the remote.
    pub fn wake_up(&mut self) {
        self.calm.stirred = Instant::now();
        if self.calm.on {
            self.be_calm(false);
        }
    }

    /// For a finger that comes down. True when it only brought the menus back.
    #[cfg(not(target_os = "android"))]
    pub fn wake_from_touch(&mut self) -> bool {
        let slept = self.calm.on;
        self.wake_up();
        slept
    }

    fn be_calm(&mut self, on: bool) {
        self.calm.on = on;
        self.ui(|ui| ui.set_calm(on));
        #[cfg(not(target_os = "android"))]
        frame::show_pointer(&self.window, !on);
    }

    pub fn apply_immersion(&mut self) {
        let frameless = self.store.data.settings.immersive && !self.tv;
        self.ui(|ui: Ui| {
            ui.set_mac(cfg!(target_os = "macos"));
            ui.set_frameless(frameless);
        });
        self.wake_up();
    }
}

/// The window's own buttons, and moving it without a title bar.
#[cfg(not(target_os = "android"))]
pub mod frame {
    use crate::app::with;
    use crate::{MainWindow, Ui, pace};
    use slint::winit_030::{WinitWindowAccessor, winit::event::WindowEvent};
    use slint::{ComponentHandle, Weak};

    /// Called for everything that happens to the window, before the screens hear of it.
    pub fn happened(event: &WindowEvent) {
        match event {
            WindowEvent::Touch(_) => pace::touched(),
            WindowEvent::Focused(yes) => {
                pace::in_use(*yes);
                if *yes {
                    with(|app| app.keys_again());
                }
            }
            WindowEvent::Occluded(yes) => pace::hidden(*yes),
            // What Windows tells of a window that was put away.
            WindowEvent::Resized(size) => pace::hidden(size.width == 0 || size.height == 0),
            _ => {}
        }
        if matches!(
            event,
            WindowEvent::CursorMoved { .. }
                | WindowEvent::MouseInput { .. }
                | WindowEvent::MouseWheel { .. }
                | WindowEvent::KeyboardInput { .. }
        ) {
            pace::touched();
            with(|app| {
                app.resting.near();
                app.wake_up();
                app.quiet_down();
            });
        }
    }

    pub fn show_pointer(window: &Weak<MainWindow>, shown: bool) {
        if let Some(window) = window.upgrade() {
            window.window().with_winit_window(|window| window.set_cursor_visible(shown));
        }
    }

    pub fn connect(window: &MainWindow) {
        let ui = window.global::<Ui>();
        let weak = window.as_weak();
        ui.on_window_drag(move || {
            // Later, because from here on the system has the mouse.
            let _ = weak.upgrade_in_event_loop(|window| {
                window.window().with_winit_window(|window| window.drag_window());
                let position = slint::LogicalPosition::default();
                let button = slint::platform::PointerEventButton::Left;
                window.window().dispatch_event(slint::platform::WindowEvent::PointerReleased { position, button });
            });
        });
        let weak = window.as_weak();
        ui.on_window_grow(move || {
            let _ = weak.upgrade_in_event_loop(|window| {
                let grown = window.window().is_maximized();
                window.window().set_maximized(!grown);
            });
        });
        let weak = window.as_weak();
        ui.on_window_shrink(move || {
            let _ = weak.upgrade_in_event_loop(|window| window.window().set_minimized(true));
        });
        ui.on_window_full(|| with(|app| app.toggle_fullscreen()));
        let weak = window.as_weak();
        ui.on_window_close(move || {
            let _ = weak.upgrade_in_event_loop(|window| {
                window.window().dispatch_event(slint::platform::WindowEvent::CloseRequested);
            });
        });
    }

    /// A Mac keeps its three round buttons, and they lie on the picture.
    #[cfg(target_os = "macos")]
    pub fn prepare() -> Result<(), slint::PlatformError> {
        use slint::winit_030::winit::platform::macos::WindowAttributesExtMacOS;
        slint::BackendSelector::new()
            .with_winit_window_attributes_hook(|attributes| {
                attributes.with_titlebar_transparent(true).with_title_hidden(true).with_fullsize_content_view(true)
            })
            .select()
    }
}
