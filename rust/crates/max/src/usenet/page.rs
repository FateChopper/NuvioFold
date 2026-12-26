//! What the rows about Usenet do.

use nuvio_usenet::{Indexer, Provider};

use super::{Field, INDEXERS, Row};
use crate::Screen;
use crate::app::{App, post};
use crate::settings::Setting;

impl App {
    /// Puts the search among the add-ons that are asked for streams.
    pub fn know_usenet(&mut self) {
        self.sources.retain(|source| !super::is_usenet(&source.manifest.transport_url));
        self.sources.extend(self.usenet.kept.sources());
    }

    fn usenet_changed(&mut self) {
        self.usenet.kept.save();
        self.know_usenet();
        if self.screen == Screen::Settings && !self.typing_key {
            self.show_setting_rows();
        }
    }

    pub fn use_usenet_setting(&mut self, row: Row) {
        let shown = &mut self.usenet;
        match row {
            Row::On => shown.kept.on = !shown.kept.on,
            Row::Server(_) | Row::Indexer(_) => {
                let open = (shown.open != Some(row)).then_some(row);
                return self.open_usenet(open, row);
            }
            Row::AddServer | Row::AddIndexer => {
                let new = if row == Row::AddServer {
                    shown.kept.servers.push(Provider::default());
                    Row::Server(shown.kept.servers.len() - 1)
                } else {
                    shown.kept.indexers.push(Indexer::default());
                    Row::Indexer(shown.kept.indexers.len() - 1)
                };
                self.open_usenet(Some(new), new);
                return self.ask_for_key(Setting::Usenet(Row::Field(Field::Address)));
            }
            Row::Field(Field::Test) => return self.test_usenet(),
            Row::Field(Field::Remove) => {
                let before = match shown.open.take() {
                    Some(Row::Server(at)) if at < shown.kept.servers.len() => {
                        shown.kept.servers.remove(at);
                        Row::Server(at)
                    }
                    Some(Row::Indexer(at)) if at < shown.kept.indexers.len() => {
                        shown.kept.indexers.remove(at);
                        Row::Indexer(at)
                    }
                    _ => return,
                };
                self.usenet_changed();
                return self.open_usenet(None, before);
            }
            Row::Field(field) => {
                shown.told.clear();
                let server = shown.server().map(|server| match field {
                    Field::Use => Some(&mut server.enabled),
                    Field::Backup => Some(&mut server.backup),
                    Field::Encryption => {
                        // The usual port goes with it.
                        server.port = match (server.tls, server.port) {
                            (true, 563) => 119,
                            (false, 119) => 563,
                            (_, port) => port,
                        };
                        Some(&mut server.tls)
                    }
                    _ => None,
                });
                let on = match server {
                    Some(on) => on,
                    None => shown.indexer().filter(|_| field == Field::Use).map(|indexer| &mut indexer.enabled),
                };
                match on {
                    Some(on) => *on = !*on,
                    None => return self.ask_for_key(Setting::Usenet(row)),
                }
            }
        }
        self.usenet_changed();
    }

    /// Shows the rows of one, or takes them away, with the focus on `at`.
    fn open_usenet(&mut self, open: Option<Row>, at: Row) {
        // One that was added and left without an address is no use.
        let kept = &mut self.usenet.kept;
        let unnamed = kept.servers.iter().position(|server| server.host.is_empty() && server.user.is_empty());
        let unnamed_indexer = kept.indexers.iter().position(|indexer| indexer.url.is_empty() && indexer.key.is_empty());
        let (mut open, mut at) = (open, at);
        if let Some(gone) = unnamed.filter(|gone| open != Some(Row::Server(*gone))) {
            kept.servers.remove(gone);
            for row in open.iter_mut().chain([&mut at]) {
                if let Row::Server(place) = row {
                    *place -= usize::from(*place > gone);
                }
            }
        }
        if let Some(gone) = unnamed_indexer.filter(|gone| open != Some(Row::Indexer(*gone))) {
            kept.indexers.remove(gone);
            for row in open.iter_mut().chain([&mut at]) {
                if let Row::Indexer(place) = row {
                    *place -= usize::from(*place > gone);
                }
            }
        }
        self.usenet.open = open;
        self.usenet.told.clear();
        self.show_setting_rows();
        let row = self.settings.iter().position(|setting| *setting == Setting::Usenet(at));
        self.row = row.unwrap_or(self.row).min(self.settings.len().saturating_sub(1));
        self.show_setting_rows();
    }

    pub fn set_usenet_field(&mut self, field: Field, typed: &str) {
        if let Err(problem) = self.usenet.take(field, typed) {
            self.toast(problem);
        }
        self.usenet_changed();
    }

    fn test_usenet(&mut self) {
        let (server, indexer) = (self.usenet.server().cloned(), self.usenet.indexer().cloned());
        self.usenet.told = "Looking…".into();
        self.show_setting_rows();
        let (client, open) = (self.client.clone(), self.usenet.open);
        self.spawn(async move {
            let result = match (&server, &indexer) {
                (Some(server), _) => server.check().await,
                (_, Some(indexer)) => INDEXERS.check(&client, indexer).await,
                _ => return,
            };
            post(move |app| {
                // It may have been changed since.
                let shown = &mut app.usenet;
                if shown.open != open || shown.server().cloned() != server || shown.indexer().cloned() != indexer {
                    return;
                }
                shown.told = if result.is_ok() { "It works" } else { "It failed" }.into();
                if app.screen == Screen::Settings && !app.typing_key {
                    app.show_setting_rows();
                    if let Err(error) = result {
                        app.toast(&error.to_string());
                    }
                }
            });
        });
    }
}
