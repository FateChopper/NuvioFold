use base64::Engine;
use base64::alphabet::URL_SAFE;
use base64::engine::DecodePaddingMode;
use base64::engine::general_purpose::{GeneralPurpose, GeneralPurposeConfig};

use crate::json::Json;
use crate::text::{before, trim};

const BASE64: GeneralPurpose = GeneralPurpose::new(
    &URL_SAFE,
    GeneralPurposeConfig::new().with_decode_padding_mode(DecodePaddingMode::Indifferent),
);

/// Normalizes `behaviorHints.clearKeys` to `kid:key,kid:key` in lowercase hex.
///
/// Accepts a `{kid: key}` object, a `[{kid, k}]` array or a `kid:key,kid:key` string. Each side is
/// hex (UUID dashes allowed) or base64, and must be 16 bytes. Invalid pairs are dropped. The keys
/// are secret: never log them.
pub(crate) fn clear_keys(value: Option<&Json>) -> Option<String> {
    let pairs: Vec<(Option<&str>, Option<&str>)> = match value? {
        Json::Null => return None,
        Json::Primitive { text, .. } => text
            .split([',', ';'])
            .filter_map(|pair| pair.split_once(':'))
            .map(|(kid, key)| (Some(kid), Some(key)))
            .collect(),
        Json::Object(object) => object.entries().map(|(kid, key)| (Some(kid), key.text())).collect(),
        Json::Array(items) => items
            .iter()
            .filter_map(Json::as_object)
            .map(|item| (item.get("kid").and_then(Json::text), item.get("k").and_then(Json::text)))
            .collect(),
    };
    let mut keys: Vec<String> = Vec::new();
    for (kid, key) in pairs {
        if let (Some(kid), Some(key)) = (kid.and_then(hex), key.and_then(hex)) {
            let pair = format!("{kid}:{key}");
            if !keys.contains(&pair) {
                keys.push(pair);
            }
        }
    }
    (!keys.is_empty()).then(|| keys.join(","))
}

fn hex(value: &str) -> Option<String> {
    let text = trim(value);
    let hex = text.replace('-', "");
    if hex.len() == 32 && hex.bytes().all(|b| b.is_ascii_hexdigit()) {
        return Some(hex.to_ascii_lowercase());
    }
    let bytes = BASE64.decode(text.replace('+', "-").replace('/', "_")).ok()?;
    (bytes.len() == 16).then(|| bytes.iter().map(|byte| format!("{byte:02x}")).collect())
}

/// The key pairs as libmpv demuxer options.
pub fn mpv_options(clear_keys: &str) -> String {
    let keys = clear_keys.split(',').map(|pair| pair.replace(':', "=")).collect::<Vec<_>>().join(":");
    // Nested in seg_format_options, the dictionary's own `=` and `:` are escaped one level.
    let segment = format!("decryption_keys={}", keys.replace('=', "\\=").replace(':', "\\:"));
    // %n% quoting keeps FFmpeg's separators inside one mpv key-value entry.
    let quoted = |value: &str| format!("%{}%{value}", value.len());
    let mut options = format!(
        "cenc_decryption_keys={0},decryption_keys={0},seg_format_options={1}",
        quoted(&keys),
        quoted(&segment),
    );
    if !clear_keys.contains(',') {
        let key = &clear_keys[before(clear_keys, ':').len()..].trim_start_matches(':');
        options.push_str(&format!(",cenc_decryption_key={key},decryption_key={key}"));
    }
    options
}
