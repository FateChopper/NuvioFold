//! Live TV from a login instead of a playlist: Xtream servers and Stalker portals.
//!
//! A login is kept as a link, such as `xtream:http://server?username=…&password=…`. It is never
//! shown or logged. The rules follow the phone app's `LiveTvPortal.kt`.

use std::collections::HashMap;
use std::time::Duration;

use anyhow::{Context, Result, bail};
use reqwest::{Client, Url};
use serde_json::Value;
use tokio::sync::Mutex;

use crate::live::{Channel, List, fingerprint};
use crate::titles::{text, web_url};

const XTREAM: &str = "xtream:";
const STALKER: &str = "stalker:";
/// Starts the address of a channel whose real one is asked for each time it plays.
const COMMAND: &str = "stalker-channel:";
/// Portals only answer what looks like a TV box.
const BOX: &str = "Mozilla/5.0 (QtEmbedded; U; Linux; C) AppleWebKit/533.3 (KHTML, like Gecko) MAG200 stbapp ver: 2 rev: 250 Safari/533.3";
const MAX_PAGES: usize = 200;
const MAX_ANSWER: usize = 160 << 20;

pub fn is_login(link: &str) -> bool {
    link.starts_with(XTREAM) || link.starts_with(STALKER)
}

/// Whether the address of a channel has to be asked for before it plays.
pub fn asks_first(url: &str) -> bool {
    url.starts_with(COMMAND)
}

/// The server's name, for showing.
pub fn server(link: &str) -> Option<String> {
    let link = link.strip_prefix(XTREAM).or_else(|| link.strip_prefix(STALKER))?;
    Some(Url::parse(link).ok()?.host_str()?.trim_start_matches("www.").to_owned())
}

/// Twelve hex digits with or without separators, written the way portals compare them.
fn mac_address(typed: &str) -> Option<String> {
    let digits: Vec<char> = typed.chars().filter(|c| !matches!(c, ':' | '-' | '.' | ' ')).collect();
    if digits.len() != 12 || !digits.iter().all(char::is_ascii_hexdigit) {
        return None;
    }
    let pairs: Vec<String> = digits.chunks(2).map(|pair| pair.iter().collect::<String>().to_uppercase()).collect();
    Some(pairs.join(":"))
}

fn address(server: &str) -> Result<Url> {
    let server = server.trim();
    let link = if server.contains("://") { server.to_owned() } else { format!("http://{server}") };
    let mut url = Url::parse(&link).ok().filter(|url| matches!(url.scheme(), "http" | "https") && url.has_host());
    let url = url.as_mut().context("Check the server's address")?;
    url.set_query(None);
    url.set_fragment(None);
    Ok(url.clone())
}

/// The link for a login to an Xtream server.
pub fn xtream(server: &str, user: &str, password: &str) -> Result<String> {
    let mut url = address(server)?;
    if user.trim().is_empty() || password.trim().is_empty() {
        bail!("Enter the user name and the password");
    }
    let path = url.path().trim_end_matches('/').to_owned();
    let path = ["/player_api.php", "/get.php", "/c"].iter().find_map(|end| path.strip_suffix(end)).unwrap_or(&path);
    let path = path.to_owned();
    url.set_path(&path);
    url.query_pairs_mut().append_pair("username", user.trim()).append_pair("password", password.trim());
    Ok(format!("{XTREAM}{url}"))
}

/// The link for a Stalker or Ministra portal, which knows a box by its MAC address.
pub fn stalker(server: &str, mac: &str, user: &str, password: &str) -> Result<String> {
    let mut url = address(server)?;
    let mac = mac_address(mac).context("Check the MAC address. It looks like 00:1A:79:12:34:56")?;
    url.query_pairs_mut().append_pair("mac", &mac);
    if !user.trim().is_empty() {
        url.query_pairs_mut().append_pair("username", user.trim()).append_pair("password", password.trim());
    }
    Ok(format!("{STALKER}{url}"))
}

/// A login taken apart, for the Nuvio account.
pub struct Login {
    /// "xtream" or "stalker".
    pub kind: String,
    pub server: String,
    pub user: String,
    pub password: String,
    pub mac: String,
}

/// The login in a link that [`link`] made.
pub fn login(link: &str) -> Option<Login> {
    let (kind, address) = link.split_once(':').filter(|_| is_login(link))?;
    let mut url = Url::parse(address).ok()?;
    let (user, password, mac) = (part(&url, "username"), part(&url, "password"), part(&url, "mac"));
    url.set_query(None);
    let server = url.as_str().trim_end_matches('/').to_owned();
    Some(Login { kind: kind.to_owned(), server, user, password, mac })
}

/// The link for a login.
pub fn link(login: &Login) -> Option<String> {
    match login.kind.as_str() {
        "xtream" => xtream(&login.server, &login.user, &login.password).ok(),
        "stalker" => stalker(&login.server, &login.mac, &login.user, &login.password).ok(),
        _ => None,
    }
}

/// The provider's channels.
pub async fn load(client: &Client, link: &str) -> Result<List> {
    let list = match link.strip_prefix(XTREAM) {
        Some(login) => xtream_list(client, link, &Url::parse(login)?).await?,
        None => stalker_list(client, link).await?,
    };
    if list.channels.is_empty() {
        bail!("The provider sent no channels");
    }
    Ok(list)
}

/// The address that plays a channel now. Most channels have a fixed one.
pub async fn playable(client: &Client, url: &str) -> Result<String> {
    let Some(rest) = url.strip_prefix(COMMAND) else { return Ok(url.to_owned()) };
    let stored: [String; 2] = serde_json::from_str(rest)?;
    let [link, command] = &stored;
    let mut last = None;
    // The session may have ended since the list was loaded.
    for again in [false, true] {
        let session = open_session(client, link, again).await?;
        let extra = [("cmd", command.as_str()), ("forced_storage", "undefined"), ("disable_ad", "0")];
        match session.ask(client, "itv", "create_link", &extra).await {
            Ok(answer) => {
                if let Some(url) = text(&answer, &["cmd"]).as_deref().and_then(web_part) {
                    return Ok(url);
                }
            }
            Err(error) => last = Some(error),
        }
    }
    Err(last.unwrap_or_else(|| anyhow::anyhow!("The provider gave no address for this channel")))
}

fn part(url: &Url, name: &str) -> String {
    url.query_pairs().find(|(key, _)| key == name).map(|(_, value)| value.into_owned()).unwrap_or_default()
}

async fn answer(request: reqwest::RequestBuilder) -> Result<Value> {
    let mut response = request
        .timeout(Duration::from_secs(90))
        .send()
        .await
        .map_err(|_| anyhow::anyhow!("The server can't be reached"))?;
    match response.status().as_u16() {
        200..=299 => {}
        401 | 403 => bail!("The provider refused this login"),
        status => bail!("The server answered {status}"),
    }
    let mut bytes = Vec::new();
    while let Some(chunk) = response.chunk().await.map_err(reqwest::Error::without_url)? {
        bytes.extend_from_slice(&chunk);
        if bytes.len() > MAX_ANSWER {
            bail!("The provider's list is too large");
        }
    }
    serde_json::from_slice(&bytes).map_err(|_| anyhow::anyhow!("The server's answer isn't a list of channels"))
}

/// The objects of a list, or of the `data` that portals wrap them in.
fn rows(answer: &Value) -> impl Iterator<Item = &Value> {
    let list = answer.as_array().or_else(|| answer.get("data")?.as_array());
    list.into_iter().flatten().filter(|row| row.is_object())
}

fn names(answer: &Value, id: &str, name: &str) -> HashMap<String, String> {
    rows(answer).filter_map(|row| Some((text(row, &[id])?, text(row, &[name])?))).collect()
}

async fn xtream_list(client: &Client, link: &str, login: &Url) -> Result<List> {
    let ask = |action: Option<&str>| {
        let mut url = login.clone();
        url.set_path(&format!("{}/player_api.php", login.path().trim_end_matches('/')));
        if let Some(action) = action {
            url.query_pairs_mut().append_pair("action", action);
        }
        answer(client.get(url).header("User-Agent", crate::live::USER_AGENT))
    };
    let account = ask(None).await?;
    let account = account.get("user_info").context("This isn't an Xtream server")?;
    if text(account, &["auth"]).as_deref() == Some("0") {
        bail!("The provider doesn't know this user name or password");
    }
    // A server answers a format the account may not use with an error or nothing at all.
    let formats: Vec<&str> = account
        .get("allowed_output_formats")
        .and_then(Value::as_array)
        .into_iter()
        .flatten()
        .filter_map(Value::as_str)
        .collect();
    let ending = if formats.contains(&"ts") || !formats.contains(&"m3u8") { "ts" } else { "m3u8" };
    let groups = names(&ask(Some("get_live_categories")).await?, "category_id", "category_name");
    let streams = ask(Some("get_live_streams")).await?;

    let mut base = login.clone();
    base.set_query(None);
    let mut guide = login.clone();
    guide.set_path(&format!("{}/xmltv.php", login.path().trim_end_matches('/')));
    let channels = rows(&streams).filter_map(|row| {
        let stream = text(row, &["stream_id"])?;
        let mut url = base.clone();
        let file = format!("{stream}.{ending}");
        url.path_segments_mut().ok()?.pop_if_empty().extend([
            "live",
            &part(login, "username"),
            &part(login, "password"),
            &file,
        ]);
        Some(Channel {
            id: fingerprint(&format!("{link}\n{stream}")),
            name: text(row, &["name"])?,
            url: url.into(),
            guide: text(row, &["epg_channel_id"]).unwrap_or_default().to_lowercase(),
            logo: web_url(text(row, &["stream_icon"])),
            group: text(row, &["category_id"]).and_then(|id| groups.get(&id).cloned()).unwrap_or_default(),
            headers: vec![("User-Agent".into(), crate::live::USER_AGENT.into())],
        })
    });
    Ok(List { channels: channels.take(crate::live::MAX_CHANNELS).collect(), guides: vec![guide.into()] })
}

#[derive(Clone)]
struct Session {
    link: String,
    endpoint: String,
    mac: String,
    token: String,
}

/// The last portal's session, so changing the channel doesn't sign in again.
static SESSION: Mutex<Option<Session>> = Mutex::const_new(None);

impl Session {
    async fn ask(&self, client: &Client, kind: &str, action: &str, extra: &[(&str, &str)]) -> Result<Value> {
        let mut url = Url::parse(&self.endpoint)?;
        url.query_pairs_mut()
            .append_pair("type", kind)
            .append_pair("action", action)
            .extend_pairs(extra)
            .append_pair("JsHttpRequest", "1-xml");
        let folder = self.endpoint.rsplit_once('/').map_or("", |(folder, _)| folder);
        let mut request = client
            .get(url)
            .header("User-Agent", BOX)
            .header("X-User-Agent", "Model: MAG254; Link: Ethernet")
            .header("Referer", format!("{folder}/c/"))
            .header("Cookie", format!("mac={}; stb_lang=en; timezone=Europe%2FLondon", self.mac.replace(':', "%3A")));
        if !self.token.is_empty() {
            request = request.header("Authorization", format!("Bearer {}", self.token));
        }
        let mut answer = answer(request).await?;
        Ok(answer.get_mut("js").map(Value::take).unwrap_or(answer))
    }
}

/// Where the portal at the typed address may answer, likeliest first.
fn endpoints(login: &Url) -> Vec<String> {
    let mut base = login.clone();
    base.set_query(None);
    let base = base.to_string();
    if base.ends_with(".php") {
        return vec![base];
    }
    let base = base.trim_end_matches('/');
    let base = base.strip_suffix("/c").unwrap_or(base);
    ["portal.php", "server/load.php", "stalker_portal/server/load.php"]
        .iter()
        .map(|end| format!("{base}/{end}"))
        .collect()
}

async fn open_session(client: &Client, link: &str, afresh: bool) -> Result<Session> {
    let mut known = SESSION.lock().await;
    if let Some(session) = known.as_ref().filter(|session| session.link == link && !afresh) {
        return Ok(session.clone());
    }
    let login = Url::parse(link.strip_prefix(STALKER).unwrap_or(link))?;
    let (mac, user, password) = (part(&login, "mac"), part(&login, "username"), part(&login, "password"));
    let mut problem = None;
    for endpoint in endpoints(&login) {
        let mut session = Session { link: link.to_owned(), endpoint, mac: mac.clone(), token: String::new() };
        let signed = async {
            let hello = session.ask(client, "stb", "handshake", &[("token", "")]).await?;
            session.token = text(&hello, &["token"]).context("The portal doesn't know this box")?;
            if !user.is_empty() {
                session.ask(client, "stb", "do_auth", &[("login", &user), ("password", &password)]).await?;
            }
            // Many portals say nothing about channels until the box has asked who it is.
            session.ask(client, "stb", "get_profile", &[]).await?;
            Ok(session)
        };
        match signed.await {
            Ok(session) => {
                *known = Some(session.clone());
                return Ok(session);
            }
            Err(error) => problem = Some(error),
        }
    }
    Err(problem.unwrap_or_else(|| anyhow::anyhow!("The portal doesn't answer")))
}

async fn stalker_list(client: &Client, link: &str) -> Result<List> {
    let session = open_session(client, link, true).await?;
    let groups = names(&session.ask(client, "itv", "get_genres", &[]).await?, "id", "title");
    let all = session.ask(client, "itv", "get_all_channels", &[]).await.unwrap_or_default();
    let mut found: Vec<Value> = rows(&all).cloned().collect();
    // Older portals give their channels only a page at a time.
    if found.is_empty() {
        for page in 1..=MAX_PAGES {
            let answer = session.ask(client, "itv", "get_ordered_list", &[("p", &page.to_string())]).await?;
            let before = found.len();
            found.extend(rows(&answer).cloned());
            let total = text(&answer, &["total_items"]).and_then(|total| total.parse().ok()).unwrap_or(usize::MAX);
            if found.len() == before || found.len() >= total {
                break;
            }
        }
    }
    let channels = found.iter().filter_map(|row| {
        let command = text(row, &["cmd"])?;
        let direct = web_part(&command).filter(|url| {
            text(row, &["use_http_tmp_link"]).as_deref() != Some("1")
                && Url::parse(url).is_ok_and(|url| url.host_str() != Some("localhost"))
        });
        let url = match direct {
            Some(url) => url,
            None => format!("{COMMAND}{}", serde_json::to_string(&[link, &command]).ok()?),
        };
        Some(Channel {
            id: fingerprint(&format!("{link}\n{command}")),
            name: text(row, &["name"])?,
            url,
            guide: text(row, &["xmltv_id"]).unwrap_or_default().to_lowercase(),
            logo: web_url(text(row, &["logo"])),
            group: text(row, &["tv_genre_id"]).and_then(|id| groups.get(&id).cloned()).unwrap_or_default(),
            headers: vec![("User-Agent".into(), BOX.into())],
        })
    });
    Ok(List { channels: channels.take(crate::live::MAX_CHANNELS).collect(), guides: Vec::new() })
}

/// The web address in a portal's play command, such as `ffmpeg http://tv.test/1`.
fn web_part(command: &str) -> Option<String> {
    let words = command.split_whitespace().filter(|word| word.starts_with("http"));
    words.map(str::to_owned).find_map(|word| web_url(Some(word)))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn makes_links_from_logins() {
        let link = xtream("tv.test:8080/player_api.php?x=1", " me ", "a&b").unwrap();
        assert_eq!(link, "xtream:http://tv.test:8080/?username=me&password=a%26b");
        assert_eq!(server(&link).unwrap(), "tv.test");
        assert!(is_login(&link));
        assert!(xtream("tv.test", "", "x").is_err());
        assert!(xtream("file:///etc", "a", "x").is_err());
        let link = stalker("http://tv.test/c/", "001a79-ABCDEF", "", "").unwrap();
        assert_eq!(link, "stalker:http://tv.test/c/?mac=00%3A1A%3A79%3AAB%3ACD%3AEF");
        assert!(stalker("tv.test", "00:1A", "", "").is_err());
    }

    #[test]
    fn looks_for_the_portal_beside_the_typed_page() {
        let at = |link: &str| endpoints(&Url::parse(link).unwrap());
        assert_eq!(at("http://tv.test/c/?mac=1")[0], "http://tv.test/portal.php");
        assert_eq!(at("http://tv.test/x/load.php?mac=1"), ["http://tv.test/x/load.php"]);
        assert_eq!(web_part("ffmpeg http://a.test/1.ts x").as_deref(), Some("http://a.test/1.ts"));
        assert_eq!(web_part("ffrt4 ///ch/12"), None);
    }

    #[tokio::test]
    async fn fixed_addresses_stay_as_they_are() {
        assert_eq!(playable(&Client::new(), "http://a.test/1").await.unwrap(), "http://a.test/1");
    }
}
