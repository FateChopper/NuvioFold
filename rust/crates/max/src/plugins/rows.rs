//! The rows about plugins in the settings.

use serde_json::Value;

use super::{Kept, Offer};
use crate::SettingRow;
use crate::settings::Setting;
use crate::titles::text;

/// A row that a plugin asked for.
#[derive(Debug, Clone, PartialEq)]
pub struct Field {
    pub key: String,
    pub label: String,
    about: String,
    pub kind: Kind,
}

#[derive(Debug, Clone, PartialEq)]
pub enum Kind {
    /// Only words.
    Note,
    Text {
        secret: bool,
    },
    Toggle {
        on: bool,
    },
    /// The values with their names, and the first one.
    Select(Vec<(String, String)>, String),
}

impl Field {
    pub fn read(row: &Value) -> Option<Self> {
        let word = |name: &str| text(row, &[name]).unwrap_or_default();
        let on = |name: &str| row.get(name).and_then(Value::as_bool).unwrap_or(false);
        let kind = match row.get("type").and_then(Value::as_str).unwrap_or("info") {
            "text" => Kind::Text { secret: on("isPassword") },
            "toggle" => Kind::Toggle { on: on("defaultValue") },
            "select" => {
                let options = row.get("options").and_then(Value::as_array)?.iter();
                let options: Vec<_> = options
                    .map(|option| {
                        let value = text(option, &["value"]).unwrap_or_default();
                        (value.clone(), text(option, &["label"]).unwrap_or(value))
                    })
                    .collect();
                if options.is_empty() {
                    return None;
                }
                Kind::Select(options, word("defaultValue"))
            }
            _ => Kind::Note,
        };
        let field = Self { key: word("key"), label: word("label"), about: word("description"), kind };
        // A field that can't be stored is no use, and an empty note says nothing.
        (if field.kind == Kind::Note { !field.label.is_empty() } else { !field.key.is_empty() }).then_some(field)
    }

    /// What it is now, among a plugin's settings.
    fn now(&self, settings: &Value) -> Value {
        settings.get(&self.key).cloned().unwrap_or_else(|| match &self.kind {
            Kind::Toggle { on } => (*on).into(),
            Kind::Select(_, first) => first.as_str().into(),
            _ => "".into(),
        })
    }

    /// What pressing it makes of it. Text is asked for instead.
    pub fn next(&self, settings: &Value) -> Option<Value> {
        let now = self.now(settings);
        match &self.kind {
            Kind::Toggle { .. } => Some((!now.as_bool().unwrap_or(false)).into()),
            Kind::Select(options, _) => {
                let at = options.iter().position(|(value, _)| now.as_str() == Some(value));
                Some(options[at.map_or(0, |at| at + 1) % options.len()].0.as_str().into())
            }
            _ => None,
        }
    }

    fn row(&self, settings: &Value) -> SettingRow {
        let now = self.now(settings);
        let typed = now.as_str().unwrap_or_default();
        let value = match &self.kind {
            Kind::Note | Kind::Toggle { .. } => "",
            Kind::Text { .. } if typed.is_empty() => "Add",
            Kind::Text { secret: true } => "On",
            Kind::Text { .. } => typed,
            Kind::Select(options, _) => {
                options.iter().find(|(value, _)| value == typed).map_or("Choose", |(_, label)| label)
            }
        };
        SettingRow {
            title: self.label.as_str().into(),
            detail: self.about.as_str().into(),
            value: value.into(),
            toggle: matches!(self.kind, Kind::Toggle { .. }),
            on: now.as_bool().unwrap_or(false),
            ..SettingRow::default()
        }
    }
}

/// The plugins, and which one's rows are open.
#[derive(Debug, Clone, Default)]
pub struct Shown {
    pub kept: Kept,
    pub open: Option<usize>,
    pub fields: Vec<Field>,
    /// How trying it went.
    pub told: String,
}

impl Shown {
    pub fn opened(&self) -> Option<&Offer> {
        self.kept.offers().nth(self.open?).map(|(_, offer)| offer)
    }

    pub fn typed(&self, at: usize) -> String {
        let settings = self.opened().and_then(|offer| self.kept.settings.get(&offer.id));
        let known = settings.and_then(|settings| settings.get(&self.fields.get(at)?.key)?.as_str());
        known.unwrap_or_default().to_owned()
    }

    pub fn row(&self, setting: Setting) -> SettingRow {
        let row = |title: &str, detail: &str, value: &str| SettingRow {
            title: title.into(),
            detail: detail.into(),
            value: value.into(),
            ..SettingRow::default()
        };
        let toggle = |title: &str, detail: &str, on| SettingRow { toggle: true, on, ..row(title, detail, "") };
        match setting {
            Setting::PluginAdd => {
                row("Add plugins", "Paste the link of a plugin repository in Add-ons, or send it there", "Open Add-ons")
            }
            Setting::PluginsOn => toggle(
                "Use plugins",
                "Small programs by others that look for streams. Add only those of people you trust",
                self.kept.on,
            ),
            Setting::PluginsGrouped => toggle(
                "One entry for each repository",
                "The list of streams then names the repository instead of each plugin",
                self.kept.grouped,
            ),
            Setting::Plugin(at) => {
                let Some((repository, offer)) = self.kept.offers().nth(at) else { return SettingRow::default() };
                let value = match () {
                    () if self.open == Some(at) => "Close",
                    () if !offer.allowed => "Paused",
                    () if offer.enabled && repository.enabled && self.kept.on => "On",
                    () => "Off",
                };
                let about = format!("{} · {}", repository.name, offer.version);
                SettingRow { named: true, ..row(&offer.name, &about, value) }
            }
            Setting::PluginOn => {
                let Some(offer) = self.opened() else { return SettingRow::default() };
                let about = if offer.allowed { &*offer.about } else { "Its repository has paused it" };
                toggle("Use this plugin", about, offer.enabled && offer.allowed)
            }
            Setting::PluginTry => {
                let value = if self.told.is_empty() { "Try" } else { &self.told };
                row("Try it", "Looks for streams of a well-known title", value)
            }
            Setting::PluginField(at) => {
                let empty = Value::Null;
                let settings = self.opened().and_then(|offer| self.kept.settings.get(&offer.id)).unwrap_or(&empty);
                self.fields.get(at).map(|field| field.row(settings)).unwrap_or_default()
            }
            _ => SettingRow::default(),
        }
    }
}

/// The rows of the section. Those of the open plugin come under it.
pub fn rows(shown: &Shown) -> Vec<Setting> {
    let mut rows = vec![Setting::PluginAdd];
    let count = shown.kept.offers().count();
    if count > 0 {
        rows.extend([Setting::PluginsOn, Setting::PluginsGrouped]);
    }
    for at in 0..count {
        rows.push(Setting::Plugin(at));
        if shown.open == Some(at) {
            rows.extend([Setting::PluginOn, Setting::PluginTry]);
            rows.extend((0..shown.fields.len()).map(Setting::PluginField));
        }
    }
    rows
}
