//! Nuvio Fold's logic without any platform code.
//!
//! The parsers accept and reject the same addon responses as the Kotlin app, so an addon that
//! works there works here.

uniffi::setup_scaffolding!();

pub mod addons;
pub mod autoplay;
pub mod catalog;
pub mod clear_keys;
pub mod json;
pub mod playback_url;
pub mod streams;
pub mod sync;
mod text;
