//! Subtitles that come and go by themselves: after going back to hear a line again, and a second language at the
//! top. Android's player does the first one itself, in `Choices.kt`.

use std::ops::RangeInclusive;
use std::time::Duration;

use crate::app::App;
use crate::party;
use crate::player::Track;
use crate::settings::codes_of;
use crate::store::Settings;

/// Going back this many seconds means that something was missed. Further back is watching it again.
const MISSED: RangeInclusive<f64> = 4.0..=120.0;
/// Add-ons' subtitles arrive a while after the video.
const LOOK_FOR: Duration = Duration::from_secs(20);

/// Subtitles that are on until the viewer is back where they were.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Missed {
    until: f64,
    track: i64,
}

/// The subtitles for someone who missed a line: in the language they chose, or in the one that is spoken.
fn for_missed(tracks: &[Track], settings: &Settings) -> Option<i64> {
    let spoken =
        tracks.iter().find(|track| track.audio && track.selected).map_or("", |track| codes_of(&track.language));
    let words = || tracks.iter().filter(|track| !track.audio && !track.forced);
    [settings.subtitle_language.as_str(), &settings.subtitle_language_2, spoken]
        .iter()
        .find_map(|codes| words().find(|track| track.speaks(codes)))
        .or_else(|| words().next())
        .map(|track| track.id)
}

impl App {
    /// Called when the viewer moves from one place in the video to another.
    pub(super) fn went(&mut self, from: f64, to: f64) {
        let (Some(player), Some(playing)) = (&self.player, &mut self.playing) else { return };
        if let Some(missed) = playing.missed.as_mut().filter(|_| to < from) {
            missed.until = missed.until.max(from);
            return;
        }
        let settings = &self.store.data.settings;
        // In a party everyone would have to go back.
        let alone = !party::seen().is_some_and(|seen| seen.in_step);
        if !settings.rewind_subtitles || !alone || !MISSED.contains(&(from - to)) || to < 1.0 {
            return;
        }
        let tracks = player.tracks();
        if tracks.iter().any(|track| !track.audio && track.selected && Some(track.id) != playing.tuning.top) {
            return;
        }
        if let Some(track) = for_missed(&tracks, settings) {
            player.select(false, Some(track));
            playing.missed = Some(Missed { until: from, track });
        }
    }

    /// Called a few times a second while a video plays.
    pub(super) fn keep_words(&mut self) {
        let (Some(player), Some(playing)) = (&self.player, &mut self.playing) else { return };
        if let Some(missed) = playing.missed.filter(|missed| playing.state.position >= missed.until) {
            playing.missed = None;
            // Unless the viewer chose others meanwhile.
            if player.tracks().iter().any(|track| !track.audio && track.selected && track.id == missed.track) {
                player.select(false, None);
            }
        }
        let codes = &self.store.data.settings.subtitle_top;
        let looks = playing.opening.is_some_and(|since| since.elapsed() < LOOK_FOR);
        if codes.is_empty() || !playing.opened || !looks || playing.top_chosen {
            return;
        }
        let top = player.tracks().into_iter().find(|track| !track.audio && !track.selected && track.speaks(codes));
        if let Some(top) = top {
            playing.top_chosen = true;
            playing.tuning.top = Some(top.id);
            self.tune();
        }
    }

    /// The subtitles at the top, by name.
    pub fn top_name(&self) -> String {
        let Some(playing) = &self.playing else { return String::new() };
        let top = playing.tuning.top.and_then(|id| playing.tracks.iter().find(|track| !track.audio && track.id == id));
        top.map_or_else(|| "Off".to_owned(), |track| track.title.clone())
    }

    pub fn step_top(&mut self, forward: bool) {
        let Some(playing) = &mut self.playing else { return };
        // The ones at the bottom can't be shown twice.
        let free = |track: &&Track| !track.audio && (!track.selected || Some(track.id) == playing.tuning.top);
        let all: Vec<Option<i64>> =
            std::iter::once(None).chain(playing.tracks.iter().filter(free).map(|track| Some(track.id))).collect();
        let at = all.iter().position(|id| *id == playing.tuning.top).unwrap_or(0);
        playing.tuning.top = all[(at + if forward { 1 } else { all.len() - 1 }) % all.len()];
        playing.top_chosen = true;
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn track(id: i64, audio: bool, language: &str) -> Track {
        Track { id, audio, language: language.into(), ..Track::default() }
    }

    #[test]
    fn a_missed_line_is_shown_in_the_language_that_helps_most() {
        let tracks = vec![
            Track { selected: true, ..track(1, true, "jpn") },
            Track { forced: true, ..track(1, false, "eng") },
            track(2, false, "ell"),
            track(3, false, "ja"),
            track(4, false, "en-US"),
        ];
        let settings = Settings::default();
        // What is spoken, unless the viewer said otherwise.
        assert_eq!(for_missed(&tracks, &settings), Some(3));
        let greek = Settings { subtitle_language: "gre,el,ell".into(), ..Settings::default() };
        assert_eq!(for_missed(&tracks, &greek), Some(2));
        let english = Settings { subtitle_language: "eng,en".into(), ..Settings::default() };
        assert_eq!(for_missed(&tracks, &english), Some(4));
        // Some language is better than none, but forced subtitles leave most lines out.
        assert_eq!(for_missed(&tracks[..3], &english), Some(2));
        assert_eq!(for_missed(&tracks[..2], &english), None);
    }
}
