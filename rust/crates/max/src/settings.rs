//! The rows of the Settings screen and what changing one does.

use crate::SettingRow;
use crate::debrid::Service;
use crate::loading::Kind;
use crate::motion::Smooth;
use crate::own_theme::{ACCENTS, BACKGROUNDS, CORNERS, COVERS, LETTERS, NAVIGATION, TOPS};
use crate::store::{Data, Settings};
use crate::tongues;
use crate::trackers::{Service as Tracker, Shown};
use crate::upscale::{Mode, Sharpness};

/// Names with the codes players use for them. The first code is the one that is stored.
pub const LANGUAGES: &[(&str, &str)] = &[
    ("English", "eng,en"),
    ("Afrikaans", "afr,af"),
    ("Albanian", "alb,sq,sqi"),
    ("Arabic", "ara,ar"),
    ("Azerbaijani", "aze,az"),
    ("Basque", "baq,eu,eus"),
    ("Belarusian", "bel,be"),
    ("Bengali", "ben,bn"),
    ("Bosnian", "bos,bs"),
    ("Bulgarian", "bul,bg"),
    ("Catalan", "cat,ca"),
    ("Chinese", "chi,zh,zho"),
    ("Chinese, traditional", "zht,zh-tw,zh-hant"),
    ("Croatian", "hrv,hr"),
    ("Czech", "cze,cs,ces"),
    ("Danish", "dan,da"),
    ("Dutch", "dut,nl,nld"),
    ("Estonian", "est,et"),
    ("Filipino", "fil,tl,tgl"),
    ("Finnish", "fin,fi"),
    ("French", "fre,fr,fra"),
    ("Galician", "glg,gl"),
    ("German", "ger,de,deu"),
    ("Greek", "gre,el,ell"),
    ("Gujarati", "guj,gu"),
    ("Hebrew", "heb,he,iw"),
    ("Hindi", "hin,hi"),
    ("Hungarian", "hun,hu"),
    ("Icelandic", "ice,is,isl"),
    ("Indonesian", "ind,id"),
    ("Italian", "ita,it"),
    ("Japanese", "jpn,ja"),
    ("Kannada", "kan,kn"),
    ("Korean", "kor,ko"),
    ("Latvian", "lav,lv"),
    ("Lithuanian", "lit,lt"),
    ("Malay", "may,ms,msa"),
    ("Malayalam", "mal,ml"),
    ("Marathi", "mar,mr"),
    ("Norwegian", "nor,no,nob,nb,nno,nn"),
    ("Persian", "per,fa,fas"),
    ("Polish", "pol,pl"),
    ("Portuguese", "por,pt,pob,pt-br"),
    ("Romanian", "rum,ro,ron"),
    ("Russian", "rus,ru"),
    ("Serbian", "srp,sr,scc"),
    ("Slovak", "slo,sk,slk"),
    ("Slovenian", "slv,sl"),
    ("Spanish", "spa,es"),
    ("Swedish", "swe,sv"),
    ("Tamil", "tam,ta"),
    ("Telugu", "tel,te"),
    ("Thai", "tha,th"),
    ("Turkish", "tur,tr"),
    ("Ukrainian", "ukr,uk"),
    ("Urdu", "urd,ur"),
    ("Uyghur", "uig,ug"),
    ("Vietnamese", "vie,vi"),
];

pub const ZOOMS: &[u32] = &[80, 90, 100, 110, 125, 150];

pub const SUBTITLE_SIZES: &[u32] = &[75, 100, 125, 150, 200];
pub const SUBTITLE_LIFTS: &[u32] = &[0, 5, 10, 15, 20];
pub const SUBTITLE_COLOURS: &[(&str, &str)] =
    &[("White", "#FFFFFF"), ("Yellow", "#FFE45C"), ("Cyan", "#7DF0FF"), ("Green", "#8CFF9B"), ("Grey", "#C8C8C8")];

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Setting {
    Account,
    Profile,
    SyncNow,
    SyncKeys,
    Party,
    Friends,
    SignOut,
    BackupSave,
    BackupLinks,
    BackupBring,
    BackupPhone,
    Theme,
    OwnBackground,
    OwnBackgroundEnd,
    OwnAccent,
    OwnAccentAlt,
    OwnLetters,
    OwnCorners,
    OwnNavigation,
    OwnTop,
    OwnCovers,
    OwnGlass,
    OwnRanks,
    Moving,
    Previews,
    Resting,
    ReduceMotion,
    Clock,
    AppLanguage,
    Rays,
    Bounce,
    Loading,
    Zoom,
    Fullscreen,
    Immersive,
    Ratings,
    RatedPosters,
    PersonalRows,
    /// A row of Home, by its place in the list of rows.
    HomeRow(usize),
    AutoPick,
    TryOthers,
    AutoNext,
    StillWatching,
    SuggestFilm,
    SkipIntros,
    FindIntros,
    Seek,
    WatchedAt,
    Upscaling,
    Sharpness,
    MaxQuality,
    MaxSize,
    SortBySize,
    FitSpeed,
    HidePoor,
    Torrents,
    AudioLanguage,
    AudioLanguage2,
    EvenVolume,
    NightMode,
    Receiver,
    SmoothMotion,
    /// Asks for the viewer's own number of pictures a second.
    OwnRate,
    FinePicture,
    ScreenColours,
    PauseScene,
    Loudest,
    SubtitleLanguage,
    SubtitleLanguage2,
    SubtitleTop,
    RewindSubtitles,
    Translate,
    FitSubtitles,
    SubtitleSize,
    SubtitleColour,
    SubtitleBox,
    SubtitleLift,
    TmdbKey,
    MdbListKey,
    Debrid(Service),
    /// Asks for the keys of the viewer's own app there.
    TrackerKey(Tracker),
    /// Signs in, and syncs after that.
    Tracker(Tracker),
    TrackerOut(Tracker),
    PluginAdd,
    PluginsOn,
    PluginsGrouped,
    /// A plugin, by its place among all. Pressing it shows the next rows, which are about it.
    Plugin(usize),
    PluginOn,
    PluginTry,
    PluginField(usize),
    Usenet(crate::usenet::Row),
    Private,
    ClearHistory,
    ClearSearches,
    ClearPictures,
    Version,
    Updates,
    TellUpdates,
    Source,
    Licences,
}

pub const SECTIONS: &[&str] = &[
    "Account",
    "Look",
    "Your own theme",
    "Home",
    "Playback",
    "Streams",
    "Sound and subtitles",
    "Services",
    "Plugins",
    "Usenet",
    "Privacy",
    "About",
];

/// What the rows depend on besides the settings themselves.
pub struct Around<'a> {
    pub tv: bool,
    /// The email address of the account, when signed in.
    pub account: Option<&'a str>,
    pub profile: &'a str,
    pub sync_note: &'a str,
    pub friends: &'a str,
    /// The key and name of every row Home could show.
    pub home_rows: &'a [(String, String)],
    pub trackers: &'a [(Tracker, Shown)],
    pub plugins: &'a crate::plugins::Shown,
    pub usenet: &'a crate::usenet::Shown,
    /// What is known about a new version, and what pressing does.
    pub updates: (String, String),
    /// What the screen was found to show.
    pub screen: &'static str,
    /// How many pictures it shows each second.
    pub screen_rate: Option<f64>,
    /// Whether films are smoothed to a number of the viewer's own.
    pub own_rate: bool,
}

/// The rows of a section.
pub fn list(section: usize, around: &Around) -> Vec<Setting> {
    use Setting::*;
    let all = match SECTIONS.get(section).copied().unwrap_or_default() {
        "Account" if around.account.is_some() => {
            vec![
                Account,
                Profile,
                SyncNow,
                SyncKeys,
                Friends,
                Party,
                BackupSave,
                BackupLinks,
                BackupBring,
                BackupPhone,
                SignOut,
            ]
        }
        "Account" => vec![Account, Friends, Party, BackupSave, BackupLinks, BackupBring, BackupPhone],
        "Look" => vec![
            Theme,
            Rays,
            Bounce,
            Moving,
            Previews,
            Resting,
            ReduceMotion,
            Loading,
            Clock,
            AppLanguage,
            Zoom,
            Immersive,
            Fullscreen,
        ],
        "Your own theme" => vec![
            OwnBackground,
            OwnBackgroundEnd,
            OwnAccent,
            OwnAccentAlt,
            OwnLetters,
            OwnCorners,
            OwnNavigation,
            OwnTop,
            OwnCovers,
            OwnGlass,
            OwnRanks,
        ],
        "Home" => {
            [Ratings, RatedPosters, PersonalRows].into_iter().chain((0..around.home_rows.len()).map(HomeRow)).collect()
        }
        "Playback" => {
            vec![
                AutoPick,
                TryOthers,
                AutoNext,
                StillWatching,
                SuggestFilm,
                SkipIntros,
                FindIntros,
                Seek,
                WatchedAt,
                Upscaling,
                Sharpness,
                FinePicture,
                ScreenColours,
                SmoothMotion,
                OwnRate,
                PauseScene,
            ]
        }
        "Streams" => vec![MaxQuality, MaxSize, FitSpeed, SortBySize, HidePoor, Torrents],
        "Sound and subtitles" => vec![
            AudioLanguage,
            AudioLanguage2,
            EvenVolume,
            NightMode,
            Receiver,
            Loudest,
            SubtitleLanguage,
            SubtitleLanguage2,
            SubtitleTop,
            RewindSubtitles,
            Translate,
            FitSubtitles,
            SubtitleSize,
            SubtitleColour,
            SubtitleBox,
            SubtitleLift,
        ],
        "Services" => {
            vec![TmdbKey, MdbListKey, Debrid(Service::TorBox), Debrid(Service::Premiumize), Debrid(Service::RealDebrid)]
                .into_iter()
                .chain(around.trackers.iter().flat_map(|(service, shown)| match shown {
                    Shown::NoKeys => vec![TrackerKey(*service)],
                    Shown::SignedOut => vec![Tracker(*service)],
                    Shown::SignedIn(_) | Shown::Ended => vec![Tracker(*service), TrackerOut(*service)],
                }))
                .collect()
        }
        "Plugins" => crate::plugins::rows(around.plugins),
        "Usenet" => crate::usenet::rows(around.usenet),
        "Privacy" => vec![Private, ClearHistory, ClearSearches, ClearPictures],
        _ => vec![Version, Updates, TellUpdates, Source, Licences],
    };
    // A TV app always fills the screen, and the TV has its own volume.
    let fits = |setting: &Setting| match setting {
        OwnRate => around.own_rate,
        // Its player shows one kind of subtitles at a time.
        Fullscreen | Zoom | Loudest | Receiver | FinePicture | SubtitleTop => !around.tv,
        // A TV has no files to choose from, so the phone keeps the backup.
        BackupSave | BackupLinks | BackupBring => !around.tv,
        BackupPhone => around.tv,
        // A desktop shows the time itself.
        Clock => around.tv,
        _ => true,
    };
    all.into_iter().filter(fits).collect()
}

/// Whether Left and Right change it.
pub fn has_choices(setting: Setting) -> bool {
    use Setting::*;
    matches!(
        setting,
        Loading
            | AppLanguage
            | Zoom
            | Seek
            | WatchedAt
            | Upscaling
            | SmoothMotion
            | MaxQuality
            | MaxSize
            | AudioLanguage
            | AudioLanguage2
            | Loudest
            | SubtitleLanguage
            | SubtitleLanguage2
            | SubtitleTop
            | SubtitleSize
            | SubtitleColour
            | SubtitleLift
            | OwnBackground
            | OwnBackgroundEnd
            | OwnAccent
            | OwnAccentAlt
            | OwnLetters
            | OwnCorners
            | OwnNavigation
            | OwnTop
            | OwnCovers
    )
}

pub fn moving(settings: &Settings) -> bool {
    settings.moving.unwrap_or(true) && !settings.reduce_motion
}

pub fn row(setting: Setting, data: &Data, around: &Around) -> SettingRow {
    SettingRow { choices: has_choices(setting), ..plain_row(setting, data, around) }
}

fn plain_row(setting: Setting, data: &Data, around: &Around) -> SettingRow {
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
    let own = &settings.own_theme;
    let pick = |names: &[&'static str], at: usize| names.get(at).copied().unwrap_or(names[0]);
    let colour = |title: &str, detail: &str, colours: &[(&str, u32)], now: u32| SettingRow {
        swatch: slint::Color::from_argb_encoded(0xFF00_0000 | now),
        ..value(title, detail, colours.iter().find(|known| known.1 == now).map_or("Another", |known| known.0))
    };
    let amount = |count: usize| if count == 0 { "Empty".to_owned() } else { "Clear".to_owned() };
    match setting {
        Setting::Account => match around.account {
            Some(email) => value("Nuvio account", around.sync_note, email),
            None => value(
                "Sign in to Nuvio",
                "Keeps your library, add-ons and progress the same on every device",
                "Sign in",
            ),
        },
        Setting::Profile => value("Profile", "Who is watching", around.profile),
        Setting::SyncNow => value("Sync now", "It also happens by itself", "Sync"),
        Setting::SyncKeys => toggle(
            "Keys in the account",
            "TMDB, MDBList, debrid and Live TV logins, for all your devices. Nuvio could read them",
            settings.sync_keys,
        ),
        Setting::Friends => value("Friends", "See what they watch, and invite them to watch together", around.friends),
        Setting::Party => value(
            "Watch together",
            "The same video at the same time as others, each on their own device",
            if crate::party::seen().is_some() { "In a party" } else { "Join" },
        ),
        Setting::SignOut => value("Sign out", "What is only on this device stays here", "Sign out"),
        Setting::Theme => {
            value("Theme", "Colours, letters, navigation and Home", &crate::look::chosen(settings).1.name)
        }
        Setting::OwnBackground => colour("Background", "Light ones turn the letters dark", BACKGROUNDS, own.background),
        Setting::OwnBackgroundEnd => colour("Fades into", "Towards the bottom", BACKGROUNDS, own.background_end),
        Setting::OwnAccent => colour("Main colour", "Buttons, bars and what you have chosen", ACCENTS, own.accent),
        Setting::OwnAccentAlt => colour("Second colour", "The lights behind the screens", ACCENTS, own.accent_alt),
        Setting::OwnLetters => value("Letters", "", LETTERS.get(own.letters).map_or(LETTERS[0].1, |letters| letters.1)),
        Setting::OwnCorners => value("Corners", "Of covers, buttons and panels", pick(CORNERS, own.corners)),
        Setting::OwnNavigation => value("Navigation", "", pick(NAVIGATION, own.navigation)),
        Setting::OwnTop => value("Top of Home", "The picture of the title you are on", pick(TOPS, own.top)),
        Setting::OwnCovers => value("Rows of Home", "", pick(COVERS, own.covers)),
        Setting::OwnGlass => toggle("Glass", "Panels let the background through", own.glass),
        Setting::OwnRanks => toggle("Big numbers", "On the first row of Home", own.ranks),
        Setting::Moving => {
            toggle("Living background", "The theme's moving wallpaper behind the screens", moving(settings))
        }
        Setting::Previews => toggle(
            "Silent previews",
            "After a moment a title's trailer moves behind it. It comes from YouTube",
            settings.previews,
        ),
        Setting::Resting => {
            toggle("Resting screen", "Large art and a clock when nobody touches the app for a while", settings.resting)
        }
        Setting::ReduceMotion => {
            toggle("Reduce motion", "Change screens without sliding or zooming", settings.reduce_motion)
        }
        Setting::Clock => toggle("Clock", "Shows the time beside the navigation", settings.clock),
        Setting::Rays => toggle(
            "Ray tracing",
            "Glass bends and mirrors what is around it, and posters cast shadows and show in the page",
            settings.rays,
        ),
        Setting::Bounce => toggle("Global illumination", "Posters light the page and each other", settings.bounce),
        Setting::Loading => value("Loading animation", "What moves while a video loads", settings.loading.name()),
        Setting::AppLanguage => {
            let now = tongues::LANGUAGES.iter().find(|(code, _)| *code == settings.app_language);
            value("App language", "Menus, buttons and settings", now.map_or("Like this device", |(_, name)| name))
        }
        Setting::Zoom => value("Size of everything", "Also Ctrl and + or -", &format!("{}%", settings.zoom)),
        Setting::Fullscreen => toggle("Full screen", "Also F11", settings.fullscreen),
        Setting::Immersive if around.tv => {
            toggle("Immersive", "The menu fades away while you only look", settings.immersive)
        }
        Setting::Immersive => {
            toggle("Immersive", "No window frame, and menus fade away while you only look", settings.immersive)
        }
        Setting::Ratings => toggle("Ratings on posters", "The IMDb score in the corner", settings.ratings),
        Setting::PersonalRows => toggle(
            "Rows made for you",
            "From what you watched and saved. They change every day",
            settings.personal_rows,
        ),
        Setting::RatedPosters => {
            let detail = "From BTTTR, with scores, genres and what is new or trending on them";
            toggle("Posters that tell more", detail, settings.rated_posters)
        }
        Setting::HomeRow(at) => {
            let (key, name) = around.home_rows.get(at).cloned().unwrap_or_default();
            toggle(&name, "Row on Home", !settings.hidden_rows.contains(&key))
        }
        Setting::AutoPick => {
            toggle("Play the best match", "Start the first stream in the list without asking", settings.auto_pick)
        }
        Setting::TryOthers => toggle(
            "Try another stream",
            "When the one it chose doesn't start or breaks off, go on with the next best",
            settings.try_others,
        ),
        Setting::AutoNext => toggle("Play the next episode", "Continue when an episode ends", settings.auto_next),
        Setting::StillWatching => toggle(
            "Ask if you are still watching",
            "After three episodes without a button pressed",
            settings.still_watching,
        ),
        Setting::SuggestFilm => toggle(
            "Suggest a film",
            "A similar one you haven't seen, during the credits, or after the film",
            settings.suggest_film,
        ),
        Setting::SkipIntros => toggle("Skip intros by themselves", "Off shows a button instead", settings.skip_intros),
        Setting::FindIntros => {
            toggle("Look up intros and credits", "Asks IntroDB and AniSkip which part to skip", settings.find_intros)
        }
        Setting::Seek => {
            value("Skip forward and back", "What the arrow keys jump", &format!("{} seconds", settings.seek))
        }
        Setting::WatchedAt => {
            value("Counts as watched", "How much of a video has to be seen", &format!("{}%", settings.watched_at))
        }
        Setting::Upscaling => value(
            "AI upscaling",
            "Sharpens video below your screen's resolution. Maximum is the finest and uses the most power",
            settings.upscaling.name(),
        ),
        Setting::Sharpness => value(
            "Sharpness",
            "AMD FSR brings out fine detail. Automatic is the strongest when AI upscaling is on Maximum",
            settings.sharpness.name(),
        ),
        Setting::MaxQuality => value(
            "Preferred quality",
            "Streams above it go lower in the list",
            match settings.max_quality {
                0 => "Best available",
                1080 => "Up to 1080p",
                _ => "Up to 720p",
            },
        ),
        Setting::MaxSize => {
            let shown =
                if settings.max_size == 0 { "Any size".to_owned() } else { format!("Up to {} GB", settings.max_size) };
            value("Largest stream", "Bigger ones are left out", &shown)
        }
        Setting::SortBySize => {
            toggle("Biggest first", "Sort by file size instead of by the best match", settings.sort_by_size)
        }
        Setting::FitSpeed => {
            let speed = match data.speed {
                speed if speed > 0.0 => format!("Your streams came in at {:.0} Mbit/s lately", speed * 8.0 / 1e6),
                _ => "Prefers ones that play without waiting, once it has seen how fast yours come in".to_owned(),
            };
            toggle("Fit streams to your connection", &speed, settings.fit_speed)
        }
        Setting::HidePoor => {
            toggle("Hide cinema recordings", "Leaves out CAM, TS and similar early copies", settings.hide_poor)
        }
        Setting::Torrents => {
            toggle("Torrents", "Other people sharing a torrent can see your IP address", settings.torrents)
        }
        Setting::AudioLanguage => {
            value("Audio language", "Used when a video has it", language(&settings.audio_language, "Original"))
        }
        Setting::AudioLanguage2 => {
            value("Second audio language", "When the first is missing", language(&settings.audio_language_2, "None"))
        }
        Setting::SmoothMotion => {
            let smooth = Smooth::of(settings);
            let detail = match smooth {
                Smooth::Off => "Films glide evenly, or get new pictures between their frames".to_owned(),
                Smooth::Even if around.tv => {
                    "The TV takes on the film's own pace. It may turn black for a moment".to_owned()
                }
                Smooth::Even => "Films glide evenly on screens whose pace doesn't fit theirs".to_owned(),
                Smooth::Fill(rate) => match around.screen_rate {
                    Some(screen) if f64::from(rate) > screen + 1.0 => {
                        format!(
                            "New pictures between the frames. This screen shows {screen:.0} a second, so it gets those"
                        )
                    }
                    _ if around.tv => "New pictures between the frames, as many as the TV keeps up with".to_owned(),
                    _ => "New pictures between the frames, as many as the graphics card keeps up with".to_owned(),
                },
            };
            value("Smooth motion", &detail, &smooth.name())
        }
        Setting::OwnRate => {
            value("Your own frame rate", "For smooth motion. Any number from 30 to 500", &settings.own_rate.to_string())
        }
        Setting::FinePicture => {
            let detail = "Sharper edges and smoother skies, as far as the graphics card keeps up";
            toggle("Finest picture", detail, settings.fine_picture)
        }
        Setting::ScreenColours => {
            let detail = if settings.screen_colours {
                around.screen
            } else {
                "Suits films and the app to what your screen can show"
            };
            toggle("Match colours to the screen", detail, settings.screen_colours)
        }
        Setting::PauseScene => {
            toggle("Pause scene", "A paused film shows its title, its story and when it ends", settings.pause_scene)
        }
        Setting::EvenVolume => toggle(
            "Volume normalization",
            "Brings films and channels to about the same loudness while they play",
            settings.even_volume,
        ),
        Setting::NightMode => {
            toggle("Night mode", "Makes quiet voices louder and loud scenes quieter", settings.night_mode)
        }
        Setting::Receiver => toggle(
            "Surround for a receiver",
            "Sends Dolby and DTS untouched, and other surround as Dolby Digital. Set the volume on the receiver",
            settings.receiver,
        ),
        Setting::Loudest => {
            value("Loudest volume", "Above 100% is louder than the video itself", &format!("{}%", settings.loudest))
        }
        Setting::SubtitleLanguage => value(
            "Subtitles",
            "Turned on when a video has them, or when they can be translated",
            language(&settings.subtitle_language, "Off"),
        ),
        Setting::SubtitleLanguage2 => value(
            "Second subtitle language",
            "When the first is missing",
            language(&settings.subtitle_language_2, "None"),
        ),
        Setting::SubtitleTop => value(
            "Subtitles at the top",
            "A second language at the same time, for learning one or watching with someone",
            language(&settings.subtitle_top, "Off"),
        ),
        Setting::RewindSubtitles => toggle(
            "Subtitles after going back",
            "If you skip back to hear a line again, it is shown too, until you are where you were",
            settings.rewind_subtitles,
        ),
        Setting::Translate => toggle(
            "Translate missing subtitles",
            "AI on this device writes them in your language. It loads 15 to 80 MB once for a language",
            settings.translate,
        ),
        Setting::FitSubtitles => toggle(
            "Subtitles in step with the speech",
            "AI on this device listens, and moves an add-on's subtitles that come early or late",
            settings.fit_subtitles,
        ),
        Setting::SubtitleSize => value("Subtitle size", "", &format!("{}%", settings.subtitle_size)),
        Setting::SubtitleColour => value("Subtitle colour", "", &settings.subtitle_colour),
        Setting::SubtitleBox => toggle("Subtitle background", "A dark box behind the words", settings.subtitle_box),
        Setting::SubtitleLift => {
            let shown = if settings.subtitle_lift == 0 {
                "At the bottom".to_owned()
            } else {
                format!("{}% higher", settings.subtitle_lift)
            };
            value("Subtitle position", "", &shown)
        }
        Setting::TmdbKey => value(
            "TMDB",
            "Your own free key adds cast photos, studios, decades and franchises",
            if settings.tmdb_key.is_empty() { "Add key" } else { "On" },
        ),
        Setting::MdbListKey => value(
            "MDBList",
            "Your own free key adds what critics and other sites say",
            if settings.mdblist_key.is_empty() { "Add key" } else { "On" },
        ),
        Setting::Debrid(service) => value(
            service.name(),
            "Your own account there makes torrents start at once",
            if service.key(settings).is_empty() { "Add key" } else { "On" },
        ),
        Setting::TrackerKey(service) => {
            let detail = match service {
                Tracker::Trakt => "Keeps what you watch. Free key at trakt.tv/oauth/applications",
                Tracker::Simkl => "Keeps what you watch. Free key at simkl.com/settings/developer",
            };
            value(service.name(), detail, "Add key")
        }
        Setting::Tracker(service) => {
            let shown = around.trackers.iter().find(|(known, _)| *known == service).map(|(_, shown)| shown);
            match shown {
                Some(Shown::SignedIn(note)) => value(service.name(), note, "Sync now"),
                Some(Shown::Ended) => {
                    let detail = format!("{} ended the sign-in. What you watched meanwhile waits here", service.name());
                    value(service.name(), &detail, "Sign in")
                }
                _ => value(service.name(), "Keeps what you watch, and brings your watchlist and history", "Sign in"),
            }
        }
        Setting::TrackerOut(service) => {
            let title = format!("Sign out of {}", service.name());
            value(&title, "What came from there stays on this device", "Sign out")
        }
        Setting::BackupSave => value(
            "Save a backup",
            "Your settings, library and history in one file. It holds no sign-ins or keys",
            "Save",
        ),
        Setting::BackupLinks => toggle(
            "Links in the backup",
            "Add-ons and TV playlists too. Links can hold a key, so keep such a file to yourself",
            settings.backup_links,
        ),
        Setting::BackupBring => value("Bring back a backup", "Adds to what is here, and replaces the settings", "Open"),
        Setting::BackupPhone => {
            value("Backup", "Your phone keeps it. Scan the code in Add-ons and choose Backup there", "Open Add-ons")
        }
        Setting::PluginAdd
        | Setting::PluginsOn
        | Setting::PluginsGrouped
        | Setting::Plugin(_)
        | Setting::PluginOn
        | Setting::PluginTry
        | Setting::PluginField(_) => around.plugins.row(setting),
        Setting::Usenet(row) => around.usenet.row(row),
        Setting::Private => toggle("Private viewing", "Nothing you play now is remembered", settings.private),
        Setting::ClearHistory => value(
            "Clear watch history",
            "Removes Continue Watching and episode progress",
            &amount(data.progress.len() + data.marks.len()),
        ),
        Setting::ClearSearches => value("Clear searches", "Forgets what you searched for", &amount(data.recent.len())),
        Setting::ClearPictures => value("Clear saved pictures", "They are loaded again when needed", "Clear"),
        Setting::Version => {
            value("NUVIO MAX", "For Android TV, Linux, Windows and Mac", concat!("Version ", env!("CARGO_PKG_VERSION")))
        }
        Setting::Updates => value("Updates", &around.updates.0, &around.updates.1),
        Setting::TellUpdates => {
            toggle("Tell me about new versions", "Asks the NUVIO MAX website after the start", settings.tell_updates)
        }
        Setting::Source => value("Source code", "Free software under the GPL 3.0, built on Nuvio", "Open page"),
        Setting::Licences => value(
            "Made with",
            "Slint, mpv, FFmpeg, Media3, librqbit, Anime4K and fonts under the Open Font License",
            "",
        ),
    }
}

/// Changes a setting one step. The screen itself does the ones that open or clear something.
pub fn step(setting: Setting, settings: &mut Settings, forward: bool, around: &Around) {
    let flip = |on: &mut bool| *on = !*on;
    match setting {
        Setting::OwnBackground => shade(&mut settings.own_theme.background, BACKGROUNDS, forward),
        Setting::OwnBackgroundEnd => shade(&mut settings.own_theme.background_end, BACKGROUNDS, forward),
        Setting::OwnAccent => shade(&mut settings.own_theme.accent, ACCENTS, forward),
        Setting::OwnAccentAlt => shade(&mut settings.own_theme.accent_alt, ACCENTS, forward),
        Setting::OwnLetters => turn(&mut settings.own_theme.letters, LETTERS.len(), forward),
        Setting::OwnCorners => turn(&mut settings.own_theme.corners, CORNERS.len(), forward),
        Setting::OwnNavigation => turn(&mut settings.own_theme.navigation, NAVIGATION.len(), forward),
        Setting::OwnTop => turn(&mut settings.own_theme.top, TOPS.len(), forward),
        Setting::OwnCovers => turn(&mut settings.own_theme.covers, COVERS.len(), forward),
        Setting::OwnGlass => flip(&mut settings.own_theme.glass),
        Setting::OwnRanks => flip(&mut settings.own_theme.ranks),
        Setting::SyncKeys => flip(&mut settings.sync_keys),
        Setting::BackupLinks => flip(&mut settings.backup_links),
        Setting::AutoPick => flip(&mut settings.auto_pick),
        Setting::TryOthers => flip(&mut settings.try_others),
        Setting::AutoNext => flip(&mut settings.auto_next),
        Setting::StillWatching => flip(&mut settings.still_watching),
        Setting::SuggestFilm => flip(&mut settings.suggest_film),
        Setting::Torrents => flip(&mut settings.torrents),
        Setting::SkipIntros => flip(&mut settings.skip_intros),
        Setting::FindIntros => flip(&mut settings.find_intros),
        Setting::TellUpdates => flip(&mut settings.tell_updates),
        Setting::Resting => flip(&mut settings.resting),
        Setting::ReduceMotion => flip(&mut settings.reduce_motion),
        Setting::Fullscreen => flip(&mut settings.fullscreen),
        Setting::Immersive => flip(&mut settings.immersive),
        Setting::Clock => flip(&mut settings.clock),
        Setting::Rays => flip(&mut settings.rays),
        Setting::Bounce => flip(&mut settings.bounce),
        Setting::Loading => settings.loading = cycle(&Kind::ALL, settings.loading, forward),
        Setting::AppLanguage => {
            let codes: Vec<&str> =
                std::iter::once("").chain(tongues::LANGUAGES.iter().map(|(code, _)| *code)).collect();
            settings.app_language = cycle(&codes, &settings.app_language, forward).to_owned();
        }
        Setting::Zoom => settings.zoom = cycle(ZOOMS, settings.zoom, forward),
        Setting::Ratings => flip(&mut settings.ratings),
        Setting::PersonalRows => flip(&mut settings.personal_rows),
        Setting::RatedPosters => flip(&mut settings.rated_posters),
        Setting::SortBySize => flip(&mut settings.sort_by_size),
        Setting::FitSpeed => flip(&mut settings.fit_speed),
        Setting::HidePoor => flip(&mut settings.hide_poor),
        Setting::EvenVolume => flip(&mut settings.even_volume),
        Setting::NightMode => flip(&mut settings.night_mode),
        Setting::Receiver => flip(&mut settings.receiver),
        Setting::SmoothMotion => crate::motion::step(settings, forward),
        Setting::FinePicture => flip(&mut settings.fine_picture),
        Setting::ScreenColours => flip(&mut settings.screen_colours),
        Setting::PauseScene => flip(&mut settings.pause_scene),
        Setting::RewindSubtitles => flip(&mut settings.rewind_subtitles),
        Setting::Translate => flip(&mut settings.translate),
        Setting::FitSubtitles => flip(&mut settings.fit_subtitles),
        Setting::SubtitleBox => flip(&mut settings.subtitle_box),
        Setting::Private => flip(&mut settings.private),
        Setting::Previews => flip(&mut settings.previews),
        Setting::Moving => settings.moving = Some(!settings.moving.unwrap_or(true)),
        Setting::HomeRow(at) => {
            let Some((key, _)) = around.home_rows.get(at) else { return };
            if settings.hidden_rows.contains(key) {
                settings.hidden_rows.retain(|hidden| hidden != key);
            } else {
                settings.hidden_rows.push(key.clone());
            }
        }
        Setting::Upscaling => settings.upscaling = cycle(&Mode::ALL, settings.upscaling, forward),
        Setting::Sharpness => settings.sharpness = cycle(&Sharpness::ALL, settings.sharpness, forward),
        Setting::MaxQuality => settings.max_quality = cycle(&[0, 1080, 720], settings.max_quality, forward),
        Setting::MaxSize => settings.max_size = cycle(&[0, 2, 5, 10, 20, 40], settings.max_size, forward),
        Setting::Seek => settings.seek = cycle(&[5, 10, 15, 30], settings.seek, forward),
        Setting::WatchedAt => settings.watched_at = cycle(&[80, 85, 90, 95, 99], settings.watched_at, forward),
        Setting::Loudest => settings.loudest = cycle(&[100, 130, 160, 200], settings.loudest, forward),
        Setting::SubtitleSize => settings.subtitle_size = cycle(SUBTITLE_SIZES, settings.subtitle_size, forward),
        Setting::SubtitleLift => settings.subtitle_lift = cycle(SUBTITLE_LIFTS, settings.subtitle_lift, forward),
        Setting::SubtitleColour => {
            let names: Vec<&str> = SUBTITLE_COLOURS.iter().map(|(name, _)| *name).collect();
            settings.subtitle_colour = cycle(&names, &settings.subtitle_colour, forward).to_owned();
        }
        Setting::AudioLanguage => step_language(&mut settings.audio_language, forward),
        Setting::AudioLanguage2 => step_language(&mut settings.audio_language_2, forward),
        Setting::SubtitleLanguage => step_language(&mut settings.subtitle_language, forward),
        Setting::SubtitleLanguage2 => step_language(&mut settings.subtitle_language_2, forward),
        Setting::SubtitleTop => step_language(&mut settings.subtitle_top, forward),
        _ => {}
    }
}

/// Every code of the language that has this one, or just this one.
pub fn codes_of(code: &str) -> &str {
    let has = |codes: &str| codes.split(',').any(|known| known.eq_ignore_ascii_case(code));
    LANGUAGES.iter().find(|(_, codes)| has(codes)).map_or(code, |(_, codes)| codes)
}

/// Both languages' codes, the preferred one first.
pub fn languages(first: &str, second: &str) -> String {
    [first, second].into_iter().filter(|codes| !codes.is_empty()).collect::<Vec<_>>().join(",")
}

/// The next or previous colour of a list.
fn shade(colour: &mut u32, colours: &[(&str, u32)], forward: bool) {
    let all: Vec<u32> = colours.iter().map(|colour| colour.1).collect();
    *colour = cycle(&all, *colour, forward);
}

/// The next or previous place in a list of this length.
fn turn(at: &mut usize, count: usize, forward: bool) {
    *at = (*at + if forward { 1 } else { count - 1 }) % count;
}

/// Whether it is a part of the viewer's own theme.
pub fn is_own_theme(setting: Setting) -> bool {
    use Setting::*;
    matches!(
        setting,
        OwnBackground
            | OwnBackgroundEnd
            | OwnAccent
            | OwnAccentAlt
            | OwnLetters
            | OwnCorners
            | OwnNavigation
            | OwnTop
            | OwnCovers
            | OwnGlass
            | OwnRanks
    )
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
        let around = Around {
            tv: false,
            account: None,
            profile: "",
            sync_note: "",
            friends: "",
            home_rows: &[],
            trackers: &[],
            plugins: &Default::default(),
            usenet: &Default::default(),
            updates: Default::default(),
            screen: "",
            screen_rate: None,
            own_rate: false,
        };
        let step = |setting, settings: &mut Settings, forward| step(setting, settings, forward, &around);
        step(Setting::SubtitleLanguage, &mut settings, false);
        assert_eq!(settings.subtitle_language, "vie,vi");
        step(Setting::SubtitleLanguage, &mut settings, true);
        assert_eq!(settings.subtitle_language, "");
        step(Setting::MaxQuality, &mut settings, true);
        assert_eq!(settings.max_quality, 1080);
        settings.upscaling = Mode::Off;
        step(Setting::Upscaling, &mut settings, false);
        assert_eq!(settings.upscaling, Mode::Maximum);
    }
}
