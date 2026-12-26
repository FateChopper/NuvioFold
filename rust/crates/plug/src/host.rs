//! What a script can call of this app. `around.js` builds the usual things of a browser on top of it.

use std::cell::RefCell;
use std::rc::Rc;
use std::time::Duration;

use anyhow::{Context as _, Result, bail};
use base64::Engine;
use base64::prelude::BASE64_STANDARD;
use reqwest::header::{HeaderName, HeaderValue, USER_AGENT};
use reqwest::{Client, Method, Url, redirect};
use rquickjs::function::{Async, Rest};
use rquickjs::{Coerced, Ctx, Function, Object, Value};
use serde_json::json;

use crate::Plugin;
use crate::crypto::{self, hex, unhex};
use crate::dom::Pages;

const MAX_ANSWER: usize = 24 * 1024 * 1024;
const MAX_HEADER: usize = 8 * 1024;
const MAX_SLEEP: f64 = 60_000.0;
const BROWSER: &str =
    concat!("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 NuvioMax/", env!("CARGO_PKG_VERSION"));

/// How scripts reach the web.
#[derive(Clone)]
pub struct Web {
    following: Client,
    staying: Client,
}

impl Web {
    pub fn new() -> Result<Self> {
        let client = |policy| {
            Client::builder()
                .redirect(policy)
                .connect_timeout(Duration::from_secs(15))
                .timeout(Duration::from_secs(45))
                .build()
        };
        Ok(Self { following: client(redirect::Policy::default())?, staying: client(redirect::Policy::none())? })
    }

    async fn fetch(&self, ask: Ask) -> Result<String> {
        let url = Url::parse(&ask.url)?;
        if !matches!(url.scheme(), "http" | "https") {
            bail!("Only web addresses can be opened");
        }
        let client = if ask.follow { &self.following } else { &self.staying };
        let mut request = client.request(Method::from_bytes(ask.method.to_uppercase().as_bytes())?, url);
        let headers: serde_json::Map<String, serde_json::Value> = serde_json::from_str(&ask.headers)?;
        let mut named = false;
        for (name, value) in &headers {
            // The answer is unpacked here, so a script can't choose how it is packed.
            let Ok(name) = HeaderName::from_bytes(name.trim().as_bytes()) else { continue };
            let Some(Ok(value)) = value.as_str().map(HeaderValue::from_str) else { continue };
            if ["accept-encoding", "content-length", "host"].contains(&name.as_str()) {
                continue;
            }
            named |= name == USER_AGENT;
            request = request.header(name, value);
        }
        if !named {
            request = request.header(USER_AGENT, BROWSER);
        }
        request = match ask.kind.as_str() {
            "text" => request.body(ask.body),
            "base64" => request.body(BASE64_STANDARD.decode(ask.body)?),
            _ => request,
        };
        let mut response = request.send().await.map_err(reqwest::Error::without_url)?;
        let mut headers = serde_json::Map::new();
        for name in response.headers().keys() {
            let values = response.headers().get_all(name).iter().map(|value| String::from_utf8_lossy(value.as_bytes()));
            let mut value = values.collect::<Vec<_>>().join(", ");
            if value.len() > MAX_HEADER {
                value.truncate(value.floor_char_boundary(MAX_HEADER));
            }
            headers.insert(name.as_str().to_owned(), value.into());
        }
        let (status, url) = (response.status(), response.url().to_string());
        let mut body = Vec::new();
        while let Some(chunk) = response.chunk().await.map_err(reqwest::Error::without_url)? {
            if body.len() + chunk.len() > MAX_ANSWER {
                bail!("The answer is too large");
            }
            body.extend_from_slice(&chunk);
        }
        Ok(json!({
            "ok": status.is_success(),
            "status": status.as_u16(),
            "statusText": status.canonical_reason().unwrap_or_default(),
            "url": url,
            "body": String::from_utf8_lossy(&body),
            "bodyBase64": BASE64_STANDARD.encode(&body),
            "headers": headers,
        })
        .to_string())
    }
}

struct Ask {
    url: String,
    method: String,
    headers: String,
    kind: String,
    body: String,
    follow: bool,
}

/// What a script passed, read as text. Nothing is an empty text.
struct Given<'js>(Vec<Value<'js>>);

impl Given<'_> {
    fn text(&self, at: usize) -> String {
        let Some(value) = self.0.get(at).filter(|value| !value.is_undefined() && !value.is_null()) else {
            return String::new();
        };
        value.get::<Coerced<String>>().map(|text| text.0).unwrap_or_default()
    }

    fn number(&self, at: usize) -> f64 {
        self.0.get(at).and_then(Value::as_number).unwrap_or_default()
    }

    fn bytes(&self, at: usize) -> Result<Vec<u8>> {
        unhex(&self.text(at))
    }
}

/// Gives the script a function that can fail, which it sees as an error it can catch.
fn function<'js>(
    ctx: &Ctx<'js>,
    into: &Object<'js>,
    name: &str,
    run: impl Fn(&Given<'js>) -> Result<serde_json::Value> + 'js,
) -> rquickjs::Result<()> {
    let call = move |ctx: Ctx<'js>, given: Rest<Value<'js>>| -> rquickjs::Result<Value<'js>> {
        match run(&Given(given.0)) {
            Ok(serde_json::Value::String(text)) => Ok(rquickjs::String::from_str(ctx, &text)?.into_value()),
            Ok(serde_json::Value::Bool(yes)) => Ok(Value::new_bool(ctx, yes)),
            Ok(_) => Ok(Value::new_undefined(ctx)),
            Err(error) => Err(rquickjs::Exception::throw_message(&ctx, &error.to_string())),
        }
    };
    into.set(name, Function::new(ctx.clone(), call)?)
}

/// Text of single bytes, as `atob` gives it.
fn from_base64(text: &str) -> Result<String> {
    let known = |byte: &u8| byte.is_ascii_alphanumeric() || matches!(byte, b'+' | b'/');
    let letters: Vec<u8> = text.bytes().filter(known).collect();
    let bytes = base64::prelude::BASE64_STANDARD_NO_PAD.decode(&letters).or_else(|_| {
        // A last letter that holds more than it should.
        let lenient = base64::engine::GeneralPurposeConfig::new()
            .with_decode_allow_trailing_bits(true)
            .with_decode_padding_mode(base64::engine::DecodePaddingMode::Indifferent);
        base64::engine::GeneralPurpose::new(&base64::alphabet::STANDARD, lenient).decode(&letters)
    });
    Ok(bytes.context("InvalidCharacterError")?.into_iter().map(char::from).collect())
}

fn to_base64(text: &str) -> Result<String> {
    let bytes = text.chars().map(|letter| u8::try_from(u32::from(letter)));
    Ok(BASE64_STANDARD.encode(bytes.collect::<Result<Vec<_>, _>>().context("InvalidCharacterError")?))
}

fn parts(address: &str) -> serde_json::Value {
    let Ok(url) = Url::parse(address) else {
        return json!({ "protocol": "", "host": "", "hostname": "", "port": "", "pathname": "/", "search": "", "hash": "" });
    };
    let host = url.host_str().unwrap_or_default();
    let port = url.port().map(|port| port.to_string()).unwrap_or_default();
    json!({
        "protocol": format!("{}:", url.scheme()),
        "host": if port.is_empty() { host.to_owned() } else { format!("{host}:{port}") },
        "hostname": host,
        "port": port,
        "pathname": url.path(),
        "search": url.query().filter(|query| !query.is_empty()).map(|query| format!("?{query}")).unwrap_or_default(),
        "hash": url.fragment().filter(|hash| !hash.is_empty()).map(|hash| format!("#{hash}")).unwrap_or_default(),
    })
}

pub fn give<'js>(
    ctx: &Ctx<'js>,
    web: &Web,
    plugin: &Plugin,
    call: &serde_json::Value,
    answer: Rc<RefCell<Option<String>>>,
) -> rquickjs::Result<()> {
    let globals = ctx.globals();
    let console = Object::new(ctx.clone())?;
    for name in ["log", "error", "warn", "info", "debug"] {
        // Shown only to whoever writes a plugin, since addresses in it can hold a key.
        let id = plugin.id.clone();
        function(ctx, &console, name, move |given| {
            if std::env::var_os("NUVIO_MAX_PLUGINS").is_some() {
                let words: Vec<String> = (0..given.0.len()).map(|at| given.text(at)).collect();
                eprintln!("{id}: {}", words.join(" "));
            }
            Ok(().into())
        })?;
    }
    globals.set("console", console)?;

    let settings = if plugin.settings.is_object() { plugin.settings.to_string() } else { "{}".to_owned() };
    for (name, text) in [
        ("__get_scraper_id", plugin.id.clone()),
        ("__get_scraper_settings", settings),
        ("__get_tmdb_api_key", plugin.tmdb_key.clone()),
        ("__get_call_args", call.to_string()),
    ] {
        function(ctx, &globals, name, move |_| Ok(text.clone().into()))?;
    }
    function(ctx, &globals, "__capture_result", move |given| {
        *answer.borrow_mut() = Some(given.text(0));
        Ok(().into())
    })?;

    let sleep = |given: Rest<Value<'js>>| {
        let time = Given(given.0).number(0).clamp(0.0, MAX_SLEEP);
        async move { tokio::time::sleep(Duration::from_secs_f64(time / 1000.0)).await }
    };
    globals.set("__plugin_sleep", Function::new(ctx.clone(), Async(sleep))?)?;
    let web = web.clone();
    let fetch = move |given: Rest<Value<'js>>| {
        let given = Given(given.0);
        let follow = given.0.get(5).and_then(Value::as_bool).unwrap_or(true);
        let ask = Ask {
            url: given.text(0),
            method: given.text(1),
            headers: given.text(2),
            kind: given.text(3),
            body: given.text(4),
            follow,
        };
        let (web, url) = (web.clone(), ask.url.clone());
        async move {
            web.fetch(ask).await.unwrap_or_else(|error| {
                json!({
                    "ok": false, "status": 0, "statusText": error.to_string(), "url": url,
                    "body": "", "bodyBase64": "", "headers": {},
                })
                .to_string()
            })
        }
    };
    globals.set("__native_fetch", Function::new(ctx.clone(), Async(fetch))?)?;

    function(ctx, &globals, "__parse_url", |given| Ok(parts(&given.text(0)).to_string().into()))?;
    function(ctx, &globals, "atob", |given| Ok(from_base64(&given.text(0))?.into()))?;
    function(ctx, &globals, "btoa", |given| Ok(to_base64(&given.text(0))?.into()))?;
    give_crypto(ctx, &globals)?;
    give_pages(ctx, &globals)
}

fn give_crypto<'js>(ctx: &Ctx<'js>, globals: &Object<'js>) -> rquickjs::Result<()> {
    function(ctx, globals, "__crypto_get_random_values_hex", |given| {
        let mut bytes = vec![0; (given.number(0).max(0.0) as usize).min(65_536)];
        rand::RngCore::fill_bytes(&mut rand::rng(), &mut bytes);
        Ok(hex(&bytes).into())
    })?;
    function(ctx, globals, "__crypto_digest_hex_raw", |given| {
        Ok(hex(&crypto::digest(&given.text(0), &given.bytes(1)?)?).into())
    })?;
    function(ctx, globals, "__crypto_hmac_hex_raw", |given| {
        Ok(hex(&crypto::hmac(&given.text(0), &given.bytes(1)?, &given.bytes(2)?)?).into())
    })?;
    function(ctx, globals, "__crypto_pbkdf2_hex", |given| {
        let (rounds, bits) = (given.number(2) as u32, given.number(3) as usize);
        Ok(hex(&crypto::pbkdf2(&given.bytes(0)?, &given.bytes(1)?, rounds, bits, &given.text(4))?).into())
    })?;
    for (name, encrypt) in [("__crypto_aes_encrypt_hex", true), ("__crypto_aes_decrypt_hex", false)] {
        function(ctx, globals, name, move |given| {
            let done = crypto::aes(encrypt, &given.text(0), &given.bytes(1)?, &given.bytes(2)?, &given.bytes(3)?);
            Ok(hex(&done?).into())
        })?;
    }
    function(ctx, globals, "__crypto_sign_hex", |given| {
        Ok(hex(&crypto::sign(&given.text(0), &given.bytes(1)?, &given.bytes(2)?)?).into())
    })?;
    function(ctx, globals, "__crypto_verify_hex", |given| {
        Ok(crypto::verify(&given.text(0), &given.bytes(1)?, &given.bytes(2)?, &given.bytes(3)?).into())
    })?;
    // Older plugins call these by name, and get an empty text when something is wrong.
    function(ctx, globals, "__crypto_digest_hex", |given| {
        Ok(crypto::digest(&given.text(0), given.text(1).as_bytes()).map(|hash| hex(&hash)).unwrap_or_default().into())
    })?;
    function(ctx, globals, "__crypto_hmac_hex", |given| {
        let hash = crypto::hmac(&given.text(0), given.text(1).as_bytes(), given.text(2).as_bytes());
        Ok(hash.map(|hash| hex(&hash)).unwrap_or_default().into())
    })?;
    function(ctx, globals, "__crypto_base64_encode", |given| Ok(BASE64_STANDARD.encode(given.text(0)).into()))?;
    function(ctx, globals, "__crypto_base64_decode", |given| {
        let text = from_base64(&given.text(0).replace('-', "+").replace('_', "/")).unwrap_or_default();
        let bytes: Vec<u8> = text.chars().map(|letter| letter as u8).collect();
        Ok(String::from_utf8_lossy(&bytes).into())
    })?;
    function(ctx, globals, "__crypto_utf8_to_hex", |given| Ok(hex(given.text(0).as_bytes()).into()))?;
    function(ctx, globals, "__crypto_hex_to_utf8", |given| {
        Ok(String::from_utf8_lossy(&given.bytes(0).unwrap_or_default()).into())
    })
}

fn give_pages<'js>(ctx: &Ctx<'js>, globals: &Object<'js>) -> rquickjs::Result<()> {
    let pages = Rc::new(RefCell::new(Pages::default()));
    let give = |name: &str, run: fn(&mut Pages, &Given<'js>) -> serde_json::Value| {
        let pages = pages.clone();
        function(ctx, globals, name, move |given| Ok(run(&mut pages.borrow_mut(), given)))
    };
    give("__cheerio_load", |pages, given| pages.load(&given.text(0)).into())?;
    give("__cheerio_select", |pages, given| json!(pages.select(&given.text(0), &given.text(1))).to_string().into())?;
    give("__cheerio_find", |pages, given| json!(pages.find(&given.text(1), &given.text(2))).to_string().into())?;
    give("__cheerio_text", |pages, given| pages.text(&given.text(1)).into())?;
    give("__cheerio_html", |pages, given| pages.html(&given.text(0), &given.text(1)).into())?;
    give("__cheerio_inner_html", |pages, given| pages.html(&given.text(0), &given.text(1)).into())?;
    give("__cheerio_attr", |pages, given| {
        pages.attribute(&given.text(1), &given.text(2)).unwrap_or_else(|| "__UNDEFINED__".into()).into()
    })?;
    give("__cheerio_next", |pages, given| {
        pages.beside(&given.text(1), true).unwrap_or_else(|| "__NONE__".into()).into()
    })?;
    give("__cheerio_prev", |pages, given| {
        pages.beside(&given.text(1), false).unwrap_or_else(|| "__NONE__".into()).into()
    })
}
