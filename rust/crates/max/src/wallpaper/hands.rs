//! How the background answers to whoever sits in front of it: it leans after the mouse or the focus, a press sends
//! rings over it, and its colours glide to those of the title they are on.

use std::cell::RefCell;
use std::time::Duration;

/// How long a ring takes to run out, in seconds, as on the phone.
const RING: f32 = 1.5;
/// A step of the focus begins this far into a ring, where it is weaker than one from a press.
const SOFTER: f32 = 0.35;
/// The background is this far behind what it leans after, in seconds.
const BEHIND: f32 = 0.22;
/// Colours take about three times this, in seconds.
const COLOURS: f32 = 0.28;
/// How far one press of an arrow leans it, where the place of the focus isn't known.
const NUDGE: f32 = 0.45;
/// Less than this can't be seen.
const STILL: f32 = 0.0015;

type Colour = [f32; 3];

#[derive(Clone, Copy, Debug, Default, PartialEq)]
pub struct Hands {
    /// From -1 at the left and the bottom to 1 at the right and the top.
    pub lean: [f32; 2],
    toward: [f32; 2],
    /// The mouse or the middle of the focus, in the window's pixels.
    place: Option<[f32; 2]>,
    /// How far the newest ring is, from 0 to 1, and where it began.
    pub ring: f32,
    pub centre: [f32; 2],
    colours: Option<[Colour; 2]>,
}

thread_local! {
    static HANDS: RefCell<Hands> = const { RefCell::new(Hands::NONE) };
}

impl Hands {
    const NONE: Self =
        Self { lean: [0.0; 2], toward: [0.0; 2], place: None, ring: 1.0, centre: [-9999.0; 2], colours: None };

    fn reach(&mut self, place: [f32; 2], window: [f32; 2]) {
        let part = |at: usize| (place[at] / window[at].max(1.0) * 2.0 - 1.0).clamp(-1.0, 1.0);
        self.toward = [part(0), -part(1)];
        self.place = Some(place);
    }

    fn press(&mut self, window: [f32; 2]) {
        self.centre = self.place.unwrap_or(window.map(|side| side / 2.0));
        self.ring = 0.0;
    }

    fn step(&mut self, place: [f32; 2], window: [f32; 2], arrived: bool) {
        self.reach(place, window);
        // A ring that is still young isn't cut short, so that a press is seen and quick steps stay calm.
        if arrived && self.ring > SOFTER + 0.15 {
            self.ring = SOFTER;
        }
        self.centre = place;
    }

    fn nudge(&mut self, across: f32, up: f32) {
        self.toward = [self.toward[0] + across * NUDGE, self.toward[1] + up * NUDGE].map(|at| at.clamp(-1.0, 1.0));
    }

    /// Lets `seconds` go by. Returns the two colours to paint with, on their way to `wanted`.
    fn pass(&mut self, seconds: f32, wanted: [Colour; 2]) -> [Colour; 2] {
        // After a pause it goes on from where it was, not with a jump.
        let seconds = seconds.min(0.1);
        self.ring = (self.ring + seconds / RING).min(1.0);
        let share = 1.0 - (-seconds / BEHIND).exp();
        for (lean, toward) in self.lean.iter_mut().zip(self.toward) {
            *lean += (toward - *lean) * share;
            if (toward - *lean).abs() < STILL {
                *lean = toward;
            }
        }
        let share = 1.0 - (-seconds / COLOURS).exp();
        let colours = self.colours.get_or_insert(wanted);
        for (channel, wanted) in colours.iter_mut().flatten().zip(wanted.into_iter().flatten()) {
            *channel += (wanted - *channel) * share;
            if (wanted - *channel).abs() < STILL {
                *channel = wanted;
            }
        }
        *colours
    }
}

/// The mouse or a finger is at this pixel of the window.
pub fn reach(place: [f32; 2], window: [f32; 2]) {
    HANDS.with_borrow_mut(|hands| hands.reach(place, window));
}

/// A click, a touch or OK, where the mouse or the focus is.
pub fn press(window: [f32; 2]) {
    HANDS.with_borrow_mut(|hands| hands.press(window));
}

/// The focus is on a card whose middle is at this pixel of the window. It `arrived` there, or slides with the card.
pub fn step(place: [f32; 2], window: [f32; 2], arrived: bool) {
    HANDS.with_borrow_mut(|hands| hands.step(place, window, arrived));
}

/// An arrow was pressed.
pub fn nudge(across: f32, up: f32) {
    HANDS.with_borrow_mut(|hands| hands.nudge(across, up));
}

/// How it stands after `passed`, and the colours to paint with.
pub fn now(passed: Duration, wanted: [Colour; 2]) -> (Hands, [Colour; 2]) {
    HANDS.with_borrow_mut(|hands| {
        let colours = hands.pass(passed.as_secs_f32(), wanted);
        (*hands, colours)
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    const WINDOW: [f32; 2] = [1000.0, 500.0];
    const GREY: [Colour; 2] = [[0.5; 3]; 2];

    fn run(hands: &mut Hands, frames: usize) -> [Colour; 2] {
        (0..frames).map(|_| hands.pass(1.0 / 120.0, GREY)).last().unwrap()
    }

    #[test]
    fn it_leans_after_the_mouse_and_rests_there() {
        let mut hands = Hands::NONE;
        hands.reach([1000.0, 0.0], WINDOW);
        run(&mut hands, 6);
        assert!(hands.lean[0] > 0.1 && hands.lean[0] < 0.4, "{:?}", hands.lean);
        run(&mut hands, 600);
        assert_eq!(hands.lean, [1.0, 1.0]);
    }

    #[test]
    fn a_press_sends_a_whole_ring_and_a_step_a_weaker_one() {
        let mut hands = Hands::NONE;
        hands.reach([200.0, 100.0], WINDOW);
        hands.press(WINDOW);
        assert_eq!((hands.ring, hands.centre), (0.0, [200.0, 100.0]));
        run(&mut hands, 12);
        // The focus that moves right after OK doesn't end the ring.
        hands.step([300.0, 100.0], WINDOW, true);
        assert!(hands.ring < 0.1);
        run(&mut hands, 240);
        assert_eq!(hands.ring, 1.0);
        hands.step([400.0, 100.0], WINDOW, true);
        assert_eq!((hands.ring, hands.centre), (SOFTER, [400.0, 100.0]));
        // It goes on while the card slides.
        run(&mut hands, 60);
        hands.step([380.0, 100.0], WINDOW, false);
        assert!(hands.ring > 0.6);
    }

    #[test]
    fn colours_glide_and_arrive() {
        let mut hands = Hands::NONE;
        hands.pass(0.008, [[0.0; 3]; 2]);
        let soon = run(&mut hands, 12)[0][0];
        assert!(soon > 0.05 && soon < 0.3, "{soon}");
        assert_eq!(run(&mut hands, 600), GREY);
    }

    #[test]
    fn arrows_never_lean_it_too_far() {
        let mut hands = Hands::NONE;
        for _ in 0..20 {
            hands.nudge(1.0, -1.0);
        }
        run(&mut hands, 600);
        assert_eq!(hands.lean, [1.0, -1.0]);
    }
}
