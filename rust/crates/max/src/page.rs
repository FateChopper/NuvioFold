//! A title's own page.

use slint::ModelRc;

use crate::app::{App, Place, texts};
use crate::collections;
use crate::downloads::State;
use crate::store::Progress;
use crate::titles::{Details, Episode, Title, today};
use crate::trackers::Kind;
use crate::{Card, Fact, Screen, tmdb};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Action {
    Play,
    StartOver,
    Trailer,
    Save,
    Watched,
    Surprise,
    Shuffle,
    Recap,
    Download,
    Party,
}

fn place(episode: &Episode) -> Option<(i64, i64)> {
    Some((episode.season, episode.number))
}

fn initials(name: &str) -> String {
    let letters: Vec<char> = name.split_whitespace().filter_map(|word| word.chars().next()).collect();
    let picked = if letters.len() > 2 { vec![letters[0], letters[letters.len() - 1]] } else { letters };
    picked.into_iter().flat_map(char::to_uppercase).collect()
}

impl App {
    pub fn open_title(&mut self, title: Title) {
        if title.kind == crate::channels::KIND {
            return self.watch_id(&title.id);
        }
        if title.kind == crate::cloud::KIND {
            return self.open_cloud(title);
        }
        self.leave_a_step();
        self.show_title(title);
    }

    pub fn show_title(&mut self, title: Title) {
        self.close_recap();
        self.title = title.clone();
        self.details = None;
        self.play_when_known = false;
        self.sheet = None;
        (self.season, self.season_scroll) = (0, 0);
        self.episodes.clear();
        self.episode_scroll = 0;
        self.episode_cards.set_vec(Vec::new());
        self.cast_cards.set_vec(Vec::new());
        self.similar_cards.set_vec(Vec::new());
        self.forget_places(|place| matches!(place, Place::Episode(_) | Place::Cast(_) | Place::Similar(_)));
        self.leave_hero();
        self.hero_title = Some(title.clone());
        self.set_hero(&title);
        let note = if title.is_series() { "Loading episodes…" } else { "" };
        self.ui(|ui| {
            ui.set_seasons(ModelRc::default());
            ui.set_facts(ModelRc::default());
            ui.set_sheet_open(false);
            ui.set_episode_note(note.into());
        });
        self.screen = Screen::Details;
        self.dock_focused = false;
        (self.zone, self.row, self.col) = (0, 0, 0);
        self.lay_out_page();
        self.scroll_page();
        self.show_actions();
        self.ui(|ui| ui.set_screen(Screen::Details));
        self.show_focus();
        self.look_up(title);
    }

    /// Shows what an add-on knows about `asked`, the title as its list had it.
    pub fn show_details(&mut self, details: Details, asked: &Title) {
        self.title = details.title.clone();
        self.hero_title = Some(details.title.clone());
        let hero = details.title.clone();
        let first = self.details.is_none();
        if first {
            self.draw_hero(&Title {
                overview: if hero.overview.is_empty() { " ".into() } else { hero.overview.clone() },
                backdrop: hero.backdrop.clone().or(hero.poster.clone()),
                ..hero
            });
            let seasons = details.seasons();
            let current = self.resume_episode(&details).map(|episode| episode.season);
            self.season = current.and_then(|season| seasons.iter().position(|known| *known == season)).unwrap_or(0);
            self.season_scroll = self.season.saturating_sub(2);
            let names = seasons
                .iter()
                .map(|season| if *season == 0 { "Specials".to_owned() } else { format!("Season {season}") });
            let note = if details.title.is_series() && details.episodes.is_empty() {
                "No add-on has this title's episodes."
            } else {
                ""
            };
            let (season_scroll, names) = (self.season_scroll as i32, texts(names));
            self.ui(|ui| {
                ui.set_seasons(names);
                ui.set_season_scroll(season_scroll);
                ui.set_episode_note(note.into());
            });
        }
        let ratings = self.store.data.settings.ratings;
        self.forget_places(|place| matches!(place, Place::Cast(_) | Place::Similar(_)));
        (self.cast_scroll, self.similar_scroll) = (0, 0);
        self.cast_cards.set_vec(
            details
                .cast
                .iter()
                .map(|person| Card {
                    title: person.name.as_str().into(),
                    caption: person.role.as_str().into(),
                    badge: initials(&person.name).into(),
                    person: true,
                    ..Card::default()
                })
                .collect::<Vec<_>>(),
        );
        self.similar_cards.set_vec(
            details
                .similar
                .iter()
                .map(|title| crate::home::Item::Title(title.clone()).card(ratings, crate::art::Shape::Poster))
                .collect::<Vec<_>>(),
        );
        let facts = details
            .facts
            .iter()
            .take(6)
            .map(|(name, value)| Fact { name: name.as_str().into(), value: value.as_str().into() });
        let facts = crate::app::model(facts.collect());
        self.ui(|ui| {
            ui.set_facts(facts);
            ui.set_cast_scroll(0);
            ui.set_similar_scroll(0);
        });
        self.details = Some(details.clone());
        if !first {
            self.show_scores(&details.title);
        }
        if first {
            self.show_season(true);
        }
        self.lay_out_page();
        self.show_actions();
        self.show_focus();
        if !self.tv {
            for zone in [2, 3, 4] {
                self.see_again(zone);
            }
        }
        if std::mem::take(&mut self.play_when_known) && !self.actions.is_empty() {
            self.play_title(false);
        }
        if self.together.wanted.as_ref().is_some_and(|wanted| wanted.meta_id == asked.id) {
            self.play_wanted();
        }
        self.look_further(asked.clone(), details);
    }

    /// Adds similar titles, and with a TMDB key photos and more, once the page itself is there.
    fn look_further(&mut self, asked: Title, details: Details) {
        if !self.enriched.insert((asked.kind.clone(), asked.id.clone())) {
            return;
        }
        let (client, sources) = (self.client.clone(), self.sources.clone());
        let key = self.store.data.settings.tmdb_key.clone();
        let mdblist = self.store.data.settings.mdblist_key.clone();
        self.spawn(async move {
            let mut full = details;
            if !key.is_empty() {
                let id = asked.id.strip_prefix("tmdb:").map(str::to_owned);
                let _ = tmdb::enrich(&client, &key, &mut full, id).await;
            }
            let imdb = full.title.id.split(':').next().unwrap_or_default().to_owned();
            if !mdblist.is_empty() && imdb.starts_with("tt") {
                match crate::mdblist::scores(&client, &mdblist, &full.title.kind, &imdb).await {
                    Ok(scores) => full.scores = scores,
                    Err(error) => eprintln!("MDBList has no ratings: {error}"),
                }
            }
            if imdb.starts_with("tt") {
                match crate::parents::ask(&client, &imdb).await {
                    Ok(words) if !words.is_empty() => full.facts.insert(0, ("For parents".to_owned(), words)),
                    Ok(_) => {}
                    Err(error) => eprintln!("There is no guide for parents: {error}"),
                }
            }
            if full.similar.is_empty()
                && let Some(list) = full
                    .title
                    .genres
                    .iter()
                    .find_map(|genre| collections::with_genre(&sources, &full.title.kind, genre))
            {
                let shared =
                    |title: &Title| title.genres.iter().filter(|genre| full.title.genres.contains(genre)).count();
                let mut titles = crate::browse::first(&client, &sources, &key, &list).await;
                titles.retain(|title| title.id != full.title.id);
                titles.sort_by_key(|title| std::cmp::Reverse(shared(title)));
                titles.truncate(24);
                full.similar = titles;
            }
            crate::app::post(move |app| {
                app.know(&asked, full.clone());
                if app.screen == Screen::Details && app.title.id == full.title.id {
                    let (zone, col) = (app.zone, app.col);
                    app.show_details(full, &asked);
                    (app.zone, app.col) = (zone, col);
                    app.show_focus();
                }
            });
        });
    }

    /// Places the parts of the page for what the title has.
    fn lay_out_page(&self) {
        let series = self.title.is_series();
        let has_cast = self.details.as_ref().is_some_and(|details| !details.cast.is_empty());
        let hero: f32 = if series { 336.0 } else { 440.0 };
        let cast = hero + if series { 408.0 } else { 116.0 };
        self.ui(|ui| {
            ui.set_hero_bottom(hero);
            ui.set_cast_y(cast);
            ui.set_similar_y(if has_cast { cast + 244.0 } else { cast });
        });
    }

    /// Moves the page so the row with the focus is in view.
    pub fn scroll_page(&self) {
        let zone = self.zone;
        self.ui(|ui| {
            ui.set_page_scroll(match zone {
                3 => ui.get_cast_y() - 330.0,
                4 => ui.get_similar_y() - 330.0,
                _ => 0.0,
            });
        });
    }

    /// The episode to continue with: the one being watched, the one after the last watched, or the first.
    pub fn resume_episode<'a>(&self, details: &'a Details) -> Option<&'a Episode> {
        let data = &self.store.data;
        let last = data.progress.iter().filter(|progress| progress.title.id == details.title.id).find_map(|progress| {
            Some((progress.watched, details.episodes.iter().find(|episode| episode.id == progress.video)?))
        });
        let watched = match last {
            Some((false, episode)) => return Some(episode),
            Some((true, episode)) => Some(episode),
            None => {
                let mut seen = details.episodes.iter().filter(|episode| episode.season > 0);
                seen.rfind(|episode| data.is_watched(&details.title.id, place(episode)))
            }
        };
        let today = today();
        let next = watched.and_then(|episode| details.after(&episode.id)).filter(|next| !next.is_coming(&today));
        next.or(details.episodes.first())
    }

    pub fn show_season(&mut self, to_resume: bool) {
        self.forget_places(|place| matches!(place, Place::Episode(_)));
        let Some(details) = &self.details else { return };
        let season = details.seasons().get(self.season).copied();
        self.episodes = details.episodes.iter().filter(|episode| Some(episode.season) == season).cloned().collect();
        let at = self
            .resume_episode(details)
            .and_then(|resume| self.episodes.iter().position(|episode| episode.id == resume.id));
        self.episode_scroll = if to_resume { at.unwrap_or(0) } else { 0 };
        let last = self.episodes.len().saturating_sub(self.episodes_fit());
        self.episode_scroll = self.episode_scroll.min(last);
        self.fill_episodes();
        let (season, scroll) = (self.season as i32, self.episode_scroll as i32);
        self.ui(|ui| {
            ui.set_season(season);
            ui.set_episode_scroll(scroll);
        });
    }

    pub fn fill_episodes(&mut self) {
        self.forget_places(|place| matches!(place, Place::Episode(_)));
        let today = today();
        let cards = self.episodes.iter().map(|episode| {
            let progress = self.store.data.progress_of(&episode.id);
            let badge = if self.store.data.is_watched(&self.title.id, place(episode)) {
                "Watched".to_owned()
            } else if episode.is_coming(&today) {
                crate::titles::nice_day(&episode.released)
            } else {
                String::new()
            };
            Card {
                id: episode.id.as_str().into(),
                title: format!("{}. {}", episode.number, episode.name).into(),
                caption: episode.overview.as_str().into(),
                badge: badge.into(),
                progress: progress.filter(|progress| !progress.watched).map_or(0.0, Progress::share),
                ..Card::default()
            }
        });
        self.episode_cards.set_vec(cards.collect::<Vec<_>>());
        if !self.tv {
            self.see_again(2);
        }
    }

    pub fn show_actions(&mut self) {
        let mut names = Vec::new();
        let mut actions = Vec::new();
        let mut add = |action, name: String| {
            actions.push(action);
            names.push(name);
        };
        let data = &self.store.data;
        let episode = self.details.as_ref().and_then(|details| self.resume_episode(details));
        let video = episode.map_or(self.title.id.as_str(), |episode| episode.id.as_str());
        let started = data.progress_of(video).filter(|progress| !progress.watched && progress.position > 30.0);
        let code = episode.map(|episode| format!(" {}", episode.code())).unwrap_or_default();
        if !self.title.is_series() || episode.is_some() {
            add(
                Action::Play,
                match started {
                    Some(progress) => format!("Resume{code} from {}", crate::playback::clock(progress.position)),
                    None => format!("Play{code}"),
                },
            );
            if started.is_some() {
                add(Action::StartOver, "Start over".into());
            }
            if self.can_shuffle() {
                add(Action::Shuffle, "Shuffle episodes".into());
            }
            if self.recap().is_some() {
                add(Action::Recap, "Where was I?".into());
            }
        }
        if self.details.as_ref().is_some_and(|details| details.trailer.is_some()) {
            add(Action::Trailer, "Trailer".into());
        }
        let kept = self.downloads.list.iter().find(|download| download.video() == video).map(|download| download.state);
        if !self.title.is_series() || !self.episodes.is_empty() {
            let text = match kept {
                _ if self.title.is_series() => "Download season",
                None | Some(State::Failed) => "Download",
                Some(State::Done) => "Downloaded",
                Some(_) => "Downloading",
            };
            add(Action::Download, text.into());
        }
        add(Action::Save, if data.is_saved(&self.title) { "Saved".into() } else { "Save".into() });
        add(Action::Watched, if self.is_all_watched() { "Watched".into() } else { "Mark watched".into() });
        add(Action::Party, "Watch together".into());
        if self.catalogs.iter().any(|(_, titles)| titles.as_ref().is_some_and(|titles| titles.len() > 5)) {
            add(Action::Surprise, "Surprise me".into());
        }
        self.actions = actions;
        self.ui(|ui| ui.set_actions(texts(names)));
    }

    /// The episodes that are out, without the specials.
    pub fn aired(&self) -> Vec<Episode> {
        let today = today();
        let episodes = self.details.iter().flat_map(|details| &details.episodes);
        episodes.filter(|episode| episode.season > 0 && !episode.is_coming(&today)).cloned().collect()
    }

    fn is_all_watched(&self) -> bool {
        let data = &self.store.data;
        if !self.title.is_series() {
            return data.is_watched(&self.title.id, None);
        }
        let aired = self.aired();
        !aired.is_empty() && aired.iter().all(|episode| data.is_watched(&self.title.id, place(episode)))
    }

    /// Marks the open film, or episodes of the open series.
    pub fn set_watched(&mut self, places: &[Option<(i64, i64)>], watched: bool) {
        let title = self.title.clone();
        // What is so already isn't news, and Trakt would count it as seen once more.
        let new = |place: &&Option<(i64, i64)>| self.store.data.is_watched(&title.id, **place) != watched;
        let changed: Vec<_> = places.iter().filter(new).copied().collect();
        for place in places {
            self.store.data.set_watched(&title.id, *place, watched);
        }
        self.tell_trackers(Kind::Watched, &title, &changed, watched);
    }

    pub fn act(&mut self) {
        match self.actions.get(self.col) {
            Some(Action::Play) => self.play_title(false),
            Some(Action::StartOver) => self.play_title(true),
            Some(Action::Save) => {
                self.store.data.toggle_saved(&self.title);
                let title = self.title.clone();
                self.tell_trackers(Kind::Saved, &title, &[None], self.store.data.is_saved(&title));
                self.store.save();
                self.show_actions();
            }
            Some(Action::Watched) => {
                let watched = !self.is_all_watched();
                self.store.data.know(&self.title);
                let series = self.title.is_series();
                let places = if series { self.aired().iter().map(place).collect() } else { vec![None] };
                self.set_watched(&places, watched);
                if series {
                    self.fill_episodes();
                }
                self.store.save();
                self.show_actions();
                // "Resume" may be gone, which moves the others.
                self.col = self.actions.iter().position(|action| *action == Action::Watched).unwrap_or(0);
            }
            Some(Action::Trailer) => {
                if let Some(id) = self.details.as_ref().and_then(|details| details.trailer.clone()) {
                    crate::playback::open_outside(&format!("https://www.youtube.com/watch?v={id}"));
                    self.toast("The trailer opens in YouTube");
                }
            }
            Some(Action::Download) if self.title.is_series() => self.download_season(),
            Some(Action::Download) if self.downloads.has(&self.title.id) => {
                self.leave_a_step();
                self.open(Screen::Downloads);
            }
            Some(Action::Download) => self.open_downloads_sheet(None),
            Some(Action::Party) => self.offer_party(),
            Some(Action::Surprise) => self.surprise(),
            Some(Action::Shuffle) => self.play_shuffled(),
            Some(Action::Recap) => self.open_recap(),
            None => {}
        }
    }

    /// Opens something else from Home that hasn't been watched.
    fn surprise(&mut self) {
        let data = &self.store.data;
        let titles: Vec<&Title> = self
            .catalogs
            .iter()
            .flat_map(|(_, titles)| titles.iter().flatten())
            .filter(|title| title.id != self.title.id && !data.is_watched(&title.id, None))
            .filter(|title| !data.progress.iter().any(|progress| progress.title.id == title.id))
            .collect();
        if titles.is_empty() {
            return;
        }
        let title = titles[rand::random_range(0..titles.len())].clone();
        // Back leaves the surprises, instead of going through all of them again.
        self.show_title(title);
        self.col = self.actions.iter().position(|action| *action == Action::Surprise).unwrap_or(0);
        self.show_focus();
    }

    /// Searches for the person the focus is on.
    pub fn open_person(&mut self) {
        let Some(person) = self.details.as_ref().and_then(|details| details.cast.get(self.col)) else { return };
        let name = person.name.clone();
        self.leave_a_step();
        self.query = name;
        self.open(Screen::Search);
    }
}
