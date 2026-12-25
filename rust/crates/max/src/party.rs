//! Watching together, with the phone app too: who is there, where the video should be, and the line to
//! the account's server that carries both. The page and the player's panel are in `together.rs`.
//!
//! The party lives outside the app's state, because Android's player asks for it from its own thread.

use std::collections::{HashMap, HashSet, VecDeque};
use std::pin::pin;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::{Arc, Mutex, MutexGuard};
use std::time::{Duration, Instant};

use anyhow::{Context, Result, bail, ensure};
use futures_util::{SinkExt, StreamExt};
use rand::Rng;
use rand::distr::Alphanumeric;
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use tokio::runtime::Handle;
use tokio::sync::mpsc;
use tokio_tungstenite::WebSocketStream;
use tokio_tungstenite::tungstenite::protocol::{Message, Role, WebSocketConfig};

use crate::nuvio::{Nuvio, Problem};

/// The letters of a code. Those that look alike are left out.
pub const LETTERS: &str = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
pub const LENGTH: usize = 6;

/// How far apart is close enough: nudged from `NUDGE` until `CLOSE`, and jumped over `JUMP`. In milliseconds.
const NUDGE: i64 = 250;
const CLOSE: i64 = 80;
const JUMP: i64 = 1500;
const JUMP_PAUSED: i64 = 500;
const LONGEST_LEAD: i64 = 3000;
const PICTURES: usize = 200;

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Source {
    #[serde(skip_serializing_if = "Option::is_none")]
    pub info_hash: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub file_idx: Option<i64>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub filename: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub binge_group: Option<String>,
}

/// What the party watches.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Media {
    #[serde(rename = "type")]
    pub kind: String,
    pub meta_id: String,
    pub meta_type: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub video_id: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub season: Option<i64>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub episode: Option<i64>,
    pub title: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub episode_title: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub description: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub poster: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub background: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub logo: Option<String>,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub source: Option<Source>,
}

impl Media {
    /// The same on every device that plays it.
    pub fn key(&self) -> String {
        let number = |number: Option<i64>| number.map(|number| number.to_string()).unwrap_or_default();
        format!("{}|{}|{}|{}", self.meta_type.to_lowercase(), self.meta_id, number(self.season), number(self.episode))
    }

    /// Such as "Seams, S1 E2".
    pub fn name(&self) -> String {
        match (self.season, self.episode) {
            (Some(season), Some(episode)) => format!("{}, S{season} E{episode}", self.title),
            _ => self.title.clone(),
        }
    }
}

/// Where the video is, or was at `at`, for everyone.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
struct Playback {
    seq: i64,
    member_id: Option<String>,
    paused: bool,
    position_ms: i64,
    rate: f64,
    at: i64,
    media_key: Option<String>,
    /// Paused by itself until someone has loaded.
    waiting: bool,
}

impl Playback {
    fn expected(&self, now: i64, duration: i64) -> i64 {
        let gone = if self.paused { 0.0 } else { (now - self.at).max(0) as f64 * self.rate };
        let at = (self.position_ms + gone as i64).max(0);
        if duration > 0 { at.min(duration) } else { at }
    }

    fn newer_than(&self, known: Option<&Self>) -> bool {
        known.is_none_or(|known| (self.seq, &self.member_id) > (known.seq, &known.member_id))
    }

    /// What changed since `before`, to tell the others who did it.
    fn deed(&self, before: Option<&Self>) -> Option<String> {
        let before = before.filter(|before| !before.waiting && !self.waiting && before.media_key == self.media_key)?;
        Some(if before.paused != self.paused {
            if self.paused { "paused" } else { "pressed play" }.to_owned()
        } else if (before.rate - self.rate).abs() > 0.01 {
            format!("set the speed to {}×", self.rate)
        } else if (self.position_ms - before.expected(self.at, 0)).abs() > 2000 {
            format!("went to {}", crate::playback::clock(self.position_ms as f64 / 1000.0))
        } else {
            return None;
        })
    }
}

#[derive(Debug, Clone, Default, PartialEq, Deserialize)]
#[serde(default)]
struct Member {
    id: String,
    display_name: String,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
enum Status {
    #[default]
    Browsing,
    Loading,
    Buffering,
    Ready,
    /// Paused for themselves while the party goes on. Only the phone app does that.
    Behind,
    #[serde(other)]
    Unknown,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
struct Presence {
    member_id: String,
    status: Status,
    #[serde(skip_serializing_if = "Option::is_none")]
    media_key: Option<String>,
}

#[derive(Debug, Default, Deserialize)]
#[serde(default)]
struct Info {
    id: String,
    code: String,
    host_member_id: Option<String>,
    host_only: bool,
    media: Media,
    playback: Option<Playback>,
    max_members: usize,
}

#[derive(Debug, Default, Deserialize)]
#[serde(default)]
struct Snapshot {
    party: Option<Info>,
    members: Vec<Member>,
    member_id: Option<String>,
    server_time_ms: Option<i64>,
    error: Option<String>,
}

#[derive(Debug, Clone, Default, PartialEq, Deserialize)]
#[serde(default)]
struct Said {
    /// 0 until the server has it.
    id: i64,
    member_id: String,
    name: String,
    body: String,
    client_id: Option<String>,
}

/// The server's time, as well as it can be known from here.
#[derive(Debug, Clone, Copy)]
struct Clock {
    server: i64,
    since: Instant,
    trip: Duration,
}

impl Clock {
    fn here() -> Self {
        let server = chrono::Utc::now().timestamp_millis();
        Self { server, since: Instant::now(), trip: Duration::MAX }
    }

    fn now(&self) -> i64 {
        self.server + self.since.elapsed().as_millis() as i64
    }

    /// The answer that came back fastest is the one to trust.
    fn learn(&mut self, server: i64, asked: Instant) {
        let trip = asked.elapsed();
        if trip <= self.trip {
            *self = Self { server: server + trip.as_millis() as i64 / 2, since: Instant::now(), trip };
        }
    }
}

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
struct Pace {
    seen: Option<(i64, Option<String>)>,
    jumped: Option<Instant>,
    checked: Option<Instant>,
    apart: Option<Instant>,
    buffering: Option<Instant>,
    nudged: bool,
    /// How long a jump takes here, so that the next one aims further.
    lead: i64,
    measure: bool,
}

struct Room {
    turn: u64,
    id: String,
    code: String,
    me: String,
    device: String,
    host: Option<String>,
    host_only: bool,
    members: Vec<Member>,
    presence: HashMap<String, Presence>,
    media: Media,
    max: usize,
    connected: bool,
    playback: Option<Playback>,
    /// The stream the host shares, as the phone app sends it.
    stream: Option<Value>,
    said: Vec<Said>,
    clock: Clock,
    /// What plays here.
    playing: Option<String>,
    pace: Pace,
    ignored: HashSet<String>,
    waited: Option<Instant>,
    resumed: Option<Instant>,
    save_at: Option<Instant>,
    casts: mpsc::UnboundedSender<(&'static str, Value)>,
    server: Arc<Nuvio>,
    runtime: Handle,
}

static ROOM: Mutex<Option<Room>> = Mutex::new(None);
static NOTES: Mutex<VecDeque<String>> = Mutex::new(VecDeque::new());
static TURN: AtomicU64 = AtomicU64::new(0);

fn lock<T>(mutex: &'static Mutex<T>) -> MutexGuard<'static, T> {
    mutex.lock().unwrap_or_else(std::sync::PoisonError::into_inner)
}

/// Runs on the party, if this device is in one.
fn with<T>(action: impl FnOnce(&mut Room) -> T) -> Option<T> {
    lock(&ROOM).as_mut().map(action)
}

/// Like [`with`], for the tasks of one stay in a party.
fn during<T>(turn: u64, action: impl FnOnce(&mut Room) -> T) -> Option<T> {
    lock(&ROOM).as_mut().filter(|room| room.turn == turn).map(action)
}

/// Something to say on the screen.
pub fn note(text: String) {
    let mut notes = lock(&NOTES);
    notes.push_back(text);
    while notes.len() > 6 {
        notes.pop_front();
    }
}

pub fn take_note() -> Option<String> {
    lock(&NOTES).pop_front()
}

/// Lets the app draw what changed.
fn changed() {
    crate::app::post(crate::app::App::party_changed);
}

impl Room {
    fn is_host(&self) -> bool {
        self.host.as_ref() == Some(&self.me)
    }

    fn in_control(&self) -> bool {
        !self.host_only || self.is_host()
    }

    /// Whether what plays here is what the party watches.
    fn in_step(&self) -> bool {
        self.playing.as_ref() == Some(&self.media.key())
    }

    fn name(&self, id: Option<&str>) -> Option<&str> {
        let name = &self.members.iter().find(|member| Some(member.id.as_str()) == id)?.display_name;
        Some(if name.is_empty() { "Someone" } else { name })
    }

    fn cast(&self, event: &'static str, what: Value) {
        let _ = self.casts.send((event, what));
    }

    fn own(&self) -> Presence {
        let known = self.presence.get(&self.me).cloned();
        known.unwrap_or_else(|| Presence { member_id: self.me.clone(), ..Presence::default() })
    }

    /// Calls the server for this party and takes in what it answers.
    fn call(&self, name: &'static str, more: Value) {
        let (server, turn, body) = (self.server.clone(), self.turn, self.body(more));
        self.runtime.spawn(async move {
            if let Ok(answer) = server.call(name, body).await {
                during(turn, |room| room.take(answer));
                changed();
            }
        });
    }

    fn body(&self, more: Value) -> Value {
        let mut body = json!({ "p_party_id": self.id, "p_device_id": self.device });
        if let (Value::Object(body), Value::Object(more)) = (&mut body, more) {
            body.extend(more);
        }
        body
    }

    fn take(&mut self, answer: Value) {
        let Ok(snapshot) = serde_json::from_value::<Snapshot>(answer) else { return };
        match snapshot.error.as_deref() {
            None => {}
            Some("not_member") => return self.come_back(),
            Some("party_ended") => return self.over("The party is over"),
            Some(_) => return,
        }
        let Some(info) = snapshot.party else { return };
        self.members = snapshot.members;
        (self.host, self.host_only, self.max) = (info.host_member_id, info.host_only, info.max_members);
        let members = &self.members;
        self.presence.retain(|id, _| members.iter().any(|member| member.id == *id));
        self.watch(info.media, info.playback);
    }

    /// The party may have moved on to another video.
    fn watch(&mut self, media: Media, playback: Option<Playback>) {
        let key = media.key();
        let moved = key != self.media.key();
        self.media = media;
        if !moved {
            return playback.into_iter().for_each(|playback| self.accept(playback));
        }
        self.playback = playback.filter(|playback| playback.media_key.as_ref().is_none_or(|playing| *playing == key));
        self.stream = None;
        self.ignored.clear();
        self.waited = None;
        self.pace.seen = None;
        crate::app::post(crate::app::App::party_moved_on);
    }

    fn accept(&mut self, next: Playback) {
        if next.media_key.as_ref().is_some_and(|key| *key != self.media.key())
            || (self.host_only && next.member_id != self.host)
            || !next.newer_than(self.playback.as_ref())
        {
            return;
        }
        self.goes_on(&next);
        let deed = next.deed(self.playback.as_ref()).filter(|_| next.member_id.as_ref() != Some(&self.me));
        if let (Some(deed), Some(name)) = (deed, self.name(next.member_id.as_deref())) {
            note(format!("{name} {deed}"));
        }
        self.playback = Some(next);
    }

    /// Whoever still loads when someone presses play anyway isn't waited for again.
    fn goes_on(&mut self, next: &Playback) {
        if self.playback.as_ref().is_some_and(|before| before.paused) && !next.paused {
            self.resumed = Some(Instant::now());
            if self.playback.as_ref().is_some_and(|before| before.waiting) {
                self.ignored.extend(self.loading());
            }
        }
    }

    /// Who the party would wait for.
    fn loading(&self) -> Vec<String> {
        let key = self.media.key();
        let mut there: Vec<_> = self
            .presence
            .values()
            .filter(|one| one.media_key.as_ref() == Some(&key))
            .filter(|one| matches!(one.status, Status::Loading | Status::Buffering))
            .map(|one| one.member_id.clone())
            .collect();
        there.sort();
        there
    }

    fn next_playback(&self, paused: bool, position: i64, rate: f64, waiting: bool) -> Playback {
        Playback {
            seq: self.playback.as_ref().map_or(0, |playback| playback.seq) + 1,
            member_id: Some(self.me.clone()),
            paused,
            position_ms: position.max(0),
            rate: rate.clamp(0.25, 4.0),
            at: self.clock.now(),
            media_key: Some(self.media.key()),
            waiting,
        }
    }

    fn publish(&mut self, paused: bool, position: i64, rate: f64, waiting: bool) {
        if !self.in_control() {
            return;
        }
        let next = self.next_playback(paused, position, rate, waiting);
        self.goes_on(&next);
        if !waiting {
            self.waited = None;
        }
        self.cast("state", json!(next));
        self.playback = Some(next);
        self.save_at = Some(Instant::now() + Duration::from_millis(1500));
    }

    fn set_status(&mut self, status: Status) {
        let next = Presence { member_id: self.me.clone(), status, media_key: self.playing.clone() };
        if self.presence.get(&self.me) != Some(&next) {
            self.cast("status", json!(next));
            self.presence.insert(self.me.clone(), next);
        }
    }

    fn heard(&mut self, event: &str, what: Value) {
        let word = |name: &str| what.get(name).and_then(Value::as_str).map(str::to_owned);
        match event {
            "state" => {
                if let Ok(playback) = serde_json::from_value(what) {
                    self.accept(playback);
                }
            }
            "state_request" if word("member_id").as_ref() != Some(&self.me) => {
                self.cast("status", json!(self.own()));
                if let Some(playback) = &self.playback {
                    self.cast("state", json!(playback));
                }
            }
            "status" => {
                if let Ok(status) = serde_json::from_value(what) {
                    self.see(status);
                }
            }
            "control" => {
                let only = what.get("host_only").and_then(Value::as_bool).unwrap_or(self.host_only);
                if only != self.host_only && !self.is_host() {
                    let text = if only { "Only the host pauses and seeks now" } else { "Everyone can pause and seek" };
                    note(text.into());
                }
                self.host_only = only;
            }
            "member_joined" => self.refresh(word("member_id")),
            "member_left" => self.left(word("member_id"), word("reason"), word("host_member_id")),
            "ended" => self.over("The party is over"),
            "media" => {
                let media = what.get("media").and_then(|media| serde_json::from_value(media.clone()).ok());
                let playback = what.get("playback").and_then(|playback| serde_json::from_value(playback.clone()).ok());
                if let Some(media) = media {
                    self.watch(media, playback);
                }
            }
            "stream" if !self.is_host() && word("member_id") == self.host => {
                self.stream = what.get("stream").filter(|stream| shareable(stream)).cloned();
            }
            "chat" => {
                if let Ok(said) = serde_json::from_value(what) {
                    self.hear(vec![said], true);
                }
            }
            _ => {}
        }
    }

    fn see(&mut self, one: Presence) {
        if one.member_id == self.me || one.member_id.is_empty() {
            return;
        }
        if one.status == Status::Ready {
            self.ignored.remove(&one.member_id);
        }
        self.presence.insert(one.member_id.clone(), one);
    }

    fn left(&mut self, who: Option<String>, reason: Option<String>, host: Option<String>) {
        let Some(who) = who else { return };
        if who == self.me {
            if reason.as_deref() == Some("removed") {
                return self.over("The host took you out of the party");
            }
            return self.come_back();
        }
        if let Some(name) = self.name(Some(&who)) {
            note(format!("{name} left"));
        }
        if self.host.as_ref() == Some(&who) {
            self.stream = None;
        }
        self.members.retain(|member| member.id != who);
        self.presence.remove(&who);
        self.ignored.remove(&who);
        self.host = host.or(self.host.take());
    }

    /// Asks who is there, and tells who came.
    fn refresh(&self, came: Option<String>) {
        let (server, turn, body) = (self.server.clone(), self.turn, self.body(json!({})));
        self.runtime.spawn(async move {
            let Ok(answer) = server.call("watch_party_heartbeat", body).await else { return };
            during(turn, |room| {
                room.take(answer);
                if let Some(name) = room.name(came.as_deref()).filter(|_| came.as_ref() != Some(&room.me)) {
                    note(format!("{name} joined"));
                }
            });
            changed();
        });
    }

    /// Ends this device's part, and says why.
    fn over(&mut self, why: &str) {
        note(why.to_owned());
        let turn = self.turn;
        // The party can't let go of itself while it is in use.
        self.runtime.spawn(async move {
            lock(&ROOM).take_if(|room| room.turn == turn);
            changed();
        });
    }

    /// The server lost this device, for example after a long time without a connection.
    fn come_back(&mut self) {
        let (server, runtime, code, turn) = (self.server.clone(), self.runtime.clone(), self.code.clone(), self.turn);
        self.runtime.spawn(async move {
            if join(&server, &runtime, &code, Some(turn)).await.is_err() {
                during(turn, |room| room.over("The party is over"));
            }
            changed();
        });
    }

    fn hear(&mut self, new: Vec<Said>, live: bool) {
        for said in new {
            if self.said.iter().any(|known| known.id == said.id && said.id > 0) {
                continue;
            }
            let sent = self.said.iter_mut().find(|known| known.id == 0 && known.client_id == said.client_id);
            if let Some(sent) = sent.filter(|_| said.client_id.is_some()) {
                *sent = said;
                continue;
            }
            if live && said.member_id != self.me {
                note(format!("{}: {}", said.name, said.body));
            }
            self.said.push(said);
        }
        self.said.sort_by_key(|said| if said.id == 0 { i64::MAX } else { said.id });
        let extra = self.said.len().saturating_sub(PICTURES);
        self.said.drain(..extra);
    }

    /// Twice a second: saves, and lets everyone wait for whoever still loads.
    fn mind(&mut self) {
        if self.save_at.is_some_and(|when| Instant::now() >= when) {
            self.save_at = None;
            self.call("watch_party_update", json!({ "p_playback": self.playback }));
        }
        // Only one device decides: the host's, or else the first one there.
        let there = |id: &String| *id == self.me || self.presence.contains_key(id);
        let decides = match &self.host {
            Some(host) if self.host_only || there(host) => *host == self.me,
            _ => self.members.iter().map(|member| &member.id).find(|id| there(id)).is_none_or(|id| *id == self.me),
        };
        if !self.connected || !decides {
            self.waited = None;
            return;
        }
        let Some(playback) = self.playback.clone() else { return };
        let mut loading = self.loading();
        loading.retain(|id| !self.ignored.contains(id));
        if !playback.paused {
            let settled = self.resumed.is_none_or(|when| when.elapsed() > Duration::from_secs(3));
            if !loading.is_empty() && settled {
                let position = playback.expected(self.clock.now(), 0);
                self.publish(true, position, playback.rate, true);
                self.waited = Some(Instant::now());
            }
        } else if playback.waiting {
            let since = *self.waited.get_or_insert_with(Instant::now);
            if loading.is_empty() || since.elapsed() > Duration::from_secs(15) {
                self.ignored.extend(loading);
                self.publish(false, playback.position_ms, playback.rate, false);
            }
        }
    }

    fn follow(&mut self, shown: Shown) -> Orders {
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

/// A stream that another device can open too.
fn shareable(stream: &Value) -> bool {
    let Some(url) = stream.get("url").and_then(Value::as_str) else { return false };
    reqwest::Url::parse(url).is_ok_and(|url| {
        matches!(url.scheme(), "http" | "https")
            && match url.host_str().unwrap_or_default().trim_matches(['[', ']']) {
                "" | "localhost" => false,
                host => host.parse::<std::net::IpAddr>().map_or(true, |ip| !ip.is_loopback() && !ip.is_unspecified()),
            }
    })
}

/// The letters of a code out of what was typed or pasted, which may be a whole link.
pub fn read_code(typed: &str) -> String {
    let code = typed.trim().rsplit('/').next().unwrap_or_default();
    code.to_uppercase().chars().filter(|letter| LETTERS.contains(*letter)).take(LENGTH).collect()
}

// What the app and Android's player ask for

/// What the page and the panels show.
#[derive(Debug, Clone, Default)]
pub struct Seen {
    pub code: String,
    pub host: bool,
    pub in_control: bool,
    pub host_only: bool,
    pub connected: bool,
    pub media: Media,
    /// What plays here is what the party watches.
    pub in_step: bool,
    pub others: usize,
    pub max: usize,
    /// Everyone's name, and what they are doing.
    pub members: Vec<(String, String)>,
    /// Who said what.
    pub said: Vec<(String, String)>,
}

pub fn seen() -> Option<Seen> {
    with(|room| {
        let key = room.media.key();
        let members = room.members.iter().map(|member| {
            let own = (room.connected && member.id == room.me).then(|| room.own());
            let one = room.presence.get(&member.id).or(own.as_ref());
            let same = one.is_some_and(|one| one.media_key.as_ref() == Some(&key));
            let mut doing = match one.map(|one| one.status) {
                None => "Not connected",
                Some(Status::Loading | Status::Buffering) if same => "Loading",
                Some(Status::Ready) if same => "Watching",
                Some(Status::Behind) if same => "A little behind",
                _ => "Looking around",
            }
            .to_owned();
            if room.host.as_ref() == Some(&member.id) {
                doing = format!("Host · {doing}");
            }
            let name = room.name(Some(&member.id)).unwrap_or_default();
            (if member.id == room.me { format!("{name} (you)") } else { name.to_owned() }, doing)
        });
        Seen {
            code: room.code.clone(),
            host: room.is_host(),
            in_control: room.in_control(),
            host_only: room.host_only,
            connected: room.connected,
            media: room.media.clone(),
            in_step: room.in_step(),
            others: room.members.len().saturating_sub(1),
            max: room.max,
            members: members.collect(),
            said: room.said.iter().map(|said| (said.name.clone(), said.body.clone())).collect(),
        }
    })
}

/// Such as "ABC DEF".
pub fn spaced(code: &str) -> String {
    match code.split_at_checked(3) {
        Some((start, end)) if !end.is_empty() => format!("{start} {end}"),
        _ => code.to_owned(),
    }
}

/// What the player says about the party all the time, or nothing.
pub fn line() -> String {
    with(|room| {
        if !room.in_step() {
            return String::new();
        }
        if !room.connected {
            return "Connecting to the party…".to_owned();
        }
        if room.playback.as_ref().is_some_and(|playback| playback.waiting) {
            let others = room.loading().into_iter().filter(|id| *id != room.me);
            let names: Vec<_> = others.filter_map(|id| room.name(Some(&id)).map(str::to_owned)).collect();
            return if names.is_empty() { "Waiting…".into() } else { format!("Waiting for {}", names.join(", ")) };
        }
        String::new()
    })
    .unwrap_or_default()
}

/// Tells the party what plays here, or that nothing does.
pub fn playing(media: Option<&Media>) {
    let key = media.map(Media::key);
    with(|room| {
        let before = std::mem::replace(&mut room.playing, key.clone());
        room.pace = Pace { lead: room.pace.lead, ..Pace::default() };
        let party = room.media.key();
        if let (Some(media), Some(key)) = (media, &key) {
            // The host goes on to another episode, and everyone comes along.
            if room.is_host() && before.as_ref() == Some(&party) && *key != party {
                room.move_on(media.clone(), 0);
            }
            return;
        }
        room.set_status(Status::Browsing);
        let alone = !room.presence.values().any(|one| {
            one.member_id != room.me && one.media_key.as_ref() == Some(&party) && one.status != Status::Browsing
        });
        if let Some(playback) =
            room.playback.clone().filter(|playback| alone && !playback.paused && before.as_ref() == Some(&party))
        {
            let position = playback.expected(room.clock.now(), 0);
            room.publish(true, position, playback.rate, false);
        }
    });
}

impl Room {
    fn move_on(&mut self, media: Media, position: i64) {
        if media.key() == self.media.key() {
            return;
        }
        self.media = media;
        (self.playback, self.stream, self.waited, self.save_at) = (
            Some(Playback { seq: self.playback.as_ref().map_or(0, |playback| playback.seq), ..Playback::default() }),
            None,
            None,
            None,
        );
        let next = self.next_playback(false, position, 1.0, false);
        self.pace.seen = None;
        self.playback = Some(next);
        self.call("watch_party_update", json!({ "p_media": self.media, "p_playback": self.playback }));
    }
}

/// The host takes everyone to what plays on this device.
pub fn bring_everyone(media: Media, position: f64) {
    with(|room| {
        if room.is_host() {
            room.move_on(media, (position * 1000.0) as i64);
        }
    });
}

/// Where the party is, in seconds, if it already plays this.
pub fn position(media: &Media) -> Option<f64> {
    with(|room| {
        let playback = room.playback.as_ref().filter(|_| media.key() == room.media.key())?;
        Some(playback.expected(room.clock.now(), 0) as f64 / 1000.0)
    })?
}

pub fn stream() -> Option<Value> {
    with(|room| room.stream.clone().filter(|stream| stream["media_key"].as_str() == Some(&room.media.key())))?
}

pub fn follow(shown: Shown) -> Orders {
    with(|room| room.follow(shown)).unwrap_or_default()
}

/// Someone paused, started or moved the video here. False when only the host may.
pub fn act(paused: bool, position: f64, speed: f64) -> bool {
    with(|room| {
        if !room.in_step() {
            return true;
        }
        if !room.in_control() {
            return false;
        }
        // A nudge isn't a speed someone chose.
        let rate = room.playback.as_ref().filter(|_| room.pace.nudged).map_or(speed, |playback| playback.rate);
        room.publish(paused, (position * 1000.0) as i64, rate, false);
        true
    })
    .unwrap_or(true)
}

/// What to show when only the host may.
pub const HOST_ONLY: &str = "Only the host pauses and seeks";

pub fn say(text: &str) {
    let text: String = text.trim().chars().take(500).collect();
    if text.is_empty() {
        return;
    }
    with(|room| {
        let client: String = rand::rng().sample_iter(Alphanumeric).take(20).map(char::from).collect();
        let name = room.name(Some(&room.me)).unwrap_or_default().to_owned();
        room.said.push(Said {
            member_id: room.me.clone(),
            name,
            body: text.clone(),
            client_id: Some(client.clone()),
            ..Said::default()
        });
        let (server, turn) = (room.server.clone(), room.turn);
        let body = room.body(json!({ "p_body": text, "p_client_id": client }));
        room.runtime.spawn(async move {
            let answer = server.call("watch_party_send_message", body).await.unwrap_or_default();
            let sent = answer.get("message").and_then(|sent| serde_json::from_value::<Said>(sent.clone()).ok());
            during(turn, |room| match sent {
                Some(sent) => room.hear(vec![sent], false),
                None => {
                    room.said.retain(|said| said.client_id.as_ref() != Some(&client));
                    note("That message wasn't sent".into());
                }
            });
            changed();
        });
    });
    changed();
}

pub fn set_host_only(only: bool) {
    with(|room| {
        if room.is_host() {
            room.host_only = only;
            room.call("watch_party_set_host_only", json!({ "p_host_only": only }));
        }
    });
    changed();
}

/// Leaves, or ends the party for everyone.
pub fn leave(end: bool) {
    let room = lock(&ROOM).take();
    if let Some(room) = room {
        let (server, body) = (room.server.clone(), room.body(json!({})));
        room.runtime.spawn(async move {
            let _ = server.call(if end { "watch_party_end" } else { "watch_party_leave" }, body).await;
        });
    }
    changed();
}

// Coming in

pub async fn create(server: &Arc<Nuvio>, runtime: &Handle, media: Media) -> Result<()> {
    enter(server, runtime, "watch_party_create", json!({ "p_media": media, "p_playback": null }), None).await
}

pub async fn join(server: &Arc<Nuvio>, runtime: &Handle, code: &str, again: Option<u64>) -> Result<()> {
    enter(server, runtime, "watch_party_join", json!({ "p_code": code }), again).await
}

/// `again` is the stay that the server lost.
async fn enter(server: &Arc<Nuvio>, runtime: &Handle, name: &str, mut body: Value, again: Option<u64>) -> Result<()> {
    let session = server.session().await;
    ensure!(!session.refresh.is_empty(), "Sign in to your Nuvio account first");
    let profile = session.profiles.iter().find(|profile| profile.profile_index == session.profile);
    let called = profile.map(|profile| profile.name.trim()).filter(|name| !name.is_empty()).unwrap_or("Nuvio");
    let colour = profile.and_then(|profile| profile.avatar_color_hex.clone());
    let picture = profile.and_then(|profile| profile.avatar_url.clone());
    body["p_device_id"] = json!(session.device);
    body["p_display_name"] = json!(called.chars().take(40).collect::<String>());
    body["p_avatar_url"] = json!(picture.filter(|url| url.starts_with("https://") && url.len() <= 512));
    body["p_avatar_color"] = json!(colour.filter(|colour| colour.len() == 7 && colour.starts_with('#')));
    let mut with_profile = body.clone();
    with_profile["p_profile_index"] = json!(session.profile);
    let asked = Instant::now();
    let answer = match server.call(name, with_profile).await {
        // Older servers don't know about profiles here.
        Err(Problem::Refused(why)) if why.contains("Could not find the function") => server.call(name, body).await,
        answer => answer,
    };
    let answer = answer.map_err(|problem| anyhow::anyhow!("{problem}"))?;
    let snapshot: Snapshot = serde_json::from_value(answer).context("The server sent something unknown")?;
    if let Some(error) = snapshot.error {
        bail!(match error.as_str() {
            "party_not_found" => "No party has that code",
            "party_full" => "That party is full",
            "removed" => "The host took you out of that party",
            "party_ended" => "That party is over",
            "rate_limited" => "Too many tries. Wait a minute",
            "unavailable" => "Watching together is switched off on the server",
            _ => "The server refused",
        });
    }
    let (Some(info), Some(me)) = (snapshot.party, snapshot.member_id) else { bail!("The server refused") };
    let mut clock = Clock::here();
    if let Some(time) = snapshot.server_time_ms {
        clock.learn(time, asked);
    }
    let key = info.media.key();
    let (casts, waiting) = mpsc::unbounded_channel();
    let turn = TURN.fetch_add(1, Ordering::Relaxed) + 1;
    let mut slot = lock(&ROOM);
    let old = slot.take_if(|room| again.is_none_or(|turn| room.turn == turn));
    if again.is_some() && old.is_none() {
        // It was left in the meantime.
        return Ok(());
    }
    *slot = Some(Room {
        turn,
        id: info.id,
        code: info.code,
        me,
        device: session.device,
        host: info.host_member_id,
        host_only: info.host_only,
        members: snapshot.members,
        presence: HashMap::new(),
        media: info.media,
        max: info.max_members,
        connected: false,
        playback: info.playback.filter(|playback| playback.media_key.as_ref().is_none_or(|playing| *playing == key)),
        stream: None,
        said: Vec::new(),
        clock,
        playing: old.and_then(|old| old.playing),
        pace: Pace::default(),
        ignored: HashSet::new(),
        waited: None,
        resumed: None,
        save_at: None,
        casts,
        server: server.clone(),
        runtime: runtime.clone(),
    });
    drop(slot);
    runtime.spawn(keep_line(server.clone(), turn, waiting));
    runtime.spawn(mind(server.clone(), turn));
    changed();
    Ok(())
}

async fn mind(server: Arc<Nuvio>, turn: u64) {
    for _ in 0..4 {
        tokio::time::sleep(Duration::from_millis(400)).await;
        let asked = Instant::now();
        if let Some(time) = server.call("watch_party_clock", json!({})).await.ok().and_then(|time| time.as_i64()) {
            during(turn, |room| room.clock.learn(time, asked));
        }
    }
    let mut beat = Instant::now();
    loop {
        tokio::time::sleep(Duration::from_millis(500)).await;
        let late = beat.elapsed() > Duration::from_secs(120);
        let here = during(turn, |room| {
            room.mind();
            if late {
                room.call("watch_party_heartbeat", json!({}));
            }
        });
        if here.is_none() {
            return;
        }
        if late {
            beat = Instant::now();
        }
    }
}

// The line

type Line = WebSocketStream<reqwest::Upgraded>;

/// Keeps the line open for as long as this device is in the party.
async fn keep_line(server: Arc<Nuvio>, turn: u64, mut casts: mpsc::UnboundedReceiver<(&'static str, Value)>) {
    let mut wait = 1;
    while let Some(id) = during(turn, |room| room.id.clone()) {
        if let Ok(line) = connect().await {
            let topic = format!("realtime:watch-party:{id}");
            if serve(line, &server, turn, &topic, &mut casts, &mut wait).await.is_ok() {
                return;
            }
        }
        let still = during(turn, |room| {
            room.connected = false;
            let me = room.me.clone();
            room.presence.retain(|id, _| *id == me);
        });
        if still.is_none() {
            return;
        }
        changed();
        tokio::time::sleep(Duration::from_secs(wait)).await;
        wait = (wait * 2).min(15);
        // What was meant for the old line is outdated.
        while casts.try_recv().is_ok() {}
    }
}

/// Opens the line with the app's usual network client, so that certificates and proxies work the same.
async fn connect() -> Result<Line> {
    let client = reqwest::Client::builder()
        .user_agent(concat!("NuvioMax/", env!("CARGO_PKG_VERSION")))
        .http1_only()
        .connect_timeout(Duration::from_secs(10))
        .build()?;
    let ask = client
        .get(format!("{}/realtime/v1/websocket?apikey={}&vsn=1.0.0", crate::nuvio::SERVER, crate::nuvio::KEY))
        .header("connection", "Upgrade")
        .header("upgrade", "websocket")
        .header("sec-websocket-version", "13")
        .header("sec-websocket-key", tokio_tungstenite::tungstenite::handshake::client::generate_key())
        .send();
    let answer = tokio::time::timeout(Duration::from_secs(20), ask).await??;
    ensure!(answer.status() == reqwest::StatusCode::SWITCHING_PROTOCOLS, "The server has no line for parties");
    let limits = WebSocketConfig::default().max_message_size(Some(1 << 20)).max_frame_size(Some(1 << 20));
    Ok(WebSocketStream::from_raw_socket(answer.upgrade().await?, Role::Client, Some(limits)).await)
}

/// Joins the party's channel and passes messages both ways. `Ok` once the party was left.
async fn serve(
    mut line: Line,
    server: &Nuvio,
    turn: u64,
    topic: &str,
    casts: &mut mpsc::UnboundedReceiver<(&'static str, Value)>,
    wait: &mut u64,
) -> Result<()> {
    let mut token = server.access().await.map_err(|problem| anyhow::anyhow!("{problem}"))?;
    let me = during(turn, |room| room.me.clone()).unwrap_or_default();
    let mut count = 1;
    let mut pack = |topic: &str, event: &str, payload: Value| {
        count += 1;
        let text = json!({
            "topic": topic, "event": event, "payload": payload, "ref": count.to_string(), "join_ref": "1",
        });
        Message::text(text.to_string())
    };
    let hello = json!({
        "topic": topic, "event": "phx_join", "ref": "1", "join_ref": "1",
        "payload": {
            "config": {
                "broadcast": { "ack": false, "self": false },
                "presence": { "key": me, "enabled": true },
                "postgres_changes": [],
                "private": true,
            },
            "access_token": token,
        },
    });
    line.send(Message::text(hello.to_string())).await?;
    let mut beat = pin!(tokio::time::sleep(Duration::from_secs(25)));
    let mut heard = Instant::now();
    loop {
        tokio::select! {
            message = line.next() => {
                heard = Instant::now();
                let text = match message.context("The line ended")?? {
                    Message::Text(text) => text,
                    Message::Close(_) => bail!("The server hung up"),
                    _ => continue,
                };
                let Ok(mut message) = serde_json::from_str::<Value>(&text) else { continue };
                if message["topic"].as_str() != Some(topic) {
                    continue;
                }
                let payload = message["payload"].take();
                match message["event"].as_str().unwrap_or_default() {
                    "phx_reply" if message["ref"].as_str() == Some("1") => {
                        ensure!(payload["status"] == "ok", "The server didn't let this device in");
                        *wait = 1;
                        let Some(own) = during(turn, |room| {
                            room.connected = true;
                            room.greet();
                            room.own()
                        }) else { return Ok(()) };
                        let track = json!({ "type": "presence", "event": "track", "payload": own });
                        line.send(pack(topic, "presence", track)).await?;
                    }
                    "phx_error" | "phx_close" => bail!("The server closed the channel"),
                    "broadcast" => {
                        let mut payload = payload;
                        let (event, what) = (payload["event"].take(), payload["payload"].take());
                        during(turn, |room| room.heard(event.as_str().unwrap_or_default(), what));
                    }
                    "presence_state" => drop(during(turn, |room| room.came(&payload))),
                    "presence_diff" => drop(during(turn, |room| {
                        room.went(&payload["leaves"], &payload["joins"]);
                        room.came(&payload["joins"]);
                    })),
                    _ => continue,
                }
                changed();
            }
            cast = casts.recv() => {
                // The party was left when nobody can cast any more.
                let Some((event, what)) = cast else { return Ok(()) };
                let what = json!({ "type": "broadcast", "event": event, "payload": what });
                line.send(pack(topic, "broadcast", what)).await?;
            }
            () = &mut beat => {
                ensure!(heard.elapsed() < Duration::from_secs(60), "The server went quiet");
                beat.as_mut().reset(tokio::time::Instant::now() + Duration::from_secs(25));
                line.send(pack("phoenix", "heartbeat", json!({}))).await?;
                if let Ok(fresh) = server.access().await && fresh != token {
                    line.send(pack(topic, "access_token", json!({ "access_token": fresh }))).await?;
                    token = fresh;
                }
            }
        }
    }
}

impl Room {
    /// Tells everyone about this device, and asks what it missed.
    fn greet(&mut self) {
        self.cast("status", json!(self.own()));
        if let Some(playback) = &self.playback {
            self.cast("state", json!(playback));
        }
        self.cast("state_request", json!({ "member_id": self.me }));
        let last = self.said.iter().map(|said| said.id).max().filter(|id| *id > 0);
        let more = last.map_or_else(|| json!({}), |last| json!({ "p_after": last }));
        let (server, turn, body) = (self.server.clone(), self.turn, self.body(more));
        self.runtime.spawn(async move {
            let answer = server.call("watch_party_list_messages", body).await.unwrap_or_default();
            let said = answer.get("messages").and_then(|said| serde_json::from_value(said.clone()).ok());
            during(turn, |room| room.hear(said.unwrap_or_default(), last.is_some()));
            changed();
        });
    }

    fn came(&mut self, who: &Value) {
        for (id, one) in who.as_object().into_iter().flatten() {
            if self.presence.contains_key(id) {
                continue;
            }
            let told = one["metas"].as_array().and_then(|metas| metas.last()).cloned().unwrap_or_default();
            let told: Presence = serde_json::from_value(told).unwrap_or_default();
            self.see(Presence { member_id: id.clone(), ..told });
        }
    }

    fn went(&mut self, who: &Value, back: &Value) {
        let gone = who.as_object().into_iter().flatten().map(|(id, _)| id);
        let gone: Vec<_> = gone.filter(|id| **id != self.me && back.get(id).is_none()).cloned().collect();
        for id in &gone {
            self.presence.remove(id);
        }
        if !gone.is_empty() {
            self.cast("state_request", json!({ "member_id": self.me }));
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_video_has_the_same_key_as_on_the_phone() {
        let film = Media { meta_type: "Movie".into(), meta_id: "tt1".into(), ..Media::default() };
        assert_eq!(film.key(), "movie|tt1||");
        let episode = Media { season: Some(1), episode: Some(2), ..film };
        assert_eq!(episode.key(), "movie|tt1|1|2");
    }

    #[test]
    fn knows_where_the_video_should_be() {
        let playback = Playback { position_ms: 10_000, rate: 1.5, at: 1000, ..Playback::default() };
        assert_eq!(playback.expected(3000, 0), 13_000);
        assert_eq!(playback.expected(3000, 12_000), 12_000);
        assert_eq!(playback.expected(500, 0), 10_000);
        assert_eq!(Playback { paused: true, ..playback }.expected(3000, 0), 10_000);
    }

    #[test]
    fn the_later_change_wins() {
        let one = |seq, member: &str| Playback { seq, member_id: Some(member.into()), ..Playback::default() };
        assert!(one(1, "a").newer_than(None));
        assert!(one(2, "a").newer_than(Some(&one(1, "b"))));
        assert!(one(1, "b").newer_than(Some(&one(1, "a"))));
        assert!(!one(1, "a").newer_than(Some(&one(1, "a"))));
    }

    #[test]
    fn small_gaps_are_nudged_and_large_ones_jumped() {
        assert_eq!(correction(200, false, false), Correction::None);
        assert_eq!(correction(200, false, true), Correction::Nudge(0.95));
        assert_eq!(correction(-900, false, false), Correction::Nudge(1.05));
        assert_eq!(correction(-1600, false, false), Correction::Jump);
        assert_eq!(correction(400, true, false), Correction::None);
        assert_eq!(correction(600, true, false), Correction::Jump);
    }

    #[test]
    fn says_what_someone_did() {
        let before = Playback { position_ms: 0, rate: 1.0, at: 0, ..Playback::default() };
        let after = |change: fn(&mut Playback)| {
            let mut next = Playback { position_ms: 5000, at: 5000, ..before.clone() };
            change(&mut next);
            next.deed(Some(&before))
        };
        assert_eq!(after(|_| ()), None);
        assert_eq!(after(|next| next.paused = true).as_deref(), Some("paused"));
        assert_eq!(after(|next| next.position_ms = 65_000).as_deref(), Some("went to 1:05"));
        assert_eq!(after(|next| (next.paused, next.waiting) = (true, true)), None);
    }

    #[test]
    fn reads_codes_and_links() {
        assert_eq!(read_code("abc def"), "ABCDEF");
        assert_eq!(read_code("https://nuvio.tv/party/K7M2PQ"), "K7M2PQ");
        assert_eq!(read_code("a0b1"), "AB");
        assert_eq!(spaced("ABCDEF"), "ABC DEF");
        assert_eq!(spaced("AB"), "AB");
    }

    #[test]
    fn only_streams_others_can_open_are_shared() {
        let ok = |url: &str| shareable(&json!({ "url": url }));
        assert!(ok("https://cdn.example/film.mkv"));
        assert!(!ok("http://127.0.0.1:9000/film.mkv"));
        assert!(!ok("http://localhost/film.mkv"));
        assert!(!ok("http://[::1]/film.mkv"));
        assert!(!ok("file:///etc/passwd"));
        assert!(!shareable(&Value::Null));
    }
}
