//! How often the backgrounds move. While someone uses the app they follow the screen. They slow down once nobody has
//! touched anything for a while or another window is in use, and stop while the window can't be seen.

use std::cell::Cell;
use std::time::{Duration, Instant};

/// After this long without a touch nobody is there to feel the difference.
const LONELY: Duration = Duration::from_secs(300);

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Pace {
    Full,
    /// About thirty pictures a second, which the app's own timer asks for.
    Slow,
    Still,
}

#[derive(Clone, Copy)]
struct Seen {
    in_use: bool,
    hidden: bool,
    touched: Option<Instant>,
}

thread_local! {
    static SEEN: Cell<Seen> = const { Cell::new(Seen { in_use: true, hidden: false, touched: None }) };
}

fn change(change: impl FnOnce(&mut Seen)) {
    let mut seen = SEEN.get();
    change(&mut seen);
    SEEN.set(seen);
}

pub fn touched() {
    change(|seen| seen.touched = Some(Instant::now()));
}

#[cfg(not(target_os = "android"))]
pub fn in_use(yes: bool) {
    change(|seen| (seen.in_use, seen.touched) = (yes, Some(Instant::now())));
}

#[cfg(not(target_os = "android"))]
pub fn hidden(yes: bool) {
    change(|seen| seen.hidden = yes);
}

pub fn now() -> Pace {
    let seen = SEEN.get();
    let since = seen.touched.map(|touched| touched.elapsed()).unwrap_or_default();
    of(seen, since)
}

/// True once when the backgrounds have slowed down, which is the time to tidy up.
pub fn rest_began() -> bool {
    thread_local!(static RESTING: Cell<bool> = const { Cell::new(false) });
    let resting = now() != Pace::Full;
    !RESTING.replace(resting) && resting
}

fn of(seen: Seen, since: Duration) -> Pace {
    match seen {
        Seen { hidden: true, .. } => Pace::Still,
        Seen { in_use: true, .. } if since < LONELY => Pace::Full,
        _ => Pace::Slow,
    }
}

/// Memory that pictures left behind goes back to the system, and threads share what they have. Without this, reading a
/// few hundred posters on many threads keeps far more than is in use.
#[cfg(all(target_os = "linux", target_env = "gnu"))]
pub mod memory {
    use std::ffi::c_int;

    const ARENA_MAX: c_int = -8;

    unsafe extern "C" {
        fn mallopt(what: c_int, value: c_int) -> c_int;
        fn malloc_trim(keep: usize) -> c_int;
    }

    /// Before the first thread starts.
    pub fn share() {
        // SAFETY: the C library's own functions, with values that it knows.
        unsafe { mallopt(ARENA_MAX, 2) };
    }

    pub fn give_back() {
        // SAFETY: as above. It is safe from any thread.
        unsafe { malloc_trim(4 << 20) };
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn backgrounds_rest_when_nobody_looks() {
        let seen = Seen { in_use: true, hidden: false, touched: None };
        assert_eq!(of(seen, Duration::from_secs(1)), Pace::Full);
        assert_eq!(of(seen, Duration::from_secs(400)), Pace::Slow);
        assert_eq!(of(Seen { in_use: false, ..seen }, Duration::ZERO), Pace::Slow);
        assert_eq!(of(Seen { hidden: true, ..seen }, Duration::ZERO), Pace::Still);
    }
}
