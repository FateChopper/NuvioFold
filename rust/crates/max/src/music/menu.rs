//! The menus of songs and albums: hold OK on a TV, or the right mouse button.

use std::time::{Duration, Instant};

use super::offline::Stand;
use super::play::{SPEEDS, Sleep};
use super::song::{Album, Entry, Group, Kind, Song};
use crate::app::App;
use crate::desktop::Pick;
use crate::sites::Site;

const SLEEPS: [u32; 4] = [15, 30, 45, 60];

#[derive(Debug, Clone, Copy, PartialEq)]
pub enum Choice {
    Play,
    /// Goes to a song of the queue.
    Jump(usize),
    Shuffle,
    Next,
    Add,
    Keep,
    /// Opens the list of playlists.
    Playlists,
    Into(usize),
    NewList,
    /// Takes the song out of the playlist that is open.
    Out,
    DeleteList,
    Artist,
    /// Keeps it on this device.
    Download,
    /// Takes it off this device.
    Undownload,
    /// Forgets how far it was heard.
    Forget,
    /// Takes the song out of the queue.
    Drop(usize),
    SleepIn(u32),
    SleepAtEnd,
    Awake,
    /// Opens a page in the browser.
    Outside,
    Speed(u32),
}

type Line = (Pick, String, bool);

fn line(choice: Choice, text: impl Into<String>, on: bool) -> Line {
    (Pick::Music(choice), text.into(), on)
}

impl App {
    pub fn open_song_menu(&mut self, entry: Entry, x: f32, y: f32) {
        let mut lines = Vec::new();
        let kept = &self.music.kept;
        let heading = match &entry {
            Entry::Song(song) => {
                let plays = self.music.queue.now().is_some_and(|now| now.id == song.id);
                if !plays {
                    lines.push(line(Choice::Play, "Play", false));
                }
                if self.has_music() && !plays && song.kind != Kind::Station {
                    lines.push(line(Choice::Next, "Play next", false));
                    lines.push(line(Choice::Add, "Add to the queue", false));
                }
                let saved = kept.has(song);
                lines.push(line(Choice::Keep, if saved { "Saved" } else { "Save" }, saved));
                if song.kind == Kind::Song {
                    lines.push(line(Choice::Playlists, "Add to a playlist", false));
                    if !song.artist.is_empty() {
                        lines.push(line(Choice::Artist, format!("More by {}", song.artist), false));
                    }
                }
                if self.open_playlist().is_some() {
                    lines.push(line(Choice::Out, "Remove from this playlist", false));
                }
                match self.music.offline.stand(&song.id) {
                    Stand::Here => lines.push(line(Choice::Undownload, "Remove the download", false)),
                    Stand::Coming(_) => lines.push(line(Choice::Undownload, "Stop the download", false)),
                    Stand::Away if self.may_keep_offline(song) => {
                        lines.push(line(Choice::Download, "Download", false));
                    }
                    Stand::Away => {}
                }
                if kept.places.contains_key(&song.id) {
                    lines.push(line(Choice::Forget, "Forget where I was", false));
                }
                song.title.clone()
            }
            Entry::Album(album) => {
                lines.push(line(Choice::Play, "Play", false));
                if !matches!(album.group, Group::Podcast | Group::Book) {
                    lines.push(line(Choice::Shuffle, "Shuffle", false));
                }
                if album.group == Group::Playlist {
                    lines.push(line(Choice::DeleteList, "Delete this playlist", false));
                } else {
                    let saved = kept.has_album(album);
                    lines.push(line(Choice::Keep, if saved { "Saved" } else { "Save" }, saved));
                }
                if album.group == Group::Album && !album.artist.is_empty() {
                    lines.push(line(Choice::Artist, format!("More by {}", album.artist), false));
                }
                album.title.clone()
            }
            Entry::Link(link) => {
                lines.push(line(Choice::Play, "Open", false));
                // A search or a category is not worth keeping, and `kept` says so.
                if Site::of(&link.url).is_some_and(|site| site.saveable(&link.url).is_some()) {
                    let saved = kept.has_site(link);
                    lines.push(line(Choice::Keep, if saved { "Saved" } else { "Save" }, saved));
                }
                if !self.tv {
                    lines.push(line(Choice::Outside, "Open in your browser", false));
                }
                link.title.clone()
            }
        };
        self.music.subject = Some(entry);
        self.show_music_menu(lines, &heading, x, y);
    }

    pub fn open_queue_menu(&mut self, at: usize, x: f32, y: f32) {
        let Some(song) = self.music.queue.songs.get(at).cloned() else { return };
        let mut lines = vec![line(Choice::Jump(at), "Play", false)];
        if at != self.music.queue.at {
            lines.push(line(Choice::Next, "Play next", false));
            lines.push(line(Choice::Drop(at), "Remove from the queue", false));
        }
        let saved = self.music.kept.has(&song);
        lines.push(line(Choice::Keep, if saved { "Saved" } else { "Save" }, saved));
        let title = song.title.clone();
        self.music.subject = Some(Entry::Song(song));
        self.show_music_menu(lines, &title, x, y);
    }

    pub fn open_sleep_menu(&mut self, x: f32, y: f32) {
        let sleep = self.music.sound.sleep;
        let mut lines = vec![line(Choice::Awake, "Off", sleep.is_none())];
        lines.push(line(Choice::SleepAtEnd, "At the end of this one", sleep == Some(Sleep::EndOfSong)));
        lines.extend(SLEEPS.map(|minutes| line(Choice::SleepIn(minutes), format!("In {minutes} minutes"), false)));
        self.show_music_menu(lines, "Stop playing", x, y);
    }

    pub fn open_speed_menu(&mut self, x: f32, y: f32) {
        let now = self.music.kept.speed;
        let name = |speed: u32| format!("{}×", f64::from(speed) / 100.0);
        let lines = SPEEDS.map(|speed| line(Choice::Speed(speed), name(speed), speed == now)).to_vec();
        self.show_music_menu(lines, "Speed", x, y);
    }

    fn open_playlists_menu(&mut self) {
        let mut lines = vec![line(Choice::NewList, "A new playlist", false)];
        let lists = self.music.kept.playlists.iter().take(40).enumerate();
        lines.extend(lists.map(|(at, list)| line(Choice::Into(at), list.name.clone(), false)));
        let (x, y) = self.ui(|ui| (ui.get_menu_x(), ui.get_menu_y())).unwrap_or_default();
        self.show_music_menu(lines, "Add to a playlist", x, y);
    }

    fn show_music_menu(&mut self, lines: Vec<Line>, heading: &str, x: f32, y: f32) {
        self.show_menu(lines, None, String::new(), x, y);
        self.ui(|ui| ui.set_menu_heading(heading.into()));
    }

    pub fn music_choice(&mut self, choice: Choice) {
        match choice {
            Choice::SleepIn(minutes) => {
                let when = Instant::now() + Duration::from_secs(u64::from(minutes) * 60);
                self.music.sound.sleep = Some(Sleep::At(when));
                self.toast(&format!("The music stops in {minutes} minutes"));
                return self.show_song();
            }
            Choice::SleepAtEnd => {
                self.music.sound.sleep = Some(Sleep::EndOfSong);
                return self.show_song();
            }
            Choice::Awake => {
                self.music.sound.sleep = None;
                return self.show_song();
            }
            Choice::Speed(percent) => return self.set_music_speed(percent),
            Choice::Jump(at) => return self.play_at(at),
            Choice::Drop(at) => {
                self.music.queue.take(at);
                return self.show_queue();
            }
            _ => {}
        }
        let Some(subject) = self.music.subject.clone() else { return };
        match (choice, subject) {
            (Choice::Play, Entry::Song(song)) => self.play_entry(&song),
            (Choice::Play, Entry::Album(album)) => self.play_album(album, false),
            (Choice::Play, Entry::Link(link)) => self.open_site(&link.url),
            (Choice::Outside, Entry::Link(link)) => crate::playback::open_outside(&link.url),
            (Choice::Shuffle, Entry::Album(album)) => self.play_album(album, true),
            (Choice::Next | Choice::Add, Entry::Song(song)) => {
                let next = choice == Choice::Next;
                let text = if next { "Plays next" } else { "Added to the queue" };
                self.music.queue.add(song, next);
                self.toast(text);
                self.show_queue();
            }
            (Choice::Download, Entry::Song(song)) => {
                let from = self.open_album_of(&song);
                self.keep_offline(&[song], from);
            }
            (Choice::Undownload, Entry::Song(song)) => self.drop_offline(&[song.id]),
            (Choice::Keep, entry) => self.toggle_kept(&entry),
            (Choice::Playlists, _) => self.open_playlists_menu(),
            (Choice::NewList, Entry::Song(song)) => {
                let id = self.music.kept.new_playlist();
                self.add_to_playlist(&id, &song);
            }
            (Choice::Into(at), Entry::Song(song)) => {
                if let Some(id) = self.music.kept.playlists.get(at).map(|list| list.id.clone()) {
                    self.add_to_playlist(&id, &song);
                }
            }
            (Choice::Out, Entry::Song(song)) => {
                let Some(id) = self.open_playlist() else { return };
                if let Some(list) = self.music.kept.playlists.iter_mut().find(|list| list.id == id) {
                    list.songs.retain(|known| known.id != song.id);
                }
                self.music.kept.save();
                self.reload_page();
            }
            (Choice::DeleteList, Entry::Album(album)) => {
                self.music.kept.playlists.retain(|list| list.id != album.id);
                self.music.kept.save();
                self.music_changed();
            }
            (Choice::Artist, Entry::Song(Song { artist, .. }) | Entry::Album(Album { artist, .. })) => {
                self.search_music_for(&artist);
            }
            (Choice::Forget, Entry::Song(song)) => {
                self.music.kept.places.remove(&song.id);
                self.music.kept.save();
                self.music_changed();
            }
            _ => {}
        }
    }

    fn add_to_playlist(&mut self, id: &str, song: &Song) {
        self.music.kept.add_to_playlist(id, song);
        self.music.kept.save();
        let name = self.music.kept.playlists.iter().find(|list| list.id == id).map(|list| list.name.clone());
        self.toast(&format!("Added to {}", name.unwrap_or_default()));
        self.music_changed();
    }

    /// Saves a song or an album, or takes it away.
    pub fn toggle_kept(&mut self, entry: &Entry) {
        let saved = match entry {
            Entry::Song(song) => self.music.kept.toggle(song),
            Entry::Album(album) => self.music.kept.toggle_album(album),
            Entry::Link(link) => self.music.kept.toggle_site(link),
        };
        self.music.kept.save();
        let page = matches!(entry, Entry::Link(_));
        self.toast(match (saved, page) {
            (true, false) => "Saved to your music",
            (false, false) => "Removed from your music",
            (true, true) => "Saved",
            (false, true) => "Removed",
        });
        self.show_song();
        self.music_changed();
    }
}
