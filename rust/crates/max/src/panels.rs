//! The panel beside the player's controls: tracks, episodes, and what can be changed while watching.

use std::time::{Duration, Instant};

use crate::app::App;
use crate::input::follow;
use crate::playback::clock;
use crate::player::Player;
use crate::settings::SUBTITLE_COLOURS;
use crate::titles::Episode;
use crate::TrackRow;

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
    /// Whether someone still watches, before another episode starts by itself.
    Still,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum More {
    Sleep,
    Picture,
    SubtitleDelay,
    SubtitleSize,
    SubtitleColour,
    SubtitleBox,
    SubtitleLift,
    AudioDelay,
    Night,
    Chapters,
    Info,
}

const MORE: &[More] = &[
    More::Sleep,
    More::Picture,
    More::SubtitleSize,
    More::SubtitleColour,
    More::SubtitleBox,
    More::SubtitleLift,
    More::SubtitleDelay,
    More::AudioDelay,
    More::Night,
    More::Chapters,
    More::Info,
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
        MORE.iter().copied().filter(|row| *row != More::Chapters || chapters).collect()
    }

    /// The episodes that are out, for the list in the player.
    pub fn panel_episodes(&self) -> Vec<Episode> {
        let today = chrono::Local::now().format("%Y-%m-%d").to_string();
        let all = self.details.iter().flat_map(|details| &details.episodes);
        all.filter(|episode| !episode.is_coming(&today)).cloned().collect()
    }

    /// The name of the open panel and its rows.
    pub fn panel_rows(&self) -> (&'static str, Vec<TrackRow>) {
        let Some(playing) = &self.playing else { return ("", Vec::new()) };
        let row = |title: &str, value: &str, selected: bool| TrackRow { title: title.into(), value: value.into(), selected };
        let Some(panel) = playing.panel else { return ("", Vec::new()) };
        match panel {
            Panel::Speed => {
                let speed = self.player.as_ref().map_or(1.0, Player::speed);
                ("Speed", SPEEDS.iter().map(|value| row(&format!("{value}×"), "", (value - speed).abs() < 0.01)).collect())
            }
            Panel::Audio | Panel::Subtitles => {
                let audio = panel == Panel::Audio;
                let tracks = playing.tracks.iter().filter(|track| track.audio == audio);
                let off = (!audio)
                    .then(|| row("Off", "", !playing.tracks.iter().any(|track| !track.audio && track.selected)));
                let rows = off.into_iter().chain(tracks.map(|track| row(&track.title, "", track.selected))).collect();
                (if audio { "Audio" } else { "Subtitles" }, rows)
            }
            Panel::Episodes => {
                let now = playing.episode.as_ref().map(|episode| episode.id.as_str());
                let rows = self.panel_episodes().into_iter().map(|episode| {
                    let seen = self.store.data.is_watched(&playing.title.id, Some((episode.season, episode.number)));
                    row(&format!("{}. {}", episode.number, episode.name), if seen { "Watched" } else { "" }, now == Some(episode.id.as_str()))
                        .in_season(episode.season)
                });
                ("Episodes", rows.collect())
            }
            Panel::Chapters => {
                let position = playing.state.position;
                let now = playing.chapters.iter().rposition(|chapter| chapter.start <= position + 0.2);
                let rows = playing.chapters.iter().enumerate().map(|(at, chapter)| {
                    let name = if chapter.title.is_empty() { format!("Chapter {}", at + 1) } else { chapter.title.clone() };
                    row(&name, &clock(chapter.start), now == Some(at))
                });
                ("Chapters", rows.collect())
            }
            Panel::Info => {
                let facts = self.player.as_ref().map(Player::facts).unwrap_or_default();
                ("About this video", facts.iter().map(|(name, value)| row(name, value, false)).collect())
            }
            Panel::Still => {
                let next = playing.next.as_ref().map(|next| format!("Yes, play {}", next.code())).unwrap_or_default();
                ("Are you still watching?", vec![row(&next, "", false), row("No, stop here", "", false)])
            }
            Panel::More => {
                let (settings, tuning) = (&self.store.data.settings, &playing.tuning);
                let on = |on: bool| if on { "On" } else { "Off" };
                let delay = |seconds: f64| if seconds.abs() < 0.01 { "None".to_owned() } else { format!("{seconds:+.2} s") };
                let rows = self.more_rows().into_iter().map(|more| match more {
                    More::Sleep => row("Sleep timer", &self.sleep_name(), false),
                    More::Picture => row("Picture", tuning.picture.name(), false),
                    More::SubtitleSize => row("Subtitle size", &format!("{}%", settings.subtitle_size), false),
                    More::SubtitleColour => row("Subtitle colour", &settings.subtitle_colour, false),
                    More::SubtitleBox => row("Subtitle background", on(settings.subtitle_box), false),
                    More::SubtitleLift => {
                        let lift = settings.subtitle_lift;
                        row("Subtitle position", &if lift == 0 { "At the bottom".into() } else { format!("{lift}% higher") }, false)
                    }
                    More::SubtitleDelay => row("Subtitle delay", &delay(tuning.subtitle_delay), false),
                    More::AudioDelay => row("Audio delay", &delay(tuning.audio_delay), false),
                    More::Night => row("Night mode", on(settings.night_mode), false),
                    More::Chapters => row("Chapters", &playing.chapters.len().to_string(), false),
                    More::Info => row("About this video", "", false),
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
            Panel::Chapters | Panel::Info => {
                self.open_panel(Panel::More);
                let from = if panel == Panel::Info { More::Info } else { More::Chapters };
                self.row = self.more_rows().iter().position(|more| *more == from).unwrap_or(0);
                if let Some(playing) = &mut self.playing {
                    playing.track_scroll = follow(0, self.row, ROWS);
                }
            }
            _ => {
                (self.zone, self.col) = (
                    1,
                    match panel {
                        Panel::Audio => 4,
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
        let Some(more) = self.more_rows().get(self.row).copied().filter(|_| open == Some(Panel::More)) else { return false };
        if matches!(more, More::Chapters | More::Info) {
            return false;
        }
        self.step_more(more, forward);
        true
    }

    fn step_more(&mut self, more: More, forward: bool) {
        use crate::settings::{Setting, step};
        let sign = if forward { 1.0 } else { -1.0 };
        let setting = match more {
            More::SubtitleSize => Some(Setting::SubtitleSize),
            More::SubtitleColour => Some(Setting::SubtitleColour),
            More::SubtitleBox => Some(Setting::SubtitleBox),
            More::SubtitleLift => Some(Setting::SubtitleLift),
            More::Night => Some(Setting::NightMode),
            _ => None,
        };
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
        }
    }

    /// OK on a row of the panel.
    pub fn choose_row(&mut self) {
        let Some(playing) = &self.playing else { return };
        let tracks = |audio: bool| playing.tracks.iter().filter(move |track| track.audio == audio);
        let player = self.player.as_ref();
        match playing.panel {
            Some(Panel::Speed) => {
                if let Some(player) = player {
                    player.set_speed(SPEEDS[self.row.min(SPEEDS.len() - 1)]);
                }
            }
            Some(Panel::Audio) => {
                if let (Some(player), Some(track)) = (player, tracks(true).nth(self.row)) {
                    player.select(true, Some(track.id));
                }
            }
            Some(Panel::Subtitles) => {
                let track = self.row.checked_sub(1).and_then(|index| tracks(false).nth(index)).map(|track| track.id);
                if let Some(player) = player {
                    player.select(false, track);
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
                if let (Some(player), Some(chapter)) = (player, playing.chapters.get(self.row)) {
                    player.seek(chapter.start);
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
                    Some(more) => self.step_more(more, true),
                    None => {}
                }
                return;
            }
            Some(Panel::Info) => return,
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

impl TrackRow {
    /// Seasons are told apart when there is more than one.
    fn in_season(self, season: i64) -> Self {
        let season = if season == 0 { "Special ".to_owned() } else { format!("S{season} E") };
        Self { title: format!("{season}{}", self.title).into(), ..self }
    }
}
