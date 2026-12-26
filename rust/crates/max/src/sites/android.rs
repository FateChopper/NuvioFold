//! What `SiteActivity.kt` asks about the page it shows.

use jni::EnvUnowned;
use jni::objects::{JObject, JString};
use jni::sys::jboolean;

use super::{Site, kept};
use crate::app::post;

/// `SiteActivity.stays`: whether an address belongs to the site of the page that is open.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_SiteActivity_stays<'local>(
    mut env: EnvUnowned<'local>,
    _activity: JObject<'local>,
    home: JString<'local>,
    url: JString<'local>,
) -> jboolean {
    env.with_env(|env| {
        let site = Site::of(&home.try_to_string(env)?);
        let url = url.try_to_string(env)?;
        Ok::<_, jni::errors::Error>(site.is_some_and(|site| site.stays(&url)))
    })
    .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// `SiteActivity.key`: the address that an open page is saved with, or nothing when it is no video or channel.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_SiteActivity_key<'local>(
    mut env: EnvUnowned<'local>,
    _activity: JObject<'local>,
    url: JString<'local>,
) -> JString<'local> {
    env.with_env(|env| {
        let url = url.try_to_string(env)?;
        env.new_string(Site::of(&url).and_then(|site| site.saveable(&url)).unwrap_or_default())
    })
    .resolve::<jni::errors::ThrowRuntimeExAndDefault>()
}

/// `SiteActivity.toggle`: saves the open page, or takes it out.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_nuviomax_tv_SiteActivity_toggle<'local>(
    mut env: EnvUnowned<'local>,
    _activity: JObject<'local>,
    url: JString<'local>,
    title: JString<'local>,
) {
    let told = env.with_env(|env| Ok::<_, jni::errors::Error>((url.try_to_string(env)?, title.try_to_string(env)?)));
    if let jni::Outcome::Ok((url, title)) = told.into_outcome()
        && let Some(link) = Site::of(&url).and_then(|site| kept(site, &url, &title))
    {
        post(move |app| app.toggle_site(&link));
    }
}
