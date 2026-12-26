//! Up to four channels side by side. All of them play, and only the one with the focus is heard, as on the phone.
//!
//! Computers draw them here with mpv. Android TV has them on a screen of its own, in `WallActivity.kt`.

use crate::app::App;

/// More than this no TV decodes at once, nor would one be large enough to follow.
pub const MOST: usize = 4;

impl App {
    /// The channels that were put side by side and are still in a playlist, as places in the list of all.
    fn wall_channels(&self) -> Vec<usize> {
        let channels = self.live.rows.channels.borrow();
        let place = |id: &String| channels.iter().position(|channel| channel.id == *id);
        self.store.data.wall.iter().filter_map(place).take(MOST).collect()
    }

    pub fn has_wall(&self) -> bool {
        !self.wall_channels().is_empty()
    }

    pub fn is_on_wall(&self, at: usize) -> bool {
        let channels = self.live.rows.channels.borrow();
        channels.get(at).is_some_and(|channel| self.store.data.wall.contains(&channel.id))
    }

    /// Puts a channel beside the others, or takes it away.
    pub fn toggle_wall(&mut self, at: usize) {
        let Some(id) = self.live.rows.channels.borrow().get(at).map(|channel| channel.id.clone()) else { return };
        let shown = self.wall_channels().len();
        let known = self.store.data.wall.contains(&id);
        if !known && shown >= MOST {
            return self.toast("Four channels fit side by side. Take one away first");
        }
        if known {
            self.store.data.wall.retain(|other| *other != id);
        } else {
            // Those of a playlist that is gone make room.
            let channels = self.live.rows.channels.borrow().clone();
            self.store.data.wall.retain(|other| channels.iter().any(|channel| channel.id == *other));
            self.store.data.wall.push(id);
        }
        self.store.save();
        self.toast(match (known, shown) {
            (true, _) => "Not side by side any more",
            (_, 0) => "Added. Choose more, then \u{201c}Side by side\u{201d} at the top",
            _ => "Added. \u{201c}Side by side\u{201d} at the top shows them",
        });
        self.wall_changed();
    }

    /// Tells the Live TV screen which channels are on it.
    pub fn wall_changed(&mut self) {
        let count = self.wall_channels().len() as i32;
        self.live.rows.wall.borrow_mut().clone_from(&self.store.data.wall);
        self.live.rows.tell();
        self.ui(|ui| ui.set_wall_count(count));
    }

    /// Opens one of them large. Leaving it comes back here.
    fn wall_large(&mut self, at: usize) {
        self.wall.back = true;
        self.watch(at);
    }

    /// Back from a channel that was opened large from here. False for others.
    pub fn back_to_wall(&mut self) -> bool {
        let back = std::mem::take(&mut self.wall.back) && self.has_wall();
        if back {
            self.open_wall();
        }
        back
    }
}

#[cfg(target_os = "android")]
pub use tv::Wall;

#[cfg(target_os = "android")]
mod tv {
    use jni::EnvUnowned;
    use jni::objects::JObject;
    use jni::sys::jint;
    use serde_json::{Value, json};

    use crate::app::{App, post};
    use crate::playback::is_stream;
    use crate::{Screen, portal};

    #[derive(Default)]
    pub struct Wall {
        pub back: bool,
        /// The channels in the order of the tiles.
        shown: Vec<usize>,
        turn: u64,
    }

    impl App {
        pub fn open_wall(&mut self) {
            self.wall.shown = self.wall_channels();
            if self.wall.shown.is_empty() {
                return self.toast("Choose channels for it first");
            }
            if self.screen != Screen::Live {
                self.open(Screen::Live);
            }
            self.pause_music(true);
            self.wall.turn += 1;
            let turn = self.wall.turn;
            let channels = self.live.rows.channels.borrow().clone();
            let shown =
                self.wall.shown.iter().filter_map(|at| Some((channels.get(*at)?.clone(), self.live.rows.row(*at)?)));
            let shown: Vec<_> = shown.map(|(channel, row)| (channel, row.now.to_string())).collect();
            let accent = self.window.upgrade().map(|window| crate::loading::Page::of(&window).describe());
            let client = self.client.clone();
            self.spawn(async move {
                let mut tiles: Vec<Value> = Vec::new();
                for (channel, now) in shown {
                    // Some providers give an address only when it is asked for. Without one the tile says so.
                    let url = portal::playable(&client, &channel.url).await.unwrap_or_default();
                    let url = if is_stream(&url, true) { url } else { String::new() };
                    let headers: serde_json::Map<_, _> =
                        channel.headers.into_iter().map(|(name, value)| (name, json!(value))).collect();
                    tiles.push(json!({ "name": channel.name, "now": now, "url": url, "headers": headers }));
                }
                let request = json!({ "tiles": tiles, "loading": accent }).to_string();
                post(move |app| {
                    if app.wall.turn != turn || app.screen != Screen::Live {
                        return;
                    }
                    if let Err(error) = crate::android::wall(&request) {
                        eprintln!("The channels don't open side by side: {error}");
                    }
                });
            });
        }

        fn wall_act(&mut self, what: i32, tile: usize) {
            let Some(at) = self.wall.shown.get(tile).copied() else { return };
            match what {
                0 => self.wall_large(at),
                _ => self.toggle_wall(at),
            }
        }
    }

    /// `WallActivity.act`: a tile is opened large (0) or taken away (1). Tiles keep their number until the end.
    #[unsafe(no_mangle)]
    pub extern "system" fn Java_com_nuviomax_tv_WallActivity_act<'local>(
        _env: EnvUnowned<'local>,
        _activity: JObject<'local>,
        what: jint,
        tile: jint,
    ) {
        if let Ok(tile) = usize::try_from(tile) {
            post(move |app| app.wall_act(what, tile));
        }
    }
}

#[cfg(not(target_os = "android"))]
pub use desk::Wall;

#[cfg(not(target_os = "android"))]
mod desk {
    use std::ffi::{CStr, c_void};
    use std::rc::Rc;
    use std::time::{Duration, Instant};

    use slint::{ComponentHandle, Model, ModelRc, Timer, TimerMode, VecModel};

    use crate::app::{App, post, with};
    use crate::canvas::Canvas;
    use crate::input::Press;
    use crate::live::Channel;
    use crate::playback::is_stream;
    use crate::player::{PlayRequest, Player};
    use crate::{MainWindow, Screen, WallTile, portal};

    const TICK: Duration = Duration::from_millis(250);
    /// A channel that shows nothing by then isn't on.
    const PATIENCE: Duration = Duration::from_secs(25);
    /// One that ran for this long is worth another start when it breaks off.
    const RAN: Duration = Duration::from_secs(10);
    /// How long the names stay after someone did something.
    const TOLD: Duration = Duration::from_secs(4);
    const FAILED: &str = "This channel doesn't play now";

    #[derive(Default)]
    pub struct Wall {
        pub back: bool,
        tiles: Vec<Tile>,
        /// Players that stopped. They are let go of while the window's OpenGL context is current.
        gone: Vec<Tile>,
        rows: Rc<VecModel<WallTile>>,
        timer: Timer,
        turn: u64,
        told: Option<Instant>,
        awake: Option<keepawake::KeepAwake>,
        large: bool,
    }

    struct Tile {
        at: usize,
        player: Player,
        canvas: Option<Canvas>,
        /// Pictures since it started.
        drawn: u32,
        /// Tells its start from an earlier one of the same channel, whose address may still arrive.
        turn: u64,
        began: Instant,
        playing: bool,
        failed: bool,
    }

    /// How many pictures of 16:9 beside each other make them the largest, and rather more when it is the same.
    pub fn columns(count: usize, width: f32, height: f32) -> usize {
        let size = |columns: usize| {
            let rows = count.div_ceil(columns) as f32;
            (width / columns as f32).min(height / rows * 16.0 / 9.0)
        };
        (1..=count.max(1)).max_by(|a, b| size(*a).total_cmp(&size(*b))).unwrap_or(1)
    }

    /// Where an arrow leads from a tile. The tiles of the last row share its width.
    fn beside(at: usize, count: usize, columns: usize, press: Press) -> usize {
        match press {
            Press::Left if !at.is_multiple_of(columns) => at - 1,
            Press::Right if at % columns + 1 < columns && at + 1 < count => at + 1,
            Press::Up if at >= columns => at - columns,
            Press::Down if (at / columns + 1) * columns < count => (at + columns).min(count - 1),
            _ => at,
        }
    }

    impl App {
        pub fn open_wall(&mut self) {
            if !self.has_wall() {
                return self.toast("Choose channels for it first");
            }
            self.pause_music(true);
            self.open(Screen::Wall);
        }

        pub fn show_wall(&mut self) {
            self.end_wall();
            self.wall.awake = keepawake::Builder::default()
                .display(true)
                .reason("Playing live TV")
                .app_name("NUVIO MAX")
                .create()
                .ok();
            // Two on a large screen are worth full HD.
            let wide = self.window.upgrade().map_or(0, |window| window.window().size().width);
            self.wall.large = wide > 2600 || self.wall_channels().len() == 1;
            for at in self.wall_channels() {
                let window = self.window.clone();
                let redraw = move || {
                    let _ = window.upgrade_in_event_loop(|window| window.window().request_redraw());
                };
                let player = match Player::for_wall(redraw) {
                    Ok(player) => player,
                    Err(error) => {
                        self.end_wall();
                        self.open(Screen::Live);
                        return self.toast(&error.to_string());
                    }
                };
                player.silence(true);
                let row = self.live.rows.row(at).unwrap_or_default();
                self.wall.rows.push(WallTile { name: row.name, now: row.now, ..WallTile::default() });
                self.wall.tiles.push(Tile {
                    at,
                    player,
                    canvas: None,
                    drawn: 0,
                    turn: 0,
                    began: Instant::now(),
                    playing: false,
                    failed: false,
                });
            }
            let rows = ModelRc::from(self.wall.rows.clone());
            self.ui(|ui| ui.set_wall(rows));
            for tile in 0..self.wall.tiles.len() {
                self.start_tile(tile);
            }
            self.hear_tile(0);
            self.wall.timer.start(TimerMode::Repeated, TICK, || with(App::tick_wall));
        }

        /// Stops every channel. What they drew into is freed with the next frame.
        pub fn end_wall(&mut self) {
            if self.wall.tiles.is_empty() {
                return;
            }
            self.wall.timer.stop();
            self.wall.awake = None;
            self.wall.rows.clear();
            for mut tile in std::mem::take(&mut self.wall.tiles) {
                tile.player.stop();
                self.wall.gone.push(tile);
            }
            if let Some(window) = self.window.upgrade() {
                window.window().request_redraw();
            }
        }

        fn change_row(&self, tile: usize, change: impl FnOnce(&mut WallTile)) {
            if let Some(mut row) = self.wall.rows.row_data(tile) {
                let before = row.clone();
                change(&mut row);
                if row != before {
                    self.wall.rows.set_row_data(tile, row);
                }
            }
        }

        fn start_tile(&mut self, tile: usize) {
            self.wall.turn += 1;
            let turn = self.wall.turn;
            let Some(known) = self.wall.tiles.get_mut(tile) else { return };
            (known.turn, known.drawn, known.playing, known.failed) = (turn, 0, false, false);
            known.began = Instant::now();
            let at = known.at;
            self.change_row(tile, |row| (row.shown, row.note) = (false, "".into()));
            let Some(channel) = self.live.rows.channels.borrow().get(at).cloned() else { return };
            if !portal::asks_first(&channel.url) {
                return self.tune_tile(turn, Ok(channel));
            }
            let client = self.client.clone();
            self.spawn(async move {
                let url = portal::playable(&client, &channel.url).await;
                post(move |app| app.tune_tile(turn, url.map(|url| Channel { url, ..channel })));
            });
        }

        fn tune_tile(&mut self, turn: u64, channel: anyhow::Result<Channel>) {
            let Some(tile) = self.wall.tiles.iter().position(|tile| tile.turn == turn) else { return };
            match channel {
                Ok(channel) if is_stream(&channel.url, true) => {
                    let request = PlayRequest { url: channel.url, headers: channel.headers, ..PlayRequest::default() };
                    self.wall.tiles[tile].player.play(&request);
                }
                Ok(_) => self.tile_failed(tile, FAILED),
                Err(error) => self.tile_failed(tile, &error.to_string()),
            }
        }

        fn tile_failed(&mut self, tile: usize, why: &str) {
            let known = &mut self.wall.tiles[tile];
            known.failed = true;
            known.player.stop();
            self.change_row(tile, |row| (row.shown, row.note) = (false, why.into()));
        }

        /// Only one of them is heard.
        fn hear_tile(&mut self, tile: usize) {
            self.wall.told = Some(Instant::now());
            self.col = tile.min(self.wall.tiles.len().saturating_sub(1));
            for (at, tile) in self.wall.tiles.iter().enumerate() {
                tile.player.silence(at != self.col);
            }
            self.ui(|ui| ui.set_wall_told(true));
            self.show_focus();
        }

        /// The mouse moved.
        pub fn stir_wall(&mut self) {
            self.wall.told = Some(Instant::now());
            self.ui(|ui| ui.set_wall_told(true));
        }

        fn tick_wall(&mut self) {
            for tile in 0..self.wall.tiles.len() {
                let known = &mut self.wall.tiles[tile];
                if known.failed {
                    continue;
                }
                let state = known.player.state();
                let broke = state.error.is_some() || state.ended;
                let ran = known.playing && known.began.elapsed() > RAN;
                if broke && ran {
                    self.start_tile(tile);
                } else if broke || (!known.playing && known.began.elapsed() > PATIENCE) {
                    self.tile_failed(tile, FAILED);
                } else if !known.playing && known.drawn > 2 {
                    known.playing = true;
                    known.began = Instant::now();
                    self.change_row(tile, |row| row.shown = true);
                }
            }
            if self.wall.told.is_some_and(|told| told.elapsed() > TOLD) {
                self.wall.told = None;
                self.ui(|ui| ui.set_wall_told(false));
            }
            // What is on changes while they play.
            for tile in 0..self.wall.tiles.len() {
                let now = self.live.rows.row(self.wall.tiles[tile].at).map(|row| row.now);
                self.change_row(tile, |row| row.now = now.unwrap_or_default());
            }
        }

        pub fn wall_press(&mut self, press: Press) {
            let count = self.wall.tiles.len();
            match press {
                Press::Back => self.open(Screen::Live),
                Press::Ok => self.wall_open(self.col),
                _ => {
                    let columns = columns(count, self.width(), self.height());
                    self.hear_tile(beside(self.col, count, columns, press));
                }
            }
        }

        /// Opens a tile large, or tries again when it didn't play.
        fn wall_open(&mut self, tile: usize) {
            match self.wall.tiles.get(tile) {
                Some(known) if known.failed => self.start_tile(tile),
                Some(known) => self.wall_large(known.at),
                None => {}
            }
        }

        /// The mouse: a tile to hear it, or one of its buttons.
        pub fn wall_click(&mut self, zone: usize, tile: usize) {
            match zone {
                0 if self.wall.tiles.get(tile).is_some_and(|known| known.failed) => self.start_tile(tile),
                0 => self.hear_tile(tile),
                1 => self.wall_open(tile),
                2 => self.wall_remove(tile),
                _ => self.open(Screen::Live),
            }
        }

        pub fn wall_remove(&mut self, tile: usize) {
            if tile >= self.wall.tiles.len() {
                return;
            }
            let mut known = self.wall.tiles.remove(tile);
            let at = known.at;
            known.player.stop();
            self.wall.gone.push(known);
            self.wall.rows.remove(tile);
            self.toggle_wall(at);
            if self.wall.tiles.is_empty() {
                return self.open(Screen::Live);
            }
            self.hear_tile(if self.col > tile { self.col - 1 } else { self.col });
        }

        /// Draws the newest picture of each. The window's OpenGL context must be current.
        pub fn draw_wall(&mut self, window: &MainWindow, loader: &dyn Fn(&CStr) -> *const c_void) {
            self.free_gone();
            let size = if self.wall.large { (1920, 1080) } else { (1280, 720) };
            let mut failed = Vec::new();
            for (at, tile) in self.wall.tiles.iter_mut().enumerate() {
                if tile.failed {
                    continue;
                }
                if tile.canvas.is_none() {
                    let ready = tile.player.attach(loader).map_err(|error| error.to_string());
                    match ready.and_then(|()| Canvas::new(loader, size)) {
                        Ok(canvas) => {
                            let picture = canvas.picture();
                            tile.canvas = Some(canvas);
                            if let Some(row) = self.wall.rows.row_data(at) {
                                self.wall.rows.set_row_data(at, WallTile { picture, ..row });
                            }
                        }
                        Err(error) => {
                            eprintln!("Channels can't be drawn side by side: {error}");
                            failed.push(at);
                            continue;
                        }
                    }
                }
                if tile.canvas.as_ref().is_some_and(|canvas| canvas.paint(&tile.player, window)) {
                    tile.drawn += 1;
                }
            }
            for at in failed {
                self.tile_failed(at, "This computer can't show it here");
            }
        }

        fn free_gone(&mut self) {
            for mut tile in self.wall.gone.drain(..) {
                if let Some(canvas) = tile.canvas.take() {
                    canvas.delete();
                }
                tile.player.detach();
            }
        }

        /// The window closes, or loses its OpenGL context, which must be current.
        pub fn free_wall(&mut self) {
            self.end_wall();
            self.free_gone();
        }
    }

    #[cfg(test)]
    mod tests {
        use super::*;

        #[test]
        fn pictures_are_as_large_as_the_window_allows() {
            let shapes = [(1, 1440.0, 810.0), (2, 1440.0, 810.0), (2, 900.0, 1400.0), (3, 1440.0, 810.0)];
            assert_eq!(shapes.map(|(count, width, height)| columns(count, width, height)), [1, 2, 1, 2]);
            assert_eq!((columns(4, 1440.0, 810.0), columns(4, 3440.0, 700.0), columns(0, 10.0, 10.0)), (2, 4, 1));
        }

        #[test]
        fn arrows_stay_on_the_tiles() {
            // Two above one.
            assert_eq!(beside(1, 3, 2, Press::Down), 2);
            assert_eq!(beside(2, 3, 2, Press::Up), 0);
            assert_eq!(beside(2, 3, 2, Press::Right), 2);
            assert_eq!(beside(0, 3, 2, Press::Left), 0);
            assert_eq!(beside(1, 4, 2, Press::Right), 1);
            assert_eq!(beside(3, 4, 2, Press::Left), 2);
        }
    }
}
