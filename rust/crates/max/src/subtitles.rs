//! Subtitles on a computer in any language, and in step with the speech. `translation.rs` and `hearing.rs` do the work;
//! this joins them to mpv. Android's player does the same in `Words.kt`.

use std::path::PathBuf;
use std::sync::mpsc::{Receiver, TryRecvError, channel};
use std::time::{Duration, Instant};

use nuvio_core::sync::fit::Fit;
use nuvio_translate::languages::Language;
use tempfile::TempDir;

use crate::TrackRow;
use crate::app::App;
use crate::choice::{best, choices, find, missing};
use crate::hearing;
use crate::player::{Track, sound_of};
use crate::translation::{self, Source, State};

/// How long the add-ons' subtitles get to load before the video counts as having none in the viewer's language.
const SETTLED: Duration = Duration::from_secs(8);
/// How long new lines may wait for a moment without a line on the screen.
const REFRESH: Duration = Duration::from_secs(3);
/// Seconds of sound that are listened to at once, and the most that a piece may weigh with its picture.
const PIECE: f64 = 30.0;
const HEAVIEST: f64 = 96e6;

/// What is done to the subtitles of the video that plays.
#[derive(Default)]
pub struct Words {
    opened: Option<Instant>,
    decided: bool,
    translation: Option<Translation>,
    /// The part of the sound that is being listened to.
    piece: Option<Piece>,
    /// mpv can't save pieces of this video.
    deaf: bool,
    placed: Fit,
}

struct Translation {
    to: Language,
    /// The address of the add-on's file it is made from. `None` for a track of the video.
    from: Option<String>,
    folder: TempDir,
    version: u64,
    changed: Option<Instant>,
    /// Where the video was, to see jumps.
    position: f64,
    /// How often the lines before the one that comes up still have to be read.
    looks: u8,
    told: bool,
}

impl Translation {
    fn file(&self) -> PathBuf {
        self.folder.path().join("translated.srt")
    }

    fn track(&self, tracks: &[Track]) -> Option<i64> {
        let file = self.file();
        tracks.iter().find(|track| track.file.as_deref().is_some_and(|name| file == *name)).map(|track| track.id)
    }
}

struct Piece {
    folder: TempDir,
    start: f64,
    asked: Instant,
    sound: Option<Receiver<Vec<f32>>>,
}

impl App {
    /// Whether the list of subtitles offers other languages.
    pub fn can_translate(&self) -> bool {
        let tracks = self.playing.as_ref().map(|playing| playing.tracks.as_slice()).unwrap_or_default();
        !self.is_live() && tracks.iter().any(|track| !track.audio && track.whole)
    }

    /// Whether subtitles are text that is shown, so that its words can be looked up.
    pub fn has_words(&self) -> bool {
        self.playing.as_ref().is_some_and(|playing| !playing.asked.line.is_empty())
    }

    fn languages(&self) -> Vec<Language> {
        let settings = &self.store.data.settings;
        choices(&crate::settings::languages(&settings.subtitle_language, &settings.subtitle_language_2))
    }

    pub fn language_rows(&self) -> Vec<TrackRow> {
        let Some(playing) = &self.playing else { return Vec::new() };
        let now = playing.words.translation.as_ref().map(|translation| translation.to);
        let row = |language: Language| {
            let own = language.own_name != language.name;
            TrackRow {
                title: language.name.into(),
                value: if own { language.own_name } else { "" }.into(),
                selected: now == Some(language),
            }
        };
        self.languages().into_iter().map(row).collect()
    }

    pub fn choose_language(&mut self, row: usize) {
        let Some(to) = self.languages().get(row).copied() else { return };
        if let Some(playing) = &mut self.playing {
            // Leaves the list of languages and the list of subtitles.
            playing.panel = Some(crate::panels::Panel::Subtitles);
            playing.words.decided = true;
        }
        self.close_panel();
        self.translate_to(to);
    }

    /// A row of the list of subtitles, or none of them.
    pub fn choose_subtitles(&mut self, track: Option<i64>) {
        let Some(playing) = &mut self.playing else { return };
        playing.words.decided = true;
        let made = playing.words.translation.as_ref().and_then(|translation| translation.track(&playing.tracks));
        if made.is_none() || made != track {
            self.stop_translating();
        }
        if let Some(player) = &self.player {
            player.select(false, track);
        }
        self.close_panel();
    }

    fn stop_translating(&mut self) {
        let (Some(player), Some(playing)) = (&self.player, &mut self.playing) else { return };
        translation::stop();
        if let Some(old) = playing.words.translation.take() {
            player.read_ahead(None);
            if let Some(track) = old.track(&player.tracks()) {
                player.remove_file(track);
            }
        }
    }

    fn translate_to(&mut self, to: Language) {
        self.stop_translating();
        let (Some(player), Some(playing)) = (&self.player, &mut self.playing) else { return };
        let tracks = player.tracks();
        let Some(source) = best(&tracks, to) else {
            return self.player_notice(&format!("There is nothing here to translate to {}", to.name));
        };
        let Ok(folder) = tempfile::tempdir() else { return };
        player.select(false, None);
        player.fit(Fit::default());
        playing.words.placed = Fit::default();
        player.read_ahead(source.file.is_none().then_some(source.id));
        let from = source.file.clone();
        translation::start(to, find(source), from.clone().map_or(Source::Video, Source::File));
        playing.words.translation = Some(Translation {
            to,
            from,
            folder,
            version: 0,
            changed: None,
            position: f64::MIN,
            looks: 0,
            told: false,
        });
    }

    /// Four times a second while a video plays.
    pub fn tend_subtitles(&mut self) {
        if self.is_live() {
            return;
        }
        let settings = &self.store.data.settings;
        let (translates, fits) = (settings.translate, settings.fit_subtitles);
        let (Some(player), Some(playing)) = (&self.player, &mut self.playing) else { return };
        if !playing.started || playing.state.duration <= 0.0 {
            return;
        }
        let opened = *playing.words.opened.get_or_insert_with(Instant::now);
        let tracks = player.tracks();
        if !playing.words.decided {
            let files = tracks.iter().filter(|track| track.file.is_some()).count();
            if files >= playing.request.subtitles.len() || opened.elapsed() > SETTLED {
                playing.words.decided = true;
                let to = missing(&tracks, &playing.request.subtitle_language)
                    .filter(|to| translates && best(&tracks, *to).is_some());
                if let Some(to) = to {
                    return self.translate_to(to);
                }
            }
        }
        self.tend_translation(&tracks);
        if fits {
            self.tend_place(&tracks);
        }
    }

    fn tend_translation(&mut self, tracks: &[Track]) {
        let (Some(player), Some(playing)) = (&self.player, &mut self.playing) else { return };
        let (position, fit) = (playing.state.position, playing.words.placed);
        let Some(work) = &mut playing.words.translation else { return };
        if work.from.is_none() {
            let passed = position - work.position;
            if !(0.0..10.0).contains(&passed) {
                work.looks = 12;
            }
            // Right after a jump the lines are still on their way.
            work.looks = work.looks.saturating_sub(1);
            let all = work.looks > 0 && work.looks.is_multiple_of(4);
            // A busy computer looks less often than lines change.
            translation::add(player.coming(if all { f64::MAX } else { passed + 0.3 }));
        }
        work.position = position;
        translation::at(((position * 1000.0 - fit.shift_ms) / fit.scale) as i64);
        let name = work.to.name;
        let notice = match translation::state() {
            Some(State::Loading(share)) if share < 100 => Some(format!("Getting {name} subtitles ready: {share}%")),
            Some(State::Failed(problem)) => {
                self.stop_translating();
                Some(format!("No {name} subtitles. {problem}"))
            }
            _ => {
                let version = translation::version();
                if version != work.version {
                    work.version = version;
                    work.changed.get_or_insert_with(Instant::now);
                }
                let track = work.track(tracks);
                let due = work
                    .changed
                    .is_some_and(|since| track.is_none() || player.is_between_lines() || since.elapsed() > REFRESH);
                // The first file is added once. It is in the list by the next look.
                if due && std::fs::write(work.file(), translation::file(player.later())).is_ok() {
                    work.changed = None;
                    player.show_file(&work.file(), "Translated by AI", work.to.code, track);
                }
                let first = version > 0 && !std::mem::replace(&mut work.told, version > 0);
                first.then(|| format!("{name} subtitles, translated by AI"))
            }
        };
        if let Some(notice) = notice {
            self.player_notice(&notice);
        }
    }

    /// Moves an add-on's file to where the speech is.
    fn tend_place(&mut self, tracks: &[Track]) {
        let (Some(player), Some(playing)) = (&mut self.player, &mut self.playing) else { return };
        let words = &mut playing.words;
        let (url, language) = match &words.translation {
            Some(work) => (work.from.clone(), None),
            None => {
                let shown = tracks.iter().find(|track| !track.audio && track.selected);
                (shown.and_then(|track| track.file.clone()), shown.and_then(find).map(|language| language.code))
            }
        };
        let url = url.filter(|url| url.starts_with("http"));
        let fit = url.as_ref().and_then(|url| hearing::place(url, language)).unwrap_or_default();
        let mut notice = None;
        if fit != words.placed {
            if !fit.is_none() {
                let seconds = fit.place(playing.state.position * 1000.0) / 1000.0 - playing.state.position;
                notice = Some(format!("Subtitles moved by {seconds:+.1} s to fit the speech"));
            }
            words.placed = fit;
            player.fit(fit);
        }
        if let Some(piece) = &mut words.piece {
            if piece.sound.is_none() && player.piece_is_saved() {
                let (file, (send, receive)) = (piece.folder.path().join("piece.mkv"), channel());
                std::thread::spawn(move || {
                    let sound = sound_of(&file, hearing::RATE);
                    let _ =
                        send.send(sound.inspect_err(|error| eprintln!("Can't listen: {error}")).unwrap_or_default());
                });
                piece.sound = Some(receive);
            }
            let sound = piece.sound.as_ref().map(Receiver::try_recv);
            match sound {
                Some(Ok(sound)) => {
                    words.deaf = sound.is_empty();
                    let start = piece.start * 1000.0;
                    words.piece = None;
                    std::thread::spawn(move || hearing::hear(start, &sound));
                }
                Some(Err(TryRecvError::Disconnected)) => (words.piece, words.deaf) = (None, true),
                _ if piece.asked.elapsed() > Duration::from_secs(90) => (words.piece, words.deaf) = (None, true),
                _ => {}
            }
        } else if url.is_some_and(|url| !words.deaf && !hearing::is_listening() && hearing::wants_more(&url)) {
            let (position, loaded) = (playing.state.position, playing.state.buffered);
            let length = player.weight().map_or(0.0, |weight| (HEAVIEST / weight.max(1.0)).min(PIECE));
            // The first sound that isn't known yet.
            let mut start = position;
            while start + length < loaded && hearing::knows(start + 1.0, 2.0) {
                start += 2.0;
            }
            // Shorter ones say little.
            if length >= 5.0
                && start + length < loaded.min(playing.state.duration)
                && let Ok(folder) = tempfile::tempdir()
                && let Some(start) = player.save_piece(start, start + length, &folder.path().join("piece.mkv"))
            {
                words.piece = Some(Piece { folder, start, asked: Instant::now(), sound: None });
            }
        }
        if let Some(notice) = notice {
            self.player_notice(&notice);
        }
    }
}
