//! Trakt keeps what was watched. It needs keys that Trakt gives to each app.

/// Whether this build has keys for Trakt. Without them the setting isn't there.
pub fn available() -> bool {
    false
}
