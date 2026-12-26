//! When the graphics card opens a video but shows nothing or gives up, the processor decodes it instead. What needed
//! that is remembered, so the next video of the kind starts that way. mpv itself steps in where a card refuses at once.

use std::collections::BTreeMap;

/// Seconds without a picture before something is wrong, and with one until all is well.
const BLIND: f64 = 3.0;
const WELL: f64 = 20.0;
/// How often a kind of video goes straight to the processor. Then the card gets another chance: its driver may be newer.
const USES: u32 = 10;

/// Kinds of video, such as "hevc 2160", with how often each still goes straight to the processor.
pub type Known = BTreeMap<String, u32>;

#[derive(Debug, PartialEq)]
pub enum Step {
    /// The processor should decode from here on.
    Processor,
    /// The processor can't either.
    GiveUp,
}

/// How one video is doing.
#[derive(Default)]
pub struct Repair {
    /// Where it last played, for starting again there after an error.
    pub position: f64,
    kind: String,
    processor: bool,
    /// Someone was told that the sound is missing.
    pub told: bool,
    settled: bool,
    blind_from: Option<f64>,
    well_from: Option<f64>,
}

impl Repair {
    /// The video is open. Says whether to begin with the processor.
    pub fn open(&mut self, kind: String, known: &mut Known) -> bool {
        self.kind = kind;
        if self.processor {
            return false;
        }
        let Some(uses) = known.get_mut(&self.kind) else { return false };
        *uses -= 1;
        if *uses == 0 {
            known.remove(&self.kind);
        }
        self.processor = true;
        self.settled = true;
        true
    }

    /// Playback ended with an error. Says whether the processor is still worth a try.
    pub fn failed(&mut self) -> bool {
        !std::mem::replace(&mut self.processor, true)
    }

    /// Called while it plays, with whether a picture is there.
    pub fn look(&mut self, position: f64, picture: bool, known: &mut Known) -> Option<Step> {
        // After a jump back, the seconds count from there.
        let since = |from: &mut Option<f64>| {
            let start = from.filter(|start| *start <= position).unwrap_or(position);
            *from = Some(start);
            position - start
        };
        self.position = position;
        if picture {
            self.blind_from = None;
            if self.processor && !self.settled && since(&mut self.well_from) >= WELL {
                self.settled = true;
                known.insert(self.kind.clone(), USES);
            }
            return None;
        }
        self.well_from = None;
        if since(&mut self.blind_from) < BLIND {
            return None;
        }
        self.blind_from = None;
        Some(if self.failed() { Step::Processor } else { Step::GiveUp })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn play(repair: &mut Repair, seconds: std::ops::Range<u32>, picture: bool, known: &mut Known) -> Vec<Step> {
        seconds.filter_map(|second| repair.look(f64::from(second), picture, known)).collect()
    }

    #[test]
    fn a_black_picture_goes_to_the_processor_and_is_then_given_up() {
        let (mut repair, mut known) = (Repair::default(), Known::new());
        repair.open("av1 2160".into(), &mut known);
        assert_eq!(play(&mut repair, 0..8, false, &mut known), [Step::Processor, Step::GiveUp]);
        assert!(known.is_empty());
    }

    #[test]
    fn what_the_processor_saved_starts_there_for_a_while() {
        let mut known = Known::new();
        let mut repair = Repair::default();
        assert!(!repair.open("av1 2160".into(), &mut known));
        assert!(repair.failed());
        assert!(!repair.failed());
        play(&mut repair, 0..30, true, &mut known);

        assert!(!Repair::default().open("hevc 2160".into(), &mut known));
        let starts = (0..50).filter(|_| Repair::default().open("av1 2160".into(), &mut known)).count();
        assert_eq!(starts, 10);
    }

    #[test]
    fn a_video_that_plays_teaches_nothing() {
        let (mut repair, mut known) = (Repair::default(), Known::new());
        repair.open("h264 1080".into(), &mut known);
        assert!(play(&mut repair, 0..100, true, &mut known).is_empty());
        assert!(known.is_empty());
    }

    #[test]
    fn a_jump_is_not_a_black_picture() {
        let (mut repair, mut known) = (Repair::default(), Known::new());
        assert_eq!(repair.look(10.0, false, &mut known), None);
        assert_eq!(repair.look(11.0, true, &mut known), None);
        assert_eq!(repair.look(3000.0, false, &mut known), None);
        assert_eq!(repair.look(20.0, false, &mut known), None);
        assert_eq!(repair.look(22.0, false, &mut known), None);
    }
}
