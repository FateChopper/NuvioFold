//! A page of one of the sites inside the app's window, on Windows and Mac. It is the web view that the system brings.

use std::cell::{Cell, RefCell};
use std::path::PathBuf;
use std::rc::Rc;
use std::time::{Duration, Instant};

use raw_window_handle::{HandleError, HasWindowHandle, RawWindowHandle, WindowHandle};
use slint::ComponentHandle;
use wry::dpi::{PhysicalPosition, PhysicalSize};
use wry::{NewWindowResponse, PageLoadEvent, PermissionResponse, Rect, WebContext, WebView, WebViewBuilder};

use super::{Link, Site, kept};
use crate::Screen;
use crate::app::{App, post, with};
use crate::input::{Press, step};
use crate::playback::open_outside;

/// The height of the bar above the page and the edge around it, in design units, as in `site.slint`.
const BAR: f32 = 56.0;
const EDGE: f32 = 8.0;
/// A page can ask for new windows by itself. Only so often does one open the browser.
const APART: Duration = Duration::from_secs(2);
/// Tells the app when a video wants the whole window, and when Escape should lead out of the page.
const SCRIPT: &str = r#"(() => {
  const tell = (word) => window.ipc && window.ipc.postMessage(word);
  document.addEventListener("fullscreenchange", () => tell(document.fullscreenElement ? "whole" : "part"));
  window.addEventListener("keydown", (event) => {
    const at = event.target;
    const types = at && (at.isContentEditable || /^(INPUT|TEXTAREA|SELECT)$/.test(at.tagName));
    if (event.key === "Escape" && !event.defaultPrevented && !document.fullscreenElement && !types) tell("bar");
  });
})();"#;

#[derive(Default)]
pub struct Window {
    open: Option<Open>,
    turn: u64,
}

struct Open {
    site: Site,
    url: String,
    title: String,
    // Let go of before what it was made with.
    view: Option<WebView>,
    _context: Option<WebContext>,
    /// A video fills the window. It says whether the window filled the screen before.
    whole: Option<bool>,
}

/// The app's window, for the web view to stand in.
struct Host(RawWindowHandle);

impl HasWindowHandle for Host {
    fn window_handle(&self) -> Result<WindowHandle<'_>, HandleError> {
        // SAFETY: the web view is made on the event loop's thread, and the app's window lives as long as that runs.
        Ok(unsafe { WindowHandle::borrow_raw(self.0) })
    }
}

/// What it takes to make a page, read while the app is at hand.
struct Start {
    host: Host,
    site: Site,
    url: String,
    place: Rect,
    data: PathBuf,
    #[cfg(target_os = "macos")]
    profile: i64,
}

impl App {
    pub fn show_site(&mut self, site: Site, url: &str) {
        self.site.open = Some(Open {
            site,
            url: url.to_owned(),
            title: site.name().to_owned(),
            view: None,
            _context: None,
            whole: None,
        });
        if self.screen != Screen::Site {
            let open = self.site.open.take();
            self.leave_a_step();
            self.open(Screen::Site);
            self.site.open = open;
        }
        self.start_site();
        self.show_focus();
    }

    fn start_site(&mut self) {
        self.site.turn += 1;
        let turn = self.site.turn;
        let Some(open) = &self.site.open else { return };
        let note = format!("Opening {}…", open.site.name());
        self.ui(|ui| {
            ui.set_site_note(note.into());
            ui.set_site_whole(false);
        });
        self.tell_site();
        // Windows handles other events while it makes the web view, so the app must not be in use then.
        slint::Timer::single_shot(Duration::from_millis(30), move || {
            let Some(start) = with(|app| app.site_start(turn)) else { return };
            let made = make(start, turn);
            with(|app| app.site_made(turn, made));
        });
    }

    fn site_start(&self, turn: u64) -> Option<Start> {
        let open = self.site.open.as_ref().filter(|_| self.site.turn == turn)?;
        let host = Host(handle(&self.window.upgrade()?)?);
        let profile = self.account.number();
        Some(Start {
            host,
            site: open.site,
            url: open.url.clone(),
            place: self.site_place()?,
            data: self.data_folder.join("sites").join(profile.to_string()),
            #[cfg(target_os = "macos")]
            profile,
        })
    }

    fn site_made(&mut self, turn: u64, made: wry::Result<(WebView, WebContext)>) {
        // Someone may have left meanwhile. The page is dropped then.
        let Some(open) = self.site.open.as_mut().filter(|_| self.site.turn == turn) else { return };
        match made {
            Ok((view, context)) => {
                (open.view, open._context) = (Some(view), Some(context));
                self.place_site();
            }
            Err(error) => {
                eprintln!("The page doesn't open: {error}");
                let missing = cfg!(windows) && wry::webview_version().is_err();
                let note = if missing {
                    "Windows shows these pages with Microsoft Edge WebView2, which is missing here. Open the page in your browser instead."
                } else {
                    "The page doesn't open here. Open it in your browser instead."
                };
                self.ui(|ui| ui.set_site_note(note.into()));
                (self.zone, self.col) = (0, 4);
                self.show_focus();
            }
        }
    }

    /// Where the page stands in the window.
    fn site_place(&self) -> Option<Rect> {
        let window = self.window.upgrade()?;
        let size = window.window().size();
        let unit = self.ui(|ui| ui.get_u())? * window.window().scale_factor();
        let whole = self.site.open.as_ref().is_some_and(|open| open.whole.is_some());
        let (bar, edge) = if whole { (0.0, 0.0) } else { (BAR * unit, EDGE * unit) };
        let wide = (size.width as f32 - 2.0 * edge).max(1.0).round() as u32;
        let high = (size.height as f32 - bar - edge).max(1.0).round() as u32;
        Some(Rect {
            position: PhysicalPosition::new(edge.round() as i32, bar.round() as i32).into(),
            size: PhysicalSize::new(wide, high).into(),
        })
    }

    pub fn place_site(&self) {
        let view = self.site.open.as_ref().and_then(|open| open.view.as_ref());
        if let (Some(view), Some(place)) = (view, self.site_place()) {
            let _ = view.set_bounds(place);
        }
    }

    /// Lets go of the page, which ends its sound too.
    pub fn end_site(&mut self) {
        self.site.turn += 1;
        if self.site.open.take().and_then(|open| open.whole) == Some(false) {
            self.set_fullscreen(false);
        }
    }

    /// The address that is open. The sites change it without loading a page.
    fn site_link(&mut self) -> Option<Link> {
        let open = self.site.open.as_mut()?;
        if let Some(url) = open.view.as_ref().and_then(|view| view.url().ok())
            && Site::of(&url).is_some()
        {
            open.url = url;
        }
        kept(open.site, &open.url, &open.title)
    }

    fn tell_site(&mut self) {
        let link = self.site_link();
        let Some(open) = &self.site.open else { return };
        let title = match open.site.title(&open.title) {
            title if title.is_empty() => open.site.name().to_owned(),
            title => title,
        };
        let saved = link.as_ref().is_some_and(|link| self.music.kept.has_site(link));
        self.ui(|ui| {
            ui.set_site_title(title.into());
            ui.set_site_can_save(link.is_some());
            ui.set_site_saved(saved);
        });
    }

    fn site_told(&mut self, turn: u64, word: &str) {
        if self.site.turn != turn {
            return;
        }
        let Some(open) = &mut self.site.open else { return };
        match word {
            // A Mac gives such a video a window of its own.
            "whole" if cfg!(windows) && open.whole.is_none() => {
                let before = self.window.upgrade().is_some_and(|window| window.get_full());
                open.whole = Some(before);
                self.ui(|ui| ui.set_site_whole(true));
                self.set_fullscreen(true);
                self.place_site();
            }
            "part" => {
                if let Some(before) = open.whole.take() {
                    self.ui(|ui| ui.set_site_whole(false));
                    if !before {
                        self.set_fullscreen(false);
                    }
                    self.place_site();
                }
            }
            "bar" => {
                if let Some(view) = &open.view {
                    let _ = view.focus_parent();
                }
                self.by_keys(true);
                (self.zone, self.col) = (0, 0);
                self.show_focus();
            }
            _ => {}
        }
    }

    pub fn site_press(&mut self, press: Press) {
        match press {
            Press::Back => return self.step_back(),
            Press::Left | Press::Right => drop(step(&mut self.col, press == Press::Right, 5)),
            Press::Down => {
                if let Some(view) = self.site.open.as_ref().and_then(|open| open.view.as_ref()) {
                    let _ = view.focus();
                }
            }
            Press::Ok => return self.site_click(self.col),
            Press::Up => {}
        }
        self.show_focus();
    }

    /// The buttons of the bar, from the left.
    pub fn site_click(&mut self, button: usize) {
        self.col = button;
        let link = self.site_link();
        let Some(open) = &self.site.open else { return };
        match (button, &open.view) {
            (0, _) => return self.step_back(),
            (1, Some(view)) => drop(view.evaluate_script("history.back()")),
            (2, Some(view)) => drop(view.reload()),
            // The page didn't open, so it is tried again.
            (2, None) => self.start_site(),
            (3, _) => match link {
                Some(link) => {
                    self.toggle_site(&link);
                    self.tell_site();
                }
                None => return self.toast("Open a video or a channel to save it"),
            },
            (4, _) => {
                let url = open.url.clone();
                open_outside(&url);
                return self.step_back();
            }
            _ => {}
        }
        self.show_focus();
    }
}

fn make(start: Start, turn: u64) -> wry::Result<(WebView, WebContext)> {
    let site = start.site;
    let _ = std::fs::create_dir_all(&start.data);
    let mut context = WebContext::new(Some(start.data));
    let left = Rc::new(Cell::new(None::<Instant>));
    let leave = Rc::new(move |url: &str| {
        if left.get().is_none_or(|before| before.elapsed() > APART) {
            left.set(Some(Instant::now()));
            open_outside(url);
        }
    });
    let away = leave.clone();
    // The latest address of the site itself.
    let last = RefCell::new(start.url.clone());
    let builder = WebViewBuilder::new_with_web_context(&mut context)
        .with_url(&start.url)
        .with_bounds(start.place)
        .with_focused(true)
        .with_devtools(false)
        .with_back_forward_navigation_gestures(true)
        .with_initialization_script_for_main_only(SCRIPT, true)
        // These sites need neither a camera nor where someone is.
        .with_permission_handler(|_| PermissionResponse::Deny)
        .with_download_started_handler(|_, _| false)
        .with_ipc_handler(move |request| {
            let word: String = request.body().chars().take(8).collect();
            post(move |app| app.site_told(turn, &word));
        })
        // On a Mac this is also asked for what stands inside a page, so there `page_begins` looks after it.
        .with_navigation_handler(move |url| {
            if cfg!(target_os = "macos") || site.stays(&url) || url == "about:blank" {
                return true;
            }
            away(&url);
            false
        })
        .with_new_window_req_handler(move |url, _| {
            if site.stays(&url) {
                post(move |app| app.site_goes(turn, &url));
            } else {
                leave(&url);
            }
            NewWindowResponse::Deny
        })
        .with_document_title_changed_handler(move |title| {
            post(move |app| {
                if let Some(open) = app.site.open.as_mut().filter(|_| app.site.turn == turn) {
                    open.title = title;
                    app.tell_site();
                }
            });
        })
        .with_on_page_load_handler(move |event, url| {
            if site.stays(&url) {
                *last.borrow_mut() = url;
            } else if cfg!(target_os = "macos") && url.starts_with("http") {
                let back = last.borrow().clone();
                open_outside(&url);
                post(move |app| app.site_goes(turn, &back));
            }
            if matches!(event, PageLoadEvent::Finished) {
                post(move |app| {
                    if app.site.turn == turn {
                        app.ui(|ui| ui.set_site_note("".into()));
                        app.tell_site();
                    }
                });
            }
        });
    #[cfg(target_os = "macos")]
    let builder = {
        use wry::WebViewBuilderExtDarwin;
        // Whoever watches has their own sign-ins. Before macOS 14 all share one place.
        let mut place = *b"nuviomax\0\0\0\0\0\0\0\0";
        place[8..].copy_from_slice(&start.profile.to_be_bytes());
        builder.with_data_store_identifier(place)
    };
    let view = builder.build_as_child(&start.host)?;
    Ok((view, context))
}

impl App {
    fn site_goes(&mut self, turn: u64, url: &str) {
        let open = self.site.open.as_ref().filter(|_| self.site.turn == turn);
        if let Some(view) = open.and_then(|open| open.view.as_ref()) {
            let _ = view.load_url(url);
        }
    }
}

fn handle(window: &crate::MainWindow) -> Option<RawWindowHandle> {
    use slint::winit_030::WinitWindowAccessor;
    window.window().with_winit_window(|window| Some(window.window_handle().ok()?.as_raw())).flatten()
}
