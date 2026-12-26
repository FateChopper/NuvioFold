//! Android's side is `MusicService.kt`, which also plays while another app is open.

use std::sync::{Mutex, MutexGuard, PoisonError};

use anyhow::Result;
use jni::EnvUnowned;
use jni::objects::{JClass, JString};
use jni::sys::{jint, jlong};
use serde_json::{Value, json};

use super::{Command, Order};
use crate::player::State;
use crate::store::Settings;

// As in `MusicService.kt`.
const WAITING: jint = 1;
const ENDED: jint = 2;

struct Report {
    turn: i32,
    state: State,
    on_air: String,
}

static REPORT: Mutex<Option<Report>> = Mutex::new(None);
/// The lyrics that stand in the file of the song with this turn.
static LYRICS: Mutex<Option<(i32, String)>> = Mutex::new(None);
static COMMANDS: Mutex<Vec<Command>> = Mutex::new(Vec::new());

fn lock<T>(mutex: &'static Mutex<T>) -> MutexGuard<'static, T> {
    mutex.lock().unwrap_or_else(PoisonError::into_inner)
}

fn order(order: &Value) {
    if let Err(error) = crate::android::music(&order.to_string()) {
        eprintln!("The music service didn't take an order: {error}");
    }
}

pub struct Speaker {
    /// Counts the songs, because news about the last one can come late.
    turn: i32,
}

impl Speaker {
    pub fn new() -> Result<Self> {
        lock(&COMMANDS).clear();
        // Goes on from the last speaker's count, whose news may still come.
        let turn = lock(&REPORT).as_ref().map_or(0, |report| report.turn);
        Ok(Self { turn })
    }

    pub fn tune(&self, settings: &Settings) {
        order(&json!({ "do": "even", "on": settings.even_volume }));
    }

    pub fn play(&mut self, song: &Order) {
        self.turn += 1;
        order(&json!({
            "do": "play",
            "turn": self.turn,
            "url": song.url,
            "start": (song.start.max(0.0) * 1000.0) as i64,
            "speed": song.speed,
            "live": song.live,
            "title": song.title,
            "artist": song.artist,
            "art": song.art,
        }));
    }

    pub fn stop(&mut self) {
        order(&json!({ "do": "stop" }));
    }

    pub fn set_paused(&self, paused: bool) {
        order(&json!({ "do": "pause", "paused": paused }));
    }

    pub fn seek(&self, to: f64) {
        order(&json!({ "do": "seek", "to": (to.max(0.0) * 1000.0) as i64 }));
    }

    pub fn set_speed(&self, speed: f64) {
        order(&json!({ "do": "speed", "speed": speed }));
    }

    /// The TV has a volume of its own.
    pub fn set_volume(&self, _percent: u32) {}

    pub fn state(&mut self) -> State {
        let report = lock(&REPORT);
        let mine = report.as_ref().filter(|report| report.turn == self.turn);
        mine.map_or(State { waiting: true, ..State::default() }, |report| report.state.clone())
    }

    /// The song that a station plays now, when it says so.
    pub fn now_on_air(&self) -> Option<String> {
        let report = lock(&REPORT);
        report.as_ref().filter(|report| report.turn == self.turn).map(|report| report.on_air.clone())
    }

    /// The lyrics that stand in the file.
    pub fn lyrics(&self) -> Option<String> {
        lock(&LYRICS).as_ref().filter(|(turn, _)| *turn == self.turn).map(|(_, text)| text.clone())
    }

    pub fn take_commands(&mut self) -> Vec<Command> {
        std::mem::take(&mut lock(&COMMANDS))
    }
}

impl Drop for Speaker {
    fn drop(&mut self) {
        order(&json!({ "do": "end" }));
    }
}

/// `MusicService.report`, a few times a second.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_MusicService_report<'local>(
    mut env: EnvUnowned<'local>,
    _class: JClass<'local>,
    turn: jint,
    position: jlong,
    duration: jlong,
    flags: jint,
    error: JString<'local>,
    on_air: JString<'local>,
) {
    let both = env.with_env(|env| Ok::<_, jni::errors::Error>((error.try_to_string(env)?, on_air.try_to_string(env)?)));
    let jni::Outcome::Ok((error, on_air)) = both.into_outcome() else { return };
    let state = State {
        position: position as f64 / 1000.0,
        duration: duration as f64 / 1000.0,
        waiting: flags & WAITING != 0,
        ended: flags & ENDED != 0,
        error: (!error.is_empty()).then_some(error),
        ..State::default()
    };
    *lock(&REPORT) = Some(Report { turn, state, on_air });
}

/// `MusicService.lyrics`, once the file was opened and has some.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_MusicService_lyrics<'local>(
    mut env: EnvUnowned<'local>,
    _class: JClass<'local>,
    turn: jint,
    text: JString<'local>,
) {
    let read = env.with_env(|env| text.try_to_string(env)).into_outcome();
    if let jni::Outcome::Ok(text) = read {
        *lock(&LYRICS) = Some((turn, text));
    }
}

/// `MusicService.command`: a button of the TV's own controls, or another app that wants to be heard.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_MusicService_command<'local>(
    _env: EnvUnowned<'local>,
    _class: JClass<'local>,
    what: jint,
) {
    let command = match what {
        0 => Command::Next,
        1 => Command::Previous,
        2 => Command::Paused(false),
        3 => Command::Paused(true),
        _ => Command::Stop,
    };
    lock(&COMMANDS).push(command);
}
