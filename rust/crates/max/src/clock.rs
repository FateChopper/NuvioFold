//! The time of day, written the way the viewer's device writes it.

use std::sync::OnceLock;

use chrono::{DateTime, Local, TimeZone};

/// Countries where clocks usually say 8:15 PM and not 20:15.
const HALF_DAYS: [&str; 12] = ["US", "CA", "AU", "NZ", "PH", "IN", "PK", "BD", "EG", "SA", "MY", "CO"];

/// The time now, such as "20:15" or "8:15 PM".
pub fn now() -> String {
    write(Local::now())
}

/// What the clock on the wall shows that many seconds from now.
pub fn later(seconds: f64) -> String {
    write(Local::now() + chrono::Duration::seconds(seconds as i64))
}

/// The time of day at a moment in seconds since 1970.
pub fn at(moment: i64) -> String {
    Local.timestamp_opt(moment, 0).single().map(write).unwrap_or_default()
}

fn write(time: DateTime<Local>) -> String {
    static HALVES: OnceLock<bool> = OnceLock::new();
    time.format(pattern(*HALVES.get_or_init(halves_the_day))).to_string()
}

fn pattern(halves: bool) -> &'static str {
    if halves { "%-I:%M %p" } else { "%H:%M" }
}

#[cfg(target_os = "android")]
fn halves_the_day() -> bool {
    crate::android::halves_the_day()
}

#[cfg(not(target_os = "android"))]
fn halves_the_day() -> bool {
    // Linux can write the time in another way than the rest.
    let own = if cfg!(target_os = "linux") {
        std::env::var("LC_ALL").or_else(|_| std::env::var("LC_TIME")).ok()
    } else {
        None
    };
    own.filter(|locale| !locale.is_empty()).or_else(sys_locale::get_locale).is_some_and(|locale| halves_in(&locale))
}

#[cfg(any(not(target_os = "android"), test))]
fn halves_in(locale: &str) -> bool {
    locale.split(['-', '_', '.']).skip(1).any(|part| HALF_DAYS.contains(&part))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_country_says_how_a_day_is_counted() {
        for (locale, halves) in [
            ("en-US", true),
            ("en_US.UTF-8", true),
            ("el_GR.UTF-8", false),
            ("en-GB", false),
            ("C.UTF-8", false),
            ("", false),
        ] {
            assert_eq!(halves_in(locale), halves, "{locale}");
        }
    }

    #[test]
    fn midnight_and_the_evening_are_written_both_ways() {
        let evening = Local.with_ymd_and_hms(2026, 12, 25, 20, 5, 0).unwrap();
        let midnight = Local.with_ymd_and_hms(2026, 12, 25, 0, 5, 0).unwrap();
        let both = |time: DateTime<Local>| [true, false].map(|halves| time.format(pattern(halves)).to_string());
        assert_eq!(both(evening), ["8:05 PM", "20:05"]);
        assert_eq!(both(midnight), ["12:05 AM", "00:05"]);
    }
}
