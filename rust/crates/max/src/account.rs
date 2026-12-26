//! The Nuvio account: signing in with a code, choosing who is watching, and keeping both sides the same.

use std::rc::Rc;
use std::sync::Arc;
use std::time::{Duration, Instant};

use slint::{Color, Model, SharedString, Timer, TimerMode, VecModel};

use crate::app::{App, Place, post, qr, texts};
use crate::art::Shape;
use crate::desktop::Pick;
use crate::nuvio::{Asked, Link, Nuvio, Problem, Profile, Session, read_session};
use crate::store::{Progress, now};
use crate::sync::{self, Common, Remote};
use crate::trackers::SignIn;
use crate::{Card, Screen};

mod exchange;

use exchange::{Here, pull, push};

/// How often it looks for changes on other devices, while Home is open.
const EVERY: Duration = Duration::from_secs(300);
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
    /// The addresses of the pictures on them.
    faces: Vec<Option<String>>,
    beat: Timer,
}

/// What waits for the sync before it.
#[derive(Clone, Copy, PartialEq)]
enum After {
    Profile(i64),
    SignOut,
}

/// The address of the profile's picture. Only a safe one, or Nuvio's own.
fn face(profile: &Profile) -> Option<String> {
    let own = format!("{}/storage/", crate::nuvio::SERVER);
    profile.avatar_url.clone().filter(|url| url.starts_with("https://") || url.starts_with(&own))
}

fn initial(name: &str) -> SharedString {
    name.chars().next().map(|letter| letter.to_uppercase().to_string()).unwrap_or_default().into()
}

fn tint(profile: &Profile) -> Color {
    let colour =
        profile.avatar_color_hex.as_deref().and_then(|hex| u32::from_str_radix(hex.strip_prefix('#')?, 16).ok());
    Color::from_argb_encoded(0xff00_0000 | colour.unwrap_or(0x5b_5f_7a))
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
        self.load_profiles();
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

    /// The profile's name and picture beside the menu.
    fn show_profile(&mut self) {
        let signed_in = self.account.signed_in();
        let name = if signed_in { self.profile_name() } else { String::new() };
        let name = if name.is_empty() && signed_in { "Nuvio account".into() } else { name };
        let profile = self.account.profile().filter(|_| signed_in).cloned().unwrap_or_default();
        self.ui(|ui| {
            ui.set_profile_letter(initial(&name));
            ui.set_profile_tint(tint(&profile));
            ui.set_profile_has_art(false);
            ui.set_profile(name.into());
        });
        self.forget_places(|place| matches!(place, Place::Me));
        if let Some(face) = face(&profile) {
            self.picture((face, Shape::Face), Place::Me, true);
        }
    }

    /// The menu under the profile's picture. Signed out it is the way to sign in.
    pub fn open_profile_menu(&mut self, x: f32, y: f32) {
        if !self.account.signed_in() || self.account.session.profile == 0 {
            return self.go_to_account();
        }
        let here = self.account.session.profile;
        let profiles = self.account.session.profiles.iter().enumerate();
        let mut rows: Vec<_> = profiles
            .map(|(at, profile)| (Pick::Profile(at), profile.name.clone(), profile.profile_index == here))
            .collect();
        for (screen, name) in
            [(Screen::Friends, "Friends"), (Screen::Account, "Account and sync"), (Screen::Settings, "Settings")]
        {
            rows.push((Pick::Open(screen), name.to_owned(), false));
        }
        self.show_menu(rows, None, String::new(), x, y);
    }

    pub fn go_to_account(&mut self) {
        self.stop_tracker_sign_in();
        if self.screen != Screen::Account {
            self.leave_a_step();
            self.open(Screen::Account);
        }
    }

    /// From the menu, on any screen.
    pub fn switch_profile(&mut self, index: usize) {
        let Some(profile) = self.account.session.profiles.get(index) else { return };
        if profile.profile_index == self.account.session.profile {
            return;
        }
        if profile.pin_enabled {
            self.go_to_account();
        }
        self.pick_profile(index);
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
        if self.trackers.asking.is_some() {
            self.start_tracker_sign_in();
        } else if self.account.signed_in() {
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
        if let Some(asked) = self.tracker_sign_in() {
            return self.fill_tracker_sign_in(asked);
        }
        let account = &self.account;
        let signed_in = account.signed_in();
        let (title, note) = if !signed_in {
            let note = if account.problem.is_empty() {
                "Your library, add-ons, progress, service keys and Live TV will be the same as on your phone."
                    .to_owned()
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
                    badge: initial(&profile.name),
                    person: true,
                    ..Card::default()
                })
                .collect()
        } else {
            Vec::new()
        };
        let faces: Vec<_> = account.session.profiles.iter().map(face).collect();
        let same = account
            .cards
            .iter()
            .map(|card| (card.title, card.caption))
            .eq(cards.iter().map(|card| (card.title.clone(), card.caption.clone())));
        if !same || account.faces != faces {
            self.forget_places(|place| matches!(place, Place::Profile(_)));
            self.account.cards.set_vec(cards);
            for (index, url) in faces.iter().enumerate().filter(|_| signed_in) {
                if let Some(url) = url.clone() {
                    self.picture((url, Shape::Face), Place::Profile(index), true);
                }
            }
            self.account.faces = faces;
        }
        self.ui(|ui| {
            ui.set_account_title(title.into());
            ui.set_account_note(note.into());
            ui.set_account_code(code.into());
            ui.set_account_page("nuvio.tv/link".into());
            ui.set_account_qr(picture);
            ui.set_account_actions(actions);
        });
    }

    pub fn show_tracker_sign_in(&mut self) {
        self.fill_account();
        self.show_focus();
    }

    /// The same screen for Trakt and Simkl.
    fn fill_tracker_sign_in(&mut self, asked: SignIn) {
        self.forget_places(|place| matches!(place, Place::Profile(_)));
        self.account.cards.set_vec(Vec::new());
        let picture = if asked.link.is_empty() { slint::Image::default() } else { qr(&asked.link) };
        let actions = texts(self.account_actions());
        self.ui(|ui| {
            ui.set_account_title(asked.title.into());
            ui.set_account_note(asked.note.into());
            ui.set_account_code(asked.code.into());
            ui.set_account_page(asked.page.into());
            ui.set_account_qr(picture);
            ui.set_account_actions(actions);
        });
    }

    fn account_actions(&self) -> Vec<&'static str> {
        if self.trackers.asking.is_some() {
            return match self.tracker_sign_in_state() {
                Some(true) => vec!["New code", "Not now"],
                Some(false) => vec!["Try again", "Not now"],
                // Their website didn't know the key, so it needs another one from Settings.
                None => vec!["Not now"],
            };
        }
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
            Some(_) if self.trackers.asking.is_some() => {
                self.start_tracker_sign_in();
                self.fill_account();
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
        self.stop_tracker_sign_in();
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
        let email = self.account.session.email.clone();
        if let Some(common) = self.store.data.synced.clone().filter(|common| common.account != email) {
            sync::forget(&mut self.store.data, &common);
            self.playlists_changed();
            self.reload_sources();
        }
        if self.plugins.kept.is_of_other(&email, None) {
            self.forget_account_plugins(false);
        }
    }

    /// The names and pictures as they are now, as another device may have changed them.
    fn load_profiles(&mut self) {
        let Some(server) = self.account.server.clone().filter(|_| self.account.signed_in()) else { return };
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
        }
        self.playlists_changed();
        self.account.session.profile = profile;
        self.account.last = None;
        if let Some((_, account, of)) = self.plugin_account()
            && self.plugins.kept.is_of_other(&account, Some(of))
        {
            self.forget_account_plugins(true);
        }
        if let Some(server) = self.account.server.clone() {
            self.spawn(async move {
                server.choose(profile).await;
            });
        }
        self.trackers_start_over();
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
        self.forget_account_plugins(false);
        self.account.after = None;
        if let Some(common) = self.store.data.synced.clone() {
            sync::forget(&mut self.store.data, &common);
        }
        self.playlists_changed();
        self.account.session = Session { device: self.account.session.device.clone(), ..Session::default() };
        if let Some(server) = self.account.server.clone() {
            self.spawn(async move { server.sign_out().await });
        }
        (self.account.last, self.account.problem) = (None, String::new());
        self.trackers_start_over();
        self.show_profile();
        self.reload_sources();
        self.open_root(if self.store.data.addons.is_empty() { Screen::Welcome } else { Screen::Home });
        self.toast("Signed out");
    }

    // Syncing

    /// The server, the account and the profile whose plugins these are.
    pub fn plugin_account(&self) -> Option<(Arc<Nuvio>, String, i64)> {
        let session = &self.account.session;
        if !self.account.signed_in() || session.profile == 0 {
            return None;
        }
        let primary = self.account.profile().is_some_and(|profile| profile.uses_primary_plugins);
        let profile = if primary { 1 } else { session.profile };
        Some((self.account.server.clone()?, session.email.clone(), profile))
    }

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
            keys: data.settings.sync_keys,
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
        // It may have been switched off while the account answered.
        remote.keys = remote.keys.filter(|_| self.store.data.settings.sync_keys);
        remote.live = remote.live.filter(|_| self.store.data.settings.sync_keys);
        let keys = sync::keys::agreed(&self.store.data.settings);
        let playlists = self.store.data.playlists.clone();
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
        let new_keys = keys != sync::keys::agreed(&self.store.data.settings);
        if new_keys {
            self.forget_details();
            self.know_plugins();
        }
        let new_playlists = playlists != self.store.data.playlists;
        if new_playlists {
            self.playlists_changed();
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
        }
        if (before != after || new_playlists) && self.screen == Screen::Addons {
            self.show_addon_rows();
        }
        if (before != after || new_keys || shown != shape(&self.store.data)) && self.screen == Screen::Home {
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
        if self.account.after.is_none() {
            self.sync_plugins();
        }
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

/// What Home and the library show of it, to tell whether they have to be drawn again.
fn shape(data: &crate::store::Data) -> (Vec<String>, Vec<(String, u64)>) {
    (
        data.saved.iter().map(sync::key).collect(),
        data.progress.iter().map(|row| (row.video.clone(), row.updated)).collect(),
    )
}
