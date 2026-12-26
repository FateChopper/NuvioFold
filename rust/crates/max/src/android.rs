//! Android's entry point, and the few things only its Activity can do.

use std::sync::OnceLock;

use android_activity::AndroidApp;
use anyhow::Result;
use jni::objects::{JObject, JString, JValue};
use jni::{Env, EnvUnowned, JavaVM, jni_sig, jni_str};

use crate::Platform;

static ANDROID: OnceLock<AndroidApp> = OnceLock::new();

#[unsafe(no_mangle)]
fn android_main(android: AndroidApp) {
    let data = android.internal_data_path().expect("Android gives every app a folder");
    // Trusts the certificates this TV trusts.
    let _ = ANDROID.set(android.clone());
    let trusted = with_activity(|env, activity| {
        let context = env.new_local_ref(activity)?;
        rustls_platform_verifier::android::init_with_env(env, context)?;
        Ok(())
    });
    trusted.expect("Android's certificate check starts");
    // Android has no folder for temporary files that an app may write to.
    let _ = std::fs::create_dir_all(data.join("cache"));
    let _ = tempfile::env::override_temp_dir(&data.join("cache"));
    crate::tv_window::init(android).expect("the window opens");
    let cache = data.join("cache");
    if let Err(error) = crate::run(Platform { tv: true, data, cache }) {
        eprintln!("{error}");
    }
    // Android keeps the process for the next start, but the window can only be set up once in each.
    std::process::exit(0);
}

/// Runs with the main Activity, from any thread.
fn with_activity<T>(action: impl FnOnce(&mut Env, &JObject) -> Result<T>) -> Result<T> {
    let android = ANDROID.get().expect("set when the app starts");
    // SAFETY: both pointers stay valid for as long as the app runs.
    let vm = unsafe { JavaVM::from_raw(android.vm_as_ptr().cast()) };
    vm.attach_current_thread(|env| {
        // SAFETY: a global reference that android-activity owns, so it is only borrowed here.
        let activity = unsafe { JObject::from_raw(env, android.activity_as_ptr().cast()) };
        let activity = std::mem::ManuallyDrop::new(activity);
        action(env, &activity)
    })
}

pub fn play(request: &str) -> Result<()> {
    with_activity(|env, activity| {
        let request = env.new_string(request)?;
        env.call_method(activity, jni_str!("play"), jni_sig!((java.lang.String) -> void), &[JValue::Object(&request)])?;
        Ok(())
    })
}

/// Opens `WallActivity.kt`.
pub fn wall(request: &str) -> Result<()> {
    with_activity(|env, activity| {
        let request = env.new_string(request)?;
        env.call_method(activity, jni_str!("wall"), jni_sig!((java.lang.String) -> void), &[JValue::Object(&request)])?;
        Ok(())
    })
}

/// Opens a page of YouTube, Twitch or Kick, as `SiteActivity.kt` shows it.
pub fn site(request: &str) -> Result<()> {
    with_activity(|env, activity| {
        let request = env.new_string(request)?;
        env.call_method(activity, jni_str!("site"), jni_sig!((java.lang.String) -> void), &[JValue::Object(&request)])?;
        Ok(())
    })
}

/// Tells `MusicService.kt` what to do.
pub fn music(order: &str) -> Result<()> {
    with_activity(|env, activity| {
        let order = env.new_string(order)?;
        env.call_method(activity, jni_str!("music"), jni_sig!((java.lang.String) -> void), &[JValue::Object(&order)])?;
        Ok(())
    })
}

/// Leaves the app open behind whatever the TV shows next.
pub fn hide() -> Result<()> {
    with_activity(|env, activity| {
        env.call_method(activity, jni_str!("hide"), jni_sig!(() -> void), &[])?;
        Ok(())
    })
}

/// Hands an app file to Android, which asks the user before it installs anything.
pub fn install(file: &str) -> Result<()> {
    let started = with_activity(|env, activity| {
        let file = env.new_string(file)?;
        Ok(env
            .call_method(activity, jni_str!("install"), jni_sig!((java.lang.String) -> bool), &[JValue::Object(&file)])?
            .z()?)
    })?;
    anyhow::ensure!(started, "Android didn't take the new version");
    Ok(())
}

pub fn open_page(url: &str) {
    let opened = with_activity(|env, activity| {
        let url = env.new_string(url)?;
        Ok(env
            .call_method(activity, jni_str!("openPage"), jni_sig!((java.lang.String) -> bool), &[JValue::Object(&url)])?
            .z()?)
    });
    if !opened.unwrap_or(false) {
        crate::app::post(|app| app.toast("This TV has no app that can open that page"));
    }
}

/// The folder with the programs that came with the app. Android lets no other be run.
pub fn libraries() -> Result<std::path::PathBuf> {
    with_activity(|env, activity| {
        let info = jni_sig!(() -> android.content.pm.ApplicationInfo);
        let info = env.call_method(activity, jni_str!("getApplicationInfo"), info, &[])?.l()?;
        let folder = env.get_field(&info, jni_str!("nativeLibraryDir"), jni_sig!(java.lang.String))?.l()?;
        let folder = env.cast_local::<JString>(folder)?;
        Ok(folder.try_to_string(env)?.into())
    })
}

/// Whether this TV's clock says 8:15 PM and not 20:15.
pub fn halves_the_day() -> bool {
    with_activity(|env, activity| {
        Ok(env.call_method(activity, jni_str!("halvesTheDay"), jni_sig!(() -> bool), &[])?.z()?)
    })
    .unwrap_or(false)
}

/// Whether this TV can turn speech into words.
pub fn can_listen() -> bool {
    with_activity(|env, activity| {
        Ok(env.call_method(activity, jni_str!("canListen"), jni_sig!(() -> bool), &[])?.z()?)
    })
    .unwrap_or(false)
}

/// The kinds of HDR this TV takes: 1 for HDR10, HDR10+ or HLG, and 2 for Dolby Vision.
pub fn hdr_kinds() -> i32 {
    with_activity(|env, activity| Ok(env.call_method(activity, jni_str!("hdrKinds"), jni_sig!(() -> int), &[])?.i()?))
        .unwrap_or_default()
}

/// Opens Android's own screen that listens.
pub fn listen() {
    let listens = with_activity(|env, activity| {
        env.call_method(activity, jni_str!("listen"), jni_sig!(() -> void), &[])?;
        Ok(())
    });
    if listens.is_err() {
        crate::app::post(|app| app.toast("This TV can't listen"));
    }
}

/// `MainActivity.heard`, with the words that were said.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_MainActivity_heard<'local>(
    mut env: EnvUnowned<'local>,
    _activity: JObject<'local>,
    words: JString<'local>,
) {
    let words = env.with_env(|env| words.try_to_string(env));
    if let jni::Outcome::Ok(words) = words.into_outcome() {
        crate::app::post(move |app| app.heard(words));
    }
}
