//! What is drawn around each of the window's frames, in its own OpenGL context.

use std::path::Path;
use std::time::{Duration, Instant};

use slint::{ComponentHandle, GraphicsAPI, RenderingState};

use crate::app::{App, with};
use crate::boot::Boot;
use crate::{MainWindow, Screen, Ui};

/// Draws the video under the controls and the logo over the start screen, in the window's own OpenGL context.
pub fn connect(window: &MainWindow, data: &Path, tv: bool) {
    let weak = window.as_weak();
    let mut boot = Boot::default();
    let mut light = crate::light::Light::default();
    let mut wallpaper = crate::wallpaper::Wallpaper::new(data, tv);
    let mut loading = crate::loading::Loading::default();
    #[cfg(not(target_os = "android"))]
    let (mut tint, mut range) = (crate::tint::Tint::default(), crate::screen::Range::default());
    #[cfg(not(target_os = "android"))]
    let mut film_glass = crate::film_glass::FilmGlass::default();
    // Says how long the frames take and what they show, for the package checks.
    let mut timed = std::env::var_os("NUVIO_MAX_SMALL").map(|_| (Instant::now(), 0));
    let result = window.window().set_rendering_notifier(move |state, api| {
        let Some(window) = weak.upgrade() else { return };
        if let Some((began, count)) = &mut timed {
            match state {
                RenderingState::BeforeRendering => *began = Instant::now(),
                RenderingState::AfterRendering => {
                    let (took, size) = (began.elapsed().as_millis(), window.window().size());
                    let covered = window.global::<Ui>().get_opening();
                    if *count < 20 || *count % 50 == 0 {
                        eprintln!("frame {count}: {took} ms, {}x{}, loading {covered}", size.width, size.height);
                    }
                    *count += 1;
                }
                _ => {}
            }
        }
        match (&state, api) {
            (RenderingState::AfterRendering, GraphicsAPI::NativeOpenGL { get_proc_address })
                if window.global::<Ui>().get_screen() == Screen::Splash
                    && !window.global::<Ui>().get_reduce_motion() =>
            {
                if boot.draw(&window, *get_proc_address) {
                    slint::Timer::single_shot(Duration::ZERO, || with(App::leave_splash));
                }
            }
            (RenderingState::AfterRendering | RenderingState::RenderingTeardown, _) => boot.end(),
            _ => {}
        }
        match (&state, api) {
            (RenderingState::BeforeRendering, GraphicsAPI::NativeOpenGL { get_proc_address }) => {
                #[cfg(not(target_os = "android"))]
                with(|app| {
                    app.draw_preview(&window, *get_proc_address);
                    app.draw_wall(&window, *get_proc_address);
                });
                wallpaper.before(&window, *get_proc_address);
                light.before(&window, *get_proc_address, wallpaper.texture(&window));
            }
            (RenderingState::AfterRendering, GraphicsAPI::NativeOpenGL { get_proc_address }) => {
                light.after(&window);
                wallpaper.after(&window);
                loading.draw(&window, Some(*get_proc_address));
            }
            (RenderingState::AfterRendering, _) => {
                light.after(&window);
                loading.draw(&window, None);
            }
            (RenderingState::RenderingTeardown, _) => {
                #[cfg(not(target_os = "android"))]
                with(|app| {
                    app.free_preview();
                    app.free_wall();
                });
                light.end(&window);
                wallpaper.end(&window);
                loading.end();
            }
            _ => {}
        }
        #[cfg(not(target_os = "android"))]
        let size = window.window().size();
        #[cfg(not(target_os = "android"))]
        match (&state, api) {
            (RenderingState::BeforeRendering, _) => {
                use slint::winit_030::WinitWindowAccessor;
                let suit = |window: &_| with(|app| range = app.suit_screen(window));
                window.window().with_winit_window(suit);
            }
            (RenderingState::AfterRendering, GraphicsAPI::NativeOpenGL { get_proc_address }) => {
                tint.draw(*get_proc_address, (size.width, size.height), range);
            }
            (RenderingState::RenderingTeardown, _) => tint.end(),
            _ => {}
        }
        #[cfg(not(target_os = "android"))]
        with(|app| {
            let playing = app.screen == Screen::Player;
            let Some(player) = &mut app.player else { return };
            match (&state, api) {
                (RenderingState::BeforeRendering, GraphicsAPI::NativeOpenGL { get_proc_address }) if playing => {
                    match player.attach(*get_proc_address) {
                        // The app's own pace doesn't slow this down.
                        Ok(()) if player.draw(size.width, size.height, *get_proc_address) => {
                            window.window().request_redraw();
                        }
                        Ok(()) => {}
                        Err(error) => eprintln!("{error}"),
                    }
                }
                (RenderingState::RenderingTeardown, _) => player.detach(),
                _ => {}
            }
        });
        // It reads the film's picture, so it follows it.
        #[cfg(not(target_os = "android"))]
        match (&state, api) {
            (RenderingState::BeforeRendering, GraphicsAPI::NativeOpenGL { get_proc_address }) => {
                film_glass.draw(&window, *get_proc_address);
            }
            (RenderingState::RenderingTeardown, _) => film_glass.end(),
            _ => {}
        }
    });
    if let Err(error) = result {
        eprintln!("Video can't be drawn: {error}");
    }
}
