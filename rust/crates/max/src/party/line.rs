//! The party's line to the account's server: it is opened again when it breaks, and carries what everyone does.

use std::pin::pin;
use std::sync::Arc;
use std::time::{Duration, Instant};

use anyhow::{Context, Result, bail, ensure};
use futures_util::{SinkExt, StreamExt};
use serde_json::{Value, json};
use tokio::sync::mpsc;
use tokio_tungstenite::WebSocketStream;
use tokio_tungstenite::tungstenite::protocol::{Message, Role, WebSocketConfig};

use super::{Presence, Room, changed, during};
use crate::nuvio::Nuvio;

type Line = WebSocketStream<reqwest::Upgraded>;

/// Keeps the line open for as long as this device is in the party.
pub(super) async fn keep_line(
    server: Arc<Nuvio>,
    turn: u64,
    mut casts: mpsc::UnboundedReceiver<(&'static str, Value)>,
) {
    let mut wait = 1;
    while let Some(id) = during(turn, |room| room.id.clone()) {
        if let Ok(line) = connect().await {
            let topic = format!("realtime:watch-party:{id}");
            if serve(line, &server, turn, &topic, &mut casts, &mut wait).await.is_ok() {
                return;
            }
        }
        let still = during(turn, |room| {
            room.connected = false;
            let me = room.me.clone();
            room.presence.retain(|id, _| *id == me);
        });
        if still.is_none() {
            return;
        }
        changed();
        tokio::time::sleep(Duration::from_secs(wait)).await;
        wait = (wait * 2).min(15);
        // What was meant for the old line is outdated.
        while casts.try_recv().is_ok() {}
    }
}

/// Opens the line with the app's usual network client, so that certificates and proxies work the same.
async fn connect() -> Result<Line> {
    let client = reqwest::Client::builder()
        .user_agent(concat!("NuvioMax/", env!("CARGO_PKG_VERSION")))
        .http1_only()
        .connect_timeout(Duration::from_secs(10))
        .build()?;
    let ask = client
        .get(format!("{}/realtime/v1/websocket?apikey={}&vsn=1.0.0", crate::nuvio::SERVER, crate::nuvio::KEY))
        .header("connection", "Upgrade")
        .header("upgrade", "websocket")
        .header("sec-websocket-version", "13")
        .header("sec-websocket-key", tokio_tungstenite::tungstenite::handshake::client::generate_key())
        .send();
    let answer = tokio::time::timeout(Duration::from_secs(20), ask).await??;
    ensure!(answer.status() == reqwest::StatusCode::SWITCHING_PROTOCOLS, "The server has no line for parties");
    let limits = WebSocketConfig::default().max_message_size(Some(1 << 20)).max_frame_size(Some(1 << 20));
    Ok(WebSocketStream::from_raw_socket(answer.upgrade().await?, Role::Client, Some(limits)).await)
}

/// Joins the party's channel and passes messages both ways. `Ok` once the party was left.
async fn serve(
    mut line: Line,
    server: &Nuvio,
    turn: u64,
    topic: &str,
    casts: &mut mpsc::UnboundedReceiver<(&'static str, Value)>,
    wait: &mut u64,
) -> Result<()> {
    let mut token = server.access().await.map_err(|problem| anyhow::anyhow!("{problem}"))?;
    let me = during(turn, |room| room.me.clone()).unwrap_or_default();
    let mut count = 1;
    let mut pack = |topic: &str, event: &str, payload: Value| {
        count += 1;
        let text = json!({
            "topic": topic, "event": event, "payload": payload, "ref": count.to_string(), "join_ref": "1",
        });
        Message::text(text.to_string())
    };
    let hello = json!({
        "topic": topic, "event": "phx_join", "ref": "1", "join_ref": "1",
        "payload": {
            "config": {
                "broadcast": { "ack": false, "self": false },
                "presence": { "key": me, "enabled": true },
                "postgres_changes": [],
                "private": true,
            },
            "access_token": token,
        },
    });
    line.send(Message::text(hello.to_string())).await?;
    let mut beat = pin!(tokio::time::sleep(Duration::from_secs(25)));
    let mut heard = Instant::now();
    loop {
        tokio::select! {
            message = line.next() => {
                heard = Instant::now();
                let text = match message.context("The line ended")?? {
                    Message::Text(text) => text,
                    Message::Close(_) => bail!("The server hung up"),
                    _ => continue,
                };
                let Ok(mut message) = serde_json::from_str::<Value>(&text) else { continue };
                if message["topic"].as_str() != Some(topic) {
                    continue;
                }
                let payload = message["payload"].take();
                match message["event"].as_str().unwrap_or_default() {
                    "phx_reply" if message["ref"].as_str() == Some("1") => {
                        ensure!(payload["status"] == "ok", "The server didn't let this device in");
                        *wait = 1;
                        let Some(own) = during(turn, |room| {
                            room.connected = true;
                            room.greet();
                            room.own()
                        }) else { return Ok(()) };
                        let track = json!({ "type": "presence", "event": "track", "payload": own });
                        line.send(pack(topic, "presence", track)).await?;
                    }
                    "phx_error" | "phx_close" => bail!("The server closed the channel"),
                    "broadcast" => {
                        let mut payload = payload;
                        let (event, what) = (payload["event"].take(), payload["payload"].take());
                        during(turn, |room| room.heard(event.as_str().unwrap_or_default(), what));
                    }
                    "presence_state" => drop(during(turn, |room| room.came(&payload))),
                    "presence_diff" => drop(during(turn, |room| {
                        room.went(&payload["leaves"], &payload["joins"]);
                        room.came(&payload["joins"]);
                    })),
                    _ => continue,
                }
                changed();
            }
            cast = casts.recv() => {
                // The party was left when nobody can cast any more.
                let Some((event, what)) = cast else { return Ok(()) };
                let what = json!({ "type": "broadcast", "event": event, "payload": what });
                line.send(pack(topic, "broadcast", what)).await?;
            }
            () = &mut beat => {
                ensure!(heard.elapsed() < Duration::from_secs(60), "The server went quiet");
                beat.as_mut().reset(tokio::time::Instant::now() + Duration::from_secs(25));
                line.send(pack("phoenix", "heartbeat", json!({}))).await?;
                if let Ok(fresh) = server.access().await && fresh != token {
                    line.send(pack(topic, "access_token", json!({ "access_token": fresh }))).await?;
                    token = fresh;
                }
            }
        }
    }
}

impl Room {
    /// Tells everyone about this device, and asks what it missed.
    fn greet(&mut self) {
        self.cast("status", json!(self.own()));
        if let Some(playback) = &self.playback {
            self.cast("state", json!(playback));
        }
        self.cast("state_request", json!({ "member_id": self.me }));
        let last = self.said.iter().map(|said| said.id).max().filter(|id| *id > 0);
        let more = last.map_or_else(|| json!({}), |last| json!({ "p_after": last }));
        let (server, turn, body) = (self.server.clone(), self.turn, self.body(more));
        self.runtime.spawn(async move {
            let answer = server.call("watch_party_list_messages", body).await.unwrap_or_default();
            let said = answer.get("messages").and_then(|said| serde_json::from_value(said.clone()).ok());
            during(turn, |room| room.hear(said.unwrap_or_default(), last.is_some()));
            changed();
        });
    }

    fn came(&mut self, who: &Value) {
        for (id, one) in who.as_object().into_iter().flatten() {
            if self.presence.contains_key(id) {
                continue;
            }
            let told = one["metas"].as_array().and_then(|metas| metas.last()).cloned().unwrap_or_default();
            let told: Presence = serde_json::from_value(told).unwrap_or_default();
            self.see(Presence { member_id: id.clone(), ..told });
        }
    }

    fn went(&mut self, who: &Value, back: &Value) {
        let gone = who.as_object().into_iter().flatten().map(|(id, _)| id);
        let gone: Vec<_> = gone.filter(|id| **id != self.me && back.get(id).is_none()).cloned().collect();
        for id in &gone {
            self.presence.remove(id);
        }
        if !gone.is_empty() {
            self.cast("state_request", json!({ "member_id": self.me }));
        }
    }
}
