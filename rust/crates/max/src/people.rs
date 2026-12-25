//! The page with friends: a list on the left, and beside it the posters of what they watch, or a code to type.

use std::collections::HashSet;
use std::rc::Rc;
use std::time::{Duration, Instant};

use serde_json::{Value, json};
use slint::{Color, Model, Timer, TimerMode, VecModel};

use crate::app::{App, Place, post, qr, texts};
use crate::art::Shape;
use crate::friends::{self, Face, Invite, Keys, Person, Problem, Report, Service, Snapshot, Watched};
use crate::home::Item;
use crate::input::{Press, follow, step};
use crate::nuvio::SERVER;
use crate::party;
use crate::titles::Title;
use crate::{PersonRow, Screen};

pub const KEY_KEYS: &[&str] =
    &["0", "1", "2", "3", "4", "5", "6", "7", "8", "9", "a", "b", "c", "d", "e", "f", "Del", "Clear"];
const COLUMNS: usize = 9;
/// The height of a line, and what the page has above and below the list, in design units.
const LINE: f32 = 66.0;
const AROUND: f32 = 212.0;
const LOOK: Duration = Duration::from_secs(5);
const OPEN: Duration = Duration::from_secs(20);
const CLOSED: Duration = Duration::from_secs(60);

#[derive(Debug, Clone, Default, PartialEq)]
enum View {
    #[default]
    Main,
    Friend(String),
    Request(String),
    Invited(String),
    Adding,
    /// Typing the key from another device.
    Moving,
    /// The key of this profile, for another device.
    Key,
    /// What friends see of this profile.
    Shared,
    /// Friends to ask to the party.
    Guests,
}

#[derive(Debug, Clone, PartialEq)]
enum Act {
    Nothing,
    SignIn,
    Join,
    /// Chosen before the profile is made.
    WillShare,
    Share,
    See(View),
    Send,
    CopyInvite,
    CopyKey,
    NewCode,
    UseKey,
    Answer(String, bool),
    AnswerInvite(String, bool),
    Remove(String),
    Block(String, bool),
    Unshare(usize),
    Leave,
    Ask(String),
}

#[derive(Debug, Clone, Default)]
struct Line {
    row: PersonRow,
    act: Option<Act>,
    picture: Option<String>,
}

pub struct People {
    keys: Keys,
    /// The profile whose friends are known.
    profile: i64,
    view: View,
    lines: Vec<Line>,
    pub rows: Rc<VecModel<PersonRow>>,
    scroll: usize,
    will_share: bool,
    busy: bool,
    asking: bool,
    asked: Option<Instant>,
    problem: Option<Problem>,
    shared: Option<Vec<Watched>>,
    /// Invites that were already told about.
    told: HashSet<String>,
    /// What plays here: its key, and when friends hear of it.
    report: (String, Report),
    ticked: Option<Instant>,
    beat: Timer,
}

impl People {
    pub fn open(folder: &std::path::Path) -> Self {
        Self {
            keys: Keys::open(folder),
            profile: 0,
            view: View::Main,
            lines: Vec::new(),
            rows: Rc::default(),
            scroll: 0,
            will_share: false,
            busy: false,
            asking: false,
            asked: None,
            problem: None,
            shared: None,
            told: HashSet::new(),
            report: Default::default(),
            ticked: None,
            beat: Timer::default(),
        }
    }
}

fn heading(title: &str) -> Line {
    Line { row: PersonRow { heading: true, title: title.into(), ..PersonRow::default() }, act: None, picture: None }
}

fn note(text: &str) -> Line {
    Line { row: PersonRow { detail: text.into(), ..PersonRow::default() }, act: None, picture: None }
}

fn action(title: &str, detail: &str, value: &str, act: Act) -> Line {
    let row = PersonRow { title: title.into(), detail: detail.into(), value: value.into(), ..PersonRow::default() };
    Line { row, act: Some(act), picture: None }
}

fn toggle(title: &str, detail: &str, on: bool, act: Act) -> Line {
    let mut line = action(title, detail, "", act);
    (line.row.toggle, line.row.on) = (true, on);
    line
}

fn face(person: &Person, detail: &str, value: &str, act: Act) -> Line {
    let mut line = action(&person.name, detail, value, act);
    line.row.person = true;
    line.row.letter =
        person.name.chars().next().map(|letter| letter.to_uppercase().to_string()).unwrap_or_default().into();
    let colour = person.avatar_color.as_deref().and_then(|text| u32::from_str_radix(text.strip_prefix('#')?, 16).ok());
    line.row.tint = Color::from_argb_encoded(0xff00_0000 | colour.unwrap_or(0x5b_5f_7a));
    line.row.online = person.online();
    line.row.lively = person.latest().is_some_and(Watched::playing);
    // Only from Nuvio itself. Any other address would tell its owner who looks at it.
    let store = format!("{SERVER}/storage/v1/object/");
    line.picture = person.avatar_url.clone().filter(|url| url.starts_with(&store));
    line
}

fn title_of(watched: &Watched) -> Title {
    Title {
        id: watched.id.clone(),
        kind: watched.kind.clone(),
        name: watched.title.clone(),
        poster: watched.picture(),
        ..Title::default()
    }
}

const SHARES: &str = "Films and series you play, and when you're online";

impl App {
    /// Follows the friends of whoever uses the app.
    pub fn watch_friends(&mut self) {
        let rows = self.people.rows.clone();
        self.ui(|ui| ui.set_people(rows.into()));
        self.people.beat.start(TimerMode::Repeated, LOOK, || crate::app::with(App::friends_beat));
    }

    fn friends_key(&self) -> Option<String> {
        if self.account.number() == 0 {
            return None;
        }
        self.people.keys.of(self.account.number())
    }

    fn service(&self) -> Option<Service> {
        Some(Service { client: self.client.clone(), key: self.friends_key()? })
    }

    fn my_face(&self) -> Face {
        let profile = self.account.profile();
        Face::new(
            &self.profile_name(),
            profile.and_then(|profile| profile.avatar_url.as_deref()),
            profile.and_then(|profile| profile.avatar_color_hex.as_deref()),
        )
    }

    /// Forgets every friends key on this device, when its owner signs out.
    pub fn forget_friends(&mut self) {
        self.people.keys.clear();
        self.friends_of_another();
    }

    fn friends_of_another(&mut self) {
        friends::learn(None);
        self.people.told.clear();
        (self.people.view, self.people.shared) = (View::Main, None);
        (self.people.asked, self.people.problem) = (None, None);
    }

    fn friends_beat(&mut self) {
        let profile = self.account.number();
        if self.people.profile != profile {
            self.people.profile = profile;
            self.friends_of_another();
        }
        let every = if self.screen == Screen::Friends { OPEN } else { CLOSED };
        if self.people.asked.is_none_or(|asked| asked.elapsed() > every) {
            self.refresh_friends();
        }
    }

    fn refresh_friends(&mut self) {
        let Some(service) = self.service() else { return };
        if self.people.asking || self.people.busy {
            return;
        }
        (self.people.asking, self.people.asked) = (true, Some(Instant::now()));
        let (face, known) = (self.my_face(), friends::snapshot());
        let profile = self.people.profile;
        self.spawn(async move {
            let answer = service.sync(&face, known.as_ref().map(|known| &known.me)).await;
            post(move |app| {
                app.people.asking = false;
                // An answer to something the viewer did meanwhile is newer.
                if app.people.profile == profile && !app.people.busy {
                    app.friends_answered(answer, None);
                }
            });
        });
    }

    /// Takes in what the service said. `new_key` is the one this profile has from now on.
    fn friends_answered(&mut self, answer: Result<Snapshot, Problem>, new_key: Option<String>) -> bool {
        let profile = self.people.profile;
        let fine = match answer {
            Ok(snapshot) => {
                if let Some(key) = new_key {
                    self.people.keys.set(profile, Some(key));
                }
                self.people.problem = None;
                self.people.asked = Some(Instant::now());
                self.tell_invites(&snapshot.invites);
                friends::learn(Some(snapshot));
                true
            }
            Err(problem) => {
                if problem == Problem::Gone && new_key.is_none() {
                    // It was deleted on another device.
                    self.people.keys.set(profile, None);
                    self.friends_of_another();
                }
                self.people.problem = Some(problem);
                false
            }
        };
        self.fill_friends();
        fine
    }

    fn tell_invites(&mut self, invites: &[Invite]) {
        for invite in invites {
            if self.people.told.insert(invite.id.clone()) {
                let what = friends::named(&invite.title, invite.season, invite.episode);
                let hint = if self.screen == Screen::Friends { "" } else { ". Join it under Friends" };
                party::note(format!("{} invites you to watch {what}{hint}", invite.from.name));
                self.party_changed();
            }
        }
    }

    // The page

    pub fn open_friends(&mut self) {
        self.see_friends(View::Main);
    }

    /// Friends to ask to the party.
    pub fn open_guests(&mut self) {
        self.see_friends(View::Guests);
    }

    fn see_friends(&mut self, view: View) {
        self.leave_a_step();
        self.people.view = view;
        self.open(Screen::Friends);
    }

    pub fn friends_summary(&self) -> String {
        let Some(known) = friends::snapshot() else { return "Open".into() };
        match (known.invites.len(), known.received.len(), known.friends.iter().filter(|friend| friend.online()).count())
        {
            (1.., ..) => "An invite".into(),
            (_, 1.., _) => "A request".into(),
            (.., online @ 1..) => format!("{online} online"),
            _ => "Open".into(),
        }
    }

    pub fn show_friends(&mut self) {
        self.leave_hero();
        self.scene_of(None, false);
        self.friends_beat();
        self.fill_friends();
        self.first_friend();
        self.refresh_friends();
    }

    /// Puts the focus where the view starts.
    fn first_friend(&mut self) {
        (self.zone, self.col) = (0, 0);
        // An answer is what such a page is for, so its first button has the focus, not the person.
        let answer = matches!(self.people.view, View::Request(_) | View::Invited(_));
        let does = |line: &Line| line.act.as_ref().is_some_and(|act| !answer || *act != Act::Nothing);
        self.row = self.people.lines.iter().position(does).unwrap_or(0);
        if matches!(self.people.view, View::Adding | View::Moving) {
            (self.zone, self.row) = (2, 0);
        }
        self.people.scroll = 0;
        self.friend_moved();
    }

    fn turn_to(&mut self, view: View) {
        self.people.view = view;
        self.confirm = false;
        self.ui(|ui| ui.set_field_text("".into()));
        self.fill_friends();
        self.first_friend();
        self.show_focus();
    }

    fn main_lines(&self, known: &Snapshot) -> Vec<Line> {
        let mut lines = Vec::new();
        if !known.invites.is_empty() {
            lines.push(heading("Invites to watch together"));
            lines.extend(known.invites.iter().map(|invite| {
                let what = friends::named(&invite.title, invite.season, invite.episode);
                let act = Act::See(View::Invited(invite.id.clone()));
                face(&invite.from, &format!("Invites you to watch {what}"), "Answer", act)
            }));
        }
        if !known.received.is_empty() || !known.sent.is_empty() {
            lines.push(heading("Friend requests"));
            lines.extend(known.received.iter().map(|person| {
                face(person, "Wants to be friends", "Answer", Act::See(View::Request(person.id.clone())))
            }));
            lines.extend(
                known.sent.iter().map(|person| face(person, "Request sent", "Cancel", Act::Remove(person.id.clone()))),
            );
        }
        lines.push(heading("Friends"));
        if known.friends.is_empty() {
            lines.push(note("No friends yet. Send someone your code to get started."));
        }
        // Whoever watches now stands first, then whoever watched last.
        let mut friends: Vec<_> = known.friends.iter().collect();
        friends.sort_by_key(|friend| (friend.latest().map_or(i64::MAX, |latest| latest.ago), friend.name.clone()));
        lines.extend(
            friends.iter().map(|friend| face(friend, &friend.line(), "", Act::See(View::Friend(friend.id.clone())))),
        );
        lines.push(action("Add a friend", "With their code, or by showing them yours", "Add", Act::See(View::Adding)));
        lines.push(heading("Sharing and privacy"));
        lines.push(toggle("Share what I watch", SHARES, known.me.sharing, Act::Share));
        if known.me.sharing {
            lines.push(action("What friends see", "Take away what they shouldn't", "", Act::See(View::Shared)));
        }
        let key = "Keeps the same friends on another device";
        lines.push(action("Friends key", key, "Show", Act::See(View::Key)));
        lines.push(action(
            "Delete friends profile",
            "Removes you and everything you shared",
            if self.confirm_on(&Act::Leave) { "Press again" } else { "Delete" },
            Act::Leave,
        ));
        if !known.blocked.is_empty() {
            lines.push(heading("Blocked"));
            lines.extend(
                known.blocked.iter().map(|person| face(person, "", "Unblock", Act::Block(person.id.clone(), false))),
            );
        }
        lines
    }

    /// Whether this was pressed once, and has to be pressed again.
    fn confirm_on(&self, act: &Act) -> bool {
        self.confirm && self.people.lines.get(self.row).and_then(|line| line.act.as_ref()) == Some(act)
    }

    /// The lines for what is open, or none when it isn't there any more.
    fn friend_lines(&self) -> Option<Vec<Line>> {
        if self.account_email().is_none() {
            return Some(vec![action("Sign in", "Friends need a Nuvio account", "Sign in", Act::SignIn)]);
        }
        if self.friends_key().is_none() {
            if self.people.view == View::Moving {
                return Some(vec![action("Use this key", "Brings your friends to this device", "Start", Act::UseKey)]);
            }
            let there = "If you have friends in the phone app already";
            return Some(vec![
                toggle("Share what I watch", SHARES, self.people.will_share, Act::WillShare),
                action("Get started", "Friends see your profile's name and picture", "Start", Act::Join),
                action("I have a friends key", there, "Type it", Act::See(View::Moving)),
            ]);
        }
        let Some(known) = friends::snapshot() else {
            let problem = self.people.problem.map(|problem| problem.to_string());
            return Some(vec![note(problem.as_deref().unwrap_or("Loading your friends…"))]);
        };
        let find = |list: &[Person], id: &str| list.iter().find(|person| person.id == id).cloned();
        let sure = |act: Act, name: &str| {
            let value = if self.confirm_on(&act) { "Press again" } else { name };
            (value.to_owned(), act)
        };
        Some(match &self.people.view {
            View::Main => self.main_lines(&known),
            View::Friend(id) => {
                let friend = find(&known.friends, id)?;
                let (remove, act_remove) = sure(Act::Remove(id.clone()), "Remove");
                let (block, act_block) = sure(Act::Block(id.clone(), true), "Block");
                let about = "They can't see you, add you or invite you, and aren't told";
                vec![
                    face(&friend, &friend.line(), "", Act::Nothing),
                    action("Remove friend", "You no longer see what the other watches", &remove, act_remove),
                    action("Block", about, &block, act_block),
                ]
            }
            View::Request(id) => {
                let person = find(&known.received, id)?;
                vec![
                    face(&person, "Wants to be friends", "", Act::Nothing),
                    action("Accept", "", "", Act::Answer(id.clone(), true)),
                    action("Decline", "They aren't told", "", Act::Answer(id.clone(), false)),
                ]
            }
            View::Invited(id) => {
                let invite = known.invites.iter().find(|invite| invite.id == *id)?;
                let what = friends::named(&invite.title, invite.season, invite.episode);
                vec![
                    face(&invite.from, &format!("Invites you to watch {what}"), "", Act::Nothing),
                    action(
                        "Join",
                        "Watch it at the same time, each on their own device",
                        "",
                        Act::AnswerInvite(id.clone(), true),
                    ),
                    action("Not now", "", "", Act::AnswerInvite(id.clone(), false)),
                ]
            }
            View::Adding => {
                let mut lines = vec![action("Send a request", "You're friends once they accept", "Send", Act::Send)];
                if !self.tv {
                    lines.push(action(
                        "Copy my invite",
                        "A message with your code, to send to someone",
                        "Copy",
                        Act::CopyInvite,
                    ));
                }
                let (new, act) = sure(Act::NewCode, "Change");
                lines.push(action("Get a new code", "Your old code and its links stop working", &new, act));
                lines
            }
            View::Key => {
                let warning = "Whoever has it can use your friends profile. Use it only on your own devices.";
                let mut lines = vec![note(warning)];
                if !self.tv {
                    lines.push(action("Copy friends key", "", "Copy", Act::CopyKey));
                }
                lines.push(action("Done", "", "Back", Act::See(View::Main)));
                lines
            }
            View::Shared => {
                let mut lines = vec![heading("What friends see")];
                match &self.people.shared {
                    None => lines.push(note(
                        self.people.problem.map(|problem| problem.to_string()).as_deref().unwrap_or("Loading…"),
                    )),
                    Some(shared) if shared.is_empty() => {
                        lines.push(note("Nothing yet. A title appears here after you play it for two minutes."));
                    }
                    Some(shared) => lines.extend(
                        shared
                            .iter()
                            .enumerate()
                            .map(|(at, watched)| action(&watched.name(), &watched.when(), "Remove", Act::Unshare(at))),
                    ),
                }
                lines.push(action("Done", "", "Back", Act::See(View::Main)));
                lines
            }
            View::Guests => {
                let guests = friends::guests();
                let mut lines = vec![heading("Invite to the party")];
                if guests.is_empty() {
                    lines.push(note("None of your friends can be invited to this one."));
                }
                lines.extend(guests.iter().map(|guest| {
                    let (value, act) = match guest.invited {
                        true => ("Invited", Act::Nothing),
                        false => ("Invite", Act::Ask(guest.person.id.clone())),
                    };
                    face(&guest.person, guest.why, value, act)
                }));
                lines
            }
            View::Moving => return None,
        })
    }

    /// Titles beside the list, each with a line under it.
    fn friend_titles(&self, known: Option<&Snapshot>) -> (String, String, Vec<(Watched, String)>) {
        let Some(known) = known else {
            let text = if self.friends_key().is_some() {
                ""
            } else {
                "See what your friends are watching, get ideas from it, and invite them to watch together. They can use the phone app, a TV or a computer.\n\nLive TV, files and home servers are never shared."
            };
            return ("Watch with friends".into(), text.into(), Vec::new());
        };
        if let View::Friend(id) = &self.people.view {
            let Some(friend) = known.friends.iter().find(|friend| friend.id == *id) else { return Default::default() };
            let titles: Vec<_> =
                friend.activity.iter().map(|watched| (watched.clone(), watched_line(watched))).collect();
            let text =
                if titles.is_empty() { format!("{} doesn't share anything yet.", friend.name) } else { String::new() };
            return (format!("What {} watches", friend.name), text, titles);
        }
        let data = &self.store.data;
        let seen: HashSet<String> = data.progress.iter().map(|progress| progress.title.id.clone()).collect();
        let titles: Vec<_> = friends::picks(&known.friends, &seen)
            .into_iter()
            .map(|(watched, names)| (watched, friends::who(&names)))
            .collect();
        let text = if titles.is_empty() { "Ideas appear here when friends share what they watch." } else { "" };
        ("Because friends watch".into(), text.into(), titles)
    }

    pub fn fill_friends(&mut self) {
        if self.screen != Screen::Friends {
            return;
        }
        let Some(lines) = self.friend_lines() else {
            // Whoever this was about is gone, or answered elsewhere.
            return self.turn_to(View::Main);
        };
        let before = self.people.lines.get(self.row).and_then(|line| line.act.clone());
        self.people.lines = lines;
        if self.zone == 0 {
            // The focus stays on what it was on, even if something came in above it.
            let acts = |act: &Option<Act>| act.is_some();
            let same = self.people.lines.iter().position(|line| acts(&line.act) && line.act == before);
            let near = || (0..=self.row.min(self.people.lines.len().saturating_sub(1))).rev();
            let known = same
                .or_else(|| near().find(|at| self.people.lines[*at].act.is_some()))
                .or_else(|| self.people.lines.iter().position(|line| line.act.is_some()));
            self.row = known.unwrap_or(0);
        }
        self.show_people();

        let known = friends::snapshot().filter(|_| self.friends_key().is_some());
        let typing = matches!(self.people.view, View::Adding | View::Moving);
        let side = if typing { 1 } else { i32::from(self.people.view == View::Key) * 2 };
        let (title, text, titles) = if side == 0 { self.friend_titles(known.as_ref()) } else { Default::default() };
        let key = self.friends_key().unwrap_or_default();
        let (title, code, picture) = match self.people.view {
            View::Adding => {
                let code = known.as_ref().map(|known| known.me.code.clone()).unwrap_or_default();
                ("Their code".to_owned(), friends::spaced(&code), qr(&friends::link(&code)))
            }
            View::Moving => ("Your friends key".to_owned(), String::new(), slint::Image::default()),
            View::Key => ("Your friends key".to_owned(), key.clone(), qr(&key)),
            _ => (title, String::new(), slint::Image::default()),
        };
        let text = if side == 0 {
            text
        } else if self.people.view == View::Moving {
            "In the phone app it's under Friends, as Copy friends key.".into()
        } else {
            String::new()
        };
        if side == 0 {
            let same = self.grid.len() == titles.len()
                && self.grid.iter().zip(&titles).all(|(item, (watched, _))| {
                    item.title().is_some_and(|title| title.id == watched.id && title.kind == watched.kind)
                });
            if !same {
                self.fill_grid(titles.iter().map(|(watched, _)| Item::Title(title_of(watched))).collect(), "");
                if self.zone == 1 {
                    (self.row, self.col) = (0, 0);
                    if titles.is_empty() {
                        self.first_friend();
                    }
                }
            }
            for (at, (_, caption)) in titles.iter().enumerate() {
                if let Some(mut card) = self.grid_cards.row_data(at).filter(|card| card.caption != caption.as_str()) {
                    card.caption = caption.as_str().into();
                    self.grid_cards.set_row_data(at, card);
                }
            }
        }
        let problem = self.people.problem.filter(|_| known.is_some()).map(|problem| problem.to_string());
        let above = if self.people.busy {
            "One moment…".into()
        } else {
            problem.unwrap_or_else(|| "The same friends as in the phone app.".into())
        };
        let keys = if self.people.view == View::Moving { KEY_KEYS } else { crate::together::CODE_KEYS };
        self.ui(|ui| {
            ui.set_friend_side(side);
            ui.set_friend_title(title.into());
            ui.set_friend_text(text.into());
            ui.set_friend_code(code.into());
            ui.set_friend_qr(picture);
            ui.set_friend_note(above.into());
            ui.set_friend_long(matches!(self.people.view, View::Moving | View::Key));
            ui.set_keys(texts(keys));
        });
        self.show_focus();
    }

    fn show_people(&mut self) {
        self.forget_places(|place| matches!(place, Place::Person(_)));
        self.people.rows.set_vec(self.people.lines.iter().map(|line| line.row.clone()).collect::<Vec<_>>());
        let pictures: Vec<_> =
            self.people.lines.iter().enumerate().filter_map(|(at, line)| Some((at, line.picture.clone()?))).collect();
        for (at, url) in pictures {
            self.picture((url, Shape::Face), Place::Person(at), true);
        }
        self.friend_moved();
    }

    pub fn person_arrived(&mut self, at: usize, image: Option<slint::Image>) {
        if let Some(mut row) = self.people.rows.row_data(at) {
            row.has_art = image.is_some();
            row.art = image.unwrap_or_default();
            self.people.rows.set_row_data(at, row);
        }
    }

    fn friend_moved(&mut self) {
        let shown = (((self.height() - AROUND) / LINE) as usize).max(1);
        let count = self.people.lines.len();
        if self.zone == 0 {
            // A heading above the focus comes into view with it.
            let top = self.row.saturating_sub(1);
            let top = if self.people.lines.get(top).is_some_and(|line| line.act.is_none()) { top } else { self.row };
            self.people.scroll = follow(follow(self.people.scroll, self.row, shown), top, shown);
        }
        self.people.scroll = self.people.scroll.min(count.saturating_sub(shown));
        let scroll = self.people.scroll as i32;
        self.ui(|ui| ui.set_people_scroll(scroll));
    }

    pub fn friends_wheel(&mut self, by: isize) {
        if self.zone == 1 {
            let rows = self.grid.len().div_ceil(self.columns());
            self.grid_scroll = self.grid_scroll.saturating_add_signed(by.signum()).min(rows.saturating_sub(1));
            let scroll = self.grid_scroll as i32;
            self.ui(|ui| ui.set_grid_scroll(scroll));
            return self.load_visible();
        }
        let shown = (((self.height() - AROUND) / LINE) as usize).max(1);
        let most = self.people.lines.len().saturating_sub(shown);
        self.people.scroll = self.people.scroll.saturating_add_signed(by).min(most);
        let scroll = self.people.scroll as i32;
        self.ui(|ui| ui.set_people_scroll(scroll));
    }

    // Keys

    pub fn friends_press(&mut self, press: Press) {
        if press == Press::Back {
            if self.people.view == View::Main || self.people.view == View::Guests {
                self.people.view = View::Main;
                return self.step_back();
            }
            let from = self.people.view.clone();
            self.turn_to(View::Main);
            // Back on the line that led there.
            if let Some(at) = self.people.lines.iter().position(|line| line.act == Some(Act::See(from.clone()))) {
                self.row = at;
                self.friend_moved();
            }
            return;
        }
        let typing = matches!(self.people.view, View::Adding | View::Moving);
        let keys = if self.people.view == View::Moving { KEY_KEYS } else { crate::together::CODE_KEYS };
        let rows = keys.len().div_ceil(COLUMNS);
        match (self.zone, press) {
            (0, Press::Up | Press::Down) => {
                let down = press == Press::Down;
                let mut at = self.row;
                while step(&mut at, down, self.people.lines.len()) {
                    if self.people.lines[at].act.is_some() {
                        self.row = at;
                        break;
                    }
                }
                if self.confirm {
                    self.confirm = false;
                    self.fill_friends();
                }
                self.friend_moved();
            }
            (0, Press::Right) if typing => (self.zone, self.row, self.col) = (2, 0, 0),
            (0, Press::Right) if self.people.view != View::Key && !self.grid.is_empty() => {
                (self.zone, self.row, self.col) = (1, self.grid_scroll, 0);
            }
            (0, Press::Ok) => self.use_friend_line(),
            (1, Press::Left) if self.col == 0 => self.back_to_list(),
            (1, Press::Left) => self.col -= 1,
            (1, _) => {
                let (columns, count) = (self.columns(), self.grid.len());
                let at = self.row * columns + self.col;
                match press {
                    Press::Right if self.col + 1 < columns && at + 1 < count => self.col += 1,
                    Press::Down if (self.row + 1) * columns < count => {
                        self.row += 1;
                        self.col = self.col.min(count - 1 - self.row * columns);
                    }
                    Press::Up if self.row > 0 => self.row -= 1,
                    Press::Ok => {
                        if let Some(item) = self.grid.get(at).cloned() {
                            self.open_item(item);
                        }
                        return;
                    }
                    _ => {}
                }
                self.grid_scroll = follow(self.grid_scroll, self.row, 2);
                let scroll = self.grid_scroll as i32;
                self.ui(|ui| ui.set_grid_scroll(scroll));
            }
            (2, Press::Left) if !self.tv || self.col == 0 => self.back_to_list(),
            (2, Press::Down) if !self.tv => self.back_to_list(),
            (2, Press::Ok) if self.tv => {
                if let Some(key) = keys.get(self.row * COLUMNS + self.col).copied() {
                    self.type_for_friends(key);
                }
            }
            (2, Press::Ok) => self.send_from_friends(),
            (2, _) if self.tv => self.keyboard_move(press, COLUMNS, rows, keys.len()),
            _ => {}
        }
    }

    fn back_to_list(&mut self) {
        let first = self.people.lines.iter().enumerate().skip(self.people.scroll);
        self.row = first.clone().find(|(_, line)| line.act.is_some()).map_or(0, |(at, _)| at);
        (self.zone, self.col) = (0, 0);
        self.friend_moved();
    }

    pub fn friends_click(&mut self, zone: usize) {
        let does = self.people.lines.get(self.row).is_some_and(|line| line.act.is_some());
        if (zone != 2 || self.tv) && (zone != 0 || does) {
            self.friends_press(Press::Ok);
        }
        if self.screen == Screen::Friends {
            self.show_focus();
        }
    }

    pub fn type_for_friends(&mut self, key: &str) {
        let moving = self.people.view == View::Moving;
        if !moving && self.people.view != View::Adding {
            return;
        }
        let length = if moving { friends::KEY_LENGTH } else { friends::LENGTH };
        let text = self.ui(|ui| {
            let mut text: String = ui.get_field_text().into();
            match key {
                "Space" => {}
                "Del" => drop(text.pop()),
                "Clear" => text.clear(),
                key => text.push_str(key),
            }
            let text = if moving { friends::read_key(&text) } else { friends::read_code(&text) };
            ui.set_field_text(text.as_str().into());
            text
        });
        if text.is_some_and(|text| text.len() == length) {
            // The last letter was typed, so what comes next is sending it.
            self.back_to_list();
        }
    }

    fn send_from_friends(&mut self) {
        let typed: String = self.ui(|ui| ui.get_field_text()).unwrap_or_default().into();
        if self.people.view == View::Moving {
            let key = friends::read_key(&typed);
            if key.len() < friends::KEY_LENGTH {
                return self.toast("A friends key has 64 letters and numbers");
            }
            let service = Service { client: self.client.clone(), key: key.clone() };
            return self.do_for_friends(async move { service.ask("sync", json!({})).await }, Some(key), |app| {
                app.turn_to(View::Main);
            });
        }
        let code = friends::read_code(&typed);
        if code.len() < friends::LENGTH {
            return self.toast("A friend code has eight letters");
        }
        self.tell_friends("request", json!({ "p_code": code }), |app| {
            app.toast("Request sent. You're friends once they accept");
            app.turn_to(View::Main);
        });
    }

    /// Runs one thing the viewer asked for, and says why if it fails.
    fn do_for_friends(
        &mut self,
        task: impl Future<Output = Result<Snapshot, Problem>> + Send + 'static,
        new_key: Option<String>,
        then: impl FnOnce(&mut App) + Send + 'static,
    ) {
        if self.people.busy {
            return;
        }
        self.people.busy = true;
        self.fill_friends();
        let profile = self.people.profile;
        self.spawn(async move {
            let answer = task.await;
            post(move |app| {
                app.people.busy = false;
                if app.people.profile != profile {
                    return;
                }
                let moving = new_key.is_some() && app.people.view == View::Moving;
                let problem = answer.as_ref().err().copied();
                if app.friends_answered(answer, new_key) {
                    then(app);
                } else if let Some(problem) = problem {
                    // It is said here, so it needn't stay on the page.
                    app.people.problem = app.people.problem.filter(|problem| *problem == Problem::Network);
                    let wrong = moving && !matches!(problem, Problem::Network | Problem::TooMany);
                    app.toast(&if wrong { "That friends key isn't right".into() } else { problem.to_string() });
                    app.fill_friends();
                }
            });
        });
    }

    fn tell_friends(&mut self, function: &'static str, with: Value, then: impl FnOnce(&mut App) + Send + 'static) {
        if let Some(service) = self.service() {
            self.do_for_friends(async move { service.ask(function, with).await }, None, then);
        }
    }

    fn use_friend_line(&mut self) {
        let Some(act) = self.people.lines.get(self.row).and_then(|line| line.act.clone()) else { return };
        let known = friends::snapshot();
        let sharing = known.as_ref().is_some_and(|known| known.me.sharing);
        let asks = match &act {
            Act::Remove(id) => known.as_ref().is_some_and(|known| known.friends.iter().any(|friend| friend.id == *id)),
            Act::Block(_, on) => *on,
            Act::Share => sharing,
            Act::Leave | Act::NewCode => true,
            _ => false,
        };
        if asks && !self.confirm {
            self.confirm = true;
            if act == Act::Share {
                self.toast("Press again to stop. What you shared is deleted");
            }
            return self.fill_friends();
        }
        self.confirm = false;
        match act {
            Act::Nothing => {}
            Act::SignIn => {
                self.leave_a_step();
                self.open(Screen::Account);
            }
            Act::WillShare => {
                self.people.will_share = !self.people.will_share;
                self.fill_friends();
            }
            Act::Join if self.account.number() == 0 => {
                self.leave_a_step();
                self.open(Screen::Account);
            }
            Act::Join => {
                let (key, face, sharing) = (friends::new_key(), self.my_face(), self.people.will_share);
                let service = Service { client: self.client.clone(), key: key.clone() };
                self.do_for_friends(async move { service.join(&face, sharing).await }, Some(key), |app| {
                    app.turn_to(View::Main);
                });
            }
            Act::Share => self.tell_friends("set_sharing", json!({ "p_sharing": !sharing }), |_| {}),
            Act::See(view) => {
                let shared = view == View::Shared;
                self.turn_to(view);
                if shared {
                    self.load_shared();
                }
            }
            Act::Send | Act::UseKey => self.send_from_friends(),
            Act::CopyInvite => {
                if let Some(known) = known {
                    let code = &known.me.code;
                    let (code, link) = (friends::spaced(code), friends::link(code));
                    self.copy(&format!("Add me on NUVIO MAX. My friend code is {code}: {link}"));
                    self.toast("Invite copied");
                }
            }
            Act::CopyKey => {
                if let Some(key) = self.friends_key() {
                    self.copy(&key);
                    self.toast("Friends key copied");
                }
            }
            Act::NewCode => self.tell_friends("new_code", json!({}), |app| app.toast("You have a new code")),
            Act::Answer(id, yes) => {
                self.tell_friends("answer", json!({ "p_person": id, "p_accept": yes }), |app| app.turn_to(View::Main));
            }
            Act::AnswerInvite(id, yes) => {
                let code = known.and_then(|known| {
                    known.invites.into_iter().find(|invite| invite.id == id).map(|invite| invite.party_code)
                });
                self.tell_friends("invite_answer", json!({ "p_invite": id, "p_accept": yes }), move |app| {
                    app.people.view = View::Main;
                    match code.filter(|_| yes) {
                        Some(code) => {
                            app.open_party(None);
                            app.enter_party(Err(code));
                        }
                        None => app.turn_to(View::Main),
                    }
                });
            }
            Act::Remove(id) => {
                self.tell_friends("remove", json!({ "p_person": id }), |app| app.turn_to(View::Main));
            }
            Act::Block(id, on) => {
                let with = json!({ "p_person": id, "p_blocked": on });
                self.tell_friends("block", with, |app| app.turn_to(View::Main));
            }
            Act::Unshare(at) => self.unshare(at),
            Act::Ask(id) => self.invite_friend(&id),
            Act::Leave => self.leave_friends(),
        }
    }

    fn copy(&self, text: &str) {
        self.ui(|ui| {
            ui.set_copied(text.into());
            ui.set_to_copy(ui.get_to_copy() + 1);
        });
    }

    fn load_shared(&mut self) {
        let Some(service) = self.service() else { return };
        self.people.shared = None;
        self.spawn(async move {
            let answer = service.shared().await;
            post(move |app| {
                app.people.problem = answer.as_ref().err().copied();
                app.people.shared = answer.ok();
                let fresh = app.people.view == View::Shared && app.screen == Screen::Friends && app.zone == 0;
                app.fill_friends();
                if fresh {
                    app.first_friend();
                    app.show_focus();
                }
            });
        });
    }

    fn unshare(&mut self, at: usize) {
        let Some(watched) = self.people.shared.as_ref().and_then(|shared| shared.get(at)).cloned() else { return };
        let Some(service) = self.service() else { return };
        self.spawn(async move {
            let answer = service.unshare(&watched).await;
            post(move |app| {
                match (answer, &mut app.people.shared) {
                    (Ok(()), Some(shared)) => {
                        shared.retain(|known| (&known.kind, &known.id) != (&watched.kind, &watched.id));
                    }
                    (Err(problem), _) => app.toast(&problem.to_string()),
                    _ => {}
                }
                app.fill_friends();
            });
        });
    }

    /// Asks a friend to the party this device is in.
    pub fn invite_friend(&mut self, person: &str) {
        let (Some(service), Some(seen)) = (self.service(), party::seen()) else { return };
        let Some(watched) = friends::shareable(&seen.media) else { return };
        let (person, code) = (person.to_owned(), seen.code);
        self.spawn(async move {
            let answer = service.invite(&person, &code, &watched).await;
            post(move |app| {
                let said = match answer {
                    Ok(()) => {
                        friends::was_invited(&code, &person);
                        "Invited".into()
                    }
                    Err(Problem::NotFound) => "They can't be invited right now".into(),
                    Err(problem) => problem.to_string(),
                };
                party::note(said);
                app.party_changed();
                app.fill_friends();
            });
        });
    }

    fn leave_friends(&mut self) {
        let Some(service) = self.service().filter(|_| !self.people.busy) else { return };
        self.people.busy = true;
        self.fill_friends();
        let profile = self.people.profile;
        self.spawn(async move {
            let answer = service.delete().await;
            post(move |app| {
                app.people.busy = false;
                match answer {
                    Ok(()) | Err(Problem::Gone) => {
                        app.people.keys.set(profile, None);
                        app.friends_of_another();
                        app.toast("Your friends profile is deleted");
                        if app.screen == Screen::Friends {
                            app.turn_to(View::Main);
                        }
                    }
                    Err(problem) => {
                        app.toast(&problem.to_string());
                        app.fill_friends();
                    }
                }
            });
        });
    }

    // While playing

    /// Tells friends what plays, once it was really watched. Private viewing tells nobody.
    pub fn tell_what_plays(&mut self) {
        let gone = self.people.ticked.replace(Instant::now()).map_or(0.0, |last| last.elapsed().as_secs_f64());
        let Some(playing) = self.playing.as_ref().filter(|playing| playing.shares && playing.started) else { return };
        if self.store.data.settings.private || !friends::sharing() {
            return;
        }
        let key = playing.media.key();
        if self.people.report.0 != key {
            self.people.report = (key.clone(), Report::default());
        }
        let state = &playing.state;
        let moves = !state.paused && !state.waiting;
        let Some(finished) = self.people.report.1.due(gone, moves, state.position, state.duration) else { return };
        let (Some(watched), Some(service)) = (friends::shareable(&playing.media), self.service()) else { return };
        self.spawn(async move {
            if service.watching(&watched, finished).await.is_err() {
                post(move |app| {
                    if app.people.report.0 == key {
                        app.people.report.1.failed(finished);
                    }
                });
            }
        });
    }
}

fn watched_line(watched: &Watched) -> String {
    let place = match (watched.season, watched.episode) {
        (Some(season), Some(episode)) => format!("S{season} E{episode} · "),
        _ => String::new(),
    };
    format!("{place}{}", if watched.playing() { "now".into() } else { watched.when() })
}
