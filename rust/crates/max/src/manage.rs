//! The screens that change the app: add-ons, settings and the first start.

use std::path::Path;

use slint::Image;

use crate::app::{App, Place, model, post, qr, texts};
use crate::art::Shape;
use crate::live::{self, Playlist};
use crate::portal;
use crate::servers::{self, Server};
use crate::settings::{self, Around, Setting};
use crate::setup::Setup;
use crate::sources;
use crate::{AddonRow, Screen};

/// Stremio's own free add-on with posters, details and lists. It has no streams.
const CINEMETA: &str = match option_env!("NUVIO_MAX_CATALOGS") {
    Some(address) => address,
    None => "https://v3-cinemeta.strem.io/manifest.json",
};

impl App {
    // Add-ons

    pub fn install(&mut self, typed: String, reply: Option<tokio::sync::oneshot::Sender<String>>) {
        self.ui(|ui| ui.set_addon_note("Checking the link…".into()));
        let client = self.client.clone();
        if live::looks_like_playlist(&typed) || portal::is_login(&typed) || Path::new(typed.trim()).is_file() {
            return self.add_playlist(typed, reply);
        }
        if servers::is_sign_in(&typed) {
            return self.add_server(typed, reply);
        }
        if let Some((name, key)) = typed.strip_prefix(crate::debrid::KEY).and_then(|rest| rest.split_once(':')) {
            self.ui(|ui| ui.set_addon_note("".into()));
            let service = crate::debrid::Service::ALL.into_iter().find(|service| service.name() == name);
            let other = if name == "MDBList" { Setting::MdbListKey } else { Setting::TmdbKey };
            return self.try_key(service.map_or(other, Setting::Debrid), key.trim().to_owned(), reply);
        }
        if typed.starts_with(servers::PLEX_SIGN_IN) {
            return self.add_plex(reply);
        }
        self.spawn(async move {
            let result = sources::install(&client, &typed).await;
            post(move |app| {
                let text = match result {
                    Ok(addon) => {
                        let name = sources::enabled(std::slice::from_ref(&addon))
                            .pop()
                            .map_or_else(String::new, |source| source.manifest.name);
                        let addons = &mut app.store.data.addons;
                        let known = addons.iter().position(|known| known.url == addon.url);
                        let text = if known.is_some() { format!("Updated {name}") } else { format!("Added {name}") };
                        match known {
                            Some(index) => addons[index] = addon,
                            None => addons.push(addon),
                        }
                        app.store.save();
                        app.reload_sources();
                        app.ui(|ui| ui.set_addon_url("".into()));
                        if app.screen == Screen::Addons {
                            app.show_addon_rows();
                        }
                        text
                    }
                    Err(error) => format!("Not added. {error}"),
                };
                app.ui(|ui| ui.set_addon_note(text.as_str().into()));
                if let Some(reply) = reply {
                    let _ = reply.send(text);
                }
            });
        });
    }

    /// Signs in to a Jellyfin or Emby server.
    fn add_server(&mut self, link: String, reply: Option<tokio::sync::oneshot::Sender<String>>) {
        let client = self.client.clone();
        self.spawn(async move {
            let result = servers::sign_in(&client, &link).await;
            post(move |app| {
                let text = app.servers_added(result.map(|server| vec![server]));
                if let Some(reply) = reply {
                    let _ = reply.send(text);
                }
            });
        });
    }

    /// Shows a code for plex.tv/link, and adds the account's servers once it was typed there.
    fn add_plex(&mut self, reply: Option<tokio::sync::oneshot::Sender<String>>) {
        let client = self.client.clone();
        self.spawn(async move {
            let code = servers::plex_code(&client).await;
            let text = match &code {
                Ok(code) => {
                    format!("Open plex.tv/link, sign in and type {}. Your servers then come by themselves.", code.code)
                }
                Err(error) => format!("Not added. {error}"),
            };
            let note = text.clone();
            post(move |app| app.ui(|ui| ui.set_addon_note(note.as_str().into())).unwrap_or_default());
            if let Some(reply) = reply {
                let _ = reply.send(text);
            }
            if let Ok(code) = code {
                let result = servers::plex_servers(&client, &code).await;
                post(move |app| {
                    let text = app.servers_added(result);
                    app.toast(&text);
                });
            }
        });
    }

    fn servers_added(&mut self, result: anyhow::Result<Vec<Server>>) -> String {
        let text = match result {
            Ok(new) => {
                let names: Vec<&str> = new.iter().map(|server| server.name.as_str()).collect();
                let text = format!("Added {}", names.join(" and "));
                let data = &mut self.store.data;
                for server in new {
                    // Signing in again replaces what was there.
                    let old =
                        data.servers.iter().position(|old| old.kind == server.kind && old.address == server.address);
                    if let Some(old) = old.map(|at| data.servers.remove(at)) {
                        data.addons.retain(|addon| addon.url != old.url());
                    }
                    data.addons.push(server.addon());
                    data.servers.push(server);
                }
                self.store.save();
                self.reload_sources();
                if self.screen == Screen::Addons {
                    self.show_addon_rows();
                }
                text
            }
            Err(error) => format!("Not added. {error}"),
        };
        self.ui(|ui| ui.set_addon_note(text.as_str().into()));
        text
    }

    /// Adds a TV playlist once it was read, so a wrong link is noticed here.
    fn add_playlist(&mut self, typed: String, reply: Option<tokio::sync::oneshot::Sender<String>>) {
        let typed = typed.trim();
        let web = typed.contains("://") || Path::new(typed).is_file();
        let link = if web { typed.to_owned() } else { format!("http://{typed}") };
        let playlist = Playlist { name: live::name_of(&link), link, enabled: true };
        let client = self.client.clone();
        self.spawn(async move {
            let result = live::load(&client, &playlist).await;
            post(move |app| {
                let text = match result {
                    Ok(list) => {
                        let text = format!("Added {} channels from {}", list.channels.len(), playlist.name);
                        let known = &mut app.store.data.playlists;
                        known.retain(|known| known.link != playlist.link);
                        known.push(playlist);
                        app.playlists_changed();
                        app.ui(|ui| ui.set_addon_url("".into()));
                        if app.screen == Screen::Addons {
                            app.show_addon_rows();
                        }
                        text
                    }
                    Err(error) => format!("Not added. {error}"),
                };
                app.ui(|ui| ui.set_addon_note(text.as_str().into()));
                if let Some(reply) = reply {
                    let _ = reply.send(text);
                }
            });
        });
    }

    /// The buttons of a playlist, which stand below the add-ons.
    pub fn change_playlist(&mut self, at: usize) {
        let playlists = &mut self.store.data.playlists;
        if at >= playlists.len() {
            return;
        }
        match self.col {
            0 => playlists[at].enabled = !playlists[at].enabled,
            1 if at > 0 => {
                playlists.swap(at, at - 1);
                self.row -= 1;
            }
            2 if !self.confirm => {
                self.confirm = true;
                return self.toast("Press again to remove this playlist");
            }
            2 => {
                self.confirm = false;
                playlists.remove(at);
                if playlists.is_empty() && self.store.data.addons.is_empty() {
                    (self.zone, self.row, self.col) = (1, 0, 0);
                }
            }
            _ => return,
        }
        self.playlists_changed();
        self.show_addon_rows();
        self.addon_moved();
    }

    pub fn show_addons(&mut self) {
        self.leave_hero();
        self.scene_of(None, false);
        self.show_addon_rows();
        // With nothing to manage yet, start at the link field.
        self.zone = usize::from(self.store.data.addons.is_empty() && self.store.data.playlists.is_empty());
        self.load_live();
        self.ui(|ui| {
            ui.set_keys(texts(crate::input::LINK_KEYS));
            ui.set_addon_note("".into());
            ui.set_setup_address("Starting…".into());
            ui.set_setup_code("".into());
        });
        let links = self.links.clone();
        self.spawn(async move {
            let setup = Setup::start(links).await;
            post(move |app| match setup {
                Ok(setup) if app.screen == Screen::Addons => {
                    app.ui(|ui| {
                        ui.set_setup_address(setup.address.trim_start_matches("http://").into());
                        ui.set_setup_code(format!("Code {} {}", &setup.code[..3], &setup.code[3..]).into());
                        ui.set_setup_qr(qr(&setup.link()));
                    });
                    app.setup = Some(setup);
                }
                Ok(_) => {}
                Err(error) => {
                    app.ui(|ui| {
                        ui.set_setup_address(error.to_string().into());
                        ui.set_setup_qr(Image::default());
                    });
                }
            });
        });
    }

    pub fn show_addon_rows(&mut self) {
        self.forget_places(|place| matches!(place, Place::Addon(_)));
        let mut rows = Vec::new();
        let mut logos = Vec::new();
        for (index, addon) in self.store.data.addons.iter().enumerate() {
            let mut always = addon.clone();
            always.enabled = true;
            let Some(source) = sources::enabled(&[always]).pop() else {
                // Such as one from the account that couldn't be reached yet.
                let name = addon.url.split('/').nth(2).unwrap_or(&addon.url).into();
                let detail = "It didn't answer. It is tried again later.".into();
                rows.push(AddonRow { name, detail, enabled: addon.enabled, ..AddonRow::default() });
                continue;
            };
            let manifest = source.manifest;
            let gives: Vec<&str> =
                [("catalog", "catalogs"), ("meta", "details"), ("stream", "streams"), ("subtitles", "subtitles")]
                    .into_iter()
                    .filter(|(name, _)| manifest.resources.iter().any(|resource| resource.name == *name))
                    .map(|(_, text)| text)
                    .collect();
            let detail = if gives.is_empty() || servers::is_server(&addon.url) {
                manifest.description.clone()
            } else {
                format!("Brings {}", gives.join(", "))
            };
            if let Some(logo) = manifest.logo_url.filter(|url| url.starts_with("http")) {
                logos.push((index, logo));
            }
            rows.push(AddonRow {
                name: manifest.name.into(),
                detail: detail.into(),
                enabled: addon.enabled,
                ..AddonRow::default()
            });
        }
        for playlist in &self.store.data.playlists {
            let detail = self.channels_in(&playlist.link).unwrap_or_else(|| "TV playlist".into());
            rows.push(AddonRow {
                name: playlist.name.as_str().into(),
                detail: detail.into(),
                enabled: playlist.enabled,
                playlist: true,
                ..AddonRow::default()
            });
        }
        self.row = self.row.min(rows.len().saturating_sub(1));
        self.addon_rows.set_vec(rows);
        for (index, logo) in logos {
            self.picture((logo, Shape::Logo), Place::Addon(index), true);
        }
    }

    // Settings

    /// Runs with everything the rows of Settings depend on.
    pub fn around<T>(&self, action: impl FnOnce(&Around) -> T) -> T {
        let rows = self.home_rows();
        let email = self.account_email();
        action(&Around {
            tv: self.tv,
            account: email.as_deref(),
            profile: &self.profile_name(),
            sync_note: &self.sync_note(),
            friends: &self.friends_summary(),
            home_rows: &rows,
            trakt: self.trakt_name().as_deref(),
            updates: self.updates.row(),
        })
    }

    pub fn show_settings(&mut self) {
        self.leave_hero();
        self.scene_of(None, false);
        // Under the sections, which have the focus first.
        (self.zone, self.row) = (0, self.section);
        self.typing_key = false;
        self.ui(|ui| ui.set_field_title("".into()));
        self.show_section(self.section);
    }

    pub fn show_section(&mut self, section: usize) {
        self.section = section;
        self.setting_scroll = 0;
        self.ui(|ui| ui.set_section(section as i32));
        self.show_setting_rows();
    }

    pub fn show_setting_rows(&mut self) {
        let (list, rows) = self.around(|around| {
            let list = settings::list(self.section, around);
            let rows: Vec<_> = list
                .iter()
                .map(|setting| {
                    let mut row = settings::row(*setting, &self.store.data, around);
                    if self.confirm && self.settings.get(self.row) == Some(setting) && needs_confirming(*setting) {
                        row.value = "Press again".into();
                    }
                    row
                })
                .collect();
            (list, rows)
        });
        self.settings = list;
        let (rows, scroll) = (model(rows), self.setting_scroll as i32);
        self.ui(|ui| {
            ui.set_settings(rows);
            ui.set_setting_scroll(scroll);
        });
    }

    /// Changes or opens the setting with the focus.
    pub fn use_setting(&mut self, forward: bool) {
        let Some(setting) = self.settings.get(self.row).copied() else { return };
        if needs_confirming(setting) && !self.confirm {
            self.confirm = true;
            return;
        }
        self.confirm = false;
        match setting {
            Setting::Account if self.account_email().is_none() => {
                self.leave_a_step();
                return self.open(Screen::Account);
            }
            Setting::Profile => {
                self.leave_a_step();
                return self.open(Screen::Account);
            }
            Setting::SyncNow | Setting::Account => return self.sync_now(true),
            Setting::Friends => return self.open_friends(),
            Setting::Party => return self.open_party(None),
            Setting::SignOut => return self.sign_out(),
            #[cfg(not(target_os = "android"))]
            Setting::BackupSave => return self.save_backup(),
            #[cfg(not(target_os = "android"))]
            Setting::BackupBring => return self.open_backup(),
            Setting::BackupPhone => {
                self.leave_a_step();
                return self.open(Screen::Addons);
            }
            Setting::Theme => {
                self.leave_a_step();
                return self.open(Screen::Themes);
            }
            Setting::TmdbKey | Setting::MdbListKey | Setting::Debrid(_) => return self.ask_for_key(setting),
            Setting::TraktSignIn => return self.use_trakt(),
            Setting::ClearHistory => self.clear_history(),
            Setting::ClearSearches => self.store.data.recent.clear(),
            Setting::ClearPictures => {
                let folder = self.pictures_folder();
                self.runtime.spawn_blocking(move || crate::pictures::clear(&folder));
                self.toast("The saved pictures are gone");
            }
            Setting::Updates => return self.use_updates(),
            Setting::Source => crate::playback::open_outside("https://github.com/FateChopper/NuvioFold"),
            _ => {
                let mut changed = self.store.data.settings.clone();
                self.around(|around| settings::step(setting, &mut changed, forward, around));
                self.store.data.settings = changed;
            }
        }
        self.store.save();
        match setting {
            Setting::ReduceMotion | Setting::Moving | Setting::Clock => {
                let still = self.store.data.settings.reduce_motion;
                self.ui(|ui| ui.set_reduce_motion(still));
                self.live();
            }
            Setting::Rays | Setting::Bounce => self.apply_light(),
            setting if settings::is_own_theme(setting) => {
                // Changing it is choosing it.
                self.store.data.settings.theme = crate::look::OWN.to_owned();
                self.store.save();
                self.wear();
                self.scene_of(None, false);
            }
            Setting::Zoom => self.apply_zoom(),
            Setting::Fullscreen => self.set_fullscreen(self.store.data.settings.fullscreen),
            _ => {}
        }
    }

    fn ask_for_key(&mut self, setting: Setting) {
        let settings = &self.store.data.settings;
        let (key, name) = match setting {
            Setting::Debrid(service) => (service.key(settings), service.name()),
            Setting::MdbListKey => (settings.mdblist_key.as_str(), "MDBList"),
            _ => (settings.tmdb_key.as_str(), "TMDB"),
        };
        // Those keys are long.
        let title = if self.tv {
            format!("{name} key, easier from a phone in Add-ons")
        } else {
            format!("Your {name} API key")
        };
        let key = key.to_owned();
        (self.typing_key, self.key_for, self.capitals) = (true, setting, false);
        (self.zone, self.row, self.col) = if self.tv { (21, 0, 0) } else { (20, 0, 0) };
        self.ui(|ui| {
            ui.set_keys(texts(crate::input::CODE_KEYS));
            ui.set_field_text(key.into());
            ui.set_field_title(title.into());
        });
    }

    pub fn close_field(&mut self, save: bool) {
        self.typing_key = false;
        let text = self.ui(|ui| {
            ui.set_field_title("".into());
            ui.get_field_text()
        });
        let at = self.settings.iter().position(|setting| *setting == self.key_for).unwrap_or(0);
        (self.zone, self.row, self.col) = (1, at, 0);
        if save {
            self.try_key(self.key_for, text.unwrap_or_default().trim().to_owned(), None);
        }
    }

    /// Asks the service whether it knows the key, and keeps it then. An empty key takes the old one away.
    fn try_key(&mut self, setting: Setting, key: String, reply: Option<tokio::sync::oneshot::Sender<String>>) {
        let settings = &self.store.data.settings;
        let known = match setting {
            Setting::Debrid(service) => service.key(settings),
            Setting::MdbListKey => &settings.mdblist_key,
            _ => &settings.tmdb_key,
        };
        let known = key == known;
        if key.is_empty() || known {
            if !known {
                self.keep_key(setting, key);
            }
            if let Some(reply) = reply {
                let _ = reply.send(if known { "That key is in use already" } else { "The key is gone" }.to_owned());
            }
            return;
        }
        self.toast("Checking the key…");
        let client = self.client.clone();
        self.spawn(async move {
            let result = match setting {
                Setting::Debrid(service) => crate::debrid::check(&client, service, &key).await,
                Setting::MdbListKey => crate::mdblist::check(&client, &key).await,
                _ => crate::tmdb::check(&client, &key).await,
            };
            post(move |app| {
                let text = match (result, setting) {
                    (Err(error), _) => error.to_string(),
                    (Ok(()), Setting::Debrid(service)) => {
                        app.keep_key(setting, key);
                        format!("{} is on. Torrents now play through it", service.name())
                    }
                    (Ok(()), Setting::MdbListKey) => {
                        app.keep_key(setting, key);
                        "MDBList is on. Title pages now show more ratings".to_owned()
                    }
                    (Ok(()), _) => {
                        app.keep_key(setting, key);
                        "TMDB is on. Home has more collections now".to_owned()
                    }
                };
                app.toast(&text);
                if let Some(reply) = reply {
                    let _ = reply.send(text);
                }
            });
        });
    }

    fn keep_key(&mut self, setting: Setting, key: String) {
        let settings = &mut self.store.data.settings;
        match setting {
            Setting::Debrid(service) => service.set_key(settings, key),
            Setting::MdbListKey => settings.mdblist_key = key,
            _ => settings.tmdb_key = key,
        }
        self.store.save();
        if matches!(setting, Setting::TmdbKey | Setting::MdbListKey) {
            self.forget_details();
        }
        if self.screen == Screen::Settings {
            self.show_setting_rows();
        }
    }

    // The first start

    pub fn choose_welcome(&mut self) {
        match self.col {
            0 => {
                self.leave_a_step();
                self.open(Screen::Account);
            }
            1 => {
                self.toast("Adding the catalogs…");
                self.install_then_home(CINEMETA.to_owned());
            }
            _ => self.open_root(Screen::Addons),
        }
    }

    fn install_then_home(&mut self, link: String) {
        let (reply, answer) = tokio::sync::oneshot::channel();
        self.install(link, Some(reply));
        self.spawn(async move {
            let text = answer.await.unwrap_or_default();
            post(move |app| {
                app.toast(&text);
                if app.screen == Screen::Welcome && !app.store.data.addons.is_empty() {
                    app.open_root(Screen::Home);
                }
            });
        });
    }
}

fn needs_confirming(setting: Setting) -> bool {
    matches!(setting, Setting::ClearHistory | Setting::SignOut)
}
