//! Plays on a TV with Google Cast instead of this window. The controls here steer the TV meanwhile: `Player` asks the
//! [`Session`] instead of mpv.

mod find;
mod link;
mod relay;

use std::cell::{Cell, RefCell};
use std::net::SocketAddr;
use std::sync::{Arc, Mutex};
use std::time::Instant;

use tokio::sync::mpsc;
use tokio::task::JoinHandle;

use crate::TrackRow;
use crate::app::{App, post};
use crate::panels::Panel;
use crate::player::{Chapter, PlayRequest, State, Subtitle, Track};
use link::{Ask, Shown, look};

#[derive(Debug, Clone, PartialEq)]
pub struct Device {
    pub id: String,
    pub name: String,
    pub model: String,
    pub address: SocketAddr,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Problem {
    Unreachable,
    CannotPlay,
    /// Somebody stopped it on the TV.
    Ended,
}

/// What a TV should play.
struct Media {
    url: String,
    headers: Vec<(String, String)>,
    title: String,
    subtitle: String,
    art: Option<String>,
    live: bool,
    captions: Option<Subtitle>,
}

/// How far the TV is, as it said last.
#[derive(Debug)]
struct Playback {
    /// Counts the videos. What the TV says of an earlier one doesn't count.
    load: u32,
    opened: bool,
    loading: bool,
    paused: bool,
    ended: bool,
    position: f64,
    /// When it was there.
    at: Instant,
    duration: f64,
    speed: f64,
    /// From 0 to 1, once the TV told it.
    volume: Option<f64>,
    muted: bool,
    problem: Option<Problem>,
}

impl Playback {
    fn now(&self) -> f64 {
        if self.paused || self.loading || self.ended || !self.opened {
            return self.position;
        }
        let now = self.position + self.at.elapsed().as_secs_f64() * self.speed;
        if self.duration > 0.0 { now.min(self.duration) } else { now }
    }

    fn place(&mut self, position: f64) {
        (self.position, self.at) = (position, Instant::now());
    }
}

/// The connection to a TV. It lasts from one episode to the next, and what plays there stops with it.
pub struct Session {
    pub name: String,
    asks: mpsc::UnboundedSender<Ask>,
    shown: Shown,
    /// The subtitle files of the video, and the one that shows.
    files: RefCell<Vec<Subtitle>>,
    chosen: Cell<Option<usize>>,
    /// What this computer already knew of the video that moves to the TV.
    before: RefCell<Option<Before>>,
    chapters: RefCell<Vec<Chapter>>,
}

struct Before {
    subtitles: Option<Track>,
    chapters: Vec<Chapter>,
}

impl Session {
    fn new(
        device: &Device,
        playing: &crate::playback::Playing,
        tracks: &[Track],
    ) -> (Self, impl Future<Output = ()> + use<>) {
        let shown = Arc::new(Mutex::new(Playback {
            load: 0,
            opened: false,
            loading: true,
            paused: false,
            ended: false,
            position: 0.0,
            at: Instant::now(),
            duration: 0.0,
            speed: 1.0,
            volume: None,
            muted: false,
            problem: None,
        }));
        let (asks, asked) = mpsc::unbounded_channel();
        let subtitles = tracks.iter().find(|track| !track.audio && track.selected).cloned();
        let session = Self {
            name: device.name.clone(),
            asks,
            shown: shown.clone(),
            files: RefCell::default(),
            chosen: Cell::default(),
            before: RefCell::new(Some(Before { subtitles, chapters: playing.chapters.clone() })),
            chapters: RefCell::default(),
        };
        (session, link::talk(device.address, asked, shown))
    }

    pub fn play(&self, request: &PlayRequest) {
        let chosen = match self.before.take() {
            Some(before) => {
                self.chapters.replace(before.chapters);
                before.subtitles.and_then(|track| same_words(&track, &request.subtitles))
            }
            None => {
                self.chapters.take();
                let wanted = |file: &Subtitle| request.subtitle_language.split(',').any(|code| code == file.language);
                request.subtitles.iter().position(wanted).filter(|_| !request.subtitle_language.is_empty())
            }
        };
        self.files.replace(request.subtitles.clone());
        self.chosen.set(chosen);
        let media = Media {
            url: request.url.clone(),
            headers: request.headers.clone(),
            title: request.title.clone(),
            subtitle: request.subtitle.clone(),
            art: request.art.clone(),
            live: request.live,
            captions: chosen.map(|at| request.subtitles[at].clone()),
        };
        let number = {
            let mut shown = look(&self.shown);
            shown.load += 1;
            shown.place(request.start);
            (shown.opened, shown.loading, shown.paused, shown.ended) = (false, true, false, false);
            (shown.duration, shown.speed) = (0.0, 1.0);
            shown.load
        };
        self.ask(Ask::Load { media: Box::new(media), start: request.start, number });
    }

    fn ask(&self, ask: Ask) {
        // Nobody listens once the TV is lost, and then the problem says so.
        let _ = self.asks.send(ask);
    }

    pub fn state(&self) -> State {
        let shown = look(&self.shown);
        State {
            position: shown.now(),
            duration: shown.duration,
            buffered: shown.now(),
            paused: shown.paused,
            waiting: shown.loading || !shown.opened,
            ended: shown.ended,
            ..State::default()
        }
    }

    pub fn problem(&self) -> Option<Problem> {
        look(&self.shown).problem
    }

    pub fn set_paused(&self, paused: bool) {
        {
            let mut shown = look(&self.shown);
            let now = shown.now();
            shown.place(now);
            shown.paused = paused;
        }
        self.ask(Ask::Pause(paused));
    }

    pub fn seek(&self, position: f64) {
        look(&self.shown).place(position.max(0.0));
        self.ask(Ask::Seek(position.max(0.0)));
    }

    pub fn speed(&self) -> f64 {
        look(&self.shown).speed
    }

    pub fn set_speed(&self, speed: f64) {
        {
            let mut shown = look(&self.shown);
            let now = shown.now();
            shown.place(now);
            shown.speed = speed;
        }
        self.ask(Ask::Speed(speed));
    }

    /// In percent.
    pub fn volume(&self) -> f64 {
        look(&self.shown).volume.unwrap_or(1.0) * 100.0
    }

    pub fn set_volume(&self, percent: f64) -> f64 {
        let percent = percent.clamp(0.0, 100.0);
        look(&self.shown).volume = Some(percent / 100.0);
        self.ask(Ask::Volume(percent / 100.0));
        percent
    }

    pub fn is_muted(&self) -> bool {
        look(&self.shown).muted
    }

    pub fn mute(&self, muted: bool) {
        look(&self.shown).muted = muted;
        self.ask(Ask::Mute(muted));
    }

    pub fn chapters(&self) -> Vec<Chapter> {
        self.chapters.borrow().clone()
    }

    /// The TV picks the sound itself, and shows only subtitles that are files of their own.
    pub fn tracks(&self) -> Vec<Track> {
        let track = |(at, file): (usize, &Subtitle)| Track {
            id: at as i64 + 1,
            title: match crate::player::language_name(&file.language) {
                language if file.name.is_empty() || file.name == language => language,
                language => format!("{language} · {}", file.name),
            },
            language: file.language.clone(),
            selected: self.chosen.get() == Some(at),
            file: Some(file.url.clone()),
            ..Track::default()
        };
        self.files.borrow().iter().enumerate().map(track).collect()
    }

    pub fn select_subtitles(&self, track: Option<i64>) {
        let chosen = track.and_then(|id| usize::try_from(id - 1).ok());
        if self.chosen.replace(chosen) != chosen {
            {
                // The TV opens the video again with them.
                let mut shown = look(&self.shown);
                let now = shown.now();
                shown.place(now);
                shown.loading = true;
            }
            self.ask(Ask::Captions(chosen.and_then(|at| self.files.borrow().get(at).cloned())));
        }
    }
}

/// The file with the same subtitles, or with some in the same language.
fn same_words(track: &Track, files: &[Subtitle]) -> Option<usize> {
    let same = |file: &Subtitle| track.file.as_deref() == Some(&*file.url);
    let speaks = |file: &Subtitle| !file.language.is_empty() && track.speaks(crate::settings::codes_of(&file.language));
    files.iter().position(same).or_else(|| files.iter().position(speaks))
}

/// The TVs that were found, and the search for them.
#[derive(Default)]
pub struct Screens {
    found: Vec<Device>,
    search: Option<JoinHandle<()>>,
}

impl App {
    /// Whether what plays can go to a TV.
    pub fn can_cast(&self) -> bool {
        let playing = self.playing.as_ref();
        playing.is_some_and(|playing| {
            ["http://", "https://", "file://"].iter().any(|start| playing.request.url.starts_with(start))
        })
    }

    /// The TV that plays now.
    pub fn casts_to(&self) -> Option<&str> {
        self.player.as_ref()?.cast().map(|session| session.name.as_str())
    }

    pub fn open_screens(&mut self) {
        if !self.can_cast() {
            return;
        }
        self.end_search();
        self.screens.search = Some(self.spawn(find::search(|found| {
            post(move |app| {
                app.screens.found = found;
                app.show_player();
            });
        })));
        self.open_panel(Panel::Screens);
    }

    pub fn end_search(&mut self) {
        if let Some(search) = self.screens.search.take() {
            search.abort();
        }
    }

    pub fn screen_rows(&self) -> Vec<TrackRow> {
        let row = |title: &str, value: &str, selected| TrackRow { title: title.into(), value: value.into(), selected };
        let now = self.casts_to();
        let mut rows = Vec::new();
        if now.is_some() {
            rows.push(row("Play on this computer", "", false));
        }
        rows.extend(self.screens.found.iter().map(|device| {
            let model = if device.model == device.name { "" } else { &device.model };
            row(&device.name, model, now == Some(&device.name))
        }));
        if self.screens.found.is_empty() && now.is_none() {
            rows.push(row("Looking for TVs…", "", false));
            rows.push(row("On the same Wi-Fi, with Google Cast", "", false));
        }
        rows
    }

    fn leave_screens(&mut self) {
        self.end_search();
        if let Some(playing) = &mut self.playing {
            playing.panel = None;
        }
        (self.zone, self.col) = (1, 1);
        self.show_focus();
    }

    /// OK on a row of that list.
    pub fn choose_screen(&mut self, row: usize) {
        let now = self.casts_to().map(str::to_owned);
        let device = match (&now, row) {
            (Some(_), 0) => {
                self.leave_screens();
                return self.end_cast(None);
            }
            (Some(_), row) => self.screens.found.get(row - 1),
            (None, row) => self.screens.found.get(row),
        };
        let Some(device) = device.filter(|device| now.as_ref() != Some(&device.name)).cloned() else { return };
        self.leave_screens();
        let (Some(player), Some(playing)) = (&mut self.player, &mut self.playing) else { return };
        let start = if playing.request.live { 0.0 } else { playing.state.position };
        // Words of what was shown here stay behind.
        playing.asked = Default::default();
        crate::translation::stop();
        playing.words = Default::default();
        let (session, talk) = Session::new(&device, playing, &player.tracks());
        player.set_cast(Some(session));
        self.spawn(talk);
        self.stop_upscaling();
        self.show_loading(format!("Connecting to {}", device.name));
        self.play_again(start);
        self.show_player();
    }

    /// Goes on in this window from where the TV was.
    pub fn end_cast(&mut self, problem: Option<Problem>) {
        let (Some(player), Some(playing)) = (&mut self.player, &mut self.playing) else { return };
        let Some(name) = player.cast().map(|session| session.name.clone()) else { return };
        let start = if playing.request.live { 0.0 } else { playing.state.position };
        let paused = playing.state.paused || problem == Some(Problem::Ended);
        player.set_cast(None);
        let line = playing.request.subtitle.clone();
        self.show_loading(line);
        self.play_again(start);
        if let Some(player) = self.player.as_ref().filter(|_| paused) {
            player.set_paused(true);
        }
        match problem {
            Some(Problem::Unreachable) => self.toast(&format!("{name} can't be reached. It plays here again")),
            Some(Problem::CannotPlay) => self.toast("The TV can't play this file. Another stream may work"),
            Some(Problem::Ended) => self.toast(&format!("Stopped on {name}")),
            None => {}
        }
        self.show_player();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn file(url: &str, language: &str) -> Subtitle {
        Subtitle { url: url.into(), language: language.into(), name: String::new() }
    }

    #[test]
    fn finds_the_same_subtitles_for_the_tv() {
        let files = [file("http://x/1", "ell"), file("http://x/2", "eng"), file("http://x/3", "eng")];
        let own = Track { language: "en".into(), ..Track::default() };
        assert_eq!(same_words(&own, &files), Some(1));
        let chosen = Track { language: "eng".into(), file: Some("http://x/3".into()), ..Track::default() };
        assert_eq!(same_words(&chosen, &files), Some(2));
        assert_eq!(same_words(&Track { language: "fr".into(), ..Track::default() }, &files), None);
    }
}
