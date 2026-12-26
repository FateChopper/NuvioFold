//! Listens for speech in the video's sound and finds how far an add-on's subtitle file is off.

use std::collections::HashMap;
use std::sync::{Arc, LazyLock, Mutex, MutexGuard, PoisonError};

use nuvio_core::sync::correlation::{FRAME_MS, Lines, Segment};
use nuvio_core::sync::fit::{Fit, fit};
use nuvio_core::sync::speech::{CHUNK, Detector, State};

/// How the sound has to be.
pub const RATE: u32 = 16_000;
/// Seconds of sound after which a file is compared again.
const TRIES: &[f64] = &[60.0, 90.0, 120.0, 180.0, 240.0, 360.0, 480.0, 720.0, 960.0];
/// Seconds of sound after which nothing more is heard: with a place that fits, and without one.
const ENOUGH: f64 = 240.0;
const GIVE_UP: f64 = 960.0;
/// Longer than any film. It keeps a wrong time from filling the memory.
const LONGEST_MS: f64 = 12.0 * 3600.0 * 1000.0;

static DETECTOR: LazyLock<Option<Detector>> =
    LazyLock::new(|| Detector::read(include_bytes!("../hearing/silero_vad_v5_16k.bin")));

#[derive(Default)]
struct Ears {
    /// Which video this is about, so that a comparison that ends late is dropped.
    turn: u64,
    /// The chance of speech in every frame of the video, NaN where nothing was heard yet.
    frames: Vec<f32>,
    known: usize,
    files: HashMap<String, Compared>,
}

#[derive(Default, Clone)]
struct Compared {
    starts: Arc<Vec<i64>>,
    ends: Arc<Vec<i64>>,
    fit: Option<Fit>,
    /// The next entry of [`TRIES`].
    tried: usize,
    busy: bool,
}

/// What the detector remembers between two pieces of sound.
#[derive(Default)]
struct Listener {
    turn: u64,
    state: State,
    /// What is left of the last sound, and when it began.
    rest: Vec<f32>,
    rest_at: f64,
}

/// The player asks this from the thread that draws, so nobody may keep it while working.
static EARS: LazyLock<Mutex<Ears>> = LazyLock::new(Mutex::default);
/// Only for the thread that listens, which takes its time.
static LISTENER: LazyLock<Mutex<Listener>> = LazyLock::new(Mutex::default);
/// Frames that are heard before they are written down, about a second.
const AT_ONCE: usize = 32;

fn ears() -> MutexGuard<'static, Ears> {
    EARS.lock().unwrap_or_else(PoisonError::into_inner)
}

/// Another video starts.
pub fn reset() {
    let mut ears = ears();
    *ears = Ears { turn: ears.turn + 1, ..Ears::default() };
}

/// Takes in sound: one channel, [`RATE`] samples a second, from this time of the video on.
pub fn hear(from_ms: f64, samples: &[f32]) {
    let Some(detector) = DETECTOR.as_ref() else { return };
    if !(-1_000.0..LONGEST_MS).contains(&from_ms) {
        return;
    }
    let mut listener = LISTENER.lock().unwrap_or_else(PoisonError::into_inner);
    let turn = ears().turn;
    if listener.turn != turn {
        *listener = Listener { turn, ..Listener::default() };
    }
    let expected = listener.rest_at + listener.rest.len() as f64 * 1000.0 / f64::from(RATE);
    if (from_ms - expected).abs() > 60.0 {
        *listener = Listener { turn, rest_at: from_ms, ..Listener::default() };
    }
    listener.rest.extend_from_slice(samples);
    let rest = std::mem::take(&mut listener.rest);
    let (chunks, left) = rest.as_chunks::<CHUNK>();
    for some in chunks.chunks(AT_ONCE) {
        let speech: Vec<f32> = some.iter().map(|chunk| detector.hear(&mut listener.state, chunk)).collect();
        let first = (listener.rest_at / FRAME_MS).round() as i64;
        listener.rest_at += speech.len() as f64 * FRAME_MS;
        if !ears().write(turn, first, &speech) {
            return;
        }
    }
    listener.rest = left.to_vec();
}

impl Ears {
    /// Keeps what was heard from this frame on. False when another video has started since.
    fn write(&mut self, turn: u64, first: i64, speech: &[f32]) -> bool {
        if self.turn != turn {
            return false;
        }
        for (frame, speech) in (first..).zip(speech) {
            let frame = frame.max(0) as usize;
            if self.frames.len() <= frame {
                self.frames.resize(frame + 1, f32::NAN);
            }
            self.known += usize::from(self.frames[frame].is_nan());
            self.frames[frame] = *speech;
        }
        true
    }
}

/// Takes in sound as Android's player has it: 16-bit or floating-point samples of all channels in turn.
#[cfg_attr(not(target_os = "android"), allow(dead_code))]
pub fn hear_all(from_ms: f64, bytes: &[u8], rate: u32, channels: usize, floating: bool) {
    let samples: Vec<f32> = if floating {
        bytes.as_chunks().0.iter().map(|&sample| f32::from_le_bytes(sample)).collect()
    } else {
        bytes.as_chunks().0.iter().map(|&sample| f32::from(i16::from_le_bytes(sample)) / 32768.0).collect()
    };
    hear(from_ms, &plain(&samples, rate, channels));
}

/// One channel with [`RATE`] samples a second. Each is the mean of what it stands for, which is good enough for speech.
fn plain(samples: &[f32], rate: u32, channels: usize) -> Vec<f32> {
    let (channels, step) = (channels.max(1), f64::from(rate.max(1)) / f64::from(RATE));
    let frames = samples.len() / channels;
    let count = (frames as f64 / step) as usize;
    let part = |at: usize| {
        let from = (at as f64 * step) as usize;
        let to = (((at + 1) as f64 * step) as usize).clamp(from + 1, frames.max(from + 1));
        let part = samples.get(from * channels..to * channels).unwrap_or_default();
        part.iter().sum::<f32>() / part.len().max(1) as f32
    };
    (0..count).map(part).collect()
}

/// Whether the sound from here on was heard already, for `seconds`.
#[cfg_attr(target_os = "android", allow(dead_code))]
pub fn knows(from: f64, seconds: f64) -> bool {
    let ears = ears();
    let frame = |seconds: f64| (seconds * 1000.0 / FRAME_MS).max(0.0) as usize;
    let part = ears.frames.get(frame(from)..frame(from + seconds));
    part.is_some_and(|part| part.iter().filter(|value| value.is_nan()).count() * 10 < part.len())
}

/// Whether it still works on the last sound.
#[cfg_attr(target_os = "android", allow(dead_code))]
pub fn is_listening() -> bool {
    LISTENER.try_lock().is_err()
}

/// Whether more sound would help to place this file.
pub fn wants_more(url: &str) -> bool {
    let ears = ears();
    let heard = ears.known as f64 * FRAME_MS / 1000.0;
    let found = ears.files.get(url).is_some_and(|file| file.fit.is_some());
    heard < if found { ENOUGH } else { GIVE_UP }
}

/// Where the lines of this file belong, as far as that is known by now. Call it now and then: it compares the file again
/// when more was heard.
pub fn place(url: &str, language: Option<&'static str>) -> Option<Fit> {
    let runtime = crate::translation::runtime()?;
    let mut ears = ears();
    let heard = ears.known as f64 * FRAME_MS / 1000.0;
    let turn = ears.turn;
    let file = ears.files.entry(url.to_owned()).or_default();
    let known = file.fit;
    let due = TRIES.get(file.tried).is_some_and(|due| heard >= *due);
    if file.busy || !due || known.is_some() && heard > ENOUGH + 60.0 {
        return known;
    }
    file.busy = true;
    file.tried = TRIES.iter().filter(|due| heard >= **due).count();
    let (mut starts, mut ends) = (file.starts.clone(), file.ends.clone());
    let frames = ears.frames.clone();
    drop(ears);
    let url = url.to_owned();
    runtime.spawn(async move {
        if starts.is_empty() {
            let cues = crate::translation::subtitle(&url, language).await.unwrap_or_default();
            let (all_starts, all_ends): (Vec<i64>, Vec<i64>) =
                cues.iter().filter(|cue| is_spoken(&cue.text)).map(|cue| (cue.start, cue.end)).unzip();
            (starts, ends) = (Arc::new(all_starts), Arc::new(all_ends));
        }
        let lines = (starts.clone(), ends.clone());
        let compare = move || {
            let segments = segments(&frames);
            (!lines.0.is_empty()).then(|| fit(&segments, Lines { starts_ms: &lines.0, ends_ms: &lines.1 })).flatten()
        };
        let found = tokio::task::spawn_blocking(compare).await.ok().flatten();
        let mut ears = self::ears();
        if ears.turn == turn
            && let Some(file) = ears.files.get_mut(&url)
        {
            (file.starts, file.ends, file.busy) = (starts, ends, false);
            file.fit = found.or(file.fit);
        }
    });
    known
}

/// Not only a sound or a song, such as "[door closes]" or "♪ ♪".
fn is_spoken(text: &str) -> bool {
    let mut depth = 0;
    let mut spoken = false;
    for c in text.chars() {
        match c {
            '♪' | '♫' => return false,
            '[' | '(' | '{' | '<' => depth += 1,
            ']' | ')' | '}' | '>' => depth -= 1,
            c => spoken |= depth <= 0 && c.is_alphanumeric(),
        }
    }
    spoken
}

/// The stretches that were heard.
fn segments(frames: &[f32]) -> Vec<Segment<'_>> {
    let mut segments = Vec::new();
    let mut at = 0;
    for part in frames.chunk_by(|a, b| a.is_nan() == b.is_nan()) {
        if !part[0].is_nan() {
            segments.push(Segment { from_frame: at as i32, probabilities: part });
        }
        at += part.len();
    }
    segments
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn stretches_keep_their_place() {
        let gap = f32::NAN;
        let frames = [gap, 0.1, 0.2, gap, gap, 0.3];
        let found: Vec<(i32, usize)> =
            segments(&frames).iter().map(|part| (part.from_frame, part.probabilities.len())).collect();
        assert_eq!(found, [(1, 2), (5, 1)]);
    }

    #[test]
    fn what_was_heard_is_written_down_until_another_video_starts() {
        let mut ears = Ears { turn: 2, ..Ears::default() };
        assert!(ears.write(2, -1, &[0.1, 0.2]) && ears.write(2, 3, &[0.4]) && ears.write(2, 3, &[0.5]));
        assert_eq!((ears.known, ears.frames.len(), ears.frames[0], ears.frames[3]), (2, 4, 0.2, 0.5));
        assert!(ears.frames[1].is_nan());
        assert!(!ears.write(1, 0, &[0.9]));
    }

    #[test]
    fn asking_does_not_wait_for_the_listener() {
        let listens = LISTENER.lock().unwrap();
        assert!(is_listening() && wants_more("a file that nobody opened"));
        drop(listens);
    }

    #[test]
    fn sound_of_a_tv_becomes_plain() {
        // Two channels at 48 kHz: three frames for each sample.
        let samples: Vec<f32> = [0.3, 0.1].repeat(3).into_iter().chain([0.5; 6]).collect();
        let plain = plain(&samples, 48_000, 2);
        assert_eq!(plain.len(), 2);
        assert!((plain[0] - 0.2).abs() < 1e-6 && (plain[1] - 0.5).abs() < 1e-6);
    }

    #[test]
    fn sounds_and_songs_say_nothing_about_speech() {
        assert!(is_spoken("[sighs] All right."));
        assert!(!is_spoken("[door closes]"));
        assert!(!is_spoken("♪ La la la ♪"));
        assert!(!is_spoken("<i>...</i>"));
    }

    #[test]
    fn the_weights_can_be_read() {
        assert!(DETECTOR.is_some());
    }
}
