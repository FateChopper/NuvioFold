//! Keeping this player where the party is: a little faster or slower for small gaps, a jump for large ones.

use std::time::{Duration, Instant};

use super::{Room, Status};

/// How far apart is close enough: nudged from `NUDGE` until `CLOSE`, and jumped over `JUMP`. In milliseconds.
const NUDGE: i64 = 250;
const CLOSE: i64 = 80;
const JUMP: i64 = 1500;
const JUMP_PAUSED: i64 = 500;
const LONGEST_LEAD: i64 = 3000;

/// What the player shows right now.
#[derive(Debug, Clone, Copy, Default)]
pub struct Shown {
    pub position: f64,
    pub duration: f64,
    pub paused: bool,
    pub waiting: bool,
    pub started: bool,
    pub ended: bool,
    pub speed: f64,
}

/// What the player has to do to stay with the others.
#[derive(Debug, Clone, Copy, Default, PartialEq)]
pub struct Orders {
    pub seek: Option<f64>,
    pub paused: Option<bool>,
    pub speed: Option<f64>,
}

/// How this player keeps up.
#[derive(Debug, Default)]
pub(super) struct Pace {
    pub(super) seen: Option<(i64, Option<String>)>,
    pub(super) jumped: Option<Instant>,
    pub(super) checked: Option<Instant>,
    pub(super) apart: Option<Instant>,
    pub(super) buffering: Option<Instant>,
    pub(super) nudged: bool,
    /// How long a jump takes here, so that the next one aims further.
    pub(super) lead: i64,
    pub(super) measure: bool,
}

impl Room {
    pub(super) fn follow(&mut self, shown: Shown) -> Orders {
        let mut orders = Orders::default();
        if self.playing.is_none() {
            return orders;
        }
        let (now, position, duration) =
            (self.clock.now(), (shown.position * 1000.0) as i64, (shown.duration * 1000.0) as i64);
        if !shown.waiting || shown.ended {
            self.pace.buffering = None;
        }
        // Nobody waits for the last moments, and nobody is sent back to them.
        let closing = duration > 0
            && self
                .playback
                .as_ref()
                .is_some_and(|playback| !playback.paused && playback.expected(now, duration) + JUMP >= duration);
        let status = if !shown.started {
            Status::Loading
        } else if shown.waiting && !shown.ended && !closing {
            let since = *self.pace.buffering.get_or_insert_with(Instant::now);
            if since.elapsed() > Duration::from_secs(1) { Status::Buffering } else { Status::Ready }
        } else {
            Status::Ready
        };
        self.set_status(status);
        if !self.in_step() {
            if std::mem::take(&mut self.pace.nudged) {
                orders.speed = Some(1.0);
            }
            return orders;
        }
        if !shown.started {
            return orders;
        }
        let Some(playback) = self.playback.clone() else {
            if self.is_host() {
                self.publish(shown.paused, position, shown.speed, false);
            }
            return orders;
        };
        let expected = playback.expected(now, duration);
        let aim = |lead: i64| Some((expected + if playback.paused { 0 } else { lead }) as f64 / 1000.0);
        let pace = &mut self.pace;
        let seen = (playback.seq, playback.member_id.clone());
        if pace.seen.as_ref() != Some(&seen) {
            let first = pace.seen.is_none();
            pace.seen = Some(seen);
            orders.paused = (first || shown.paused != playback.paused).then_some(playback.paused);
            // Where this player itself went, it already is.
            let own = playback.member_id.as_ref() == Some(&self.me) && !first;
            if (!own || playback.paused) && (position - expected).abs() > JUMP_PAUSED {
                orders.seek = aim(pace.lead);
                pace.measure = !playback.paused;
            }
            pace.jumped = Some(Instant::now());
            if !pace.nudged && (shown.speed - playback.rate).abs() > 0.01 {
                orders.speed = Some(playback.rate);
            }
            pace.apart = None;
            return orders;
        }
        if shown.waiting || shown.ended || closing {
            pace.apart = None;
            return orders;
        }
        if shown.paused != playback.paused {
            // Something else paused or started it, such as the sleep timer or a phone call.
            let since = *pace.apart.get_or_insert_with(Instant::now);
            if since.elapsed() > Duration::from_millis(1200) {
                pace.apart = None;
                if self.in_control() {
                    self.publish(shown.paused, position, playback.rate, false);
                } else {
                    orders.paused = Some(playback.paused);
                }
            }
            return orders;
        }
        pace.apart = None;
        let soon = |since: Option<Instant>, wait: u64| {
            since.is_some_and(|since| since.elapsed() < Duration::from_millis(wait))
        };
        if soon(pace.jumped, 2500) || soon(pace.checked, 500) {
            return orders;
        }
        pace.checked = Some(Instant::now());
        let drift = position - expected;
        if std::mem::take(&mut pace.measure) && !playback.paused && drift.abs() < LONGEST_LEAD {
            pace.lead = (pace.lead - drift).clamp(0, LONGEST_LEAD);
        }
        let speed = match correction(drift, playback.paused, pace.nudged) {
            Correction::Jump => {
                orders.seek = aim(pace.lead);
                pace.jumped = Some(Instant::now());
                pace.measure = !playback.paused;
                None
            }
            Correction::Nudge(share) => Some(playback.rate * share),
            Correction::None => None,
        };
        if speed.is_some() || pace.nudged {
            let wanted = speed.unwrap_or(playback.rate);
            pace.nudged = speed.is_some();
            orders.speed = ((wanted - shown.speed).abs() > 0.001).then_some(wanted);
        }
        orders
    }
}

#[derive(Debug, PartialEq)]
enum Correction {
    None,
    Jump,
    /// Play a little faster or slower, which nobody hears.
    Nudge(f64),
}

fn correction(drift: i64, paused: bool, nudged: bool) -> Correction {
    let apart = drift.abs();
    if paused {
        return if apart > JUMP_PAUSED { Correction::Jump } else { Correction::None };
    }
    match apart {
        JUMP.. => Correction::Jump,
        _ if apart > if nudged { CLOSE } else { NUDGE } => Correction::Nudge(if drift > 0 { 0.95 } else { 1.05 }),
        _ => Correction::None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn small_gaps_are_nudged_and_large_ones_jumped() {
        assert_eq!(correction(200, false, false), Correction::None);
        assert_eq!(correction(200, false, true), Correction::Nudge(0.95));
        assert_eq!(correction(-900, false, false), Correction::Nudge(1.05));
        assert_eq!(correction(-1600, false, false), Correction::Jump);
        assert_eq!(correction(400, true, false), Correction::None);
        assert_eq!(correction(600, true, false), Correction::Jump);
    }
}
