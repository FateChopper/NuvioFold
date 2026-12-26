//! The talk with one TV, over the Cast v2 protocol: Google's own receiver there plays the video, and tells how far it
//! is. The app speaks it itself, as the phone's does.

use std::net::{IpAddr, SocketAddr};
use std::sync::{Arc, Mutex, PoisonError};
use std::time::{Duration, Instant};

use anyhow::{Result, ensure};
use nuvio_translate::captions::Cue;
use serde_json::{Value, json};
use tokio::io::{AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt};
use tokio::net::TcpStream;
use tokio::sync::mpsc;
use tokio::time::{interval, sleep, timeout};
use tokio_rustls::client::TlsStream;
use tokio_rustls::{TlsConnector, rustls};

use super::relay::{Relay, opens_itself};
use super::{Media, Playback, Problem};
use crate::dictionary::plain;

const SENDER: &str = "sender-0";
const RECEIVER: &str = "receiver-0";
/// The receiver that Google has on every such TV.
const APP: &str = "CC1AD845";
const CONNECTION: &str = "urn:x-cast:com.google.cast.tp.connection";
const HEARTBEAT: &str = "urn:x-cast:com.google.cast.tp.heartbeat";
const CONTROL: &str = "urn:x-cast:com.google.cast.receiver";
const MEDIA: &str = "urn:x-cast:com.google.cast.media";

const CONNECT: Duration = Duration::from_secs(6);
const BEAT: Duration = Duration::from_secs(5);
const SILENCE: Duration = Duration::from_secs(15);
const LAUNCH: Duration = Duration::from_secs(25);
const LOAD: Duration = Duration::from_secs(60);
const RETRY: Duration = Duration::from_millis(1500);
const FAILURES: u32 = 4;
const LARGEST: usize = 1024 * 1024;

pub enum Ask {
    Load { media: Box<Media>, start: f64, number: u32 },
    Captions(Option<crate::player::Subtitle>),
    Pause(bool),
    Seek(f64),
    Speed(f64),
    Volume(f64),
    Mute(bool),
}

pub type Shown = Arc<Mutex<Playback>>;

pub fn look(shown: &Shown) -> std::sync::MutexGuard<'_, Playback> {
    shown.lock().unwrap_or_else(PoisonError::into_inner)
}

pub struct Link {
    shown: Shown,
    output: mpsc::Sender<Vec<u8>>,
    relay: Option<Relay>,
    request: u64,
    /// Where the receiver's player listens, once it runs.
    transport: Option<String>,
    session: Option<String>,
    /// The number the TV gave the video.
    video: Option<i64>,
    media: Option<Media>,
    /// Which [`Playback::load`] this is about.
    number: u32,
    /// The addresses and kinds to try, one after the other.
    ways: Vec<(String, &'static str)>,
    way: usize,
    captions: Option<String>,
    /// The request that opens the video, until it is answered.
    loading: Option<u64>,
    /// When the TV has taken too long for what it does.
    late: Option<Instant>,
    /// What the viewer asked for while the TV was opening the video.
    paused: bool,
    sent_paused: bool,
    speed: f64,
    target: Option<f64>,
}

/// Talks to the TV until nobody asks any more, which stops what plays there.
pub async fn talk(address: SocketAddr, mut asks: mpsc::UnboundedReceiver<Ask>, shown: Shown) {
    let mut link = Link {
        shown,
        output: mpsc::channel(1).0,
        relay: None,
        request: 0,
        transport: None,
        session: None,
        video: None,
        media: None,
        number: 0,
        ways: Vec::new(),
        way: 0,
        captions: None,
        loading: None,
        late: None,
        paused: false,
        sent_paused: false,
        speed: 1.0,
        target: None,
    };
    let mut failures = 0;
    // The TV plays on through a short break in the network.
    while failures <= FAILURES {
        match timeout(CONNECT, connect(address)).await {
            Ok(Ok((stream, here))) => match link.converse(stream, here, &mut asks).await {
                Left::Closed => return,
                Left::Lost(heard) => failures = if heard { 1 } else { failures + 1 },
            },
            Ok(Err(error)) => {
                eprintln!("The TV can't be reached: {error}");
                failures += 1;
            }
            Err(_) => failures += 1,
        }
        if asks.is_closed() {
            return;
        }
        sleep(RETRY).await;
    }
    link.end(Problem::Unreachable);
}

enum Left {
    /// The app is done with it.
    Closed,
    /// The connection broke, after the TV said something or not.
    Lost(bool),
}

/// The connection, and where this computer is on the TV's network.
async fn connect(address: SocketAddr) -> Result<(TlsStream<TcpStream>, IpAddr)> {
    let stream = TcpStream::connect(address).await?;
    stream.set_nodelay(true)?;
    let here = stream.local_addr()?.ip();
    let provider = Arc::new(rustls::crypto::aws_lc_rs::default_provider());
    let config = rustls::ClientConfig::builder_with_provider(provider)
        .with_safe_default_protocol_versions()?
        .dangerous()
        .with_custom_certificate_verifier(Arc::new(OwnSignature))
        .with_no_client_auth();
    let name = rustls::pki_types::ServerName::IpAddress(address.ip().into());
    Ok((TlsConnector::from(Arc::new(config)).connect(name, stream).await?, here))
}

/// A TV signs its own certificate, so there is no authority to ask about it. Only this connection trusts it.
#[derive(Debug)]
struct OwnSignature;

impl rustls::client::danger::ServerCertVerifier for OwnSignature {
    fn verify_server_cert(
        &self,
        _: &rustls::pki_types::CertificateDer<'_>,
        _: &[rustls::pki_types::CertificateDer<'_>],
        _: &rustls::pki_types::ServerName<'_>,
        _: &[u8],
        _: rustls::pki_types::UnixTime,
    ) -> Result<rustls::client::danger::ServerCertVerified, rustls::Error> {
        Ok(rustls::client::danger::ServerCertVerified::assertion())
    }

    fn verify_tls12_signature(
        &self,
        _: &[u8],
        _: &rustls::pki_types::CertificateDer<'_>,
        _: &rustls::DigitallySignedStruct,
    ) -> Result<rustls::client::danger::HandshakeSignatureValid, rustls::Error> {
        Ok(rustls::client::danger::HandshakeSignatureValid::assertion())
    }

    fn verify_tls13_signature(
        &self,
        _: &[u8],
        _: &rustls::pki_types::CertificateDer<'_>,
        _: &rustls::DigitallySignedStruct,
    ) -> Result<rustls::client::danger::HandshakeSignatureValid, rustls::Error> {
        Ok(rustls::client::danger::HandshakeSignatureValid::assertion())
    }

    fn supported_verify_schemes(&self) -> Vec<rustls::SignatureScheme> {
        rustls::crypto::aws_lc_rs::default_provider().signature_verification_algorithms.supported_schemes()
    }
}

impl Link {
    async fn converse(
        &mut self,
        stream: impl AsyncRead + AsyncWrite + Send + 'static,
        here: IpAddr,
        asks: &mut mpsc::UnboundedReceiver<Ask>,
    ) -> Left {
        if self.relay.is_none() {
            self.relay = Relay::start(here).await.inspect_err(|error| eprintln!("Nothing can be shared: {error}")).ok();
        }
        let (mut input, mut output) = tokio::io::split(stream);
        let (heard, mut messages) = mpsc::channel(32);
        let (send, mut sent) = mpsc::channel::<Vec<u8>>(64);
        self.output = send;
        let mut tasks = tokio::task::JoinSet::new();
        tasks.spawn(async move {
            while let Ok(Ok(message)) = timeout(SILENCE, read(&mut input)).await {
                if heard.send(message).await.is_err() {
                    return;
                }
            }
        });
        let writer = tokio::spawn(async move {
            while let Some(message) = sent.recv().await {
                if output.write_all(&message).await.is_err() || output.flush().await.is_err() {
                    return;
                }
            }
            let _ = output.shutdown().await;
        });
        self.send(RECEIVER, CONNECTION, json!({ "type": "CONNECT" })).await;
        // After a break the player may still be there.
        match self.session {
            Some(_) => self.ask(RECEIVER, CONTROL, json!({ "type": "GET_STATUS" })).await,
            None => self.ask(RECEIVER, CONTROL, json!({ "type": "LAUNCH", "appId": APP })).await,
        };
        self.late = Some(Instant::now() + LAUNCH);
        let mut beat = interval(BEAT);
        let mut any = false;
        loop {
            tokio::select! {
                message = messages.recv() => match message {
                    Some(message) => {
                        any = true;
                        self.hear(message).await;
                    }
                    None => break,
                },
                ask = asks.recv() => match ask {
                    Some(ask) => self.obey(ask).await,
                    None => {
                        if let Some(session) = self.session.take() {
                            self.ask(RECEIVER, CONTROL, json!({ "type": "STOP", "sessionId": session })).await;
                        }
                        self.send(RECEIVER, CONNECTION, json!({ "type": "CLOSE" })).await;
                        // Once nobody can write any more, the writer sends the rest and ends.
                        self.output = mpsc::channel(1).0;
                        let _ = timeout(Duration::from_secs(3), writer).await;
                        return Left::Closed;
                    }
                },
                _ = beat.tick() => {
                    self.send(RECEIVER, HEARTBEAT, json!({ "type": "PING" })).await;
                    self.steer("GET_STATUS", json!({})).await;
                    self.look_at_the_clock().await;
                }
            }
        }
        writer.abort();
        self.transport = None;
        self.loading = None;
        Left::Lost(any)
    }

    async fn look_at_the_clock(&mut self) {
        if self.late.is_none_or(|late| late > Instant::now()) {
            return;
        }
        self.late = None;
        if self.transport.is_none() {
            self.end(Problem::Unreachable);
        } else if self.loading.is_some() {
            self.try_next().await;
        }
    }

    // What the viewer wants

    async fn obey(&mut self, ask: Ask) {
        match ask {
            Ask::Load { media, start, number } => {
                self.media = Some(*media);
                self.number = number;
                (self.ways, self.way, self.captions) = (Vec::new(), 0, None);
                (self.video, self.paused, self.target, self.speed) = (None, false, None, 1.0);
                self.place(start);
                self.read_captions().await;
                if self.transport.is_some() {
                    self.load().await;
                }
            }
            Ask::Captions(captions) => {
                let Some(media) = &mut self.media else { return };
                media.captions = captions;
                self.read_captions().await;
                // A TV takes new subtitles only with the video.
                if self.video.is_some() || self.loading.is_some() {
                    self.load().await;
                }
            }
            Ask::Pause(paused) => {
                self.paused = paused;
                // The TV forgets a video that has ended, so it opens it again.
                let ended = look(&self.shown).ended;
                if ended && !paused {
                    self.place(0.0);
                    return self.load().await;
                }
                self.steer(if paused { "PAUSE" } else { "PLAY" }, json!({})).await;
            }
            Ask::Seek(position) => {
                if self.video.is_none() {
                    self.target = Some(position);
                }
                self.steer("SEEK", json!({ "currentTime": position })).await;
            }
            Ask::Speed(speed) => {
                self.speed = speed;
                self.steer("SET_PLAYBACK_RATE", json!({ "playbackRate": speed })).await;
            }
            Ask::Volume(level) => {
                let volume = json!({ "type": "SET_VOLUME", "volume": { "level": level } });
                self.ask(RECEIVER, CONTROL, volume).await;
            }
            Ask::Mute(muted) => {
                let volume = json!({ "type": "SET_VOLUME", "volume": { "muted": muted } });
                self.ask(RECEIVER, CONTROL, volume).await;
            }
        }
    }

    async fn read_captions(&mut self) {
        self.captions = None;
        let Some(file) = self.media.as_ref().and_then(|media| media.captions.clone()) else { return };
        let read = crate::translation::subtitle(&file.url, Some(&file.language));
        match timeout(Duration::from_secs(8), read).await {
            Ok(Ok(cues)) => self.captions = Some(web_vtt(&cues)),
            Ok(Err(error)) => eprintln!("The TV gets no subtitles: {error}"),
            Err(_) => eprintln!("The TV gets no subtitles: they took too long"),
        }
    }

    async fn load(&mut self) {
        let (Some(media), Some(transport)) = (&self.media, self.transport.clone()) else { return };
        let Some(relay) = &self.relay else { return self.end(Problem::CannotPlay) };
        if self.ways.is_empty() {
            let kind = relay.kind(&media.url, &media.headers).await;
            if opens_itself(&media.url, &media.headers) {
                self.ways.push((media.url.clone(), kind));
            }
            // The parts of a DASH video have names that only the TV works out, so those can't go through here.
            if kind != "application/dash+xml" {
                let shared = relay.share(&media.url, &media.headers, kind);
                self.ways.push((shared.clone(), kind));
                // Many TVs play Matroska, but only when it isn't called that.
                if kind == "video/x-matroska" {
                    self.ways.push((relay.share(&media.url, &media.headers, "video/mp4"), "video/mp4"));
                }
            }
        }
        let Some((url, kind)) = self.ways.get(self.way) else { return self.end(Problem::CannotPlay) };
        let start = look(&self.shown).position;
        let mut about = json!({ "metadataType": 0, "title": media.title });
        if !media.subtitle.is_empty() {
            about["subtitle"] = json!(media.subtitle);
        }
        if let Some(art) = media.art.as_ref().filter(|art| opens_itself(art, &[])) {
            about["images"] = json!([{ "url": art }]);
        }
        let mut what = json!({
            "contentId": url,
            "contentUrl": url,
            "contentType": kind,
            "streamType": if media.live { "LIVE" } else { "BUFFERED" },
            "metadata": about,
        });
        let mut request = json!({
            "type": "LOAD",
            "sessionId": self.session,
            "autoplay": !self.paused,
        });
        if !media.live {
            request["currentTime"] = json!(start);
        }
        if let (Some(captions), Some(file)) = (&self.captions, &media.captions) {
            what["tracks"] = json!([{
                "trackId": 1,
                "type": "TEXT",
                "subtype": "SUBTITLES",
                "trackContentId": relay.share_text(captions.clone(), "text/vtt; charset=utf-8"),
                "trackContentType": "text/vtt",
                "name": file.name,
                "language": if file.language.is_empty() { "en" } else { &file.language },
            }]);
            what["textTrackStyle"] = json!({
                "backgroundColor": "#00000000",
                "foregroundColor": "#FFFFFFFF",
                "edgeType": "OUTLINE",
                "edgeColor": "#000000FF",
            });
            request["activeTrackIds"] = json!([1]);
        }
        request["media"] = what;
        self.video = None;
        self.sent_paused = self.paused;
        self.late = Some(Instant::now() + LOAD);
        self.change(|shown| (shown.loading, shown.ended) = (true, false));
        self.loading = Some(self.ask(&transport, MEDIA, request).await);
    }

    async fn try_next(&mut self) {
        (self.loading, self.late) = (None, None);
        self.way += 1;
        // Not at once inside itself, which a future can't be.
        Box::pin(self.load()).await;
    }

    // What the TV says

    async fn hear(&mut self, message: Message) {
        let Ok(body) = serde_json::from_str::<Value>(&message.payload) else { return };
        let kind = body["type"].as_str().unwrap_or_default();
        match (message.namespace.as_str(), kind) {
            (HEARTBEAT, "PING") => self.send(&message.source, HEARTBEAT, json!({ "type": "PONG" })).await,
            (CONNECTION, "CLOSE") if Some(&message.source) == self.transport.as_ref() => self.end(Problem::Ended),
            (CONTROL, "RECEIVER_STATUS") => self.receiver(&body["status"]).await,
            (CONTROL, "LAUNCH_ERROR") => self.end(Problem::Unreachable),
            (MEDIA, "MEDIA_STATUS") => self.told(&body["status"][0], body["requestId"].as_u64()).await,
            (MEDIA, "LOAD_FAILED" | "LOAD_CANCELLED" | "INVALID_REQUEST" | "ERROR")
                if self.loading.is_some() && body["requestId"].as_u64() == self.loading =>
            {
                self.try_next().await;
            }
            _ => {}
        }
    }

    async fn receiver(&mut self, status: &Value) {
        let (level, muted) = (status["volume"]["level"].as_f64(), status["volume"]["muted"].as_bool());
        {
            let mut shown = look(&self.shown);
            shown.volume = level.or(shown.volume);
            shown.muted = muted.unwrap_or(shown.muted);
        }
        let apps = status["applications"].as_array();
        let app = apps.into_iter().flatten().find(|app| app["appId"] == APP);
        let Some((app, session)) = app.and_then(|app| Some((app, app["sessionId"].as_str()?))) else {
            // Somebody started something else on the TV, or turned it off.
            if self.session.take().is_some() {
                self.end(Problem::Ended);
            }
            return;
        };
        let same = self.session.as_deref() == Some(session);
        if same && self.transport.is_some() {
            return;
        }
        let Some(transport) = app["transportId"].as_str() else { return };
        (self.session, self.transport, self.late) = (Some(session.to_owned()), Some(transport.to_owned()), None);
        self.send(transport, CONNECTION, json!({ "type": "CONNECT" })).await;
        if same && self.video.is_some() {
            self.steer("GET_STATUS", json!({})).await;
        } else if self.media.is_some() {
            self.load().await;
        }
    }

    async fn told(&mut self, status: &Value, request: Option<u64>) {
        let Some(video) = status["mediaSessionId"].as_i64() else { return };
        let state = status["playerState"].as_str().unwrap_or_default();
        let reason = status["idleReason"].as_str().unwrap_or_default();
        if self.loading.is_some() {
            let failed = state == "IDLE" && reason == "ERROR";
            // Reports on what played before still come in.
            if request != self.loading && !failed {
                return;
            }
            if failed {
                return self.try_next().await;
            }
            (self.loading, self.late, self.video) = (None, None, Some(video));
            if state != "IDLE" {
                self.catch_up().await;
            }
        }
        if self.video != Some(video) {
            return;
        }
        if state == "IDLE" {
            match reason {
                "FINISHED" => {
                    self.video = None;
                    self.change(|shown| {
                        (shown.position, shown.loading, shown.ended) = (shown.duration, false, true);
                    });
                }
                "ERROR" => self.try_next().await,
                "CANCELLED" | "INTERRUPTED" => self.end(Problem::Ended),
                _ => {}
            }
            return;
        }
        if let Some(position) = status["currentTime"].as_f64() {
            self.place(position);
        }
        let duration = status["media"]["duration"].as_f64().filter(|length| length.is_finite() && *length > 0.0);
        let speed = status["playbackRate"].as_f64().filter(|speed| *speed > 0.0);
        self.change(|shown| {
            shown.loading = matches!(state, "BUFFERING" | "LOADING");
            shown.paused = state == "PAUSED";
            shown.ended = false;
            shown.opened = true;
            shown.duration = duration.unwrap_or(shown.duration);
            shown.speed = speed.unwrap_or(shown.speed);
        });
    }

    /// Tells the TV what was asked of it while it was opening the video.
    async fn catch_up(&mut self) {
        if let Some(position) = self.target.take() {
            self.steer("SEEK", json!({ "currentTime": position })).await;
        }
        if self.speed != 1.0 {
            self.steer("SET_PLAYBACK_RATE", json!({ "playbackRate": self.speed })).await;
        }
        if self.paused != self.sent_paused {
            self.steer(if self.paused { "PAUSE" } else { "PLAY" }, json!({})).await;
        }
    }

    fn end(&mut self, problem: Problem) {
        (self.loading, self.late, self.video) = (None, None, None);
        look(&self.shown).problem = Some(problem);
    }

    /// Changes what is known of the video, unless the app wants another one by now.
    fn change(&self, change: impl FnOnce(&mut Playback)) {
        let mut shown = look(&self.shown);
        if shown.load == self.number {
            change(&mut shown);
        }
    }

    fn place(&self, position: f64) {
        self.change(|shown| (shown.position, shown.at) = (position, Instant::now()));
    }

    // Sending

    /// Tells the player on the TV something about the video.
    async fn steer(&mut self, kind: &str, mut body: Value) {
        let (Some(video), Some(transport)) = (self.video, self.transport.clone()) else { return };
        body["type"] = json!(kind);
        body["mediaSessionId"] = json!(video);
        self.ask(&transport, MEDIA, body).await;
    }

    async fn ask(&mut self, to: &str, namespace: &str, mut body: Value) -> u64 {
        self.request += 1;
        body["requestId"] = json!(self.request);
        self.send(to, namespace, body).await;
        self.request
    }

    async fn send(&self, to: &str, namespace: &str, body: Value) {
        // When it can't be sent, the reader notices too, and connects again.
        let _ = self.output.send(written(to, namespace, &body.to_string())).await;
    }
}

/// What goes back and forth: a small Protocol Buffers message with its length in front.
struct Message {
    source: String,
    namespace: String,
    payload: String,
}

fn written(to: &str, namespace: &str, payload: &str) -> Vec<u8> {
    let mut body = vec![0x08, 0];
    for (field, text) in [(2, SENDER), (3, to), (4, namespace)] {
        put(&mut body, field, text);
    }
    // It is text.
    body.extend([0x28, 0]);
    put(&mut body, 6, payload);
    let mut message = (body.len() as u32).to_be_bytes().to_vec();
    message.append(&mut body);
    message
}

fn put(body: &mut Vec<u8>, field: u8, text: &str) {
    body.push(field << 3 | 2);
    let mut length = text.len();
    while length >= 0x80 {
        body.push(length as u8 | 0x80);
        length >>= 7;
    }
    body.push(length as u8);
    body.extend(text.as_bytes());
}

async fn read(input: &mut (impl AsyncRead + Unpin)) -> Result<Message> {
    let length = input.read_u32().await? as usize;
    ensure!(length <= LARGEST, "The TV's message is too long");
    let mut body = vec![0; length];
    input.read_exact(&mut body).await?;
    Ok(understood(&body))
}

fn understood(body: &[u8]) -> Message {
    let mut message = Message { source: String::new(), namespace: String::new(), payload: String::new() };
    let mut rest = body;
    while let Some(key) = number(&mut rest) {
        match key & 7 {
            0 => {
                number(&mut rest);
            }
            2 => {
                let length = number(&mut rest).and_then(|length| usize::try_from(length).ok());
                let Some((part, after)) = length.and_then(|length| rest.split_at_checked(length)) else { break };
                rest = after;
                let text = || String::from_utf8_lossy(part).into_owned();
                match key >> 3 {
                    2 => message.source = text(),
                    4 => message.namespace = text(),
                    6 => message.payload = text(),
                    _ => {}
                }
            }
            _ => break,
        }
    }
    message
}

fn number(rest: &mut &[u8]) -> Option<u64> {
    let mut number = 0;
    for shift in (0..64).step_by(7) {
        let (&byte, after) = rest.split_first()?;
        *rest = after;
        number |= u64::from(byte & 0x7F) << shift;
        if byte & 0x80 == 0 {
            return Some(number);
        }
    }
    None
}

/// WebVTT, the only subtitles such a TV reads.
fn web_vtt(cues: &[Cue]) -> String {
    let time = |all: i64| {
        let all = all.max(0);
        format!("{:02}:{:02}:{:02}.{:03}", all / 3_600_000, all / 60_000 % 60, all / 1000 % 60, all % 1000)
    };
    let mut file = "WEBVTT\n\n".to_owned();
    for cue in cues {
        let safe = |line: &str| plain(line).replace('&', "&amp;").replace('<', "&lt;").replace("-->", "->");
        let lines: Vec<String> = cue.text.lines().map(safe).filter(|line| !line.trim().is_empty()).collect();
        if !lines.is_empty() && cue.end > cue.start {
            file += &format!("{} --> {}\n{}\n\n", time(cue.start), time(cue.end), lines.join("\n"));
        }
    }
    file
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn messages_are_read_as_they_were_written() {
        let long = "x".repeat(300);
        let message = written("receiver-0", MEDIA, &long);
        assert_eq!(message[..4], ((message.len() - 4) as u32).to_be_bytes());
        let read = understood(&message[4..]);
        assert_eq!((read.source.as_str(), read.namespace.as_str(), read.payload), (SENDER, MEDIA, long));
        // Broken off anywhere.
        for length in 0..message.len() - 4 {
            understood(&message[4..4 + length]);
        }
    }

    #[test]
    fn writes_subtitles_for_a_tv() {
        let cue = |start, end, text: &str| Cue { start, end, text: text.into() };
        let cues = [cue(1500, 3_723_004, "<i>Tom & Jerry</i>\n5 < 6"), cue(5000, 5000, "Gone"), cue(1, 2, " ")];
        assert_eq!(web_vtt(&cues), "WEBVTT\n\n00:00:01.500 --> 01:02:03.004\nTom &amp; Jerry\n5 &lt; 6\n\n");
    }
}
