//! Android's own player, in `PlayerActivity.kt`. It has its own controls, so here the app only
//! starts it and listens.

use std::sync::Mutex;
use std::sync::atomic::{AtomicBool, Ordering};

use anyhow::Result;
use jni::EnvUnowned;
use jni::objects::{JByteArray, JObject, JString};
use jni::sys::{jboolean, jfloat, jint, jlong};
use nuvio_translate::captions::Cue;
use nuvio_translate::languages::Language;
use serde_json::json;

use crate::choice;
use crate::dictionary;
use crate::hearing;
use crate::motion::Smooth;
use crate::panels::Tuning;
use crate::settings::{SUBTITLE_COLOURS, SUBTITLE_LIFTS, SUBTITLE_SIZES};
use crate::store::Settings;
use crate::translation::{self, Source, State as Progress};

use crate::intros::Span;

use crate::party;
use crate::together;

use super::{Chapter, PlayRequest, State, Track};

static REPORT: Mutex<Option<State>> = Mutex::new(None);
/// What was changed in the player: a name and its new value as JSON.
static CHANGES: Mutex<Vec<(String, String)>> = Mutex::new(Vec::new());
/// The parts that can be skipped, as JSON.
static SPANS: Mutex<String> = Mutex::new(String::new());
/// The party went on to another video.
static CLOSE: AtomicBool = AtomicBool::new(false);
static CHAPTERS: Mutex<Vec<Chapter>> = Mutex::new(Vec::new());

pub struct Player;

impl Player {
    pub fn new(_redraw: impl Fn() + Send + Sync + 'static) -> Result<Self> {
        Ok(Self)
    }

    pub fn play(&mut self, request: &PlayRequest) {
        *report() = None;
        CLOSE.store(false, Ordering::Relaxed);
        lock(&CHAPTERS).clear();
        lock(&SPANS).clear();
        let headers: serde_json::Map<_, _> =
            request.headers.iter().map(|(name, value)| (name.clone(), json!(value))).collect();
        let subtitles: Vec<_> = request
            .subtitles
            .iter()
            .map(|subtitle| json!({ "url": subtitle.url, "language": subtitle.language, "name": subtitle.name }))
            .collect();
        let colours: Vec<_> =
            SUBTITLE_COLOURS.iter().map(|(name, colour)| json!({ "name": name, "colour": colour })).collect();
        let motion: Vec<_> = crate::motion::choices(&request.settings)
            .iter()
            .map(|choice| json!({ "name": choice.name(), "on": *choice != Smooth::Off, "rate": choice.rate() }))
            .collect();
        let mut wanted = json!({
            "url": request.url,
            "headers": headers,
            "start": request.start.max(0.0),
            "title": request.title,
            "subtitle": request.subtitle,
            "about": request.about,
            "facts": request.facts,
            "subtitles": subtitles,
            "audioLanguage": request.audio_language,
            "subtitleLanguage": request.subtitle_language,
            "settings": request.settings,
            "lists": { "sizes": SUBTITLE_SIZES, "lifts": SUBTITLE_LIFTS, "colours": colours, "motion": motion },
            "upscaling": request.settings.upscaling,
            "sharpness": request.settings.sharpness,
            "anime": request.anime,
            "models": request.models,
            "loading": request.loading.describe(),
        });
        if let Some(wanted) = wanted.as_object_mut() {
            wanted.extend(request.extra.clone());
        }
        let request = wanted;
        if let Err(error) = crate::android::play(&request.to_string()) {
            *report() = Some(State { error: Some(error.to_string()), ..State::default() });
        }
    }

    pub fn state(&mut self) -> State {
        report().clone().unwrap_or(State { waiting: true, ..State::default() })
    }

    /// Forgets how the last video ended, or the next one would seem to end the same way at once.
    pub fn stop(&mut self) {
        *report() = None;
    }

    /// Asks the player to close, which `state` then reports.
    pub fn close() {
        CLOSE.store(true, Ordering::Relaxed);
    }

    // Android's player does these itself.
    pub fn add_subtitles(&self, _request: &PlayRequest) {}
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
        lock(&CHAPTERS).clone()
    }

    /// The app reads them from the file itself, because Media3 doesn't.
    pub fn set_chapters(chapters: Vec<Chapter>) {
        *lock(&CHAPTERS) = chapters;
    }

    pub fn set_spans(spans: &[Span]) {
        let spans: Vec<_> = spans
            .iter()
            .map(|span| json!({ "kind": format!("{:?}", span.kind).to_lowercase(), "start": span.start, "end": span.end }))
            .collect();
        *lock(&SPANS) = json!(spans).to_string();
    }

    pub fn take_changes(&self) -> Vec<(String, String)> {
        std::mem::take(&mut lock(&CHANGES))
    }
}

fn lock<T>(mutex: &'static Mutex<T>) -> std::sync::MutexGuard<'static, T> {
    mutex.lock().unwrap_or_else(std::sync::PoisonError::into_inner)
}

fn report() -> std::sync::MutexGuard<'static, Option<State>> {
    lock(&REPORT)
}

/// `PlayerActivity.change`.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_PlayerActivity_change<'local>(
    mut env: EnvUnowned<'local>,
    _activity: JObject<'local>,
    name: JString<'local>,
    value: JString<'local>,
) {
    let both = env.with_env(|env| Ok::<_, jni::errors::Error>((name.try_to_string(env)?, value.try_to_string(env)?)));
    if let jni::Outcome::Ok(change) = both.into_outcome() {
        lock(&CHANGES).push(change);
    }
}

/// `PlayerActivity.spans`. Empty until they are known.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_PlayerActivity_spans<'local>(
    mut env: EnvUnowned<'local>,
    _activity: JObject<'local>,
) -> JString<'local> {
    let text = lock(&SPANS).clone();
    env.with_env(|env| env.new_string(&text)).resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// `PlayerActivity.chapters`. Empty until they are known.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_PlayerActivity_chapters<'local>(
    mut env: EnvUnowned<'local>,
    _activity: JObject<'local>,
) -> JString<'local> {
    let chapters: Vec<_> = lock(&CHAPTERS)
        .iter()
        .map(|chapter| json!({ "title": chapter.title, "start": chapter.start, "kind": super::chapter_kind(&chapter.title) }))
        .collect();
    let text = if chapters.is_empty() { String::new() } else { json!(chapters).to_string() };
    env.with_env(|env| env.new_string(&text)).resolve::<jni::errors::ThrowRuntimeExAndDefault>()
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
        episode: (how == 5).then(|| error.parse().ok()).flatten(),
        streams: how == 6,
        previous: how == 7,
        error: (how == 4).then_some(error),
        ..State::default()
    });
}

/// `PlayerActivity.party`, a few times a second: how the player stands, and what it has to do to stay with the others.
/// The flags are paused, waiting, started and ended.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_PlayerActivity_party<'local>(
    mut env: EnvUnowned<'local>,
    _activity: JObject<'local>,
    position: jlong,
    duration: jlong,
    flags: jint,
    speed: jfloat,
) -> JString<'local> {
    let orders = party::follow(party::Shown {
        position: position as f64 / 1000.0,
        duration: duration as f64 / 1000.0,
        paused: flags & 1 != 0,
        waiting: flags & 2 != 0,
        started: flags & 4 != 0,
        ended: flags & 8 != 0,
        speed: f64::from(speed),
    });
    let text = json!({
        "seek": orders.seek.map(|seconds| (seconds * 1000.0) as i64),
        "paused": orders.paused,
        "speed": orders.speed,
        "close": CLOSE.swap(false, Ordering::Relaxed),
        "guest": party::seen().is_some_and(|seen| seen.in_step && !seen.host),
        "line": party::line(),
        "note": party::take_note(),
        "summary": together::summary(),
    })
    .to_string();
    env.with_env(|env| env.new_string(&text)).resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// `PlayerActivity.act`: someone paused, started or moved the video. False when only the host may.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_PlayerActivity_act<'local>(
    _env: EnvUnowned<'local>,
    _activity: JObject<'local>,
    paused: jboolean,
    position: jlong,
    speed: jfloat,
) -> jboolean {
    let allowed = party::act(paused, position as f64 / 1000.0, f64::from(speed));
    if !allowed {
        party::note(party::HOST_ONLY.into());
    }
    allowed
}

/// `Words.pick`: what to translate, for a list of tracks as JSON. `to` is the language, or empty for the one that is
/// missing. The answer is empty, or holds the language and the track to translate.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_Words_pick<'local>(
    mut env: EnvUnowned<'local>,
    _words: JObject<'local>,
    tracks: JString<'local>,
    wanted: JString<'local>,
    to: JString<'local>,
) -> JString<'local> {
    env.with_env(|env| {
        let tracks = tracks.try_to_string(env)?;
        let answer = pick(&tracks, &wanted.try_to_string(env)?, &to.try_to_string(env)?).unwrap_or_default();
        env.new_string(&answer)
    })
    .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

fn pick(tracks: &str, wanted: &str, to: &str) -> Option<String> {
    let tracks: Vec<serde_json::Value> = serde_json::from_str(tracks).ok()?;
    let track = |(id, track): (usize, &serde_json::Value)| Track {
        id: id as i64,
        audio: track["audio"].as_bool() == Some(true),
        selected: track["selected"].as_bool() == Some(true),
        whole: track["whole"].as_bool() == Some(true),
        language: track["language"].as_str().unwrap_or_default().to_owned(),
        file: track["file"].as_str().filter(|file| !file.is_empty()).map(str::to_owned),
        ..Track::default()
    };
    let tracks: Vec<Track> = tracks.iter().enumerate().map(track).collect();
    let to = if to.is_empty() { choice::missing(&tracks, wanted)? } else { Language::find(to)? };
    let source = choice::best(&tracks, to)?;
    Some(json!({ "to": to.code, "name": to.name, "track": source.id }).to_string())
}

/// `Words.languages`: all of them, with the viewer's own first.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_Words_languages<'local>(
    mut env: EnvUnowned<'local>,
    _words: JObject<'local>,
    wanted: JString<'local>,
) -> JString<'local> {
    env.with_env(|env| {
        let all = choice::choices(&wanted.try_to_string(env)?);
        let all: Vec<_> = all
            .iter()
            .map(|language| json!({ "code": language.code, "name": language.name, "own": language.own_name }))
            .collect();
        env.new_string(json!(all).to_string())
    })
    .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// `Words.translate`: starts to translate. `url` is an add-on's file, or empty when the player hands over the lines.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_Words_translate<'local>(
    mut env: EnvUnowned<'local>,
    _words: JObject<'local>,
    to: JString<'local>,
    from: JString<'local>,
    url: JString<'local>,
) {
    let texts = env.with_env(|env| {
        Ok::<_, jni::errors::Error>((to.try_to_string(env)?, from.try_to_string(env)?, url.try_to_string(env)?))
    });
    if let jni::Outcome::Ok((to, from, url)) = texts.into_outcome()
        && let Some(to) = Language::find(&to)
    {
        let source = if url.is_empty() { Source::Video } else { Source::File(url) };
        translation::start(to, Language::find(&from), source);
    }
}

/// `Words.halt`.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_Words_halt<'local>(_env: EnvUnowned<'local>, _words: JObject<'local>) {
    translation::stop();
}

/// `Words.add`: a line of the video itself, in milliseconds.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_Words_add<'local>(
    mut env: EnvUnowned<'local>,
    _words: JObject<'local>,
    start: jlong,
    end: jlong,
    text: JString<'local>,
) {
    let text = env.with_env(|env| text.try_to_string(env));
    if let jni::Outcome::Ok(text) = text.into_outcome() {
        translation::add(vec![Cue { start, end, text }]);
    }
}

/// `Words.line`: the translated line at this millisecond of the subtitle.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_Words_line<'local>(
    mut env: EnvUnowned<'local>,
    _words: JObject<'local>,
    at: jlong,
) -> JString<'local> {
    translation::at(at);
    let line = translation::line(at);
    env.with_env(|env| env.new_string(&line)).resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// `Words.progress`: the percentage while the models load, 100 once it works, or why it doesn't.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_Words_progress<'local>(
    mut env: EnvUnowned<'local>,
    _words: JObject<'local>,
) -> JString<'local> {
    let text = match translation::state() {
        Some(Progress::Loading(share)) => share.min(99).to_string(),
        Some(Progress::Failed(problem)) => problem,
        Some(Progress::Working) if translation::version() == 0 => "99".into(),
        Some(Progress::Working) => "100".into(),
        None => String::new(),
    };
    env.with_env(|env| env.new_string(&text)).resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// `Dictionary.split`: the words of a line, one in each line.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_Dictionary_split<'local>(
    mut env: EnvUnowned<'local>,
    _dictionary: JObject<'local>,
    line: JString<'local>,
) -> JString<'local> {
    env.with_env(|env| {
        let words = dictionary::words(&line.try_to_string(env)?).join("\n");
        env.new_string(&words)
    })
    .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// `Dictionary.meanings`: a row in each line, with its text, its value and the word to look up. Waits for the answer.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_Dictionary_meanings<'local>(
    mut env: EnvUnowned<'local>,
    _dictionary: JObject<'local>,
    word: JString<'local>,
    language: JString<'local>,
) -> JString<'local> {
    env.with_env(|env| {
        let (word, language) = (word.try_to_string(env)?, language.try_to_string(env)?);
        let rows = translation::look(&word, &language).unwrap_or_else(|error| {
            eprintln!("No meaning for a word: {error}");
            vec![dictionary::Line { text: error.to_string(), ..Default::default() }]
        });
        let row = |row: &dictionary::Line| [&*row.text, &row.value, &row.word].join("\t");
        env.new_string(rows.iter().map(row).collect::<Vec<_>>().join("\n"))
    })
    .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// `Words.hear`: a second or so of the video's sound, from this millisecond on.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_Words_hear<'local>(
    mut env: EnvUnowned<'local>,
    _words: JObject<'local>,
    from: jlong,
    sound: JByteArray<'local>,
    rate: jint,
    channels: jint,
    floating: jboolean,
) {
    let bytes = env.with_env(|env| env.convert_byte_array(&sound));
    if let jni::Outcome::Ok(bytes) = bytes.into_outcome() {
        hearing::hear_all(from as f64, &bytes, rate.max(1) as u32, channels.max(1) as usize, floating);
    }
}

/// `Words.place`: where the lines of an add-on's file belong, as "rate shift" with the shift in milliseconds, then
/// whether more sound would help.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_Words_place<'local>(
    mut env: EnvUnowned<'local>,
    _words: JObject<'local>,
    url: JString<'local>,
    language: JString<'local>,
) -> JString<'local> {
    env.with_env(|env| {
        let url = url.try_to_string(env)?;
        let language = Language::find(&language.try_to_string(env)?).map(|language| language.code);
        let fit = hearing::place(&url, language).unwrap_or_default();
        env.new_string(format!("{} {} {}", fit.scale, fit.shift_ms, hearing::wants_more(&url)))
    })
    .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// `PlayerActivity.lines`: the lines of the panel for watching together.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_PlayerActivity_lines<'local>(
    mut env: EnvUnowned<'local>,
    _activity: JObject<'local>,
) -> JString<'local> {
    let lines: Vec<_> = together::lines()
        .into_iter()
        .map(|(title, value, line)| {
            let (press, stay) = match line {
                together::Line::Tell => (false, true),
                together::Line::Say(_) | together::Line::Leave => (true, false),
                _ => (true, true),
            };
            json!({ "title": title, "value": value, "press": press, "stay": stay })
        })
        .collect();
    let text = json!(lines).to_string();
    env.with_env(|env| env.new_string(&text)).resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}
