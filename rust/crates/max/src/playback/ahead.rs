//! Asks for the next episode's streams and subtitles while this one still runs, so that it starts sooner.

use std::time::{Duration, Instant};

use nuvio_core::streams::{Stream, StreamSubtitle};
use tokio::task::JoinHandle;

use super::video_id;
use crate::app::App;
use crate::sources;

/// How long before the end it asks. Links to streams can expire, so not much earlier.
const BEFORE_END: f64 = 120.0;
/// Answers that waited longer than this are asked for again.
const FRESH: Duration = Duration::from_secs(15 * 60);

/// What the add-ons say about one video, asked before anyone chose it.
pub struct Ahead {
    video: String,
    asked: Instant,
    /// The address of each add-on, with its answer. `None` when it couldn't be asked.
    streams: Vec<(String, JoinHandle<Option<Vec<Stream>>>)>,
    subtitles: Option<JoinHandle<Vec<StreamSubtitle>>>,
}

impl Ahead {
    pub fn is_for(&self, video: &str) -> bool {
        self.video == video && self.asked.elapsed() < FRESH
    }

    pub fn streams_of(&mut self, addon: &str) -> Option<JoinHandle<Option<Vec<Stream>>>> {
        let at = self.streams.iter().position(|(known, _)| known == addon)?;
        Some(self.streams.swap_remove(at).1)
    }

    pub fn subtitles(self) -> Option<JoinHandle<Vec<StreamSubtitle>>> {
        self.subtitles
    }
}

/// Whether the video is close enough to its end to look for what comes after it.
fn near_end(position: f64, duration: f64) -> bool {
    duration > 0.0 && duration - position < BEFORE_END && position > duration * 0.5
}

impl App {
    /// Called while a video plays. Asks once for each episode.
    pub(super) fn ask_ahead(&mut self) {
        let Some(playing) = &self.playing else { return };
        let Some(next) = &playing.next else { return };
        if !playing.offered && !near_end(playing.state.position, playing.state.duration) {
            return;
        }
        let video = video_id(&playing.title, Some(next));
        if self.ahead.as_ref().is_some_and(|ahead| ahead.video == video) || self.downloads.ready(&video).is_some() {
            return;
        }
        let kind = playing.title.kind.clone();
        let asked = self.sources.iter().filter(|source| source.manifest.supports_resource("stream", &kind, &video));
        let streams = asked
            .cloned()
            .map(|source| {
                let (client, kind, video) = (self.client.clone(), kind.clone(), video.clone());
                let addon = source.manifest.transport_url.clone();
                (addon, self.runtime.spawn(async move { sources::streams(&client, &source, &kind, &video).await.ok() }))
            })
            .collect();
        let (client, all, wanted) = (self.client.clone(), self.sources.clone(), video.clone());
        let subtitles = self.runtime.spawn(async move { sources::subtitles(&client, &all, &kind, &wanted).await });
        self.ahead = Some(Ahead { video, asked: Instant::now(), streams, subtitles: Some(subtitles) });
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn it_only_asks_near_the_end() {
        assert!(!near_end(0.0, 0.0));
        assert!(!near_end(2000.0, 2700.0));
        assert!(near_end(2600.0, 2700.0));
        // A short one has to be half over.
        assert!(!near_end(20.0, 90.0));
        assert!(near_end(50.0, 90.0));
    }
}
