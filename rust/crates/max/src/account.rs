//! The Nuvio account: signing in with a code, choosing who is watching, and keeping both sides the same.

use std::collections::{BTreeMap, BTreeSet, HashSet};
use std::rc::Rc;
use std::sync::Arc;
use std::time::{Duration, Instant};

use reqwest::Client;
use serde_json::{Value, json};
use slint::{Model, Timer, TimerMode, VecModel};
use tokio::sync::Semaphore;

use crate::app::{App, Place, post, qr, texts};
use crate::art::Shape;
use crate::nuvio::{Asked, Link, Nuvio, PAGE, Problem, Profile, Session, read_session};
use crate::sources::{self, Source};
use crate::store::{Addon, Progress, now};
use crate::sync::{self, Common, Remote, RemoteAddon, Send, Sent, Watched};
use crate::titles::{Details, Episode, Title};
use crate::{Card, Screen};

/// How often it looks for changes on other devices, while Home is open.
const EVERY: Duration = Duration::from_secs(300);
/// How many titles from other devices are looked up at once in one sync.
const LOOKED_UP: usize = 40;

#[derive(Default)]
pub struct Account {
    server: Option<Arc<Nuvio>>,
    session: Session,
    link: Option<Link>,
    /// Ends the waiting for an earlier code.
    turn: u64,
    problem: String,
    busy: bool,
    again: bool,
    last: Option<Instant>,
    /// How many changes the last sync had seen.
    saves: u64,
    after: Option<After>,
    /// The profile whose PIN is being typed.
    pin: Option<i64>,
    pub cards: Rc<VecModel<Card>>,
    beat: Timer,
}

/// What waits for the sync before it.
#[derive(Clone, Copy, PartialEq)]
enum After {
    Profile(i64),
    SignOut,
}

impl Account {
    fn signed_in(&self) -> bool {
        !self.session.refresh.is_empty()
    }

    /// The profile's number in the account. 0 while there is none.
    pub fn number(&self) -> i64 {
        self.session.profile
    }

    pub fn profile(&self) -> Option<&Profile> {
        self.session.profiles.iter().find(|profile| profile.profile_index == self.session.profile)
    }
}

impl App {
    /// At the start of the app.
    pub fn open_account(&mut self) {
        self.account.session = read_session(&self.data_folder);
        self.account.server = Some(Arc::new(Nuvio::new(self.client.clone(), &self.data_folder)));
        self.account.saves = self.store.saves.get();
        let cards = self.account.cards.clone();
        self.ui(|ui| ui.set_profiles(cards.into()));
        self.show_profile();
        self.sync_now(false);
        self.account.beat.start(TimerMode::Repeated, Duration::from_secs(8), || crate::app::with(App::beat));
    }

    /// Syncs a moment after something changed here, and now and then for what changed elsewhere.
    fn beat(&mut self) {
        if !self.account.signed_in() || self.screen == Screen::Player || self.account.busy {
            return;
        }
        let changed = self.account.saves != self.store.saves.get();
        let old = self.account.last.is_none_or(|last| last.elapsed() > EVERY);
        if changed || (old && self.screen == Screen::Home) {
            self.sync_now(false);
        }
    }

    pub fn account_email(&self) -> Option<String> {
        self.account.signed_in().then(|| {
            let email = &self.account.session.email;
            if email.is_empty() { "Signed in".into() } else { email.clone() }
        })
    }

    pub fn profile_name(&self) -> String {
        self.account.profile().map(|profile| profile.name.clone()).unwrap_or_default()
    }

    pub fn sync_note(&self) -> String {
        if self.account.busy {
            return "Syncing…".into();
        }
        if !self.account.problem.is_empty() {
            return self.account.problem.clone();
        }
        match self.account.last.map(|last| last.elapsed().as_secs() / 60) {
            None => "Not synced yet".into(),
            Some(0) => "Synced just now".into(),
            Some(1) => "Synced a minute ago".into(),
            Some(minutes) => format!("Synced {minutes} minutes ago"),
        }
    }

    /// The account's server, for watching together.
    pub fn party_server(&self) -> Option<Arc<Nuvio>> {
        self.account.server.clone().filter(|_| self.account.signed_in())
    }

    pub fn trakt_name(&self) -> Option<String> {
        None
    }

    pub fn use_trakt(&mut self) {}

    /// The profile's name in the desktop's sidebar.
    fn show_profile(&self) {
        let name = if self.account.signed_in() { self.profile_name() } else { String::new() };
        let name = if name.is_empty() && self.account.signed_in() { "Nuvio account".into() } else { name };
        self.ui(|ui| ui.set_profile(name.into()));
    }

    pub fn clear_history(&mut self) {
        self.store.data.progress.clear();
        self.store.data.marks.clear();
        self.store.data.names.clear();
    }

    // The screen

    pub fn show_account(&mut self) {
        self.leave_hero();
        self.scene_of(None, false);
        self.account.problem.clear();
        self.close_pin();
        if self.account.signed_in() {
            // The names may have changed on another device.
            self.load_profiles();
            // The profile in use has the focus.
            if let Some(at) = self
                .account
                .session
                .profiles
                .iter()
                .position(|profile| profile.profile_index == self.account.session.profile)
            {
                (self.zone, self.col) = (1, at);
            }
        } else {
            self.start_link();
        }
        self.fill_account();
    }

    fn fill_account(&mut self) {
        if self.screen != Screen::Account {
            return;
        }
        let account = &self.account;
        let signed_in = account.signed_in();
        let (title, note) = if !signed_in {
            let note = if account.problem.is_empty() {
                "Your library, add-ons and progress will be the same as on your phone.".to_owned()
            } else {
                account.problem.clone()
            };
            ("Sign in to Nuvio", note)
        } else if account.session.profile == 0 {
            let note = if account.problem.is_empty() {
                "Everyone has their own library and progress."
            } else {
                &account.problem
            };
            ("Welcome", note.to_owned())
        } else {
            ("Your account", format!("{} · {}", account.session.email, self.sync_note()))
        };
        let (code, page) = account
            .link
            .as_ref()
            .filter(|_| !signed_in)
            .map(|link| (link.shown.clone(), link.page.clone()))
            .unwrap_or_default();
        let picture = if page.is_empty() { slint::Image::default() } else { qr(&page) };
        let actions = texts(self.account_actions());
        let cards: Vec<Card> = if signed_in {
            account
                .session
                .profiles
                .iter()
                .map(|profile| Card {
                    title: profile.name.as_str().into(),
                    caption: if profile.profile_index == account.session.profile {
                        "Watching now".into()
                    } else if profile.pin_enabled {
                        "Has a PIN".into()
                    } else {
                        "".into()
                    },
                    badge: profile
                        .name
                        .chars()
                        .next()
                        .map(|letter| letter.to_uppercase().to_string())
                        .unwrap_or_default()
                        .into(),
                    person: true,
                    ..Card::default()
                })
                .collect()
        } else {
            Vec::new()
        };
        let faces: Vec<_> = account.session.profiles.iter().map(|profile| profile.avatar_url.clone()).collect();
        if !account
            .cards
            .iter()
            .map(|card| (card.title, card.caption))
            .eq(cards.iter().map(|card| (card.title.clone(), card.caption.clone())))
        {
            self.forget_places(|place| matches!(place, Place::Profile(_)));
            account_cards(&self.account.cards, cards);
            for (index, url) in faces.into_iter().enumerate().filter(|_| signed_in) {
                if let Some(url) = url.filter(|url| url.starts_with("https://")) {
                    self.picture((url, Shape::Face), Place::Profile(index), true);
                }
            }
        }
        self.ui(|ui| {
            ui.set_account_title(title.into());
            ui.set_account_note(note.into());
            ui.set_account_code(code.into());
            ui.set_account_qr(picture);
            ui.set_account_actions(actions);
        });
    }

    fn account_actions(&self) -> Vec<&'static str> {
        match (self.account.signed_in(), &self.account.link) {
            (true, _) if self.account.session.profile == 0 => vec!["Sign out"],
            (true, _) => vec!["Sync now", "Sign out"],
            (false, Some(_)) => vec!["New code", "Not now"],
            (false, None) => vec!["Try again", "Not now"],
        }
    }

    /// How many buttons and profiles the screen has.
    pub fn account_parts(&self) -> (usize, usize) {
        (self.account_actions().len(), self.account.cards.row_count())
    }

    pub fn use_account_button(&mut self, index: usize) {
        match self.account_actions().get(index).copied() {
            Some("Sync now") => self.sync_now(true),
            Some("Sign out") => self.sign_out(),
            Some("Not now") => {
                self.stop_signing_in();
                self.step_back();
            }
            Some(_) => {
                self.start_link();
                self.fill_account();
            }
            None => {}
        }
    }

    // Signing in

    fn start_link(&mut self) {
        self.account.turn += 1;
        self.account.link = None;
        self.account.problem = "Getting a code…".into();
        let (turn, Some(server)) = (self.account.turn, self.account.server.clone()) else { return };
        self.spawn(async move {
            let link = match server.link().await {
                Ok(link) => link,
                Err(problem) => return post(move |app| app.link_failed(turn, problem.to_string())),
            };
            let shown = link.clone();
            post(move |app| {
                if app.account.turn == turn {
                    app.account.problem.clear();
                    app.account.link = Some(shown);
                    app.fill_account();
                    app.show_focus();
                }
            });
            let mut failed = 0;
            for _ in 0..120 {
                tokio::time::sleep(link.every).await;
                if !crate::app::still(move |app| app.account.turn == turn).await {
                    return;
                }
                match server.ask(&link).await {
                    Ok(Asked::Waiting) => failed = 0,
                    Ok(Asked::Expired) => break,
                    Ok(Asked::SignedIn) => {
                        let session = match server.profiles().await {
                            Ok(session) => session,
                            Err(_) => server.session().await,
                        };
                        return post(move |app| app.signed_in(session));
                    }
                    Err(_) if failed < 2 => failed += 1,
                    Err(problem) => return post(move |app| app.link_failed(turn, problem.to_string())),
                }
            }
            post(move |app| app.link_failed(turn, "That code is too old now.".into()));
        });
    }

    fn link_failed(&mut self, turn: u64, why: String) {
        if self.account.turn == turn {
            self.account.link = None;
            self.account.problem = why;
            self.fill_account();
            self.show_focus();
        }
    }

    pub fn stop_signing_in(&mut self) {
        self.account.turn += 1;
        self.account.link = None;
    }

    fn signed_in(&mut self, session: Session) {
        self.account.session = session;
        self.account.link = None;
        self.account.turn += 1;
        self.account.problem.clear();
        self.leave_other_account();
        let profiles = &self.account.session.profiles;
        let only = (profiles.len() == 1 && !profiles[0].pin_enabled).then(|| profiles[0].profile_index);
        match only {
            Some(profile) => self.use_profile(profile),
            None => {
                if profiles.is_empty() {
                    self.load_profiles();
                }
                (self.zone, self.row, self.col) = (1, 0, 0);
                self.show_profile();
                self.fill_account();
                self.show_focus();
            }
        }
    }

    /// What belongs to an account used here before isn't mixed into this one.
    fn leave_other_account(&mut self) {
        let email = &self.account.session.email;
        if let Some(common) = self.store.data.synced.clone().filter(|common| common.account != *email) {
            sync::forget(&mut self.store.data, &common);
            self.store.save();
            self.reload_sources();
        }
    }

    fn load_profiles(&mut self) {
        let Some(server) = self.account.server.clone() else { return };
        self.spawn(async move {
            let answer = server.profiles().await;
            post(move |app| match answer {
                Ok(session) => {
                    app.account.session.profiles = session.profiles;
                    app.show_profile();
                    app.fill_account();
                    app.show_focus();
                }
                Err(problem) => app.sync_failed(problem),
            });
        });
    }

    // Profiles

    pub fn pick_profile(&mut self, index: usize) {
        let Some(profile) = self.account.session.profiles.get(index).cloned() else { return };
        if profile.profile_index == self.account.session.profile {
            return self.open_root(Screen::Home);
        }
        if profile.pin_enabled {
            self.account.pin = Some(profile.profile_index);
            self.typing_key = true;
            (self.zone, self.row, self.col) = (21, 0, 0);
            self.ui(|ui| {
                ui.set_field_text("".into());
                ui.set_field_title(format!("PIN for {}", profile.name).into());
            });
            return self.show_focus();
        }
        self.use_profile(profile.profile_index);
    }

    pub fn type_pin(&mut self, key: &str) -> bool {
        let typed = self.ui(|ui| ui.get_field_text().to_string()).unwrap_or_default();
        let next = match key {
            "Del" => typed.chars().take(typed.chars().count().saturating_sub(1)).collect(),
            digit if digit.len() == 1 && digit.as_bytes()[0].is_ascii_digit() && typed.len() < 4 => typed + digit,
            "OK" => typed,
            _ => return false,
        };
        let full = next.len() == 4;
        self.ui(|ui| ui.set_field_text(next.as_str().into()));
        let (Some(profile), Some(server)) = (self.account.pin, self.account.server.clone()) else { return true };
        if !full || key == "Del" {
            return true;
        }
        self.spawn(async move {
            let answer = server.check_pin(profile, &next).await;
            post(move |app| {
                if app.account.pin != Some(profile) {
                    return;
                }
                let why = match answer {
                    Ok(None) => {
                        app.close_pin();
                        return app.use_profile(profile);
                    }
                    Ok(Some(why)) => why,
                    Err(problem) => problem.to_string(),
                };
                app.ui(|ui| {
                    ui.set_field_text("".into());
                    ui.set_field_title(why.into());
                });
            });
        });
        true
    }

    pub fn close_pin(&mut self) {
        self.account.pin = None;
        self.typing_key = false;
        self.ui(|ui| ui.set_field_title("".into()));
        if self.zone == 21 {
            (self.zone, self.row, self.col) = (1, 0, 0);
        }
        self.show_focus();
    }

    /// Changes who is watching. What the one before did is sent to the account first.
    fn use_profile(&mut self, profile: i64) {
        if self.account.session.profile != 0 && self.store.data.synced.is_some() {
            self.account.after = Some(After::Profile(profile));
            self.toast("One moment…");
            return self.sync_now(false);
        }
        self.enter_profile(profile);
    }

    fn enter_profile(&mut self, profile: i64) {
        // Such as after the session ended by itself.
        if let Some(common) = self.store.data.synced.clone().filter(|common| common.profile != profile) {
            sync::forget(&mut self.store.data, &common);
            self.store.save();
        }
        self.account.session.profile = profile;
        self.account.last = None;
        if let Some(server) = self.account.server.clone() {
            self.spawn(async move {
                server.choose(profile).await;
            });
        }
        self.show_profile();
        self.reload_sources();
        self.open_root(Screen::Home);
        let name = self.profile_name();
        self.toast(&format!("Hello {name}. Getting your things…"));
        self.sync_now(false);
    }

    pub fn sign_out(&mut self) {
        self.toast("Signing out…");
        self.account.after = Some(After::SignOut);
        if self.account.session.profile == 0 {
            return self.leave_account();
        }
        self.sync_now(false);
    }

    fn leave_account(&mut self) {
        crate::party::leave(false);
        self.forget_friends();
        self.account.after = None;
        if let Some(common) = self.store.data.synced.clone() {
            sync::forget(&mut self.store.data, &common);
        }
        self.store.save();
        self.account.session = Session { device: self.account.session.device.clone(), ..Session::default() };
        if let Some(server) = self.account.server.clone() {
            self.spawn(async move { server.sign_out().await });
        }
        (self.account.last, self.account.problem) = (None, String::new());
        self.show_profile();
        self.reload_sources();
        self.open_root(if self.store.data.addons.is_empty() { Screen::Welcome } else { Screen::Home });
        self.toast("Signed out");
    }

    // Syncing

    /// Brings this device and the account together. `asked` tells how it went.
    pub fn sync_now(&mut self, asked: bool) {
        if !self.account.signed_in() || self.account.session.profile == 0 {
            return;
        }
        if self.account.busy {
            self.account.again = true;
            return;
        }
        let Some(server) = self.account.server.clone() else { return };
        self.account.busy = true;
        self.show_sync();
        let profile = self.account.session.profile;
        let primary = self.account.profile().is_some_and(|profile| profile.uses_primary_addons);
        let data = &self.store.data;
        let common = data.synced.clone().filter(|common| common.profile == profile).unwrap_or_default();
        let here = Here {
            profile,
            addons_of: if primary { 1 } else { profile },
            addons: data.addons.iter().filter(|addon| !crate::servers::is_server(&addon.url)).cloned().collect(),
            progress: data.progress.iter().map(Progress::mark).collect(),
            titles: data
                .progress
                .iter()
                .map(|row| &row.title)
                .chain(&data.saved)
                .map(|title| (title.id.clone(), title.clone()))
                .collect(),
        };
        let client = self.client.clone();
        self.spawn(async move {
            let first = common == Common::default();
            if first {
                // Not every server version keeps a list of devices.
                let _ = server.register().await;
            }
            let remote = pull(&server, &client, &common, &here).await;
            post(move |app| match remote {
                Ok(remote) => app.pulled(server, common, remote, primary, asked),
                Err(problem) => {
                    app.account.busy = false;
                    app.sync_failed(problem.clone());
                    if asked {
                        app.toast(&problem.to_string());
                    }
                }
            });
        });
    }

    fn pulled(&mut self, server: Arc<Nuvio>, mut common: Common, mut remote: Remote, primary: bool, asked: bool) {
        let profile = self.account.session.profile;
        common.account = self.account.session.email.clone();
        common.profile = profile;
        let before: Vec<_> = self
            .store
            .data
            .addons
            .iter()
            .map(|addon| (addon.url.clone(), addon.enabled, addon.manifest.len()))
            .collect();
        // Media servers stay on this device, so they stand aside while the lists are compared.
        let all = std::mem::take(&mut self.store.data.addons);
        let mut servers = Vec::new();
        for (at, addon) in all.into_iter().enumerate() {
            match crate::servers::is_server(&addon.url) {
                true => servers.push((at, addon)),
                false => self.store.data.addons.push(addon),
            }
        }
        if primary && let Some(addons) = &remote.addons {
            // They belong to the first profile, so this one only reads them.
            self.store.data.addons.retain(|addon| addons.iter().any(|there| there.url == addon.url));
            common.addons =
                Some(self.store.data.addons.iter().map(|addon| (addon.url.clone(), addon.enabled)).collect());
        }
        let shown = shape(&self.store.data);
        let mut send = sync::merge(&mut self.store.data, &common, &remote, now());
        for addon in self.store.data.addons.iter_mut().filter(|addon| addon.manifest.is_empty()) {
            addon.manifest = remote.manifests.remove(&addon.url).unwrap_or_default();
        }
        if primary {
            send.addons = None;
        }
        let next = sync::agreed(&self.store.data, &common, &remote);
        for (at, addon) in servers {
            let at = at.min(self.store.data.addons.len());
            self.store.data.addons.insert(at, addon);
        }
        self.store.save();
        self.account.saves = self.store.saves.get();
        let after: Vec<_> = self
            .store
            .data
            .addons
            .iter()
            .map(|addon| (addon.url.clone(), addon.enabled, addon.manifest.len()))
            .collect();
        if before != after {
            self.reload_sources();
            if self.screen == Screen::Addons {
                self.show_addon_rows();
            }
        }
        if (before != after || shown != shape(&self.store.data)) && self.screen == Screen::Home {
            self.show_home();
            self.show_focus();
        } else if self.screen == Screen::Library && self.zone != 1 {
            self.show_library();
            self.show_focus();
        }
        self.spawn(async move {
            let (sent, problem) = push(&server, profile, send).await;
            post(move |app| {
                app.account.busy = false;
                app.store.data.synced = Some(next.without_failed(&common, sent));
                app.store.save();
                // Saving that isn't a change of its own.
                app.account.saves += 1;
                match problem {
                    Some(problem) => app.sync_failed(problem),
                    None => app.synced(asked),
                }
            });
        });
    }

    fn synced(&mut self, asked: bool) {
        self.account.last = Some(Instant::now());
        self.account.problem.clear();
        self.show_sync();
        match self.account.after.take() {
            Some(After::SignOut) => return self.leave_account(),
            Some(After::Profile(profile)) => {
                if let Some(common) = self.store.data.synced.clone() {
                    sync::forget(&mut self.store.data, &common);
                }
                return self.enter_profile(profile);
            }
            None => {}
        }
        if asked {
            self.toast("Everything is up to date");
        }
        if std::mem::take(&mut self.account.again) {
            self.sync_now(false);
        }
    }

    fn sync_failed(&mut self, problem: Problem) {
        self.account.last = Some(Instant::now());
        self.account.problem = problem.to_string();
        self.account.again = false;
        if problem == Problem::SignedOut {
            self.account.session.refresh.clear();
            self.account.session.profile = 0;
            self.show_profile();
        }
        match self.account.after.take() {
            // What the account doesn't have yet stays on this device.
            Some(After::SignOut) => return self.leave_account(),
            Some(After::Profile(_)) => self.toast("Can't change the profile without the Nuvio server. Try again later"),
            None => {}
        }
        self.show_sync();
    }

    fn show_sync(&mut self) {
        match self.screen {
            Screen::Account => self.fill_account(),
            Screen::Settings if !self.typing_key => self.show_setting_rows(),
            _ => {}
        }
    }
}

fn account_cards(model: &VecModel<Card>, cards: Vec<Card>) {
    model.set_vec(cards);
}

/// What Home and the library show of it, to tell whether they have to be drawn again.
fn shape(data: &crate::store::Data) -> (Vec<String>, Vec<(String, u64)>) {
    (
        data.saved.iter().map(sync::key).collect(),
        data.progress.iter().map(|row| (row.video.clone(), row.updated)).collect(),
    )
}

/// What this device has, for deciding what to look up.
struct Here {
    profile: i64,
    /// The profile whose add-ons it uses.
    addons_of: i64,
    addons: Vec<Addon>,
    progress: HashSet<String>,
    titles: BTreeMap<String, Title>,
}

fn word(value: &Value, name: &str) -> String {
    value.get(name).and_then(Value::as_str).unwrap_or_default().to_owned()
}

fn number(value: &Value, name: &str) -> Option<i64> {
    let value = value.get(name)?;
    value.as_i64().or_else(|| value.as_f64().map(|number| number as i64)).or_else(|| value.as_str()?.parse().ok())
}

fn place(value: &Value) -> Option<(i64, i64)> {
    Some((number(value, "season")?, number(value, "episode")?))
}

fn rows(answer: Value) -> Vec<Value> {
    if let Value::Array(rows) = answer { rows } else { Vec::new() }
}

/// Reads what changed in the account. Lists with the cursor of last time are left out.
async fn pull(server: &Nuvio, client: &Client, common: &Common, here: &Here) -> Result<Remote, Problem> {
    let profile = here.profile;
    let mut remote = Remote::default();

    // Add-ons come first, because they know the titles in the other lists.
    let query =
        format!("addons?select=url,name,enabled,sort_order&profile_id=eq.{}&order=sort_order.asc", here.addons_of);
    match server.table(&query).await {
        Ok(rows) => {
            let addon = |row: &Value| {
                let url = nuvio_core::addons::normalize_manifest_url(&word(row, "url"))?;
                Some(RemoteAddon {
                    url,
                    name: word(row, "name"),
                    enabled: row.get("enabled").and_then(Value::as_bool).unwrap_or(true),
                })
            };
            let mut seen = BTreeSet::new();
            remote.addons =
                Some(rows.iter().filter_map(addon).filter(|addon| seen.insert(addon.url.clone())).collect());
        }
        Err(Problem::Refused(_)) => {}
        Err(problem) => return Err(problem),
    }
    let known: BTreeSet<String> = here
        .addons
        .iter()
        .filter(|addon| !addon.manifest.is_empty())
        .filter_map(|addon| nuvio_core::addons::normalize_manifest_url(&addon.url))
        .collect();
    let empty = here.addons.iter().map(|addon| addon.url.clone());
    let missing: BTreeSet<String> = remote
        .addons
        .iter()
        .flatten()
        .map(|addon| addon.url.clone())
        .chain(empty)
        .filter(|url| !known.contains(url))
        .collect();
    let mut asked = tokio::task::JoinSet::new();
    for url in missing {
        let client = client.clone();
        asked.spawn(async move { (url.clone(), sources::install(&client, &url).await) });
    }
    while let Some(Ok((url, addon))) = asked.join_next().await {
        if let Ok(addon) = addon {
            remote.manifests.insert(url, addon.manifest);
        }
    }

    remote.library_cursor = server.cursor("sync_get_library_delta_cursor", profile).await?;
    if remote.library_cursor.is_none() || remote.library_cursor != common.library_cursor {
        let mut list = Vec::new();
        loop {
            let body = json!({ "p_profile_id": profile, "p_limit": PAGE, "p_offset": list.len() });
            let page = rows(server.call("sync_pull_library", body).await?);
            let count = page.len();
            list.extend(page);
            if count < PAGE {
                break;
            }
        }
        list.sort_by_key(|item| std::cmp::Reverse(number(item, "added_at").unwrap_or(0)));
        remote.library = Some(list.iter().map(library_title).filter(|title| !title.id.is_empty()).collect());
    }

    remote.marks_cursor = server.cursor("sync_get_watched_items_delta_cursor", profile).await?;
    if remote.marks_cursor.is_none() || remote.marks_cursor != common.marks_cursor {
        let mut marks = BTreeMap::new();
        let mut names = BTreeMap::new();
        for page in 1.. {
            let body = json!({ "p_profile_id": profile, "p_page": page, "p_page_size": PAGE });
            let list = rows(server.call("sync_pull_watched_items", body).await?);
            let count = list.len();
            for item in list {
                let id = word(&item, "content_id");
                if !id.is_empty() {
                    let when = sync::seconds(number(&item, "watched_at").unwrap_or(0));
                    marks.insert(crate::store::mark(&id, place(&item)), when);
                    let poster =
                        id.starts_with("tt").then(|| format!("https://images.metahub.space/poster/medium/{id}/img"));
                    let kind = word(&item, "content_type");
                    let title = Title { id: id.clone(), kind, name: word(&item, "title"), poster, ..Title::default() };
                    if !title.name.is_empty() {
                        names.insert(id, title);
                    }
                }
            }
            if count < PAGE {
                break;
            }
        }
        remote.marks = Some(marks);
        remote.names = names.into_values().collect();
    }

    remote.progress_cursor = server.cursor("sync_get_watch_progress_delta_cursor", profile).await?;
    if remote.progress_cursor.is_none() || remote.progress_cursor != common.progress_cursor {
        let list =
            rows(server.call("sync_pull_watch_progress", json!({ "p_profile_id": profile, "p_limit": PAGE })).await?);
        remote.progress_whole = list.len() < PAGE;
        let entry = |item: &Value| {
            let (position, duration) =
                (number(item, "position")? as f64 / 1000.0, number(item, "duration")? as f64 / 1000.0);
            Some(Watched {
                id: Some(word(item, "content_id")).filter(|id| !id.is_empty())?,
                kind: word(item, "content_type"),
                video: word(item, "video_id"),
                place: place(item),
                position,
                duration,
                updated: sync::seconds(number(item, "last_watched")?),
                ..Watched::default()
            })
        };
        let mut list: Vec<Watched> = list.iter().filter_map(entry).collect();
        if !look_up(client, here, &mut list, &remote.addons, &remote.manifests).await {
            // The ones that are missing get another try next time.
            remote.progress_cursor = None;
        }
        remote.progress = Some(list);
    }
    Ok(remote)
}

fn library_title(item: &Value) -> Title {
    let link = |name: &str| Some(word(item, name)).filter(|url| url.starts_with("http"));
    let genres = item.get("genres").and_then(Value::as_array).into_iter().flatten();
    let rating = item.get("imdb_rating").and_then(Value::as_f64).filter(|rating| *rating > 0.0);
    Title {
        id: word(item, "content_id"),
        kind: word(item, "content_type"),
        name: word(item, "name"),
        poster: link("poster"),
        backdrop: link("background"),
        logo: link("logo"),
        overview: word(item, "description"),
        year: word(item, "release_info"),
        rating: rating.map(|rating| format!("{rating:.1}")).unwrap_or_default(),
        runtime: String::new(),
        genres: genres.filter_map(Value::as_str).map(str::to_owned).collect(),
    }
}

/// The account keeps only ids of what was watched. This finds the names and pictures of the newest ones.
/// False when some couldn't be found.
async fn look_up(
    client: &Client,
    here: &Here,
    list: &mut [Watched],
    addons: &Option<Vec<RemoteAddon>>,
    manifests: &BTreeMap<String, String>,
) -> bool {
    let mut newest: Vec<(u64, String, String)> = Vec::new();
    list.sort_by_key(|entry| std::cmp::Reverse(entry.updated));
    for entry in list.iter() {
        if !newest.iter().any(|(_, id, _)| *id == entry.id) {
            newest.push((entry.updated, entry.id.clone(), entry.kind.clone()));
        }
    }
    let on = |url: &str| addons.iter().flatten().find(|addon| addon.url == url).is_some_and(|addon| addon.enabled);
    let new = manifests.iter().filter(|(url, _)| on(url)).map(|(url, manifest)| Addon {
        url: url.clone(),
        manifest: manifest.clone(),
        enabled: true,
    });
    let addons: Vec<Addon> = here.addons.iter().cloned().chain(new).collect();
    let sources: Arc<Vec<Source>> = Arc::new(sources::enabled(&addons));
    let gate = Arc::new(Semaphore::new(6));
    let mut asked = tokio::task::JoinSet::new();
    for (_, id, kind) in newest.into_iter().take(LOOKED_UP) {
        // A film that is here already needs no names. The next episode of a series does.
        if kind != "series"
            && list.iter().filter(|entry| entry.id == id).all(|entry| here.progress.contains(&entry.mark()))
        {
            continue;
        }
        let title = here.titles.get(&id).cloned().unwrap_or_else(|| Title { id, kind, ..Title::default() });
        let (client, sources, gate) = (client.clone(), sources.clone(), gate.clone());
        asked.spawn(async move {
            let _one = gate.acquire().await;
            let details = sources::details(&client, &sources, &title).await;
            (title, details)
        });
    }
    let mut all = true;
    let today = chrono::Local::now().format("%Y-%m-%d").to_string();
    while let Some(answer) = asked.join_next().await {
        let Ok((title, details)) = answer else { continue };
        let details = match details {
            Some(details) => details,
            // Known here by name at least.
            None if !title.name.is_empty() => Details { title, ..Details::default() },
            None => {
                all = false;
                continue;
            }
        };
        let id = details.title.id.clone();
        for entry in list.iter_mut().filter(|entry| entry.id == id) {
            fill(entry, &details, &today);
        }
    }
    all
}

fn fill(entry: &mut Watched, details: &Details, today: &str) {
    let row = |episode: Option<&Episode>, video: String| Progress {
        title: details.title.clone(),
        video,
        code: episode.map(Episode::code).unwrap_or_default(),
        episode: episode.map(|episode| episode.name.clone()).unwrap_or_default(),
        still: episode.and_then(|episode| episode.still.clone()),
        ..Progress::default()
    };
    let Some((season, number)) = entry.place else {
        entry.row = Some(row(None, if entry.video.is_empty() { entry.id.clone() } else { entry.video.clone() }));
        return;
    };
    let known = details.episodes.iter().find(|episode| (episode.season, episode.number) == (season, number));
    let plain = Episode { season, number, id: entry.video.clone(), ..Episode::default() };
    entry.row = Some(row(
        Some(known.unwrap_or(&plain)),
        known.map_or_else(|| entry.video.clone(), |episode| episode.id.clone()),
    ));
    if entry.duration > 0.0 && entry.position / entry.duration >= 0.9 {
        let next = known.and_then(|episode| details.after(&episode.id)).filter(|next| !next.is_coming(today));
        entry.next = next.map(|next| row(Some(next), next.id.clone()));
    }
}

/// Sends what the account doesn't have. Tells which lists arrived, and the first problem.
async fn push(server: &Nuvio, profile: i64, send: Send) -> (Sent, Option<Problem>) {
    let mut problem = None;
    let mut sent = Sent { library: true, progress: true, marks: true, addons: true };
    let mut arrived = |answer: Result<Value, Problem>| match answer {
        Ok(_) => true,
        Err(why) => {
            problem.get_or_insert(why);
            false
        }
    };
    let pieces = |list: Vec<Value>| list.chunks(200).map(<[Value]>::to_vec).collect::<Vec<_>>();
    for items in pieces(send.library) {
        sent.library &= arrived(
            server.change_there("sync_push_library_items", json!({ "p_profile_id": profile, "p_items": items })).await,
        );
    }
    for keys in pieces(send.library_gone) {
        sent.library &= arrived(
            server.change_there("sync_delete_library_items", json!({ "p_profile_id": profile, "p_keys": keys })).await,
        );
    }
    for entries in pieces(send.progress) {
        sent.progress &= arrived(
            server
                .change_there("sync_push_watch_progress", json!({ "p_profile_id": profile, "p_entries": entries }))
                .await,
        );
    }
    for keys in send.progress_gone.chunks(200) {
        sent.progress &= arrived(
            server.change_there("sync_delete_watch_progress", json!({ "p_profile_id": profile, "p_keys": keys })).await,
        );
    }
    for items in pieces(send.marks) {
        sent.marks &= arrived(
            server.change_there("sync_push_watched_items", json!({ "p_profile_id": profile, "p_items": items })).await,
        );
    }
    for keys in pieces(send.marks_gone) {
        sent.marks &= arrived(
            server.change_there("sync_delete_watched_items", json!({ "p_profile_id": profile, "p_keys": keys })).await,
        );
    }
    if let Some(addons) = send.addons {
        sent.addons = arrived(
            server.change_there("sync_push_addons", json!({ "p_profile_id": profile, "p_addons": addons })).await,
        );
    }
    (sent, problem)
}
