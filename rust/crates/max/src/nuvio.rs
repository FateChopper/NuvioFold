//! Talks to the Nuvio account's server, and keeps the session that signs the requests.

use std::path::{Path, PathBuf};
use std::time::Duration;

use reqwest::{Client, StatusCode};
use serde::{Deserialize, Serialize};
use serde_json::{Value, json};
use tokio::sync::Mutex;

use crate::sources::{self, Unread};
use crate::store::{now, replace_private};

/// The server the phone app uses. Another can be chosen when the app is built, for tests.
pub const SERVER: &str = match option_env!("NUVIO_MAX_API") {
    Some(address) => address,
    None => "https://api.nuvio.tv",
};
/// Names the app to the server. It is public and opens nothing by itself.
pub const KEY: &str = "sb_publishable_1Clq8rlTVACkdcZuqr6_AD__xUUC_EN";
pub const LINK_PAGE: &str = "https://nuvio.tv/link";
const LARGEST: usize = 32 * 1024 * 1024;
/// How many entries a pull asks for at once.
pub const PAGE: usize = 500;

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Session {
    pub access: String,
    pub refresh: String,
    /// In seconds since 1970.
    pub expires: u64,
    pub email: String,
    /// Names this installation to the server. It stays the same after signing out.
    pub device: String,
    /// The profile's number in the account, from 1. 0 while none was chosen.
    pub profile: i64,
    pub profiles: Vec<Profile>,
}

#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Profile {
    pub profile_index: i64,
    pub name: String,
    pub avatar_color_hex: Option<String>,
    pub avatar_url: Option<String>,
    /// One of Nuvio's own pictures, which has no address of its own in here.
    pub avatar_id: Option<String>,
    pub uses_primary_addons: bool,
    pub uses_primary_plugins: bool,
    pub pin_enabled: bool,
}

impl Profile {
    /// Nuvio's own picture that this profile wears, while its address isn't known. An address of its own comes first.
    fn wanted_face(&self) -> Option<&str> {
        let none = self.avatar_url.as_deref().is_none_or(|url| url.trim().is_empty());
        self.avatar_id.as_deref().filter(|id| none && !id.is_empty())
    }
}

/// Nuvio's lists of pictures for profiles.
#[derive(Clone, Copy)]
enum Catalog {
    Everyone,
    /// For those who support Nuvio.
    Members,
}

impl Catalog {
    fn name(self) -> &'static str {
        match self {
            Self::Everyone => "get_avatar_catalog",
            Self::Members => "get_member_profile_avatar_catalog",
        }
    }
}

/// Where the server keeps this picture.
fn face_path(pictures: &Value, id: &str) -> Option<String> {
    let picture = pictures.as_array()?.iter().find(|picture| word(picture, "id") == id)?;
    Some(word(picture, "storage_path")).filter(|path| !path.is_empty())
}

#[derive(Debug, Clone, PartialEq)]
pub enum Problem {
    /// The session is over. Only signing in again helps.
    SignedOut,
    /// No answer, or one that says to come back later.
    Offline,
    Refused(String),
}

impl std::fmt::Display for Problem {
    fn fmt(&self, f: &mut std::fmt::Formatter) -> std::fmt::Result {
        match self {
            Self::SignedOut => f.write_str("Sign in again to go on"),
            Self::Offline => f.write_str("The Nuvio server can't be reached"),
            Self::Refused(why) => write!(f, "The Nuvio server refused: {why}"),
        }
    }
}

type Answer<T> = std::result::Result<T, Problem>;

pub struct Nuvio {
    client: Client,
    file: PathBuf,
    /// Held during a refresh, because every refresh makes the token before it useless.
    session: Mutex<Session>,
}

/// A code to type on another device.
#[derive(Debug, Clone, Default)]
pub struct Link {
    pub code: String,
    pub shown: String,
    pub page: String,
    pub every: Duration,
    nonce: String,
}

pub enum Asked {
    Waiting,
    Expired,
    SignedIn,
}

pub fn read_session(folder: &Path) -> Session {
    let stored = std::fs::read(folder.join("account.json")).ok();
    let mut session: Session = stored.and_then(|bytes| serde_json::from_slice(&bytes).ok()).unwrap_or_default();
    if session.device.is_empty() {
        session.device = format!("nuvio-mobile-{}", random(32));
    }
    session
}

fn random(length: usize) -> String {
    const LETTERS: &[u8] = b"abcdefghijklmnopqrstuvwxyz0123456789";
    (0..length).map(|_| char::from(LETTERS[rand::random_range(0..LETTERS.len())])).collect()
}

fn nonce() -> String {
    let mut bytes: [u8; 16] = rand::random();
    bytes[6] = bytes[6] & 0x0F | 0x40;
    bytes[8] = bytes[8] & 0x3F | 0x80;
    let hex: String = bytes.iter().map(|byte| format!("{byte:02x}")).collect();
    [&hex[..8], &hex[8..12], &hex[12..16], &hex[16..20], &hex[20..]].join("-")
}

/// The first entry of a list, or the answer itself.
fn first(value: Value) -> Value {
    match value {
        Value::Array(list) => list.into_iter().next().unwrap_or(Value::Null),
        value => value,
    }
}

/// A text in an answer, or an empty one.
pub fn word(value: &Value, name: &str) -> String {
    value.get(name).and_then(Value::as_str).unwrap_or_default().to_owned()
}

impl Nuvio {
    pub fn new(client: Client, folder: &Path) -> Self {
        let session = Mutex::new(read_session(folder));
        Self { client, file: folder.join("account.json"), session }
    }

    pub async fn session(&self) -> Session {
        self.session.lock().await.clone()
    }

    fn save(&self, session: &Session) {
        if let Err(error) = replace_private(&self.file, session) {
            eprintln!("The account can't be saved: {error}");
        }
    }

    async fn change(&self, change: impl FnOnce(&mut Session)) -> Session {
        let mut session = self.session.lock().await;
        change(&mut session);
        self.save(&session);
        session.clone()
    }

    pub async fn choose(&self, profile: i64) -> Session {
        self.change(|session| session.profile = profile).await
    }

    async fn send(&self, path: &str, token: &str, body: Option<&Value>) -> Answer<(StatusCode, Value)> {
        let url = format!("{SERVER}{path}");
        let request = match body {
            Some(body) => self.client.post(url).header("content-type", "application/json").body(body.to_string()),
            None => self.client.get(url),
        };
        let bearer = if token.is_empty() { KEY } else { token };
        let response = request.header("apikey", KEY).bearer_auth(bearer).send().await.map_err(|_| Problem::Offline)?;
        let status = response.status();
        let bytes = sources::body(response, LARGEST).await.map_err(|unread| match unread {
            Unread::Broken(_) => Problem::Offline,
            Unread::TooLarge => Problem::Refused("the answer is too large".into()),
        })?;
        if status.is_server_error() || status == StatusCode::TOO_MANY_REQUESTS {
            return Err(Problem::Offline);
        }
        Ok((status, serde_json::from_slice(&bytes).unwrap_or(Value::Null)))
    }

    fn refusal(status: StatusCode, answer: &Value) -> Problem {
        let why = ["message", "msg", "error_description", "error"].iter().find_map(|name| answer.get(name)?.as_str());
        Problem::Refused(why.map_or_else(|| status.as_u16().to_string(), str::to_owned))
    }

    /// A token that still works. `used` is one the server just turned down.
    async fn token(&self, used: Option<&str>) -> Answer<String> {
        let mut session = self.session.lock().await;
        if session.refresh.is_empty() {
            return Err(Problem::SignedOut);
        }
        // Another request may have refreshed it while this one waited.
        let fresh = session.expires > now() + 60 && used.is_none_or(|used| used != session.access);
        if fresh {
            return Ok(session.access.clone());
        }
        let body = json!({ "refresh_token": session.refresh });
        let (status, answer) = self.send("/auth/v1/token?grant_type=refresh_token", "", Some(&body)).await?;
        if !status.is_success() {
            (session.access, session.refresh) = (String::new(), String::new());
            self.save(&session);
            return Err(Problem::SignedOut);
        }
        take_tokens(&mut session, &answer)?;
        self.save(&session);
        Ok(session.access.clone())
    }

    /// A token for the server's other doors.
    pub async fn access(&self) -> Answer<String> {
        self.token(None).await
    }

    async fn signed(&self, path: &str, body: Option<&Value>) -> Answer<Value> {
        let token = self.token(None).await?;
        let (mut status, mut answer) = self.send(path, &token, body).await?;
        if status == StatusCode::UNAUTHORIZED {
            let token = self.token(Some(&token)).await?;
            (status, answer) = self.send(path, &token, body).await?;
        }
        if status.is_success() { Ok(answer) } else { Err(Self::refusal(status, &answer)) }
    }

    pub async fn call(&self, name: &str, body: Value) -> Answer<Value> {
        self.signed(&format!("/rest/v1/rpc/{name}"), Some(&body)).await
    }

    /// Calls something that changes the account, and says who did.
    pub async fn change_there(&self, name: &str, mut body: Value) -> Answer<Value> {
        body["p_origin_client_id"] = self.session.lock().await.device.clone().into();
        self.call(name, body).await
    }

    // Signing in with a code

    pub async fn link(&self) -> Answer<Link> {
        let nonce = nonce();
        let body = json!({
            "p_device_nonce": nonce,
            "p_redirect_base_url": LINK_PAGE,
            "p_device_name": device_name(),
            "p_device_type": "mobile",
        });
        let (status, answer) = self.send("/rest/v1/rpc/start_device_login_session", "", Some(&body)).await?;
        if !status.is_success() {
            return Err(Self::refusal(status, &answer));
        }
        let answer = first(answer);
        let (code, user) = (word(&answer, "device_code"), word(&answer, "user_code"));
        if code.is_empty() || user.is_empty() {
            return Err(Problem::Refused("it sent no code".into()));
        }
        let page = word(&answer, "verification_uri_complete");
        let every = answer.get("poll_interval_seconds").and_then(Value::as_u64).unwrap_or(3).clamp(2, 10);
        Ok(Link {
            page: if page.starts_with("https://") { page } else { format!("{LINK_PAGE}?code={user}") },
            shown: shown_code(&user),
            every: Duration::from_secs(every),
            code,
            nonce,
        })
    }

    /// Asks once whether someone agreed on the other device, and signs in when they did.
    pub async fn ask(&self, link: &Link) -> Answer<Asked> {
        let body = json!({ "p_code": link.code, "p_device_nonce": link.nonce });
        let (status, answer) = self.send("/rest/v1/rpc/poll_tv_login_session", "", Some(&body)).await?;
        if !status.is_success() {
            return Err(Self::refusal(status, &answer));
        }
        match word(&first(answer), "status").as_str() {
            "pending" => return Ok(Asked::Waiting),
            "approved" => {}
            _ => return Ok(Asked::Expired),
        }
        let body = json!({ "code": link.code, "device_nonce": link.nonce });
        let (status, answer) = self.send("/functions/v1/tv-logins-exchange", "", Some(&body)).await?;
        if !status.is_success() {
            return Err(Self::refusal(status, &answer));
        }
        let mut session = self.session.lock().await;
        take_tokens(&mut session, &answer)?;
        session.email = answer.get("user").map(|user| word(user, "email")).unwrap_or_default();
        (session.profile, session.profiles) = (0, Vec::new());
        if session.email.is_empty()
            && let Ok((status, user)) = self.send("/auth/v1/user", &session.access, None).await
            && status.is_success()
        {
            session.email = word(&user, "email");
        }
        self.save(&session);
        Ok(Asked::SignedIn)
    }

    /// Ends the session here, and on the server when it answers.
    pub async fn sign_out(&self) {
        let before = self.session().await;
        self.change(|session| *session = Session { device: session.device.clone(), ..Session::default() }).await;
        if !before.access.is_empty() {
            let _ = self.send("/auth/v1/logout?scope=local", &before.access, Some(&json!({}))).await;
        }
    }

    /// Shows this device in the account's list of devices.
    pub async fn register(&self) -> Answer<()> {
        let device = self.session().await.device;
        let body = json!({
            "p_installation_id": device,
            "p_client_name": "NUVIO MAX",
            "p_client_version": env!("CARGO_PKG_VERSION"),
            "p_platform": platform(),
            "p_device_name": device_name(),
        });
        self.call("register_current_device", body).await.map(drop)
    }

    pub async fn profiles(&self) -> Answer<Session> {
        let answer = self.call("sync_pull_profiles", json!({})).await?;
        let mut profiles: Vec<Profile> = serde_json::from_value(answer).unwrap_or_default();
        profiles.sort_by_key(|profile| profile.profile_index);
        if profiles.is_empty() {
            profiles.push(Profile { profile_index: 1, name: "You".into(), ..Profile::default() });
        }
        self.find_faces(&mut profiles).await;
        Ok(self.change(|session| session.profiles = profiles).await)
    }

    /// Gives the profiles that wear one of Nuvio's own pictures its address. A letter stands in for one that isn't found.
    async fn find_faces(&self, profiles: &mut [Profile]) {
        for catalog in [Catalog::Everyone, Catalog::Members] {
            if profiles.iter().all(|profile| profile.wanted_face().is_none()) {
                return;
            }
            let Ok(pictures) = self.call(catalog.name(), json!({})).await else { continue };
            for profile in profiles.iter_mut() {
                let Some(path) = profile.wanted_face().and_then(|id| face_path(&pictures, id)) else { continue };
                profile.avatar_url = match catalog {
                    Catalog::Everyone if path.starts_with("https://") => Some(path),
                    Catalog::Everyone => Some(format!("{SERVER}/storage/v1/object/public/avatars/{path}")),
                    Catalog::Members => self.signed_address(&path).await,
                };
            }
        }
    }

    /// An address that opens a member's picture for a day.
    async fn signed_address(&self, path: &str) -> Option<String> {
        let path = format!("/storage/v1/object/sign/membership-profile-avatars/{path}");
        let answer = self.signed(&path, Some(&json!({ "expiresIn": 86_400 }))).await.ok()?;
        let address = word(&answer, "signedURL");
        address.starts_with('/').then(|| format!("{SERVER}/storage/v1{address}"))
    }

    /// None when the PIN is right, or else what to tell.
    pub async fn check_pin(&self, profile: i64, pin: &str) -> Answer<Option<String>> {
        let answer = first(self.call("verify_profile_pin", json!({ "p_profile_id": profile, "p_pin": pin })).await?);
        if answer.get("unlocked").and_then(Value::as_bool) == Some(true) {
            return Ok(None);
        }
        let wait = answer.get("retry_after_seconds").and_then(Value::as_u64).unwrap_or(0);
        Ok(Some(if wait > 0 { format!("Too many tries. Wait {wait} seconds") } else { "That PIN is wrong".into() }))
    }

    /// Changes when anything in this list did. None when the server can't say.
    pub async fn cursor(&self, name: &str, profile: i64) -> Answer<Option<i64>> {
        match self.call(name, json!({ "p_profile_id": profile })).await {
            Ok(answer) => Ok(first(answer).as_i64()),
            Err(Problem::Refused(_)) => Ok(None),
            Err(problem) => Err(problem),
        }
    }

    pub async fn table(&self, query: &str) -> Answer<Vec<Value>> {
        match self.signed(&format!("/rest/v1/{query}"), None).await? {
            Value::Array(rows) => Ok(rows),
            _ => Err(Problem::Refused("it sent no list".into())),
        }
    }
}

fn take_tokens(session: &mut Session, answer: &Value) -> Answer<()> {
    let (access, refresh) = (word(answer, "access_token"), word(answer, "refresh_token"));
    if access.is_empty() || refresh.is_empty() {
        return Err(Problem::Refused("it sent no session".into()));
    }
    let lasts = answer.get("expires_in").and_then(Value::as_u64).unwrap_or(3600);
    (session.access, session.refresh, session.expires) = (access, refresh, now() + lasts);
    Ok(())
}

/// Such as "ABC-123".
fn shown_code(code: &str) -> String {
    let plain: Vec<char> = code.chars().filter(char::is_ascii_alphanumeric).collect();
    if plain.len() != 6 {
        return code.to_owned();
    }
    format!("{}-{}", plain[..3].iter().collect::<String>(), plain[3..].iter().collect::<String>()).to_uppercase()
}

fn platform() -> &'static str {
    match std::env::consts::OS {
        "android" => "android_tv",
        other => other,
    }
}

fn device_name() -> &'static str {
    match std::env::consts::OS {
        "android" => "NUVIO MAX on a TV",
        "windows" => "NUVIO MAX on Windows",
        "macos" => "NUVIO MAX on a Mac",
        _ => "NUVIO MAX on Linux",
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn codes_and_names_have_their_shape() {
        assert_eq!(shown_code("abc123"), "ABC-123");
        assert_eq!(shown_code("ABC-123"), "ABC-123");
        assert_eq!(shown_code("long code"), "long code");
        assert!(random(32).chars().all(|letter| letter.is_ascii_lowercase() || letter.is_ascii_digit()));
        let nonce = nonce();
        assert_eq!((nonce.len(), &nonce[14..15]), (36, "4"));
    }

    #[test]
    fn a_profile_wears_its_own_picture_before_one_of_nuvios() {
        let mut profile = Profile { avatar_id: Some("fox".into()), ..Profile::default() };
        assert_eq!(profile.wanted_face(), Some("fox"));
        let pictures =
            json!([{ "id": "owl", "storage_path": "a/owl.png" }, { "id": "fox", "storage_path": "a/fox.png" }]);
        assert_eq!(face_path(&pictures, "fox").as_deref(), Some("a/fox.png"));
        assert_eq!(face_path(&pictures, "cat"), None);
        profile.avatar_url = Some("https://example.org/me.png".into());
        assert_eq!(profile.wanted_face(), None);
    }
}
