//! The settings, and the first start.

use crate::Screen;
use crate::app::{App, model, post, texts};
use crate::settings::{self, Around, Setting};
use crate::usenet::{Field, Row};

/// Stremio's own free add-on with posters, details and lists. It has no streams.
const CINEMETA: &str = match option_env!("NUVIO_MAX_CATALOGS") {
    Some(address) => address,
    None => "https://v3-cinemeta.strem.io/manifest.json",
};

impl App {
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
            trackers: &self.trackers_shown(),
            plugins: &self.plugins,
            usenet: &self.usenet,
            updates: self.updates.row(),
            screen: self.screen_colours().describe(self.tv),
            #[cfg(not(target_os = "android"))]
            screen_rate: self.screen_rate(),
            #[cfg(target_os = "android")]
            screen_rate: None,
            own_rate: crate::motion::Smooth::of(&self.store.data.settings).is_own(),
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
            Setting::TrackerKey(_) | Setting::OwnRate => return self.ask_for_key(setting),
            Setting::Tracker(service) => return self.use_tracker(service),
            Setting::TrackerOut(service) => {
                self.leave_tracker(service);
                return self.show_setting_rows();
            }
            Setting::PluginAdd
            | Setting::PluginsOn
            | Setting::PluginsGrouped
            | Setting::Plugin(_)
            | Setting::PluginOn
            | Setting::PluginTry
            | Setting::PluginField(_) => return self.use_plugin_setting(setting),
            Setting::Usenet(row) => return self.use_usenet_setting(row),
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
            Setting::SyncKeys if !self.store.data.settings.sync_keys => {
                // They stay on this device from now on, whoever is watching.
                if let Some(common) = &mut self.store.data.synced {
                    (common.keys, common.live) = (None, None);
                }
                self.store.save();
            }
            Setting::Upscaling => self.look_for_models(),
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
            Setting::AppLanguage => self.apply_language(),
            Setting::RatedPosters => crate::posters::want(self.store.data.settings.rated_posters),
            Setting::Immersive => self.apply_immersion(),
            Setting::Fullscreen => self.set_fullscreen(self.store.data.settings.fullscreen),
            _ => {}
        }
    }

    pub fn ask_for_key(&mut self, setting: Setting) {
        let settings = &self.store.data.settings;
        let (key, name) = match setting {
            Setting::Debrid(service) => (service.key(settings), service.name()),
            Setting::MdbListKey => (settings.mdblist_key.as_str(), "MDBList"),
            // Shown again nowhere, since pressing it with a key signs in instead.
            Setting::TrackerKey(service) => ("", service.name()),
            _ => (settings.tmdb_key.as_str(), "TMDB"),
        };
        // Those keys are long.
        let title = if let Setting::TrackerKey(service) = setting {
            let easier = if self.tv { ". Easier from a phone in Add-ons" } else { "" };
            format!("{}{easier}", service.asks())
        } else if self.tv {
            format!("{name} key, easier from a phone in Add-ons")
        } else {
            format!("Your {name} API key")
        };
        let (key, title) = match setting {
            Setting::OwnRate => (settings.own_rate.to_string(), "Pictures a second, from 30 to 500".to_owned()),
            Setting::PluginField(at) => (
                self.plugins.typed(at),
                self.plugins.fields.get(at).map(|field| field.label.clone()).unwrap_or_default(),
            ),
            Setting::Usenet(Row::Field(field)) => {
                (self.usenet.typed(field), self.usenet.row(Row::Field(field)).title.to_string())
            }
            _ => (key.to_owned(), title),
        };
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
    pub fn try_key(&mut self, setting: Setting, key: String, reply: Option<tokio::sync::oneshot::Sender<String>>) {
        if setting == Setting::OwnRate {
            if crate::motion::type_own(&mut self.store.data.settings, &key) {
                self.store.save();
            } else {
                self.toast("It has to be a number from 30 to 500");
            }
            return self.show_setting_rows();
        }
        if let Setting::PluginField(at) = setting {
            return self.set_plugin_field(at, key.into());
        }
        if let Setting::Usenet(Row::Field(field)) = setting {
            return self.set_usenet_field(field, &key);
        }
        if let Setting::TrackerKey(service) = setting {
            if key.is_empty() && reply.is_none() {
                // Closed without typing one.
                return self.show_setting_rows();
            }
            let text = self.keep_tracker_keys(service, &key);
            if self.screen == Screen::Settings {
                self.show_setting_rows();
            }
            self.toast(&text);
            if let Some(reply) = reply {
                let _ = reply.send(text);
            }
            return;
        }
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
            self.know_plugins();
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
    matches!(
        setting,
        Setting::ClearHistory | Setting::SignOut | Setting::TrackerOut(_) | Setting::Usenet(Row::Field(Field::Remove))
    )
}
