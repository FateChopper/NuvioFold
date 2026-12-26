//! Signs in to a news server, to tell whether what was typed is right.

use std::sync::Arc;
use std::time::Duration;

use anyhow::{Context, Result, bail};
use rustls_platform_verifier::BuilderVerifierExt;
use serde::{Deserialize, Serialize};
use tokio::io::{AsyncBufReadExt, AsyncRead, AsyncWrite, AsyncWriteExt, BufReader};
use tokio::net::TcpStream;
use tokio_rustls::rustls;

const PATIENCE: Duration = Duration::from_secs(12);
/// A line of an answer is never longer.
const LONGEST: u64 = 4096;

#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Provider {
    pub host: String,
    pub port: u16,
    pub tls: bool,
    pub user: String,
    pub password: String,
    pub connections: u32,
    /// Only for what the others don't have.
    pub backup: bool,
    pub enabled: bool,
}

impl Default for Provider {
    fn default() -> Self {
        Self {
            host: String::new(),
            port: 563,
            tls: true,
            user: String::new(),
            password: String::new(),
            connections: 20,
            backup: false,
            enabled: true,
        }
    }
}

/// Everything but letters and digits is written as a code.
fn coded(text: &str) -> String {
    let mut coded = String::new();
    for byte in text.bytes() {
        match byte.is_ascii_alphanumeric() || b"-_.".contains(&byte) {
            true => coded.push(byte.into()),
            false => coded.push_str(&format!("%{byte:02X}")),
        }
    }
    coded
}

impl Provider {
    pub fn is_ready(&self) -> bool {
        self.enabled && is_host(&self.host)
    }

    /// As the engine wants it. It holds the password.
    pub fn address(&self) -> String {
        let host = if self.host.contains(':') { format!("[{}]", self.host) } else { self.host.clone() };
        let user = match self.user.is_empty() && self.password.is_empty() {
            true => String::new(),
            false => format!("{}:{}@", coded(&self.user), coded(&self.password)),
        };
        let (scheme, last) = (if self.tls { "nntps" } else { "nntp" }, u8::from(self.backup) + 1);
        format!("{scheme}://{user}{host}:{}/{}?priority={last}", self.port, self.connections.clamp(1, 500))
    }

    /// Signs in. The error says what is wrong.
    pub async fn check(&self) -> Result<()> {
        if !is_host(&self.host) {
            bail!("Enter the name of the server, without https and slashes");
        }
        tokio::time::timeout(PATIENCE, self.sign_in()).await.context("The server didn't answer")?
    }

    async fn sign_in(&self) -> Result<()> {
        let link =
            TcpStream::connect((self.host.as_str(), self.port)).await.ok().context("The server didn't answer")?;
        if !self.tls {
            return self.talk(link).await;
        }
        let provider = Arc::new(rustls::crypto::aws_lc_rs::default_provider());
        let config = rustls::ClientConfig::builder_with_provider(provider)
            .with_safe_default_protocol_versions()?
            .with_platform_verifier()?
            .with_no_client_auth();
        let name = rustls::pki_types::ServerName::try_from(self.host.clone())?;
        let link = tokio_rustls::TlsConnector::from(Arc::new(config)).connect(name, link).await;
        self.talk(link.ok().context("The server gave no safe connection. Check the port")?).await
    }

    async fn talk(&self, link: impl AsyncRead + AsyncWrite + Unpin) -> Result<()> {
        let mut link = BufReader::new(link);
        match ask(&mut link, None).await? {
            200 | 201 => {}
            _ => bail!("The server refused the connection"),
        }
        if [&self.user, &self.password].iter().any(|text| text.contains(['\r', '\n', '\0'])) {
            bail!("The server refused the user name or password");
        }
        if !self.user.is_empty() {
            let mut code = ask(&mut link, Some(&format!("AUTHINFO USER {}", self.user))).await?;
            if code == 381 {
                code = ask(&mut link, Some(&format!("AUTHINFO PASS {}", self.password))).await?;
            }
            match code {
                281 => {}
                502 => bail!("The server refused. Too many connections may be open, or the account has ended"),
                _ => bail!("The server refused the user name or password"),
            }
        }
        // Some servers only say here that they want an account.
        if ask(&mut link, Some("DATE")).await? == 480 {
            bail!("The server wants a user name and password");
        }
        let _ = link.write_all(b"QUIT\r\n").await;
        Ok(())
    }
}

/// Sends a line, if any, and reads the number that the answer begins with.
async fn ask(link: &mut BufReader<impl AsyncRead + AsyncWrite + Unpin>, line: Option<&str>) -> Result<u16> {
    use tokio::io::AsyncReadExt;
    if let Some(line) = line {
        link.write_all(format!("{line}\r\n").as_bytes()).await?;
        link.flush().await?;
    }
    let mut answer = Vec::new();
    link.take(LONGEST).read_until(b'\n', &mut answer).await?;
    let code = answer.get(..3).and_then(|code| std::str::from_utf8(code).ok()?.parse().ok());
    code.context("This isn't a Usenet server")
}

/// The name or address of a computer.
pub fn is_host(host: &str) -> bool {
    if host.contains(':') {
        return host.parse::<std::net::Ipv6Addr>().is_ok();
    }
    let good =
        |part: &str| (1..=63).contains(&part.len()) && part.chars().all(|c| c.is_alphanumeric() || "-_".contains(c));
    host.len() <= 253 && host.strip_suffix('.').unwrap_or(host).split('.').all(good)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn addresses_hold_every_password() {
        let provider = Provider {
            host: "news.example.com".into(),
            user: "me@home".into(),
            password: "a:b/c d%".into(),
            backup: true,
            ..Provider::default()
        };
        assert_eq!(provider.address(), "nntps://me%40home:a%3Ab%2Fc%20d%25@news.example.com:563/20?priority=2");
        assert!(is_host("news.example.com") && is_host("::1") && is_host("10.0.0.2"));
        assert!(!is_host("") && !is_host("https://news.example.com") && !is_host("a b"));
    }

    async fn server(answers: &'static [&'static str]) -> Provider {
        let listener = tokio::net::TcpListener::bind("127.0.0.1:0").await.unwrap();
        let port = listener.local_addr().unwrap().port();
        tokio::spawn(async move {
            let mut link = BufReader::new(listener.accept().await.unwrap().0);
            for answer in answers {
                link.write_all(format!("{answer}\r\n").as_bytes()).await.unwrap();
                let mut line = String::new();
                link.read_line(&mut line).await.unwrap();
            }
        });
        Provider {
            host: "127.0.0.1".into(),
            port,
            tls: false,
            user: "me".into(),
            password: "x".into(),
            ..Provider::default()
        }
    }

    #[tokio::test]
    async fn it_says_what_is_wrong() {
        assert!(server(&["200 hi", "381 more", "281 ok", "111 20260101000000"]).await.check().await.is_ok());
        let wrong = server(&["200 hi", "381 more", "481 no"]).await.check().await.unwrap_err();
        assert_eq!(wrong.to_string(), "The server refused the user name or password");
        let odd = server(&["SSH-2.0-OpenSSH"]).await.check().await.unwrap_err();
        assert_eq!(odd.to_string(), "This isn't a Usenet server");
    }
}
