//! Subtitle sync's calculations, called through JNI. They pass large number arrays, which JNI
//! copies in one go, while UniFFI would convert them value by value.

use std::sync::OnceLock;

use jni::JNIEnv;
use jni::errors::Result;
use jni::objects::{JByteArray, JClass, JDoubleArray, JFloatArray, JIntArray, JLongArray};
use jni::sys::{jboolean, jfloat, jint};
use nuvio_core::sync::correlation::{Center, Lags, Lines, Segment, correlate};
use nuvio_core::sync::speech::{CHUNK, Detector, State};

static DETECTOR: OnceLock<Detector> = OnceLock::new();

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
extern "system" fn Java_com_nuvio_core_NativeSync_loadSpeech(
    mut env: JNIEnv,
    _: JClass,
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
extern "system" fn Java_com_nuvio_core_NativeSync_hearSpeech(
    mut env: JNIEnv,
    _: JClass,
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
extern "system" fn Java_com_nuvio_core_NativeSync_correlate<'local>(
    mut env: JNIEnv<'local>,
    _: JClass,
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
