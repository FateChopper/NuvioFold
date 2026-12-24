//! The rows of the Settings screen and what changing one does.

use crate::SettingRow;
use crate::store::{Data, Settings};
use crate::upscale::Mode;

/// Names with the codes players use for them. The first code is the one that is stored.
pub const LANGUAGES: &[(&str, &str)] = &[
    ("English", "eng,en"),
    ("Arabic", "ara,ar"),
    ("Chinese", "chi,zh,zho"),
    ("Dutch", "dut,nl,nld"),
    ("French", "fre,fr,fra"),
    ("German", "ger,de,deu"),
    ("Greek", "gre,el,ell"),
    ("Hindi", "hin,hi"),
    ("Italian", "ita,it"),
    ("Japanese", "jpn,ja"),
    ("Korean", "kor,ko"),
    ("Polish", "pol,pl"),
    ("Portuguese", "por,pt,pob,pt-br"),
    ("Romanian", "rum,ro,ron"),
    ("Russian", "rus,ru"),
    ("Spanish", "spa,es"),
    ("Swedish", "swe,sv"),
    ("Turkish", "tur,tr"),
    ("Ukrainian", "ukr,uk"),
];

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Setting {
    AutoPick,
    AutoNext,
    MaxQuality,
    Torrents,
    AudioLanguage,
    SubtitleLanguage,
    SubtitleSize,
    SkipIntros,
    Upscaling,
    ReduceMotion,
    Fullscreen,
    ClearHistory,
}

pub fn list(tv: bool) -> Vec<Setting> {
    use Setting::*;
    let all = [
        AutoPick,
        AutoNext,
        MaxQuality,
        Upscaling,
        SkipIntros,
        AudioLanguage,
        SubtitleLanguage,
        SubtitleSize,
        Torrents,
        Fullscreen,
        ReduceMotion,
        ClearHistory,
    ];
    // A TV app always fills the screen, and Android's player has no chapters to find intros with.
    all.into_iter().filter(|setting| !tv || !matches!(setting, Fullscreen | SkipIntros)).collect()
}

pub fn row(setting: Setting, data: &Data) -> SettingRow {
    let settings = &data.settings;
    let toggle = |title: &str, detail: &str, on: bool| SettingRow {
        title: title.into(),
        detail: detail.into(),
        toggle: true,
        on,
        ..SettingRow::default()
    };
    let value = |title: &str, detail: &str, value: &str| SettingRow {
        title: title.into(),
        detail: detail.into(),
        value: value.into(),
        ..SettingRow::default()
    };
    match setting {
        Setting::AutoPick => {
            toggle("Play the best match", "Start the first stream in the list without asking", settings.auto_pick)
        }
        Setting::AutoNext => toggle("Play the next episode", "Continue when an episode ends", settings.auto_next),
        Setting::MaxQuality => value(
            "Preferred quality",
            "Streams above it go lower in the list",
            match settings.max_quality {
                0 => "Best available",
                1080 => "Up to 1080p",
                _ => "Up to 720p",
            },
        ),
        Setting::Torrents => {
            toggle("Torrents", "Other people sharing a torrent can see your IP address", settings.torrents)
        }
        Setting::AudioLanguage => {
            value("Audio language", "Used when a video has it", language(&settings.audio_language, "Original"))
        }
        Setting::SubtitleLanguage => {
            value("Subtitles", "Turned on when a video has them", language(&settings.subtitle_language, "Off"))
        }
        Setting::SubtitleSize => value("Subtitle size", "", &format!("{}%", settings.subtitle_size)),
        Setting::SkipIntros => toggle("Skip intros", "When the video's chapters mark one", settings.skip_intros),
        Setting::Upscaling => value(
            "AI upscaling",
            "Sharpens video below your screen's resolution, except HDR",
            settings.upscaling.name(),
        ),
        Setting::ReduceMotion => {
            toggle("Reduce motion", "Change screens without sliding or zooming", settings.reduce_motion)
        }
        Setting::Fullscreen => toggle("Full screen", "Also F11", settings.fullscreen),
        Setting::ClearHistory => value(
            "Clear watch history",
            "Removes Continue Watching and episode progress",
            if data.progress.is_empty() { "Empty" } else { "Clear" },
        ),
    }
}

/// Changes a setting one step. `ClearHistory` is confirmed and done by the screen.
pub fn step(setting: Setting, settings: &mut Settings, forward: bool) {
    let flip = |on: &mut bool| *on = !*on;
    match setting {
        Setting::AutoPick => flip(&mut settings.auto_pick),
        Setting::AutoNext => flip(&mut settings.auto_next),
        Setting::Torrents => flip(&mut settings.torrents),
        Setting::SkipIntros => flip(&mut settings.skip_intros),
        Setting::ReduceMotion => flip(&mut settings.reduce_motion),
        Setting::Fullscreen => flip(&mut settings.fullscreen),
        Setting::Upscaling => settings.upscaling = cycle(&Mode::ALL, settings.upscaling, forward),
        Setting::MaxQuality => settings.max_quality = cycle(&[0, 1080, 720], settings.max_quality, forward),
        Setting::SubtitleSize => settings.subtitle_size = cycle(&[75, 100, 125, 150], settings.subtitle_size, forward),
        Setting::AudioLanguage => step_language(&mut settings.audio_language, forward),
        Setting::SubtitleLanguage => step_language(&mut settings.subtitle_language, forward),
        Setting::ClearHistory => {}
    }
}

fn cycle<T: Copy + PartialEq>(values: &[T], current: T, forward: bool) -> T {
    let at = values.iter().position(|value| *value == current).unwrap_or(0);
    values[(at + if forward { 1 } else { values.len() - 1 }) % values.len()]
}

fn language<'a>(codes: &str, none: &'a str) -> &'a str {
    LANGUAGES.iter().find(|(_, known)| *known == codes).map_or(none, |(name, _)| *name)
}

fn step_language(codes: &mut String, forward: bool) {
    let count = LANGUAGES.len() + 1;
    let at = LANGUAGES.iter().position(|(_, known)| known == codes).map_or(0, |index| index + 1);
    let next = (at + if forward { 1 } else { count - 1 }) % count;
    *codes = if next == 0 { String::new() } else { LANGUAGES[next - 1].1.to_owned() };
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn languages_go_round_both_ways() {
        let mut settings = Settings::default();
        step(Setting::SubtitleLanguage, &mut settings, false);
        assert_eq!(settings.subtitle_language, "ukr,uk");
        step(Setting::SubtitleLanguage, &mut settings, true);
        assert_eq!(settings.subtitle_language, "");
        step(Setting::MaxQuality, &mut settings, true);
        assert_eq!(settings.max_quality, 1080);
        step(Setting::Upscaling, &mut settings, false);
        assert_eq!(settings.upscaling, Mode::Best);
    }
}
