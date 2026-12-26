//! YouTube, Twitch and Kick, with what is live on them.
//!
//! The sites themselves are shown, so nothing is taken out of them. Android TV and Windows and Mac have a page of the
//! app for it (`SiteActivity.kt` and `window`). Linux has no web view of its own, so the user's browser shows them there.

#[cfg(target_os = "android")]
mod android;
#[cfg(any(windows, target_os = "macos"))]
pub mod window;

use percent_encoding::{NON_ALPHANUMERIC, utf8_percent_encode};
use reqwest::Url;
use serde::{Deserialize, Serialize};

use crate::app::App;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Site {
    YouTube,
    Twitch,
    Kick,
}

pub const ALL: [Site; 3] = [Site::YouTube, Site::Twitch, Site::Kick];

/// What to look for on YouTube, live and otherwise.
const LIVE: [&str; 8] = ["Music", "News", "Gaming", "Sports", "Nature", "Space", "Talk", "Trains"];
const IDEAS: [&str; 7] = ["Music", "Trailers", "Gaming", "Football", "Comedy", "Cooking", "Documentaries"];
/// Categories of Twitch, by the last part of their address.
const CATEGORIES: [(&str, &str); 7] = [
    ("Just Chatting", "just-chatting"),
    ("Music", "music"),
    ("Sports", "sports"),
    ("Fortnite", "fortnite"),
    ("Minecraft", "minecraft"),
    ("League of Legends", "league-of-legends"),
    ("Grand Theft Auto V", "grand-theft-auto-v"),
];

/// First parts of an address on Twitch and Kick that are pages of the site itself.
const NOT_CHANNELS: [&str; 30] = [
    "about",
    "browse",
    "categories",
    "category",
    "community-guidelines",
    "dashboard",
    "directory",
    "downloads",
    "drops",
    "following",
    "home",
    "inventory",
    "jobs",
    "legal",
    "login",
    "p",
    "popout",
    "privacy-policy",
    "search",
    "settings",
    "signup",
    "store",
    "subscriptions",
    "terms-of-service",
    "turbo",
    "u",
    "video",
    "videos",
    "wallet",
    "embed",
];

/// A page of one of the sites.
#[derive(Debug, Clone, Default, PartialEq, Serialize, Deserialize)]
#[serde(default)]
pub struct Link {
    pub title: String,
    pub url: String,
    pub note: String,
    pub art: Option<String>,
    pub live: bool,
}

impl Link {
    fn new(title: &str, note: &str, url: String) -> Self {
        Self { title: title.into(), note: note.into(), url, ..Self::default() }
    }

    fn live(self) -> Self {
        Self { live: true, ..self }
    }
}

fn parsed(url: &str) -> Option<Url> {
    Url::parse(url).ok().filter(|url| matches!(url.scheme(), "https" | "http"))
}

fn is_within(host: &str, domain: &str) -> bool {
    host == domain || host.strip_suffix(domain).is_some_and(|before| before.ends_with('.'))
}

fn encoded(words: &str) -> String {
    utf8_percent_encode(words.trim(), NON_ALPHANUMERIC).to_string()
}

fn plain(text: &str, most: usize) -> bool {
    (2..=most).contains(&text.len()) && text.bytes().all(|byte| byte.is_ascii_alphanumeric() || b"-_".contains(&byte))
}

impl Site {
    pub fn name(self) -> &'static str {
        match self {
            Self::YouTube => "YouTube",
            Self::Twitch => "Twitch",
            Self::Kick => "Kick",
        }
    }

    /// The colour of its cards, dark enough for white letters.
    pub fn colour(self) -> [u8; 3] {
        match self {
            Self::YouTube => [205, 32, 44],
            Self::Twitch => [126, 70, 232],
            Self::Kick => [34, 150, 40],
        }
    }

    /// Android's web view gets the pages for small screens, which a TV shows large enough to read.
    pub fn home(self) -> &'static str {
        match self {
            Self::YouTube if cfg!(target_os = "android") => "https://m.youtube.com/",
            Self::YouTube => "https://www.youtube.com/",
            Self::Twitch if cfg!(target_os = "android") => "https://m.twitch.tv/",
            Self::Twitch => "https://www.twitch.tv/",
            Self::Kick => "https://kick.com/",
        }
    }

    fn domains(self) -> &'static [&'static str] {
        match self {
            Self::YouTube => &["youtube.com", "youtu.be"],
            Self::Twitch => &["twitch.tv"],
            Self::Kick => &["kick.com"],
        }
    }

    pub fn of(url: &str) -> Option<Self> {
        let url = parsed(url)?;
        let host = url.host_str()?;
        ALL.into_iter().find(|site| site.domains().iter().any(|domain| is_within(host, domain)))
    }

    #[cfg_attr(target_os = "linux", allow(dead_code))]
    /// Pages that belong to the site, such as its question about cookies. Every other link opens in the browser.
    pub fn stays(self, url: &str) -> bool {
        let asks = |url: Url| url.host_str().is_some_and(|host| host.starts_with("consent.google."));
        Self::of(url) == Some(self) || (self == Self::YouTube && parsed(url).is_some_and(asks))
    }

    pub fn search(self, words: &str) -> String {
        let (home, words) = (self.home(), encoded(words));
        match self {
            Self::YouTube => format!("{home}results?search_query={words}"),
            Self::Twitch => format!("{home}search?term={words}"),
            Self::Kick => format!("{home}search?query={words}"),
        }
    }

    /// An address as it is kept: a video, a playlist or a channel alone. None when it is none of these.
    pub fn saveable(self, url: &str) -> Option<String> {
        let link = parsed(url).filter(|_| Self::of(url) == Some(self))?;
        let parts: Vec<&str> = link.path_segments()?.filter(|part| !part.is_empty()).collect();
        let home = self.home();
        if self != Self::YouTube {
            let channel = parts.first().filter(|name| plain(name, 40) && !NOT_CHANNELS.contains(name))?;
            return Some(format!("{home}{}", channel.to_lowercase()));
        }
        if let Some(video) = video_id(&link) {
            return Some(format!("{home}watch?v={video}"));
        }
        let list = link.query_pairs().find(|(name, _)| name == "list").map(|(_, list)| list.into_owned());
        if parts.last() == Some(&"playlist") {
            return list.filter(|list| plain(list, 80)).map(|list| format!("{home}playlist?list={list}"));
        }
        let first = parts.first()?;
        if first.starts_with('@') || first.starts_with("%40") {
            return Some(format!("{home}{first}"));
        }
        let named = matches!(*first, "channel" | "c" | "user") && parts.len() > 1;
        named.then(|| format!("{home}{first}/{}", parts[1]))
    }

    /// "(3) Some video - YouTube" is "Some video".
    pub fn title(self, page: &str) -> String {
        let counted = page.strip_prefix('(').and_then(|rest| rest.split_once(") "));
        let page = match counted {
            Some((count, rest)) if count.trim_end_matches('+').bytes().all(|byte| byte.is_ascii_digit()) => rest,
            _ => page,
        };
        let name = self.name();
        let ending = [" - ", " | "].into_iter().find_map(|sign| page.strip_suffix(name)?.strip_suffix(sign));
        ending.unwrap_or(page).trim().to_owned()
    }
}

/// The id of the video behind an address of YouTube.
fn video_id(link: &Url) -> Option<String> {
    let parts: Vec<&str> = link.path_segments()?.filter(|part| !part.is_empty()).collect();
    let id = if link.host_str().is_some_and(|host| is_within(host, "youtu.be")) {
        parts.first().map(|id| (*id).to_owned())
    } else {
        match *parts.first()? {
            "watch" => link.query_pairs().find(|(name, _)| name == "v").map(|(_, id)| id.into_owned()),
            "shorts" | "live" | "embed" => parts.get(1).map(|id| (*id).to_owned()),
            _ => None,
        }
    };
    id.filter(|id| id.len() == 11 && plain(id, 11))
}

/// The page to keep for what is open: its own address, name and picture.
pub fn kept(site: Site, url: &str, title: &str) -> Option<Link> {
    let url = site.saveable(url)?;
    let title = match site.title(title) {
        title if title.is_empty() || title == site.name() => match url.rsplit('/').next().unwrap_or_default() {
            page if page.starts_with("watch?") => "YouTube video".to_owned(),
            page if page.starts_with("playlist?") => "YouTube playlist".to_owned(),
            channel => channel.trim_start_matches("%40").to_owned(),
        },
        title => title,
    };
    let art = parsed(&url).filter(|_| site == Site::YouTube).and_then(|link| video_id(&link));
    let art = art.map(|video| format!("https://i.ytimg.com/vi/{video}/hqdefault.jpg"));
    Some(Link { title, note: site.name().into(), url, art, live: false })
}

/// The rows of the page: their name, their kind and what stands in them.
pub fn rows() -> Vec<(&'static str, &'static str, Vec<Link>)> {
    // YouTube's own filter for what is live now.
    let live = |words: &str| format!("{}&sp=EgJAAQ%253D%253D", Site::YouTube.search(words));
    let homes = ALL.iter().map(|site| Link::new(site.name(), "Open the site", site.home().into()));
    let on_youtube = std::iter::once(("Everything", live("live")))
        .chain(LIVE.iter().map(|name| (*name, live(&format!("{name} live")))))
        .map(|(name, url)| Link::new(name, "YouTube", url).live());
    let on_twitch = CATEGORIES.iter().map(|(name, slug)| {
        Link::new(name, "Twitch", format!("{}directory/category/{slug}", Site::Twitch.home())).live()
    });
    let ideas = IDEAS.iter().map(|name| Link::new(name, "YouTube", Site::YouTube.search(name)));
    vec![
        ("Open", "a site", homes.collect()),
        ("Live now", "on YouTube", on_youtube.collect()),
        ("Live now", "on Twitch", on_twitch.collect()),
        ("Watch", "on YouTube", ideas.collect()),
    ]
}

/// What a search offers besides its results: the page itself when a link was typed, else a search on each site.
pub fn found(typed: &str) -> Vec<Link> {
    let typed = typed.trim();
    if let Some(site) = Site::of(typed) {
        let page = kept(site, typed, "").unwrap_or_else(|| Link::new(site.name(), "Open this page", typed.into()));
        return vec![page];
    }
    ALL.iter()
        .map(|site| Link::new(site.name(), &format!("Search for \u{201c}{typed}\u{201d}"), site.search(typed)))
        .collect()
}

/// The name of a video or playlist whose address was typed, as YouTube tells it to any page that shows one.
pub async fn name_of(client: &reqwest::Client, typed: &str) -> Option<String> {
    let page = Site::YouTube.saveable(typed.trim())?;
    let ask = format!("https://www.youtube.com/oembed?format=json&url={}", encoded(&page));
    let answer = client.get(ask).timeout(std::time::Duration::from_secs(4)).send().await.ok()?;
    let answer: serde_json::Value = serde_json::from_slice(&answer.bytes().await.ok()?).ok()?;
    answer["title"].as_str().filter(|title| !title.is_empty()).map(|title| title.chars().take(200).collect())
}

impl App {
    /// Opens a page of one of the sites. Anything else is refused.
    pub fn open_site(&mut self, url: &str) {
        let Some(site) = Site::of(url) else { return };
        // Two sounds at once are never wanted.
        if self.has_music() {
            self.pause_music(true);
        }
        self.show_site(site, url);
    }

    #[cfg(target_os = "android")]
    fn show_site(&mut self, site: Site, url: &str) {
        let look = self.window.upgrade().map(|window| crate::loading::Page::of(&window).describe());
        let saved: Vec<&str> = self.music.kept.sites.iter().map(|link| link.url.as_str()).collect();
        let profile = self.account.number();
        let request = serde_json::json!({
            "url": url,
            "site": site.name(),
            "domains": site.domains(),
            "saved": saved,
            "profile": profile,
            "loading": look,
        });
        if let Err(error) = crate::android::site(&request.to_string()) {
            eprintln!("Could not open the site: {error}");
            self.toast("This TV can't open that page");
        }
    }

    #[cfg(target_os = "linux")]
    fn show_site(&mut self, site: Site, url: &str) {
        self.toast(&format!("Opening {} in your browser", site.name()));
        browser(url);
    }

    #[cfg_attr(target_os = "linux", allow(dead_code))]
    /// Saves a page, or takes it out.
    pub fn toggle_site(&mut self, link: &Link) {
        self.music.kept.toggle_site(link);
        self.music.kept.save();
        self.music_changed();
    }
}

/// A window of its own from a browser that can do that, without tabs and an address bar. Else any browser.
#[cfg(target_os = "linux")]
fn browser(url: &str) {
    use std::process::{Command, Stdio};
    const BROWSERS: [&str; 8] = [
        "google-chrome",
        "google-chrome-stable",
        "chromium",
        "chromium-browser",
        "brave-browser",
        "microsoft-edge",
        "microsoft-edge-stable",
        "vivaldi",
    ];
    let folders: Vec<_> =
        std::env::var_os("PATH").map(|path| std::env::split_paths(&path).collect()).unwrap_or_default();
    let known = BROWSERS.iter().find(|name| folders.iter().any(|folder| folder.join(name).is_file()));
    let started = known.is_some_and(|name| {
        let mut command = Command::new(name);
        command.arg(format!("--app={url}")).stdin(Stdio::null()).stdout(Stdio::null()).stderr(Stdio::null());
        match command.spawn() {
            Ok(mut browser) => {
                // Waited for, so that nothing is left of it once it ends.
                std::thread::spawn(move || browser.wait());
                true
            }
            Err(_) => false,
        }
    });
    if !started {
        crate::playback::open_outside(url);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn knows_its_sites_and_no_others() {
        assert_eq!(Site::of("https://youtu.be/abcdefghijk"), Some(Site::YouTube));
        assert_eq!(Site::of("https://m.twitch.tv/somebody"), Some(Site::Twitch));
        assert_eq!(Site::of("https://notkick.com/"), None);
        assert_eq!(Site::of("https://kick.com.example.org/"), None);
        assert_eq!(Site::of("https://example.org/?https://kick.com/"), None);
        assert_eq!(Site::of("file:///youtube.com/"), None);
        assert_eq!(Site::of("https://user@example.org#youtube.com"), None);
        assert!(Site::YouTube.stays("https://consent.google.com/ml?continue=x"));
        assert!(!Site::Twitch.stays("https://consent.google.com/"));
        assert!(!Site::YouTube.stays("https://accounts.google.com/"));
    }

    #[test]
    fn keeps_the_page_and_nothing_else_of_an_address() {
        let youtube = |url| Site::YouTube.saveable(url);
        let home = Site::YouTube.home();
        let video = Some(format!("{home}watch?v=abc-EFG_123"));
        assert_eq!(youtube("https://youtu.be/abc-EFG_123?t=30&si=whoshared"), video);
        assert_eq!(youtube("https://www.youtube.com/live/abc-EFG_123?feature=x"), video);
        assert_eq!(youtube("https://www.youtube.com/watch?list=PL12&v=abc-EFG_123"), video);
        assert_eq!(youtube("https://www.youtube.com/@Someone/videos"), Some(format!("{home}@Someone")));
        assert_eq!(
            youtube("https://www.youtube.com/playlist?list=PL12&si=x"),
            Some(format!("{home}playlist?list=PL12"))
        );
        assert_eq!(youtube("https://www.youtube.com/results?search_query=x"), None);
        assert_eq!(youtube("https://www.youtube.com/"), None);
        assert_eq!(Site::Kick.saveable("https://kick.com/Some_One/videos"), Some("https://kick.com/some_one".into()));
        assert_eq!(Site::Kick.saveable("https://kick.com/browse"), None);
        assert_eq!(Site::Twitch.saveable("https://www.twitch.tv/directory/category/music"), None);
    }

    #[test]
    fn a_page_is_named_without_the_site() {
        assert_eq!(Site::YouTube.title("(12+) Some video - YouTube"), "Some video");
        assert_eq!(Site::Twitch.title("somebody - Twitch"), "somebody");
        assert_eq!(Site::YouTube.title("(Live) A song - YouTube"), "(Live) A song");
        let link = kept(Site::YouTube, "https://youtu.be/abcdefghijk", "One - YouTube").unwrap();
        assert_eq!((link.title.as_str(), link.note.as_str()), ("One", "YouTube"));
        assert_eq!(link.art.as_deref(), Some("https://i.ytimg.com/vi/abcdefghijk/hqdefault.jpg"));
    }

    #[test]
    fn a_search_offers_each_site_or_the_page_itself() {
        let sites = found(" two words ");
        assert_eq!(sites.len(), 3);
        assert!(sites[0].url.ends_with("results?search_query=two%20words"), "{}", sites[0].url);
        let page = found("https://kick.com/somebody?utm=1");
        assert_eq!(page.len(), 1);
        assert_eq!(page[0].url, "https://kick.com/somebody");
        assert!(rows().iter().flat_map(|row| &row.2).all(|link| Site::of(&link.url).is_some()));
    }
}
