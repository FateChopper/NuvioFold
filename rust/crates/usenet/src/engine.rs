//! Runs Nuvio's Usenet engine, a program of its own that lies next to the app, and has it open releases. It gives each
//! video an address on this device. What it needs to know goes through its input, where no other program can read it.

use std::path::PathBuf;
use std::process::Stdio;
use std::time::Duration;

use anyhow::{Context, Result, bail, ensure};
use rand::Rng;
use reqwest::{Client, StatusCode};
use serde_json::{Value, json};
use tokio::io::{AsyncBufReadExt, AsyncWriteExt, BufReader};
use tokio::process::{Child, ChildStdin, Command};
use tokio::sync::{Mutex, watch};

const START: Duration = Duration::from_secs(15);
/// Opening reads the list of a release and its first parts.
const OPEN: Duration = Duration::from_secs(120);
const MEMORY_MIB: u32 = 256;

#[derive(Debug, Clone, Default, PartialEq)]
pub struct Wanted {
    pub nzb: String,
    /// The news servers with their passwords.
    pub servers: Vec<String>,
    pub headers: Vec<(String, String)>,
    pub file: Option<i32>,
    pub file_name: Option<String>,
    pub episode: Option<(i64, i64)>,
    /// Whether the user's own servers may be at home. An add-on's never are.
    pub at_home: bool,
}

pub struct Opened {
    pub url: String,
    pub name: String,
    /// Subtitles among the files, with their languages.
    pub subtitles: Vec<(String, String)>,
}

struct Running {
    program: Child,
    /// The engine ends when this closes, also when the app is gone.
    input: ChildStdin,
    port: u16,
    token: String,
}

pub struct Engine {
    program: Option<PathBuf>,
    cache: PathBuf,
    client: Client,
    running: Mutex<Option<Running>>,
    /// Counts what was opened or stopped, because each ends what is still being opened.
    turn: watch::Sender<u64>,
}

impl Engine {
    /// Without a program nothing can be opened, such as in a build that left it out.
    pub fn new(program: Option<PathBuf>, cache: PathBuf) -> Self {
        // Never through a proxy, as it runs here.
        let client = Client::builder().no_proxy().build().unwrap_or_default();
        Self { program, cache, client, running: Mutex::new(None), turn: watch::Sender::new(0) }
    }

    pub fn is_there(&self) -> bool {
        self.program.is_some()
    }

    /// Opens a release in place of the one before. The error is for the viewer.
    pub async fn open(&self, wanted: &Wanted) -> Result<Opened> {
        ensure!(!wanted.servers.is_empty(), "It names no Usenet server. Add yours in Settings under Usenet");
        self.turn.send_modify(|turn| *turn += 1);
        let mut turn = self.turn.subscribe();
        tokio::select! {
            // Dropping the question ends the engine's work on it.
            _ = turn.changed() => bail!("Another one was chosen"),
            opened = self.ask(wanted) => opened,
        }
    }

    async fn ask(&self, wanted: &Wanted) -> Result<Opened> {
        let (here, token) = {
            let mut running = self.running.lock().await;
            let gone = |running: &mut Running| !matches!(running.program.try_wait(), Ok(None));
            if running.as_mut().is_none_or(gone) {
                *running = Some(self.start().await?);
            }
            let engine = running.as_ref().expect("it was just started");
            (format!("http://127.0.0.1:{}", engine.port), engine.token.clone())
        };
        let headers: serde_json::Map<String, Value> =
            wanted.headers.iter().map(|(name, value)| (name.clone(), value.as_str().into())).collect();
        let mut order = json!({
            "keepSessionId": "", "cacheScope": "nuvio", "nzbUrl": wanted.nzb, "servers": wanted.servers,
            "headers": headers,
            "config": {
                "profile": "balanced", "fastMkvStartup": true, "fastNzbFetch": true, "cacheNzb": true,
                "allowPrivateNetwork": wanted.at_home,
            },
        });
        if let Some(file) = wanted.file {
            order["fileIdx"] = file.into();
        }
        if let Some(name) = &wanted.file_name {
            order["fileMustInclude"] = name.as_str().into();
        }
        if let Some((season, number)) = wanted.episode {
            (order["season"], order["episode"]) = (season.into(), number.into());
        }
        let order = order.to_string();
        let mut tries = 0;
        let text = loop {
            let asked = self.client.post(format!("{here}/sessions")).bearer_auth(&token).timeout(OPEN);
            let asked = asked.header("Content-Type", "application/json").body(order.clone());
            let answer = asked.send().await.ok().context("The Usenet engine didn't answer")?;
            let status = answer.status();
            let kind = answer.headers().get("X-Usenet-Failure").and_then(|kind| kind.to_str().ok()).map(str::to_owned);
            let text = answer.text().await.ok().context("The Usenet engine didn't answer")?;
            if status.is_success() {
                break text;
            }
            // It may still be ending the one before.
            if status != StatusCode::CONFLICT || tries >= 20 {
                bail!(problem(kind.as_deref().unwrap_or_default(), text.trim()));
            }
            tries += 1;
            tokio::time::sleep(Duration::from_millis(100)).await;
        };
        let answer: Value = serde_json::from_str(&text)?;
        let word = |value: &Value, name: &str| value[name].as_str().unwrap_or_default().to_owned();
        let path = word(&answer, "path");
        ensure!(path.starts_with("/stream/"), "The Usenet engine couldn't open it");
        let subtitles = answer["subtitles"].as_array().into_iter().flatten().filter_map(|subtitle| {
            let id = match &subtitle["id"] {
                Value::String(id) => id.clone(),
                Value::Number(id) => id.to_string(),
                _ => return None,
            };
            let place = format!("{here}/subtitle/{}/{id}/{}", word(&answer, "id"), coded(&word(subtitle, "filename")));
            Some((place, word(subtitle, "lang")))
        });
        let url = here.clone() + &path.split('/').map(coded).collect::<Vec<_>>().join("/");
        Ok(Opened { url, name: word(&answer, "filename"), subtitles: subtitles.collect() })
    }

    /// Ends it, and all of its connections with it. The next release starts it again within a moment.
    pub async fn stop(&self) {
        self.turn.send_modify(|turn| *turn += 1);
        let Some(mut running) = self.running.lock().await.take() else { return };
        drop(running.input);
        if tokio::time::timeout(Duration::from_secs(2), running.program.wait()).await.is_err() {
            let _ = running.program.kill().await;
        }
    }

    async fn start(&self) -> Result<Running> {
        let program = self.program.as_ref().context("This version comes without the Usenet engine")?;
        let _ = std::fs::create_dir_all(&self.cache);
        let mut command = Command::new(program);
        // Go then gives memory back at once.
        command.env("GODEBUG", "madvdontneed=1");
        command.stdin(Stdio::piped()).stdout(Stdio::piped()).stderr(Stdio::null()).kill_on_drop(true);
        #[cfg(windows)]
        command.creation_flags(0x0800_0000); // Without a window.
        let mut program = command.spawn().context("The Usenet engine didn't start")?;
        let mut input = program.stdin.take().context("The Usenet engine didn't start")?;
        let output = program.stdout.take().context("The Usenet engine didn't start")?;
        let mut token = [0u8; 32];
        rand::rng().fill(&mut token);
        let token: String = token.iter().map(|byte| format!("{byte:02x}")).collect();
        let first = json!({
            "token": token, "certificates": certificates(), "memoryMiB": MEMORY_MIB, "nzbCacheDir": self.cache,
        });
        input.write_all(format!("{first}\n").as_bytes()).await?;
        input.flush().await?;
        let mut line = String::new();
        let mut output = BufReader::new(output);
        let ready = tokio::time::timeout(START, output.read_line(&mut line)).await;
        ready.context("The Usenet engine didn't start")??;
        let ready: Value = serde_json::from_str(&line).context("The Usenet engine didn't start")?;
        let port = ready["port"].as_u64().and_then(|port| u16::try_from(port).ok());
        ensure!(ready["protocol"] == 1, "The Usenet engine is of another version");
        Ok(Running { program, input, port: port.context("The Usenet engine didn't start")?, token })
    }
}

/// Why a release can't be played, in the viewer's words.
fn problem(kind: &str, text: &str) -> String {
    match kind {
        "missing-article" | "hole-limit" | "blank-content" => {
            "Parts of this release are gone. Choose another one".into()
        }
        "invalid-article" => "This release is damaged or packed so that it can't be played. Choose another one".into(),
        "provider-authentication" => "The news server refused the user name or password".into(),
        "provider-quota" => "The news server has reached its limit for now".into(),
        _ if text.contains("no video matches") => "This release has no video that fits. Choose another one".into(),
        _ if text.is_empty() => "This release couldn't be opened. Choose another one".into(),
        _ => text.chars().take(200).collect(),
    }
}

/// The certificates that Android trusts. The engine finds those of other systems itself.
fn certificates() -> Vec<String> {
    if !cfg!(target_os = "android") {
        return Vec::new();
    }
    let folders = ["/apex/com.android.conscrypt/cacerts", "/system/etc/security/cacerts"];
    let files = folders.iter().find_map(|folder| std::fs::read_dir(folder).ok());
    let texts = files.into_iter().flatten().flatten().filter_map(|file| std::fs::read_to_string(file.path()).ok());
    // Android writes what each one says below it.
    texts
        .filter_map(|text| {
            let end = "-----END CERTIFICATE-----";
            let (from, to) = (text.find("-----BEGIN CERTIFICATE-----")?, text.find(end)?);
            Some(format!("{}\n", text.get(from..to + end.len())?))
        })
        .collect()
}

fn coded(text: &str) -> String {
    let plain = |byte: &u8| byte.is_ascii_alphanumeric() || b"-_.~".contains(byte);
    text.bytes().map(|byte| if plain(&byte) { char::from(byte).to_string() } else { format!("%{byte:02X}") }).collect()
}
