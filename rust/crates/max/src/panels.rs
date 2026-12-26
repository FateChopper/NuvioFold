//! The panel beside the player's controls: tracks, episodes, and what can be changed while watching.

use std::time::{Duration, Instant};

use crate::TrackRow;
use crate::app::App;
use crate::input::follow;
use crate::motion::Smooth;
use crate::playback::clock;
use crate::player::Player;
use crate::settings::SUBTITLE_COLOURS;
use crate::titles::{Episode, today};

pub const SPEEDS: &[f64] = &[0.5, 0.75, 1.0, 1.25, 1.5, 1.75, 2.0];
const SLEEPS: &[u64] = &[15, 30, 45, 60, 90, 120];
/// Rows of the panel that are shown at once.
pub const ROWS: usize = 8;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Panel {
    Audio,
    Subtitles,
    Speed,
    Episodes,
    More,
    Chapters,
    Info,
    Keys,
    Party,
    /// The languages that subtitles can be translated to.
    #[cfg(not(target_os = "android"))]
    Languages,
    /// The words of the last line, to look one up.
    #[cfg(not(target_os = "android"))]
    Words,
    /// What one of them means.
    #[cfg(not(target_os = "android"))]
    Meaning,
    /// The TVs that can play instead.
    #[cfg(not(target_os = "android"))]
    Screens,
    /// Whether someone still watches, before another episode starts by itself.
    Still,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum More {
    Sleep,
    Picture,
    SmoothMotion,
    #[cfg(not(target_os = "android"))]
    SubtitleTop,
    SubtitleDelay,
    SubtitleSize,
    SubtitleColour,
    SubtitleBox,
    SubtitleLift,
    AudioDelay,
    EvenVolume,
    Night,
    Party,
    Chapters,
    Info,
    #[cfg(not(target_os = "android"))]
    Cast,
    #[cfg(not(target_os = "android"))]
    Outside,
    Keys,
}

const MORE: &[More] = &[
    More::Sleep,
    More::Picture,
    More::SmoothMotion,
    #[cfg(not(target_os = "android"))]
    More::SubtitleTop,
    More::SubtitleSize,
    More::SubtitleColour,
    More::SubtitleBox,
    More::SubtitleLift,
    More::SubtitleDelay,
    More::AudioDelay,
    More::EvenVolume,
    More::Night,
    More::Party,
    More::Chapters,
    More::Info,
    #[cfg(not(target_os = "android"))]
    More::Cast,
    #[cfg(not(target_os = "android"))]
    More::Outside,
    More::Keys,
];

/// What the keyboard does while a video plays.
const KEYS: &[(&str, &str)] = &[
    ("Pause", "Space or K"),
    ("Back and forward", "Left and Right"),
    ("10 seconds back and forward", "J and L"),
    ("Picture by picture", "Comma and full stop"),
    ("Play a part again and again", "R"),
    ("Volume", "+ and −"),
    ("Sound off", "M"),
    ("Full screen", "F"),
    ("Small window", "P"),
    ("Next episode", "N"),
    ("Episodes or channels", "E"),
    ("Audio", "A"),
    ("Subtitles", "S"),
    ("Look up a word", "W"),
    ("Play on a TV", "C"),
    ("About this video", "I"),
    ("These keys", "?"),
];

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub enum Picture {
    #[default]
    Fit,
    /// Cuts off the edges.
    Fill,
    Stretch,
}

impl Picture {
    pub const ALL: [Self; 3] = [Self::Fit, Self::Fill, Self::Stretch];

    fn name(self) -> &'static str {
        match self {
            Self::Fit => "Fit",
            Self::Fill => "Fill the screen",
            Self::Stretch => "Stretch",
        }
    }
}

/// When the video pauses for the night.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Sleep {
    At(Instant),
    EndOfVideo,
}

/// What is changed for this video only.
#[derive(Debug, Clone, Copy, Default)]
pub struct Tuning {
    pub picture: Picture,
    pub subtitle_delay: f64,
    pub audio_delay: f64,
    /// The track of the subtitles at the top.
    pub top: Option<i64>,
    /// The controls are shown, so subtitles stay above them.
    pub raised: bool,
}

pub fn is_credits(name: &str) -> bool {
    let name = name.trim().to_lowercase();
    ["credits", "end credits", "ending", "outro", "ed", "closing", "closing credits"].contains(&name.as_str())
}

impl App {
    fn sleep_name(&self) -> String {
        match self.sleep {
            None => "Off".into(),
            Some(Sleep::EndOfVideo) => "When this ends".into(),
            Some(Sleep::At(when)) => match when.saturating_duration_since(Instant::now()).as_secs().div_ceil(60) {
                1 => "In 1 minute".into(),
                minutes => format!("In {minutes} minutes"),
            },
        }
    }

    fn step_sleep(&mut self, forward: bool) {
        let now = match self.sleep {
            None => 0,
            Some(Sleep::EndOfVideo) => SLEEPS.len() + 1,
            Some(Sleep::At(when)) => {
                let left = when.saturating_duration_since(Instant::now()).as_secs().div_ceil(60);
                SLEEPS.iter().position(|minutes| left <= *minutes).unwrap_or(SLEEPS.len() - 1) + 1
            }
        };
        let count = SLEEPS.len() + 2;
        let next = (now + if forward { 1 } else { count - 1 }) % count;
        self.sleep = match next {
            0 => None,
            next if next > SLEEPS.len() => Some(Sleep::EndOfVideo),
            next => Some(Sleep::At(Instant::now() + Duration::from_secs(SLEEPS[next - 1] * 60))),
        };
    }

    fn more_rows(&self) -> Vec<More> {
        let chapters = self.playing.as_ref().is_some_and(|playing| playing.chapters.len() > 1);
        let live = self.is_live();
        #[cfg(not(target_os = "android"))]
        let words =
            self.playing.as_ref().map_or(0, |playing| playing.tracks.iter().filter(|track| !track.audio).count());
        let there = |row: &More| match row {
            More::Chapters => chapters,
            More::Party => !live,
            More::Keys => !self.tv,
            #[cfg(not(target_os = "android"))]
            More::Cast => self.can_cast(),
            #[cfg(not(target_os = "android"))]
            More::Outside => self.casts_to().is_none() && self.other_player().is_some(),
            #[cfg(not(target_os = "android"))]
            More::SubtitleTop => words > 0,
            _ => true,
        };
        MORE.iter().copied().filter(there).collect()
    }

    /// The episodes that are out, for the list in the player.
    pub fn panel_episodes(&self) -> Vec<Episode> {
        let today = today();
        let all = self.details.iter().flat_map(|details| &details.episodes);
        all.filter(|episode| !episode.is_coming(&today)).cloned().collect()
    }

    pub fn episode_rows(&self) -> Vec<TrackRow> {
        let Some(playing) = &self.playing else { return Vec::new() };
        let now = playing.episode.as_ref().map(|episode| episode.id.as_str());
        let row = |episode: Episode| {
            let place = if episode.season == 0 { "Special ".to_owned() } else { format!("S{} E", episode.season) };
            let seen = self.store.data.is_watched(&playing.title.id, Some((episode.season, episode.number)));
            TrackRow {
                title: format!("{place}{}. {}", episode.number, episode.name).into(),
                value: if seen { "Watched" } else { "" }.into(),
                selected: now == Some(episode.id.as_str()),
            }
        };
        self.panel_episodes().into_iter().map(row).collect()
    }

    /// The name of the open panel and its rows.
    pub fn panel_rows(&self) -> (&'static str, Vec<TrackRow>) {
        let Some(playing) = &self.playing else { return ("", Vec::new()) };
        let row =
            |title: &str, value: &str, selected: bool| TrackRow { title: title.into(), value: value.into(), selected };
        let Some(panel) = playing.panel else { return ("", Vec::new()) };
        match panel {
            Panel::Speed => {
                let speed = self.player.as_ref().map_or(1.0, Player::speed);
                (
                    "Speed",
                    SPEEDS.iter().map(|value| row(&format!("{value}×"), "", (value - speed).abs() < 0.01)).collect(),
                )
            }
            Panel::Audio | Panel::Subtitles => {
                let audio = panel == Panel::Audio;
                let tracks = playing.tracks.iter().filter(|track| track.audio == audio);
                let off = (!audio)
                    .then(|| row("Off", "", !playing.tracks.iter().any(|track| !track.audio && track.selected)));
                #[cfg(not(target_os = "android"))]
                let more = (!audio && self.can_translate()).then(|| row("Another language", "By AI", false));
                #[cfg(target_os = "android")]
                let more = None;
                #[cfg(not(target_os = "android"))]
                let more = more.into_iter().chain(
                    (!audio && self.has_words()).then(|| row("Look up a word", if self.tv { "" } else { "W" }, false)),
                );
                let tracks = tracks.map(|track| row(&track.title, "", track.selected));
                let rows = off.into_iter().chain(tracks).chain(more).collect();
                (if audio { "Audio" } else { "Subtitles" }, rows)
            }
            Panel::Episodes if self.is_live() => ("Channels", self.channel_rows()),
            Panel::Episodes => ("Episodes", self.episode_rows()),
            Panel::Chapters => {
                let position = playing.state.position;
                let now = playing.chapters.iter().rposition(|chapter| chapter.start <= position + 0.2);
                let rows = playing.chapters.iter().enumerate().map(|(at, chapter)| {
                    let name =
                        if chapter.title.is_empty() { format!("Chapter {}", at + 1) } else { chapter.title.clone() };
                    row(&name, &clock(chapter.start), now == Some(at))
                });
                ("Chapters", rows.collect())
            }
            Panel::Info => {
                let facts = self.player.as_ref().map(Player::facts).unwrap_or_default();
                ("About this video", facts.iter().map(|(name, value)| row(name, value, false)).collect())
            }
            Panel::Keys => ("Keys", KEYS.iter().map(|(what, key)| row(what, key, false)).collect()),
            Panel::Party => {
                let lines = crate::together::lines();
                ("Watch together", lines.iter().map(|(name, value, _)| row(name, value, false)).collect())
            }
            #[cfg(not(target_os = "android"))]
            Panel::Languages => ("Translate to", self.language_rows()),
            #[cfg(not(target_os = "android"))]
            Panel::Screens => ("Play on a TV", self.screen_rows()),
            #[cfg(not(target_os = "android"))]
            Panel::Words => ("Look up a word", self.word_rows()),
            #[cfg(not(target_os = "android"))]
            Panel::Meaning => ("Meaning", self.meaning_rows()),
            Panel::Still => {
                let next = playing.next.as_ref().map(|next| format!("Yes, play {}", next.code())).unwrap_or_default();
                ("Are you still watching?", vec![row(&next, "", false), row("No, stop here", "", false)])
            }
            Panel::More => {
                let (settings, tuning) = (&self.store.data.settings, &playing.tuning);
                let on = |on: bool| if on { "On" } else { "Off" };
                let delay =
                    |seconds: f64| if seconds.abs() < 0.01 { "None".to_owned() } else { format!("{seconds:+.2} s") };
                let rows = self.more_rows().into_iter().map(|more| match more {
                    More::Sleep => row("Sleep timer", &self.sleep_name(), false),
                    More::Picture => row("Picture", tuning.picture.name(), false),
                    More::SmoothMotion => row("Smooth motion", &Smooth::of(settings).name(), false),
                    #[cfg(not(target_os = "android"))]
                    More::SubtitleTop => row("Subtitles at the top", &self.top_name(), false),
                    More::SubtitleSize => row("Subtitle size", &format!("{}%", settings.subtitle_size), false),
                    More::SubtitleColour => row("Subtitle colour", &settings.subtitle_colour, false),
                    More::SubtitleBox => row("Subtitle background", on(settings.subtitle_box), false),
                    More::SubtitleLift => {
                        let lift = settings.subtitle_lift;
                        row(
                            "Subtitle position",
                            &if lift == 0 { "At the bottom".into() } else { format!("{lift}% higher") },
                            false,
                        )
                    }
                    More::SubtitleDelay => row("Subtitle delay", &delay(tuning.subtitle_delay), false),
                    More::AudioDelay => row("Audio delay", &delay(tuning.audio_delay), false),
                    More::EvenVolume => row("Volume normalization", on(settings.even_volume), false),
                    More::Night => row("Night mode", on(settings.night_mode), false),
                    More::Party => row("Watch together", &crate::together::summary(), false),
                    More::Chapters => row("Chapters", &playing.chapters.len().to_string(), false),
                    More::Info => row("About this video", "", false),
                    #[cfg(not(target_os = "android"))]
                    More::Cast => row("Play on a TV", self.casts_to().unwrap_or_default(), false),
                    #[cfg(not(target_os = "android"))]
                    More::Outside => row("Open in another player", self.other_player().unwrap_or_default(), false),
                    More::Keys => row("Keys", "", false),
                });
                ("Playback", rows.collect())
            }
        }
    }

    pub fn open_panel(&mut self, panel: Panel) {
        let Some(playing) = &mut self.playing else { return };
        if let Some(player) = &self.player {
            playing.tracks = player.tracks();
        }
        playing.panel = Some(panel);
        let rows = self.panel_rows().1;
        self.row = rows.iter().position(|row| row.selected).unwrap_or(0);
        if let Some(playing) = &mut self.playing {
            playing.track_scroll = follow(0, self.row, ROWS);
        }
        (self.zone, self.col) = (2, 0);
        self.show_controls();
        self.show_player();
        self.show_focus();
    }

    /// Goes back to the button that opened it, or to the panel before.
    pub fn close_panel(&mut self) {
        let Some(panel) = self.playing.as_mut().and_then(|playing| playing.panel.take()) else { return };
        match panel {
            Panel::Still => return self.leave_player(),
            Panel::Chapters | Panel::Info | Panel::Keys | Panel::Party => {
                self.open_panel(Panel::More);
                let from = match panel {
                    Panel::Info => More::Info,
                    Panel::Keys => More::Keys,
                    Panel::Party => More::Party,
                    _ => More::Chapters,
                };
                self.row = self.more_rows().iter().position(|more| *more == from).unwrap_or(0);
                if let Some(playing) = &mut self.playing {
                    playing.track_scroll = follow(0, self.row, ROWS);
                }
            }
            #[cfg(not(target_os = "android"))]
            Panel::Screens => {
                self.end_search();
                self.open_panel(Panel::More);
                self.row = self.more_rows().iter().position(|more| *more == More::Cast).unwrap_or(0);
                if let Some(playing) = &mut self.playing {
                    playing.track_scroll = follow(0, self.row, ROWS);
                }
            }
            #[cfg(not(target_os = "android"))]
            Panel::Meaning => {
                self.open_panel(Panel::Words);
                self.back_to_word();
            }
            #[cfg(not(target_os = "android"))]
            Panel::Languages => {
                self.open_panel(Panel::Subtitles);
                let after = usize::from(self.has_words()) + 1;
                self.row = self.panel_rows().1.len().saturating_sub(after);
                if let Some(playing) = &mut self.playing {
                    playing.track_scroll = follow(0, self.row, ROWS);
                }
            }
            _ => {
                #[cfg(not(target_os = "android"))]
                self.end_asking();
                (self.zone, self.col) = (
                    1,
                    match panel {
                        Panel::Audio => 4,
                        #[cfg(not(target_os = "android"))]
                        Panel::Words => 5,
                        Panel::Subtitles => 5,
                        Panel::Speed => 6,
                        Panel::Episodes => 7,
                        _ => 9,
                    },
                );
            }
        }
        self.show_player();
        self.show_focus();
    }

    /// Whether the focused row changes with Left and Right.
    pub fn step_row(&mut self, forward: bool) -> bool {
        let open = self.playing.as_ref().and_then(|playing| playing.panel);
        let Some(more) = self.more_rows().get(self.row).copied().filter(|_| open == Some(Panel::More)) else {
            return false;
        };
        #[cfg(not(target_os = "android"))]
        if matches!(more, More::Outside | More::Cast) {
            return false;
        }
        if matches!(more, More::Chapters | More::Info | More::Keys | More::Party) {
            return false;
        }
        self.step_more(more, forward);
        true
    }

    fn step_more(&mut self, more: More, forward: bool) {
        use crate::settings::{Setting, step};
        let sign = if forward { 1.0 } else { -1.0 };
        let setting = match more {
            More::SmoothMotion => Some(Setting::SmoothMotion),
            More::SubtitleSize => Some(Setting::SubtitleSize),
            More::SubtitleColour => Some(Setting::SubtitleColour),
            More::SubtitleBox => Some(Setting::SubtitleBox),
            More::SubtitleLift => Some(Setting::SubtitleLift),
            More::EvenVolume => Some(Setting::EvenVolume),
            More::Night => Some(Setting::NightMode),
            _ => None,
        };
        #[cfg(not(target_os = "android"))]
        if more == More::SubtitleTop {
            self.step_top(forward);
        }
        if let Some(setting) = setting {
            let mut settings = self.store.data.settings.clone();
            self.around(|around| step(setting, &mut settings, forward, around));
            self.store.data.settings = settings;
            self.store.save();
        } else if more == More::Sleep {
            self.step_sleep(forward);
        } else if let Some(playing) = &mut self.playing {
            let tuning = &mut playing.tuning;
            match more {
                More::Picture => {
                    let at = Picture::ALL.iter().position(|picture| *picture == tuning.picture).unwrap_or(0);
                    tuning.picture = Picture::ALL[(at + if forward { 1 } else { 2 }) % 3];
                }
                More::SubtitleDelay => tuning.subtitle_delay = (tuning.subtitle_delay + 0.1 * sign).clamp(-60.0, 60.0),
                More::AudioDelay => tuning.audio_delay = (tuning.audio_delay + 0.05 * sign).clamp(-10.0, 10.0),
                _ => {}
            }
        }
        self.tune();
        self.show_player();
    }

    /// Hands the player everything that can be changed while it plays.
    pub fn tune(&self) {
        if let (Some(player), Some(playing)) = (&self.player, &self.playing) {
            let settings = &self.store.data.settings;
            let colour = SUBTITLE_COLOURS.iter().find(|(name, _)| *name == settings.subtitle_colour);
            player.tune(&playing.tuning, settings, colour.map_or("#FFFFFF", |(_, colour)| colour));
            #[cfg(not(target_os = "android"))]
            player.smooth(Smooth::of(settings), self.screen_rate());
        }
    }

    /// How many pictures the screen with the window shows each second.
    #[cfg(not(target_os = "android"))]
    pub fn screen_rate(&self) -> Option<f64> {
        use slint::ComponentHandle;
        use slint::winit_030::WinitWindowAccessor;
        let rate = |window: &slint::winit_030::winit::window::Window| {
            window.current_monitor()?.refresh_rate_millihertz().map(|rate| f64::from(rate) / 1000.0)
        };
        self.window.upgrade()?.window().with_winit_window(rate).flatten()
    }

    /// OK on a row of the panel.
    pub fn choose_row(&mut self) {
        let Some(playing) = &self.playing else { return };
        let tracks = |audio: bool| playing.tracks.iter().filter(move |track| track.audio == audio);
        let player = self.player.as_ref();
        match playing.panel {
            Some(Panel::Speed) => {
                let speed = SPEEDS[self.row.min(SPEEDS.len() - 1)];
                if self.tell_party(None, None, Some(speed))
                    && let Some(player) = &self.player
                {
                    player.set_speed(speed);
                }
            }
            Some(Panel::Audio) => {
                if let (Some(player), Some(track)) = (player, tracks(true).nth(self.row)) {
                    player.select(true, Some(track.id));
                }
            }
            Some(Panel::Subtitles) => {
                let track = self.row.checked_sub(1).and_then(|index| tracks(false).nth(index)).map(|track| track.id);
                #[cfg(not(target_os = "android"))]
                {
                    if track.is_none() && self.row > 0 {
                        // After the tracks come the languages, when there are any, and then the words.
                        let extra = self.row - 1 - tracks(false).count();
                        if extra == 0 && self.can_translate() {
                            return self.open_panel(Panel::Languages);
                        }
                        return self.open_words();
                    }
                    return self.choose_subtitles(track);
                }
                #[cfg(target_os = "android")]
                if let Some(player) = player {
                    player.select(false, track);
                }
            }
            Some(Panel::Episodes) if self.is_live() => {
                if let Some(at) = self.channels_in_player().get(self.row).copied() {
                    return self.watch(at);
                }
            }
            Some(Panel::Episodes) => {
                let Some(episode) = self.panel_episodes().into_iter().nth(self.row) else { return };
                if playing.episode.as_ref().is_some_and(|now| now.id == episode.id) {
                    return self.close_panel();
                }
                return self.play_other(episode);
            }
            Some(Panel::Chapters) => {
                let start = playing.chapters.get(self.row).map(|chapter| chapter.start);
                if let Some(start) = start.filter(|start| self.tell_party(None, Some(*start), None))
                    && let Some(player) = &self.player
                {
                    player.seek(start);
                }
                if let Some(playing) = &mut self.playing {
                    playing.panel = None;
                }
                (self.zone, self.col) = (1, 1);
                self.show_player();
                return self.show_focus();
            }
            Some(Panel::More) => {
                match self.more_rows().get(self.row).copied() {
                    Some(More::Chapters) => self.open_panel(Panel::Chapters),
                    Some(More::Info) => self.open_panel(Panel::Info),
                    Some(More::Keys) => self.open_panel(Panel::Keys),
                    #[cfg(not(target_os = "android"))]
                    Some(More::Cast) => self.open_screens(),
                    #[cfg(not(target_os = "android"))]
                    Some(More::Outside) => self.play_outside(),
                    Some(More::Party) => self.open_panel(Panel::Party),
                    Some(more) => self.step_more(more, true),
                    None => {}
                }
                return;
            }
            #[cfg(not(target_os = "android"))]
            Some(Panel::Languages) => return self.choose_language(self.row),
            #[cfg(not(target_os = "android"))]
            Some(Panel::Screens) => return self.choose_screen(self.row),
            #[cfg(not(target_os = "android"))]
            Some(Panel::Words | Panel::Meaning) => return self.choose_word(self.row),
            Some(Panel::Info | Panel::Keys) => return,
            Some(Panel::Party) => return self.use_party_line(self.row),
            Some(Panel::Still) => {
                if self.row == 0 {
                    self.unattended = 0;
                    return self.play_next();
                }
                return self.leave_player();
            }
            None => {}
        }
        self.close_panel();
    }
}

/// What Android's own player needs to show the same panels, and what it says back.
#[cfg(target_os = "android")]
impl App {
    pub fn player_extra(&self, asks: bool) -> serde_json::Map<String, serde_json::Value> {
        use serde_json::json;
        let next = self.playing.as_ref().and_then(|playing| playing.next.as_ref());
        let film = self.playing.as_ref().and_then(|playing| playing.suggestion.as_ref()).filter(|_| next.is_none());
        let suggest = film.map(crate::playback::suggest_line).unwrap_or_default();
        let live = self.is_live();
        let rows = if live {
            self.channel_rows()
        } else if self.playing.as_ref().is_some_and(|playing| playing.episode.is_some()) {
            self.episode_rows()
        } else {
            Vec::new()
        };
        let episodes: Vec<_> = rows
            .iter()
            .map(|row| json!({ "title": row.title.as_str(), "value": row.value.as_str(), "here": row.selected }))
            .collect();
        let sleep = match self.sleep {
            None => 0,
            Some(Sleep::EndOfVideo) => -1,
            Some(Sleep::At(when)) => when.saturating_duration_since(Instant::now()).as_secs().max(1) as i64,
        };
        let all = [
            ("next", json!(next.map(Episode::code).unwrap_or_default())),
            ("suggest", json!(suggest)),
            ("episodes", json!(episodes)),
            ("live", json!(live)),
            ("programme", json!(self.on_now().filter(|_| live))),
            ("sleep", json!(sleep)),
            ("ask", json!(asks)),
            ("others", json!(self.may_give_up())),
        ];
        all.into_iter().map(|(name, value)| (name.to_owned(), value)).collect()
    }

    pub fn take_changes(&mut self) {
        const SETTINGS: &[&str] = &[
            "subtitle_size",
            "subtitle_colour",
            "subtitle_box",
            "subtitle_lift",
            "even_volume",
            "night_mode",
            "smooth_motion",
            "motion_rate",
        ];
        for (name, value) in self.player.as_ref().map(Player::take_changes).unwrap_or_default() {
            match name.as_str() {
                "touched" => self.unattended = 0,
                "speed" => {
                    if let Some(playing) = &mut self.playing {
                        playing.fastest = value.parse().unwrap_or(0.0);
                    }
                }
                "sleep" => {
                    self.sleep = match value.parse::<i64>().unwrap_or(0) {
                        0 => None,
                        ..0 => Some(Sleep::EndOfVideo),
                        seconds => Some(Sleep::At(Instant::now() + Duration::from_secs(seconds as u64))),
                    };
                }
                "party" => self.use_party_line_named(&value),
                name if SETTINGS.contains(&name) => {
                    let value = serde_json::from_str(&value).unwrap_or(serde_json::Value::String(value));
                    let Ok(mut all) = serde_json::to_value(&self.store.data.settings) else { continue };
                    all[name] = value;
                    if let Ok(settings) = serde_json::from_value(all) {
                        self.store.data.settings = settings;
                        self.store.save();
                    }
                }
                _ => {}
            }
        }
    }
}
