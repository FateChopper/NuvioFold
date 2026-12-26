//! Runs Nuvio's plugins: scripts that viewers add, which look for streams of a title. A script sees only what
//! `around.js` and `host.rs` give it, so it can reach the web but no file and no other program.

mod crypto;
mod dom;
mod host;

use std::cell::RefCell;
use std::rc::Rc;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::{Duration, Instant};

use anyhow::{Context as _, Result, anyhow};
use rquickjs::context::EvalOptions;
use rquickjs::{AsyncContext, AsyncRuntime, CatchResultExt, Ctx, Promise};
use serde_json::{Value, json};

pub use host::Web;

const AROUND: &str = include_str!("around.js");
const LIMIT: Duration = Duration::from_secs(60);
const MAX_MEMORY: usize = 192 * 1024 * 1024;
const MAX_STACK: usize = 1024 * 1024;

const FIND: &str = r"(async function() {
    var getStreams = module.exports.getStreams || globalThis.getStreams;
    if (!getStreams) throw new Error('The plugin has no getStreams');
    var args = JSON.parse(__get_call_args());
    var season = args.season == null ? undefined : args.season;
    var episode = args.episode == null ? undefined : args.episode;
    __capture_result(JSON.stringify(await getStreams(args.tmdbId, args.mediaType, season, episode) || []));
})()";

const ASK_SETTINGS: &str = r"(async function() {
    var onSettings = module.exports.onSettings || globalThis.onSettings;
    __capture_result(JSON.stringify(typeof onSettings === 'function' ? await onSettings() || [] : []));
})()";

/// A script with what it is told.
#[derive(Debug, Clone, Default)]
pub struct Plugin {
    pub id: String,
    pub code: String,
    /// What the viewer chose, as a JSON object.
    pub settings: Value,
    pub tmdb_key: String,
}

/// The title to look for.
#[derive(Debug, Clone, Default)]
pub struct Wanted {
    /// TMDB's number, or IMDb's id when that isn't known.
    pub id: String,
    pub media: String,
    pub place: Option<(i64, i64)>,
}

/// Asks a plugin for streams. The answer has the shape of an add-on's.
pub async fn find(web: &Web, plugin: Plugin, wanted: Wanted) -> Result<Vec<Value>> {
    let (season, episode) = wanted.place.unzip();
    let call = json!({ "tmdbId": wanted.id, "mediaType": wanted.media, "season": season, "episode": episode });
    let answer = run(web, plugin, call, FIND).await?;
    Ok(answer.as_array().into_iter().flatten().filter_map(stream).collect())
}

/// The rows of a plugin's own settings, as it describes them.
pub async fn settings(web: &Web, plugin: Plugin) -> Result<Vec<Value>> {
    match run(web, plugin, json!({}), ASK_SETTINGS).await? {
        Value::Array(rows) => Ok(rows),
        _ => Ok(Vec::new()),
    }
}

/// Stops the script when nobody waits for its answer any more.
struct Wait(Arc<AtomicBool>);

impl Drop for Wait {
    fn drop(&mut self) {
        self.0.store(true, Ordering::Relaxed);
    }
}

async fn run(web: &Web, plugin: Plugin, call: Value, then: &'static str) -> Result<Value> {
    let wait = Wait(Arc::default());
    let (web, left) = (web.clone(), wait.0.clone());
    let handle = tokio::runtime::Handle::current();
    // The engine stays on one thread, and a script that only counts doesn't hold up anything else.
    let answer = tokio::task::spawn_blocking(move || {
        handle.block_on(async {
            let gone = async {
                while !left.load(Ordering::Relaxed) {
                    tokio::time::sleep(Duration::from_millis(200)).await;
                }
            };
            tokio::select! {
                answer = tokio::time::timeout(LIMIT, inside(&web, &plugin, &call, then, left.clone())) => {
                    answer.map_err(|_| anyhow!("It took longer than a minute"))?
                }
                () = gone => Err(anyhow!("Nobody waits for it")),
            }
        })
    });
    let answer = answer.await.context("The plugin broke off")??;
    drop(wait);
    Ok(serde_json::from_str(&answer)?)
}

async fn inside(web: &Web, plugin: &Plugin, call: &Value, then: &str, left: Arc<AtomicBool>) -> Result<String> {
    let runtime = AsyncRuntime::new()?;
    runtime.set_memory_limit(MAX_MEMORY).await;
    runtime.set_max_stack_size(MAX_STACK).await;
    let end = Instant::now() + LIMIT;
    let stop = move || Instant::now() > end || left.load(Ordering::Relaxed);
    runtime.set_interrupt_handler(Some(Box::new(stop))).await;
    let context = AsyncContext::full(&runtime).await?;
    let answer = Rc::new(RefCell::new(None));
    let taken = answer.clone();
    let run = context.async_with(async move |ctx| -> Result<()> {
        host::give(&ctx, web, plugin, call, taken).catch(&ctx).map_err(|error| anyhow!("{error}"))?;
        script(&ctx, AROUND, "around.js")?;
        let code = format!(
            "var module = {{ exports: {{}} }}; var exports = module.exports;\n(function() {{\n{}\n}})();",
            plugin.code
        );
        script(&ctx, &code, "plugin.js")?;
        let promise: Promise = ctx.eval(then).catch(&ctx).map_err(|error| anyhow!("{error}"))?;
        promise.into_future::<()>().await.catch(&ctx).map_err(|error| anyhow!("{error}"))
    });
    run.await.map_err(|_| anyhow!("The plugin broke off"))??;
    let answer = answer.borrow_mut().take();
    answer.context("The plugin gave no answer")
}

fn script(ctx: &Ctx, code: &str, name: &str) -> Result<()> {
    let mut options = EvalOptions::default();
    // Plugins are written for a page of a browser, where this is off.
    options.strict = false;
    options.filename = Some(name.to_owned());
    ctx.eval_with_options::<(), _>(code, options).catch(ctx).map_err(|error| anyhow!("{error}"))
}

fn text(entry: &Value, name: &str) -> Option<String> {
    let text = match entry.get(name)? {
        Value::String(text) => text.trim().to_owned(),
        Value::Number(number) => number.to_string(),
        _ => return None,
    };
    // What a script makes of something it didn't mean to print.
    (!text.is_empty() && !text.contains("[object")).then_some(text)
}

/// One result of a plugin, as an add-on would describe it.
fn stream(found: &Value) -> Option<Value> {
    let url = match found.get("url")? {
        inner @ Value::Object(_) => text(inner, "url")?,
        _ => text(found, "url")?,
    };
    let detail: Vec<String> = ["quality", "size", "language"].iter().filter_map(|name| text(found, name)).collect();
    let mut hints = json!({});
    if let Some(keys) = found.pointer("/behaviorHints/clearKeys") {
        hints["clearKeys"] = keys.clone();
    }
    let headers = found.get("headers").and_then(Value::as_object).into_iter().flatten();
    let headers: serde_json::Map<String, Value> = headers
        .filter_map(|(name, value)| Some((name.trim().to_owned(), value.as_str()?.trim().into())))
        // The player asks for its own pieces.
        .filter(|(name, value): &(String, Value)| {
            !name.is_empty() && value.as_str() != Some("") && !name.eq_ignore_ascii_case("range")
        })
        .collect();
    if !headers.is_empty() {
        hints["notWebReady"] = true.into();
        hints["proxyHeaders"] = json!({ "request": headers });
    }
    Some(json!({
        "url": url,
        "name": text(found, "name").or_else(|| text(found, "title")).unwrap_or_default(),
        "description": detail.join(" • "),
        "infoHash": text(found, "infoHash"),
        "type": text(found, "type"),
        "behaviorHints": hints,
        "subtitles": found.get("subtitles").cloned().unwrap_or(json!([])),
    }))
}

#[cfg(test)]
mod tests;
