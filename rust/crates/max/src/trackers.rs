//! Trakt and Simkl: what is watched here is told to them, and their history and watchlist come here.
//!
//! Only what the viewer changes in this app is sent, never what is missing here compared to there. So clearing
//! the history of this device, or changing the profile, takes nothing away from an account.

use std::collections::{BTreeMap, BTreeSet, HashMap};
use std::fmt;
use std::path::Path;
use std::sync::Arc;
use std::time::{Duration, Instant};

use serde::{Deserialize, Serialize};
use slint::{Timer, TimerMode};
use tokio::sync::{mpsc, oneshot};

use crate::Screen;
use crate::app::{App, post, still};
use crate::store::{Data, mark, now, replace_private};
use crate::sync::key;
use crate::titles::Title;

mod line;

use line::{Asked, Code, Known, Line, Problem};

/// How long after the last look the next one comes by itself.
const EVERY: Duration = Duration::from_secs(15 * 60);
/// How long after a failure it is tried again when something waits to be sent.
const AGAIN: Duration = Duration::from_secs(90);
/// How many changes wait for a connection.
const MOST_WAITING: usize = 2000;
/// An empty answer isn't believed when at least this much was there before.
const DOUBTED: usize = 10;

#[derive(Debug, Clone, Copy, PartialEq, Eq, Hash, Serialize, Deserialize)]
pub enum Service {
    Trakt,
    Simkl,
}

impl Service {
    pub const ALL: [Self; 2] = [Self::Trakt, Self::Simkl];

    pub fn name(self) -> &'static str {
        match self {
            Self::Trakt => "Trakt",
            Self::Simkl => "Simkl",
        }
    }

    /// The keys that this build of the app came with.
    fn own(self) -> Option<Keys> {
        let (id, secret) = match self {
            Self::Trakt => (option_env!("NUVIO_MAX_TRAKT_ID"), option_env!("NUVIO_MAX_TRAKT_SECRET")),
            Self::Simkl => (option_env!("NUVIO_MAX_SIMKL_ID"), Some("")),
        };
        let keys = Keys { id: id?.to_owned(), secret: secret?.to_owned() };
        (!keys.id.is_empty()).then_some(keys)
    }

    /// What the field for the viewer's own keys asks for.
    pub fn asks(self) -> &'static str {
        match self {
            Self::Trakt => "Trakt client ID, a space, and the client secret",
            Self::Simkl => "Simkl client ID",
        }
    }

    fn read_keys(self, typed: &str) -> Result<Keys, &'static str> {
        let mut parts = typed.split(|letter: char| letter.is_whitespace() || ":,;".contains(letter));
        let mut next = || parts.by_ref().find(|part| !part.is_empty()).unwrap_or_default().to_owned();
        let keys = Keys { id: next(), secret: next() };
        let fine = |key: &str| key.len() >= 16 && key.bytes().all(|byte| byte.is_ascii_graphic());
        match self {
            _ if !fine(&keys.id) => Err("That is too short for a client ID"),
            Self::Trakt if !fine(&keys.secret) => Err("Trakt needs the client secret too, after a space"),
            Self::Trakt => Ok(keys),
            Self::Simkl => Ok(Keys { secret: String::new(), ..keys }),
        }
    }
}

/// How an app shows who it is.
#[derive(Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Keys {
    id: String,
    /// Only Trakt has one.
    secret: String,
}

#[derive(Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Tokens {
    access: String,
    refresh: String,
    /// When the access ends, in seconds.
    until: u64,
}

// Nothing of these belongs in a log.
impl fmt::Debug for Keys {
    fn fmt(&self, out: &mut fmt::Formatter) -> fmt::Result {
        out.write_str("Keys")
    }
}

impl fmt::Debug for Tokens {
    fn fmt(&self, out: &mut fmt::Formatter) -> fmt::Result {
        out.write_str("Tokens")
    }
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
pub enum Kind {
    Saved,
    Watched,
}

/// Something the viewer changed here.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct Change {
    kind: Kind,
    on: bool,
    title: Title,
    place: Option<(i64, i64)>,
    when: u64,
    #[serde(default)]
    anime: bool,
}

impl Change {
    fn new(kind: Kind, title: &Title, place: Option<(i64, i64)>, on: bool) -> Self {
        let anime = crate::upscale::is_anime(title);
        // The rest isn't sent.
        let title = Title {
            id: title.id.clone(),
            kind: title.kind.clone(),
            name: title.name.clone(),
            year: title.year.clone(),
            ..Title::default()
        };
        Self { kind, on, title, place, when: now(), anime }
    }

    fn mark(&self) -> String {
        mark(&self.title.id, self.place)
    }

    fn same(&self, other: &Self) -> bool {
        (self.kind, &self.title.id, &self.title.kind, self.place)
            == (other.kind, &other.title.id, &other.title.kind, other.place)
    }
}

/// An account at one of the services. Each Nuvio profile has its own.
#[derive(Debug, Clone, Serialize, Deserialize)]
struct Login {
    service: Service,
    profile: i64,
    tokens: Tokens,
    /// The service's own note of its last change that was read.
    #[serde(default)]
    seen: String,
    /// What was there then.
    #[serde(default)]
    marks: BTreeSet<String>,
    #[serde(default)]
    saved: BTreeSet<String>,
    /// What came into the library from there, so that it leaves again with it.
    #[serde(default)]
    brought: BTreeSet<String>,
    /// Changes that aren't there yet, oldest first.
    #[serde(default)]
    waiting: Vec<Change>,
}

/// What is kept on this device. It has a file of its own, because the one of the app is written all the time.
#[derive(Debug, Default, Serialize, Deserialize)]
#[serde(default)]
struct Kept {
    keys: HashMap<Service, Keys>,
    logins: Vec<Login>,
}

/// What an account has.
#[derive(Debug, Default)]
struct There {
    seen: String,
    /// With when each was watched. 0 when that isn't known.
    marks: BTreeMap<String, u64>,
    saved: Vec<Title>,
    /// Kind and id of what is still saved from before.
    kept: BTreeSet<String>,
    names: Vec<Title>,
}

/// What the row in Settings shows.
#[derive(Debug, Clone, PartialEq)]
pub enum Shown {
    NoKeys,
    SignedOut,
    SignedIn(String),
    /// The service ended it, so it takes another code.
    Ended,
}

struct Told {
    what: &'static str,
    playing: Change,
    percent: f64,
}

enum Order {
    Tell(Box<Told>),
    /// Answers once everything before it was told.
    Finish(oneshot::Sender<()>),
}

/// An account in use.
struct Open {
    line: Arc<Line>,
    orders: mpsc::UnboundedSender<Order>,
    busy: bool,
    last: Option<Instant>,
    problem: Option<Problem>,
}

#[derive(Default)]
pub struct Trackers {
    kept: Kept,
    open: HashMap<(Service, i64), Open>,
    /// The service that the sign-in screen is for.
    pub asking: Option<Service>,
    code: Option<Code>,
    problem: String,
    /// Ends the waiting for an earlier code.
    turn: u64,
    /// The video they know of, and what they were told last.
    told: Option<(String, &'static str)>,
    beat: Timer,
}

/// What the sign-in screen shows.
pub struct SignIn {
    pub title: String,
    pub note: String,
    pub code: String,
    /// Where the code is typed.
    pub page: String,
    /// For the picture that a phone reads.
    pub link: String,
}

impl Login {
    fn new(service: Service, profile: i64, tokens: Tokens) -> Self {
        Self {
            service,
            profile,
            tokens,
            seen: String::new(),
            marks: BTreeSet::new(),
            saved: BTreeSet::new(),
            brought: BTreeSet::new(),
            waiting: Vec::new(),
        }
    }

    fn push(&mut self, change: Change) {
        let known = self.saved.contains(&key(&change.title));
        let watched = |id: &str| self.marks.iter().any(|mark| crate::sync::unmark(mark).0 == id);
        self.waiting.retain(|old| !old.same(&change));
        let useless = match (change.kind, change.on) {
            // Simkl has one list for each title. Taking it off a list, or moving it, would lose what was watched.
            (Kind::Saved, false) => !known,
            (Kind::Saved, true) => known || (self.service == Service::Simkl && watched(&change.title.id)),
            (Kind::Watched, _) => false,
        };
        if !useless && line::ids(self.service, &change.title.id).is_some() {
            self.waiting.push(change);
            let over = self.waiting.len().saturating_sub(MOST_WAITING);
            self.waiting.drain(..over);
        }
    }

    /// Notes changes that the service has now.
    fn sent(&mut self, changes: &[Change]) {
        self.waiting.retain(|change| !changes.contains(change));
        for change in changes {
            let (list, name) = match change.kind {
                Kind::Saved => (&mut self.saved, key(&change.title)),
                Kind::Watched => (&mut self.marks, change.mark()),
            };
            if change.on {
                list.insert(name);
            } else {
                list.remove(&name);
            }
        }
    }

    /// Reads everything again next time, without taking anything away.
    fn start_over(&mut self) {
        self.seen.clear();
        self.marks.clear();
        self.saved.clear();
    }

    /// Brings what is new there into this device, and takes away here what was taken away there.
    ///
    /// `before` is what was there when the reading began. What changed since may be missing in the answer.
    /// Tells whether something is different here now.
    fn merge(&mut self, data: &mut Data, there: There, before: &Known) -> bool {
        let mut changed = false;
        let waits = |kind, name: &str| {
            self.waiting.iter().any(|change| {
                change.kind == kind
                    && match kind {
                        Kind::Saved => key(&change.title) == name,
                        Kind::Watched => change.mark() == name,
                    }
            })
        };
        let first = self.seen.is_empty();
        let believed = |now: usize, before: usize| now > 0 || before < DOUBTED;
        if believed(there.marks.len(), before.marks.len()) {
            let halfway: HashMap<String, u64> =
                data.progress.iter().filter(|row| !row.watched).map(|row| (row.mark(), row.updated)).collect();
            let mut titles = BTreeSet::new();
            for (name, when) in &there.marks {
                titles.insert(crate::sync::unmark(name).0);
                let again = halfway.get(name).is_some_and(|updated| *updated > *when);
                if before.marks.contains(name) || data.marks.contains_key(name) || again || waits(Kind::Watched, name) {
                    continue;
                }
                changed = true;
                data.marks.insert(name.clone(), (*when).max(1));
                if halfway.contains_key(name) {
                    data.progress.iter_mut().filter(|row| row.mark() == *name).for_each(|row| row.watched = true);
                }
            }
            for title in there.names.iter().filter(|title| titles.contains(title.id.as_str())) {
                if data.names.iter().all(|known| known.id != title.id) {
                    data.know(title);
                }
            }
            for name in before.marks.iter().filter(|name| !there.marks.contains_key(*name)) {
                if data.marks.contains_key(name) && !waits(Kind::Watched, name) {
                    changed = true;
                    let (id, place) = crate::sync::unmark(name);
                    data.set_watched(id, place, false);
                }
            }
            self.marks = there.marks.into_keys().collect();
        }
        let mut saved = there.kept;
        saved.extend(there.saved.iter().map(key));
        if believed(saved.len(), before.saved.len()) {
            let mut at = 0;
            for title in &there.saved {
                let name = key(title);
                // The same title can have another number here.
                let here = data.saved.iter().any(|known| {
                    known.kind == title.kind
                        && (known.id == title.id
                            || (known.name == title.name
                                && !title.year.is_empty()
                                && known.year.starts_with(&title.year)))
                });
                if before.saved.contains(&name) || here || waits(Kind::Saved, &name) {
                    continue;
                }
                // What is new comes first, but a whole list at once doesn't push away what is here.
                let place = if first { data.saved.len() } else { at };
                data.saved.insert(place, title.clone());
                self.brought.insert(name);
                changed = true;
                at += 1;
            }
            // Watching a title takes it off their lists. What the viewer saved here stays even so.
            let gone: BTreeSet<String> = self.brought.difference(&saved).cloned().collect();
            if !first && !gone.is_empty() {
                changed = true;
                data.saved.retain(|title| !gone.contains(&key(title)) || waits(Kind::Saved, &key(title)));
                self.brought.retain(|name| !gone.contains(name));
            }
            self.saved = saved;
        }
        self.seen = there.seen;
        changed
    }
}

/// Tells the service what plays, one after the other.
async fn tell(line: Arc<Line>, profile: i64, mut orders: mpsc::UnboundedReceiver<Order>) {
    while let Some(order) = orders.recv().await {
        let mut list = vec![order];
        while let Ok(order) = orders.try_recv() {
            list.push(order);
        }
        let mut list = list.into_iter().peekable();
        while let Some(order) = list.next() {
            let told = match order {
                Order::Tell(told) => told,
                Order::Finish(reply) => {
                    let _ = reply.send(());
                    continue;
                }
            };
            // Only the last one still matters, but a video that was seen to the end always does.
            let old = |next: &Order| matches!(next, Order::Tell(next) if next.playing.same(&told.playing));
            if told.what != "stop" && list.peek().is_some_and(old) {
                continue;
            }
            let answer = line.scrobble(told.what, &told.playing, told.percent).await;
            if told.what == "stop" {
                let service = line.service;
                post(move |app| app.told_watched(service, profile, told.playing, answer.is_ok()));
            }
        }
    }
}

impl App {
    /// At the start of the app.
    pub fn open_trackers(&mut self) {
        let stored = std::fs::read(trackers_file(&self.data_folder)).ok();
        self.trackers.kept = stored.and_then(|bytes| serde_json::from_slice(&bytes).ok()).unwrap_or_default();
        self.trackers.beat.start(TimerMode::Repeated, Duration::from_secs(10), || crate::app::with(App::beat_trackers));
    }

    fn save_trackers(&self) {
        if let Err(error) = replace_private(&trackers_file(&self.data_folder), &self.trackers.kept) {
            eprintln!("Trakt and Simkl can't be saved: {error}");
        }
    }

    fn tracker(&mut self, service: Service) -> Option<&mut Login> {
        let profile = self.account.number();
        self.trackers.kept.logins.iter_mut().find(|login| (login.service, login.profile) == (service, profile))
    }

    fn tracker_keys(&self, service: Service) -> Option<Keys> {
        self.trackers.kept.keys.get(&service).cloned().or_else(|| service.own())
    }

    /// The account of the profile in use, ready to talk to.
    fn open_tracker(&mut self, service: Service) -> Option<&mut Open> {
        let keys = self.tracker_keys(service)?;
        let tokens = self.tracker(service)?.tokens.clone();
        let profile = self.account.number();
        let (client, runtime) = (&self.client, &self.runtime);
        Some(self.trackers.open.entry((service, profile)).or_insert_with(|| {
            let keep = move |tokens| post(move |app| app.keep_tokens(service, profile, tokens));
            let line = Arc::new(Line::new(client.clone(), service, keys, tokens, keep));
            let (orders, taken) = mpsc::unbounded_channel();
            runtime.spawn(tell(line.clone(), profile, taken));
            Open { line, orders, busy: false, last: None, problem: None }
        }))
    }

    fn keep_tokens(&mut self, service: Service, profile: i64, tokens: Tokens) {
        let mut logins = self.trackers.kept.logins.iter_mut();
        if let Some(login) = logins.find(|login| (login.service, login.profile) == (service, profile)) {
            login.tokens = tokens;
            self.save_trackers();
        }
    }

    /// What the rows in Settings show.
    pub fn trackers_shown(&self) -> Vec<(Service, Shown)> {
        let profile = self.account.number();
        let shown = |service| {
            let signed_in =
                self.trackers.kept.logins.iter().any(|login| (login.service, login.profile) == (service, profile));
            if !signed_in {
                return if self.tracker_keys(service).is_some() { Shown::SignedOut } else { Shown::NoKeys };
            }
            let note = match self.trackers.open.get(&(service, profile)) {
                Some(open) if open.busy => "Syncing…".to_owned(),
                Some(Open { problem: Some(Problem::SignedOut), .. }) => return Shown::Ended,
                Some(Open { problem: Some(problem), .. }) => problem.text(service),
                Some(Open { last: Some(last), .. }) => match last.elapsed().as_secs() / 60 {
                    0 => "Synced just now".to_owned(),
                    1 => "Synced a minute ago".to_owned(),
                    minutes => format!("Synced {minutes} minutes ago"),
                },
                _ => "Not synced yet".to_owned(),
            };
            Shown::SignedIn(note)
        };
        Service::ALL.map(|service| (service, shown(service))).into()
    }

    /// Syncs, or signs in when nobody is.
    pub fn use_tracker(&mut self, service: Service) {
        let open = self.trackers.open.get(&(service, self.account.number()));
        let ended = open.is_some_and(|open| open.problem == Some(Problem::SignedOut));
        if self.tracker(service).is_some() && !ended {
            return self.sync_tracker(service, true);
        }
        self.trackers.asking = Some(service);
        self.leave_a_step();
        self.open(Screen::Account);
    }

    /// Keeps the viewer's own keys. Whether they are right shows when signing in.
    pub fn keep_tracker_keys(&mut self, service: Service, typed: &str) -> String {
        if typed.trim().is_empty() {
            self.trackers.kept.keys.remove(&service);
            self.save_trackers();
            return "The key is gone".to_owned();
        }
        match service.read_keys(typed) {
            Ok(keys) => {
                self.trackers.kept.keys.insert(service, keys);
                self.trackers.open.retain(|(known, _), _| *known != service);
                self.save_trackers();
                format!("Now sign in to {} in Settings, under Services", service.name())
            }
            Err(why) => why.to_owned(),
        }
    }

    // Signing in

    pub fn tracker_sign_in(&self) -> Option<SignIn> {
        let service = self.trackers.asking?;
        let code = self.trackers.code.as_ref();
        let note = match code {
            Some(_) => "What you watch here is kept there, and your watchlist and history come here.".to_owned(),
            None => self.trackers.problem.clone(),
        };
        Some(SignIn {
            title: format!("Sign in to {}", service.name()),
            note,
            code: code.map(|code| code.shown.clone()).unwrap_or_default(),
            page: code.map(|code| code.page.clone()).unwrap_or_default(),
            link: code.map(|code| code.link.clone()).unwrap_or_default(),
        })
    }

    /// Whether there is a code to type. `None` when there can't be one without other keys.
    pub fn tracker_sign_in_state(&self) -> Option<bool> {
        self.tracker_keys(self.trackers.asking?)?;
        Some(self.trackers.code.is_some())
    }

    pub fn stop_tracker_sign_in(&mut self) {
        self.trackers.turn += 1;
        (self.trackers.asking, self.trackers.code) = (None, None);
    }

    pub fn start_tracker_sign_in(&mut self) {
        let Some(service) = self.trackers.asking else { return };
        let Some(keys) = self.tracker_keys(service) else { return };
        self.trackers.turn += 1;
        self.trackers.code = None;
        self.trackers.problem = "Getting a code…".into();
        let (turn, client, profile) = (self.trackers.turn, self.client.clone(), self.account.number());
        self.spawn(async move {
            let code = match line::code(&client, service, &keys).await {
                Ok(code) => code,
                Err(problem) => return post(move |app| app.tracker_refused(turn, service, problem)),
            };
            let shown = code.clone();
            post(move |app| {
                if app.trackers.turn == turn {
                    if !app.tv {
                        crate::playback::open_outside(&shown.link);
                    }
                    app.trackers.code = Some(shown);
                    app.show_tracker_sign_in();
                }
            });
            let (began, mut every, mut failed) = (Instant::now(), code.every, 0);
            while began.elapsed() < code.lasts {
                tokio::time::sleep(every).await;
                if !still(move |app| app.trackers.turn == turn).await {
                    return;
                }
                match line::ask(&client, service, &keys, &code).await {
                    Ok(Asked::Waiting) => failed = 0,
                    Ok(Asked::Slower) => every += Duration::from_secs(5),
                    Ok(Asked::Expired) => break,
                    Ok(Asked::SignedIn(tokens)) => {
                        return post(move |app| app.tracker_signed_in(turn, service, profile, tokens));
                    }
                    Err(Problem::Keys) => return post(move |app| app.tracker_refused(turn, service, Problem::Keys)),
                    Err(_) if failed < 4 => failed += 1,
                    Err(problem) => return post(move |app| app.tracker_refused(turn, service, problem)),
                }
            }
            post(move |app| {
                if app.trackers.turn == turn {
                    app.trackers.code = None;
                    app.trackers.problem = "That code is too old now.".into();
                    app.show_tracker_sign_in();
                }
            });
        });
    }

    fn tracker_refused(&mut self, turn: u64, service: Service, problem: Problem) {
        if self.trackers.turn != turn {
            return;
        }
        if problem == Problem::Keys && self.trackers.kept.keys.remove(&service).is_some() {
            // So that the row in Settings asks for another one.
            self.save_trackers();
        }
        self.trackers.code = None;
        self.trackers.problem = problem.text(service);
        self.show_tracker_sign_in();
    }

    fn tracker_signed_in(&mut self, turn: u64, service: Service, profile: i64, tokens: Tokens) {
        if self.trackers.turn != turn {
            return;
        }
        self.stop_tracker_sign_in();
        let logins = &mut self.trackers.kept.logins;
        match logins.iter_mut().find(|login| (login.service, login.profile) == (service, profile)) {
            // What waits is still sent. But it may be another account, so its lists are read as new ones.
            Some(login) => {
                login.tokens = tokens;
                login.start_over();
            }
            None => logins.push(Login::new(service, profile, tokens)),
        }
        self.trackers.open.remove(&(service, profile));
        self.save_trackers();
        if self.screen == Screen::Account {
            self.step_back();
        }
        self.sync_tracker(service, false);
        self.toast(&format!("Signed in to {}. Getting your watchlist and history…", service.name()));
    }

    /// Ends it on this device. What came from there stays here.
    pub fn leave_tracker(&mut self, service: Service) {
        let open = self.open_tracker(service).map(|open| open.line.clone());
        let profile = self.account.number();
        self.trackers.kept.logins.retain(|login| (login.service, login.profile) != (service, profile));
        self.trackers.open.remove(&(service, profile));
        self.save_trackers();
        if let Some(line) = open {
            self.spawn(async move { line.sign_out().await });
        }
        self.toast(&format!("Signed out of {}", service.name()));
    }

    /// After the things of a profile left this device, or another profile came.
    pub fn trackers_start_over(&mut self) {
        let profile = self.account.number();
        let logins = &mut self.trackers.kept.logins;
        if logins.is_empty() {
            return;
        }
        for service in Service::ALL {
            // Someone who signs in to Nuvio later is still the same person.
            if logins.iter().all(|login| (login.service, login.profile) != (service, profile))
                && let Some(login) = logins.iter_mut().find(|login| (login.service, login.profile) == (service, 0))
            {
                login.profile = profile;
                self.trackers.open.remove(&(service, 0));
            }
        }
        logins.iter_mut().for_each(Login::start_over);
        self.trackers.open.values_mut().for_each(|open| open.last = None);
        self.save_trackers();
    }

    // Syncing

    fn beat_trackers(&mut self) {
        if self.screen == Screen::Player || self.trackers.kept.logins.is_empty() {
            return;
        }
        for service in Service::ALL {
            let Some(login) = self.tracker(service) else { continue };
            let waiting = !login.waiting.is_empty();
            let Some(open) = self.open_tracker(service) else { continue };
            let due = match (open.last, open.problem) {
                (None, _) => true,
                (_, Some(Problem::SignedOut)) => false,
                (Some(last), Some(_)) => last.elapsed() > if waiting { AGAIN } else { EVERY },
                (Some(last), None) => waiting || last.elapsed() > EVERY,
            };
            if due {
                self.sync_tracker(service, false);
            }
        }
    }

    /// Sends what waits, and brings what is new. `asked` tells how it went.
    fn sync_tracker(&mut self, service: Service, asked: bool) {
        let Some(login) = self.tracker(service) else { return };
        let (waiting, seen) = (login.waiting.clone(), login.seen.clone());
        let known = Known { marks: login.marks.clone(), saved: login.saved.clone() };
        let profile = login.profile;
        let Some(open) = self.open_tracker(service) else { return };
        if open.busy {
            return;
        }
        open.busy = true;
        let line = open.line.clone();
        self.show_trackers();
        self.spawn(async move {
            let (done, problem) = line.send(&waiting).await;
            let there = match problem {
                Some(problem) => Err(problem),
                None => line.read(&seen, known.clone()).await,
            };
            let sent = waiting[..done].to_vec();
            post(move |app| app.tracker_synced(service, profile, sent, (seen, known), there, asked));
        });
    }

    fn tracker_synced(
        &mut self,
        service: Service,
        profile: i64,
        sent: Vec<Change>,
        (seen, before): (String, Known),
        there: Result<Option<There>, Problem>,
        asked: bool,
    ) {
        if let Some(open) = self.trackers.open.get_mut(&(service, profile)) {
            open.busy = false;
            open.last = Some(Instant::now());
            open.problem = there.as_ref().err().copied();
        }
        let here = profile == self.account.number();
        let mut logins = self.trackers.kept.logins.iter_mut();
        let Some(login) = logins.find(|login| (login.service, login.profile) == (service, profile)) else { return };
        login.sent(&sent);
        let mut text = "Everything is up to date".to_owned();
        match there {
            // Another profile is in use by now, or the lists here were emptied in the meantime.
            Ok(_) if !here || login.seen != seen => {}
            Ok(None) => {}
            Ok(Some(there)) => {
                if login.merge(&mut self.store.data, there, &before) {
                    self.store.save();
                    match self.screen {
                        Screen::Home => self.show_home(),
                        Screen::Library if self.zone != 1 => self.show_library(),
                        _ => {}
                    }
                    if matches!(self.screen, Screen::Home | Screen::Library) {
                        self.show_focus();
                    }
                }
            }
            Err(problem) => text = problem.text(service),
        }
        self.save_trackers();
        self.show_trackers();
        if asked {
            self.toast(&text);
        }
    }

    fn show_trackers(&mut self) {
        if self.screen == Screen::Settings && !self.typing_key {
            self.show_setting_rows();
        }
    }

    // What the viewer does

    /// Passes on that the viewer saved a title, or marked it or some of its episodes as watched.
    pub fn tell_trackers(&mut self, kind: Kind, title: &Title, places: &[Option<(i64, i64)>], on: bool) {
        let mut any = false;
        for service in Service::ALL {
            let Some(login) = self.tracker(service) else { continue };
            for place in places {
                login.push(Change::new(kind, title, *place, on));
            }
            any = true;
        }
        if any {
            self.save_trackers();
        }
    }

    /// While a video plays: tells when it starts, rests and goes on.
    pub fn scrobble(&mut self) {
        if self.trackers.kept.logins.is_empty() || self.is_live() {
            return;
        }
        let Some(playing) = self.playing.as_ref().filter(|playing| playing.started && !playing.finished) else {
            return;
        };
        let what = if playing.state.paused { "pause" } else { "start" };
        let (video, told) = (video_name(playing), &self.trackers.told);
        let known = told.as_ref().is_some_and(|(known, last)| *known == video && *last == what);
        // A video that begins paused isn't news.
        let new = told.as_ref().is_none_or(|(known, _)| *known != video);
        if !known && !(new && what == "pause") {
            self.scrobble_as(what, video);
        }
    }

    /// The video ends or is left.
    pub fn end_scrobble(&mut self) {
        let Some((video, last)) = self.trackers.told.take() else { return };
        let Some(playing) = self.playing.as_ref().filter(|playing| video_name(playing) == video) else { return };
        let seen = playing.state.position / playing.state.duration.max(1.0) * 100.0;
        // They count a video as watched from 80 % on, but this viewer may have chosen another share.
        let enough = seen >= f64::from(self.store.data.settings.watched_at);
        if enough || last != "pause" {
            self.scrobble_as(if enough { "stop" } else { "pause" }, video);
            self.trackers.told = None;
        }
    }

    fn scrobble_as(&mut self, what: &'static str, video: String) {
        let Some(playing) = &self.playing else { return };
        let (state, title) = (&playing.state, &playing.title);
        let place = playing.episode.as_ref().map(|episode| (episode.season, episode.number));
        // Very short videos stand in for ones that are missing.
        let real = state.duration >= 121.0 && title.is_series() == place.is_some();
        if !real || self.store.data.settings.private || title.kind == crate::cloud::KIND {
            return;
        }
        let percent = state.position / state.duration * 100.0;
        let percent = if what == "stop" { percent.max(80.0) } else { percent };
        let playing = Change::new(Kind::Watched, title, place, true);
        self.trackers.told = Some((video, what));
        for service in Service::ALL {
            if line::ids(service, &playing.title.id).is_some()
                && let Some(open) = self.open_tracker(service)
            {
                let _ = open.orders.send(Order::Tell(Box::new(Told { what, playing: playing.clone(), percent })));
            }
        }
    }

    /// After a video that was seen to the end was told. When that failed, it is sent later as a mark.
    fn told_watched(&mut self, service: Service, profile: i64, playing: Change, done: bool) {
        let mut logins = self.trackers.kept.logins.iter_mut();
        let Some(login) = logins.find(|login| (login.service, login.profile) == (service, profile)) else { return };
        if done {
            login.sent(&[playing]);
        } else {
            login.push(playing);
        }
        self.save_trackers();
    }

    /// Answers when everything that was told is there. For when the app closes.
    pub fn trackers_done(&mut self) -> Vec<oneshot::Receiver<()>> {
        let open = self.trackers.open.values();
        open.filter_map(|open| {
            let (reply, done) = oneshot::channel();
            open.orders.send(Order::Finish(reply)).ok().map(|()| done)
        })
        .collect()
    }
}

fn trackers_file(folder: &Path) -> std::path::PathBuf {
    folder.join("trackers.json")
}

fn video_name(playing: &crate::playback::Playing) -> String {
    let place = playing.episode.as_ref().map(|episode| (episode.season, episode.number));
    mark(&playing.title.id, place)
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::store::Progress;

    fn title(id: &str, kind: &str) -> Title {
        Title { id: id.into(), kind: kind.into(), name: format!("Title {id}"), ..Title::default() }
    }

    fn login(service: Service) -> Login {
        Login::new(service, 0, Tokens::default())
    }

    fn there(marks: &[(&str, u64)], saved: &[&str]) -> There {
        There {
            seen: "now".into(),
            marks: marks.iter().map(|(name, when)| ((*name).to_owned(), *when)).collect(),
            saved: saved.iter().map(|id| title(id, "movie")).collect(),
            names: marks.iter().map(|(name, _)| title(crate::sync::unmark(name).0, "series")).collect(),
            ..There::default()
        }
    }

    /// What a sync does with an answer that comes at once.
    fn merge(login: &mut Login, data: &mut Data, there: There) -> bool {
        let before = Known { marks: login.marks.clone(), saved: login.saved.clone() };
        login.merge(data, there, &before)
    }

    #[test]
    fn a_late_answer_undoes_nothing() {
        let (mut data, mut login) = (Data::default(), login(Service::Trakt));
        merge(&mut login, &mut data, there(&[("tt5|1|1", 100)], &[]));
        let before = Known { marks: login.marks.clone(), saved: login.saved.clone() };
        // One is watched and one unmarked, and both arrive there, but the answer is older.
        for (number, on) in [(1, false), (2, true)] {
            data.set_watched("tt5", Some((1, number)), on);
            login.sent(&[Change::new(Kind::Watched, &title("tt5", "series"), Some((1, number)), on)]);
        }
        login.merge(&mut data, there(&[("tt5|1|1", 100)], &[]), &before);
        assert_eq!(data.marks.keys().collect::<Vec<_>>(), ["tt5|1|2"]);
    }

    #[test]
    fn brings_and_takes_away_what_changed_there() {
        let (mut data, mut login) = (Data::default(), login(Service::Trakt));
        data.toggle_saved(&title("tt1", "movie"));
        merge(&mut login, &mut data, there(&[("tt5|1|1", 100), ("tt5|1|2", 200)], &["tt1", "tt2"]));
        assert_eq!(data.marks["tt5|1|2"], 200);
        assert_eq!(data.names.len(), 1);
        assert_eq!(data.saved.iter().map(|title| title.id.as_str()).collect::<Vec<_>>(), ["tt1", "tt2"]);
        assert!(data.continue_watching().is_empty());
        // Gone there: what came from there goes, what was saved here stays.
        assert!(merge(&mut login, &mut data, there(&[("tt5|1|1", 100)], &["tt3"])));
        assert_eq!(data.marks.len(), 1);
        assert_eq!(data.saved.iter().map(|title| title.id.as_str()).collect::<Vec<_>>(), ["tt3", "tt1"]);
        assert!(!merge(&mut login, &mut data, there(&[("tt5|1|1", 100)], &["tt3"])));
    }

    #[test]
    fn a_cleared_history_stays_cleared_and_goes_nowhere() {
        let (mut data, mut login) = (Data::default(), login(Service::Trakt));
        merge(&mut login, &mut data, there(&[("tt5|1|1", 100)], &[]));
        data.marks.clear();
        merge(&mut login, &mut data, there(&[("tt5|1|1", 100), ("tt5|1|2", 300)], &[]));
        assert_eq!(data.marks.keys().collect::<Vec<_>>(), ["tt5|1|2"]);
        assert!(login.waiting.is_empty());
    }

    #[test]
    fn newer_progress_here_wins() {
        let (mut data, mut login) = (Data::default(), login(Service::Trakt));
        for (code, updated) in [("S1 E1", 500), ("S1 E2", 50)] {
            data.progress.push(Progress {
                title: title("tt5", "series"),
                code: code.into(),
                updated,
                ..Progress::default()
            });
        }
        merge(&mut login, &mut data, there(&[("tt5|1|1", 100), ("tt5|1|2", 100)], &[]));
        assert_eq!(data.marks.keys().collect::<Vec<_>>(), ["tt5|1|2"]);
        assert_eq!(data.progress.iter().map(|row| row.watched).collect::<Vec<_>>(), [false, true]);
    }

    #[test]
    fn an_empty_answer_takes_nothing_away() {
        let (mut data, mut login) = (Data::default(), login(Service::Trakt));
        let names: Vec<String> = (1..=12).map(|number| format!("tt5|1|{number}")).collect();
        let marks: Vec<(&str, u64)> = names.iter().map(|name| (name.as_str(), 9)).collect();
        merge(&mut login, &mut data, there(&marks, &[]));
        merge(&mut login, &mut data, there(&[], &[]));
        assert_eq!((data.marks.len(), login.marks.len()), (12, 12));
    }

    #[test]
    fn what_waits_is_not_undone() {
        let (mut data, mut login) = (Data::default(), login(Service::Trakt));
        merge(&mut login, &mut data, there(&[("tt5|1|1", 100)], &["tt2"]));
        data.set_watched("tt5", Some((1, 1)), false);
        login.push(Change::new(Kind::Watched, &title("tt5", "series"), Some((1, 1)), false));
        data.set_watched("tt5", Some((1, 2)), true);
        login.push(Change::new(Kind::Watched, &title("tt5", "series"), Some((1, 2)), true));
        merge(&mut login, &mut data, there(&[("tt5|1|1", 100)], &["tt2"]));
        assert_eq!(data.marks.keys().collect::<Vec<_>>(), ["tt5|1|2"]);
        let sent = login.waiting.clone();
        login.sent(&sent);
        assert!(login.waiting.is_empty());
        assert_eq!(login.marks.iter().collect::<Vec<_>>(), ["tt5|1|2"]);
    }

    #[test]
    fn only_useful_changes_wait() {
        let mut simkl = login(Service::Simkl);
        let film = title("tt1", "movie");
        simkl.push(Change::new(Kind::Saved, &film, None, false));
        assert!(simkl.waiting.is_empty());
        simkl.push(Change::new(Kind::Saved, &film, None, true));
        simkl.push(Change::new(Kind::Saved, &film, None, false));
        assert!(simkl.waiting.is_empty());
        // Moving a watched film to the watchlist would take it out of the history there.
        simkl.marks.insert("tt1".into());
        simkl.push(Change::new(Kind::Saved, &film, None, true));
        assert!(simkl.waiting.is_empty());
        simkl.push(Change::new(Kind::Watched, &title("own:1", "movie"), None, true));
        assert!(simkl.waiting.is_empty());
    }

    #[test]
    fn reads_typed_keys() {
        let (id, secret) = ("a".repeat(64), "b".repeat(64));
        for typed in [format!("{id} {secret}"), format!(" {id}:{secret} "), format!("{id}, {secret}")] {
            assert_eq!(Service::Trakt.read_keys(&typed), Ok(Keys { id: id.clone(), secret: secret.clone() }));
        }
        assert!(Service::Trakt.read_keys(&id).is_err());
        assert!(Service::Simkl.read_keys(&id).is_ok());
        assert!(Service::Simkl.read_keys("short").is_err());
        assert_eq!(format!("{:?}", Service::Simkl.read_keys(&id)), "Ok(Keys)");
    }
}
