//! Picks the stream that plays without the user choosing one.

use std::collections::HashMap;
use std::sync::LazyLock;

use fancy_regex::{Regex, RegexBuilder};

use crate::streams::{DebridCacheState, PlaybackSupport, Stream};
use crate::text::{is_blank, not_blank, starts_with_ignore_case, trim};

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum AutoPlayMode {
    Manual,
    FirstStream,
    RegexMatch,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum AutoPlaySource {
    AllSources,
    InstalledAddonsOnly,
    EnabledPluginsOnly,
}

#[derive(Debug, Clone, uniffi::Record)]
pub struct AutoPlayRequest {
    pub mode: AutoPlayMode,
    pub regex_pattern: String,
    pub source: AutoPlaySource,
    pub installed_addon_names: Vec<String>,
    /// Empty allows every addon.
    pub selected_addons: Vec<String>,
    /// Empty allows every plugin.
    pub selected_plugins: Vec<String>,
    /// The release group of the previous episode. Its streams are tried first.
    pub preferred_binge_group: Option<String>,
    /// Never fall back to another release group.
    pub binge_group_only: bool,
    pub support: PlaybackSupport,
    /// The debrid service in use. Blank accepts any.
    pub active_resolver_id: Option<String>,
}

/// The outcome, as indices into the streams that were passed in.
#[derive(Debug, Clone, Default, PartialEq, Eq, uniffi::Record)]
pub struct AutoPlayChoice {
    /// Playable streams in the order to try them.
    pub ready: Vec<u32>,
    /// Nothing is ready, but a debrid check that is still running could change that.
    pub has_pending_debrid: bool,
}

impl AutoPlayRequest {
    /// Chooses among `streams`. `unavailable` holds the indices of Usenet releases already found
    /// broken, which are never chosen automatically.
    pub fn choose(&self, streams: &[Stream], unavailable: &[u32]) -> AutoPlayChoice {
        let candidates: Vec<usize> = (0..streams.len()).filter(|&index| self.allows(&streams[index])).collect();
        let is_ready = |index: &usize| self.is_ready(&streams[*index], unavailable.contains(&(*index as u32)));
        let is_pending = |index: &usize| self.is_pending_debrid(&streams[*index]);

        let binge_group = self.preferred_binge_group.as_deref().map(trim).filter(not_blank);
        let same_group: Vec<usize> = candidates
            .iter()
            .copied()
            .filter(|&index| {
                binge_group.is_some() && streams[index].behavior_hints.binge_group.as_deref() == binge_group
            })
            .collect();
        let preferred = same_group.iter().copied().find(|index| is_ready(index));
        if self.binge_group_only {
            return AutoPlayChoice {
                ready: preferred.map(|index| index as u32).into_iter().collect(),
                has_pending_debrid: preferred.is_none() && same_group.iter().any(is_pending),
            };
        }

        let matching = match self.mode {
            AutoPlayMode::Manual => return AutoPlayChoice::default(),
            AutoPlayMode::FirstStream => candidates,
            AutoPlayMode::RegexMatch => {
                let Some(filter) = StreamFilter::new(&self.regex_pattern) else {
                    return AutoPlayChoice::default();
                };
                candidates.into_iter().filter(|&index| filter.matches(&streams[index])).collect()
            }
        };
        let ready: Vec<u32> = preferred
            .into_iter()
            .chain(matching.iter().copied().filter(|index| Some(*index) != preferred && is_ready(index)))
            .map(|index| index as u32)
            .collect();
        let has_pending_debrid = ready.is_empty() && matching.iter().any(is_pending);
        AutoPlayChoice { ready, has_pending_debrid }
    }

    fn allows(&self, stream: &Stream) -> bool {
        let is_addon = self.installed_addon_names.contains(&stream.addon_name);
        let in_source = match self.source {
            AutoPlaySource::AllSources => true,
            AutoPlaySource::InstalledAddonsOnly => stream.from_server || is_addon,
            AutoPlaySource::EnabledPluginsOnly => !is_addon,
        };
        let selected = if is_addon { &self.selected_addons } else { &self.selected_plugins };
        in_source && (stream.from_server || selected.is_empty() || selected.contains(&stream.addon_name))
    }

    fn is_ready(&self, stream: &Stream, is_unavailable: bool) -> bool {
        stream.playable_url().is_some()
            || stream.from_server
            || (stream.is_usenet() && self.support.usenet && !is_unavailable)
            || (self.support.p2p
                && stream.is_unresolved_torrent()
                && stream.torrent_info_hash().is_some()
                && !self.is_pending_debrid(stream))
            || (self.support.debrid && stream.is_addon_debrid_candidate() && self.is_ready_debrid(stream))
            // nuvio:// links open a page inside Nuvio, unlike other external links.
            || (stream.opens_externally()
                && stream.external_open_url().is_some_and(|url| starts_with_ignore_case(url, "nuvio://")))
    }

    fn is_ready_debrid(&self, stream: &Stream) -> bool {
        if stream.is_direct_debrid() {
            let service = stream.client_resolve.as_ref().and_then(|resolve| resolve.service.as_deref());
            return self.uses_resolver(service);
        }
        stream.is_torrent()
            && stream.debrid_cache.as_ref().is_some_and(|cache| {
                cache.state == DebridCacheState::Cached && self.uses_resolver(Some(&cache.provider_id))
            })
    }

    fn is_pending_debrid(&self, stream: &Stream) -> bool {
        let cache = stream.debrid_cache.as_ref();
        self.support.debrid
            && stream.is_installed_addon_stream()
            && stream.is_unresolved_torrent()
            && self.uses_resolver(cache.map(|cache| cache.provider_id.as_str()))
            && cache.is_none_or(|cache| cache.state == DebridCacheState::Checking)
    }

    fn uses_resolver(&self, provider: Option<&str>) -> bool {
        let active = trim(self.active_resolver_id.as_deref().unwrap_or_default());
        active.is_empty() || provider.is_none_or(|provider| provider.eq_ignore_ascii_case(active))
    }
}

/// The user's pattern, with the words of its negative lookaheads also refused anywhere in the text.
struct StreamFilter {
    pattern: Regex,
    excluded: Option<Regex>,
}

impl StreamFilter {
    fn new(pattern: &str) -> Option<Self> {
        static EXCLUSIONS: LazyLock<Regex> =
            LazyLock::new(|| Regex::new(r"\(\?![^)]*?\(([^)]+)\)").expect("valid pattern"));
        let pattern = trim(pattern);
        let words: Vec<_> = EXCLUSIONS
            .captures_iter(pattern)
            .filter_map(|captures| captures.ok()?.get(1))
            .flat_map(|group| group.as_str().split('|'))
            .map(trim)
            .filter(not_blank)
            .map(fancy_regex::escape)
            .collect();
        let excluded =
            if words.is_empty() { None } else { Some(ignoring_case(&format!(r"\b({})\b", words.join("|")))?) };
        Some(Self { pattern: ignoring_case(pattern)?, excluded })
    }

    /// A pattern too expensive to finish counts as no match.
    fn matches(&self, stream: &Stream) -> bool {
        let name = stream.name.as_deref().unwrap_or_default();
        let text = format!(
            "{} {name} {} {} {}",
            stream.addon_name,
            if is_blank(name) { "Stream" } else { name },
            stream.description.as_deref().unwrap_or_default(),
            stream.playable_url().unwrap_or_default(),
        );
        // In Java and on Android `.` stops at each of these, but here only at a line feed.
        let text = text.replace(['\r', '\u{85}', '\u{2028}', '\u{2029}'], "\n");
        let is_match = |regex: &Regex| regex.is_match(&text).unwrap_or(false);
        is_match(&self.pattern) && !self.excluded.as_ref().is_some_and(is_match)
    }
}

fn ignoring_case(pattern: &str) -> Option<Regex> {
    RegexBuilder::new(pattern).case_insensitive(true).build().ok()
}

/// Whether the user's pattern can be used to pick a stream.
pub fn is_valid_pattern(pattern: &str) -> bool {
    let pattern = trim(pattern);
    pattern.chars().any(char::is_alphanumeric) && ignoring_case(pattern).is_some()
}

/// One addon's streams, as far as ordering needs them.
#[derive(Debug, Clone, Default, uniffi::Record)]
pub struct GroupKey {
    pub addon_id: String,
    pub addon_name: String,
    /// Whether the group holds a stream a debrid service can play at once.
    pub has_direct_debrid: bool,
}

/// The order to show groups in, as indices: preferred ids, debrid, addons as installed, the rest.
pub fn order_groups(groups: &[GroupKey], installed_order: &[String], preferred_ids: &[String]) -> Vec<u32> {
    let mut ranks = HashMap::new();
    for (rank, name) in installed_order.iter().enumerate() {
        ranks.entry(name.as_str()).or_insert(rank);
    }
    let mut order: Vec<u32> = (0..groups.len() as u32).collect();
    order.sort_by_key(|&index| {
        let group = &groups[index as usize];
        if preferred_ids.contains(&group.addon_id) {
            (0, 0)
        } else if group.addon_id.starts_with("debrid:") || group.has_direct_debrid {
            (1, 0)
        } else {
            ranks.get(group.addon_name.as_str()).map_or((3, 0), |&rank| (2, rank))
        }
    });
    order
}
