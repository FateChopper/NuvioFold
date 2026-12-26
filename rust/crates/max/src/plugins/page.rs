//! Adding plugins, their buttons, and keeping them the same as in the Nuvio account.

use serde_json::{Value, json};

use super::rows::{Field, Kind};
use super::{Kept, Repository, read, try_out, wishes};
use crate::app::{App, post};
use crate::settings::Setting;
use crate::store::now;
use crate::{AddonRow, Screen};

impl App {
    /// Adds a repository that was just read, or renews it.
    pub fn add_plugins(&mut self, repository: Repository) -> String {
        let text = format!("Added {}. Its plugins are in Settings under Plugins", repository.name);
        let url = repository.url.clone();
        let known = &mut self.plugins.kept.repositories;
        match known.iter_mut().find(|known| known.url == url) {
            Some(known) => known.renew(repository),
            None => known.push(repository),
        }
        self.plugins.kept.save_scripts(&url);
        self.plugins_changed();
        self.sync_plugins();
        self.ui(|ui| ui.set_addon_url("".into()));
        text
    }

    /// Saves them, and lets the rest of the app know.
    fn plugins_changed(&mut self) {
        self.plugins.kept.save();
        self.know_plugins();
        match self.screen {
            Screen::Addons => self.show_addon_rows(),
            Screen::Settings if !self.typing_key => self.show_setting_rows(),
            _ => {}
        }
    }

    /// Puts the plugins among the add-ons that are asked for streams.
    pub fn know_plugins(&mut self) {
        self.sources.retain(|source| !super::is_plugin(&source.manifest.transport_url));
        self.sources.extend(self.plugins.kept.sources(&self.store.data.settings.tmdb_key));
    }

    /// Looks for new versions of what wasn't read for some hours.
    pub fn renew_plugins(&mut self) {
        let time = now();
        let due = self.plugins.kept.repositories.iter().filter(|repository| Kept::is_due(repository, time));
        for url in due.map(|repository| repository.url.clone()).collect::<Vec<_>>() {
            let client = self.client.clone();
            self.spawn(async move {
                let new = read(&client, &url).await;
                post(move |app| {
                    let known = &mut app.plugins.kept.repositories;
                    let Some(known) = known.iter_mut().find(|known| known.url == url) else { return };
                    match new {
                        Ok(Some(new)) => {
                            known.renew(new);
                            app.plugins.kept.save_scripts(&url);
                            // The rows can have moved.
                            if app.screen != Screen::Settings {
                                app.plugins.open = None;
                            }
                        }
                        Ok(None) => known.problem = "This link has no plugins any more".into(),
                        Err(error) => known.problem = error.to_string(),
                    }
                    app.plugins_changed();
                });
            });
        }
    }

    pub fn plugin_rows(&self) -> impl Iterator<Item = AddonRow> {
        self.plugins.kept.repositories.iter().map(|repository| {
            let running = repository.plugins.iter().filter(|offer| offer.runs()).count();
            let detail = match repository.plugins.len() {
                0 if repository.problem.is_empty() => "Loading…".to_owned(),
                0 => format!("Not loaded · {}", repository.problem),
                count => format!("{running} of {count} plugins on"),
            };
            AddonRow {
                name: repository.name.as_str().into(),
                detail: detail.into(),
                enabled: repository.enabled,
                ..AddonRow::default()
            }
        })
    }

    /// The buttons of a repository. They stand below the add-ons for music.
    pub fn change_repository(&mut self, at: usize) {
        let known = &mut self.plugins.kept.repositories;
        if at >= known.len() {
            return;
        }
        match self.col {
            0 => known[at].enabled = !known[at].enabled,
            1 if at > 0 => {
                known.swap(at, at - 1);
                self.row -= 1;
            }
            2 if !self.confirm => {
                self.confirm = true;
                return self.toast("Press again to remove these plugins");
            }
            2 => {
                self.confirm = false;
                known.remove(at);
                self.plugins.kept.tidy();
                if self.addon_count() == 0 {
                    (self.zone, self.row, self.col) = (1, 0, 0);
                }
            }
            _ => return,
        }
        self.plugins.open = None;
        self.plugins_changed();
        self.sync_plugins();
        self.addon_moved();
    }

    // In the settings

    pub fn use_plugin_setting(&mut self, setting: Setting) {
        let shown = &mut self.plugins;
        match setting {
            Setting::PluginAdd => {
                self.leave_a_step();
                return self.open(Screen::Addons);
            }
            Setting::PluginsOn => shown.kept.on = !shown.kept.on,
            Setting::PluginsGrouped => shown.kept.grouped = !shown.kept.grouped,
            Setting::Plugin(at) => return self.open_plugin(at),
            Setting::PluginOn => {
                if let Some(offer) = shown.open.and_then(|at| shown.kept.offer_mut(at)) {
                    offer.enabled = !offer.enabled;
                }
            }
            Setting::PluginTry => return self.try_plugin(),
            Setting::PluginField(at) => {
                let Some(field) = shown.fields.get(at).cloned() else { return };
                if matches!(field.kind, Kind::Text { .. }) {
                    return self.ask_for_key(setting);
                }
                let id = shown.opened().map(|offer| offer.id.clone()).unwrap_or_default();
                let Some(next) = field.next(shown.kept.settings.get(&id).unwrap_or(&Value::Null)) else { return };
                return self.set_plugin_field(at, next);
            }
            _ => return,
        }
        self.plugins_changed();
    }

    /// Shows the rows of a plugin under it, or takes them away.
    fn open_plugin(&mut self, at: usize) {
        let shown = &mut self.plugins;
        let was = shown.open.take();
        shown.fields.clear();
        shown.told.clear();
        if was != Some(at) {
            shown.open = Some(at);
            let offer = shown.kept.offers().nth(at).map(|(_, offer)| offer.clone());
            if let Some(offer) = offer.filter(|offer| offer.has_settings) {
                let ready = shown.kept.ready(&offer, &self.store.data.settings.tmdb_key);
                self.spawn(async move {
                    let rows = wishes(ready).await.unwrap_or_default();
                    post(move |app| {
                        if app.plugins.opened().is_some_and(|open| open.id == offer.id) {
                            app.plugins.fields = rows.iter().filter_map(Field::read).collect();
                            if app.screen == Screen::Settings && !app.typing_key {
                                app.show_setting_rows();
                            }
                        }
                    });
                });
            }
        }
        // The one that closed may have stood above it.
        self.show_setting_rows();
        if let Some(row) = self.settings.iter().position(|setting| *setting == Setting::Plugin(at)) {
            self.row = row;
        }
        self.show_setting_rows();
    }

    fn try_plugin(&mut self) {
        let Some(offer) = self.plugins.opened().cloned() else { return };
        let ready = self.plugins.kept.ready(&offer, &self.store.data.settings.tmdb_key);
        self.plugins.told = "Looking…".into();
        self.show_setting_rows();
        self.spawn(async move {
            let found = try_out(ready).await;
            post(move |app| {
                if app.plugins.opened().is_none_or(|open| open.id != offer.id) {
                    return;
                }
                app.plugins.told = match &found {
                    Ok(0) => "Found nothing".into(),
                    Ok(1) => "1 stream".into(),
                    Ok(count) => format!("{count} streams"),
                    Err(_) => "It failed".into(),
                };
                if app.screen == Screen::Settings && !app.typing_key {
                    app.show_setting_rows();
                    if let Err(error) = found {
                        let error: String = error.to_string().chars().take(160).collect();
                        app.toast(&error);
                    }
                }
            });
        });
    }

    pub fn set_plugin_field(&mut self, at: usize, value: Value) {
        let shown = &mut self.plugins;
        let id = shown.opened().map(|offer| offer.id.clone());
        if let (Some(id), Some(field)) = (id, shown.fields.get(at)) {
            let settings = shown.kept.settings.entry(id).or_insert_with(|| json!({}));
            if !settings.is_object() {
                *settings = json!({});
            }
            settings[&field.key] = value;
        }
        self.plugins_changed();
    }

    // The account

    /// Brings the links here and in the account together.
    pub fn sync_plugins(&mut self) {
        let Some((server, account, profile)) = self.plugin_account() else { return };
        self.spawn(async move {
            let query = format!("plugins?select=url,sort_order&profile_id=eq.{profile}&order=sort_order.asc");
            // It is tried again with the next sync.
            let Ok(rows) = server.table(&query).await else { return };
            let links = rows.iter().filter_map(|row| row.get("url")?.as_str());
            let links: Vec<String> = links.filter_map(nuvio_core::addons::normalize_manifest_url).collect();
            post(move |app| {
                // Someone else may be watching by now.
                if app.plugin_account().is_none_or(|(_, now, of)| now != account || of != profile) {
                    return;
                }
                let links_of = |app: &App| -> Vec<String> {
                    app.plugins.kept.repositories.iter().map(|repository| repository.url.clone()).collect()
                };
                let before = links_of(app);
                let news = app.plugins.kept.agree(&account, profile, &links);
                if before != links_of(app) {
                    app.plugins.open = None;
                    app.plugins_changed();
                    app.renew_plugins();
                } else {
                    app.plugins.kept.save();
                }
                if news {
                    let rows = app.plugins.kept.repositories.iter().enumerate().map(|(at, repository)| {
                        json!({ "url": repository.url, "name": repository.name, "enabled": true, "sort_order": at })
                    });
                    let body = json!({ "p_profile_id": profile, "p_plugins": rows.collect::<Vec<_>>() });
                    app.spawn(async move {
                        if server.call("sync_push_plugins", body).await.is_err() {
                            // Then the account doesn't know them yet.
                            post(move |app| {
                                if let Some(agreed) = &mut app.plugins.kept.agreed {
                                    agreed.links = links;
                                    app.plugins.kept.save();
                                }
                            });
                        }
                    });
                }
            });
        });
    }

    /// What is set for them stays when only the profile changes.
    pub fn forget_account_plugins(&mut self, profile_only: bool) {
        self.plugins.kept.forget_account();
        if !profile_only {
            self.plugins.kept.tidy();
        }
        self.plugins.open = None;
        self.plugins_changed();
    }
}
