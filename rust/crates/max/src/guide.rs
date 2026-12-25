//! The TV guide: channels down the side, time across, and reminders for what is still to come.

use std::time::Duration;

use serde::{Deserialize, Serialize};
use slint::TimerMode;

use crate::app::{App, model, texts, with};
use crate::channels::clock;
use crate::input::{Press, follow};
use crate::live::Programme;
use crate::store::now;
use crate::{GuideBlock, Screen};

/// The guide shows this many minutes from now on.
const REACH: i64 = 24 * 60;
/// Rows made above and below the ones in view, so that nothing is missing while it glides.
const SPARE_ROWS: usize = 3;
/// How long after its start someone is still told about a programme, in seconds.
const LATE: i64 = 10 * 60;
/// Shorter holes in a guide are not worth a block.
const HOLE: i64 = 2;

/// Where the guide is, in minutes after `base`.
#[derive(Default)]
pub struct View {
    pub open: bool,
    /// The half hour the guide starts with, as a time.
    base: i64,
    from: i64,
    /// The time the focus stays at while it goes up and down.
    at: i64,
    /// What the blocks on the screen were made for.
    pub made: Option<(usize, i64)>,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Reminder {
    /// The channel's id and name.
    pub channel: String,
    pub name: String,
    pub title: String,
    pub start: i64,
}

/// A part of a channel's line, in minutes after the start of the guide.
#[derive(Debug, Clone, PartialEq)]
struct Block<'a> {
    from: i64,
    to: i64,
    programme: Option<&'a Programme>,
}

/// A channel's day without holes, so that the focus always has somewhere to go.
fn blocks(programmes: &[Programme], base: i64) -> Vec<Block<'_>> {
    let mut blocks: Vec<Block> = Vec::new();
    let mut reached = 0;
    for programme in programmes {
        let (from, to) = ((programme.start - base).div_euclid(60), (programme.end - base).div_euclid(60));
        let from = from.max(reached);
        let to = to.min(REACH);
        if to <= from {
            continue;
        }
        if from - reached >= HOLE {
            blocks.push(Block { from: reached, to: from, programme: None });
        }
        let from = if from - reached < HOLE { reached } else { from };
        blocks.push(Block { from, to, programme: Some(programme) });
        reached = to;
    }
    if REACH - reached >= HOLE {
        blocks.push(Block { from: reached, to: REACH, programme: None });
    }
    blocks
}

impl App {
    pub fn guide_is_open(&self) -> bool {
        self.live.view.open
    }

    /// The zone of the channels: the guide's or the list's.
    pub fn channel_zone(&self) -> usize {
        if self.live.view.open { 6 } else { 1 }
    }

    pub fn open_guide(&mut self, open: bool) {
        if open && self.live.rows.guide.borrow().is_empty() {
            return self.toast("Your playlists bring no guide");
        }
        let row = self.live.focus.min(self.live.rows.list.borrow().len().saturating_sub(1));
        self.live.view.open = open;
        self.store.data.live_guide = open;
        self.store.save();
        self.start_guide();
        (self.zone, self.row, self.col) = (self.channel_zone(), row, 0);
        self.live.focus = row;
        self.live_moved();
        self.show_focus();
    }

    /// Puts the guide to the present.
    pub fn start_guide(&mut self) {
        let time = now() as i64;
        let view = &mut self.live.view;
        view.open &= !self.live.rows.guide.borrow().is_empty();
        view.base = time - time.rem_euclid(30 * 60);
        (view.from, view.at, view.made) = (0, (time - view.base) / 60, None);
        let hours = (0..=REACH / 30).map(|half| clock(view.base + half * 30 * 60));
        let hours = texts(hours.collect::<Vec<_>>());
        let open = view.open;
        self.ui(|ui| {
            ui.set_guide_hours(hours);
            ui.set_guide_open(open);
        });
    }

    /// Goes on with the time while the guide is open.
    pub fn guide_clock(&mut self) {
        if self.live.view.open && self.live.view.from == 0 && self.minute() >= 30 {
            self.start_guide();
        }
        self.live.view.made = None;
        self.show_guide();
    }

    /// The minutes the screen has room for.
    fn guide_span(&self) -> i64 {
        self.ui(|ui| ui.get_guide_span()).filter(|span| *span >= 30.0).map_or(150, |span| span as i64)
    }

    /// The part of the focused channel's line under the focus: its start, its end, and the programme.
    fn focused_block(&self) -> Option<(i64, i64, Option<Programme>)> {
        let at = self.live.rows.list.borrow().get(self.live.focus).copied()?;
        let (channels, guide) = (self.live.rows.channels.borrow(), self.live.rows.guide.borrow());
        let blocks = blocks(guide.of(channels.get(at)?), self.live.view.base);
        let time = self.live.view.at;
        let block = blocks.iter().find(|block| time < block.to).or(blocks.last())?;
        Some((block.from, block.to, block.programme.cloned()))
    }

    pub fn guide_press(&mut self, press: Press) {
        let rows = self.live.rows.list.borrow().len();
        let Some((from, to, programme)) = self.focused_block() else { return };
        let span = self.guide_span();
        match press {
            Press::Up if self.row == 0 => (self.zone, self.row, self.col) = (5, 0, 1),
            Press::Up => self.row -= 1,
            Press::Down => self.row = (self.row + 1).min(rows.saturating_sub(1)),
            Press::Right if to < REACH => {
                let view = &mut self.live.view;
                view.at = to;
                // Keeps some of what follows in view.
                if to + 30 > view.from + span {
                    view.from = (to - span / 3).min(REACH - span).max(0);
                    view.from -= view.from % 30;
                }
            }
            Press::Left if from > self.live.view.from.min(self.minute()) => {
                let view = &mut self.live.view;
                if from > view.from {
                    view.at = from - 1;
                    if view.at < view.from {
                        view.from = (view.at - view.at % 30).max(0);
                    }
                } else {
                    view.from = (view.from - 60).max(0);
                    view.at = view.from.max(from);
                }
            }
            Press::Left => return self.press_from_dock(press),
            Press::Ok => return self.use_block(from, programme),
            _ => {}
        }
        self.live_moved();
    }

    /// The present, in minutes after the start of the guide.
    fn minute(&self) -> i64 {
        (now() as i64 - self.live.view.base) / 60
    }

    /// Watches what is on, or sets a reminder for what is to come.
    fn use_block(&mut self, from: i64, programme: Option<Programme>) {
        let Some(at) = self.live.rows.list.borrow().get(self.live.focus).copied() else { return };
        match programme {
            Some(programme) if programme.start > now() as i64 => self.toggle_reminder(at, &programme),
            None if from > self.minute() => {}
            _ => self.watch(at),
        }
    }

    /// A block under the mouse: chosen, and used when it was clicked.
    pub fn guide_point(&mut self, row: usize, minute: usize, click: bool) {
        let minute = minute as i64;
        if row >= self.live.rows.list.borrow().len() {
            return;
        }
        if !click && self.live.focus == row && self.live.view.at == minute {
            return;
        }
        (self.zone, self.row, self.col) = (6, row, 0);
        (self.live.focus, self.live.view.at) = (row, minute);
        self.show_guide();
        if click && let Some((from, _, programme)) = self.focused_block() {
            self.use_block(from, programme);
        }
    }

    pub fn guide_wheel(&mut self, x: isize, y: isize) {
        let rows = self.live.rows.list.borrow().len();
        let shown = self.guide_rows();
        self.live.scroll = self.live.scroll.saturating_add_signed(y).min(rows.saturating_sub(shown));
        let most = (REACH - self.guide_span()).max(0);
        let view = &mut self.live.view;
        view.from = (view.from + x as i64 * 30).clamp(0, most - most % 30);
        self.show_guide();
    }

    /// Goes back to the present.
    pub fn guide_now(&mut self) {
        (self.live.view.from, self.live.view.at) = (0, self.minute());
        self.show_guide();
    }

    fn guide_rows(&self) -> usize {
        self.ui(|ui| ui.get_guide_rows()).map_or(8, |rows| rows.max(1) as usize)
    }

    pub fn follow_guide(&mut self) {
        self.live.scroll = follow(self.live.scroll, self.live.focus, self.guide_rows());
    }

    pub fn show_guide(&mut self) {
        if !self.live.view.open || self.screen != Screen::Live {
            return;
        }
        let (scroll, from, base) = (self.live.scroll, self.live.view.from, self.live.view.base);
        if self.live.view.made != Some((scroll, from)) {
            self.live.view.made = Some((scroll, from));
            self.make_blocks();
        }
        let focused = self.focused_block();
        let (start, end, programme) = focused.unwrap_or((0, 0, None));
        let list = self.live.rows.list.borrow().get(self.live.focus).copied();
        let row = list.and_then(|at| self.live.rows.row(at)).unwrap_or_default();
        let time = now() as i64;
        let (title, about, when, hint) = match &programme {
            Some(programme) => {
                let when = format!("{} to {}", clock(programme.start), clock(programme.end));
                let hint = match () {
                    () if programme.start <= time => format!("{} min left", (programme.end - time + 59).max(0) / 60),
                    () if self.reminded(list, programme.start) => "You will be reminded".to_owned(),
                    () => "Press to be reminded".to_owned(),
                };
                (programme.title.clone(), programme.about.clone(), when, hint)
            }
            None => (row.name.to_string(), String::new(), "The guide doesn't tell what is on".into(), String::new()),
        };
        let meta = [row.name.as_str(), &when, &hint];
        let meta = texts(meta.iter().filter(|part| !part.is_empty() && **part != title));
        let (focus, minute) = (self.live.focus as i32, self.minute());
        self.ui(|ui| {
            ui.set_channel_scroll(scroll as i32);
            ui.set_guide_from(from as f32);
            ui.set_guide_row(focus);
            ui.set_guide_at(start as i32);
            ui.set_guide_length((end - start) as f32);
            ui.set_guide_now(((time - base) as f32 / 60.0).max(minute as f32));
            ui.set_guide_title(title.into());
            ui.set_guide_meta(meta);
            ui.set_guide_about(about.into());
        });
    }

    /// The blocks in view and a little around them.
    fn make_blocks(&self) {
        let rows = &self.live.rows;
        let (list, channels, guide) = (rows.list.borrow(), rows.channels.borrow(), rows.guide.borrow());
        let view = &self.live.view;
        let (first, last) = (view.from - 90, view.from + self.guide_span() + 90);
        let start = self.live.scroll.saturating_sub(SPARE_ROWS);
        let count = self.guide_rows() + 2 * SPARE_ROWS;
        let time = now() as i64;
        let mut made = Vec::new();
        for (row, at) in list.iter().enumerate().skip(start).take(count) {
            for block in blocks(guide.of(&channels[*at]), view.base) {
                if block.to <= first || block.from >= last {
                    continue;
                }
                let programme = block.programme;
                made.push(GuideBlock {
                    row: row as i32,
                    at: block.from as i32,
                    length: (block.to - block.from) as f32,
                    title: programme.map_or("", |programme| programme.title.as_str()).into(),
                    time: programme.map(|programme| clock(programme.start)).unwrap_or_default().into(),
                    on: programme.is_some_and(|programme| programme.start <= time && time < programme.end),
                    reminded: programme.is_some_and(|programme| self.reminded(Some(*at), programme.start)),
                });
            }
        }
        self.ui(|ui| ui.set_guide_blocks(model(made)));
    }

    // Reminders

    fn reminded(&self, at: Option<usize>, start: i64) -> bool {
        let channels = self.live.rows.channels.borrow();
        let Some(channel) = at.and_then(|at| channels.get(at)) else { return false };
        self.store.data.reminders.iter().any(|known| known.channel == channel.id && known.start == start)
    }

    fn toggle_reminder(&mut self, at: usize, programme: &Programme) {
        let Some(channel) = self.live.rows.channels.borrow().get(at).cloned() else { return };
        let set = !self.reminded(Some(at), programme.start);
        let reminders = &mut self.store.data.reminders;
        if set {
            reminders.push(Reminder {
                channel: channel.id,
                name: channel.name,
                title: programme.title.clone(),
                start: programme.start,
            });
        } else {
            reminders.retain(|known| known.channel != channel.id || known.start != programme.start);
        }
        self.store.save();
        self.live.view.made = None;
        self.show_guide();
        let text = if set {
            format!("You will be told when {} starts, while NUVIO MAX is open", programme.title)
        } else {
            "The reminder is gone".to_owned()
        };
        self.toast(&text);
        self.watch_reminders();
    }

    /// Looks at the time now and then, as long as there are reminders.
    pub fn watch_reminders(&self) {
        if self.store.data.reminders.is_empty() {
            return self.live.bell.stop();
        }
        if !self.live.bell.running() {
            self.live.bell.start(TimerMode::Repeated, Duration::from_secs(10), || with(App::ring));
        }
    }

    fn ring(&mut self) {
        // The TV's player covers the app, so the message waits until it closes.
        if cfg!(target_os = "android") && self.screen == Screen::Player {
            return;
        }
        let time = now() as i64;
        let (due, later): (Vec<_>, Vec<_>) =
            std::mem::take(&mut self.store.data.reminders).into_iter().partition(|known| known.start <= time);
        self.store.data.reminders = later;
        if due.is_empty() {
            return;
        }
        self.store.save();
        self.live.view.made = None;
        self.show_guide();
        if let Some(due) = due.iter().rfind(|due| due.start + LATE > time) {
            self.toast(&format!("{} starts now on {}", due.title, due.name));
        }
        self.watch_reminders();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_line_has_no_holes_and_no_overlaps() {
        let programme = |from: i64, to: i64| Programme { start: from * 60, end: to * 60, ..Programme::default() };
        let day = [programme(-20, 25), programme(26, 60), programme(50, 90), programme(120, 9000)];
        let line: Vec<_> =
            blocks(&day, 0).iter().map(|block| (block.from, block.to, block.programme.is_some())).collect();
        assert_eq!(line, [(0, 25, true), (25, 60, true), (60, 90, true), (90, 120, false), (120, REACH, true)]);
        assert_eq!(blocks(&[], 0), [Block { from: 0, to: REACH, programme: None }]);
    }
}
