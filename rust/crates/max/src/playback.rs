//! Choosing a stream and playing it.

use std::collections::HashSet;
use std::time::{Duration, Instant};

use nuvio_core::streams::Stream;
use slint::platform::Key;
use slint::{ComponentHandle, GraphicsAPI, RenderingState};
use slint::{SharedString, TimerMode};

use crate::app::{App, model, post, texts, with};
use crate::boot::Boot;
use crate::debrid;
use crate::input::{Press, follow};
use crate::intros::{Span, in_credits};
use crate::panels::{Panel, ROWS, Sleep, Tuning, is_credits};
use crate::party;
use crate::player::{Chapter, PlayRequest, Player, State, Subtitle, Track, skip};
use crate::ranking::{self, Facts, Order};
use crate::settings::languages;
use crate::sources;
use crate::store::Progress;
use crate::titles::{Episode, Title};
use crate::together::media_of;
use crate::torrents;
use crate::upscale::is_anime;
use crate::{MainWindow, Screen, StreamRow, Ui};

const HIDE_AFTER: Duration = Duration::from_secs(4);
/// How long choosing by itself waits for slow add-ons.
const PICK_AFTER: Duration = Duration::from_secs(7);
const TOOLS: usize = 12;
/// How many episodes start by themselves before it asks whether someone still watches.
const UNATTENDED: u32 = 3;
/// How long before the end the next episode is offered at least, in seconds.
const OFFER_NEXT: f64 = 40.0;

/// How long the credits take when nothing says so. Those of a film are longer.
fn credits_length(duration: f64, film: bool) -> f64 {
    if film { (duration * 0.025).clamp(OFFER_NEXT, 180.0) } else { OFFER_NEXT }
}

/// The button for a similar film.
pub fn suggest_line(film: &Title) -> String {
    const MOST: usize = 30;
    if film.name.chars().count() <= MOST {
        return format!("Try next: {}", film.name);
    }
    let short: String = film.name.chars().take(MOST - 1).collect();
    format!("Try next: {}…", short.trim_end())
}
#[cfg(not(target_os = "android"))]
const UPSCALE_EVERY: Duration = Duration::from_secs(1);

/// The list of streams for one video.
pub struct Sheet {
    pub episode: Option<Episode>,
    start_over: bool,
    found: Vec<(Stream, Facts)>,
    pending: usize,
    filter: Option<String>,
    filters: Vec<String>,
    order: Order,
    /// Only this many lines, or 0 for all.
    lines: u32,
    /// Typed over the list.
    query: String,
    /// What the list shows, as indexes into `found`.
    shown: Vec<usize>,
    scroll: usize,
    /// Choose without asking: the previous episode's group of streams is preferred when there is one.
    pick: Option<Option<String>>,
    /// Pressed once on a torrent while torrents are off.
    asked_torrent: bool,
    /// Torrents a debrid service was asked about, and the ones it holds.
    checked: HashSet<String>,
    held: HashSet<String>,
    /// Every service answered, so the others aren't held.
    sure: bool,
    /// Keep the chosen stream on this device instead of playing it.
    keep: bool,
    /// Larger files may stop to load on this connection. 0 when that isn't known.
    most_bytes: u64,
}

/// The buttons over the list of streams.
#[derive(Debug, Clone, PartialEq)]
enum Chip {
    Order,
    Quality,
    All,
    From(String),
    Keep,
}

impl Sheet {
    fn chips(&self) -> Vec<Chip> {
        let mut chips = Vec::new();
        if self.found.len() > 1 {
            chips.push(Chip::Order);
        }
        if self.lines > 0 || self.qualities().len() > 1 {
            chips.push(Chip::Quality);
        }
        if self.filters.len() > 1 {
            chips.push(Chip::All);
            chips.extend(self.filters.iter().cloned().map(Chip::From));
        }
        chips.push(Chip::Keep);
        chips
    }

    /// What there is, the sharpest first.
    fn qualities(&self) -> Vec<u32> {
        let mut lines: Vec<u32> = self.found.iter().map(|(_, facts)| facts.lines).filter(|lines| *lines > 0).collect();
        lines.sort_unstable_by(|a, b| b.cmp(a));
        lines.dedup();
        lines
    }

    fn next_quality(&self) -> u32 {
        let all = self.qualities();
        match all.iter().position(|lines| *lines == self.lines) {
            Some(at) => all.get(at + 1).copied().unwrap_or(0),
            None => all.first().copied().unwrap_or(0),
        }
    }

    fn filter(&mut self) {
        let wanted = |(stream, facts): &(Stream, Facts)| {
            self.filter.as_ref().is_none_or(|name| *name == stream.addon_name)
                && (self.lines == 0 || self.lines == facts.lines)
                && ranking::mentions(stream, facts, &self.query)
        };
        self.shown = (0..self.found.len()).filter(|index| wanted(&self.found[*index])).collect();
        if self.order != Order::Best {
            self.order.apply(&mut self.shown, &self.found);
        }
    }
}

#[cfg(not(target_os = "android"))]
impl Playing {
    /// The episode, or the programme of a channel.
    pub fn subtitle(&self) -> &str {
        &self.request.subtitle
    }
}

pub struct Playing {
    pub title: Title,
    pub episode: Option<Episode>,
    /// The same, as a party knows it.
    pub media: crate::party::Media,
    /// Friends may hear of it.
    pub shares: bool,
    pub next: Option<Episode>,
    /// A similar film the viewer hasn't seen, to offer during the credits.
    pub suggestion: Option<Title>,
    group: Option<String>,
    request: PlayRequest,
    pub state: State,
    pub chapters: Vec<Chapter>,
    /// The intro and the credits, as other viewers marked them.
    pub spans: Vec<Span>,
    /// Where the last intro that was skipped by itself ended, so that going back to it still works.
    skipped: Option<f64>,
    pub tracks: Vec<Track>,
    /// Its length is known.
    opened: bool,
    /// Its first picture is there.
    pub started: bool,
    pub panel: Option<Panel>,
    pub track_scroll: usize,
    seek: Option<(f64, Instant)>,
    /// The last key or pointer move, for hiding the controls.
    active: Instant,
    controls: bool,
    saved: Instant,
    volume: Option<(String, Instant)>,
    finished: bool,
    pub tuning: Tuning,
    /// The most bytes that arrived in a second.
    pub fastest: f64,
    /// When the upscaler last looked at the picture.
    #[cfg(not(target_os = "android"))]
    upscaled: Instant,
    #[cfg(not(target_os = "android"))]
    _awake: Option<keepawake::KeepAwake>,
}

/// Such as "1:02:03" or "4:05".
pub fn clock(seconds: f64) -> String {
    let seconds = seconds.max(0.0) as u64;
    let (hours, minutes, seconds) = (seconds / 3600, seconds / 60 % 60, seconds % 60);
    if hours > 0 { format!("{hours}:{minutes:02}:{seconds:02}") } else { format!("{minutes}:{seconds:02}") }
}

/// Such as "1h 5m" or "12m".
pub fn minutes(seconds: f64) -> String {
    let minutes = (seconds.max(0.0) / 60.0).ceil() as u64;
    if minutes >= 60 { format!("{}h {}m", minutes / 60, minutes % 60) } else { format!("{minutes}m") }
}

/// Picture shaders for mpv, such as an upscaler: every `.glsl` file in the app's `shaders` folder, by name.
#[cfg(not(target_os = "android"))]
fn shader_files(data: &std::path::Path) -> Vec<std::path::PathBuf> {
    let mut files: Vec<_> = std::fs::read_dir(data.join("shaders"))
        .into_iter()
        .flatten()
        .filter_map(|entry| Some(entry.ok()?.path()))
        .filter(|path| path.extension().is_some_and(|extension| extension == "glsl"))
        .collect();
    files.sort();
    files
}

/// Draws the video under the controls and the logo over the start screen, in the window's own OpenGL context.
pub fn connect(window: &MainWindow) {
    #[cfg(not(target_os = "android"))]
    {
        let ui = window.global::<Ui>();
        ui.on_seek(|share| with(|app| app.seek_to_share(f64::from(share))));
        ui.on_pointer_moved(|| with(App::show_controls));
    }
    let weak = window.as_weak();
    let mut boot = Boot::default();
    let mut light = crate::light::Light::default();
    let mut loading = crate::loading::Loading::default();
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
                light.before(&window, *get_proc_address);
            }
            (RenderingState::AfterRendering, GraphicsAPI::NativeOpenGL { get_proc_address }) => {
                light.after(&window);
                loading.draw(&window, Some(*get_proc_address));
            }
            (RenderingState::AfterRendering, _) => {
                light.after(&window);
                loading.draw(&window, None);
            }
            (RenderingState::RenderingTeardown, _) => {
                light.end(&window);
                loading.end();
            }
            _ => {}
        }
        #[cfg(not(target_os = "android"))]
        let size = window.window().size();
        #[cfg(not(target_os = "android"))]
        with(|app| {
            let playing = app.screen == Screen::Player;
            let Some(player) = &mut app.player else { return };
            match (state, api) {
                (RenderingState::BeforeRendering, GraphicsAPI::NativeOpenGL { get_proc_address }) if playing => {
                    match player.attach(*get_proc_address) {
                        Ok(()) => player.draw(size.width, size.height),
                        Err(error) => eprintln!("{error}"),
                    }
                }
                (RenderingState::RenderingTeardown, _) => player.detach(),
                _ => {}
            }
        });
    });
    if let Err(error) = result {
        eprintln!("Video can't be drawn: {error}");
    }
}

impl App {
    // The stream list

    /// Plays a film, or the episode to continue with.
    pub fn play_title(&mut self, start_over: bool) {
        let episode = self.details.as_ref().and_then(|details| self.resume_episode(details)).cloned();
        self.open_sheet(episode, start_over);
    }

    pub fn open_sheet(&mut self, episode: Option<Episode>, start_over: bool) {
        let video = episode.as_ref().map_or(&self.title.id, |episode| &episode.id).clone();
        if self.play_kept(&video, start_over) {
            return;
        }
        let pick = self.store.data.settings.auto_pick.then_some(None);
        self.show_streams(episode, start_over, pick);
    }

    /// Plays the best stream, one of `group` if there is one, unless the viewer wants to choose.
    pub fn open_sheet_like(&mut self, episode: Option<Episode>, group: Option<String>) {
        let video = episode.as_ref().map_or(&self.title.id, |episode| &episode.id).clone();
        if !self.play_kept(&video, false) {
            let pick = self.store.data.settings.auto_pick.then_some(group);
            self.show_streams(episode, false, pick);
        }
    }

    /// Shows the streams to keep one of them on this device.
    pub fn open_downloads_sheet(&mut self, episode: Option<Episode>) {
        self.show_streams(episode, false, None);
        self.keep_instead();
    }

    fn keep_instead(&mut self) {
        if let Some(sheet) = &mut self.sheet {
            sheet.keep = !sheet.keep;
            self.show_sheet();
        }
    }

    fn show_streams(&mut self, episode: Option<Episode>, start_over: bool, pick: Option<Option<String>>) {
        self.find_streams(episode, start_over, pick);
        (self.zone, self.row, self.col) = (11, 0, 0);
        self.show_sheet();
        self.show_focus();
    }

    fn find_streams(&mut self, episode: Option<Episode>, start_over: bool, pick: Option<Option<String>>) {
        let kind = self.title.kind.clone();
        let video = episode.as_ref().map_or_else(|| self.title.id.clone(), |episode| episode.id.clone());
        let asked: Vec<_> = self
            .sources
            .iter()
            .filter(|source| source.manifest.supports_resource("stream", &kind, &video))
            .cloned()
            .collect();
        self.sheet_turn += 1;
        let turn = self.sheet_turn;
        self.sheet = Some(Sheet {
            episode,
            start_over,
            found: Vec::new(),
            pending: asked.len(),
            filter: None,
            filters: Vec::new(),
            order: if self.store.data.settings.sort_by_size { Order::Largest } else { Order::Best },
            lines: 0,
            query: String::new(),
            shown: Vec::new(),
            scroll: 0,
            pick: pick.clone(),
            asked_torrent: false,
            checked: HashSet::new(),
            held: HashSet::new(),
            sure: true,
            keep: false,
            most_bytes: 0,
        });
        for source in asked {
            let (client, kind, video) = (self.client.clone(), kind.clone(), video.clone());
            self.spawn(async move {
                let streams = sources::streams(&client, &source, &kind, &video).await.unwrap_or_default();
                post(move |app| app.streams_arrived(turn, streams));
            });
        }
        if pick.is_some() {
            self.spawn(async move {
                tokio::time::sleep(PICK_AFTER).await;
                post(move |app| app.pick_stream(turn, true));
            });
            if self.sheet.as_ref().is_some_and(|sheet| sheet.pending == 0) {
                post(move |app| app.pick_stream(turn, true));
            }
        }
    }

    fn streams_arrived(&mut self, turn: u64, streams: Vec<Stream>) {
        let settings = self.store.data.settings.clone();
        let Some(sheet) = self.sheet.as_mut().filter(|_| self.sheet_turn == turn) else { return };
        // Keep the focus on the stream it is on while better ones arrive around it.
        let focused = (self.zone == 11 && self.row > 0)
            .then(|| sheet.shown.get(self.row).map(|index| sheet.found[*index].0.clone()))
            .flatten();
        sheet.pending = sheet.pending.saturating_sub(1);
        sheet.found.extend(streams.into_iter().filter(playable).map(|stream| {
            let facts = Facts::read(&stream);
            (stream, facts)
        }));
        let accounts = debrid::accounts(&settings);
        if !accounts.is_empty() {
            let hashes = sheet.found.iter().filter_map(|(stream, _)| torrent_hash(stream));
            let new: Vec<String> = hashes.filter(|hash| sheet.checked.insert(hash.clone())).collect();
            if !new.is_empty() {
                sheet.pending += 1;
                let client = self.client.clone();
                self.runtime.spawn(async move {
                    let (held, sure) = debrid::ready(&client, &accounts, &new).await;
                    post(move |app| {
                        if let Some(sheet) = app.sheet.as_mut().filter(|_| app.sheet_turn == turn) {
                            sheet.held.extend(held);
                            sheet.sure &= sure;
                            app.streams_arrived(turn, Vec::new());
                        }
                    });
                });
            }
        }
        for (stream, facts) in &mut sheet.found {
            facts.cached |= torrent_hash(stream).is_some_and(|hash| sheet.held.contains(&hash));
        }
        let most = u64::from(settings.max_size) << 30;
        sheet.found.retain(|(_, facts)| !(settings.hide_poor && facts.poor) && (most == 0 || facts.bytes <= most));
        let speed = if settings.fit_speed { self.store.data.speed } else { 0.0 };
        sheet.most_bytes = ranking::fitting(speed, &self.title.runtime);
        ranking::sort(&mut sheet.found, settings.max_quality, sheet.most_bytes);
        if settings.sort_by_size {
            sheet
                .found
                .sort_by_key(|(stream, facts)| (facts.poor, stream.opens_externally(), std::cmp::Reverse(facts.bytes)));
        }
        let mut names: Vec<String> = Vec::new();
        for (stream, _) in &sheet.found {
            if !names.contains(&stream.addon_name) {
                names.push(stream.addon_name.clone());
            }
        }
        names.sort();
        sheet.filters = names;
        self.filter_sheet();
        if let (Some(focused), Some(sheet)) = (focused, &self.sheet) {
            self.row = sheet.shown.iter().position(|index| sheet.found[*index].0 == focused).unwrap_or(0);
        }
        self.show_sheet();
        self.show_focus();
        self.pick_stream(turn, false);
    }

    fn filter_sheet(&mut self) {
        if let Some(sheet) = &mut self.sheet {
            sheet.filter();
        }
    }

    /// Changes what is typed over the list. False when there is no list to search.
    pub fn sheet_type(&mut self, edit: impl FnOnce(&mut String)) -> bool {
        let Some(sheet) = self.sheet.as_mut().filter(|sheet| sheet.pick.is_none()) else { return false };
        let before = sheet.query.clone();
        edit(&mut sheet.query);
        if sheet.query == before {
            return false;
        }
        sheet.scroll = 0;
        sheet.filter();
        (self.zone, self.row, self.col) = (11, 0, 0);
        self.show_sheet();
        self.show_focus();
        true
    }

    /// Starts the best stream by itself, once every add-on answered or the wait is over.
    fn pick_stream(&mut self, turn: u64, waited: bool) {
        let settings = &self.store.data.settings;
        let torrents = settings.torrents || !settings.real_debrid_key.is_empty();
        let debrid = !debrid::accounts(settings).is_empty();
        let Some(sheet) = self.sheet.as_mut().filter(|sheet| self.sheet_turn == turn && (waited || sheet.pending == 0))
        else {
            return;
        };
        let Some(group) = sheet.pick.clone() else { return };
        let usable = |stream: &Stream, facts: &Facts| {
            !stream.opens_externally() && (torrents || !stream.is_unresolved_torrent() || (debrid && facts.cached))
        };
        let streams =
            sheet.found.iter().filter(|(stream, facts)| usable(stream, facts) && !facts.poor).map(|(stream, _)| stream);
        let best = best(streams, group.as_deref());
        sheet.pick = None;
        match best {
            Some(stream) => self.start(stream),
            None if self.screen == Screen::Player => {
                self.leave_player();
                self.toast("No stream found for the next episode");
            }
            None => self.show_sheet(),
        }
    }

    /// Covers the screen with the title's art and the loading animation.
    fn show_loading(&self, line: String) {
        let settings = &self.store.data.settings;
        let kind = settings.loading.number(&settings.theme);
        let name = &self.title.name;
        self.ui(|ui| {
            ui.set_loading_kind(kind);
            ui.set_loading_name(name.into());
            ui.set_loading_line(line.into());
            ui.set_opening(true);
        });
    }

    fn show_sheet(&mut self) {
        if self.screen != Screen::Details {
            return;
        }
        let Some(sheet) = &self.sheet else {
            self.ui(|ui| ui.set_sheet_open(false));
            return;
        };
        if sheet.pick.is_some() {
            // It starts by itself, so there is nothing to read or choose.
            let line = sheet.episode.as_ref().map(episode_line).unwrap_or_default();
            self.ui(|ui| ui.set_sheet_open(false));
            return self.show_loading(line);
        }
        let title = match &sheet.episode {
            Some(episode) => episode_line(episode),
            None => self.title.name.clone(),
        };
        let title = if sheet.keep { format!("Download {title}") } else { title };
        let settings = &self.store.data.settings;
        let debrid = !debrid::accounts(settings).is_empty();
        let known = debrid && sheet.sure && sheet.pending == 0 && !settings.torrents;
        let can_be_saved = |stream: &Stream, facts: &Facts| known && stream.is_unresolved_torrent() && !facts.cached;
        let rows = sheet.shown.iter().map(|index| {
            let (stream, facts) = &sheet.found[*index];
            let lines = |text: &Option<String>| {
                text.iter()
                    .flat_map(|text| text.lines())
                    .map(str::trim)
                    .filter(|line| !line.is_empty())
                    .map(str::to_owned)
                    .collect::<Vec<_>>()
            };
            let mut tags: Vec<String> = facts.tags.iter().map(|tag| (*tag).to_owned()).collect();
            if can_be_saved(stream, facts) {
                tags.push("Not ready. Save it to your cloud".into());
            } else if stream.is_unresolved_torrent() && !facts.cached {
                tags.push(
                    facts.seeds.map_or_else(|| "Torrent".to_owned(), |seeds| format!("Torrent, {seeds} sharing")),
                );
            } else if facts.cached {
                tags.push("Ready".into());
            } else if stream.opens_externally() {
                tags.push("Opens in your browser".into());
            }
            if sheet.most_bytes > 0 && facts.bytes > sheet.most_bytes {
                tags.push("May stop to load".into());
            }
            let detail = lines(&stream.description).join(" · ");
            StreamRow {
                quality: facts.quality().into(),
                name: lines(&stream.name).join(" · ").into(),
                detail: (if detail.is_empty() { stream.addon_name.clone() } else { detail }).into(),
                tags: tags.join(" · ").into(),
                size: facts.size().into(),
                best: *index == 0 && sheet.order == Order::Best && !facts.poor,
            }
        });
        let note = if !sheet.shown.is_empty() {
            ""
        } else if sheet.pending > 0 {
            "Asking your add-ons…"
        } else if !sheet.found.is_empty() {
            "No stream fits. Choose another quality, or clear the search."
        } else if self
            .sources
            .iter()
            .any(|source| source.manifest.resources.iter().any(|resource| resource.name == "stream"))
        {
            "Your add-ons have no streams for this."
        } else {
            "None of your add-ons bring streams. Add one that does in Add-ons."
        };
        let chips = sheet.chips();
        let filters = chips.iter().map(|chip| match chip {
            Chip::Order => sheet.order.name().to_owned(),
            Chip::Quality if sheet.lines == 0 => "Any quality".to_owned(),
            Chip::Quality => format!("{} only", Facts { lines: sheet.lines, ..Facts::default() }.quality()),
            Chip::All => "All add-ons".to_owned(),
            Chip::From(name) => name.clone(),
            Chip::Keep if sheet.keep => "Play instead".to_owned(),
            Chip::Keep => "Download instead".to_owned(),
        });
        let filters: Vec<String> = filters.collect();
        let at = chips.iter().position(|chip| match (chip, &sheet.filter) {
            (Chip::All, None) => true,
            (Chip::From(name), Some(filter)) => name == filter,
            _ => false,
        });
        let (keep, query, count) = (sheet.keep, sheet.query.clone(), sheet.found.len() as i32);
        let filters = texts(filters.iter().map(String::as_str));
        let (rows, scroll) = (model(rows.collect()), sheet.scroll as i32);
        self.ui(|ui| {
            ui.set_opening(false);
            ui.set_sheet_title(title.into());
            ui.set_streams(rows);
            ui.set_sheet_filters(filters);
            ui.set_sheet_filter(at.map_or(-1, |at| at as i32));
            ui.set_sheet_query(query.into());
            ui.set_sheet_count(count);
            ui.set_sheet_keep(keep);
            ui.set_sheet_note(note.into());
            ui.set_stream_scroll(scroll);
            ui.set_sheet_open(true);
        });
    }

    pub fn close_sheet(&mut self) {
        self.sheet_turn += 1;
        let episode = self.sheet.take().and_then(|sheet| sheet.episode);
        let at = episode.and_then(|episode| self.episodes.iter().position(|known| known.id == episode.id));
        (self.zone, self.row, self.col) = match at {
            Some(index) if self.screen == Screen::Details => (2, 0, index),
            _ => (0, 0, 0),
        };
        if self.zone == 2 {
            self.episode_scroll = follow(self.episode_scroll, self.col, self.fit(72.0, 288.0));
            let scroll = self.episode_scroll as i32;
            self.ui(|ui| ui.set_episode_scroll(scroll));
        }
        self.ui(|ui| {
            ui.set_sheet_open(false);
            ui.set_opening(false);
        });
        self.show_focus();
    }

    pub fn sheet_press(&mut self, press: Press) {
        let Some(sheet) = &mut self.sheet else { return };
        if sheet.pick.is_some() && press != Press::Back {
            // Pressing OK while it still looks shows the list, to choose oneself.
            if press == Press::Ok {
                sheet.pick = None;
                self.show_sheet();
            }
            return;
        }
        let mut asked = false;
        match (self.zone, press) {
            (_, Press::Back) if !sheet.query.is_empty() => {
                self.sheet_type(String::clear);
                return;
            }
            (_, Press::Back) => return self.close_sheet(),
            (11, Press::Up) if self.row == 0 => (self.zone, self.col) = (10, 0),
            (11, Press::Up) => self.row -= 1,
            (11, Press::Down) if self.row + 1 < sheet.shown.len() => self.row += 1,
            (11, Press::Left) => return self.close_sheet(),
            (11, Press::Ok) => {
                let Some((stream, facts)) = sheet.shown.get(self.row).map(|index| sheet.found[*index].clone()) else {
                    return;
                };
                let debrid = !debrid::accounts(&self.store.data.settings).is_empty();
                let absent = debrid && sheet.sure && sheet.pending == 0 && !facts.cached;
                if absent && stream.is_unresolved_torrent() && !self.store.data.settings.torrents {
                    return self.save_to_cloud(&stream);
                }
                if sheet.keep && debrid && stream.is_unresolved_torrent() {
                    return self.keep_from_debrid(stream);
                }
                if stream.is_unresolved_torrent() && !debrid && !self.store.data.settings.torrents {
                    if !sheet.asked_torrent {
                        sheet.asked_torrent = true;
                        return self.toast(
                            "This is a torrent, so others can see your IP address. Press again to allow torrents.",
                        );
                    }
                    self.store.data.settings.torrents = true;
                    self.store.save();
                }
                if sheet.keep {
                    let episode = sheet.episode.clone();
                    if self.download(self.title.clone(), episode, &stream) {
                        self.close_sheet();
                        self.show_actions();
                        self.toast("Added to your downloads");
                    }
                    return;
                }
                return self.start(stream);
            }
            (10, Press::Left) if self.col > 0 => self.col -= 1,
            (10, Press::Right) if self.col + 1 < sheet.chips().len() => self.col += 1,
            (10, Press::Down) => (self.zone, self.row) = (11, 0),
            (10, Press::Ok) => {
                let chip = sheet.chips().get(self.col).cloned();
                match chip.clone() {
                    Some(Chip::Order) => {
                        let torrents = sheet.found.iter().any(|(_, facts)| facts.seeds.is_some());
                        sheet.order = sheet.order.next(torrents);
                    }
                    Some(Chip::Quality) => sheet.lines = sheet.next_quality(),
                    Some(Chip::All) => sheet.filter = None,
                    Some(Chip::From(name)) => sheet.filter = Some(name),
                    Some(Chip::Keep) => sheet.keep = !sheet.keep,
                    None => {}
                }
                sheet.scroll = 0;
                sheet.filter();
            }
            _ => asked = sheet.asked_torrent,
        }
        let shown = (((self.height() - 184.0) / 90.0) as usize).max(1);
        if let Some(sheet) = &mut self.sheet {
            sheet.asked_torrent = asked;
            if self.zone == 11 {
                sheet.scroll = follow(sheet.scroll, self.row, shown);
            }
        }
        self.show_sheet();
        self.show_focus();
    }

    /// Gets a torrent's link from a debrid service and keeps that video on this device.
    fn keep_from_debrid(&mut self, stream: Stream) {
        let (title, episode) = (self.title.clone(), self.sheet.as_ref().and_then(|sheet| sheet.episode.clone()));
        let (client, turn) = (self.client.clone(), self.sheet_turn);
        let (accounts, wanted) =
            (debrid::accounts(&self.store.data.settings), torrent_request(&stream, episode.as_ref()));
        self.toast("Getting the file…");
        self.spawn(async move {
            let link = debrid::link(&client, &accounts, &wanted).await;
            post(move |app| {
                let stream = match link {
                    Ok(link) => Stream { url: Some(link), ..stream },
                    Err(error) => return app.toast(&error.to_string()),
                };
                if app.download(title, episode, &stream) {
                    if app.sheet_turn == turn && app.sheet.is_some() {
                        app.close_sheet();
                        app.show_actions();
                    }
                    app.toast("Added to your downloads");
                }
            });
        });
    }

    pub fn sheet_wheel(&mut self, by: isize) {
        if let Some(sheet) = &mut self.sheet {
            sheet.scroll = sheet.scroll.saturating_add_signed(by).min(sheet.shown.len().saturating_sub(4));
            let scroll = sheet.scroll as i32;
            self.ui(|ui| ui.set_stream_scroll(scroll));
        }
    }

    // Starting

    /// Plays a video link given when the app was started.
    #[cfg(not(target_os = "android"))]
    pub fn play_link(&mut self, link: String) {
        let address = link.split(['?', '#']).next().unwrap_or_default();
        let name = address.rsplit('/').find(|part| !part.is_empty()).unwrap_or("Video").to_owned();
        self.title = Title { name, ..Title::default() };
        self.start(Stream { url: Some(link), ..Stream::default() });
        // For the package checks, whose computers need seconds for each frame of a large window.
        if std::env::var_os("NUVIO_MAX_SMALL").is_some() {
            self.toggle_mini();
        }
    }

    pub fn start(&mut self, stream: Stream) {
        let outside = stream.external_open_url().filter(|_| stream.opens_externally()).map(str::to_owned);
        let outside = outside
            .or_else(|| stream.youtube_id_to_resolve().map(|id| format!("https://www.youtube.com/watch?v={id}")));
        if let Some(url) = outside {
            open_outside(&url);
            return;
        }
        let (episode, start_over) =
            self.sheet.as_ref().map(|sheet| (sheet.episode.clone(), sheet.start_over)).unwrap_or_default();
        self.start_episode(stream, episode, start_over);
    }

    /// Whether friends may hear of this: not from a home server, nor from an add-on that says it is for adults.
    fn may_share(&self, stream: &Stream) -> bool {
        let hidden = |source: &sources::Source| {
            source.manifest.behavior_hints.adult || crate::servers::is_server(&source.manifest.transport_url)
        };
        let mut from = self.sources.iter().filter(|source| source.manifest.id == stream.addon_id);
        !self.is_live() && self.title.kind != crate::cloud::KIND && !stream.from_server && !from.any(hidden)
    }

    pub fn start_episode(&mut self, stream: Stream, episode: Option<Episode>, start_over: bool) {
        self.sheet_turn += 1;
        let turn = self.sheet_turn;
        let video = episode.as_ref().map_or(&self.title.id, |episode| &episode.id);
        let resume = self
            .store
            .data
            .progress_of(video)
            .filter(|progress| !progress.watched && !start_over)
            .map_or(0.0, |progress| progress.position - 4.0);
        let media = media_of(&self.title, episode.as_ref(), Some(&stream));
        let resume = party::position(&media).unwrap_or(resume);
        let today = chrono::Local::now().format("%Y-%m-%d").to_string();
        let next = episode
            .as_ref()
            .and_then(|episode| self.details.as_ref()?.after(&episode.id))
            .filter(|next| !next.is_coming(&today))
            .cloned()
            // Without a connection the next one is among the downloads.
            .or_else(|| self.downloads.after(&self.title, episode.as_ref()?));
        let suggestion = self.suggestion().filter(|_| episode.is_none());
        #[cfg(target_os = "android")]
        if let Some(player) = &mut self.player {
            player.stop();
        }
        let settings = &self.store.data.settings;
        let torrent = stream.is_unresolved_torrent();
        let request = PlayRequest {
            url: stream.playable_url().unwrap_or_default().to_owned(),
            headers: stream
                .behavior_hints
                .proxy_headers
                .as_ref()
                .and_then(|headers| headers.request.as_ref())
                .into_iter()
                .flatten()
                .map(|header| (header.name.clone(), header.value.clone()))
                .collect(),
            start: resume,
            title: self.title.name.clone(),
            subtitle: match &episode {
                Some(episode) => episode_line(episode),
                None if self.is_live() => self.on_now().map(|on| on.title).unwrap_or_default(),
                None => String::new(),
            },
            subtitles: stream.subtitles.iter().map(subtitle).collect(),
            audio_language: languages(&settings.audio_language, &settings.audio_language_2),
            subtitle_language: languages(&settings.subtitle_language, &settings.subtitle_language_2),
            settings: settings.clone(),
            anime: is_anime(&self.title),
            #[cfg(target_os = "android")]
            loading: Default::default(),
            #[cfg(target_os = "android")]
            extra: Default::default(),
        };
        self.playing = Some(Playing {
            title: self.title.clone(),
            next,
            suggestion,
            media: media.clone(),
            shares: self.may_share(&stream),
            group: stream.behavior_hints.binge_group.clone(),
            state: State::default(),
            chapters: Vec::new(),
            spans: Vec::new(),
            skipped: None,
            tracks: Vec::new(),
            opened: false,
            started: false,
            panel: None,
            track_scroll: 0,
            seek: None,
            active: Instant::now(),
            controls: true,
            saved: Instant::now(),
            volume: None,
            finished: false,
            tuning: Tuning::default(),
            fastest: 0.0,
            #[cfg(not(target_os = "android"))]
            upscaled: Instant::now(),
            episode: episode.clone(),
            request: request.clone(),
            #[cfg(not(target_os = "android"))]
            _awake: keepawake::Builder::default()
                .display(true)
                .reason("Playing a video")
                .app_name("NUVIO MAX")
                .create()
                .ok(),
        });
        if !self.is_live() {
            party::playing(Some(&media));
            self.together.follow = party::seen().is_some_and(|seen| seen.in_step);
        }
        self.enter_player();

        // Subtitles and torrents both take a moment, so they are looked up side by side.
        let (client, sources, kind, video) = (
            self.client.clone(),
            self.sources.clone(),
            self.title.kind.clone(),
            video_id(&self.title, episode.as_ref()),
        );
        let torrents = self.torrents.clone();
        let wanted = torrent_request(&stream, episode.as_ref());
        let accounts = debrid::accounts(&self.store.data.settings);
        let allowed = self.store.data.settings.torrents;
        #[cfg(target_os = "android")]
        let request = {
            let mut page = self.window.upgrade().map(|window| crate::loading::Page::of(&window)).unwrap_or_default();
            page.fonts = self.theme().font_files();
            let settings = &self.store.data.settings;
            let asks = settings.still_watching && settings.auto_next && self.unattended >= UNATTENDED;
            PlayRequest { loading: page, extra: self.player_extra(asks), ..request }
        };
        #[cfg(target_os = "android")]
        let folder = self.data_folder.clone();
        self.spawn(async move {
            #[cfg(target_os = "android")]
            let request = tokio::task::block_in_place(|| {
                let mut request = request;
                request.loading.save(&folder);
                request
            });
            let subtitles =
                tokio::time::timeout(Duration::from_secs(6), sources::subtitles(&client, &sources, &kind, &video));
            let url = async {
                if torrent && !accounts.is_empty() {
                    torrents.stop().await;
                    match debrid::link(&client, &accounts, &wanted).await {
                        Err(_) if allowed => torrents.play(wanted).await,
                        link => link,
                    }
                } else if torrent {
                    torrents.play(wanted).await
                } else {
                    torrents.stop().await;
                    Ok(request.url.clone())
                }
            };
            let (subtitles, url) = tokio::join!(subtitles, url);
            post(move |app| {
                if app.sheet_turn != turn || app.playing.is_none() {
                    return;
                }
                match url {
                    Ok(url) => {
                        let mut request = request;
                        request.url = url;
                        request.subtitles.extend(subtitles.unwrap_or_default().iter().map(subtitle));
                        app.play(request);
                    }
                    Err(error) => app.play_failed(&error.to_string()),
                }
            });
        });
    }

    fn enter_player(&mut self) {
        let Some(playing) = &self.playing else { return };
        let (title, subtitle) = (playing.request.title.clone(), playing.request.subtitle.clone());
        let live = self.is_live();
        let (next, episodes) = (live || playing.next.is_some(), live || playing.episode.is_some());
        self.show_loading(subtitle.clone());
        self.screen = Screen::Player;
        (self.zone, self.row, self.col) = (1, 0, 1);
        self.ui(|ui| {
            ui.set_player_title(title.into());
            ui.set_player_subtitle(subtitle.into());
            ui.set_player_status("".into());
            ui.set_player_live(live);
            ui.set_player_has_next(next);
            ui.set_player_has_episodes(episodes);
            ui.set_player_controls(false);
            ui.set_player_position(0.0);
            ui.set_player_buffered(0.0);
            ui.set_player_time("".into());
            ui.set_player_left("".into());
            ui.set_player_skip("".into());
            ui.set_player_panel_title("".into());
            ui.set_screen(Screen::Player);
        });
        self.show_focus();
        self.ticker.start(TimerMode::Repeated, Duration::from_millis(250), || {
            with(|app| {
                app.tick();
                #[cfg(not(target_os = "android"))]
                app.tell_desktop();
            });
        });
    }

    fn play(&mut self, request: PlayRequest) {
        let scheme = request.url.split_once("://").map(|(scheme, _)| scheme.to_ascii_lowercase()).unwrap_or_default();
        // Add-ons name web streams only. Other schemes would open files or devices on this machine.
        let mut known = vec!["http", "https", "rtmp", "rtmps", "rtsp"];
        if self.is_live() {
            known.extend(["udp", "rtp"]);
        }
        // The files of downloads are named by the app itself.
        if self.downloads.list.iter().any(|download| download.link().as_deref() == Some(request.url.as_str())) {
            known.push("file");
        }
        if !known.contains(&scheme.as_str()) {
            return self.play_failed("The add-on sent an address that can't be played");
        }
        if self.player.is_none() {
            let window = self.window.clone();
            match Player::new(move || {
                let _ = window.upgrade_in_event_loop(|window| {
                    use slint::ComponentHandle;
                    window.window().request_redraw();
                });
            }) {
                Ok(player) => {
                    #[cfg(not(target_os = "android"))]
                    player.shaders(&shader_files(&self.data_folder));
                    self.player = Some(player);
                }
                Err(error) => return self.play_failed(&error.to_string()),
            }
        }
        #[cfg(not(target_os = "android"))]
        self.stop_upscaling();
        self.ask_for_marks();
        #[cfg(target_os = "android")]
        {
            let (client, turn) = (self.client.clone(), self.sheet_turn);
            let (url, headers) = (request.url.clone(), request.headers.clone());
            self.spawn(async move {
                let chapters = crate::chapters::read(&client, &url, &headers).await;
                post(move |app| {
                    if app.sheet_turn == turn {
                        Player::set_chapters(chapters);
                    }
                });
            });
        }
        if let (Some(player), Some(playing)) = (&mut self.player, &mut self.playing) {
            player.play(&request);
            playing.request = request;
            self.tune();
        }
    }

    pub fn play_failed(&mut self, reason: &str) {
        eprintln!("Playback failed: {reason}");
        let what = if self.is_live() { "This channel" } else { "This stream" };
        self.leave_player();
        self.toast(&format!("{what} didn't play. {reason}"));
    }

    // While playing

    fn tick(&mut self) {
        #[cfg(target_os = "android")]
        self.take_changes();
        let (Some(player), Some(playing)) = (&mut self.player, &mut self.playing) else {
            return self.show_player();
        };
        if playing.request.url.is_empty() || playing.finished {
            return self.show_player();
        }
        playing.state = player.state();
        #[cfg(not(target_os = "android"))]
        {
            playing.fastest = playing.fastest.max(player.line_speed());
        }
        if let Some(error) = playing.state.error.clone() {
            return self.play_failed(&error);
        }
        if playing.state.closed {
            #[cfg(target_os = "android")]
            if std::mem::take(&mut self.together.moving) {
                self.leave_player();
                return self.watch_party();
            }
            return self.leave_player();
        }
        if playing.state.next {
            return self.take_offer();
        }
        if playing.state.previous {
            return self.zap(-1);
        }
        if playing.state.streams {
            return self.change_stream();
        }
        if let Some(channel) = playing.state.episode.filter(|_| self.title.kind == crate::channels::KIND) {
            return match self.channels_in_player().get(channel) {
                Some(at) => self.watch(*at),
                None => self.leave_player(),
            };
        }
        if let Some(episode) = playing.state.episode {
            return match self.panel_episodes().into_iter().nth(episode) {
                Some(episode) => self.play_other(episode),
                None => self.leave_player(),
            };
        }
        // A channel has no length.
        let live = self.title.kind == crate::channels::KIND && !playing.state.waiting;
        if !playing.opened && (playing.state.duration > 0.0 || live) {
            playing.opened = true;
            playing.chapters = player.chapters();
            player.add_subtitles(&playing.request);
        }
        if !playing.started && !playing.state.waiting {
            playing.started = true;
            playing.active = Instant::now();
        }
        if playing.panel.is_some() {
            playing.tracks = player.tracks();
        }
        if let Some((target, pressed)) = playing.seek
            && pressed.elapsed() > Duration::from_millis(400)
        {
            playing.seek = None;
            if self.tell_party(None, Some(target), None)
                && let (Some(player), Some(playing)) = (&self.player, &mut self.playing)
            {
                player.seek(target);
                playing.state.position = target;
            }
        }
        self.tell_what_plays();
        #[cfg(not(target_os = "android"))]
        self.keep_up();
        let leads = party::seen().is_none_or(|seen| seen.host || !seen.in_step);
        let (Some(player), Some(playing)) = (&mut self.player, &mut self.playing) else { return };
        if self.store.data.settings.skip_intros
            && leads
            && self.title.kind != crate::channels::KIND
            && let Some(intro) = skip(&playing.chapters, &playing.spans, playing.state.position)
            && playing.skipped != Some(intro.to)
        {
            playing.skipped = Some(intro.to);
            player.seek(intro.to);
            party::act(playing.state.paused, intro.to, player.speed());
        }
        let idle = playing.active.elapsed() > HIDE_AFTER;
        if playing.controls && idle && !playing.state.paused && playing.panel.is_none() && playing.started {
            playing.controls = false;
        }
        if let Some(Sleep::At(when)) = self.sleep
            && Instant::now() >= when
        {
            self.sleep = None;
            playing.state.paused = true;
            player.set_paused(true);
            playing.controls = true;
            playing.volume = Some(("Good night".into(), Instant::now() + Duration::from_secs(60)));
        }
        if playing.saved.elapsed() > Duration::from_secs(15) {
            playing.saved = Instant::now();
            self.keep_position();
        }
        if let Some(playing) = self.playing.as_ref().filter(|playing| playing.state.ended) {
            if self.is_live() {
                if !self.tune_in_again() {
                    self.play_failed("It broke off several times.");
                }
                return;
            }
            if !playing.opened {
                return self.play_failed("The video can't be read.");
            }
            return self.video_ended();
        }
        #[cfg(not(target_os = "android"))]
        self.upscale();
        self.show_player();
    }

    /// Keeps the upscaler's model right for the video, the window and the computer's speed.
    #[cfg(not(target_os = "android"))]
    fn upscale(&mut self) {
        let (Some(player), Some(playing)) = (&self.player, &mut self.playing) else { return };
        if !playing.opened || playing.state.paused || playing.upscaled.elapsed() < UPSCALE_EVERY {
            return;
        }
        playing.upscaled = Instant::now();
        let Some(picture) = player.picture() else { return };
        let (mode, anime) = (self.store.data.settings.upscaling, playing.request.anime);
        let was_on = self.upscaler.on();
        if self.upscaler.choose(mode, anime, picture, player.frame_time()) {
            if self.upscaler.on() != was_on {
                player.copy_frames(!was_on);
            }
            self.show_shaders();
        }
    }

    #[cfg(not(target_os = "android"))]
    fn stop_upscaling(&mut self) {
        if self.upscaler.on() {
            self.upscaler.restart();
            if let Some(player) = &self.player {
                player.copy_frames(false);
            }
            self.show_shaders();
        }
    }

    /// Gives mpv the upscaler's model, and the user's own shaders after it.
    #[cfg(not(target_os = "android"))]
    fn show_shaders(&self) {
        let model = self.upscaler.file(&self.data_folder.join("models")).unwrap_or_else(|error| {
            eprintln!("The upscaling model can't be saved: {error}");
            None
        });
        if let Some(player) = &self.player {
            player.shaders(&model.into_iter().chain(shader_files(&self.data_folder)).collect::<Vec<_>>());
        }
    }

    pub fn show_player(&mut self) {
        let changed = self.playing.as_mut().filter(|playing| playing.controls != playing.tuning.raised);
        if let Some(playing) = changed {
            playing.tuning.raised = playing.controls;
            self.tune();
        }
        let Some(playing) = &self.playing else { return };
        let state = &playing.state;
        let position = playing.seek.map_or(state.position, |(target, _)| target);
        let share = |at: f64| if state.duration > 0.0 { (at / state.duration).clamp(0.0, 1.0) as f32 } else { 0.0 };
        let status = playing
            .volume
            .as_ref()
            .filter(|(_, since)| since.elapsed() < Duration::from_millis(1200))
            .map(|(text, _)| text.clone())
            .unwrap_or_default();
        let loading = !playing.started || playing.finished;
        let intro = skip(&playing.chapters, &playing.spans, state.position)
            .filter(|_| playing.panel.is_none() && !self.is_live());
        let (panel, rows) = self.panel_rows();
        let offer = match (&playing.next, &playing.suggestion) {
            (Some(next), _) => Some(format!("Next: {}", next.code())),
            (None, Some(film)) => Some(suggest_line(film)),
            _ => None,
        };
        let offer = offer.filter(|_| intro.is_none() && playing.panel.is_none()).filter(|_| {
            let last = playing.chapters.iter().rfind(|chapter| chapter.start <= state.position);
            let near = state.duration > 300.0
                && state.duration - state.position < credits_length(state.duration, playing.episode.is_none());
            near || in_credits(&playing.spans, state.position)
                || last.is_some_and(|chapter| is_credits(&chapter.title) && state.position > state.duration * 0.7)
        });
        let button = match (intro, offer) {
            (Some(intro), _) => intro.label.to_owned(),
            (_, Some(offer)) => offer,
            _ => String::new(),
        };
        let none = button.is_empty();
        let live = self.is_live();
        let known = state.duration > 0.0 && !live;
        // The bar of a channel shows how far the programme is.
        let on = if live { self.on_now() } else { None };
        let time = chrono::Utc::now().timestamp();
        let place = match (&on, live) {
            (Some(on), _) => on.share(time),
            (None, true) => 1.0,
            _ => share(position),
        };
        let (from, to) = match (&on, live) {
            (Some(on), _) => (crate::channels::clock(on.start), crate::channels::clock(on.end)),
            (None, true) => (String::new(), "Live".to_owned()),
            _ if known => (clock(position), format!("-{}", clock(state.duration - position))),
            _ => Default::default(),
        };
        let line = on.map(|on| on.title);
        let now = local_time();
        self.ui(|ui| {
            ui.set_player_status(status.into());
            ui.set_party_line(party::line().into());
            ui.set_opening(loading);
            ui.set_buffering(!loading && state.waiting && !state.paused);
            ui.set_player_controls(playing.controls && !loading);
            ui.set_player_paused(state.paused);
            ui.set_player_position(place);
            ui.set_player_buffered(share(state.buffered));
            ui.set_player_time(from.into());
            ui.set_player_left(to.into());
            if let Some(line) = line {
                ui.set_player_subtitle(line.into());
            }
            ui.set_player_clock(now.into());
            ui.set_player_skip(button.into());
            ui.set_player_panel_title(panel.into());
            ui.set_track_scroll(playing.track_scroll as i32);
            if slint::Model::iter(&ui.get_player_tracks()).ne(rows.iter().cloned()) {
                ui.set_player_tracks(model(rows));
            }
        });
        if none && self.zone == 3 {
            (self.zone, self.col) = (1, 1);
            self.show_focus();
        }
    }

    pub fn show_controls(&mut self) {
        if let Some(playing) = &mut self.playing {
            playing.active = Instant::now();
            if !playing.controls {
                playing.controls = true;
                self.show_player();
            }
        }
    }

    /// Stores how far the video is, once it is past the first seconds.
    pub fn keep_position(&mut self) {
        let Some(playing) = &self.playing else { return };
        let state = &playing.state;
        // Very short videos stand in for ones that are missing.
        let real = state.position >= 5.0 && state.duration >= 121.0 && !playing.title.id.is_empty();
        if !real || self.store.data.settings.private {
            return;
        }
        let row = |episode: Option<&Episode>, position, duration| Progress {
            title: playing.title.clone(),
            video: video_id(&playing.title, episode),
            code: episode.map(Episode::code).unwrap_or_default(),
            episode: episode.map(|episode| episode.name.clone()).unwrap_or_default(),
            still: episode.and_then(|episode| episode.still.clone()),
            position,
            duration,
            ..Progress::default()
        };
        let now = row(playing.episode.as_ref(), state.position, state.duration);
        let next = playing.next.as_ref().map(|next| row(Some(next), 0.0, 0.0));
        let video = now.video.clone();
        self.store.data.record(now);
        if let Some(next) = next.filter(|_| self.store.data.progress_of(&video).is_some_and(|now| now.watched)) {
            self.store.data.up_next(next);
        }
        self.store.save();
    }

    fn video_ended(&mut self) {
        self.keep_position();
        let Some(playing) = &self.playing else { return };
        let (state, next) = (&playing.state, playing.next.is_some());
        let left = state.duration - state.position;
        if state.duration > 0.0 && left > 90.0 && left > state.duration * 0.1 {
            // The connection broke, or the file is cut. Another episode wouldn't help.
            self.leave_player();
            return self.toast("The stream stopped before the end. Another one may work");
        }
        if self.sleep == Some(Sleep::EndOfVideo) {
            self.sleep = None;
            return self.leave_player();
        }
        if party::seen().is_some_and(|seen| seen.in_step && !seen.host) {
            // The host chooses what comes after it.
            self.leave_player();
            self.together.follow = true;
            return self.toast("Waiting for the host to go on");
        }
        let settings = &self.store.data.settings;
        if next && settings.auto_next {
            if settings.still_watching && self.unattended >= UNATTENDED {
                if playing.panel != Some(Panel::Still) {
                    self.open_panel(Panel::Still);
                }
                return;
            }
            self.unattended += 1;
            self.play_next();
        } else {
            self.leave_player();
        }
    }

    pub fn play_next(&mut self) {
        if self.is_live() {
            return self.zap(1);
        }
        if let Some(next) = self.playing.as_ref().and_then(|playing| playing.next.clone()) {
            self.play_other(next);
        }
    }

    /// What the button during the credits does.
    fn take_offer(&mut self) {
        let suggestion = self.playing.as_ref().filter(|playing| playing.next.is_none());
        match suggestion.and_then(|playing| playing.suggestion.clone()) {
            Some(film) => {
                self.leave_player();
                self.open_title(film);
            }
            None => self.play_next(),
        }
    }

    /// The first similar film that wasn't watched yet.
    fn suggestion(&self) -> Option<Title> {
        let data = &self.store.data;
        let details = self.details.as_ref().filter(|details| details.title.id == self.title.id)?;
        if !data.settings.suggest_film || self.title.kind != "movie" {
            return None;
        }
        let new = |film: &&Title| film.kind == "movie" && film.id != self.title.id && !data.is_watched(&film.id, None);
        details
            .similar
            .iter()
            .find(new)
            .or_else(|| {
                // Or the film on Home that has the most in common with it.
                let shared =
                    |film: &Title| film.genres.iter().filter(|genre| details.title.genres.contains(genre)).count();
                let all = self.catalogs.iter().filter_map(|(_, titles)| titles.as_ref()).flatten();
                let near = all.filter(new).map(|film| (shared(film), film)).filter(|(shared, _)| *shared > 0);
                // Of equal ones the first, which its row shows first too.
                near.rev().max_by_key(|(shared, _)| *shared).map(|(_, film)| film)
            })
            .cloned()
    }

    /// Goes on with another episode of the same series.
    pub fn play_other(&mut self, next: Episode) {
        let Some(playing) = &mut self.playing else { return };
        playing.panel = None;
        playing.finished = true;
        let line = episode_line(&next);
        let group = playing.group.clone();
        self.tell_server();
        self.keep_position();
        if let Some(player) = &self.player {
            player.set_paused(true);
        }
        self.show_loading(line);
        self.show_player();
        if self.play_kept(&next.id, false) {
            return;
        }
        self.find_streams(Some(next), false, Some(group));
    }

    /// Remembers how fast this connection is, from a stream that came over it.
    fn learn_speed(&mut self) {
        let Some(playing) = &self.playing else { return };
        let url = &playing.request.url;
        // Torrents and downloads come from this device itself.
        let near = !url.starts_with("http") || (url.contains("//127.0.0.1") && !cfg!(debug_assertions));
        if near || self.is_live() || playing.fastest < 100_000.0 {
            return;
        }
        let known = self.store.data.speed;
        self.store.data.speed = if known > 0.0 { (known + playing.fastest) / 2.0 } else { playing.fastest };
        self.store.save();
    }

    /// Lets the media server that a video came from know where it was left.
    fn tell_server(&self) {
        let Some(playing) = self.playing.as_ref().filter(|playing| playing.state.duration > 0.0) else { return };
        let (url, client) = (playing.request.url.clone(), self.client.clone());
        let (position, duration) = (playing.state.position, playing.state.duration);
        self.spawn(async move {
            let _ = crate::servers::left_at(&client, &url, position, duration).await;
        });
    }

    pub fn leave_player(&mut self) {
        self.learn_speed();
        self.keep_position();
        self.tell_server();
        self.ticker.stop();
        if let Some(player) = &mut self.player {
            player.stop();
        }
        party::playing(None);
        self.together.follow = false;
        let last = self.playing.take().and_then(|playing| playing.episode);
        #[cfg(not(target_os = "android"))]
        {
            self.desktop = None;
            if self.large.is_some() {
                self.toggle_mini();
            }
        }
        let torrents = self.torrents.clone();
        self.spawn(async move { torrents.stop().await });
        self.ui(|ui| {
            ui.set_buffering(false);
            ui.set_opening(false);
        });
        if self.is_live() {
            self.sheet_turn += 1;
            return self.open(Screen::Live);
        }
        if self.title.id.is_empty() {
            self.sheet = None;
            return self.open(Screen::Home);
        }
        if self.title.kind == crate::cloud::KIND {
            self.sheet_turn += 1;
            return self.step_back();
        }
        self.screen = Screen::Details;
        // The next episode is ready to press, instead of the list of streams for this one.
        if let Some(season) = last
            .as_ref()
            .and_then(|episode| self.details.as_ref()?.seasons().iter().position(|season| *season == episode.season))
        {
            self.season = season;
        }
        self.show_season(true);
        self.show_actions();
        self.close_sheet();
        (self.zone, self.row, self.col) = (0, 0, 0);
        self.ui(|ui| {
            ui.set_buffering(false);
            ui.set_screen(Screen::Details);
        });
        self.show_focus();
    }

    // Keys and mouse while playing

    #[cfg(not(target_os = "android"))]
    pub fn seek_to(&mut self, to: f64) {
        if let Some(playing) = &self.playing {
            self.seek_by(to - playing.state.position);
        }
    }

    pub fn seek_by(&mut self, seconds: f64) {
        let live = self.is_live();
        if !self.may_steer() {
            return;
        }
        if let Some(playing) = self.playing.as_mut().filter(|playing| playing.state.duration > 0.0 && !live) {
            let from = playing.seek.map_or(playing.state.position, |(target, _)| target);
            playing.seek = Some(((from + seconds).clamp(0.0, playing.state.duration - 1.0), Instant::now()));
            self.show_controls();
            self.show_player();
        }
    }

    #[cfg(not(target_os = "android"))]
    fn seek_to_share(&mut self, share: f64) {
        let live = self.is_live();
        if !self.may_steer() {
            return;
        }
        if let Some(playing) = self.playing.as_mut().filter(|playing| playing.state.duration > 0.0 && !live) {
            playing.seek = Some((share.clamp(0.0, 1.0) * (playing.state.duration - 1.0), Instant::now()));
            self.show_controls();
            self.show_player();
        }
    }

    /// Whether the party lets this device pause and seek. It says so if not.
    fn may_steer(&mut self) -> bool {
        let locked = party::seen().is_some_and(|seen| seen.in_step && !seen.in_control);
        if locked {
            self.player_notice(party::HOST_ONLY);
        }
        !locked
    }

    pub fn toggle_pause(&mut self) {
        let paused = self.playing.as_ref().is_some_and(|playing| !playing.state.paused);
        if !self.tell_party(Some(paused), None, None) {
            return;
        }
        if let (Some(player), Some(playing)) = (&self.player, &mut self.playing) {
            playing.state.paused = !playing.state.paused;
            player.set_paused(playing.state.paused);
        }
        self.show_controls();
        self.show_player();
    }

    fn use_tool(&mut self) {
        match self.col {
            0 => self.seek_by(-f64::from(self.store.data.settings.seek)),
            1 => self.toggle_pause(),
            2 => self.seek_by(f64::from(self.store.data.settings.seek)),
            3 => self.play_next(),
            4 => self.open_panel(Panel::Audio),
            5 => self.open_panel(Panel::Subtitles),
            6 => self.open_panel(Panel::Speed),
            7 => self.open_panel(Panel::Episodes),
            8 => self.change_stream(),
            9 => self.open_panel(Panel::More),
            10 => self.toggle_fullscreen(),
            #[cfg(not(target_os = "android"))]
            11 => self.toggle_mini(),
            _ => {}
        }
    }

    /// Back to the list of streams for the same video, which continues where this one stopped.
    /// Asks where the intro and the credits of the video are, unless the viewer doesn't want that.
    fn ask_for_marks(&mut self) {
        let Some(playing) = &self.playing else { return };
        if !self.store.data.settings.find_intros || self.is_live() {
            return;
        }
        let place = playing.episode.as_ref().map(|episode| (episode.season, episode.number));
        let video = playing.episode.as_ref().map_or(&playing.title.id, |episode| &episode.id).clone();
        let (client, title, turn) = (self.client.clone(), playing.title.id.clone(), self.sheet_turn);
        self.spawn(async move {
            let spans = crate::intros::find(&client, &title, &video, place).await;
            post(move |app| {
                if app.sheet_turn != turn || spans.is_empty() {
                    return;
                }
                #[cfg(target_os = "android")]
                Player::set_spans(&spans);
                if let Some(playing) = &mut app.playing {
                    playing.spans = spans;
                }
            });
        });
    }

    fn change_stream(&mut self) {
        let episode = self.playing.as_ref().and_then(|playing| playing.episode.clone());
        self.leave_player();
        self.show_streams(episode, false, None);
    }

    pub fn player_press(&mut self, press: Press, repeat: bool) {
        let Some(playing) = &self.playing else { return };
        let live = self.is_live();
        let (panel, controls, has_next) = (playing.panel, playing.controls, live || playing.next.is_some());
        let has_episodes = live || playing.episode.is_some();
        let intro = skip(&playing.chapters, &playing.spans, playing.state.position).map(|intro| intro.to);
        let skip = self.ui(|ui| !ui.get_player_skip().is_empty()).unwrap_or(false).then_some(intro);
        self.unattended = 0;
        let jump = f64::from(self.store.data.settings.seek);
        if panel.is_some() {
            let rows = self.ui(|ui| slint::Model::row_count(&ui.get_player_tracks())).unwrap_or(0);
            match press {
                Press::Up => self.row = self.row.saturating_sub(1),
                Press::Down => self.row = (self.row + 1).min(rows.saturating_sub(1)),
                Press::Ok => return self.choose_row(),
                Press::Left | Press::Right if self.step_row(press == Press::Right) => {}
                Press::Back | Press::Left | Press::Right => return self.close_panel(),
            }
            let row = self.row;
            if let Some(playing) = &mut self.playing {
                playing.track_scroll = follow(playing.track_scroll, row, ROWS);
            }
            self.show_player();
            return self.show_focus();
        }
        if !controls {
            match press {
                Press::Back => return self.leave_player(),
                // Like a television: up and down change the channel.
                Press::Up | Press::Down if live => return self.zap(if press == Press::Up { 1 } else { -1 }),
                Press::Left | Press::Right if live => {
                    (self.zone, self.col) = (1, 1);
                    self.show_controls();
                    return self.show_focus();
                }
                Press::Left | Press::Right => {
                    self.zone = 0;
                    self.show_focus();
                    return self.seek_by(if press == Press::Left { -jump } else { jump });
                }
                Press::Ok if skip.is_none() => return self.toggle_pause(),
                Press::Ok => {}
                Press::Up | Press::Down => {
                    (self.zone, self.col) = if skip.is_some() { (3, 0) } else { (1, 1) };
                    self.show_controls();
                    return self.show_focus();
                }
            }
        }
        self.show_controls();
        let usable = |col: usize, tv: bool| {
            (col != 3 || has_next)
                && (col != 7 || has_episodes)
                && (col < 10 || !tv)
                && !(live && matches!(col, 0 | 2 | 6 | 8))
        };
        match (self.zone, press) {
            // Back hides the controls first while the video runs.
            (_, Press::Back) => {
                let hide = self
                    .playing
                    .as_mut()
                    .filter(|playing| playing.started && !playing.state.paused && !playing.finished);
                match hide {
                    Some(playing) => {
                        playing.controls = false;
                        self.show_player();
                    }
                    None => return self.leave_player(),
                }
            }
            (0, Press::Left | Press::Right) => {
                // Holding the button moves faster.
                let by = if repeat { jump * 3.0 } else { jump };
                self.seek_by(if press == Press::Left { -by } else { by });
            }
            (0, Press::Ok) => {
                // Go there now instead of waiting for the next press.
                match self.playing.as_mut().and_then(|playing| playing.seek.as_mut()) {
                    Some(seek) => seek.1 = Instant::now().checked_sub(Duration::from_secs(1)).unwrap_or(seek.1),
                    None => self.toggle_pause(),
                }
            }
            (0, Press::Down) => (self.zone, self.col) = (1, 1),
            (0, Press::Up) if skip.is_some() => self.zone = 3,
            (1, Press::Left) => {
                if let Some(col) = (0..self.col).rev().find(|col| usable(*col, self.tv)) {
                    self.col = col;
                }
            }
            (1, Press::Right) => {
                if let Some(col) = (self.col + 1..TOOLS).find(|col| usable(*col, self.tv)) {
                    self.col = col;
                }
            }
            (1, Press::Up) if !live => self.zone = 0,
            (1, Press::Ok) => return self.use_tool(),
            (3, Press::Ok) => {
                match skip.flatten() {
                    Some(end) => {
                        if self.tell_party(None, Some(end), None)
                            && let Some(player) = &self.player
                        {
                            player.seek(end);
                        }
                    }
                    None => return self.take_offer(),
                }
                (self.zone, self.col) = (1, 1);
            }
            (3, Press::Down) => self.zone = 0,
            _ => {}
        }
        self.show_focus();
    }

    pub fn player_key(&mut self, text: &SharedString, repeat: bool) -> bool {
        let is = |key: Key| *text == SharedString::from(key);
        if (text == " " || text == "k") && !repeat {
            self.toggle_pause();
        } else if text == "j" {
            self.seek_by(-10.0);
        } else if text == "l" {
            self.seek_by(10.0);
        } else if text == "p" && !repeat {
            #[cfg(not(target_os = "android"))]
            self.toggle_mini();
        } else if text == "f" && !repeat {
            self.toggle_fullscreen();
        } else if text == "m" && !repeat {
            let muted = self.player.as_ref().is_some_and(Player::toggle_mute);
            self.player_notice(if muted { "Sound off" } else { "Sound on" });
        } else if text == "s" {
            self.open_panel(Panel::Subtitles);
        } else if text == "a" {
            self.open_panel(Panel::Audio);
        } else if text == "e"
            && (self.is_live() || self.playing.as_ref().is_some_and(|playing| playing.episode.is_some()))
        {
            self.open_panel(Panel::Episodes);
        } else if text == "i" {
            self.open_panel(Panel::Info);
        } else if text == "n" && !repeat {
            self.play_next();
        } else if is(Key::PageUp) && self.is_live() {
            self.zap(1);
        } else if is(Key::PageDown) && self.is_live() {
            self.zap(-1);
        } else if is(Key::PageUp) || text == "+" || text == "=" {
            self.player_wheel(-1);
        } else if is(Key::PageDown) || text == "-" {
            self.player_wheel(1);
        } else {
            return false;
        }
        true
    }

    pub fn player_notice(&mut self, text: &str) {
        if let Some(playing) = &mut self.playing {
            playing.volume = Some((text.to_owned(), Instant::now()));
        }
        self.show_player();
    }

    /// The wheel changes the volume, up for louder.
    pub fn player_wheel(&mut self, by: isize) {
        if let Some(playing) = self.playing.as_mut().filter(|playing| playing.panel.is_some()) {
            let rows = self
                .window
                .upgrade()
                .map_or(0, |window| slint::Model::row_count(&window.global::<Ui>().get_player_tracks()));
            playing.track_scroll = playing.track_scroll.saturating_add_signed(by).min(rows.saturating_sub(ROWS));
            self.show_player();
        } else if by != 0
            && let Some(player) = &self.player
        {
            let volume = player.change_volume(-5.0 * by.signum() as f64, self.store.data.settings.loudest);
            self.player_notice(&format!("Volume {volume:.0}%"));
        }
    }

    pub fn player_click(&mut self, zone: usize, row: usize, col: usize) {
        match zone {
            1 => {
                (self.zone, self.col) = (1, col);
                self.use_tool();
            }
            2 => {
                (self.zone, self.row) = (2, row);
                self.choose_row();
            }
            3 => {
                self.zone = 3;
                self.player_press(Press::Ok, false);
            }
            // A double click on the picture. Its two clicks already paused and continued.
            #[cfg(not(target_os = "android"))]
            _ if row == 1 && self.large.is_some() => self.toggle_mini(),
            _ if row == 1 => self.toggle_fullscreen(),
            _ if self.playing.as_ref().is_some_and(|playing| playing.panel.is_some()) => self.close_panel(),
            _ => self.toggle_pause(),
        }
        self.show_focus();
    }
}

/// The first stream of the group, or the first of all.
fn best<'a>(streams: impl Iterator<Item = &'a Stream>, group: Option<&str>) -> Option<Stream> {
    let mut first = None;
    for stream in streams {
        if group.is_some() && stream.behavior_hints.binge_group.as_deref() == group {
            return Some(stream.clone());
        }
        first.get_or_insert(stream);
    }
    first.cloned()
}

fn torrent_hash(stream: &Stream) -> Option<String> {
    let hash = stream.torrent_info_hash().filter(|_| stream.is_unresolved_torrent())?;
    Some(hash.to_lowercase())
}

pub fn torrent_request(stream: &Stream, episode: Option<&Episode>) -> torrents::Request {
    torrents::Request {
        hash: stream.torrent_info_hash().unwrap_or_default().to_owned(),
        file: stream.torrent_file_idx().and_then(|index| usize::try_from(index).ok()),
        name: stream.behavior_hints.filename.clone(),
        trackers: stream.torrent_trackers().into_iter().map(str::to_owned).collect(),
        episode: episode.map(|episode| (episode.season, episode.number)),
    }
}

/// Such as "S1 E3 · Pilot".
fn episode_line(episode: &Episode) -> String {
    if episode.name.is_empty() { episode.code() } else { format!("{} · {}", episode.code(), episode.name) }
}

fn video_id(title: &Title, episode: Option<&Episode>) -> String {
    episode.map_or_else(|| title.id.clone(), |episode| episode.id.clone())
}

/// Usenet and unresolved debrid entries need engines this version doesn't have, so they aren't offered.
fn playable(stream: &Stream) -> bool {
    stream.playable_url().is_some()
        || stream.opens_externally()
        || stream.youtube_id_to_resolve().is_some()
        || (stream.is_unresolved_torrent()
            && stream.torrent_info_hash().is_some_and(|hash| hash.bytes().all(|byte| byte.is_ascii_alphanumeric())))
}

fn subtitle(subtitle: &nuvio_core::streams::StreamSubtitle) -> Subtitle {
    Subtitle {
        url: subtitle.url.clone(),
        language: subtitle.language.clone(),
        name: subtitle.name.clone().unwrap_or_default(),
    }
}

pub fn open_outside(url: &str) {
    // Only web pages: another scheme could start any program on this computer.
    if !url.starts_with("https://") && !url.starts_with("http://") {
        return;
    }
    #[cfg(target_os = "android")]
    crate::android::open_page(url);
    #[cfg(not(target_os = "android"))]
    {
        use std::process::Command;
        let mut command = if cfg!(windows) {
            let mut command = Command::new("rundll32");
            command.arg("url.dll,FileProtocolHandler");
            command
        } else {
            Command::new(if cfg!(target_os = "macos") { "open" } else { "xdg-open" })
        };
        if let Err(error) = command.arg(url).spawn() {
            eprintln!("Could not open the browser: {error}");
        }
    }
}

pub fn local_time() -> String {
    chrono::Local::now().format("%H:%M").to_string()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn times_read_naturally() {
        assert_eq!(clock(5.9), "0:05");
        assert_eq!(clock(3723.0), "1:02:03");
        assert_eq!(clock(-3.0), "0:00");
        assert_eq!(minutes(61.0), "2m");
        assert_eq!(minutes(3900.0), "1h 5m");
    }
}
