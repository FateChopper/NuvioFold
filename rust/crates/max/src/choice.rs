//! Which language subtitles are translated to by themselves, and from which ones.

use nuvio_translate::languages::{Language, route};

use crate::player::Track;

/// The language a track says it is in.
pub fn find(track: &Track) -> Option<Language> {
    Language::find(&track.language)
}

/// The track that gives the best translation. Files in English come first, as most films were translated from it and
/// others go through it anyway. The video's own come before an add-on's, which may be off.
pub fn best(tracks: &[Track], to: Language) -> Option<&Track> {
    let rank = |track: &&Track| {
        let from = find(track);
        (from.is_none(), from.is_none_or(|from| from.code != "en"), track.file.is_some())
    };
    let fits = |track: &&Track| {
        !track.audio && track.whole && find(track).is_none_or(|from| route(from, to).is_some_and(|way| !way.is_empty()))
    };
    tracks.iter().filter(fits).min_by_key(rank)
}

/// Every language, with the viewer's own first.
pub fn choices(preferred: &str) -> Vec<Language> {
    let own: Vec<Language> = wanted(preferred);
    let mut rest: Vec<Language> = Language::all().filter(|language| !own.contains(language)).collect();
    rest.sort_by_key(|language| language.name);
    own.into_iter().chain(rest).collect()
}

/// The languages behind the codes in the settings.
fn wanted(codes: &str) -> Vec<Language> {
    let mut found: Vec<Language> = Vec::new();
    for language in codes.split(',').filter_map(Language::find) {
        if !found.contains(&language) {
            found.push(language);
        }
    }
    found
}

/// The language to translate to by itself: the first one the viewer wants, when nothing in it is there.
pub fn missing(tracks: &[Track], preferred: &str) -> Option<Language> {
    let wanted = wanted(preferred);
    let there = |track: &Track| find(track).is_some_and(|language| wanted.contains(&language));
    // Someone who hears their own language needs no translation.
    let heard = tracks.iter().any(|track| track.audio && track.selected && find(track) == wanted.first().copied());
    let read = tracks.iter().any(|track| !track.audio && (track.whole || track.selected) && there(track));
    wanted.first().copied().filter(|_| !heard && !read)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn track(language: &str, file: bool) -> Track {
        let file = file.then(|| "https://a.test/1.srt".to_owned());
        Track { language: language.into(), file, whole: true, ..Track::default() }
    }

    fn code(tracks: &[Track], preferred: &str) -> Option<&'static str> {
        missing(tracks, preferred).map(|language| language.code)
    }

    #[test]
    fn translates_only_when_no_wanted_language_is_there() {
        let wanted = "gre,el,ell,ger,de,deu";
        assert_eq!(code(&[track("eng", false)], wanted), Some("el"));
        assert_eq!(code(&[track("eng", false), track("de", true)], wanted), None);
        assert_eq!(code(&[track("eng", false)], ""), None);
        let part = Track { whole: false, ..track("ell", false) };
        assert_eq!(code(&[track("eng", false), part], wanted), Some("el"));
        let heard = Track { audio: true, selected: true, ..track("gre", false) };
        assert_eq!(code(&[track("eng", false), heard], wanted), None);
    }

    #[test]
    fn the_best_track_to_translate() {
        let to = Language::find("el").unwrap();
        let all = [track("", false), track("jpn", false), track("eng", true), track("eng", false), track("gre", true)];
        assert_eq!(best(&all, to), Some(&all[3]));
        assert_eq!(best(&all[..3], to), Some(&all[2]));
        assert_eq!(best(&all[..1], to), Some(&all[0]));
        assert_eq!(best(&all[4..], to), None);
    }

    #[test]
    fn the_viewers_languages_come_first() {
        let all = choices("gre,el,ell,ger,de,deu");
        assert_eq!([all[0].code, all[1].code], ["el", "de"]);
        assert_eq!(all.len(), Language::all().count());
    }

    #[test]
    fn every_language_of_the_settings_can_be_translated_to() {
        for (name, codes) in crate::settings::LANGUAGES {
            assert_eq!(wanted(codes).len(), 1, "{name}");
        }
        assert_eq!(crate::settings::LANGUAGES.len(), Language::all().count());
    }
}
