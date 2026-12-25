//! The page a phone opens to add add-ons, so nobody types a long link with a remote.
//!
//! It runs only while the Add-ons screen is open, and accepts links only with the code on the screen.

use std::net::{IpAddr, Ipv4Addr, UdpSocket};
use std::sync::Arc;
use std::sync::atomic::{AtomicU32, Ordering};

use anyhow::{Context, Result};
use axum::extract::{DefaultBodyLimit, Form, Query, State};
use axum::http::StatusCode;
use axum::response::Html;
use axum::routing::get;
use axum::{Router, serve};
use serde::Deserialize;
use tokio::net::TcpListener;
use tokio::sync::{mpsc, oneshot};
use tokio::task::JoinHandle;

use crate::{debrid, portal, servers};

const MAX_WRONG_CODES: u32 = 12;

/// A link from the phone, and where to send the text that answers it.
pub type Incoming = (String, oneshot::Sender<String>);

pub struct Setup {
    pub address: String,
    pub code: String,
    server: JoinHandle<()>,
}

struct Shared {
    code: String,
    wrong: AtomicU32,
    links: mpsc::Sender<Incoming>,
}

#[derive(Deserialize, Default)]
#[serde(default)]
struct Page {
    k: String,
    link: String,
    /// Empty for a link, or else the kind of a TV provider's login.
    kind: String,
    server: String,
    user: String,
    password: String,
    mac: String,
    service: String,
    key: String,
}

impl Setup {
    pub async fn start(links: mpsc::Sender<Incoming>) -> Result<Self> {
        let ip = local_address().context("This device isn't on a network")?;
        let listener = TcpListener::bind((ip, 0)).await?;
        let address = format!("http://{}", listener.local_addr()?);
        let code = format!("{:06}", rand::random_range(0..1_000_000));
        let shared = Arc::new(Shared { code: code.clone(), wrong: AtomicU32::new(0), links });
        let router =
            Router::new().route("/", get(show).post(add)).layer(DefaultBodyLimit::max(16 * 1024)).with_state(shared);
        let server = tokio::spawn(async move {
            let _ = serve(listener, router).await;
        });
        Ok(Self { address, code, server })
    }

    /// The address for the QR code, which carries the code.
    pub fn link(&self) -> String {
        format!("{}/?k={}", self.address, self.code)
    }
}

impl Drop for Setup {
    fn drop(&mut self) {
        self.server.abort();
    }
}

/// The address other devices on the network reach this one at. Nothing is sent.
fn local_address() -> Option<IpAddr> {
    let socket = UdpSocket::bind((Ipv4Addr::UNSPECIFIED, 0)).ok()?;
    socket.connect((Ipv4Addr::new(192, 0, 2, 1), 9)).ok()?;
    Some(socket.local_addr().ok()?.ip()).filter(|ip| !ip.is_unspecified())
}

async fn show(Query(page): Query<Page>) -> Html<String> {
    Html(render(&page.k, ""))
}

async fn add(State(shared): State<Arc<Shared>>, Form(page): Form<Page>) -> (StatusCode, Html<String>) {
    if shared.wrong.load(Ordering::Relaxed) >= MAX_WRONG_CODES {
        let text = "Too many wrong codes. Close and reopen Add-ons on your TV or computer.";
        return (StatusCode::TOO_MANY_REQUESTS, Html(render("", text)));
    }
    if page.k.trim() != shared.code {
        shared.wrong.fetch_add(1, Ordering::Relaxed);
        return (StatusCode::FORBIDDEN, Html(render("", "That code doesn't match the one on the screen.")));
    }
    let link = match page.kind.as_str() {
        "xtream" => portal::xtream(&page.server, &page.user, &page.password),
        "stalker" => portal::stalker(&page.server, &page.mac, &page.user, &page.password),
        "media" => servers::sign_in_link(&page.server, &page.user, &page.password),
        "plex" => Ok(servers::PLEX_SIGN_IN.to_owned()),
        "key" if !page.key.trim().is_empty() => Ok(format!("{}{}:{}", debrid::KEY, page.service, page.key.trim())),
        "key" => Err(anyhow::anyhow!("Paste the key first.")),
        _ => Ok(page.link),
    };
    let link = match link {
        Ok(link) => link,
        Err(error) => return (StatusCode::BAD_REQUEST, Html(render(&page.k, &error.to_string()))),
    };
    let (reply, answer) = oneshot::channel();
    let sent = shared.links.send((link, reply)).await.is_ok();
    let text = if sent { answer.await.ok() } else { None };
    (StatusCode::OK, Html(render(&page.k, text.as_deref().unwrap_or("NUVIO MAX isn't answering. Try again."))))
}

fn escape(text: &str) -> String {
    text.replace('&', "&amp;").replace('<', "&lt;").replace('>', "&gt;").replace('"', "&quot;")
}

fn render(code: &str, message: &str) -> String {
    include_str!("setup.html").replace("{code}", &escape(code)).replace("{message}", &escape(message))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[tokio::test]
    async fn needs_the_code_on_the_screen() {
        let (links, mut incoming) = mpsc::channel(1);
        let setup = Setup::start(links).await.unwrap();
        tokio::spawn(async move {
            while let Some((link, reply)) = incoming.recv().await {
                let _ = reply.send(format!("Added <{link}>"));
            }
        });
        let client = reqwest::Client::builder().no_proxy().build().unwrap();
        let post = |code: String| {
            let request = client.post(&setup.address).header("Content-Type", "application/x-www-form-urlencoded");
            request.body(format!("k={code}&link=a.test")).send()
        };
        let good = post(setup.code.clone()).await.unwrap();
        assert!(good.text().await.unwrap().contains("Added &lt;a.test&gt;"));
        let login = post(format!("{}&kind=media&server=attic&user=me&password=p%26w", setup.code)).await.unwrap();
        assert!(
            login
                .text()
                .await
                .unwrap()
                .contains("Added &lt;server-sign-in:[&quot;attic&quot;,&quot;me&quot;,&quot;p&amp;w&quot;]")
        );
        let key = post(format!("{}&kind=key&service=TorBox&key=+abc-1+", setup.code)).await.unwrap();
        assert!(key.text().await.unwrap().contains("Added &lt;service-key:TorBox:abc-1&gt;"));
        for _ in 0..MAX_WRONG_CODES {
            assert_eq!(post("wrong".into()).await.unwrap().status(), 403);
        }
        assert_eq!(post(setup.code.clone()).await.unwrap().status(), 429);
    }
}
