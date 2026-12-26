//! The add-ons, media servers and TV playlists: adding them, and the screen that lists them.

use std::path::Path;

use slint::Image;

use crate::app::{App, Place, post, qr, texts};
use crate::art::Shape;
use crate::live::{self, Playlist};
use crate::portal;
use crate::servers::{self, Server};
use crate::settings::Setting;
use crate::setup::Setup;
use crate::sources;
use crate::{AddonRow, Screen};

impl App {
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
            let tracker = crate::trackers::Service::ALL.into_iter().find(|service| service.name() == name);
            let other = match tracker {
                Some(tracker) => Setting::TrackerKey(tracker),
                None if name == "MDBList" => Setting::MdbListKey,
                None => Setting::TmdbKey,
            };
            return self.try_key(service.map_or(other, Setting::Debrid), key.trim().to_owned(), reply);
        }
        if typed.starts_with(servers::PLEX_SIGN_IN) {
            return self.add_plex(reply);
        }
        self.spawn(async move {
            // The two kinds of add-on look alike from outside. One for music says so.
            if let Ok(addon) = crate::music::addons::read(&client, &typed).await {
                return post(move |app| {
                    let text = app.add_music_addon(addon);
                    if let Some(reply) = reply {
                        let _ = reply.send(text);
                    }
                });
            }
            let plugins = crate::plugins::read(&client, &typed).await;
            if let Some(result) = plugins.transpose() {
                return post(move |app| {
                    let text = match result {
                        Ok(repository) => app.add_plugins(repository),
                        Err(error) => format!("Not added. {error}"),
                    };
                    app.ui(|ui| ui.set_addon_note(text.as_str().into()));
                    if let Some(reply) = reply {
                        let _ = reply.send(text);
                    }
                });
            }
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

    /// The button of the add-on or playlist with the focus: on or off, up, or away.
    pub fn change_addon(&mut self) {
        let (addons, playlists) = (self.store.data.addons.len(), self.store.data.playlists.len());
        let music = self.music.kept.addons.len();
        if self.row >= addons + playlists + music {
            return self.change_repository(self.row - addons - playlists - music);
        }
        if self.row >= addons + playlists {
            return self.change_music_addon(self.row - addons - playlists);
        }
        if self.row >= addons {
            return self.change_playlist(self.row - addons);
        }
        let addons = &mut self.store.data.addons;
        match self.col {
            0 => addons[self.row].enabled = !addons[self.row].enabled,
            1 if self.row > 0 => {
                addons.swap(self.row, self.row - 1);
                self.row -= 1;
            }
            2 if !self.confirm => {
                self.confirm = true;
                return self.toast("Press again to remove this add-on");
            }
            2 => {
                self.confirm = false;
                addons.remove(self.row);
                if self.addon_count() == 0 {
                    (self.zone, self.row, self.col) = (1, 0, 0);
                }
            }
            _ => return,
        }
        self.store.save();
        self.reload_sources();
        self.show_addon_rows();
        self.addon_moved();
    }

    /// The buttons of a playlist, which stand below the add-ons.
    fn change_playlist(&mut self, at: usize) {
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
                if self.addon_count() == 0 {
                    (self.zone, self.row, self.col) = (1, 0, 0);
                }
            }
            _ => return,
        }
        self.playlists_changed();
        self.show_addon_rows();
        self.addon_moved();
    }

    fn add_music_addon(&mut self, addon: crate::music::addons::AddOn) -> String {
        let text = format!("Added {}. It is on under Music", addon.name);
        let known = &mut self.music.kept.addons;
        known.retain(|old| old.id != addon.id);
        known.push(addon);
        self.music.kept.save();
        self.ui(|ui| {
            ui.set_addon_url("".into());
            ui.set_addon_note(text.as_str().into());
        });
        if self.screen == Screen::Addons {
            self.show_addon_rows();
        }
        text
    }

    /// The buttons of an add-on for music. They stand below the playlists.
    fn change_music_addon(&mut self, at: usize) {
        let addons = &mut self.music.kept.addons;
        if at >= addons.len() {
            return;
        }
        match self.col {
            0 => addons[at].enabled = !addons[at].enabled,
            1 if at > 0 => {
                // The first one is asked first.
                addons.swap(at, at - 1);
                self.row -= 1;
            }
            2 if !self.confirm => {
                self.confirm = true;
                return self.toast("Press again to remove this add-on");
            }
            2 => {
                self.confirm = false;
                addons.remove(at);
                if self.addon_count() == 0 {
                    (self.zone, self.row, self.col) = (1, 0, 0);
                }
            }
            _ => return,
        }
        self.music.kept.save();
        self.show_addon_rows();
        self.addon_moved();
    }

    /// The rows of the Add-ons screen.
    pub fn addon_count(&self) -> usize {
        self.store.data.addons.len()
            + self.store.data.playlists.len()
            + self.music.kept.addons.len()
            + self.plugins.kept.repositories.len()
    }

    pub fn show_addons(&mut self) {
        self.leave_hero();
        self.scene_of(None, false);
        self.show_addon_rows();
        // With nothing to manage yet, start at the link field.
        self.zone = usize::from(self.addon_count() == 0);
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
                [("catalog", "Catalogs"), ("meta", "Details"), ("stream", "Streams"), ("subtitles", "Subtitles")]
                    .into_iter()
                    .filter(|(name, _)| manifest.resources.iter().any(|resource| resource.name == *name))
                    .map(|(_, text)| text)
                    .collect();
            let detail = if gives.is_empty() || servers::is_server(&addon.url) {
                manifest.description.clone()
            } else {
                gives.join(" · ")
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
        for addon in &self.music.kept.addons {
            let detail =
                if addon.about.is_empty() { if addon.books { "Audiobooks" } else { "Music" } } else { &addon.about };
            let (name, detail) = (addon.name.as_str().into(), detail.into());
            rows.push(AddonRow { name, detail, enabled: addon.enabled, ..AddonRow::default() });
        }
        rows.extend(self.plugin_rows());
        self.row = self.row.min(rows.len().saturating_sub(1));
        self.addon_rows.set_vec(rows);
        for (index, logo) in logos {
            self.picture((logo, Shape::Logo), Place::Addon(index), true);
        }
    }
}
