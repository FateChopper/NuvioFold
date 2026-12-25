//! Watching together, as the app shows it: its page, the player's panel, and playing what the party plays.

use nuvio_core::streams::{Header, ProxyHeaders, Stream, StreamBehaviorHints};
use serde_json::Value;

use crate::app::{App, model, post, qr, texts};
use crate::friends;
use crate::input::{Press, step};
use crate::party::{self, Media, Seen, Source};
use crate::titles::{Episode, Title};
use crate::{Fact, Screen};

/// Short answers for a remote.
pub const QUICK: &[&str] = &["Ready", "One moment", "Go on", "Ha ha", "Wow"];
/// The letters of a code on a TV.
pub const CODE_KEYS: &[&str] = &[
    "A", "B", "C", "D", "E", "F", "G", "H", "J", "K", "L", "M", "N", "P", "Q", "R", "S", "T", "U", "V", "W", "X", "Y",
    "Z", "2", "3", "4", "5", "6", "7", "8", "9", "Del", "Clear",
];
pub const SAY_KEYS: &[&str] = &[
    "a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k", "l", "m", "n", "o", "p", "q", "r", "s", "t", "u", "v", "w",
    "x", "y", "z", "1", "2", "3", "4", "5", "6", "7", "8", "9", "0", "?", "!", "'", ",", "Space", "Del", "Send",
];
const COLUMNS: usize = 9;
/// How many messages the page has room for.
const MESSAGES: usize = 8;

#[derive(Default)]
pub struct Together {
    /// What a party could start with: the title whose page led here.
    offer: Option<Media>,
    note: String,
    busy: bool,
    /// This device goes along when the party moves on to another video.
    pub follow: bool,
    /// The party's video, to be played once its title is known.
    pub wanted: Option<Media>,
    /// Android's player was asked to close, because the party moved on.
    #[cfg(target_os = "android")]
    pub moving: bool,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Button {
    SignIn,
    Join,
    Start,
    Watch,
    Guests,
    Bring,
    Rule,
    Leave,
    End,
}

/// A line of the player's panel.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Line {
    Start,
    /// A friend who could come too.
    Invite(String),
    Tell,
    Say(&'static str),
    Rule,
    Bring,
    Leave,
}

/// The lines of the player's panel: what they say, and what pressing them does.
pub fn lines() -> Vec<(String, String, Line)> {
    let Some(seen) = party::seen() else {
        return vec![("Start a party with this".into(), String::new(), Line::Start)];
    };
    let mut lines = vec![(format!("Code {}", party::spaced(&seen.code)), String::new(), Line::Tell)];
    lines.extend(seen.members.iter().map(|(name, doing)| (name.clone(), doing.clone(), Line::Tell)));
    let guests = friends::guests().into_iter().filter(|guest| !guest.invited).take(3);
    lines.extend(
        guests.map(|guest| (format!("Invite {}", guest.person.name), guest.why.into(), Line::Invite(guest.person.id))),
    );
    let last = seen.said.len().saturating_sub(3);
    lines.extend(seen.said[last..].iter().map(|(name, body)| (format!("{name}: {body}"), String::new(), Line::Tell)));
    lines.extend(QUICK.iter().map(|text| (format!("Say “{text}”"), String::new(), Line::Say(text))));
    if seen.host {
        lines.push(("Only I pause and seek".into(), on(seen.host_only).into(), Line::Rule));
        if !seen.in_step {
            lines.push(("Bring everyone to this video".into(), String::new(), Line::Bring));
        }
    }
    lines.push(("Leave the party".into(), String::new(), Line::Leave));
    lines
}

fn on(on: bool) -> &'static str {
    if on { "On" } else { "Off" }
}

/// What the player's settings say about the party.
pub fn summary() -> String {
    match party::seen() {
        None => "Off".into(),
        Some(seen) if seen.others == 0 => "Nobody else yet".into(),
        Some(seen) => format!("With {} more", seen.others),
    }
}

pub fn media_of(title: &Title, episode: Option<&Episode>, stream: Option<&Stream>) -> Media {
    let filled = |text: &str| Some(text.to_owned()).filter(|text| !text.is_empty());
    let web = |url: &Option<String>| url.clone().filter(|url| url.starts_with("http"));
    Media {
        kind: title.kind.clone(),
        meta_id: title.id.clone(),
        meta_type: title.kind.clone(),
        video_id: Some(episode.map_or(&title.id, |episode| &episode.id).clone()),
        season: episode.map(|episode| episode.season),
        episode: episode.map(|episode| episode.number),
        title: title.name.clone(),
        episode_title: episode.and_then(|episode| filled(&episode.name)),
        description: filled(&title.overview).map(|text| text.chars().take(600).collect()),
        poster: web(&title.poster),
        background: web(&title.backdrop),
        logo: web(&title.logo),
        source: stream.map(|stream| Source {
            info_hash: stream.info_hash.clone(),
            file_idx: stream.file_idx.map(i64::from),
            filename: stream.behavior_hints.filename.clone(),
            binge_group: stream.behavior_hints.binge_group.clone(),
        }),
    }
}

/// The stream the host shares, as one that can be played here.
fn shared(stream: &Value) -> Stream {
    let word = |name: &str| stream.get(name).and_then(Value::as_str).map(str::to_owned);
    let headers = stream.get("headers").and_then(Value::as_object).into_iter().flatten();
    let headers =
        headers.filter_map(|(name, value)| Some(Header { name: name.clone(), value: value.as_str()?.to_owned() }));
    Stream {
        name: word("name"),
        description: word("description"),
        url: word("url"),
        behavior_hints: StreamBehaviorHints {
            binge_group: word("binge_group"),
            filename: word("filename"),
            proxy_headers: Some(ProxyHeaders { request: Some(headers.collect()), response: None }),
            ..StreamBehaviorHints::default()
        },
        ..Stream::default()
    }
}

impl App {
    /// Opens the page, from a title's page with that title to start with.
    pub fn open_party(&mut self, offer: Option<Media>) {
        self.together.offer = offer;
        self.together.note.clear();
        self.leave_a_step();
        self.open(Screen::Party);
    }

    pub fn offer_party(&mut self) {
        let episode = self.details.as_ref().and_then(|details| self.resume_episode(details));
        let media = media_of(&self.title, episode, None);
        self.open_party(Some(media));
    }

    pub fn show_party(&mut self) {
        self.leave_hero();
        self.scene_of(None, false);
        self.ui(|ui| ui.set_field_text("".into()));
        // With a code to type, start there.
        self.zone = if self.account_email().is_some() && party::seen().is_none() && self.together.offer.is_none() {
            2
        } else {
            0
        };
        self.fill_party();
    }

    fn party_buttons(&self, seen: Option<&Seen>) -> Vec<(Button, String)> {
        if self.account_email().is_none() {
            return vec![(Button::SignIn, "Sign in".into())];
        }
        let offer = self.together.offer.as_ref();
        let Some(seen) = seen else {
            let start = offer.map(|media| (Button::Start, format!("Start with {}", media.name())));
            return start.into_iter().chain([(Button::Join, "Join".to_owned())]).collect();
        };
        let mut buttons = vec![(Button::Watch, "Watch".to_owned())];
        if !friends::guests().is_empty() {
            buttons.push((Button::Guests, "Invite friends".into()));
        }
        if seen.host {
            if let Some(media) = offer.filter(|media| media.key() != seen.media.key()) {
                buttons.push((Button::Bring, format!("Change to {}", media.name())));
            }
            buttons.push((Button::Rule, format!("Only I pause and seek: {}", on(seen.host_only))));
        }
        buttons.push((Button::Leave, "Leave".into()));
        if seen.host {
            buttons.push((Button::End, "End for everyone".into()));
        }
        buttons
    }

    pub fn fill_party(&mut self) {
        let seen = party::seen();
        let buttons = self.party_buttons(seen.as_ref());
        self.col = if self.zone == 0 { self.col.min(buttons.len() - 1) } else { self.col };
        let signed_in = self.account_email().is_some();
        let state = if !signed_in { 0 } else { 1 + i32::from(seen.is_some()) };
        let note = if !self.together.note.is_empty() {
            self.together.note.clone()
        } else if !signed_in {
            "Watch the same thing at the same time as others, each on their own device. It needs a Nuvio account."
                .into()
        } else if let Some(seen) = &seen {
            if seen.connected { format!("Watching {}", seen.media.name()) } else { "Connecting…".into() }
        } else {
            "Watch the same thing at the same time as others, each on their own device.".into()
        };
        let fact = |(name, value): &(String, String)| Fact { name: name.into(), value: value.into() };
        let actions = texts(buttons.iter().map(|(_, name)| name));
        let Some(seen) = seen else {
            self.ui(|ui| {
                ui.set_party_state(state);
                ui.set_party_note(note.into());
                ui.set_party_actions(actions);
                ui.set_keys(texts(CODE_KEYS));
            });
            return;
        };
        let last = seen.said.len().saturating_sub(MESSAGES);
        let said = model(seen.said[last..].iter().map(fact).collect());
        let members = model(seen.members.iter().map(fact).collect());
        let code = party::spaced(&seen.code);
        self.ui(|ui| {
            if ui.get_party_code() != code.as_str() {
                ui.set_party_qr(qr(&format!("https://nuvio.tv/party/{}", seen.code)));
                ui.set_party_code(code.into());
            }
            ui.set_party_state(state);
            ui.set_party_note(note.into());
            ui.set_party_actions(actions);
            ui.set_party_quick(texts(QUICK));
            ui.set_party_members(members);
            ui.set_party_said(said);
            ui.set_party_room(format!("{} of {}", seen.members.len(), seen.max).into());
            ui.set_keys(texts(SAY_KEYS));
        });
    }

    /// Something about the party changed, here or elsewhere.
    pub fn party_changed(&mut self) {
        // Android's player asks for these itself while it is open.
        let away = cfg!(target_os = "android") && self.playing.is_some();
        while !away && let Some(note) = party::take_note() {
            self.toast(&note);
        }
        if self.screen == Screen::Party {
            let state = self.ui(|ui| ui.get_party_state());
            self.fill_party();
            if self.ui(|ui| ui.get_party_state()) != state {
                (self.zone, self.row, self.col) = (0, 0, 0);
            }
            self.show_focus();
        }
        if self.screen == Screen::Player {
            self.show_player();
        }
    }

    pub fn party_press(&mut self, press: Press) {
        if press == Press::Back {
            if self.zone == 2 && self.tv && party::seen().is_some() {
                (self.zone, self.col) = (1, 0);
                return;
            }
            return self.step_back();
        }
        let inside = party::seen().is_some();
        let buttons = self.party_buttons(party::seen().as_ref()).len();
        let signed_in = self.account_email().is_some();
        let keys = if inside { SAY_KEYS } else { CODE_KEYS };
        match (self.zone, press) {
            (0, Press::Left | Press::Right) => {
                step(&mut self.col, press == Press::Right, buttons);
            }
            (0, Press::Up) if inside => (self.zone, self.col) = (1, 0),
            (0, Press::Up) if signed_in => (self.zone, self.row, self.col) = (2, 0, 0),
            (0, Press::Ok) => self.use_party_button(),
            (1, Press::Left | Press::Right) => {
                step(&mut self.col, press == Press::Right, QUICK.len());
            }
            (1, Press::Up) => (self.zone, self.row, self.col) = (2, 0, 0),
            (1, Press::Down) => (self.zone, self.col) = (0, 0),
            (1, Press::Ok) => party::say(QUICK[self.col.min(QUICK.len() - 1)]),
            (2, Press::Down) if !self.tv || self.row + 1 >= keys.len().div_ceil(COLUMNS) => {
                (self.zone, self.row, self.col) = (usize::from(inside), 0, 0);
            }
            (2, Press::Ok) if self.tv => {
                if let Some(key) = keys.get(self.row * COLUMNS + self.col).copied() {
                    self.type_in_party(key);
                }
            }
            (2, Press::Ok) => self.send_from_party(),
            (2, _) if self.tv => self.keyboard_move(press, COLUMNS, keys.len().div_ceil(COLUMNS), keys.len()),
            _ => {}
        }
    }

    pub fn party_click(&mut self, zone: usize) {
        if zone != 2 || self.tv {
            self.party_press(Press::Ok);
        }
        if self.screen == Screen::Party {
            self.show_focus();
        }
    }

    pub fn type_in_party(&mut self, key: &str) {
        if key == "Send" {
            return self.send_from_party();
        }
        let joining = party::seen().is_none();
        let text = self.ui(|ui| {
            let mut text: String = ui.get_field_text().into();
            match key {
                "Space" => text.push(' '),
                "Del" => drop(text.pop()),
                "Clear" => text.clear(),
                key => text.push_str(key),
            }
            if joining {
                text = party::read_code(&text);
            }
            ui.set_field_text(text.as_str().into());
            text
        });
        if joining && key.len() == 1 && text.is_some_and(|text| text.len() == party::LENGTH) {
            self.send_from_party();
        }
    }

    /// Joins with the code that was typed, or says what was typed.
    fn send_from_party(&mut self) {
        let text: String = self.ui(|ui| ui.get_field_text()).unwrap_or_default().into();
        if party::seen().is_some() {
            party::say(&text);
            self.ui(|ui| ui.set_field_text("".into()));
            return;
        }
        let code = party::read_code(&text);
        if code.len() < party::LENGTH {
            self.together.note = "A code has six letters. You find it in the other app.".into();
            return self.fill_party();
        }
        self.enter_party(Err(code));
    }

    fn use_party_button(&mut self) {
        let buttons = self.party_buttons(party::seen().as_ref());
        let Some((button, _)) = buttons.get(self.col) else { return };
        match button {
            Button::SignIn => {
                self.leave_a_step();
                self.open(Screen::Account);
            }
            Button::Join => self.send_from_party(),
            Button::Start => {
                if let Some(media) = self.together.offer.clone() {
                    self.enter_party(Ok(media));
                }
            }
            Button::Watch => self.watch_party(),
            Button::Guests => self.open_guests(),
            Button::Bring => {
                if let Some(media) = self.together.offer.clone() {
                    party::bring_everyone(media, 0.0);
                    self.fill_party();
                }
            }
            Button::Rule => party::set_host_only(party::seen().is_some_and(|seen| !seen.host_only)),
            Button::Leave => party::leave(false),
            Button::End if !self.confirm => {
                self.confirm = true;
                self.toast("Press again to end the party for everyone");
            }
            Button::End => {
                self.confirm = false;
                party::leave(true);
            }
        }
    }

    /// Starts a party with a video, or joins one by its code.
    pub fn enter_party(&mut self, with: Result<Media, String>) {
        let Some(server) = self.party_server().filter(|_| !self.together.busy) else { return };
        self.together.busy = true;
        self.together.note = if with.is_ok() { "Starting…" } else { "Joining…" }.into();
        self.fill_party();
        let runtime = self.runtime.handle().clone();
        self.spawn(async move {
            let result = match with {
                Ok(media) => party::create(&server, &runtime, media).await,
                Err(code) => party::join(&server, &runtime, &code, None).await,
            };
            post(move |app| {
                app.together.busy = false;
                app.together.note = result.err().map(|error| error.to_string()).unwrap_or_default();
                app.ui(|ui| ui.set_field_text("".into()));
                if let Some(playing) = &app.playing {
                    party::playing(Some(&playing.media));
                    app.together.follow = party::seen().is_some_and(|seen| seen.in_step);
                    if !app.together.note.is_empty() {
                        party::note(app.together.note.clone());
                    }
                }
                app.party_changed();
            });
        });
    }

    /// Plays what the party plays.
    pub fn watch_party(&mut self) {
        let Some(seen) = party::seen() else { return };
        let media = seen.media;
        self.together.follow = true;
        self.together.wanted = Some(media.clone());
        // Another episode of what is open already.
        if self.details.is_some() && self.title.id == media.meta_id && self.title.kind == media.meta_type {
            if self.playing.is_none() && self.screen != Screen::Details {
                self.open_title(self.title.clone());
            }
            return self.play_wanted();
        }
        if self.playing.is_some() {
            self.leave_player();
            (self.together.follow, self.together.wanted) = (true, Some(media.clone()));
        }
        self.open_title(Title {
            id: media.meta_id,
            kind: media.meta_type,
            name: media.title,
            poster: media.poster,
            backdrop: media.background,
            logo: media.logo,
            overview: media.description.unwrap_or_default(),
            ..Title::default()
        });
    }

    /// Plays the party's video now that its title page is there.
    pub fn play_wanted(&mut self) {
        let Some(media) = self.together.wanted.take() else { return };
        let episode = media.season.zip(media.episode).map(|(season, number)| {
            let all = self.details.iter().flat_map(|details| &details.episodes);
            let known = all.into_iter().find(|episode| (episode.season, episode.number) == (season, number));
            known.cloned().unwrap_or_else(|| Episode {
                id: media.video_id.clone().unwrap_or_else(|| format!("{}:{season}:{number}", media.meta_id)),
                season,
                number,
                name: media.episode_title.clone().unwrap_or_default(),
                ..Episode::default()
            })
        });
        if let Some(stream) = party::stream() {
            return self.start_episode(shared(&stream), episode, false);
        }
        match episode {
            Some(episode) if self.playing.is_some() => self.play_other(episode),
            episode => self.open_sheet_like(episode, media.source.and_then(|source| source.binge_group)),
        }
    }

    /// The party went on to another video.
    pub fn party_moved_on(&mut self) {
        let Some(seen) = party::seen() else { return };
        party::note(format!("The party now watches {}", seen.media.name()));
        self.party_changed();
        if !self.together.follow {
            return;
        }
        #[cfg(target_os = "android")]
        if self.playing.is_some() {
            // Its player is another screen, which has to close first.
            self.together.moving = true;
            return crate::player::Player::close();
        }
        self.watch_party();
    }

    // While playing

    /// The same for a line that Android's player names, because the lines may have changed since.
    #[cfg(target_os = "android")]
    pub fn use_party_line_named(&mut self, name: &str) {
        if let Some(at) = lines().iter().position(|(line, _, _)| line == name) {
            self.use_party_line(at);
        }
    }

    /// Follows the party, a few times a second.
    #[cfg(not(target_os = "android"))]
    pub fn keep_up(&mut self) {
        let (Some(player), Some(playing)) = (&self.player, &mut self.playing) else { return };
        let state = &playing.state;
        let orders = party::follow(party::Shown {
            position: state.position,
            duration: state.duration,
            paused: state.paused,
            waiting: state.waiting && !state.paused,
            started: playing.started,
            ended: state.ended,
            speed: player.speed(),
        });
        if let Some(position) = orders.seek {
            player.seek(position);
        }
        if let Some(speed) = orders.speed {
            player.set_speed(speed);
        }
        if let Some(paused) = orders.paused {
            player.set_paused(paused);
            let new = playing.state.paused != paused;
            playing.state.paused = paused;
            if new {
                self.show_controls();
            }
        }
    }

    /// Tells the party that someone paused, started or moved the video here. False when that isn't allowed.
    pub fn tell_party(&mut self, paused: Option<bool>, position: Option<f64>, speed: Option<f64>) -> bool {
        let Some(playing) = &self.playing else { return true };
        let state = &playing.state;
        let now = self.player.as_ref().map_or(1.0, crate::player::Player::speed);
        let allowed =
            party::act(paused.unwrap_or(state.paused), position.unwrap_or(state.position), speed.unwrap_or(now));
        if !allowed {
            self.player_notice(party::HOST_ONLY);
        }
        allowed
    }

    /// OK on a line of the player's panel.
    pub fn use_party_line(&mut self, at: usize) {
        let Some((_, _, line)) = lines().into_iter().nth(at) else { return };
        match line {
            Line::Start if self.account_email().is_none() => {
                party::note("Sign in to your Nuvio account first".into());
                self.party_changed();
            }
            Line::Start => {
                if let Some(media) = self.playing.as_ref().map(|playing| playing.media.clone()) {
                    self.enter_party(Ok(media));
                }
            }
            Line::Bring => {
                if let Some(playing) = &self.playing {
                    party::bring_everyone(playing.media.clone(), playing.state.position);
                }
            }
            Line::Say(text) => {
                party::say(text);
                if let Some(playing) = &mut self.playing {
                    playing.panel = None;
                }
                (self.zone, self.col) = (1, 1);
            }
            Line::Invite(person) => self.invite_friend(&person),
            Line::Rule => party::set_host_only(party::seen().is_some_and(|seen| !seen.host_only)),
            Line::Leave => party::leave(false),
            Line::Tell => {}
        }
        self.show_player();
        self.show_focus();
    }
}
