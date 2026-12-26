//! Everything read from the user's add-ons, and how the other services read a response.

use std::time::Duration;

use anyhow::{Context, Result, bail};
use nuvio_core::addons::{AddonManifest, normalize_manifest_url, resource_url};
use nuvio_core::catalog::{CatalogPage, catalog_url};
use nuvio_core::streams::{Stream, StreamSubtitle, parse_streams};
use reqwest::{Client, Response};
use serde_json::Value;

use crate::store::Addon;
use crate::titles::{Details, Title};

const MAX_RESPONSE: usize = 24 * 1024 * 1024;

/// An enabled add-on with its manifest read.
#[derive(Debug, Clone)]
pub struct Source {
    pub manifest: AddonManifest,
}

#[derive(Debug, Clone, PartialEq)]
pub struct CatalogRequest {
    pub addon: String,
    pub kind: String,
    pub id: String,
    pub name: String,
    pub genre: Option<String>,
}

impl CatalogRequest {
    /// What stays the same for this catalog between runs.
    pub fn key(&self) -> String {
        format!("{}|{}|{}", self.addon, self.kind, self.id)
    }

    /// What stands behind the name: what the list holds, or the media server it is on.
    pub fn of(&self) -> String {
        crate::servers::name_of(&self.addon).unwrap_or_else(|| crate::home::kind_name(&self.kind).to_owned())
    }
}

/// The public poster of the title with this IMDb id.
pub fn imdb_poster(id: &str) -> String {
    format!("https://images.metahub.space/poster/medium/{id}/img")
}

pub fn client() -> Client {
    Client::builder()
        .user_agent(concat!("NuvioMax/", env!("CARGO_PKG_VERSION")))
        .connect_timeout(Duration::from_secs(8))
        .timeout(Duration::from_secs(25))
        .build()
        .expect("the network client has a fixed, valid setup")
}

/// Reads what is at an address, refusing an answer that is too large to be what was asked for.
pub async fn fetch(client: &Client, url: &str, limit: usize) -> Result<Vec<u8>> {
    let response = client.get(url).send().await.map_err(|_| anyhow::anyhow!("The server can't be reached"))?;
    if !response.status().is_success() {
        bail!("The server answered {}", response.status().as_u16());
    }
    Ok(body(response, limit).await?)
}

/// Why the body of a response couldn't be read.
#[derive(Debug)]
pub enum Unread {
    /// The connection broke off. Without the address, which can hold a key.
    Broken(reqwest::Error),
    TooLarge,
}

impl std::fmt::Display for Unread {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        match self {
            Self::Broken(error) => error.fmt(f),
            Self::TooLarge => f.write_str("The response is too large"),
        }
    }
}

impl std::error::Error for Unread {}

/// The body of a response, unless it is larger than `limit`.
pub async fn body(mut response: Response, limit: usize) -> Result<Vec<u8>, Unread> {
    let mut body = Vec::new();
    while let Some(chunk) = response.chunk().await.map_err(|error| Unread::Broken(error.without_url()))? {
        if body.len() + chunk.len() > limit {
            return Err(Unread::TooLarge);
        }
        body.extend_from_slice(&chunk);
    }
    Ok(body)
}

async fn fetch_text(client: &Client, url: &str) -> Result<String> {
    if crate::servers::is_server(url) {
        return Ok(crate::servers::answer(client, url).await?.to_string());
    }
    if crate::plugins::is_plugin(url) {
        return Ok(crate::plugins::answer(client, url).await?.to_string());
    }
    if crate::usenet::is_usenet(url) {
        return Ok(crate::usenet::answer(client, url).await?.to_string());
    }
    Ok(String::from_utf8_lossy(&fetch(client, url, MAX_RESPONSE).await?).into_owned())
}

pub async fn install(client: &Client, typed: &str) -> Result<Addon> {
    let url = normalize_manifest_url(typed).context("Enter an add-on link first")?;
    let manifest = fetch_text(client, &url).await?;
    AddonManifest::parse(&url, &manifest).map_err(|_| anyhow::anyhow!("That link isn't an add-on"))?;
    Ok(Addon { url, manifest, enabled: true })
}

pub fn enabled(addons: &[Addon]) -> Vec<Source> {
    addons
        .iter()
        .filter(|addon| addon.enabled)
        .filter_map(|addon| Some(Source { manifest: AddonManifest::parse(&addon.url, &addon.manifest).ok()? }))
        .collect()
}

pub fn home_catalogs(sources: &[Source]) -> Vec<CatalogRequest> {
    catalogs(sources, |catalog| catalog.shows_on_home())
}

pub fn search_catalogs(sources: &[Source]) -> Vec<CatalogRequest> {
    catalogs(sources, |catalog| {
        catalog.extra.iter().map(|extra| &extra.name).chain(&catalog.extra_required).any(|name| name == "search")
    })
}

fn catalogs(sources: &[Source], wanted: impl Fn(&nuvio_core::addons::AddonCatalog) -> bool) -> Vec<CatalogRequest> {
    sources
        .iter()
        .flat_map(|source| source.manifest.catalogs.iter().map(move |catalog| (source, catalog)))
        .filter(|(_, catalog)| wanted(catalog))
        .map(|(source, catalog)| CatalogRequest {
            addon: source.manifest.transport_url.clone(),
            kind: catalog.r#type.clone(),
            id: catalog.id.clone(),
            name: catalog.name.clone(),
            genre: catalog.required_genre_default().map(str::to_owned),
        })
        .collect()
}

/// The start of a catalog, or what it finds.
pub async fn catalog(client: &Client, request: &CatalogRequest, search: Option<&str>) -> Result<Vec<Title>> {
    Ok(page(client, request, search, 0, Some(60)).await?.0)
}

/// A catalog from its `skip`th entry on, and how many entries the add-on sent.
pub async fn page(
    client: &Client,
    request: &CatalogRequest,
    search: Option<&str>,
    skip: u32,
    limit: Option<u32>,
) -> Result<(Vec<Title>, u32)> {
    let genre = request.genre.as_deref().filter(|_| search.is_none());
    let url = catalog_url(&request.addon, &request.kind, &request.id, genre, search, Some(skip));
    let page = CatalogPage::parse(&fetch_text(client, &url).await?, limit)
        .map_err(|_| anyhow::anyhow!("The add-on's list can't be read"))?;
    Ok((page.items.into_iter().map(Title::from).collect(), page.raw_item_count as u32))
}

/// The start of a list, without what isn't out by `today`.
#[cfg(not(target_os = "android"))]
pub async fn released(client: &Client, request: &CatalogRequest, today: &str) -> Result<Vec<Title>> {
    let url = catalog_url(&request.addon, &request.kind, &request.id, request.genre.as_deref(), None, Some(0));
    let page = CatalogPage::parse(&fetch_text(client, &url).await?, Some(60))?;
    // Days are written as year-month-day, so they sort by their letters.
    let out = |day: &String| day.get(..10).is_none_or(|day| day <= today);
    let items = page.items.into_iter().filter(|item| item.raw_release_date.as_ref().is_none_or(out));
    Ok(items.map(Title::from).collect())
}

/// The first add-on that knows the title answers for it.
pub async fn details(client: &Client, sources: &[Source], title: &Title) -> Option<Details> {
    for source in sources.iter().filter(|source| source.manifest.supports_resource("meta", &title.kind, &title.id)) {
        let url = resource_url(&source.manifest.transport_url, "meta", &title.kind, &title.id, None);
        if let Ok(payload) = fetch_text(client, &url).await
            && let Some(details) = Details::parse(&payload, title)
        {
            return Some(details);
        }
    }
    None
}

pub async fn streams(client: &Client, source: &Source, kind: &str, video: &str) -> Result<Vec<Stream>> {
    let manifest = &source.manifest;
    let url = resource_url(&manifest.transport_url, "stream", kind, video, None);
    parse_streams(&fetch_text(client, &url).await?, &manifest.name, &manifest.id, manifest.logo_url.as_deref())
        .map_err(|_| anyhow::anyhow!("The add-on's streams can't be read"))
}

pub async fn subtitles(client: &Client, sources: &[Source], kind: &str, video: &str) -> Vec<StreamSubtitle> {
    let mut found = Vec::new();
    for source in sources.iter().filter(|source| source.manifest.supports_resource("subtitles", kind, video)) {
        let url = resource_url(&source.manifest.transport_url, "subtitles", kind, video, None);
        if let Ok(payload) = fetch_text(client, &url).await {
            found.extend(parse_subtitles(&payload, &source.manifest.name));
        }
    }
    found
}

fn parse_subtitles(payload: &str, addon: &str) -> Vec<StreamSubtitle> {
    let root: Value = serde_json::from_str(payload).unwrap_or_default();
    let subtitles = root.get("subtitles").and_then(Value::as_array).cloned().unwrap_or_default();
    subtitles
        .iter()
        .filter_map(|subtitle| {
            let url = subtitle.get("url")?.as_str()?;
            (url.starts_with("https://") || url.starts_with("http://")).then(|| StreamSubtitle {
                url: url.to_owned(),
                language: subtitle.get("lang").and_then(Value::as_str).unwrap_or("und").to_owned(),
                name: Some(addon.to_owned()),
            })
        })
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn subtitles_come_from_the_web_only() {
        let payload = r#"{"subtitles":[{"url":"file:///etc/passwd","lang":"en"},{"url":"https://a.test/1.srt","lang":"el"},{"lang":"en"}]}"#;
        let subtitles = parse_subtitles(payload, "Subs");
        assert_eq!(subtitles.len(), 1);
        assert_eq!(subtitles[0].language, "el");
    }

    #[test]
    fn home_and_search_use_different_catalogs() {
        let manifest = r#"{"id":"a","name":"A","version":"1","resources":["catalog"],"types":["movie"],"catalogs":[
            {"type":"movie","id":"top","name":"Popular","extra":[{"name":"search"}]},
            {"type":"movie","id":"find","name":"Find","extra":[{"name":"search","isRequired":true}]}]}"#;
        let addon = Addon { url: "https://a.test/manifest.json".into(), manifest: manifest.into(), enabled: true };
        let sources = enabled(std::slice::from_ref(&addon));
        assert_eq!(home_catalogs(&sources).len(), 1);
        assert_eq!(search_catalogs(&sources).len(), 2);
        assert!(enabled(&[Addon { enabled: false, ..addon }]).is_empty());
    }
}
