//! Streams an addon offers for a title, and what each one can do.

use crate::clear_keys::clear_keys;
use crate::json::{Error, Json, Object, Result};
use crate::text::{before, is_blank, not_blank, starts_with_ignore_case, trim, trimmed};

#[derive(Debug, Clone, Default, PartialEq, uniffi::Record)]
pub struct Header {
    pub name: String,
    pub value: String,
}

#[derive(Debug, Clone, Default, PartialEq, uniffi::Record)]
pub struct Stream {
    pub name: Option<String>,
    pub title: Option<String>,
    pub description: Option<String>,
    pub url: Option<String>,
    pub info_hash: Option<String>,
    pub file_idx: Option<i32>,
    pub external_url: Option<String>,
    pub yt_id: Option<String>,
    pub sources: Vec<String>,
    pub addon_name: String,
    pub addon_id: String,
    pub addon_logo: Option<String>,
    pub stream_type: Option<String>,
    pub behavior_hints: StreamBehaviorHints,
    pub client_resolve: Option<ClientResolve>,
    pub debrid_cache: Option<DebridCache>,
    pub subtitles: Vec<StreamSubtitle>,
    /// Whether this plays from one of the user's own media servers.
    pub from_server: bool,
    /// An NZB to play through the Usenet engine.
    pub nzb_url: Option<String>,
    pub nzb_servers: Vec<String>,
    /// Selects the file of a multi-file NZB whose name contains this.
    pub file_must_include: Option<String>,
}

#[derive(Debug, Clone, Default, PartialEq, uniffi::Record)]
pub struct StreamBehaviorHints {
    pub binge_group: Option<String>,
    pub not_web_ready: bool,
    pub video_hash: Option<String>,
    pub video_size: Option<i64>,
    pub filename: Option<String>,
    pub proxy_headers: Option<ProxyHeaders>,
    /// ClearKey DRM pairs as `kid:key,kid:key` in hex. Secret: never log them.
    pub clear_keys: Option<String>,
}

#[derive(Debug, Clone, Default, PartialEq, uniffi::Record)]
pub struct ProxyHeaders {
    pub request: Option<Vec<Header>>,
    pub response: Option<Vec<Header>>,
}

#[derive(Debug, Clone, Default, PartialEq, uniffi::Record)]
pub struct StreamSubtitle {
    pub url: String,
    pub language: String,
    pub name: Option<String>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum DebridCacheState {
    Checking,
    Cached,
    NotCached,
    Unknown,
}

#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct DebridCache {
    pub provider_id: String,
    pub state: DebridCacheState,
}

/// What a debrid service needs to turn the stream into a playable link.
#[derive(Debug, Clone, Default, PartialEq, uniffi::Record)]
pub struct ClientResolve {
    pub r#type: Option<String>,
    pub info_hash: Option<String>,
    pub file_idx: Option<i32>,
    pub magnet_uri: Option<String>,
    pub sources: Vec<String>,
    pub torrent_name: Option<String>,
    pub filename: Option<String>,
    pub media_type: Option<String>,
    pub media_id: Option<String>,
    pub media_only_id: Option<String>,
    pub title: Option<String>,
    pub season: Option<i32>,
    pub episode: Option<i32>,
    pub service: Option<String>,
    pub service_index: Option<i32>,
    pub service_extension: Option<String>,
    pub is_cached: Option<bool>,
    /// `Some` when the addon sent a `stream` object, even one without `raw`.
    pub stream: Option<ClientResolveStream>,
}

#[derive(Debug, Clone, Default, PartialEq, uniffi::Record)]
pub struct ClientResolveStream {
    pub raw: Option<ClientResolveRaw>,
}

#[derive(Debug, Clone, Default, PartialEq, uniffi::Record)]
pub struct ClientResolveRaw {
    pub torrent_name: Option<String>,
    pub filename: Option<String>,
    pub size: Option<i64>,
    pub folder_size: Option<i64>,
    pub tracker: Option<String>,
    pub indexer: Option<String>,
    pub network: Option<String>,
    pub parsed: Option<ClientResolveParsed>,
}

#[derive(Debug, Clone, Default, PartialEq, uniffi::Record)]
pub struct ClientResolveParsed {
    pub raw_title: Option<String>,
    pub parsed_title: Option<String>,
    pub year: Option<i32>,
    pub resolution: Option<String>,
    pub seasons: Vec<i32>,
    pub episodes: Vec<i32>,
    pub quality: Option<String>,
    pub hdr: Vec<String>,
    pub codec: Option<String>,
    pub audio: Vec<String>,
    pub channels: Vec<String>,
    pub languages: Vec<String>,
    pub group: Option<String>,
    pub network: Option<String>,
    pub edition: Option<String>,
    pub duration: Option<i64>,
    pub bit_depth: Option<String>,
    pub extended: Option<bool>,
    pub theatrical: Option<bool>,
    pub remastered: Option<bool>,
    pub unrated: Option<bool>,
}

/// Reads an addon's stream response. Entries without any source are dropped.
pub fn parse_streams(payload: &str, addon_name: &str, addon_id: &str, addon_logo: Option<&str>) -> Result<Vec<Stream>> {
    let json = Json::parse(payload)?;
    let root = json.as_object().ok_or_else(|| Error::new("The response is not a JSON object"))?;
    let mut streams = Vec::new();
    for object in root.array("streams").iter().filter_map(Json::as_object) {
        if let Some(stream) = parse_stream(object)? {
            streams.push(Stream {
                addon_name: addon_name.to_owned(),
                addon_id: addon_id.to_owned(),
                addon_logo: addon_logo.map(str::to_owned),
                ..stream
            });
        }
    }
    Ok(streams)
}

fn parse_stream(object: &Object) -> Result<Option<Stream>> {
    let trimmed_string = |name| Ok(object.text(name)?.and_then(trimmed).map(str::to_owned));
    let stream = Stream {
        url: object.string("url")?,
        info_hash: object.string("infoHash")?,
        external_url: object.string("externalUrl")?,
        yt_id: trimmed_string("ytId")?,
        client_resolve: object.object("clientResolve").map(client_resolve).transpose()?,
        nzb_url: trimmed_string("nzbUrl")?,
        ..Stream::default()
    };
    let has_source = stream.url.is_some()
        || stream.info_hash.is_some()
        || stream.external_url.is_some()
        || stream.yt_id.is_some()
        || stream.client_resolve.is_some()
        || stream.nzb_url.is_some();
    if !has_source {
        return Ok(None);
    }
    let title = object.string("title")?;
    Ok(Some(Stream {
        name: object.string("name")?,
        description: object.string("description")?.or_else(|| title.clone()),
        title,
        file_idx: object.signed_int("fileIdx")?,
        sources: object.strings("sources")?,
        stream_type: normalize_stream_type(object.text("type")?),
        behavior_hints: match object.object("behaviorHints") {
            Some(hints) => behavior_hints(hints)?,
            None => StreamBehaviorHints::default(),
        },
        subtitles: object.array("subtitles").iter().filter_map(subtitle).collect(),
        nzb_servers: object.strings("servers")?,
        file_must_include: object.string("fileMustInclude")?,
        ..stream
    }))
}

pub fn normalize_stream_type(raw: Option<&str>) -> Option<String> {
    raw.and_then(trimmed).map(str::to_lowercase)
}

fn behavior_hints(hints: &Object) -> Result<StreamBehaviorHints> {
    let proxy_headers = hints.object("proxyHeaders").and_then(proxy_headers);
    Ok(StreamBehaviorHints {
        binge_group: hints.string("bingeGroup")?,
        not_web_ready: hints.bool("notWebReady")? == Some(true) || proxy_headers.is_some(),
        video_hash: hints.string("videoHash")?,
        video_size: hints.signed_long("videoSize")?,
        filename: hints.string("filename")?,
        proxy_headers,
        clear_keys: clear_keys(hints.get("clearKeys")),
    })
}

fn proxy_headers(headers: &Object) -> Option<ProxyHeaders> {
    let read = |name| {
        let headers: Vec<Header> = headers
            .object(name)?
            .entries()
            .filter_map(|(key, value)| {
                Some(Header { name: key.to_owned(), value: value.text().filter(not_blank)?.to_owned() })
            })
            .collect();
        (!headers.is_empty()).then_some(headers)
    };
    let (request, response) = (read("request"), read("response"));
    (request.is_some() || response.is_some()).then_some(ProxyHeaders { request, response })
}

fn subtitle(json: &Json) -> Option<StreamSubtitle> {
    let subtitle = json.as_object()?;
    let text = |name| subtitle.get(name).and_then(Json::quoted_text).and_then(trimmed).map(str::to_owned);
    // Add-ons name remote subtitles only: a `file:`, `content:` or `data:` address would make the player read local data.
    let url = text("url").filter(|url| {
        let scheme = url.split_once(':').map_or("", |(scheme, _)| scheme);
        scheme.eq_ignore_ascii_case("http") || scheme.eq_ignore_ascii_case("https")
    })?;
    Some(StreamSubtitle {
        url,
        language: text("lang").or_else(|| text("language")).unwrap_or_else(|| "und".to_owned()),
        name: text("label").or_else(|| text("name")),
    })
}

fn client_resolve(object: &Object) -> Result<ClientResolve> {
    Ok(ClientResolve {
        r#type: object.string("type")?,
        info_hash: object.string("infoHash")?,
        file_idx: object.signed_int("fileIdx")?,
        magnet_uri: object.string("magnetUri")?,
        sources: object.strings("sources")?,
        torrent_name: object.string("torrentName")?,
        filename: object.string("filename")?,
        media_type: object.string("mediaType")?,
        media_id: object.string("mediaId")?,
        media_only_id: object.string("mediaOnlyId")?,
        title: object.string("title")?,
        season: object.signed_int("season")?,
        episode: object.signed_int("episode")?,
        service: object.string("service")?,
        service_index: object.signed_int("serviceIndex")?,
        service_extension: object.string("serviceExtension")?,
        is_cached: object.bool("isCached")?,
        stream: match object.object("stream") {
            Some(stream) => {
                Some(ClientResolveStream { raw: stream.object("raw").map(client_resolve_raw).transpose()? })
            }
            None => None,
        },
    })
}

fn client_resolve_raw(raw: &Object) -> Result<ClientResolveRaw> {
    Ok(ClientResolveRaw {
        torrent_name: raw.string("torrentName")?,
        filename: raw.string("filename")?,
        size: raw.signed_long("size")?,
        folder_size: raw.signed_long("folderSize")?,
        tracker: raw.string("tracker")?,
        indexer: raw.string("indexer")?,
        network: raw.string("network")?,
        parsed: raw.object("parsed").map(client_resolve_parsed).transpose()?,
    })
}

fn client_resolve_parsed(parsed: &Object) -> Result<ClientResolveParsed> {
    let ints = |name| -> Result<Vec<i32>> {
        let mut ints = Vec::new();
        for item in parsed.array(name) {
            item.strict_text()?;
            ints.extend(item.int());
        }
        Ok(ints)
    };
    Ok(ClientResolveParsed {
        raw_title: parsed.string("raw_title")?,
        parsed_title: parsed.string("parsed_title")?,
        year: parsed.signed_int("year")?,
        resolution: parsed.string("resolution")?,
        seasons: ints("seasons")?,
        episodes: ints("episodes")?,
        quality: parsed.string("quality")?,
        hdr: parsed.strings("hdr")?,
        codec: parsed.string("codec")?,
        audio: parsed.strings("audio")?,
        channels: parsed.strings("channels")?,
        languages: parsed.strings("languages")?,
        group: parsed.string("group")?,
        network: parsed.string("network")?,
        edition: parsed.string("edition")?,
        duration: parsed.signed_long("duration")?,
        bit_depth: parsed.string("bit_depth")?,
        extended: parsed.bool("extended")?,
        theatrical: parsed.bool("theatrical")?,
        remastered: parsed.bool("remastered")?,
        unrated: parsed.bool("unrated")?,
    })
}

/// What this build and the user's settings allow to be played.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, uniffi::Record)]
pub struct PlaybackSupport {
    pub p2p: bool,
    pub usenet: bool,
    pub debrid: bool,
}

impl Stream {
    fn urls(&self) -> impl Iterator<Item = &str> {
        self.url.as_deref().into_iter().chain(self.external_url.as_deref())
    }

    /// A URL a player can open. Magnet and `torrent://` links aren't, and neither is
    /// `external_url`, which opens outside the app.
    pub fn playable_url(&self) -> Option<&str> {
        self.url.as_deref().and_then(trimmed).filter(|url| !is_magnet(url) && !is_torrent_url(url))
    }

    pub fn external_open_url(&self) -> Option<&str> {
        self.external_url.as_deref().and_then(trimmed).filter(|url| !is_magnet(url) && !is_torrent_url(url))
    }

    pub fn is_usenet(&self) -> bool {
        !blank(&self.nzb_url) && blank(&self.url)
    }

    pub fn opens_externally(&self) -> bool {
        !self.is_usenet()
            && blank(&self.url)
            && blank(&self.info_hash)
            && self.client_resolve.is_none()
            && self.external_open_url().is_some()
    }

    /// The YouTube video to resolve, when it is the stream's only way to play.
    pub fn youtube_id_to_resolve(&self) -> Option<&str> {
        let is_only_source =
            blank(&self.url) && blank(&self.external_url) && blank(&self.info_hash) && self.client_resolve.is_none();
        self.yt_id.as_deref().and_then(trimmed).filter(|_| is_only_source)
    }

    pub fn is_direct_debrid(&self) -> bool {
        self.client_resolve.as_ref().is_some_and(|resolve| {
            resolve.r#type.as_deref().is_some_and(|r#type| r#type.eq_ignore_ascii_case("debrid"))
                && !blank(&resolve.service)
                && resolve.is_cached == Some(true)
        })
    }

    pub fn is_installed_addon_stream(&self) -> bool {
        self.addon_id.starts_with("addon:")
    }

    pub fn is_torrent(&self) -> bool {
        !self.is_usenet()
            && !self.is_direct_debrid()
            && (!blank(&self.info_hash) || self.urls().any(|url| is_magnet(url) || is_torrent_url(url)))
    }

    /// A torrent nothing has turned into a playable link yet.
    pub fn is_unresolved_torrent(&self) -> bool {
        self.is_torrent() && self.playable_url().is_none()
    }

    pub fn is_addon_debrid_candidate(&self) -> bool {
        self.is_installed_addon_stream() && (self.is_unresolved_torrent() || self.is_direct_debrid())
    }

    pub fn torrent_info_hash(&self) -> Option<&str> {
        let resolve_hash = || self.client_resolve.as_ref()?.info_hash.as_deref().and_then(trimmed);
        self.info_hash
            .as_deref()
            .and_then(trimmed)
            .or_else(resolve_hash)
            .or_else(|| self.urls().find(|url| is_magnet(url)).and_then(magnet_info_hash))
            .or_else(|| self.torrent_url().and_then(torrent_url_info_hash))
    }

    pub fn torrent_file_idx(&self) -> Option<i32> {
        self.file_idx.or_else(|| self.torrent_url().and_then(torrent_url_file_idx))
    }

    pub fn torrent_trackers(&self) -> Vec<&str> {
        let mut trackers = Vec::new();
        for tracker in self.sources.iter().filter_map(|source| trimmed(source.strip_prefix("tracker:")?)) {
            if !trackers.contains(&tracker) {
                trackers.push(tracker);
            }
        }
        trackers
    }

    pub fn is_selectable(&self, support: PlaybackSupport) -> bool {
        self.playable_url().is_some()
            || (self.is_usenet() && support.usenet)
            || self.from_server
            || self.opens_externally()
            || self.youtube_id_to_resolve().is_some()
            || (support.p2p && self.is_unresolved_torrent() && self.torrent_info_hash().is_some())
            || (support.debrid && self.is_addon_debrid_candidate())
    }

    fn torrent_url(&self) -> Option<&str> {
        self.urls().find(|url| is_torrent_url(url))
    }
}

const TORRENT_SCHEME: &str = "torrent://";

fn blank(text: &Option<String>) -> bool {
    text.as_deref().is_none_or(is_blank)
}

fn is_magnet(url: &str) -> bool {
    starts_with_ignore_case(trim(url), "magnet:")
}

fn is_torrent_url(url: &str) -> bool {
    starts_with_ignore_case(trim(url), TORRENT_SCHEME)
}

fn magnet_info_hash(url: &str) -> Option<&str> {
    let start = url.to_ascii_lowercase().find("btih:")? + "btih:".len();
    trimmed(before(&url[start..], '&'))
}

fn torrent_url_info_hash(url: &str) -> Option<&str> {
    let hash = trim(before(before(&trim(url)[TORRENT_SCHEME.len()..], '/'), '?'));
    let is_hex = hash.len() == 40 && hash.bytes().all(|b| b.is_ascii_hexdigit());
    let is_base32 = hash.len() == 32 && hash.bytes().all(|b| matches!(b, b'2'..=b'7') || b.is_ascii_alphabetic());
    (is_hex || is_base32).then_some(hash)
}

fn torrent_url_file_idx(url: &str) -> Option<i32> {
    let (_, index) = before(&trim(url)[TORRENT_SCHEME.len()..], '?').split_once('/')?;
    let index = trim(index);
    index.bytes().all(|b| b.is_ascii_digit()).then(|| index.parse().ok())?
}
