//! The native methods of the phone app's `AndroidRustEngine`. Its `RustEngine` interface explains
//! what they do. They are plain JNI, because subtitle sync passes large number arrays: JNI copies
//! those in one go, while UniFFI converts them value by value.

use std::path::Path;
use std::sync::{Arc, Mutex, OnceLock, PoisonError};

use jni::JNIEnv;
use jni::errors::Result;
use jni::objects::{JByteArray, JDoubleArray, JFloatArray, JIntArray, JLongArray, JObject, JObjectArray, JString};
use jni::sys::{jboolean, jfloat, jint, jlong};
use nuvio_core::badges::BadgePatterns;
use nuvio_core::live_guide::{Guide, GuideRequest};
use nuvio_core::sync::correlation::{Center, Lags, Lines, Segment, correlate};
use nuvio_core::sync::speech::{CHUNK, Detector, State};

static DETECTOR: OnceLock<Detector> = OnceLock::new();

/// Every badge pack used since the app started. The user rarely changes theirs.
static BADGE_PACKS: Mutex<Vec<(Vec<String>, Arc<BadgePatterns>)>> = Mutex::new(Vec::new());

/// Runs `call` and turns an error into a Java exception, unless one is already on its way.
fn or_throw<'local, T>(
    env: &mut JNIEnv<'local>,
    fallback: T,
    call: impl FnOnce(&mut JNIEnv<'local>) -> Result<T>,
) -> T {
    call(env).unwrap_or_else(|error| {
        if !env.exception_check().unwrap_or(true) {
            let _ = env.throw_new("java/lang/IllegalArgumentException", error.to_string());
        }
        fallback
    })
}

macro_rules! read_array {
    ($env:expr, $get:ident, $array:expr) => {{
        let mut values = vec![Default::default(); $env.get_array_length($array)? as usize];
        $env.$get($array, 0, &mut values)?;
        values
    }};
}

/// Loads the speech network. False when the file can't be used.
#[unsafe(no_mangle)]
extern "system" fn Java_com_nuvio_app_core_rust_AndroidRustEngine_loadSpeech(
    mut env: JNIEnv,
    _: JObject,
    weights: JByteArray,
) -> jboolean {
    or_throw(&mut env, false, |env| {
        if DETECTOR.get().is_none()
            && let Some(detector) = Detector::read(&env.convert_byte_array(&weights)?)
        {
            let _ = DETECTOR.set(detector);
        }
        Ok(DETECTOR.get().is_some())
    })
    .into()
}

/// The speech probability of 512 samples from `offset` on. Updates `state`.
#[unsafe(no_mangle)]
extern "system" fn Java_com_nuvio_app_core_rust_AndroidRustEngine_hearSpeech(
    mut env: JNIEnv,
    _: JObject,
    state: JFloatArray,
    samples: JFloatArray,
    offset: jint,
) -> jfloat {
    or_throw(&mut env, 0.0, |env| {
        let mut chunk = [0.0; CHUNK];
        env.get_float_array_region(&samples, offset, &mut chunk)?;
        let mut stored = [0.0; State::LEN];
        env.get_float_array_region(&state, 0, &mut stored)?;
        let (Some(detector), Some(mut memory)) = (DETECTOR.get(), State::read(&stored)) else {
            return Err(jni::errors::Error::NullPtr("the speech network isn't loaded"));
        };
        let probability = detector.hear(&mut memory, &chunk);
        env.set_float_array_region(&state, 0, &memory.write())?;
        Ok(probability)
    })
}

/// See [`correlate`]. Segment `i` starts at `from_frames[i]` and takes the next `lengths[i]` values
/// of `probabilities`.
#[unsafe(no_mangle)]
extern "system" fn Java_com_nuvio_app_core_rust_AndroidRustEngine_correlate<'local>(
    mut env: JNIEnv<'local>,
    _: JObject,
    from_frames: JIntArray,
    lengths: JIntArray,
    probabilities: JFloatArray,
    starts_ms: JLongArray,
    ends_ms: JLongArray,
    scales: JDoubleArray,
    min_lag: jint,
    max_lag: jint,
    per_segment: jboolean,
) -> JDoubleArray<'local> {
    or_throw(&mut env, JDoubleArray::default(), |env| {
        let from_frames: Vec<i32> = read_array!(env, get_int_array_region, &from_frames);
        let lengths: Vec<i32> = read_array!(env, get_int_array_region, &lengths);
        let probabilities: Vec<f32> = read_array!(env, get_float_array_region, &probabilities);
        let starts_ms: Vec<i64> = read_array!(env, get_long_array_region, &starts_ms);
        let ends_ms: Vec<i64> = read_array!(env, get_long_array_region, &ends_ms);
        let scales: Vec<f64> = read_array!(env, get_double_array_region, &scales);

        let mut rest = probabilities.as_slice();
        let mut segments = Vec::with_capacity(lengths.len());
        for (&from_frame, &length) in from_frames.iter().zip(&lengths) {
            let Some((probabilities, after)) = usize::try_from(length).ok().and_then(|at| rest.split_at_checked(at))
            else {
                return Err(jni::errors::Error::NullPtr("the segments are longer than their values"));
            };
            segments.push(Segment { from_frame, probabilities });
            rest = after;
        }
        let center = if per_segment == 0 { Center::Overall } else { Center::PerSegment };
        let lines = Lines { starts_ms: &starts_ms, ends_ms: &ends_ms };
        let rows = correlate(&segments, lines, &scales, Lags { min: min_lag, max: max_lag }, center);
        let out = env.new_double_array(rows.len() as jint)?;
        env.set_double_array_region(&out, 0, &rows)?;
        Ok(out)
    })
}

/// Reads the badge patterns and returns the number that `findBadges` takes. Writes 1 to
/// `unsupported` for each pattern that Kotlin has to match.
#[unsafe(no_mangle)]
extern "system" fn Java_com_nuvio_app_core_rust_AndroidRustEngine_loadBadges(
    mut env: JNIEnv,
    _: JObject,
    patterns: JObjectArray,
    unsupported: JIntArray,
) -> jint {
    or_throw(&mut env, -1, |env| {
        let patterns = read_strings(env, &patterns)?;
        let mut packs = BADGE_PACKS.lock().unwrap_or_else(PoisonError::into_inner);
        let index = packs.iter().position(|(known, _)| *known == patterns).unwrap_or_else(|| {
            let pack = Arc::new(BadgePatterns::new(patterns.clone()));
            packs.push((patterns, pack));
            packs.len() - 1
        });
        for pattern in packs[index].1.unsupported() {
            env.set_int_array_region(&unsupported, pattern as jint, &[1])?;
        }
        Ok(index as jint)
    })
}

/// The indexes of the badge patterns found in any of `texts`.
#[unsafe(no_mangle)]
extern "system" fn Java_com_nuvio_app_core_rust_AndroidRustEngine_findBadges<'local>(
    mut env: JNIEnv<'local>,
    _: JObject,
    pack: jint,
    texts: JObjectArray,
) -> JIntArray<'local> {
    or_throw(&mut env, JIntArray::default(), |env| {
        let texts = read_strings(env, &texts)?;
        let pack = {
            let packs = BADGE_PACKS.lock().unwrap_or_else(PoisonError::into_inner);
            packs.get(pack as usize).map(|(_, pack)| Arc::clone(pack))
        };
        let pack = pack.ok_or(jni::errors::Error::NullPtr("the badge pack isn't loaded"))?;
        let found: Vec<_> = pack.found_in(&texts).into_iter().map(|index| index as jint).collect();
        let out = env.new_int_array(found.len() as jint)?;
        env.set_int_array_region(&out, 0, &found)?;
        Ok(out)
    })
}

/// Reads the guide file at `source` and writes what the app needs of it to `destination`, after the
/// line `header`. False when `source` is damaged or `destination` can't be written.
#[unsafe(no_mangle)]
extern "system" fn Java_com_nuvio_app_core_rust_AndroidRustEngine_saveGuide(
    mut env: JNIEnv,
    _: JObject,
    source: JString,
    destination: JString,
    header: JString,
    ids: JString,
    names: JString,
    now_ms: jlong,
    ahead_ms: jlong,
    max_per_channel: jint,
) -> jboolean {
    or_throw(&mut env, false, |env| {
        let mut read = |text: &JString| env.get_string(text).map(String::from);
        let (source, destination, header) = (read(&source)?, read(&destination)?, read(&header)?);
        let max_per_channel = usize::try_from(max_per_channel).unwrap_or(0);
        let request = GuideRequest { ids: read(&ids)?, names: read(&names)?, now_ms, ahead_ms, max_per_channel };
        let guide = Guide::read_file(Path::new(&source), &request);
        Ok(guide.and_then(|guide| guide.write_file(Path::new(&destination), &header)).is_ok())
    })
    .into()
}

fn read_strings(env: &mut JNIEnv, array: &JObjectArray) -> Result<Vec<String>> {
    let count = env.get_array_length(array)?;
    let mut strings = Vec::with_capacity(count as usize);
    for index in 0..count {
        let string = JString::from(env.get_object_array_element(array, index)?);
        let string = env.auto_local(string);
        strings.push(env.get_string(&string)?.into());
    }
    Ok(strings)
}
