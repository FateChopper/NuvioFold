//! The rows about Usenet in the settings.

use nuvio_usenet::provider::is_host;
use nuvio_usenet::{Indexer, Provider};

use super::{Kept, is_there};
use crate::SettingRow;
use crate::settings::Setting;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Row {
    On,
    /// Pressing one shows the next rows, which are about it.
    Server(usize),
    AddServer,
    Indexer(usize),
    AddIndexer,
    Field(Field),
}

/// A row about the news server or indexer that is open.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Field {
    Use,
    Address,
    Port,
    Encryption,
    User,
    Password,
    Connections,
    Backup,
    Key,
    Test,
    Remove,
}

const OF_SERVER: [Field; 10] = [
    Field::Use,
    Field::Address,
    Field::User,
    Field::Password,
    Field::Port,
    Field::Encryption,
    Field::Connections,
    Field::Backup,
    Field::Test,
    Field::Remove,
];
const OF_INDEXER: [Field; 5] = [Field::Use, Field::Address, Field::Key, Field::Test, Field::Remove];

/// What is set, and which news server or indexer is open.
#[derive(Debug, Clone, Default)]
pub struct Shown {
    pub kept: Kept,
    /// Only ever `Row::Server` or `Row::Indexer`.
    pub open: Option<Row>,
    /// How the test went.
    pub told: String,
}

impl Shown {
    pub fn server(&mut self) -> Option<&mut Provider> {
        let Some(Row::Server(at)) = self.open else { return None };
        self.kept.servers.get_mut(at)
    }

    pub fn indexer(&mut self) -> Option<&mut Indexer> {
        let Some(Row::Indexer(at)) = self.open else { return None };
        self.kept.indexers.get_mut(at)
    }

    /// What was typed before.
    pub fn typed(&self, field: Field) -> String {
        match self.open {
            Some(Row::Server(at)) => self.kept.servers.get(at).map(|server| match field {
                Field::Address => server.host.clone(),
                Field::Port => server.port.to_string(),
                Field::User => server.user.clone(),
                Field::Password => server.password.clone(),
                Field::Connections => server.connections.to_string(),
                _ => String::new(),
            }),
            Some(Row::Indexer(at)) => self.kept.indexers.get(at).map(|indexer| match field {
                Field::Address => indexer.url.clone(),
                Field::Key => indexer.key.clone(),
                _ => String::new(),
            }),
            _ => None,
        }
        .unwrap_or_default()
    }

    /// Takes what was typed. The error says what is wrong with it.
    pub fn take(&mut self, field: Field, typed: &str) -> Result<(), &'static str> {
        self.told.clear();
        if let Some(indexer) = self.indexer() {
            match field {
                Field::Address if !typed.is_empty() => {
                    let new = Indexer { url: typed.to_owned(), ..Indexer::default() };
                    if new.endpoint().is_none() {
                        return Err("That isn't the link of an indexer");
                    }
                    // Some pages show the link with the key in it.
                    let (url, rest) = typed.split_once('?').unwrap_or((typed, ""));
                    indexer.url = url.to_owned();
                    let key = rest.split('&').find_map(|part| part.strip_prefix("apikey="));
                    if let Some(key) = key.filter(|key| !key.is_empty()) {
                        indexer.key = key.to_owned();
                    }
                }
                Field::Key => indexer.key = typed.to_owned(),
                _ => {}
            }
            return Ok(());
        }
        let Some(server) = self.server() else { return Ok(()) };
        match field {
            Field::Address if !typed.is_empty() => {
                let typed = typed.split_once("://").map_or(typed, |(_, rest)| rest).trim_end_matches('/');
                let (host, port) = match typed.split_once(':') {
                    Some((host, port)) if !port.contains(':') => (host, Some(port)),
                    _ => (typed, None),
                };
                if !is_host(host) {
                    return Err("That isn't the address of a news server");
                }
                server.host = host.to_lowercase();
                if let Some(port) = port.and_then(|port| port.parse().ok()).filter(|port| *port > 0) {
                    server.port = port;
                }
            }
            Field::Port => {
                let port = typed.parse().ok().filter(|port| *port > 0);
                server.port = port.ok_or("It has to be a number from 1 to 65535")?;
            }
            Field::Connections => {
                let count = typed.parse().ok().filter(|count| (1..=100).contains(count));
                server.connections = count.ok_or("It has to be a number from 1 to 100")?;
            }
            Field::User => server.user = typed.to_owned(),
            Field::Password => server.password = typed.to_owned(),
            _ => {}
        }
        Ok(())
    }

    pub fn row(&self, row: Row) -> SettingRow {
        let plain = |title: &str, detail: &str, value: &str| SettingRow {
            title: title.into(),
            detail: detail.into(),
            value: value.into(),
            ..SettingRow::default()
        };
        let toggle = |title: &str, detail: &str, on| SettingRow { toggle: true, on, ..plain(title, detail, "") };
        let state = |ready: bool, on: bool| match () {
            () if self.open == Some(row) => "Close",
            () if on && !ready => "Not finished",
            () if on && self.kept.on => "On",
            () => "Off",
        };
        match row {
            Row::On => {
                let about = match is_there() {
                    true => "Finds releases at your own indexers and plays them from your own news servers",
                    false => "This version comes without the Usenet engine",
                };
                toggle("Use Usenet", about, self.kept.on && is_there())
            }
            Row::AddServer => {
                plain("Add a news server", "Your Usenet provider tells you its address, name and password", "Add")
            }
            Row::AddIndexer => plain("Add an indexer", "Your page there shows its link and your key", "Add"),
            Row::Server(at) => self.kept.servers.get(at).map_or_else(SettingRow::default, |server| {
                let name = if server.host.is_empty() { "New news server" } else { &server.host };
                let about = if server.backup { "News server · Backup" } else { "News server" };
                plain(name, about, state(server.is_ready(), server.enabled))
            }),
            Row::Indexer(at) => self.kept.indexers.get(at).map_or_else(SettingRow::default, |indexer| {
                let name = indexer.label();
                let name = if name.is_empty() { "New indexer" } else { &name };
                plain(name, "Indexer", state(indexer.is_ready(), indexer.enabled))
            }),
            Row::Field(field) => {
                let server = matches!(self.open, Some(Row::Server(_)));
                let typed = self.typed(field);
                let shown = if typed.is_empty() { "Add" } else { &typed };
                let hidden = if typed.is_empty() { "Add" } else { "Saved" };
                match (field, server) {
                    (Field::Use, _) => toggle("Use it", "", self.is_on(field)),
                    (Field::Address, true) => plain("Address", "Such as news.example.com", shown),
                    (Field::Address, false) => plain("Link", "Such as https://indexer.example", shown),
                    (Field::Port, _) => plain("Port", "Mostly 563 with encryption and 119 without", shown),
                    (Field::Encryption, _) => {
                        toggle("Encryption", "Without it others can see your password", self.is_on(field))
                    }
                    (Field::User, _) => plain("User name", "", shown),
                    (Field::Password, _) => plain("Password", "It stays on this device", hidden),
                    (Field::Key, _) => plain("Key", "It stays on this device", hidden),
                    (Field::Connections, _) => plain("Connections", "No more than your provider allows", shown),
                    (Field::Backup, _) => {
                        toggle("Only as a backup", "It gives what the others don't have", self.is_on(field))
                    }
                    (Field::Test, _) => {
                        let value = if self.told.is_empty() { "Test" } else { &self.told };
                        plain("Test it", "Signs in once", value)
                    }
                    (Field::Remove, _) => plain("Remove it", "", "Remove"),
                }
            }
        }
    }

    fn is_on(&self, field: Field) -> bool {
        let server = |at: usize| {
            self.kept.servers.get(at).is_some_and(|server| match field {
                Field::Encryption => server.tls,
                Field::Backup => server.backup,
                _ => server.enabled,
            })
        };
        match self.open {
            Some(Row::Server(at)) => server(at),
            Some(Row::Indexer(at)) => self.kept.indexers.get(at).is_some_and(|indexer| indexer.enabled),
            _ => false,
        }
    }
}

/// The rows of the section. Those about an open one come under it.
pub fn rows(shown: &Shown) -> Vec<Setting> {
    let kept = &shown.kept;
    let mut rows = vec![Row::On];
    let mut add = |row: Row, fields: &[Field]| {
        rows.push(row);
        if shown.open == Some(row) {
            rows.extend(fields.iter().copied().map(Row::Field));
        }
    };
    (0..kept.servers.len()).for_each(|at| add(Row::Server(at), &OF_SERVER));
    add(Row::AddServer, &[]);
    (0..kept.indexers.len()).for_each(|at| add(Row::Indexer(at), &OF_INDEXER));
    add(Row::AddIndexer, &[]);
    rows.into_iter().map(Setting::Usenet).collect()
}
