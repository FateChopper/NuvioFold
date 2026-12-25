//! Signing in to a media server: Jellyfin and Emby with a name and a password, Plex with a code.

use std::time::{Duration, Instant};

use anyhow::{Context, Result, bail};
use reqwest::{Client, Method, Url};
use serde_json::json;

use super::{Kind, PLEX, SIGN_IN, Server, item_id, list, new_id, plex_headers, read, word};
use crate::titles::text;

pub fn sign_in_link(address: &str, user: &str, password: &str) -> Result<String> {
    if address.trim().is_empty() || user.trim().is_empty() {
        bail!("Enter the server's address and your user name");
    }
    Ok(format!("{SIGN_IN}{}", json!([address.trim(), user.trim(), password])))
}

/// The addresses a typed one can mean.
fn addresses(typed: &str) -> Vec<String> {
    let typed = typed.trim().trim_end_matches('/');
    let typed = typed.split(['?', '#']).next().unwrap_or(typed);
    let typed = ["/web/index.html", "/web"].iter().find_map(|end| typed.strip_suffix(end)).unwrap_or(typed);
    if typed.contains("://") {
        return vec![typed.to_owned()];
    }
    let host = typed.split('/').next().unwrap_or(typed);
    if host.contains(':') {
        return vec![format!("http://{typed}"), format!("https://{typed}")];
    }
    vec![format!("http://{typed}:8096"), format!("https://{typed}"), format!("http://{typed}")]
}

/// Signs in to a Jellyfin or Emby server with what [`sign_in_link`] holds.
pub async fn sign_in(client: &Client, link: &str) -> Result<Server> {
    let [typed, user, password]: [String; 3] =
        serde_json::from_str(link.strip_prefix(SIGN_IN).context("Not a sign-in")?)?;
    let mut server = Server { id: new_id(), device: new_id(), ..Server::default() };
    let mut about = None;
    for address in addresses(&typed) {
        let valid = Url::parse(&address).is_ok_and(|url| matches!(url.scheme(), "http" | "https") && url.has_host());
        if !valid {
            continue;
        }
        let request = client.get(format!("{address}/System/Info/Public")).timeout(Duration::from_secs(8));
        if let Ok(answer) = read(request).await
            && text(&answer, &["Id"]).is_some()
        {
            server.address = address;
            about = Some(answer);
            break;
        }
    }
    let about = about.context("No Jellyfin or Emby server answers at that address")?;
    server.name = text(&about, &["ServerName"]).unwrap_or_else(|| "Media server".to_owned());
    let emby = !word(&about, "ProductName").contains("Jellyfin");
    server.kind = if emby { Kind::Emby } else { Kind::Jellyfin };
    let login = json!({ "Username": user, "Pw": password });
    let answer = server.ask(client, Method::POST, "/Users/AuthenticateByName", &[], Some(login)).await;
    let answer = answer.map_err(|error| match error.to_string().contains("sign-in") {
        true => anyhow::anyhow!("The user name or the password is wrong"),
        false => error,
    })?;
    server.token = text(&answer, &["AccessToken"]).context("The server didn't let you in")?;
    server.user = item_id(&answer["User"]);
    server.libraries = server.find_libraries(client).await?;
    if server.libraries.is_empty() {
        bail!("There are no films or series on this server");
    }
    Ok(server)
}

/// A code to type at plex.tv/link.
pub struct PlexCode {
    pub code: String,
    id: String,
    device: String,
    ends: Instant,
}

fn plex(client: &Client, method: Method, base: &str, path: &str, device: &str) -> reqwest::RequestBuilder {
    let mut request = client.request(method, format!("{base}{path}")).header("Accept", "application/json");
    for (name, value) in plex_headers(device) {
        request = request.header(name, value);
    }
    request
}

pub async fn plex_code(client: &Client) -> Result<PlexCode> {
    let device = new_id();
    let answer = read(plex(client, Method::POST, PLEX[0], "/api/v2/pins?strong=false", &device)).await?;
    let code = text(&answer, &["code"]).context("Plex didn't answer")?;
    let lasts = answer["expiresIn"].as_u64().unwrap_or(900).clamp(60, 1800);
    Ok(PlexCode { code, id: word(&answer, "id"), device, ends: Instant::now() + Duration::from_secs(lasts) })
}

/// Waits until the code was typed, and gives the account's servers that answer.
pub async fn plex_servers(client: &Client, code: &PlexCode) -> Result<Vec<Server>> {
    let token = loop {
        if Instant::now() > code.ends {
            bail!("The Plex code ran out");
        }
        tokio::time::sleep(Duration::from_millis(2500)).await;
        let path = format!("/api/v2/pins/{}", code.id);
        // A new code is unknown for a moment, and a connection can fail once.
        if let Ok(answer) = read(plex(client, Method::GET, PLEX[0], &path, &code.device)).await
            && let Some(token) = text(&answer, &["authToken"])
        {
            break token;
        }
    };
    let path = "/api/v2/resources?includeHttps=1&includeRelay=1&includeIPv6=1";
    let answer = read(plex(client, Method::GET, PLEX[1], path, &code.device).header("X-Plex-Token", &token)).await?;
    let resources = answer.as_array().map(Vec::as_slice).unwrap_or_default();
    let mut servers = Vec::new();
    for resource in resources.iter().filter(|one| word(one, "provides").split(',').any(|what| what.trim() == "server"))
    {
        let own = resource["owned"].as_bool() == Some(true);
        let Some(token) = text(resource, &["accessToken"]).or_else(|| own.then(|| token.clone())) else { continue };
        let machine = word(resource, "clientIdentifier");
        // The one at home first, then over the internet, then through Plex.
        let mut ways: Vec<(u8, String)> = Vec::new();
        for connection in list(resource, "connections") {
            let (local, relay) = (connection["local"] == true, connection["relay"] == true);
            let uri = word(connection, "uri").trim_end_matches('/').to_owned();
            if uri.starts_with("https://") || (local && uri.starts_with("http://")) {
                ways.push((
                    if relay {
                        3
                    } else if local {
                        0
                    } else {
                        2
                    },
                    uri,
                ));
            }
            // Many routers don't look up the names Plex gives to addresses at home.
            let (host, port) = (word(connection, "address"), word(connection, "port"));
            if local && !relay && !host.is_empty() && !host.contains(':') {
                ways.push((1, format!("http://{host}:{port}")));
            }
        }
        ways.sort();
        for (_, address) in ways {
            let mut server = Server {
                id: new_id(),
                kind: Kind::Plex,
                name: text(resource, &["name"]).unwrap_or_else(|| "Plex".to_owned()),
                address,
                token: token.clone(),
                device: code.device.clone(),
                ..Server::default()
            };
            // Without the token, because another device can have this address by now.
            let ask = client.get(format!("{}/identity", server.address)).header("Accept", "application/json");
            let Ok(who) = read(ask.timeout(Duration::from_secs(5))).await else { continue };
            if word(&who["MediaContainer"], "machineIdentifier") != machine {
                continue;
            }
            if let Ok(libraries) = server.find_libraries(client).await
                && !libraries.is_empty()
            {
                server.libraries = libraries;
                servers.push(server);
                break;
            }
        }
    }
    if servers.is_empty() {
        bail!("No Plex server of this account answers from here");
    }
    Ok(servers)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_typed_address_can_mean_several() {
        assert_eq!(addresses("attic")[0], "http://attic:8096");
        assert_eq!(addresses("10.0.0.2:8920/"), ["http://10.0.0.2:8920", "https://10.0.0.2:8920"]);
        assert_eq!(addresses("https://a.test/jf/web/index.html#!/home"), ["https://a.test/jf"]);
    }
}
