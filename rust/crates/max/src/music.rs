//! Music, podcasts, audiobooks and radio.
//!
//! `catalogue`, `feed`, `cloud` and `addons` know what there is, `find` turns a name into sound, `queue` and `play`
//! play it, `lyrics` has the words, `offline` keeps it on this device, and `page` and `keys` are the screen.

pub mod addons;
pub mod catalogue;
mod cloud;
mod feed;
mod find;
mod keys;
mod lyrics;
mod menu;
mod offline;
mod page;
pub mod play;
mod queue;
pub mod song;
mod speaker;

use std::collections::HashMap;
use std::path::Path;
use std::rc::Rc;
use std::time::Instant;

use slint::VecModel;

use crate::{Card, SongRow};
use catalogue::List;
pub use keys::connect;
pub use menu::Choice;
pub use page::TABS;
use song::{Entry, Kept};

pub struct Music {
    pub kept: Kept,
    pub offline: offline::Offline,
    pub queue: queue::Queue,
    pub sound: play::Playing,
    /// The id of the song that the screens show.
    shown: String,
    /// The words of a song, by its id. Empty while they are looked for, or when nobody has them.
    words: (String, lyrics::Lyrics),
    /// The volume before the sound was taken away.
    loud: u32,
    tab: usize,
    /// The search was opened from the page of the sites.
    sites_first: bool,
    shelves: Vec<page::Row>,
    scroll: usize,
    /// Lists that were loaded, and those on their way.
    lists: HashMap<List, (Instant, Option<Vec<Entry>>)>,
    /// What the accounts hold: music, then books.
    held: [Option<Vec<Entry>>; 2],
    /// Albums, artists and playlists that are open, the latest last.
    pages: Vec<page::Page>,
    page_turn: u64,
    pub query: String,
    found: Option<Vec<page::Row>>,
    /// The search on its way.
    searching: Option<tokio::task::JoinHandle<()>>,
    /// What the open menu is about.
    subject: Option<Entry>,
    queue_scroll: usize,
    pub shelf_cards: Vec<Rc<VecModel<Card>>>,
    pub page_cards: Rc<VecModel<Card>>,
    pub rows: Rc<VecModel<SongRow>>,
    pub queue_rows: Rc<VecModel<SongRow>>,
}

impl Music {
    pub fn open(data: &Path) -> Self {
        Self {
            kept: Kept::open(data),
            offline: offline::Offline::open(data),
            queue: Default::default(),
            sound: Default::default(),
            shown: String::new(),
            words: Default::default(),
            loud: 100,
            tab: 0,
            sites_first: false,
            shelves: Vec::new(),
            scroll: 0,
            lists: HashMap::new(),
            held: [None, None],
            pages: Vec::new(),
            page_turn: 0,
            query: String::new(),
            found: None,
            searching: None,
            subject: None,
            queue_scroll: 0,
            shelf_cards: Vec::new(),
            page_cards: Rc::default(),
            rows: Rc::default(),
            queue_rows: Rc::default(),
        }
    }
}
