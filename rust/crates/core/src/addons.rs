//! Addon manifests and the URLs their resources are read from.

use crate::json::{Error, Json, Object, Result};
use crate::text::{before, is_blank, not_blank, trim, trimmed};

#[derive(Debug, Clone, Default, PartialEq, uniffi::Record)]
pub struct AddonManifest {
    pub id: String,
    pub name: String,
    pub description: String,
    pub version: String,
    pub logo_url: Option<String>,
    pub resources: Vec<AddonResource>,
    pub types: Vec<String>,
    pub id_prefixes: Vec<String>,
    pub catalogs: Vec<AddonCatalog>,
    pub behavior_hints: AddonBehaviorHints,
    pub transport_url: String,
}

#[derive(Debug, Clone, Default, PartialEq, uniffi::Record)]
pub struct AddonResource {
    pub name: String,
    pub types: Vec<String>,
    pub id_prefixes: Vec<String>,
}

#[derive(Debug, Clone, Default, PartialEq, uniffi::Record)]
pub struct AddonCatalog {
    pub r#type: String,
    pub id: String,
    pub name: String,
    pub extra: Vec<AddonExtraProperty>,
    /// Short-form `extraRequired` names from the manifest.
    pub extra_required: Vec<String>,
    /// The manifest's `showInHome` flag, or `None` when the catalog doesn't declare one.
    pub show_in_home: Option<bool>,
}

#[derive(Debug, Clone, Default, PartialEq, uniffi::Record)]
pub struct AddonExtraProperty {
    pub name: String,
    pub is_required: bool,
    pub options: Vec<String>,
    pub options_limit: Option<i32>,
    /// The manifest's `default` value for this extra, if any.
    pub default_value: Option<String>,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, uniffi::Record)]
pub struct AddonBehaviorHints {
    pub configurable: bool,
    pub configuration_required: bool,
    pub adult: bool,
    pub p2p: bool,
}

impl AddonManifest {
    pub fn parse(manifest_url: &str, payload: &str) -> Result<Self> {
        let json = Json::parse(payload)?;
        let root = json.as_object().ok_or_else(|| Error::new("The manifest is not a JSON object"))?;
        let types = root.strings("types")?;
        let id_prefixes = root.strings("idPrefixes")?;
        Ok(Self {
            id: required(root, "id")?,
            name: required(root, "name")?,
            description: root.string("description")?.unwrap_or_default(),
            version: required(root, "version")?,
            logo_url: root.text("logo")?.map(|logo| resolve_url(logo, manifest_url)),
            resources: resources(root, &types, &id_prefixes)?,
            catalogs: root.array("catalogs").iter().map(catalog).collect::<Result<_>>()?,
            behavior_hints: behavior_hints(root)?,
            types,
            id_prefixes,
            transport_url: manifest_url.to_owned(),
        })
    }

    pub fn supports_resource(&self, name: &str, r#type: &str, id: &str) -> bool {
        self.resources.iter().any(|resource| {
            resource.name == name
                && resource.types.iter().any(|supported| supported == r#type)
                && (resource.id_prefixes.is_empty() || resource.id_prefixes.iter().any(|prefix| id.starts_with(prefix)))
        })
    }

    /// Whether the addon follows playback or keeps a library, which needs the user's consent.
    pub fn is_tracking_addon(&self) -> bool {
        self.resources.iter().any(|resource| resource.name == "player" || resource.name == "library")
    }
}

impl AddonCatalog {
    /// Names of the required extras, from both `extra[].isRequired` and `extraRequired`.
    fn required_extras(&self) -> impl Iterator<Item = &str> {
        self.extra
            .iter()
            .filter(|extra| extra.is_required)
            .map(|extra| &extra.name)
            .chain(&self.extra_required)
            .filter_map(|name| trimmed(name))
    }

    pub fn requires_extra(&self, name: &str) -> bool {
        self.required_extras().any(|required| required.eq_ignore_ascii_case(name))
    }

    pub fn is_search_only(&self) -> bool {
        self.requires_extra("search")
    }

    pub fn supports_pagination(&self) -> bool {
        self.extra
            .iter()
            .map(|extra| &extra.name)
            .chain(&self.extra_required)
            .any(|name| trim(name).eq_ignore_ascii_case("skip"))
    }

    /// The manifest `default` of a required `genre`, so it can be requested without the user
    /// picking one.
    pub fn required_genre_default(&self) -> Option<&str> {
        if !self.requires_extra("genre") {
            return None;
        }
        let with_default = || {
            self.extra
                .iter()
                .filter(|extra| trim(&extra.name).eq_ignore_ascii_case("genre"))
                .filter(|extra| extra.default_value.as_deref().is_some_and(|value| !is_blank(value)))
        };
        let genre = with_default().find(|extra| extra.is_required).or_else(|| with_default().next())?;
        genre.default_value.as_deref().map(trim)
    }

    /// Whether a request that sends only `genre` satisfies every required extra.
    pub fn can_be_requested_with(&self, genre: Option<&str>) -> bool {
        let has_genre = genre.is_some_and(|genre| !is_blank(genre));
        self.required_extras().all(|name| name.eq_ignore_ascii_case("genre") && has_genre)
    }

    /// Whether the catalog belongs on Home. Search-only catalogs never do; otherwise an explicit
    /// `showInHome` decides, then whether Home can request it without input.
    pub fn shows_on_home(&self) -> bool {
        !self.is_search_only()
            && self.show_in_home.unwrap_or_else(|| self.can_be_requested_with(self.required_genre_default()))
    }
}

fn required(object: &Object, name: &str) -> Result<String> {
    object
        .text(name)?
        .filter(not_blank)
        .map(str::to_owned)
        .ok_or_else(|| Error::new(format!("Manifest is missing \"{name}\"")))
}

fn entry<'a, 'j>(json: &'a Json<'j>) -> Result<&'a Object<'j>> {
    json.as_object().ok_or_else(|| Error::new("Expected an object in the manifest"))
}

fn resources(root: &Object, types: &[String], id_prefixes: &[String]) -> Result<Vec<AddonResource>> {
    let or_default = |own: Vec<String>, default: &[String]| if own.is_empty() { default.to_vec() } else { own };
    let mut resources = Vec::new();
    for json in root.array("resources") {
        let resource = match json {
            Json::Null | Json::Primitive { .. } => AddonResource {
                name: json.text().unwrap_or_default().to_owned(),
                types: types.to_vec(),
                id_prefixes: id_prefixes.to_vec(),
            },
            _ => {
                let resource = entry(json)?;
                AddonResource {
                    name: required(resource, "name")?,
                    types: or_default(resource.strings("types")?, types),
                    id_prefixes: or_default(resource.strings("idPrefixes")?, id_prefixes),
                }
            }
        };
        if !is_blank(&resource.name) {
            resources.push(resource);
        }
    }
    Ok(resources)
}

fn catalog(json: &Json) -> Result<AddonCatalog> {
    let catalog = entry(json)?;
    let id = required(catalog, "id")?;
    let mut extra = Vec::new();
    for json in catalog.array("extra") {
        let property = entry(json)?;
        if let Some(name) = property.text("name")?.filter(not_blank) {
            extra.push(extra_property(name, property)?);
        }
    }
    Ok(AddonCatalog {
        r#type: required(catalog, "type")?,
        name: catalog.text("name")?.filter(not_blank).unwrap_or(&id).to_owned(),
        id,
        extra,
        extra_required: catalog
            .array("extraRequired")
            .iter()
            .filter_map(Json::quoted_text)
            .filter(not_blank)
            .map(str::to_owned)
            .collect(),
        show_in_home: catalog.get("showInHome").and_then(Json::bool),
    })
}

fn extra_property(name: &str, property: &Object) -> Result<AddonExtraProperty> {
    // `default` can be text or a number, but a bare true or false is not a value to send.
    let default = property.get("default").filter(|value| value.quoted_text().is_some() || value.bool().is_none());
    Ok(AddonExtraProperty {
        name: name.to_owned(),
        is_required: property.bool("isRequired")? == Some(true),
        options: property.strings("options")?,
        options_limit: property.text("optionsLimit")?.and_then(|limit| limit.parse().ok()),
        default_value: default.and_then(Json::text).and_then(trimmed).map(str::to_owned),
    })
}

fn behavior_hints(root: &Object) -> Result<AddonBehaviorHints> {
    let Some(hints) = root.get("behaviorHints") else { return Ok(AddonBehaviorHints::default()) };
    let hints = entry(hints)?;
    let flag = |name| Ok(hints.bool(name)? == Some(true));
    Ok(AddonBehaviorHints {
        configurable: flag("configurable")?,
        configuration_required: flag("configurationRequired")?,
        adult: flag("adult")?,
        p2p: flag("p2p")?,
    })
}

fn resolve_url(url: &str, manifest_url: &str) -> String {
    if ["http://", "https://", "data:"].iter().any(|scheme| url.starts_with(scheme)) {
        return url.to_owned();
    }
    if url.starts_with("//") {
        return format!("https:{url}");
    }
    let base = before(manifest_url, '?').rsplit_once('/').map_or("", |(base, _)| base);
    if !url.starts_with('/') {
        return format!("{base}/{url}");
    }
    match base.split_once("://") {
        Some((scheme, rest)) => format!("{scheme}://{}{url}", before(rest, '/')),
        None => format!("{base}{url}"),
    }
}

/// The manifest URL for what the user typed or pasted, or `None` when it is blank.
pub fn normalize_manifest_url(input: &str) -> Option<String> {
    let input = trimmed(input)?;
    let url = if input.starts_with("http://") || input.starts_with("https://") {
        input.to_owned()
    } else {
        format!("https://{}", input.strip_prefix("stremio://").unwrap_or(input))
    };
    let url = before(&url, '#');
    let (path, query) = url.split_once('?').unwrap_or((url, ""));
    let path = path.trim_end_matches('/');
    let suffix = if path.ends_with("/manifest.json") { "" } else { "/manifest.json" };
    let separator = if query.is_empty() { "" } else { "?" };
    Some(format!("{path}{suffix}{separator}{query}"))
}

/// The URL of an addon resource. The manifest's own query, which can hold its configuration, is kept.
pub fn resource_url(manifest_url: &str, resource: &str, r#type: &str, id: &str, extra: Option<&str>) -> String {
    let (path, query) = manifest_url.split_once('?').unwrap_or((manifest_url, ""));
    let base = path.strip_suffix("/manifest.json").unwrap_or(path);
    let id = encode_path_segment(id);
    let extra = extra.filter(|extra| !extra.is_empty()).map(|extra| format!("/{extra}")).unwrap_or_default();
    let query = if is_blank(query) { String::new() } else { format!("?{query}") };
    format!("{base}/{resource}/{type}/{id}{extra}.json{query}")
}

pub(crate) fn encode_path_segment(text: &str) -> String {
    let mut encoded = String::with_capacity(text.len());
    for byte in text.bytes() {
        if byte.is_ascii_alphanumeric() || b"-_.~".contains(&byte) {
            encoded.push(byte as char);
        } else {
            encoded.push_str(&format!("%{byte:02X}"));
        }
    }
    encoded
}
