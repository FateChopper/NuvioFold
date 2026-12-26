//! Playing a video, from the chosen stream to the end.

mod ahead;
#[cfg(not(target_os = "android"))]
pub mod bar;
mod keys;
mod sheet;
#[cfg(not(target_os = "android"))]
mod words;

use std::time::{Duration, Instant};

use nuvio_core::streams::Stream;
use slint::TimerMode;

use crate::Screen;
use crate::app::{App, model, post, with};
use crate::debrid;
use crate::intros::{Span, in_credits};
use crate::panels::{Panel, Sleep, Tuning, is_credits};
use crate::party;
use crate::player::{Chapter, PlayRequest, Player, State, Subtitle, Track, skip};
#[cfg(not(target_os = "android"))]
use crate::repairs::Step;
use crate::settings::languages;
use crate::sources;
use crate::store::Progress;
use crate::titles::{Episode, Title, today};
use crate::together::media_of;
use crate::torrents;
use crate::upscale::is_anime;
#[cfg(not(target_os = "android"))]
use crate::upscale::sharpener;
use crate::usenet;
pub use ahead::Ahead;
pub use sheet::Sheet;

/// How long a stream may take to show its first picture while there are others to try.
const SLOWEST: Duration = Duration::from_secs(30);
const HIDE_AFTER: Duration = Duration::from_secs(4);
/// How many episodes start by themselves before it asks whether someone still watches.
const UNATTENDED: u32 = 3;
/// How long a film that ended stands still to offer a similar one, when its credits weren't known.
const OFFER_AFTER: Duration = Duration::from_secs(15);

/// Whether the credits run, as far as someone marked them or a chapter names them. It is never guessed from
/// the time that is left, so that nothing covers the last scene.
fn credits_run(chapters: &[Chapter], spans: &[Span], position: f64, duration: f64) -> bool {
    let chapter = chapters.iter().rfind(|chapter| chapter.start <= position);
    // Opening credits have such names too.
    position > duration * 0.5
        && (in_credits(spans, position) || chapter.is_some_and(|chapter| is_credits(&chapter.title)))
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
    /// What is played, to leave it out when it gives up.
    stream: Stream,
    pub request: PlayRequest,
    /// When the player got its address.
    opening: Option<Instant>,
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
    /// When the controls came up.
    raised_at: Instant,
    saved: Instant,
    volume: Option<(String, Instant)>,
    pub finished: bool,
    /// The credits were seen running, with the button for what comes next.
    offered: bool,
    /// The film is over since then, and the similar one is offered.
    rests: Option<Instant>,
    pub tuning: Tuning,
    #[cfg(not(target_os = "android"))]
    missed: Option<words::Missed>,
    /// The subtitles at the top were found or chosen.
    #[cfg(not(target_os = "android"))]
    top_chosen: bool,
    #[cfg(not(target_os = "android"))]
    pub words: crate::subtitles::Words,
    #[cfg(not(target_os = "android"))]
    pub asked: crate::dictionary::Asked,
    /// The most bytes that arrived in a second.
    pub fastest: f64,
    /// When the upscaler last looked at the picture.
    #[cfg(not(target_os = "android"))]
    upscaled: Instant,
    /// How much the picture is sharpened, in percent.
    #[cfg(not(target_os = "android"))]
    sharpened: u32,
    #[cfg(not(target_os = "android"))]
    repair: crate::repairs::Repair,
    #[cfg(not(target_os = "android"))]
    _awake: Option<keepawake::KeepAwake>,
}

#[cfg(not(target_os = "android"))]
impl Playing {
    /// The episode, or the programme of a channel.
    pub fn subtitle(&self) -> &str {
        &self.request.subtitle
    }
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

/// For a line to read from the sofa: "42 min" or "1 h 5 min".
fn spelled(seconds: f64) -> String {
    let minutes = (seconds.max(0.0) / 60.0).ceil() as u64;
    match (minutes / 60, minutes % 60) {
        (0, minutes) => format!("{minutes} min"),
        (hours, 0) => format!("{hours} h"),
        (hours, minutes) => format!("{hours} h {minutes} min"),
    }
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

/// Whether an address leads to a stream on a network. Others would open files or devices on this machine.
pub fn is_stream(url: &str, live: bool) -> bool {
    let scheme = url.split_once("://").map(|(scheme, _)| scheme.to_ascii_lowercase()).unwrap_or_default();
    matches!(scheme.as_str(), "http" | "https" | "rtmp" | "rtmps" | "rtsp")
        || live && matches!(scheme.as_str(), "udp" | "rtp")
}

impl App {
    /// Covers the screen with the title's art and the loading animation.
    pub fn show_loading(&self, line: String) {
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
        let (episode, from) = self.sheet.as_ref().map(|sheet| (sheet.episode.clone(), sheet.from)).unwrap_or_default();
        self.start_episode(stream, episode, from);
    }

    /// Whether friends may hear of this: not from a home server, nor from an add-on that says it is for adults.
    fn may_share(&self, stream: &Stream) -> bool {
        let hidden = |source: &sources::Source| {
            source.manifest.behavior_hints.adult || crate::servers::is_server(&source.manifest.transport_url)
        };
        let mut from = self.sources.iter().filter(|source| source.manifest.id == stream.addon_id);
        !self.is_live() && self.title.kind != crate::cloud::KIND && !stream.from_server && !from.any(hidden)
    }

    /// Plays `from` there, or where it was left.
    pub fn start_episode(&mut self, stream: Stream, episode: Option<Episode>, from: Option<f64>) {
        self.sheet_turn += 1;
        let turn = self.sheet_turn;
        let video = episode.as_ref().map_or(&self.title.id, |episode| &episode.id);
        let resume = self
            .store
            .data
            .progress_of(video)
            .filter(|progress| !progress.watched)
            .map_or(0.0, |progress| progress.position - 4.0);
        let resume = from.unwrap_or(resume);
        let media = media_of(&self.title, episode.as_ref(), Some(&stream));
        let resume = party::position(&media).unwrap_or(resume);
        let today = today();
        let shuffled = self.shuffled_after(episode.as_ref());
        let next = episode
            .as_ref()
            .filter(|_| self.shuffle.is_none())
            .and_then(|episode| self.details.as_ref()?.after(&episode.id))
            .filter(|next| !next.is_coming(&today))
            .cloned()
            // Without a connection the next one is among the downloads.
            .or_else(|| self.downloads.after(&self.title, episode.as_ref().filter(|_| self.shuffle.is_none())?))
            .or(shuffled);
        let suggestion = self.suggestion().filter(|_| episode.is_none());
        #[cfg(target_os = "android")]
        if let Some(player) = &mut self.player {
            player.stop();
        }
        let settings = &self.store.data.settings;
        let torrent = stream.is_unresolved_torrent();
        let release = stream.is_usenet().then(|| (stream.clone(), episode.clone()));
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
            about: match &episode {
                Some(episode) if !episode.overview.trim().is_empty() => episode.overview.trim().to_owned(),
                _ if self.is_live() => String::new(),
                _ => self.title.overview.trim().to_owned(),
            },
            facts: if episode.is_none() { self.title.facts().join("  ·  ") } else { String::new() },
            subtitles: stream.subtitles.iter().map(subtitle).collect(),
            audio_language: languages(&settings.audio_language, &settings.audio_language_2),
            subtitle_language: languages(&settings.subtitle_language, &settings.subtitle_language_2),
            settings: settings.clone(),
            anime: is_anime(&self.title),
            #[cfg(not(target_os = "android"))]
            art: self.title.backdrop.clone().or_else(|| self.title.poster.clone()),
            #[cfg(not(target_os = "android"))]
            live: self.is_live(),
            #[cfg(target_os = "android")]
            models: self.models.folder.as_ref().map(|folder| folder.to_string_lossy().into_owned()),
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
            opening: None,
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
            raised_at: Instant::now(),
            saved: Instant::now(),
            volume: None,
            finished: false,
            offered: false,
            rests: None,
            tuning: Tuning::default(),
            #[cfg(not(target_os = "android"))]
            missed: None,
            #[cfg(not(target_os = "android"))]
            top_chosen: false,
            #[cfg(not(target_os = "android"))]
            words: Default::default(),
            #[cfg(not(target_os = "android"))]
            asked: Default::default(),
            fastest: 0.0,
            #[cfg(not(target_os = "android"))]
            upscaled: Instant::now(),
            #[cfg(not(target_os = "android"))]
            sharpened: 0,
            #[cfg(not(target_os = "android"))]
            repair: Default::default(),
            episode: episode.clone(),
            request: request.clone(),
            stream: stream.clone(),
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
        #[cfg(not(target_os = "android"))]
        self.upscaler.take_models(&self.models);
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
        let early = self.ahead.take_if(|ahead| ahead.is_for(&video)).and_then(Ahead::subtitles);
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
            let subtitles = async {
                match early {
                    Some(early) => early.await.unwrap_or_default(),
                    None => sources::subtitles(&client, &sources, &kind, &video).await,
                }
            };
            let subtitles = tokio::time::timeout(Duration::from_secs(6), subtitles);
            let mut request = request;
            let url = async {
                if let Some((stream, episode)) = release {
                    torrents.stop().await;
                    let opened = usenet::open(&stream, episode.as_ref()).await?;
                    request.headers.clear();
                    request.subtitles.extend(opened.subtitles.into_iter().map(|(url, language)| Subtitle {
                        url,
                        language,
                        name: String::new(),
                    }));
                    return Ok(opened.url);
                }
                usenet::stop().await;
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
        let (about, facts) = (playing.request.about.clone(), playing.request.facts.clone());
        let live = self.is_live();
        let (next, episodes) = (live || playing.next.is_some(), live || playing.episode.is_some());
        #[cfg(not(target_os = "android"))]
        self.end_wall();
        self.show_loading(subtitle.clone());
        self.screen = Screen::Player;
        (self.zone, self.row, self.col) = (1, 0, 1);
        self.ui(|ui| {
            ui.set_player_title(title.into());
            ui.set_player_subtitle(subtitle.into());
            ui.set_player_about(about.into());
            ui.set_player_facts(facts.into());
            ui.set_player_scene(false);
            ui.set_player_ends("".into());
            ui.set_player_status("".into());
            ui.set_player_live(live);
            ui.set_player_has_next(next);
            ui.set_player_has_episodes(episodes);
            ui.set_player_controls(false);
            ui.set_player_held(false);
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
        self.pause_music(true);
        // The files of downloads are named by the app itself.
        let ours = self.downloads.list.iter().any(|download| download.link().as_deref() == Some(request.url.as_str()));
        if !is_stream(&request.url, self.is_live()) && !(ours && request.url.starts_with("file://")) {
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
                    {
                        player.mark_words(&self.data_folder.join("models"));
                        let files = shader_files(&self.data_folder);
                        player.shaders(&files, !files.is_empty());
                    }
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
            #[cfg(not(target_os = "android"))]
            {
                player.use_processor(false);
                playing.repair = Default::default();
            }
            crate::translation::stop();
            crate::hearing::reset();
            player.play(&request);
            playing.request = request;
            playing.opening = Some(Instant::now());
            self.tune();
        }
    }

    pub fn play_failed(&mut self, reason: &str) {
        eprintln!("Playback failed: {reason}");
        if self.another_stream() {
            return;
        }
        let what = if self.is_live() { "This channel" } else { "This stream" };
        // Whoever chose it can choose again.
        let list = self.has_sheet().then(|| self.playing.as_ref().and_then(|playing| playing.episode.clone()));
        self.leave_player();
        if let Some(episode) = list {
            self.show_streams(episode, false, None);
        }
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
        #[cfg(not(target_os = "android"))]
        if let Some(problem) = player.cast().and_then(crate::cast::Session::problem) {
            return self.end_cast(Some(problem));
        }
        let last = playing.state.position;
        playing.state = player.state();
        if playing.state.error.is_some() && playing.state.position <= 0.0 {
            // mpv forgets it with the video, and another stream goes on from there.
            playing.state.position = last;
        }
        #[cfg(not(target_os = "android"))]
        {
            playing.fastest = playing.fastest.max(player.line_speed());
        }
        if let Some(error) = playing.state.error.clone() {
            #[cfg(not(target_os = "android"))]
            if player.was_readable() {
                let played = playing.repair.position;
                if played == 0.0 && playing.request.start > 0.0 {
                    eprintln!("This server can't start in the middle, so the video starts over: {error}");
                    return self.play_again(0.0);
                }
                if playing.repair.failed() {
                    eprintln!("Playback failed, so the processor decodes now: {error}");
                    player.use_processor(true);
                    let live = self.title.kind == crate::channels::KIND;
                    let start = if live { 0.0 } else { played.max(playing.request.start) };
                    return self.play_again(start);
                }
            }
            return self.play_failed(&error);
        }
        // Android's player looks at the clock itself, because it alone knows when its first picture is there.
        #[cfg(not(target_os = "android"))]
        let waits = player.cast().is_none();
        #[cfg(target_os = "android")]
        let waits = true;
        let slow = waits && !playing.started && playing.opening.is_some_and(|since| since.elapsed() > SLOWEST);
        if slow && self.may_give_up() && self.another_stream() {
            return;
        }
        let (Some(player), Some(playing)) = (&mut self.player, &mut self.playing) else { return };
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
            #[cfg(not(target_os = "android"))]
            if playing.repair.open(player.kind(), &mut self.store.data.repairs) {
                player.use_processor(true);
                self.store.save();
            }
        }
        #[cfg(not(target_os = "android"))]
        if let Some(line) = player.line().filter(|_| playing.panel.is_none()) {
            playing.asked.line = line;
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
                #[cfg(not(target_os = "android"))]
                let from = playing.state.position;
                playing.state.position = target;
                #[cfg(not(target_os = "android"))]
                self.went(from, target);
            }
        }
        self.tell_what_plays();
        self.scrobble();
        #[cfg(not(target_os = "android"))]
        self.keep_up();
        let leads = party::seen().is_none_or(|seen| seen.host || !seen.in_step);
        let Some(playing) = &mut self.playing else { return };
        let state = &playing.state;
        playing.offered |= credits_run(&playing.chapters, &playing.spans, state.position, state.duration);
        if !state.ended {
            playing.rests = None;
        }
        self.ask_ahead();
        #[cfg(not(target_os = "android"))]
        self.keep_words();
        #[cfg(not(target_os = "android"))]
        let held = self.bar_is_held() || self.casts_to().is_some();
        #[cfg(target_os = "android")]
        let held = false;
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
        // Paused, the scene takes the place of the controls.
        let gives_way = !playing.state.paused || self.store.data.settings.pause_scene;
        if playing.controls && idle && gives_way && playing.panel.is_none() && playing.started && !held {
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
        {
            self.repair();
            self.upscale();
            self.tend_subtitles();
        }
        self.show_player();
    }

    /// Opens the same stream once more.
    #[cfg(not(target_os = "android"))]
    pub fn play_again(&mut self, start: f64) {
        if let (Some(player), Some(playing)) = (&mut self.player, &mut self.playing) {
            playing.opened = false;
            playing.started = false;
            playing.opening = Some(Instant::now());
            playing.request.start = start;
            player.play(&playing.request);
        }
    }

    /// Looks after a video that plays without its picture.
    #[cfg(not(target_os = "android"))]
    fn repair(&mut self) {
        let (Some(player), Some(playing)) = (&mut self.player, &mut self.playing) else { return };
        if !playing.opened || playing.state.paused || playing.state.waiting {
            return;
        }
        let (blind, mute) = player.lost();
        let mute = mute && !blind && !std::mem::replace(&mut playing.repair.told, mute);
        match playing.repair.look(playing.state.position, !blind, &mut self.store.data.repairs) {
            Some(Step::Processor) => player.use_processor(true),
            Some(Step::GiveUp) => return self.play_failed("Its picture can't be shown."),
            None => {}
        }
        if mute {
            self.toast("The sound of this video can't be played here.");
        }
    }

    /// Keeps the upscaler's model right for the video, the window and the computer's speed.
    #[cfg(not(target_os = "android"))]
    fn upscale(&mut self) {
        let screen = self.screen_rate();
        let (Some(player), Some(playing)) = (&mut self.player, &mut self.playing) else { return };
        if !playing.opened || playing.state.paused || playing.upscaled.elapsed() < UPSCALE_EVERY {
            return;
        }
        playing.upscaled = Instant::now();
        // Newer models that this graphics card can't read make way for the ones in the app.
        if player.shaders_failed() && shader_files(&self.data_folder).is_empty() {
            let set = self.upscaler.newer().then(|| self.upscaler.set());
            match set {
                Some(_) => {}
                None if !self.upscaler.plain() => self.upscaler.go_plain(),
                None => return,
            }
            self.stop_upscaling();
            if let Some(set) = set {
                self.reject_models(set);
                self.upscaler.take_models(&self.models);
            }
            return;
        }
        player.pace(screen);
        let Some(picture) = player.picture() else { return };
        let settings = &self.store.data.settings;
        // mpv draws only the frames of the film when others are filled in, but none may hold up the next picture.
        // Without that, an even pace draws every picture of the screen.
        let even = settings.smooth_motion && picture.pictures == 0.0;
        let rate = if picture.pictures > 0.0 { picture.pictures * 2.0 } else { picture.frame_rate.max(24.0) };
        player.scale_finely(settings.fine_picture, 1000.0 / screen.filter(|_| even).unwrap_or(rate));
        let (mode, anime) = (self.store.data.settings.upscaling, playing.request.anime);
        let was_on = self.upscaler.on();
        let sharpen = match self.upscaler.plain() {
            true => 0,
            false => settings.sharpness.percent(mode, anime, picture.stretched()),
        };
        let sharpened = std::mem::replace(&mut playing.sharpened, sharpen) != sharpen;
        if self.upscaler.choose(mode, anime, picture, player.frame_time()) || sharpened {
            if self.upscaler.on() != was_on {
                player.copy_frames(!was_on);
            }
            self.show_shaders();
        }
    }

    #[cfg(not(target_os = "android"))]
    pub fn stop_upscaling(&mut self) {
        let sharpened = self.playing.as_mut().is_some_and(|playing| std::mem::take(&mut playing.sharpened) > 0);
        if self.upscaler.on() || sharpened {
            self.upscaler.restart();
            if let Some(player) = &self.player {
                player.copy_frames(false);
            }
            self.show_shaders();
        }
    }

    /// Gives mpv the upscaler's models, the user's own shaders after them, and the sharpening.
    #[cfg(not(target_os = "android"))]
    fn show_shaders(&self) {
        let folder = self.data_folder.join("models");
        let sharpen = self.playing.as_ref().map_or(0, |playing| playing.sharpened);
        let own = self.upscaler.files(&folder).and_then(|files| Ok((files, sharpener(sharpen, &folder)?)));
        let (mut files, sharpener) = own.unwrap_or_else(|error| {
            eprintln!("The upscaling models can't be saved: {error}");
            Default::default()
        });
        files.extend(shader_files(&self.data_folder));
        let heavy = !files.is_empty();
        files.extend(sharpener);
        if let Some(player) = &self.player {
            player.shaders(&files, heavy);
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
            playing.rests.is_some() || credits_run(&playing.chapters, &playing.spans, state.position, state.duration)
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
            (Some(on), _) => (crate::clock::at(on.start), crate::clock::at(on.end)),
            (None, true) => (String::new(), "Live".to_owned()),
            _ if known => (clock(position), format!("-{}", clock(state.duration - position))),
            _ => Default::default(),
        };
        let line = on.map(|on| on.title);
        let scene = self.store.data.settings.pause_scene
            && state.paused
            && !loading
            && !playing.controls
            && playing.panel.is_none()
            && playing.rests.is_none();
        let (remains, ends) = if known {
            let left = (state.duration - position) / self.player.as_ref().map_or(1.0, Player::speed).max(0.1);
            let end = crate::clock::later(left);
            (format!("{} left, ends at {end} if you continue now", spelled(left)), format!("Ends at {end}"))
        } else {
            Default::default()
        };
        let now = crate::clock::now();
        #[cfg(not(target_os = "android"))]
        let cast = self.casts_to().filter(|_| !loading).unwrap_or_default().to_owned();
        #[cfg(not(target_os = "android"))]
        if let Some(player) = &self.player {
            player.hide_subtitles(scene);
        }
        self.ui(|ui| {
            #[cfg(not(target_os = "android"))]
            ui.set_player_cast(cast.into());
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
            ui.set_player_ends(ends.into());
            ui.set_player_remains(remains.into());
            ui.set_player_scene(scene);
            ui.set_player_skip(button.into());
            ui.set_player_panel_title(panel.into());
            ui.set_track_scroll(playing.track_scroll as i32);
            if slint::Model::iter(&ui.get_player_tracks()).ne(rows.iter().cloned()) {
                ui.set_player_tracks(model(rows));
            }
        });
        #[cfg(not(target_os = "android"))]
        self.show_bar();
        if none && self.zone == 3 {
            (self.zone, self.col) = (1, 1);
            self.show_focus();
        }
    }

    pub fn show_controls(&mut self) {
        if let Some(playing) = &mut self.playing {
            playing.active = Instant::now();
            if !playing.controls {
                (playing.controls, playing.raised_at) = (true, Instant::now());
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
        if self.playing.as_ref().is_some_and(|playing| playing.rests.is_some()) {
            return self.rest();
        }
        self.keep_position();
        let Some(playing) = &self.playing else { return };
        let (state, next) = (&playing.state, playing.next.is_some());
        let left = state.duration - state.position;
        if state.duration > 0.0 && left > 90.0 && left > state.duration * 0.1 {
            // The connection broke, or the file is cut. Another episode wouldn't help.
            if self.another_stream() {
                return;
            }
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
        } else if !next && playing.suggestion.is_some() && !playing.offered {
            self.rest();
        } else {
            self.leave_player();
        }
    }

    /// Offers a similar film for a moment over the last picture.
    fn rest(&mut self) {
        let Some(playing) = &mut self.playing else { return };
        match playing.rests {
            None => {
                playing.rests = Some(Instant::now());
                (playing.controls, playing.panel) = (false, None);
                self.show_player();
                self.zone = 3;
                self.show_focus();
            }
            Some(since) if since.elapsed() > OFFER_AFTER => self.leave_player(),
            Some(_) => self.show_player(),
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
        let group = playing.stream.behavior_hints.binge_group.clone();
        self.tell_server();
        self.end_scrobble();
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
        self.end_scrobble();
        self.ticker.stop();
        if let Some(player) = &mut self.player {
            player.stop();
        }
        crate::translation::stop();
        party::playing(None);
        self.together.follow = false;
        let last = self.playing.take().and_then(|playing| playing.episode);
        #[cfg(not(target_os = "android"))]
        {
            self.end_search();
            self.desktop = None;
            if self.large.is_some() {
                self.toggle_mini();
            }
        }
        let torrents = self.torrents.clone();
        self.spawn(async move {
            tokio::join!(torrents.stop(), usenet::stop());
        });
        self.ui(|ui| {
            ui.set_buffering(false);
            ui.set_opening(false);
        });
        if self.is_live() {
            self.sheet_turn += 1;
            if self.back_to_wall() {
                return;
            }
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

#[cfg(test)]
mod tests {
    use super::*;
    use crate::intros::Kind;

    #[test]
    fn the_credits_are_never_guessed() {
        let chapter = |title: &str, start| Chapter { title: title.into(), start };
        let marked = [Span { kind: Kind::Credits, start: 5000.0, end: 5300.0 }];
        assert!(!credits_run(&[], &[], 5390.0, 5400.0));
        assert!(!credits_run(&[], &marked, 4999.0, 5400.0));
        assert!(credits_run(&[], &marked, 5001.0, 5400.0));
        // A scene after the credits is left alone.
        assert!(!credits_run(&[], &marked, 5301.0, 5400.0));
        let chapters = [chapter("Credits", 0.0), chapter("Film", 60.0), chapter("End Credits", 5100.0)];
        assert!(!credits_run(&chapters, &[], 30.0, 5400.0));
        assert!(!credits_run(&chapters, &[], 5000.0, 5400.0));
        assert!(credits_run(&chapters, &[], 5200.0, 5400.0));
    }

    #[test]
    fn times_read_naturally() {
        assert_eq!(clock(5.9), "0:05");
        assert_eq!(clock(3723.0), "1:02:03");
        assert_eq!(clock(-3.0), "0:00");
        assert_eq!(minutes(61.0), "2m");
        assert_eq!(minutes(3900.0), "1h 5m");
    }
}
