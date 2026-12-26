//! From a song's name to its sound: the user's own cloud first, then their add-ons, then what is free.

use std::collections::BTreeSet;
use std::time::Duration;

use anyhow::{Result, bail};
use reqwest::Client;

use super::addons::{self, AddOn};
use super::cloud::Held;
use super::song::{Album, Entry, Group, Song, Sound};
use super::{catalogue, cloud};
use crate::debrid::Account;

/// How long an add-on may take before the next one is asked.
const PATIENCE: Duration = Duration::from_secs(6);
/// Two recordings that differ by more are not the same.
const APART: f64 = 15.0;

/// Whom to ask, as things stand when the song is due.
#[derive(Clone)]
pub struct Finder {
    pub client: Client,
    pub accounts: Vec<Account>,
    pub addons: Vec<AddOn>,
    /// What the accounts hold, once it was read.
    pub held: std::sync::Arc<tokio::sync::OnceCell<Vec<Held>>>,
}

/// Whether a note in brackets says nothing about which song it is.
fn is_note(note: &str) -> bool {
    const STARTS: [&str; 15] = [
        "feat",
        "ft",
        "featuring",
        "with",
        "prod",
        "explicit",
        "clean",
        "official",
        "lyric",
        "audio",
        "hd",
        "hq",
        "bonus",
        "single version",
        "radio edit",
    ];
    let inside = note.trim_matches(['(', ')', '[', ']', '{', '}']).trim();
    STARTS.iter().any(|start| inside.starts_with(start))
        || ["remaster", "anniversary", "deluxe", "edition", "album version"].iter().any(|word| inside.contains(word))
}

fn plain(letter: char) -> char {
    const FROM: &str = "àáâãäåèéêëìíîïòóôõöøùúûüçñýÿάέήίόύώϊϋΐΰς";
    const TO: &str = "aaaaaaeeeeiiiioooooouuuucnyyαεηιουωιυιυσ";
    FROM.chars().position(|from| from == letter).and_then(|at| TO.chars().nth(at)).unwrap_or(letter)
}

/// A name in small letters without its notes: "Slow Tide (feat. Juno) [2019 Remaster]" is "slow tide".
pub fn without_notes(name: &str) -> String {
    let mut text = name.to_lowercase();
    while let Some((start, end)) = text.find(['(', '[']).and_then(|start| {
        // The first note that says nothing, wherever it stands.
        let mut from = start;
        loop {
            let end = from + text[from..].find([')', ']'])?;
            if is_note(&text[from..=end]) {
                return Some((from, end));
            }
            from = end + text[end..].find(['(', '['])?;
        }
    }) {
        text.replace_range(start..=end, " ");
    }
    for mark in [" feat. ", " feat ", " ft. ", " ft ", " featuring "] {
        text.truncate(text.find(mark).unwrap_or(text.len()));
    }
    // "Song - 2011 Remaster".
    if let Some((before, after)) = text.clone().rsplit_once(" - ")
        && after.contains("remaster")
    {
        text = before.to_owned();
    }
    text.split_whitespace().collect::<Vec<_>>().join(" ")
}

/// The words that make up a name, to compare it with another one.
pub fn words(name: &str) -> Vec<String> {
    let text = without_notes(name);
    let text: String = text.chars().filter(|letter| !matches!(letter, '\'' | '’')).map(plain).collect();
    let all = text.split(|letter: char| !letter.is_alphanumeric());
    let kept: Vec<String> =
        all.filter(|word| !word.is_empty() && *word != "and" && *word != "the").map(str::to_owned).collect();
    if kept.is_empty() { vec![name.trim().to_lowercase()] } else { kept }
}

pub fn same_song(wanted: &Song, other: &Song) -> bool {
    if wanted.seconds > 0.0 && other.seconds > 0.0 && (wanted.seconds - other.seconds).abs() > APART {
        return false;
    }
    let set = |name: &str| if name.trim().is_empty() { BTreeSet::new() } else { words(name).into_iter().collect() };
    let (artist, their_artist): (BTreeSet<String>, BTreeSet<String>) = (set(&wanted.artist), set(&other.artist));
    let (title, their_title) = (words(&wanted.title), words(&other.title));
    let same_artist = artist.is_empty()
        || (!their_artist.is_empty() && (artist.is_superset(&their_artist) || their_artist.is_superset(&artist)));
    if same_artist && title == their_title {
        return true;
    }
    // Files are often named after both, with nothing to tell which is which.
    let both = |title: Vec<String>, artist: BTreeSet<String>| title.into_iter().chain(artist).collect::<BTreeSet<_>>();
    !artist.is_empty() && both(title, artist) == both(their_title, their_artist)
}

pub fn without_subtitle(title: &str) -> &str {
    let short = title.split([':', '(']).next().unwrap_or(title).trim();
    if short.is_empty() { title } else { short }
}

/// The titles agree up to a subtitle, and the author has the same last name.
pub fn same_book(wanted: &Album, other: &Album) -> bool {
    let (title, theirs) = (words(without_subtitle(&wanted.title)), words(without_subtitle(&other.title)));
    let author = (!wanted.artist.is_empty()).then(|| words(&wanted.artist).pop()).flatten();
    let their_author = if other.artist.is_empty() { Vec::new() } else { words(&other.artist) };
    if title == theirs {
        return author.is_none_or(|name| their_author.contains(&name) || (their_author.is_empty() && title.len() > 1));
    }
    // A file named after both: "The Lamp Keeper by E Marsh".
    author.is_some_and(|name| {
        their_author.is_empty()
            && theirs.contains(&name)
            && title.iter().all(|word| theirs.contains(word))
            && theirs.len() <= title.len() + 4
    })
}

impl Finder {
    async fn held(&self) -> &[Held] {
        self.held.get_or_init(|| cloud::everything(&self.client, &self.accounts)).await
    }

    /// An address that the player can open now.
    pub async fn link(&self, song: &Song) -> Result<String> {
        match &song.sound {
            Sound::Link(link) => Ok(link.clone()),
            Sound::Cloud(place) => crate::cloud::link_to(&self.client, &self.accounts, place).await,
            Sound::AddOn { addon, song } => {
                let Some(addon) = self.addons.iter().find(|known| known.id == *addon) else {
                    bail!("The add-on of this song is gone")
                };
                addon.link(&self.client, song).await
            }
            Sound::Find => self.look(song).await,
        }
    }

    /// A link to the same song in the user's own accounts.
    pub async fn in_cloud(&self, song: &Song) -> Option<String> {
        if self.accounts.is_empty() {
            return None;
        }
        let held = tokio::time::timeout(PATIENCE * 2, self.held()).await.unwrap_or_default();
        let mine = held.iter().flat_map(|(_, songs)| songs).find(|mine| same_song(song, mine))?;
        let Sound::Cloud(place) = &mine.sound else { return None };
        crate::cloud::link_to(&self.client, &self.accounts, place).await.ok()
    }

    async fn look(&self, song: &Song) -> Result<String> {
        if let Some(link) = self.in_cloud(song).await {
            return Ok(link);
        }
        let asked = format!("{} {}", song.artist, song.title);
        for addon in self.addons.iter().filter(|addon| addon.enabled && !addon.books) {
            let found = async {
                let found = addon.search(&self.client, asked.trim()).await.ok()?;
                let same = found.songs.into_iter().find(|other| same_song(song, other))?;
                match same.sound {
                    Sound::AddOn { song, .. } => addon.link(&self.client, &song).await.ok(),
                    Sound::Link(link) => Some(link),
                    _ => None,
                }
            };
            if let Ok(Some(link)) = tokio::time::timeout(PATIENCE, found).await {
                return Ok(link);
            }
        }
        // Some artists give their songs away.
        let free = tokio::time::timeout(PATIENCE, catalogue::free_song(&self.client, song)).await;
        match free {
            Ok(Some(link)) => Ok(link),
            _ => bail!("None of your sources has \u{201c}{}\u{201d}", song.title),
        }
    }

    /// The songs, episodes or chapters of something.
    pub async fn songs(&self, album: &Album) -> Result<Vec<Song>> {
        if album.id.starts_with("cloud:") {
            let held = self.held().await.iter().find(|(known, _)| known.id == album.id);
            return Ok(held.map(|(_, songs)| songs.clone()).unwrap_or_default());
        }
        if album.id.starts_with("addon:") {
            let Some(addon) = addons::owner(&self.addons, &album.id) else { bail!("The add-on of this list is gone") };
            return addon.songs_of(&self.client, album).await;
        }
        if album.group == Group::Book && album.id.starts_with("apple:") {
            return self.chapters(album).await;
        }
        catalogue::songs(&self.client, album).await
    }

    /// A book of the catalogue is only a name too.
    async fn chapters(&self, book: &Album) -> Result<Vec<Song>> {
        if !self.accounts.is_empty()
            && let Some((_, songs)) = self.held().await.iter().find(|(mine, _)| same_book(book, mine))
        {
            return Ok(songs.clone());
        }
        for addon in self.addons.iter().filter(|addon| addon.enabled && addon.books) {
            let found = async {
                let found = addon.search(&self.client, without_subtitle(&book.title)).await.ok()?;
                let same = found.albums.into_iter().find(|other| same_book(book, other))?;
                addon.songs_of(&self.client, &same).await.ok().filter(|songs| !songs.is_empty())
            };
            if let Ok(Some(songs)) = tokio::time::timeout(PATIENCE * 2, found).await {
                return Ok(songs);
            }
        }
        match catalogue::free_reading(&self.client, book).await {
            Some(songs) => Ok(songs),
            None => bail!("Nobody here can read this book to you. Add it to your cloud, or an add-on for audiobooks"),
        }
    }

    /// What the accounts hold, for a row.
    pub async fn shelf(&self, books: bool) -> Vec<Entry> {
        let held = self.held().await.iter().map(|(album, _)| album);
        held.filter(|album| (album.group == Group::Book) == books).cloned().map(Entry::Album).collect()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn song(title: &str, artist: &str, seconds: f64) -> Song {
        Song { title: title.into(), artist: artist.into(), seconds, ..Song::default() }
    }

    #[test]
    fn only_the_words_of_a_name_count() {
        assert_eq!(words("Slow Tide (feat. Juno) [2019 Remaster]"), ["slow", "tide"]);
        assert_eq!(words("Café – Don’t Stop"), ["cafe", "dont", "stop"]);
        assert_eq!(words("Glasshouse (Live) (Remastered 2011)"), ["glasshouse", "live"]);
        assert_eq!(words("Copper Sky - 2011 Remaster"), ["copper", "sky"]);
        assert_eq!(words("The The"), ["the the"]);
    }

    #[test]
    fn the_same_song_in_other_words() {
        let wanted = song("Slow Tide", "The Quiet Pier", 187.0);
        assert!(same_song(&wanted, &song("Slow Tide (Official Audio)", "Quiet Pier", 190.0)));
        assert!(same_song(&wanted, &song("Quiet Pier Slow Tide", "", 0.0)));
        assert!(same_song(&wanted, &song("Slow Tide", "Quiet Pier & Juno Hart", 187.0)));
        assert!(!same_song(&wanted, &song("Slow Tide (Live)", "Quiet Pier", 187.0)));
        assert!(!same_song(&wanted, &song("Slow Tide", "Quiet Pier", 240.0)));
        assert!(!same_song(&wanted, &song("Slow Tide", "Someone", 187.0)));
    }

    /// The phone app has the same list, so that both choose the same songs.
    #[test]
    fn the_phone_agrees_on_the_same_song() {
        let wanted = song("Slow Tide (feat. Juno Hart)", "Mira Vale & Kestrel", 187.0);
        assert!(same_song(&wanted, &song("Slow Tide [2019 Remaster]", "Mira Vale", 0.0)));
        assert!(same_song(&wanted, &song("Slow Tide - Remastered 2011", "mira vale", 190.0)));
        assert!(!same_song(&wanted, &song("Slow Tide (Live)", "Mira Vale", 0.0)));
        assert!(!same_song(&wanted, &song("Slow Tide", "Mira Vale", 260.0)));
        assert!(!same_song(&wanted, &song("Slow Tide", "Somebody Else", 0.0)));
        assert!(!same_song(&wanted, &song("Slow Tide", "", 0.0)));
        assert!(same_song(&song("Hélène", "The Quiet Pier", 0.0), &song("Quiet Pier Helene", "", 0.0)));
    }

    #[test]
    fn the_same_book_by_the_same_author() {
        let book = |title: &str, artist: &str| Album { title: title.into(), artist: artist.into(), ..Album::default() };
        let wanted = book("The Lamp Keeper: A Novel", "Elena Marsh");
        assert!(same_book(&wanted, &book("Lamp Keeper", "E. Marsh")));
        assert!(same_book(&wanted, &book("The Lamp Keeper by E Marsh", "")));
        assert!(!same_book(&wanted, &book("The Lamp Keeper", "John Doe")));
    }
}
