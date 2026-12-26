//! The Live TV screen: groups, channels, what is on, and going from channel to channel while one plays.

use std::cell::{Cell, RefCell};
use std::collections::HashMap;
use std::path::{Path, PathBuf};
use std::rc::Rc;
use std::time::{Duration, Instant};

use nuvio_core::streams::{Header, ProxyHeaders, Stream};
use serde::{Deserialize, Serialize};
use slint::{Image, Model, ModelNotify, ModelTracker, SharedString, Timer, TimerMode};

use crate::app::{App, Place, model, post, with};
use crate::art::Shape;
use crate::clock;
use crate::input::{Press, follow};
use crate::live::{self, Channel, Guide, List, Programme};
use crate::store::{now, replace_private};
use crate::titles::Title;
use crate::{ChannelRow, ProgrammeRow, Screen, TrackRow};

/// The kind of a title that is a channel.
pub const KIND: &str = "live";
const LIST_LASTS: u64 = 6 * 3600;
const GUIDE_LASTS: u64 = 3 * 3600;
const RECENT: usize = 20;
/// Channels in the player's own list, around the one that plays.
const IN_PLAYER: usize = 300;
/// How often a channel that broke off is started again.
const TRIES: u32 = 3;

/// The channels on the screen. Only the ones that are drawn are ever made into rows.
#[derive(Default)]
pub struct Rows {
    pub channels: RefCell<Rc<Vec<Channel>>>,
    /// Which channels are shown, as places in `channels`.
    pub list: RefCell<Vec<usize>>,
    pub guide: RefCell<Rc<Guide>>,
    logos: RefCell<HashMap<usize, Image>>,
    favourites: RefCell<Vec<String>>,
    pub wall: RefCell<Vec<String>>,
    on: Cell<Option<usize>>,
    now: Cell<i64>,
    notify: ModelNotify,
}

impl Rows {
    /// Something about the channels changed.
    pub fn tell(&self) {
        self.notify.reset();
    }

    pub fn row(&self, at: usize) -> Option<ChannelRow> {
        let channels = self.channels.borrow();
        let channel = channels.get(at)?;
        let guide = self.guide.borrow();
        let (on, next) = guide.now(channel, self.now.get());
        let logo = self.logos.borrow().get(&at).cloned();
        Some(ChannelRow {
            name: channel.name.as_str().into(),
            now: on.map_or_else(|| channel.group.as_str().into(), |on| on.title.as_str().into()),
            next: next.map(|next| format!("{}  {}", clock::at(next.start), next.title)).unwrap_or_default().into(),
            progress: on.map_or(0.0, |on| on.share(self.now.get())),
            has_logo: logo.is_some(),
            logo: logo.unwrap_or_default(),
            favourite: self.favourites.borrow().contains(&channel.id),
            wall: self.wall.borrow().contains(&channel.id),
            playing: self.on.get() == Some(at),
        })
    }
}

impl Model for Rows {
    type Data = ChannelRow;

    fn row_count(&self) -> usize {
        self.list.borrow().len()
    }

    fn row_data(&self, row: usize) -> Option<ChannelRow> {
        let at = *self.list.borrow().get(row)?;
        self.row(at)
    }

    fn model_tracker(&self) -> &dyn ModelTracker {
        &self.notify
    }
}

/// A name in the list of groups, and the channels in it.
struct Group {
    name: String,
    members: Vec<usize>,
}

/// What is kept of playlists and guides between runs, so that Live TV opens at once.
#[derive(Default, Clone, Serialize, Deserialize)]
#[serde(default)]
struct Saved {
    lists: HashMap<String, (u64, List)>,
    guide: Guide,
    guide_read: u64,
}

#[derive(Default)]
pub struct Live {
    pub rows: Rc<Rows>,
    pub view: crate::guide::View,
    /// Looks whether a reminder is due.
    pub bell: Timer,
    saved: Saved,
    /// The kept lists were read from the disk.
    opened: bool,
    waiting: usize,
    guide_waiting: bool,
    failed: Option<String>,
    groups: Vec<Group>,
    pub group: usize,
    group_name: String,
    group_scroll: usize,
    pub scroll: usize,
    /// The row the focus was on before it went to the buttons.
    pub focus: usize,
    filter: String,
    /// The channel under the mouse.
    over: Option<usize>,
    clock: Timer,
    tries: u32,
    /// Counts the channels that were chosen, so a late address of an earlier one is ignored.
    turn: u64,
    started: Option<Instant>,
}

fn count(number: usize) -> String {
    let digits = number.to_string();
    let parts: Vec<_> =
        digits.as_bytes().rchunks(3).rev().map(|part| String::from_utf8_lossy(part).into_owned()).collect();
    parts.join(",")
}

fn file(folder: &Path) -> PathBuf {
    folder.join("live.json")
}

fn write(folder: &Path, saved: &Saved) {
    // The links hold logins.
    if let Err(error) = replace_private(&file(folder), saved) {
        eprintln!("The channels can't be saved: {error}");
    }
}

/// The groups: everything, the viewer's own, and those of the playlists in their order.
fn groups(channels: &[Channel], favourites: &[String], recent: &[String]) -> Vec<Group> {
    let places: HashMap<&str, usize> =
        channels.iter().enumerate().map(|(at, channel)| (channel.id.as_str(), at)).collect();
    let own = |ids: &[String]| ids.iter().filter_map(|id| places.get(id.as_str()).copied()).collect::<Vec<_>>();
    let mut all = vec![Group { name: "All channels".into(), members: (0..channels.len()).collect() }];
    for (name, ids) in [("Favourites", favourites), ("Recent", recent)] {
        let members = own(ids);
        if !members.is_empty() {
            all.push(Group { name: name.into(), members });
        }
    }
    let first = all.len();
    let mut known: HashMap<&str, usize> = HashMap::new();
    for (at, channel) in channels.iter().enumerate() {
        let name = if channel.group.is_empty() { "Other" } else { &channel.group };
        let place = *known.entry(name).or_insert_with(|| {
            all.push(Group { name: name.into(), members: Vec::new() });
            all.len() - 1
        });
        all[place].members.push(at);
    }
    // One group is the same as all channels.
    if all.len() == first + 1 {
        all.pop();
    }
    all
}

impl App {
    pub fn is_live(&self) -> bool {
        self.title.kind == KIND
    }

    pub fn has_playlists(&self) -> bool {
        self.store.data.playlists.iter().any(|playlist| playlist.enabled)
    }

    // Loading

    /// Reads what was kept, then asks for what is old.
    pub fn load_live(&mut self) {
        if !self.has_playlists() {
            return;
        }
        if self.live.opened {
            return self.renew_live(false);
        }
        self.live.opened = true;
        let folder = self.data_folder.clone();
        self.spawn(async move {
            let saved = tokio::task::spawn_blocking(move || {
                let bytes = std::fs::read(file(&folder)).ok()?;
                serde_json::from_slice::<Saved>(&bytes).ok()
            });
            let saved = saved.await.ok().flatten().unwrap_or_default();
            post(move |app| {
                app.live.saved = saved;
                app.forget_removed_lists();
                app.channels_changed();
                app.renew_live(false);
            });
        });
    }

    /// Loads the playlists that are old, or all of them.
    pub fn renew_live(&mut self, all: bool) {
        if self.live.waiting > 0 {
            return;
        }
        let old = |read: u64, lasts: u64| all || read + lasts < now();
        let lists = &self.live.saved.lists;
        let wanted: Vec<_> = self
            .store
            .data
            .playlists
            .iter()
            .filter(|playlist| playlist.enabled)
            .filter(|playlist| lists.get(&live::fingerprint(&playlist.link)).is_none_or(|list| old(list.0, LIST_LASTS)))
            .cloned()
            .collect();
        self.live.failed = None;
        self.live.waiting = wanted.len();
        for playlist in wanted {
            let client = self.client.clone();
            self.spawn(async move {
                let result = live::load(&client, &playlist).await;
                post(move |app| app.list_arrived(&playlist, result));
            });
        }
        if self.live.waiting == 0 {
            self.renew_guide(all);
        }
        self.show_live_note();
    }

    fn list_arrived(&mut self, playlist: &live::Playlist, result: anyhow::Result<List>) {
        self.live.waiting = self.live.waiting.saturating_sub(1);
        match result {
            Ok(list) => {
                let key = live::fingerprint(&playlist.link);
                let same = self.live.saved.lists.get(&key).is_some_and(|known| known.1 == list);
                self.live.saved.lists.insert(key, (now(), list));
                if !same {
                    self.live.saved.guide_read = 0;
                    self.channels_changed();
                }
            }
            Err(error) => self.live.failed = Some(format!("{} didn't load. {error}", playlist.name)),
        }
        if self.live.waiting == 0 {
            self.renew_guide(false);
        }
        self.show_live_note();
    }

    fn renew_guide(&mut self, all: bool) {
        let read = self.live.saved.guide_read;
        let fresh = !all && read + GUIDE_LASTS > now();
        if self.live.guide_waiting || fresh {
            return;
        }
        let links: Vec<String> = self.lists().flat_map(|list| list.guides.clone()).collect();
        let channels = self.live.rows.channels.borrow().clone();
        let channels: Vec<_> = channels.iter().map(|channel| (channel.guide.clone(), channel.name.clone())).collect();
        self.live.guide_waiting = true;
        let (client, folder) = (self.client.clone(), self.data_folder.clone());
        self.spawn(async move {
            let guide = live::load_guide(&client, links, channels, now() as i64).await;
            post(move |app| {
                app.live.guide_waiting = false;
                // Without an answer the old guide is still better than none.
                if !guide.is_empty() {
                    app.live.saved.guide = guide;
                }
                app.live.saved.guide_read = now();
                app.guide_changed();
                let saved = app.live.saved.clone();
                app.runtime.spawn_blocking(move || write(&folder, &saved));
            });
        });
    }

    /// The lists of the playlists that are on, in their order.
    fn lists(&self) -> impl Iterator<Item = &List> {
        let playlists = self.store.data.playlists.iter().filter(|playlist| playlist.enabled);
        playlists.filter_map(|playlist| Some(&self.live.saved.lists.get(&live::fingerprint(&playlist.link))?.1))
    }

    /// The playlists themselves changed: one was added, removed, moved or switched.
    pub fn playlists_changed(&mut self) {
        self.store.save();
        self.forget_removed_lists();
        self.live.saved.guide_read = 0;
        self.channels_changed();
        self.load_live();
    }

    /// Drops the channels of playlists that are gone, also from the disk, because their links hold logins.
    fn forget_removed_lists(&mut self) {
        let playlists = &self.store.data.playlists;
        let known: Vec<_> = playlists.iter().map(|playlist| live::fingerprint(&playlist.link)).collect();
        let lists = &mut self.live.saved.lists;
        let before = lists.len();
        lists.retain(|key, _| known.contains(key));
        // Until the file was read there is nothing here to compare with. Without a playlist it is never read.
        if lists.len() < before || known.is_empty() {
            let (folder, saved) = (self.data_folder.clone(), self.live.saved.clone());
            self.runtime.spawn_blocking(move || write(&folder, &saved));
        }
    }

    /// How many channels a playlist has, once it was read.
    pub fn channels_in(&self, link: &str) -> Option<String> {
        let list = &self.live.saved.lists.get(&live::fingerprint(link))?.1;
        Some(match list.channels.len() {
            1 => "TV playlist with 1 channel".into(),
            channels => format!("TV playlist with {} channels", count(channels)),
        })
    }

    fn channels_changed(&mut self) {
        let playing = self.live.rows.on.get().and_then(|at| Some(self.live.rows.channels.borrow().get(at)?.id.clone()));
        let mut all: Vec<Channel> = self.lists().flat_map(|list| list.channels.iter().cloned()).collect();
        let mut seen = std::collections::HashSet::new();
        all.retain(|channel| seen.insert(channel.id.clone()));
        self.live.rows.on.set(playing.and_then(|id| all.iter().position(|channel| channel.id == id)));
        self.forget_places(|place| matches!(place, Place::Channel(_)));
        self.live.rows.logos.borrow_mut().clear();
        *self.live.rows.channels.borrow_mut() = Rc::new(all);
        self.guide_changed();
        self.group_again();
    }

    fn guide_changed(&mut self) {
        *self.live.rows.guide.borrow_mut() = Rc::new(self.live.saved.guide.clone());
        if self.screen == Screen::Live {
            // The guide that was open last time opens once it is there.
            if self.store.data.live_guide && !self.live.view.open && matches!(self.zone, 1 | 3) {
                self.live.view.open = true;
                self.start_guide();
                if self.zone == 1 {
                    self.zone = self.channel_zone();
                }
                self.show_focus();
            }
            self.show_live_note();
        }
        self.live_clock();
    }

    fn live_clock(&mut self) {
        self.live.rows.now.set(now() as i64);
        self.live.rows.notify.reset();
        if self.screen == Screen::Live {
            self.show_channel();
            self.guide_clock();
        }
    }

    // The screen

    pub fn show_live(&mut self) {
        self.leave_hero();
        self.scene_of(None, false);
        self.live.over = None;
        self.live.filter.clear();
        self.load_live();
        self.group_again();
        self.live.rows.now.set(now() as i64);
        self.live.view.open = self.store.data.live_guide;
        self.start_guide();
        let rows = self.live.rows.clone();
        self.ui(|ui| ui.set_channels(slint::ModelRc::from(rows)));
        self.live.clock.start(TimerMode::Repeated, Duration::from_secs(20), || {
            with(|app| {
                if app.screen == Screen::Live {
                    app.live_clock();
                }
            });
        });
        self.focus_channels();
        self.show_live_note();
    }

    /// Puts the focus on the channel that played last, or the first one.
    fn focus_channels(&mut self) {
        let list = self.live.rows.list.borrow();
        let at = self.live.rows.on.get().and_then(|on| list.iter().position(|at| *at == on)).unwrap_or(0);
        let none = list.is_empty();
        drop(list);
        (self.zone, self.row, self.col) = if none { (3, 0, 0) } else { (self.channel_zone(), at, 0) };
        self.live_moved();
    }

    /// Works out the groups anew, and stays in the one that is open.
    fn group_again(&mut self) {
        let data = &self.store.data;
        let channels = self.live.rows.channels.borrow().clone();
        self.live.groups = groups(&channels, &data.favourite_channels, &data.recent_channels);
        self.live.rows.favourites.borrow_mut().clone_from(&data.favourite_channels);
        let wanted = if self.live.group_name.is_empty() { "Favourites" } else { &self.live.group_name };
        self.live.group = self.live.groups.iter().position(|group| group.name == wanted).unwrap_or(0);
        self.show_group();
        self.wall_changed();
    }

    fn show_group(&mut self) {
        let words: Vec<String> = self.live.filter.to_lowercase().split_whitespace().map(str::to_owned).collect();
        let channels = self.live.rows.channels.borrow().clone();
        let list = if words.is_empty() {
            self.live.groups.get(self.live.group).map(|group| group.members.clone()).unwrap_or_default()
        } else {
            matching(&channels, &words)
        };
        *self.live.rows.list.borrow_mut() = list;
        self.live.scroll = 0;
        self.live.view.made = None;
        self.live.rows.notify.reset();
        let rows = self.live.groups.iter().enumerate().map(|(at, group)| TrackRow {
            title: group.name.as_str().into(),
            value: count(group.members.len()).into(),
            selected: at == self.live.group && words.is_empty(),
        });
        let rows = model(rows.collect());
        let (group, scroll) = (self.live.group as i32, self.live.group_scroll as i32);
        self.ui(|ui| {
            ui.set_groups(rows);
            ui.set_group_now(group);
            ui.set_group_scroll(scroll);
            ui.set_channel_scroll(0);
        });
        if self.screen == Screen::Live {
            if matches!(self.zone, 1 | 3 | 6) {
                let rows = self.live.rows.row_count();
                self.zone = if rows == 0 { 3 } else { self.channel_zone() };
                self.row = self.row.min(rows.saturating_sub(1));
            }
            self.live_moved();
            self.show_live_note();
            self.show_focus();
        }
    }

    fn show_live_note(&mut self) {
        let note = if !self.has_playlists() {
            "Bring your own channels. NUVIO MAX comes without any. Add an M3U link from your provider or a free list, and its channels and guide show here."
        } else if self.live.rows.channels.borrow().is_empty() {
            match &self.live.failed {
                Some(failed) if self.live.waiting == 0 => failed.as_str(),
                _ => "Loading your channels…",
            }
        } else if self.live.rows.row_count() == 0 {
            "No channel has that name"
        } else {
            ""
        };
        let (headline, note) = note.split_once(". ").unwrap_or((note, ""));
        let (headline, note): (SharedString, SharedString) = (headline.into(), note.into());
        let guide = self.has_guide() && headline.is_empty();
        let button = !self.has_playlists() || (!headline.is_empty() && self.live.failed.is_some());
        self.ui(|ui| {
            ui.set_guide_can(guide);
            ui.set_live_headline(headline);
            ui.set_live_note(note);
            ui.set_live_button(button);
        });
    }

    /// The channel the panel on the right tells about.
    fn channel_now(&self) -> Option<usize> {
        let list = self.live.rows.list.borrow();
        self.live.over.or_else(|| list.get(if self.zone == 0 { 0 } else { self.live_row() }).copied())
    }

    /// The channel with the focus, also while the focus is on its buttons.
    fn live_row(&self) -> usize {
        if matches!(self.zone, 2 | 5) { self.live.focus } else { self.row }
    }

    fn show_channel(&mut self) {
        let at = self.channel_now();
        let rows = self.live.rows.clone();
        let row = at.and_then(|at| rows.row(at)).unwrap_or_default();
        let (channels, guide) = (rows.channels.borrow().clone(), rows.guide.borrow().clone());
        let time = rows.now.get();
        let programmes: &[Programme] = at.and_then(|at| channels.get(at)).map_or(&[], |channel| guide.of(channel));
        let on = programmes.iter().find(|programme| programme.start <= time && time < programme.end);
        let span = on.map(|on| {
            let left = (on.end - time + 59) / 60;
            format!("{} to {}, {left} min left", clock::at(on.start), clock::at(on.end))
        });
        let about = on.map(|on| on.about.clone()).unwrap_or_default();
        let later = programmes.iter().filter(|programme| programme.start > time).take(6);
        let later = later.map(|programme| ProgrammeRow {
            time: clock::at(programme.start).into(),
            title: programme.title.as_str().into(),
        });
        let later = model(later.collect());
        let known = on.is_some();
        self.ui(|ui| {
            ui.set_channel(row);
            ui.set_channel_known(known);
            ui.set_channel_time(span.unwrap_or_default().into());
            ui.set_channel_about(about.into());
            ui.set_programmes(later);
        });
        if let Some(at) = at {
            self.logo(at);
        }
    }

    fn logo(&mut self, at: usize) {
        if self.live.rows.logos.borrow().contains_key(&at) {
            return;
        }
        let logo = self.live.rows.channels.borrow().get(at).and_then(|channel| channel.logo.clone());
        if let Some(logo) = logo {
            self.picture((logo, Shape::Mark), Place::Channel(at), true);
        }
    }

    /// A row came into view.
    pub fn channel_seen(&mut self, row: usize) {
        let at = self.live.rows.list.borrow().get(row).copied();
        if let Some(at) = at {
            self.logo(at);
        }
    }

    pub fn logo_arrived(&mut self, at: usize, logo: Option<Image>) {
        match logo {
            Some(logo) => self.live.rows.logos.borrow_mut().insert(at, logo),
            None => self.live.rows.logos.borrow_mut().remove(&at),
        };
        let row = self.live.rows.list.borrow().iter().position(|known| *known == at);
        if let Some(row) = row {
            self.live.rows.notify.row_changed(row);
        }
        if self.screen == Screen::Live && self.channel_now() == Some(at) {
            let row = self.live.rows.row(at).unwrap_or_default();
            self.ui(|ui| ui.set_channel(row));
        }
    }

    /// The mouse is over a channel.
    pub fn over_channel(&mut self, row: usize) {
        let at = self.live.rows.list.borrow().get(row).copied();
        if self.live.over != at {
            self.live.over = at;
            self.show_channel();
        }
    }

    pub fn live_moved(&mut self) {
        let theme = self.theme().heading();
        if self.zone == 0 {
            let shown = ((self.height() - theme - 100.0) / 54.0) as usize;
            self.live.group_scroll = follow(self.live.group_scroll, self.row, shown.max(1));
        } else if self.zone == 1 {
            self.live.over = None;
            self.live.focus = self.row;
            let shown = ((self.height() - theme - 104.0) / 76.0) as usize;
            self.live.scroll = follow(self.live.scroll, self.row, shown.max(1));
        } else if self.zone == 6 {
            self.live.over = None;
            self.live.focus = self.row;
            self.follow_guide();
        }
        let (group, scroll) = (self.live.group_scroll as i32, self.live.scroll as i32);
        let focus = self.live.focus as i32;
        self.ui(|ui| {
            ui.set_channel_focus(focus);
            ui.set_group_scroll(group);
            ui.set_channel_scroll(scroll);
        });
        self.show_channel();
        self.show_guide();
    }

    /// Whether there is something to choose at the top.
    fn has_head(&self) -> bool {
        self.has_guide() || self.has_wall()
    }

    fn has_guide(&self) -> bool {
        !self.live.rows.guide.borrow().is_empty()
    }

    pub fn live_press(&mut self, press: Press) {
        let (groups, channels) = (self.live.groups.len(), self.live.rows.row_count());
        match (self.zone, press) {
            (6, _) => return self.guide_press(press),
            // The switch between the list and the guide.
            (5, Press::Left) if self.col > 0 && self.has_guide() => self.col -= 1,
            (5, Press::Right) => self.col = (self.col + 1).min(if self.has_wall() { 2 } else { 1 }),
            (5, Press::Down) if channels > 0 => {
                (self.zone, self.row, self.col) = (self.channel_zone(), self.live.focus, 0)
            }
            (5, Press::Ok) if self.col == 2 => return self.open_wall(),
            (5, Press::Ok) => return self.open_guide(self.col == 1),
            (5, _) => return self.press_from_dock(press),
            (0 | 1, Press::Up) if self.row == 0 && self.has_head() => {
                (self.zone, self.row, self.col) = (5, 0, if self.has_guide() { 0 } else { 2 });
            }
            (0, Press::Up | Press::Down) => {
                let next = if press == Press::Down { self.row + 1 } else { self.row.wrapping_sub(1) };
                if next >= groups {
                    return self.press_from_dock(press);
                }
                self.row = next;
                self.pick_group(next);
                (self.zone, self.row) = (0, next);
                return self.live_moved();
            }
            (0, Press::Left) => return self.press_from_dock(press),
            (0, Press::Right | Press::Ok) if channels > 0 => (self.zone, self.row, self.col) = (1, 0, 0),
            (1, Press::Up) if self.row == 0 => return self.press_from_dock(press),
            (1, Press::Up) => self.row -= 1,
            (1, Press::Down) => self.row = (self.row + 1).min(channels.saturating_sub(1)),
            (1, Press::Left) if groups > 1 => (self.zone, self.row) = (0, self.live.group),
            (1, Press::Left) => return self.press_from_dock(press),
            (1, Press::Right) => (self.zone, self.row, self.col) = (2, 0, 0),
            (2, Press::Left) if self.col == 0 => (self.zone, self.row) = (1, self.live.focus),
            (2, Press::Left) => self.col -= 1,
            (2, Press::Right) => self.col = (self.col + 1).min(2),
            (1 | 2, Press::Ok) => {
                let Some(at) = self.channel_now() else { return };
                if self.zone == 1 || self.col == 0 {
                    return self.watch(at);
                }
                if self.col == 2 {
                    self.toggle_wall(at);
                    return self.live_moved();
                }
                return self.toggle_favourite(at);
            }
            (3, Press::Ok) if self.ui(|ui| ui.get_live_button()).unwrap_or(false) => {
                self.leave_a_step();
                self.open(Screen::Addons);
                (self.zone, self.row, self.col) = (1, 0, 0);
            }
            (3, Press::Left | Press::Up) => return self.press_from_dock(press),
            _ => {}
        }
        self.live_moved();
    }

    /// From the channels to their groups. False when there is only one.
    pub fn back_to_groups(&mut self) -> bool {
        let several = self.live.groups.len() > 1;
        if several {
            (self.zone, self.row, self.col) = (0, self.live.group, 0);
            self.live_moved();
        }
        several
    }

    pub fn pick_group(&mut self, at: usize) {
        let Some(group) = self.live.groups.get(at) else { return };
        self.live.group_name = group.name.clone();
        self.live.group = at;
        self.live.filter.clear();
        self.live.over = None;
        self.live.focus = 0;
        if !self.tv && !self.query.is_empty() {
            self.query.clear();
            self.ui(|ui| ui.set_query("".into()));
        }
        self.show_group();
    }

    /// Shows the channels with these words in their names.
    pub fn filter_live(&mut self, text: String) {
        self.live.filter.clone_from(&text);
        self.live.over = None;
        self.live.focus = 0;
        self.query = text;
        (self.zone, self.row, self.col) = (self.channel_zone(), 0, 0);
        self.show_group();
    }

    /// Channels for Search, with what is on now.
    pub fn found_channels(&self, query: &str, most: usize) -> Vec<Title> {
        let words: Vec<String> = query.to_lowercase().split_whitespace().map(str::to_owned).collect();
        let channels = self.live.rows.channels.borrow();
        let guide = self.live.rows.guide.borrow();
        matching(&channels, &words)
            .into_iter()
            .take(most)
            .map(|at| {
                let on = guide.now(&channels[at], now() as i64).0;
                let year = on.map_or_else(|| "Live TV".to_owned(), |on| on.title.clone());
                Title {
                    id: channels[at].id.clone(),
                    kind: KIND.into(),
                    name: channels[at].name.clone(),
                    year,
                    ..Title::default()
                }
            })
            .collect()
    }

    pub fn toggle_favourite(&mut self, at: usize) {
        let Some(id) = self.live.rows.channels.borrow().get(at).map(|channel| channel.id.clone()) else { return };
        let favourites = &mut self.store.data.favourite_channels;
        let added = !favourites.contains(&id);
        if added {
            favourites.push(id);
        } else {
            favourites.retain(|known| *known != id);
        }
        self.store.save();
        self.toast(if added { "Added to your favourite channels" } else { "Removed from your favourite channels" });
        let place = (self.zone, self.row, self.col, self.live.scroll, self.live.focus);
        self.group_again();
        let rows = self.live.rows.row_count();
        if rows > 0 {
            (self.zone, self.row, self.col, self.live.scroll, self.live.focus) = place;
            self.live.focus = self.live.focus.min(rows - 1);
            if matches!(self.zone, 1 | 6) {
                self.row = self.row.min(rows - 1);
            }
        }
        self.live_moved();
        self.show_focus();
    }

    /// The channel of a row, and whether it is a favourite, for its menu.
    pub fn channel_at(&self, row: usize) -> Option<(usize, bool)> {
        let at = self.live.rows.list.borrow().get(row).copied()?;
        let id = self.live.rows.channels.borrow().get(at)?.id.clone();
        Some((at, self.store.data.favourite_channels.contains(&id)))
    }

    // Playing

    pub fn watch_id(&mut self, id: &str) {
        let at = self.live.rows.channels.borrow().iter().position(|channel| channel.id == id);
        if let Some(at) = at {
            // Up and down go on from here through all channels.
            if !self.live.rows.list.borrow().contains(&at) {
                *self.live.rows.list.borrow_mut() = (0..self.live.rows.channels.borrow().len()).collect();
            }
            self.watch(at);
        }
    }

    pub fn watch(&mut self, at: usize) {
        self.live.tries = 0;
        let Some(channel) = self.live.rows.channels.borrow().get(at).cloned() else { return };
        let recent = &mut self.store.data.recent_channels;
        if !self.store.data.settings.private {
            recent.retain(|id| *id != channel.id);
            recent.insert(0, channel.id.clone());
            recent.truncate(RECENT);
            self.store.save();
        }
        self.live.rows.on.set(Some(at));
        self.tune_in(channel);
    }

    /// Starts a channel. Some providers give its address only when it is asked for.
    fn tune_in(&mut self, channel: Channel) {
        if !crate::portal::asks_first(&channel.url) {
            return self.tune_in_to(channel);
        }
        self.live.turn += 1;
        let (client, turn) = (self.client.clone(), self.live.turn);
        self.spawn(async move {
            let url = crate::portal::playable(&client, &channel.url).await;
            post(move |app| {
                if app.live.turn != turn {
                    return;
                }
                match url {
                    Ok(url) => app.tune_in_to(Channel { url, ..channel }),
                    Err(error) => app.toast(&error.to_string()),
                }
            });
        });
    }

    fn tune_in_to(&mut self, channel: Channel) {
        self.live.turn += 1;
        self.live.started = Some(Instant::now());
        self.title = Title { kind: KIND.into(), name: channel.name, ..Title::default() };
        self.details = None;
        self.sheet = None;
        let request = channel.headers.into_iter().map(|(name, value)| Header { name, value }).collect();
        let mut stream = Stream { url: Some(channel.url), ..Stream::default() };
        stream.behavior_hints.proxy_headers = Some(ProxyHeaders { request: Some(request), response: None });
        self.start(stream);
    }

    /// What is on the playing channel, and when it began and ends.
    pub fn on_now(&self) -> Option<Programme> {
        let channels = self.live.rows.channels.borrow();
        self.live.rows.guide.borrow().now(channels.get(self.live.rows.on.get()?)?, now() as i64).0.cloned()
    }

    /// The next channel of the list, or the one before.
    pub fn zap(&mut self, by: isize) {
        let next = {
            let list = self.live.rows.list.borrow();
            let here = self.live.rows.on.get().and_then(|on| list.iter().position(|at| *at == on));
            let count = list.len() as isize;
            if count < 2 {
                return;
            }
            here.map_or(list[0], |here| list[(here as isize + by).rem_euclid(count) as usize])
        };
        self.watch(next);
    }

    /// The channels around the playing one, for the player's list.
    pub fn channels_in_player(&self) -> Vec<usize> {
        let list = self.live.rows.list.borrow();
        let here = self.live.rows.on.get().and_then(|on| list.iter().position(|at| *at == on)).unwrap_or(0);
        let first = here.saturating_sub(IN_PLAYER / 2).min(list.len().saturating_sub(IN_PLAYER));
        list.iter().skip(first).take(IN_PLAYER).copied().collect()
    }

    pub fn channel_rows(&self) -> Vec<TrackRow> {
        let channels = self.channels_in_player();
        let rows = channels.into_iter().filter_map(|at| self.live.rows.row(at));
        rows.map(|row| {
            let mut on: String = row.now.chars().take(26).collect();
            if on.len() < row.now.len() {
                on.push('…');
            }
            TrackRow { title: row.name, value: on.into(), selected: row.playing }
        })
        .collect()
    }

    /// Starts a channel that broke off again. False when that didn't help before.
    pub fn tune_in_again(&mut self) -> bool {
        if self.live.started.is_some_and(|since| since.elapsed() > Duration::from_secs(60)) {
            self.live.tries = 0;
        }
        self.live.tries += 1;
        let channel = self.live.rows.on.get().and_then(|at| self.live.rows.channels.borrow().get(at).cloned());
        match channel {
            Some(channel) if self.live.tries <= TRIES => {
                self.tune_in(channel);
                true
            }
            _ => false,
        }
    }
}

fn matching(channels: &[Channel], words: &[String]) -> Vec<usize> {
    let has = |channel: &Channel| {
        let name = channel.name.to_lowercase();
        words.iter().all(|word| name.contains(word.as_str()))
    };
    (0..channels.len()).filter(|at| has(&channels[*at])).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn channel(id: &str, group: &str) -> Channel {
        Channel { id: id.into(), name: format!("Channel {id}"), group: group.into(), ..Channel::default() }
    }

    #[test]
    fn groups_keep_the_order_of_the_playlist() {
        let channels = [channel("1", "News"), channel("2", ""), channel("3", "News"), channel("4", "Sport")];
        let own = ["4".to_owned(), "gone".to_owned()];
        let groups = groups(&channels, &own, &[]);
        let found: Vec<_> = groups.iter().map(|group| (group.name.as_str(), group.members.as_slice())).collect();
        assert_eq!(
            found,
            [
                ("All channels", &[0, 1, 2, 3][..]),
                ("Favourites", &[3]),
                ("News", &[0, 2]),
                ("Other", &[1]),
                ("Sport", &[3])
            ]
        );
    }

    #[test]
    fn a_single_group_is_not_listed_twice() {
        assert_eq!(groups(&[channel("1", ""), channel("2", "")], &[], &[]).len(), 1);
    }

    #[test]
    fn numbers_are_easy_to_read() {
        assert_eq!((count(7).as_str(), count(1234).as_str(), count(50000).as_str()), ("7", "1,234", "50,000"));
    }
}
