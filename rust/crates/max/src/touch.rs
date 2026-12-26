//! Fingers on a computer's touchscreen. A drag moves the page under the finger, a held finger opens the menu that the
//! right mouse button opens, and a swipe from the left edge goes back. What must follow the finger itself, such as the
//! line of the time in a video, gets the touch as it is.

use std::time::{Duration, Instant};

/// A finger that moves less than this is still a tap.
const SLOP: f32 = 10.0;
const HELD: Duration = Duration::from_millis(480);
const DOUBLE: Duration = Duration::from_millis(320);
/// Where a swipe back begins, and how far it goes.
const EDGE: f32 = 22.0;
const BACK: f32 = 80.0;
/// How far two fingers move apart or together for everything to become one size larger or smaller.
const PINCH: f32 = 1.22;
/// A page that is let go loses this share of its speed every second, as a power of e.
const FRICTION: f32 = 3.6;
/// Points per second below which nothing moves any more.
const STILL: f32 = 24.0;

type Point = (f32, f32);

fn apart(a: Point, b: Point) -> f32 {
    (a.0 - b.0).hypot(a.1 - b.1)
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Phase {
    Down,
    Move,
    Up,
    Lost,
}

/// What a touch asks for.
#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Act {
    Tap(Point),
    /// The second of two taps on the same spot.
    Twice(Point),
    Held(Point),
    /// Moves what lies under the first point by the second.
    Pull(Point, Point),
    /// Let go while it moved this fast, in points per second.
    Fling(Point, Point),
    Back,
    Zoom(bool),
}

#[derive(Debug, Clone, Copy, PartialEq)]
enum Way {
    Open,
    Across,
    UpDown,
    /// From the left edge.
    Edge,
    /// It has done what it could do.
    Spent,
}

#[derive(Debug, Clone, Copy)]
struct Finger {
    id: u64,
    start: Point,
    began: Instant,
    at: Point,
    seen: Instant,
    speed: Point,
    way: Way,
}

#[derive(Default)]
pub struct Fingers {
    down: Vec<Finger>,
    /// How far apart two fingers were at the last size.
    span: f32,
    last_tap: Option<(Point, Instant)>,
}

impl Fingers {
    pub fn touch(&mut self, id: u64, phase: Phase, at: Point, now: Instant) -> Option<Act> {
        match phase {
            Phase::Down => {
                let way = if at.0 < EDGE { Way::Edge } else { Way::Open };
                self.down.push(Finger { id, start: at, began: now, at, seen: now, speed: (0.0, 0.0), way });
                if let [first, second] = &mut self.down[..] {
                    (first.way, second.way) = (Way::Spent, Way::Spent);
                    self.span = apart(first.at, second.at).max(1.0);
                }
                None
            }
            Phase::Move => self.moved(id, at, now),
            Phase::Up => {
                let finger = self.down.remove(self.down.iter().position(|finger| finger.id == id)?);
                match finger.way {
                    Way::Open | Way::Edge if apart(finger.start, at) < SLOP => Some(self.tapped(finger.start, now)),
                    // A finger that rested before it left doesn't throw the page.
                    Way::Across | Way::UpDown if now.duration_since(finger.seen) < Duration::from_millis(60) => {
                        Some(Act::Fling(finger.start, finger.speed))
                    }
                    _ => None,
                }
            }
            Phase::Lost => {
                self.down.retain(|finger| finger.id != id);
                None
            }
        }
    }

    fn tapped(&mut self, at: Point, now: Instant) -> Act {
        let twice = self
            .last_tap
            .is_some_and(|(before, when)| now.duration_since(when) < DOUBLE && apart(before, at) < 4.0 * SLOP);
        self.last_tap = (!twice).then_some((at, now));
        if twice { Act::Twice(at) } else { Act::Tap(at) }
    }

    fn moved(&mut self, id: u64, at: Point, now: Instant) -> Option<Act> {
        if let [first, second] = &mut self.down[..] {
            (if first.id == id { first } else { second }).at = at;
            let span = apart(self.down[0].at, self.down[1].at);
            let larger = span > self.span * PINCH;
            if !larger && span * PINCH > self.span {
                return None;
            }
            self.span = span.max(1.0);
            return Some(Act::Zoom(larger));
        }
        let finger = self.down.iter_mut().find(|finger| finger.id == id)?;
        let far = (at.0 - finger.start.0, at.1 - finger.start.1);
        if matches!(finger.way, Way::Open | Way::Edge) && apart(finger.start, at) >= SLOP {
            let across = far.0.abs() > far.1.abs();
            finger.way = match finger.way {
                Way::Edge if across => Way::Edge,
                _ if across => Way::Across,
                _ => Way::UpDown,
            };
            if finger.way != Way::Edge {
                // The page starts to move from here, without a jump.
                (finger.at, finger.seen) = (at, now);
                return None;
            }
        }
        let by = match finger.way {
            Way::Edge if far.0 > BACK => {
                finger.way = Way::Spent;
                return Some(Act::Back);
            }
            Way::Across => (at.0 - finger.at.0, 0.0),
            Way::UpDown => (0.0, at.1 - finger.at.1),
            _ => return None,
        };
        let took = now.duration_since(finger.seen).as_secs_f32().max(0.001);
        // Screens tell the place in uneven steps, so the speed is an average of the last few.
        let mix = |old: f32, step: f32| old * 0.65 + step / took * 0.35;
        finger.speed = (mix(finger.speed.0, by.0), mix(finger.speed.1, by.1));
        (finger.at, finger.seen) = (at, now);
        Some(Act::Pull(finger.start, by))
    }

    /// Asked for again and again while a finger is down.
    pub fn held(&mut self, now: Instant) -> Option<Act> {
        let [finger] = &mut self.down[..] else { return None };
        if !matches!(finger.way, Way::Open | Way::Edge) || now.duration_since(finger.began) < HELD {
            return None;
        }
        finger.way = Way::Spent;
        Some(Act::Held(finger.start))
    }

    pub fn any(&self) -> bool {
        !self.down.is_empty()
    }
}

/// How far a page that was let go moves in this time, and the speed it has left. None once it rests.
fn glide(speed: Point, time: f32) -> Option<(Point, Point)> {
    if speed.0.hypot(speed.1) < STILL {
        return None;
    }
    let left = (-FRICTION * time).exp();
    let way = |speed: f32| speed * (1.0 - left) / FRICTION;
    Some(((way(speed.0), way(speed.1)), (speed.0 * left, speed.1 * left)))
}

pub use window::happened;

mod window {
    use std::cell::RefCell;
    use std::time::{Duration, Instant};

    use slint::platform::{PointerEventButton, WindowEvent};
    use slint::winit_030::winit::event::{TouchPhase, WindowEvent as Happened};
    use slint::{ComponentHandle, LogicalPosition, Timer, TimerMode, Weak};

    use super::{Act, Fingers, Phase, Point, glide};
    use crate::app::{App, with};
    use crate::input::Press;
    use crate::{MainWindow, Screen, Tunes, Ui};

    /// After a touch some systems also move the mouse there, which doesn't mean that someone took the mouse.
    const ECHO: Duration = Duration::from_millis(900);

    #[derive(Default)]
    struct State {
        fingers: Fingers,
        /// Slint gets this touch as it is.
        plain: bool,
        last: Option<Instant>,
        thrown: Option<(Point, Point, Instant)>,
        beat: Timer,
    }

    thread_local! {
        static STATE: RefCell<State> = RefCell::default();
    }

    /// Whether the touch is handled here, so that nothing else should hear of it.
    pub struct Touch(pub bool);

    pub fn happened(window: &Weak<MainWindow>, event: &Happened, scale: f32) -> Touch {
        let now = Instant::now();
        let (id, phase, at) = match event {
            Happened::Touch(touch) => {
                let phase = match touch.phase {
                    TouchPhase::Started => Phase::Down,
                    TouchPhase::Moved => Phase::Move,
                    TouchPhase::Ended => Phase::Up,
                    TouchPhase::Cancelled => Phase::Lost,
                };
                (touch.id, phase, (touch.location.x as f32 / scale, touch.location.y as f32 / scale))
            }
            #[cfg(debug_assertions)]
            _ if let Some((phase, at)) = pretend(event, scale) => (0, phase, at),
            Happened::CursorMoved { .. } | Happened::MouseInput { .. } => {
                let echo = STATE.with_borrow(|state| state.last.is_some_and(|last| last.elapsed() < ECHO));
                if !echo {
                    fingers(window, false);
                }
                return Touch(false);
            }
            _ => return Touch(false),
        };
        let Some(open) = window.upgrade() else { return Touch(false) };
        if phase == Phase::Down {
            let woke = with(App::wake_from_touch);
            fingers(window, true);
            STATE.with_borrow_mut(|state| {
                state.thrown = None;
                if !state.fingers.any() {
                    state.plain = !woke && follows_the_finger(&open, at);
                }
            });
            if woke {
                return Touch(true);
            }
        }
        let (act, plain) = STATE.with_borrow_mut(|state| {
            state.last = Some(now);
            if state.plain { (None, true) } else { (state.fingers.touch(id, phase, at, now), false) }
        });
        if plain {
            return Touch(false);
        }
        if let Some(act) = act {
            perform(&open, act);
        }
        let weak = window.clone();
        STATE.with_borrow_mut(|state| {
            if !state.beat.running() {
                state.beat.start(TimerMode::Repeated, Duration::from_millis(8), move || beat(&weak));
            }
        });
        Touch(true)
    }

    /// With NUVIO_MAX_FINGER the mouse stands in for a finger, for trying this without a touchscreen.
    #[cfg(debug_assertions)]
    fn pretend(event: &Happened, scale: f32) -> Option<(Phase, Point)> {
        use slint::winit_030::winit::event::ElementState;
        thread_local!(static MOUSE: std::cell::Cell<(Point, bool)> = std::cell::Cell::default());
        std::env::var_os("NUVIO_MAX_FINGER")?;
        let (at, down) = MOUSE.get();
        match event {
            Happened::CursorMoved { position, .. } => {
                let at = (position.x as f32 / scale, position.y as f32 / scale);
                MOUSE.set((at, down));
                down.then_some((Phase::Move, at))
            }
            Happened::MouseInput { state, .. } => {
                let down = *state == ElementState::Pressed;
                MOUSE.set((at, down));
                Some((if down { Phase::Down } else { Phase::Up }, at))
            }
            _ => None,
        }
    }

    fn fingers(window: &Weak<MainWindow>, on: bool) {
        if let Some(window) = window.upgrade() {
            let ui = window.global::<Ui>();
            if ui.get_fingers() != on {
                ui.set_fingers(on);
            }
        }
    }

    /// Whether what lies there is dragged itself: the line of the time, the volume, a scroll bar or the window.
    fn follows_the_finger(window: &MainWindow, at: Point) -> bool {
        let ui = window.global::<Ui>();
        let unit = ui.get_u();
        let (wide, tall) = (ui.get_win_w(), ui.get_win_h());
        if ui.get_mini() || at.0 > wide - 14.0 * unit {
            return true;
        }
        match ui.get_screen() {
            Screen::Player => ui.get_player_controls() && at.1 > tall - 180.0 * unit,
            Screen::Song => at.1 > tall * 0.62,
            // The music that plays has its bar at the bottom.
            _ => {
                (window.global::<Tunes>().get_on() && at.1 > tall - 92.0 * unit)
                    || (at.1 < 12.0 * unit && ui.get_frameless())
            }
        }
    }

    fn perform(window: &MainWindow, act: Act) {
        let place = |at: Point| LogicalPosition::new(at.0, at.1);
        let tell = |event| window.window().dispatch_event(event);
        let press = |at, button| {
            tell(WindowEvent::PointerMoved { position: place(at) });
            tell(WindowEvent::PointerPressed { position: place(at), button });
            tell(WindowEvent::PointerReleased { position: place(at), button });
            // Nothing stays lit where the finger was.
            tell(WindowEvent::PointerExited);
        };
        match act {
            Act::Twice(at) if window.global::<Ui>().get_screen() == Screen::Player => {
                let share = at.0 / window.global::<Ui>().get_win_w().max(1.0);
                with(|app| app.tapped_twice(share));
            }
            Act::Tap(at) | Act::Twice(at) => press(at, PointerEventButton::Left),
            Act::Held(at) => press(at, PointerEventButton::Right),
            Act::Pull(at, by) => {
                tell(WindowEvent::PointerScrolled { position: place(at), delta_x: by.0, delta_y: by.1 });
                tell(WindowEvent::PointerExited);
            }
            Act::Fling(at, speed) => STATE.with_borrow_mut(|state| state.thrown = Some((at, speed, Instant::now()))),
            Act::Back => {
                with(|app| app.press(Press::Back, false));
            }
            Act::Zoom(larger) => {
                with(|app| app.zoom(larger));
            }
        }
    }

    /// While a finger is down, or a page still glides.
    fn beat(window: &Weak<MainWindow>) {
        let now = Instant::now();
        let act = STATE.with_borrow_mut(|state| {
            if let Some((at, speed, last)) = state.thrown {
                let glided = glide(speed, now.duration_since(last).as_secs_f32());
                state.thrown = glided.map(|(_, speed)| (at, speed, now));
                return glided.map(|(way, _)| Act::Pull(at, way));
            }
            if !state.fingers.any() {
                state.beat.stop();
                return None;
            }
            state.fingers.held(now)
        });
        if let (Some(act), Some(window)) = (act, window.upgrade()) {
            perform(&window, act);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    struct Hand(Fingers, Instant);

    impl Hand {
        fn new() -> Self {
            Self(Fingers::default(), Instant::now())
        }

        fn at(&mut self, millis: u64, id: u64, phase: Phase, at: Point) -> Option<Act> {
            self.0.touch(id, phase, at, self.1 + Duration::from_millis(millis))
        }
    }

    #[test]
    fn a_short_touch_is_a_tap_and_two_are_told_apart() {
        let mut hand = Hand::new();
        hand.at(0, 1, Phase::Down, (200.0, 200.0));
        assert_eq!(hand.at(20, 1, Phase::Move, (203.0, 201.0)), None);
        assert_eq!(hand.at(80, 1, Phase::Up, (203.0, 201.0)), Some(Act::Tap((200.0, 200.0))));
        hand.at(180, 1, Phase::Down, (205.0, 200.0));
        assert_eq!(hand.at(240, 1, Phase::Up, (205.0, 200.0)), Some(Act::Twice((205.0, 200.0))));
        hand.at(300, 1, Phase::Down, (205.0, 200.0));
        assert_eq!(hand.at(340, 1, Phase::Up, (205.0, 200.0)), Some(Act::Tap((205.0, 200.0))));
    }

    #[test]
    fn a_drag_keeps_to_one_direction_and_is_thrown() {
        let mut hand = Hand::new();
        hand.at(0, 1, Phase::Down, (200.0, 400.0));
        assert_eq!(hand.at(10, 1, Phase::Move, (201.0, 385.0)), None);
        assert_eq!(hand.at(20, 1, Phase::Move, (215.0, 365.0)), Some(Act::Pull((200.0, 400.0), (0.0, -20.0))));
        let Some(Act::Fling(_, speed)) = hand.at(30, 1, Phase::Up, (215.0, 365.0)) else { panic!("not thrown") };
        assert!(speed.0 == 0.0 && speed.1 < -300.0, "{speed:?}");
        // One that rested first stays where it is.
        hand.at(100, 1, Phase::Down, (200.0, 400.0));
        hand.at(110, 1, Phase::Move, (200.0, 380.0));
        hand.at(120, 1, Phase::Move, (200.0, 360.0));
        assert_eq!(hand.at(400, 1, Phase::Up, (200.0, 360.0)), None);
    }

    #[test]
    fn a_finger_that_stays_opens_the_menu_once() {
        let mut hand = Hand::new();
        let start = hand.1;
        hand.at(0, 1, Phase::Down, (300.0, 300.0));
        assert_eq!(hand.0.held(start + Duration::from_millis(200)), None);
        assert_eq!(hand.0.held(start + HELD), Some(Act::Held((300.0, 300.0))));
        assert_eq!(hand.0.held(start + HELD * 2), None);
        assert_eq!(hand.at(1200, 1, Phase::Up, (300.0, 300.0)), None);
    }

    #[test]
    fn the_left_edge_goes_back_and_two_fingers_change_the_size() {
        let mut hand = Hand::new();
        hand.at(0, 1, Phase::Down, (5.0, 300.0));
        assert_eq!(hand.at(20, 1, Phase::Move, (50.0, 302.0)), None);
        assert_eq!(hand.at(40, 1, Phase::Move, (90.0, 303.0)), Some(Act::Back));
        assert_eq!(hand.at(60, 1, Phase::Up, (150.0, 303.0)), None);
        hand.at(100, 1, Phase::Down, (300.0, 300.0));
        hand.at(110, 2, Phase::Down, (400.0, 300.0));
        assert_eq!(hand.at(120, 2, Phase::Move, (410.0, 300.0)), None);
        assert_eq!(hand.at(130, 2, Phase::Move, (430.0, 300.0)), Some(Act::Zoom(true)));
        assert_eq!(hand.at(140, 2, Phase::Move, (390.0, 300.0)), Some(Act::Zoom(false)));
        assert_eq!(hand.at(150, 1, Phase::Up, (300.0, 300.0)), None);
    }

    #[test]
    fn a_thrown_page_comes_to_rest() {
        let (mut speed, mut way, mut steps) = ((0.0, 1500.0), 0.0, 0);
        while let Some((by, left)) = glide(speed, 0.016) {
            (speed, way, steps) = (left, way + by.1, steps + 1);
        }
        assert!((350.0..420.0).contains(&way) && steps < 90, "{way} in {steps}");
    }
}
