const CREDENTIAL_KEYS: &[&str] = &[
    "accesskey",
    "accesssignature",
    "accesssig",
    "access_token",
    "accesstoken",
    "auth",
    "authkey",
    "authsig",
    "authsignature",
    "auth_token",
    "authtoken",
    "e",
    "exp",
    "expiration",
    "expire",
    "expires",
    "expiresat",
    "expiresin",
    "expires_in",
    "expiry",
    "hmac",
    "jwt",
    "keypairid",
    "policy",
    "sig",
    "signature",
    "signed",
    "st",
    "t",
    "token",
];
const CREDENTIAL_FRAGMENTS: &[&str] = &["token", "signature", "expires", "expiry"];

/// Whether a playback URL carries credentials that probably stop working, so it shouldn't be kept.
pub fn has_expiring_credentials(url: &str) -> bool {
    let Some((_, query)) = url.split_once('?') else { return false };
    crate::text::before(query, '#').split(['&', ';']).filter_map(|parameter| parameter.split_once('=')).any(
        |(key, _)| {
            let key = crate::text::trim(key).to_lowercase();
            let compact = key.replace(['-', '_', '.'], "");
            [&key, &compact].into_iter().any(|key| {
                CREDENTIAL_KEYS.contains(&key.as_str())
                    || CREDENTIAL_FRAGMENTS.iter().any(|fragment| key.contains(fragment))
            })
        },
    )
}

/// The URL without its query and fragment, which can hold credentials.
pub fn redacted(url: &str) -> &str {
    crate::text::before(crate::text::before(url, '?'), '#')
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn detects_common_expiring_credentials() {
        assert!(has_expiring_credentials("https://example.com/1234.m3u8?token=abc&expires=1234"));
        assert!(has_expiring_credentials("https://example.com/proxy?ext=m3u8&t=abc"));
        assert!(has_expiring_credentials("https://example.com/video.mp4?expiresIn=300&signature=sig"));
    }

    #[test]
    fn ignores_stable_format_hints() {
        assert!(!has_expiring_credentials("https://example.com/proxy?ext=m3u8"));
        assert!(!has_expiring_credentials("https://example.com/video.mp4?quality=1080p&format=mp4"));
        assert!(!has_expiring_credentials("https://example.com/video.mkv?api_key=static"));
    }

    #[test]
    fn redacts_the_query() {
        assert_eq!(redacted("https://a.test/v.mp4?token=x#t=1"), "https://a.test/v.mp4");
    }
}
