//! The functions the Kotlin app calls.
//!
//! Each call copies its arguments and result between Kotlin and Rust, so these are whole steps
//! such as "read this response", not one call per stream.

use nuvio_core::addons::{self, AddonManifest};
use nuvio_core::autoplay::{self, AutoPlayChoice, AutoPlayRequest, GroupKey};
use nuvio_core::catalog::{self, CatalogPage, Pagination};
use nuvio_core::live_guide::{Guide, GuideRequest};
use nuvio_core::streams::{self, Stream};
use nuvio_core::{clear_keys, json, playback_url};

mod sync;

uniffi::setup_scaffolding!();

/// An addon response that couldn't be read.
#[derive(Debug, uniffi::Error)]
#[uniffi(flat_error)]
pub enum ResponseError {
    Invalid(json::Error),
}

impl std::fmt::Display for ResponseError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        let ResponseError::Invalid(error) = self;
        error.fmt(f)
    }
}

impl std::error::Error for ResponseError {}

impl From<json::Error> for ResponseError {
    fn from(error: json::Error) -> Self {
        Self::Invalid(error)
    }
}

#[uniffi::export]
fn parse_manifest(manifest_url: &str, payload: &str) -> Result<AddonManifest, ResponseError> {
    Ok(AddonManifest::parse(manifest_url, payload)?)
}

#[uniffi::export]
fn normalize_manifest_url(input: &str) -> Option<String> {
    addons::normalize_manifest_url(input)
}

#[uniffi::export]
fn resource_url(manifest_url: &str, resource: &str, media_type: &str, id: &str) -> String {
    addons::resource_url(manifest_url, resource, media_type, id, None)
}

#[uniffi::export]
fn catalog_url(
    manifest_url: &str,
    media_type: &str,
    catalog_id: &str,
    genre: Option<String>,
    search: Option<String>,
    skip: Option<u32>,
) -> String {
    catalog::catalog_url(manifest_url, media_type, catalog_id, genre.as_deref(), search.as_deref(), skip)
}

#[uniffi::export]
fn parse_catalog_page(payload: &str, max_items: Option<u32>) -> Result<CatalogPage, ResponseError> {
    Ok(CatalogPage::parse(payload, max_items)?)
}

#[uniffi::export]
fn next_catalog_page(state: Pagination, skip: u32, raw_item_count: u32, loaded_new_items: bool) -> Pagination {
    state.after_page(skip, raw_item_count, loaded_new_items)
}

#[uniffi::export]
fn parse_streams(
    payload: &str,
    addon_name: &str,
    addon_id: &str,
    addon_logo: Option<String>,
) -> Result<Vec<Stream>, ResponseError> {
    Ok(streams::parse_streams(payload, addon_name, addon_id, addon_logo.as_deref())?)
}

#[uniffi::export]
fn choose_stream(request: AutoPlayRequest, streams: Vec<Stream>, unavailable: Vec<u32>) -> AutoPlayChoice {
    request.choose(&streams, &unavailable)
}

#[uniffi::export]
fn is_valid_stream_pattern(pattern: &str) -> bool {
    autoplay::is_valid_pattern(pattern)
}

#[uniffi::export]
fn order_stream_groups(groups: Vec<GroupKey>, installed_order: Vec<String>, preferred_ids: Vec<String>) -> Vec<u32> {
    autoplay::order_groups(&groups, &installed_order, &preferred_ids)
}

#[uniffi::export]
fn mpv_clear_key_options(clear_keys: &str) -> String {
    clear_keys::mpv_options(clear_keys)
}

#[uniffi::export]
fn has_expiring_credentials(url: &str) -> bool {
    playback_url::has_expiring_credentials(url)
}

/// Reads the TV guide file at `source` and writes the part that `request` needs to `destination`,
/// after the line `header`. Returns whether that worked.
#[uniffi::export]
fn save_guide(source: &str, destination: &str, header: &str, request: GuideRequest) -> bool {
    Guide::read_file(source.as_ref(), &request).and_then(|guide| guide.write_file(destination.as_ref(), header)).is_ok()
}
