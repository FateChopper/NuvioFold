//! Which picture is due, and what the graphics card can keep up with.

use std::collections::VecDeque;
use std::ffi::{CStr, c_void};

use super::draw::{KEPT, Painter};
use super::every;

/// The shader that marks for `motion.glsl` where mpv draws subtitles.
pub const WORDS: &str = include_str!("words.glsl");

/// Frames further apart than this have a jump or a gap between them, in seconds.
const LONGEST_FRAME: f64 = 0.13;
/// Nothing can be filled in when the screen shows less than this many pictures for each frame.
const LEAST_GAIN: f64 = 1.25;
/// How long after a change nobody counts what comes late, in seconds.
const QUIET: f64 = 2.0;

/// The screen's own beat, so that pictures are worked out for when they are shown and not for when they are drawn.
#[derive(Debug, Clone, Copy)]
struct Beat {
    period: f64,
    at: f64,
}

impl Beat {
    /// A picture is drawn `now`. Gives how many the screen has shown since the last.
    fn step(&mut self, now: f64) -> u32 {
        let passed = ((now - self.at) / self.period).round().max(0.0);
        self.at += passed * self.period;
        let off = now - self.at;
        // After a pause it starts anew. Otherwise it follows the clock slowly, which evens out busy moments.
        self.at = if passed > 30.0 { now } else { self.at + off * 0.05 };
        passed as u32
    }
}

/// Counts pictures that came too late.
#[derive(Debug, Clone, Copy, Default)]
struct Watch {
    since: f64,
    shown: u32,
    missed: u32,
    bad: u32,
}

impl Watch {
    fn rest(now: f64) -> Self {
        Self { since: now + QUIET, ..Self::default() }
    }

    /// Whether it is too much for the graphics card: three bad seconds, with no more than a few good ones between.
    fn note(&mut self, now: f64, passed: u32) -> bool {
        if now < self.since {
            return false;
        }
        self.shown += passed.min(1);
        // A longer stop is something else, such as a window that was covered.
        self.missed += if passed < 16 { passed.saturating_sub(1) } else { 0 };
        if now - self.since < 1.0 {
            return false;
        }
        let bad = self.missed * 100 > (self.shown + self.missed) * 15;
        let bad = if bad { self.bad + 1 } else { self.bad.saturating_sub(1) };
        *self = Self { since: now, bad, ..Self::default() };
        bad >= 3
    }
}

/// What is due.
#[derive(Debug, Clone, Copy, PartialEq)]
enum Due {
    Frame(usize),
    Between(usize, usize, f32),
}

/// The frames on the graphics card, by when they are due, in seconds.
#[derive(Debug, Default)]
struct Queue {
    frames: VecDeque<(usize, f64)>,
}

impl Queue {
    /// The place for a frame that is due `time`. The oldest makes room.
    fn add(&mut self, time: f64) -> usize {
        if self.frames.back().is_some_and(|(_, last)| *last >= time) {
            self.frames.clear();
        }
        let free = (0..KEPT).find(|at| self.frames.iter().all(|(used, _)| used != at));
        let at = free.or_else(|| self.frames.pop_front().map(|(at, _)| at)).unwrap_or(0);
        self.frames.push_back((at, time));
        at
    }

    fn newest(&self) -> Option<usize> {
        self.frames.back().map(|(at, _)| *at)
    }

    /// Whether anything still changes after `time`.
    fn goes_on(&self, time: f64) -> bool {
        self.frames.back().is_some_and(|(_, last)| time < *last)
    }

    fn due(&mut self, time: f64) -> Option<Due> {
        while self.frames.get(1).is_some_and(|(_, next)| *next <= time) {
            self.frames.pop_front();
        }
        let (first, from) = *self.frames.front()?;
        let Some((second, to)) = self.frames.get(1).copied() else { return Some(Due::Frame(first)) };
        let share = (time - from) / (to - from);
        Some(if to - from > LONGEST_FRAME || share < 0.02 {
            Due::Frame(first)
        } else if share > 0.98 {
            Due::Frame(second)
        } else {
            Due::Between(first, second, share as f32)
        })
    }
}

pub struct Filler {
    /// How many the viewer wants and the screen shows each second.
    wanted: u32,
    screen: f64,
    /// Every how many pictures of the screen a new one is drawn.
    every: u32,
    /// How many times the graphics card was too slow and got half as much to do.
    steps_down: u32,
    /// Frames of the film each second, as they are played. 0 when unknown.
    film: f64,
    painter: Option<Painter>,
    /// The graphics card can't do it at all.
    failed: bool,
    queue: Queue,
    beat: Beat,
    watch: Watch,
    count: u32,
    shown: f64,
}

impl Filler {
    pub fn new(wanted: u32, screen: f64) -> Self {
        let screen = if screen > 1.0 { screen } else { 60.0 };
        Self {
            wanted,
            screen,
            every: every(screen, wanted),
            steps_down: 0,
            film: 0.0,
            painter: None,
            failed: false,
            queue: Queue::default(),
            beat: Beat { period: 1.0 / screen, at: 0.0 },
            watch: Watch::default(),
            count: 0,
            shown: 0.0,
        }
    }

    pub fn is_for(&self, wanted: u32, screen: f64) -> bool {
        self.wanted == wanted && (self.screen - screen).abs() < 0.5
    }

    /// Pictures a second, as they are drawn now.
    pub fn pictures(&self) -> f64 {
        self.screen / f64::from(self.every << self.steps_down)
    }

    /// Whether there is anything to fill in, and the means to do it.
    pub fn works(&self) -> bool {
        !self.failed && self.pictures() >= self.film.max(1.0) * LEAST_GAIN
    }

    /// Whether the graphics card had to leave some out.
    pub fn is_reduced(&self) -> bool {
        self.failed || self.steps_down > 0
    }

    pub fn set_film(&mut self, rate: f64) {
        self.film = rate;
    }

    /// How much later than asked for a frame is shown, in seconds: the next one is only there once this one is due.
    pub fn delay(&self) -> f64 {
        self.beat.period + 0.004
    }

    /// How early mpv has to give its frames, in seconds.
    pub fn ahead(&self) -> f64 {
        let frame = if self.film > 1.0 { 1.0 / self.film } else { 0.05 };
        (frame.min(LONGEST_FRAME) + 2.0 * self.beat.period + 0.01).min(0.5)
    }

    /// Another video begins, which may be easier.
    pub fn restart(&mut self) {
        self.steps_down = 0;
        self.film = 0.0;
        self.rest();
    }

    /// Something else changed that takes a moment.
    pub fn rest(&mut self) {
        self.watch = Watch::default();
        self.shown = 0.0;
    }

    /// Makes it ready for a window of this size. False when it can't be.
    pub fn prepare(&mut self, loader: &dyn Fn(&CStr) -> *const c_void, size: (u32, u32)) -> bool {
        if self.failed {
            return false;
        }
        match &mut self.painter {
            Some(painter) if painter.size() == size => return true,
            Some(painter) => self.failed = !painter.resize(size),
            None => {
                self.painter = Painter::new(loader, size);
                self.failed = self.painter.is_none();
            }
        }
        self.queue = Queue::default();
        self.rest();
        !self.failed
    }

    pub fn has_frames(&self) -> bool {
        self.queue.newest().is_some()
    }

    /// Takes a new frame of the film, due at `time`. `draw` draws it into the framebuffer it is given.
    pub fn add(&mut self, now: f64, time: f64, draw: impl FnOnce(u32)) {
        // A card that is much too slow runs out of frames, and then nothing is left to be late.
        let late = now - time - self.delay();
        if late > self.beat.period && now >= self.watch.since {
            self.watch.missed += (late.min(LONGEST_FRAME) / self.beat.period) as u32;
        }
        let at = self.queue.add(time);
        self.fill(at, draw);
    }

    /// The newest frame changed, as when a subtitle comes up in a pause. False when there is none.
    pub fn redo(&mut self, draw: impl FnOnce(u32)) -> bool {
        let Some(at) = self.queue.newest() else { return false };
        self.fill(at, draw);
        true
    }

    fn fill(&mut self, at: usize, draw: impl FnOnce(u32)) {
        if let Some(painter) = &mut self.painter {
            draw(painter.framebuffer(at));
            painter.arrived(at);
        }
    }

    /// Draws what is due into the window. True when the screen needs the next picture right after.
    pub fn show(&mut self, now: f64) -> bool {
        if self.shown == 0.0 {
            self.beat.at = now;
            self.watch = Watch::rest(now);
        }
        let passed = self.beat.step(now);
        self.count = self.count.wrapping_add(passed);
        // The picture is on the screen when that shows its next one.
        let time = self.beat.at + self.beat.period - self.delay();
        let every = self.every << self.steps_down;
        let goes_on = self.queue.goes_on(time);
        // In a pause the last frame comes at once.
        if self.shown == 0.0 || self.count >= every || !goes_on {
            self.count = if self.count >= every { self.count % every } else { 0 };
            self.shown = time;
        }
        let due = self.queue.due(self.shown);
        if let (Some(painter), Some(due)) = (&mut self.painter, due) {
            match due {
                Due::Frame(at) => painter.show(at),
                Due::Between(before, after, share) => painter.show_between(before, after, share),
            }
        }
        // Between a pause and the next frame nothing is late.
        if self.watch.note(now, if goes_on { passed } else { passed.min(1) }) {
            self.steps_down += 1;
            self.watch = Watch::rest(now);
        }
        goes_on
    }

    /// Frees what is on the graphics card. The window's OpenGL context must be current.
    pub fn end(&mut self) {
        if let Some(painter) = self.painter.take() {
            painter.end();
        }
        self.queue = Queue::default();
        self.rest();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pictures_fall_evenly_between_the_frames() {
        let mut queue = Queue::default();
        let frame = 1.0 / 24.0;
        let first = queue.add(10.0);
        let second = queue.add(10.0 + frame);
        let shares: Vec<f32> = (0..6)
            .map(|at| match queue.due(10.0 + f64::from(at) / 120.0).unwrap() {
                Due::Frame(at) if at == first => 0.0,
                Due::Frame(at) if at == second => 1.0,
                Due::Between(before, after, share) if (before, after) == (first, second) => share,
                other => panic!("{other:?}"),
            })
            .collect();
        for (share, wanted) in shares.iter().zip([0.0, 0.2, 0.4, 0.6, 0.8, 1.0]) {
            assert!((share - wanted).abs() < 0.001, "{shares:?}");
        }
    }

    #[test]
    fn nothing_is_made_up_across_a_jump() {
        let mut queue = Queue::default();
        let first = queue.add(10.0);
        queue.add(12.0);
        assert_eq!(queue.due(11.0), Some(Due::Frame(first)));
        // Back in time, as on a new video.
        let next = queue.add(5.0);
        assert_eq!(queue.due(5.01), Some(Due::Frame(next)));
        assert!(!queue.goes_on(5.01));
    }

    #[test]
    fn a_full_queue_lets_the_oldest_go() {
        let mut queue = Queue::default();
        let places: Vec<usize> = (0..KEPT + 2).map(|at| queue.add(at as f64 * 0.04)).collect();
        assert_eq!(queue.frames.len(), KEPT);
        assert_eq!(places[KEPT], places[0]);
    }

    #[test]
    fn the_beat_evens_out_busy_moments() {
        let period = 1.0 / 120.0;
        let mut beat = Beat { period, at: 0.0 };
        for turn in 1..200_u32 {
            // Up to a fifth of a picture early or late.
            let now = f64::from(turn) * period + f64::from(turn % 3) * 0.0015 - 0.0015;
            assert_eq!(beat.step(now), 1);
            assert!((beat.at - f64::from(turn) * period).abs() < 0.0003);
        }
        assert_eq!(beat.step(203.0 * period), 4);
        assert!(beat.step(60.0) > 30);
    }

    /// The pictures a second that are left when a graphics card shows only every so many of the screen's.
    fn settle(wanted: u32, takes: impl Fn(&Filler) -> u32) -> f64 {
        let mut filler = Filler::new(wanted, 240.0);
        filler.set_film(24.0);
        let mut now = 0.0;
        filler.watch = Watch::rest(now);
        for _ in 0..12_000 {
            if !filler.works() {
                return 0.0;
            }
            let passed = takes(&filler);
            now += f64::from(passed) / 240.0;
            if filler.watch.note(now, passed) {
                filler.steps_down += 1;
                filler.watch = Watch::rest(now);
            }
        }
        filler.pictures()
    }

    #[test]
    fn a_slow_card_gets_less_to_do() {
        assert_eq!(settle(240, |_| 1), 240.0);
        assert_eq!(settle(240, |filler| if filler.pictures() > 130.0 { 2 } else { 1 }), 120.0);
        assert_eq!(settle(120, |filler| if filler.pictures() > 70.0 { 2 } else { 1 }), 60.0);
        assert_eq!(settle(240, |_| 5), 0.0);
    }

    #[test]
    fn films_as_fast_as_the_screen_are_left_alone() {
        let mut filler = Filler::new(120, 60.0);
        filler.set_film(59.94);
        assert!(!filler.works());
        filler.set_film(23.976);
        assert!(filler.works());
        assert_eq!(filler.pictures(), 60.0);
    }
}
