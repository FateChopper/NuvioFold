//! AI search: the viewer describes what to watch, and a language model on this computer finds titles. Only on
//! computers. A TV doesn't have the memory for it, and phones have it in their own app.

mod model;
mod titles;

use std::collections::BTreeMap;
use std::path::Path;
use std::sync::{Arc, Mutex, PoisonError};
use std::time::Duration;

use anyhow::Result;
use reqwest::Client;
use tokio::sync::{Semaphore, mpsc};
use tokio::task::{AbortHandle, JoinSet};

use crate::Screen;
use crate::app::{App, post, texts};
use crate::home::Item;
use crate::input::Press;
use crate::sources::{self, CatalogRequest};
use crate::titles::Title;
use titles::{Found, Lines};

/// What the screen calls the buttons of the page, and the one that opens and closes it.
pub const BUTTONS: usize = 5;
pub const SWITCH: usize = 6;
const AT_ONCE: usize = 4;
const PATIENCE: Duration = Duration::from_secs(10);

const EXAMPLES: [&str; 4] = [
    "Something cosy for a rainy evening",
    "Man relives the same day",
    "Clever heists with a twist",
    "Funny series with short episodes",
];
const REMOVE: &str = "Remove the AI from this computer";
const SURE: &str = "Remove it now and free 3.3 GB";
const DOWNLOAD: &str = "Download";
const STOP: &str = "Stop the download";
const AGAIN: &str = "Try again";

const NOT_TURNED_ON: &str =
    "It runs on this computer, so there is no account and what you ask stays private. It needs one download of 3.3 GB.";
const INTRO: &str = "Describe a mood, a plot or a scene you half remember, then press Enter. A small AI on this computer finds titles, also among the newest in your add-ons. It can be wrong, and may need a minute or two.";
const NOTICE: &str = "Found by the AI on this computer, which can be wrong. What you ask stays here.";
const CANT_ANSWER: &str = "The AI couldn't answer. Try again in a moment.";
const NO_IDEAS: &str = "The AI found no titles for this. Try describing it another way.";
const NOT_IN_SOURCES: &str = "Your add-ons don't have the titles that the AI suggested. Try describing it another way.";
const NO_SOURCES: &str = "None of your add-ons can search. Add one that can in Add-ons.";

pub struct Asking {
    pub offered: bool,
    /// The page of Search is this one.
    pub on: bool,
    ready: bool,
    /// How much of the model is here, in percent, and what can end that.
    loading: Option<(u64, AbortHandle)>,
    request: String,
    /// The titles the model knew, by their place in its answer, and those it picked from the newest.
    known: BTreeMap<usize, Found>,
    new: Vec<Found>,
    looking: bool,
    problem: String,
    turn: u64,
    /// The button for removing the model was pressed once.
    sure: bool,
}

/// The app closes, so nobody waits for the answer.
pub fn end() {
    model::stop();
}

impl Asking {
    pub fn new(tv: bool, folder: &Path) -> Self {
        Self {
            offered: !tv && model::supported(),
            on: false,
            ready: model::is_here(folder),
            loading: None,
            request: String::new(),
            known: BTreeMap::new(),
            new: Vec::new(),
            looking: false,
            problem: String::new(),
            turn: 0,
            sure: false,
        }
    }

    fn buttons(&self) -> Vec<&'static str> {
        if self.loading.is_some() {
            vec![STOP]
        } else if !self.ready {
            vec![DOWNLOAD]
        } else if self.request.is_empty() {
            EXAMPLES.into_iter().chain([if self.sure { SURE } else { REMOVE }]).collect()
        } else if !self.problem.is_empty() {
            vec![AGAIN]
        } else {
            Vec::new()
        }
    }

    /// A few words, and what stands below them.
    fn says(&self) -> (String, &str) {
        if let Some((percent, _)) = &self.loading {
            return (
                format!("Downloading the AI: {percent}%"),
                "You can use the app meanwhile. After a break it goes on where it stopped.",
            );
        }
        if !self.ready {
            return ("Turn on AI search".into(), if self.problem.is_empty() { NOT_TURNED_ON } else { &self.problem });
        }
        if self.request.is_empty() {
            return (String::new(), INTRO);
        }
        match self.problem.as_str() {
            "" => (String::new(), NOTICE),
            problem => ("No AI results".into(), problem),
        }
    }

    fn found(&self) -> Vec<Found> {
        titles::in_turn(self.known.values().cloned().collect(), self.new.clone())
    }
}

impl App {
    /// The switch between normal search and this one. What is typed already is asked at once.
    pub fn switch_asking(&mut self) {
        if self.asking.on {
            self.stop_asking();
            self.asking.on = false;
            (self.zone, self.row, self.col) = (SWITCH, 0, 0);
            return self.show_search();
        }
        self.asking.on = true;
        self.asking.sure = false;
        (self.zone, self.row, self.col) = (SWITCH, 0, 0);
        self.show_search();
        let request = self.query.trim().to_owned();
        if !request.is_empty() && request != self.asking.request {
            self.ask(request);
        } else if request.is_empty() {
            self.focus_search();
        }
    }

    /// Whether Search shows this page, so that typing doesn't search.
    pub fn shows_asking(&self) -> bool {
        self.asking.on && self.screen == Screen::Search
    }

    pub fn show_asking(&mut self) {
        self.show_ideas(false);
        let found = self.asking.found();
        let reasons = texts(found.iter().map(|found| &found.reason));
        let cards: Vec<Item> = found.into_iter().map(|found| Item::Title(found.title)).collect();
        // The cards keep their pictures while more of them arrive.
        let same = cards.len() == self.grid.len()
            && cards
                .iter()
                .zip(&self.grid)
                .all(|(new, old)| new.title().map(|title| &title.id) == old.title().map(|title| &title.id));
        if !same {
            self.fill_grid(cards, "");
        }
        let (headline, note) = self.asking.says();
        let (query, buttons) = (self.query.as_str().into(), texts(self.asking.buttons()));
        self.ui(|ui| {
            if ui.get_query() != query {
                ui.set_query(query);
            }
            ui.set_recent(texts::<&str>([]));
            ui.set_grid_headline("".into());
            ui.set_ask_reasons(reasons);
            ui.set_ask_headline(headline.into());
            ui.set_ask_note(note.into());
            ui.set_ask_buttons(buttons);
            ui.set_ask_request(self.asking.request.as_str().into());
            ui.set_ask_looking(self.asking.looking);
        });
    }

    pub fn tell_asking(&self) {
        self.ui(|ui| {
            ui.set_ask_offered(self.asking.offered);
            ui.set_ask_on(self.asking.on);
        });
    }

    fn asking_changed(&mut self) {
        if self.shows_asking() {
            self.show_asking();
            // A button or a card that the arrows were on can be gone.
            let count = if self.zone == BUTTONS { self.asking.buttons().len() } else { usize::MAX };
            self.col = self.col.min(count.saturating_sub(1));
            self.show_focus();
        }
    }

    /// Asks for what is typed.
    pub fn ask_typed(&mut self) {
        let request = self.query.trim().to_owned();
        // Pressing Enter again doesn't begin the same search anew.
        if !request.is_empty() && (request != self.asking.request || !self.asking.problem.is_empty()) {
            self.ask(request);
        }
    }

    fn stop_asking(&mut self) {
        model::stop();
        let state = &mut self.asking;
        (state.request, state.problem) = (String::new(), String::new());
        (state.known, state.new, state.looking, state.sure) = (BTreeMap::new(), Vec::new(), false, false);
        state.turn = 0;
    }

    /// An emptied field shows the examples again.
    pub fn asking_edited(&mut self) {
        if self.query.trim().is_empty() && !self.asking.request.is_empty() {
            self.stop_asking();
        }
        self.show_asking();
    }

    fn ask(&mut self, request: String) {
        if !self.asking.ready {
            return self.asking_changed();
        }
        self.stop_asking();
        self.query.clone_from(&request);
        self.asking.request.clone_from(&request);
        let lists = sources::search_catalogs(&self.sources);
        let today = crate::titles::today();
        let year = titles::year(&today).unwrap_or(2026);
        let sources = self.sources.clone();
        if lists.is_empty() && titles::new_pages(&sources, &request, year).is_empty() {
            self.asking.problem = NO_SOURCES.into();
            return self.asking_changed();
        }
        self.asking.looking = true;
        let turn = model::turn();
        self.asking.turn = turn;
        self.store.data.remember_search(&request);
        self.store.save();
        self.asking_changed();
        let (client, folder) = (self.client.clone(), self.data_folder.clone());
        let limit = Arc::new(Semaphore::new(AT_ONCE));
        let foreign = !request.is_ascii() || self.ui(|ui| !ui.get_tongue().is_empty()).unwrap_or(false);
        self.spawn(async move {
            let request = if foreign { in_english(&folder, turn, request).await } else { request };
            let pages = titles::new_pages(&sources, &request, year);
            let newest = tokio::spawn(newest(client.clone(), pages, request.clone(), today, year));
            let (tell, mut ideas) = mpsc::unbounded_channel();
            let mut lines = Lines::ideas();
            let question = titles::question(&request);
            let answer = tokio::spawn({
                let folder = folder.clone();
                async move {
                    model::ask(&folder, turn, titles::INSTRUCTIONS, question, move |piece| {
                        lines.add(piece, titles::idea, titles::idea_key, |idea| drop(tell.send(idea)))
                    })
                    .await
                }
            });
            // Each title is looked up as soon as the model has written it down.
            let mut look_ups = JoinSet::new();
            while let Some(idea) = ideas.recv().await {
                let (client, limit, place) = (client.clone(), limit.clone(), look_ups.len());
                let places = titles::places(&lists, idea.series);
                look_ups.spawn(async move {
                    let _turn = limit.acquire().await;
                    if let Some(title) = look_up(&client, &places, &idea).await {
                        let found = Found { title, reason: idea.reason };
                        post(move |app| app.asked(turn, |state| drop(state.known.insert(place, found))));
                    }
                });
            }
            let mut fine = answer.await.is_ok_and(told);
            let had_ideas = !look_ups.is_empty();
            let new = newest.await.unwrap_or_default();
            if !new.is_empty() {
                let mut lines = Lines::picks();
                let question = titles::pick_question(&request, &new);
                let answer = model::ask(&folder, turn, titles::PICK_INSTRUCTIONS, question, move |piece| {
                    let key = |found: &Found| found.title.id.clone();
                    lines.add(
                        piece,
                        |line| titles::pick(line, &new),
                        key,
                        |found| {
                            post(move |app| app.asked(turn, |state| state.new.push(found)));
                        },
                    )
                });
                fine |= told(answer.await);
            }
            while look_ups.join_next().await.is_some() {}
            post(move |app| {
                app.asked(turn, |state| {
                    state.looking = false;
                    if state.known.is_empty() && state.new.is_empty() {
                        let problem = if had_ideas {
                            NOT_IN_SOURCES
                        } else if fine {
                            NO_IDEAS
                        } else {
                            CANT_ANSWER
                        };
                        state.problem = problem.into();
                    }
                });
            });
        });
    }

    /// Something came back. It is dropped when there is another question by now.
    fn asked(&mut self, turn: u64, change: impl FnOnce(&mut Asking)) {
        if self.asking.turn == turn {
            change(&mut self.asking);
            self.asking_changed();
        }
    }

    pub fn ask_button(&mut self, at: usize) {
        let Some(button) = self.asking.buttons().get(at).copied() else { return };
        match button {
            DOWNLOAD => self.load_model(),
            STOP => {
                if let Some((_, load)) = self.asking.loading.take() {
                    load.abort();
                }
            }
            REMOVE => self.asking.sure = true,
            SURE => {
                self.stop_asking();
                self.asking.ready = false;
                let folder = self.data_folder.clone();
                self.spawn(async move { model::remove(&folder).await });
            }
            AGAIN => return self.ask(self.asking.request.clone()),
            example => {
                let tongue = self.ui(|ui| ui.get_tongue()).unwrap_or_default();
                return self.ask(crate::tongues::say(example, &tongue));
            }
        }
        self.asking_changed();
    }

    fn load_model(&mut self) {
        self.asking.problem.clear();
        let (client, folder) = (self.client.clone(), self.data_folder.clone());
        let load = self.spawn(async move {
            let tell = |percent| {
                post(move |app| {
                    if let Some(loading) = &mut app.asking.loading {
                        loading.0 = percent;
                        app.asking_changed();
                    }
                });
            };
            let loaded = model::load(&client, &folder, tell).await;
            post(move |app| {
                app.asking.loading = None;
                match loaded {
                    Ok(()) => {
                        app.asking.ready = true;
                        if app.shows_asking() {
                            app.ask_typed();
                        } else {
                            app.toast("AI search is ready");
                        }
                    }
                    Err(problem) => app.asking.problem = problem.to_string(),
                }
                app.asking_changed();
            });
        });
        self.asking.loading = Some((0, load.abort_handle()));
    }

    /// The arrows on this page. The cards below the buttons are those of any grid.
    pub fn asking_press(&mut self, press: Press) -> bool {
        let buttons = self.asking.buttons().len();
        let down = |app: &mut Self| {
            if buttons > 0 {
                (app.zone, app.row, app.col) = (BUTTONS, 0, 0);
            } else if !app.grid.is_empty() {
                (app.zone, app.row, app.col) = (1, 0, 0);
            }
        };
        match (self.zone, press) {
            (SWITCH, Press::Ok) => self.switch_asking(),
            (SWITCH, Press::Up) => self.focus_search(),
            (SWITCH | 0, Press::Down) if self.asking.on => down(self),
            (0, Press::Ok) if self.asking.on => down(self),
            (BUTTONS, Press::Ok) => self.ask_button(self.col),
            (BUTTONS, Press::Down) => self.col = (self.col + 1).min(buttons.saturating_sub(1)),
            (BUTTONS, Press::Up) if self.col > 0 => self.col -= 1,
            (BUTTONS, Press::Up) => (self.zone, self.row, self.col) = (SWITCH, 0, 0),
            (1, Press::Up) if self.asking.on && self.row == 0 => (self.zone, self.row, self.col) = (SWITCH, 0, 0),
            _ => return false,
        }
        true
    }
}

/// Whether the model could answer. What went wrong is for the log only.
fn told(answer: Result<()>) -> bool {
    if let Err(problem) = &answer {
        eprintln!("AI search: {problem:#}");
    }
    answer.is_ok()
}

/// The request in English, or as it is when that doesn't work.
async fn in_english(folder: &Path, turn: u64, request: String) -> String {
    let answer = Arc::new(Mutex::new(String::new()));
    let text = answer.clone();
    let question = titles::question(&request);
    let asked = model::ask(folder, turn, titles::IN_ENGLISH, question, move |piece| {
        let mut text = text.lock().unwrap_or_else(PoisonError::into_inner);
        text.push_str(piece);
        // One line is enough.
        !text.trim_start().contains('\n')
    });
    let fine = told(asked.await);
    let text = answer.lock().unwrap_or_else(PoisonError::into_inner);
    match text.trim().lines().next() {
        Some(english) if fine => english.trim_start_matches("Request:").trim().to_owned(),
        _ => request,
    }
}

async fn look_up(client: &Client, places: &[CatalogRequest], idea: &titles::Idea) -> Option<Title> {
    for place in places {
        let found = tokio::time::timeout(PATIENCE, sources::catalog(client, place, Some(&idea.title))).await;
        if let Ok(Ok(found)) = found
            && let Some(title) = titles::best_match(idea, &found)
        {
            return Some(title);
        }
    }
    None
}

async fn newest(client: Client, pages: Vec<CatalogRequest>, request: String, today: String, year: i32) -> Vec<Title> {
    let limit = Arc::new(Semaphore::new(AT_ONCE));
    let tasks: Vec<_> = pages
        .into_iter()
        .map(|page| {
            let (client, limit, today) = (client.clone(), limit.clone(), today.clone());
            tokio::spawn(async move {
                let _turn = limit.acquire().await;
                let page = tokio::time::timeout(PATIENCE, sources::released(&client, &page, &today)).await;
                page.ok().and_then(Result::ok).unwrap_or_default()
            })
        })
        .collect();
    let mut loaded = Vec::new();
    for task in tasks {
        loaded.push(task.await.unwrap_or_default());
    }
    titles::newest(&loaded, &request, year)
}
