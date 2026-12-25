//! Android's own player, in `PlayerActivity.kt`. It has its own controls, so here the app only
//! starts it and listens.

use std::sync::Mutex;

use anyhow::Result;
use jni::EnvUnowned;
use jni::objects::{JObject, JString};
use jni::sys::{jint, jlong};
use serde_json::json;

use crate::panels::Tuning;
use crate::store::Settings;

use super::{Chapter, PlayRequest, State, Track};

static REPORT: Mutex<Option<State>> = Mutex::new(None);

pub struct Player;

impl Player {
    pub fn new(_redraw: impl Fn() + Send + Sync + 'static) -> Result<Self> {
        Ok(Self)
    }

    pub fn play(&mut self, request: &PlayRequest) {
        *report() = None;
        let headers: serde_json::Map<_, _> =
            request.headers.iter().map(|(name, value)| (name.clone(), json!(value))).collect();
        let subtitles: Vec<_> = request
            .subtitles
            .iter()
            .map(|subtitle| json!({ "url": subtitle.url, "language": subtitle.language, "name": subtitle.name }))
            .collect();
        let request = json!({
            "url": request.url,
            "headers": headers,
            "start": request.start.max(0.0),
            "title": request.title,
            "subtitle": request.subtitle,
            "subtitles": subtitles,
            "hasNext": request.has_next,
            "audioLanguage": request.audio_language,
            "subtitleLanguage": request.subtitle_language,
            "subtitleSize": request.settings.subtitle_size,
            "upscaling": request.settings.upscaling,
            "anime": request.anime,
            "loading": request.loading.describe(),
        });
        if let Err(error) = crate::android::play(&request.to_string()) {
            *report() = Some(State { error: Some(error.to_string()), ..State::default() });
        }
    }

    pub fn state(&mut self) -> State {
        report().clone().unwrap_or(State { waiting: true, ..State::default() })
    }

    // Android's player does these itself.
    pub fn add_subtitles(&self, _request: &PlayRequest) {}
    pub fn stop(&mut self) {}
    pub fn set_paused(&self, _paused: bool) {}
    pub fn seek(&self, _position: f64) {}
    pub fn set_speed(&self, _speed: f64) {}
    pub fn select(&self, _audio: bool, _track: Option<i64>) {}

    pub fn speed(&self) -> f64 {
        1.0
    }

    pub fn change_volume(&self, _by: f64, _most: u32) -> f64 {
        100.0
    }

    pub fn toggle_mute(&self) -> bool {
        false
    }

    pub fn tune(&self, _tuning: &Tuning, _settings: &Settings, _colour: &str) {}

    pub fn facts(&self) -> Vec<(String, String)> {
        Vec::new()
    }

    pub fn tracks(&self) -> Vec<Track> {
        Vec::new()
    }

    pub fn chapters(&self) -> Vec<Chapter> {
        Vec::new()
    }
}

fn report() -> std::sync::MutexGuard<'static, Option<State>> {
    REPORT.lock().unwrap_or_else(std::sync::PoisonError::into_inner)
}

/// `PlayerActivity.report`. The numbers are the constants at the end of that class.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_PlayerActivity_report<'local>(
    mut env: EnvUnowned<'local>,
    _activity: JObject<'local>,
    how: jint,
    position: jlong,
    duration: jlong,
    error: JString<'local>,
) {
    let error = env.with_env(|env| error.try_to_string(env)).into_outcome();
    let error = if let jni::Outcome::Ok(text) = error { text } else { String::new() };
    *report() = Some(State {
        position: position as f64 / 1000.0,
        duration: duration as f64 / 1000.0,
        closed: how == 1,
        ended: how == 2,
        next: how == 3,
        error: (how == 4).then_some(error),
        ..State::default()
    });
}
