//! The keyboard's play and pause keys, and the player the desktop shows in its panel or on its lock screen.
//!
//! Linux asks for this over MPRIS. Windows and macOS have their own, which `souvlaki` speaks.

use crate::app::{App, post};

/// What the desktop shows.
#[derive(Debug, Clone, Default, PartialEq)]
pub struct Now {
    pub title: String,
    /// The episode, or the programme of a channel.
    pub detail: String,
    pub art: String,
    pub paused: bool,
    pub live: bool,
    /// In seconds.
    pub position: f64,
    pub duration: f64,
}

impl Now {
    /// Whether the desktop has to hear about the difference. It counts the seconds itself.
    fn differs(&self, before: &Self) -> bool {
        let jumped = (self.position - before.position).abs() > 5.0;
        jumped || Self { position: before.position, ..self.clone() } != *before
    }
}

#[derive(Debug, Clone, Copy, PartialEq)]
enum Command {
    Play,
    Pause,
    Toggle,
    Next,
    Previous,
    Stop,
    /// Seconds from here.
    By(f64),
    To(f64),
    Raise,
}

fn send(command: Command) {
    post(move |app| app.media_command(command));
}

impl App {
    fn media_command(&mut self, command: Command) {
        if self.playing.is_none() && self.has_music() {
            return self.music_command(command);
        }
        let paused = self.playing.as_ref().map(|playing| playing.state.paused);
        match command {
            Command::Raise => self.raise(),
            Command::Play if paused == Some(true) => self.toggle_pause(),
            Command::Pause if paused == Some(false) => self.toggle_pause(),
            Command::Toggle if paused.is_some() => self.toggle_pause(),
            Command::Next if paused.is_some() => self.play_next(),
            Command::Previous if self.is_live() && paused.is_some() => self.zap(-1),
            Command::Previous => self.seek_to(0.0),
            Command::Stop if paused.is_some() => self.leave_player(),
            Command::By(seconds) => self.seek_by(seconds),
            Command::To(seconds) => self.seek_to(seconds),
            _ => {}
        }
    }

    fn music_command(&mut self, command: Command) {
        match command {
            Command::Raise => self.raise(),
            Command::Play => self.pause_music(false),
            Command::Pause => self.pause_music(true),
            Command::Toggle => self.toggle_music(),
            Command::Next => self.next_song(),
            Command::Previous => self.previous_song(),
            Command::Stop => self.stop_music(),
            Command::By(seconds) => self.seek_music_by(seconds),
            Command::To(seconds) => self.seek_music(seconds),
        }
    }

    /// The song that plays, when no video does.
    fn song_now(&self) -> Option<Now> {
        let song = self.music.queue.now()?;
        let sound = &self.music.sound;
        Some(Now {
            title: song.title.clone(),
            detail: song.artist.clone(),
            art: song.art.clone().unwrap_or_default(),
            paused: sound.paused,
            live: self.on_station(),
            position: sound.state.position,
            duration: sound.state.duration,
        })
    }

    /// The video that plays.
    fn video_now(&self) -> Option<Now> {
        let playing = self.playing.as_ref()?;
        Some(Now {
            title: playing.title.name.clone(),
            detail: playing.subtitle().to_owned(),
            art: playing.title.poster.clone().unwrap_or_default(),
            paused: playing.state.paused,
            live: self.is_live(),
            position: playing.state.position,
            duration: playing.state.duration,
        })
    }

    /// Tells the desktop what plays. Called a few times each second while something does.
    pub fn tell_desktop(&mut self) {
        let Some(now) = self.video_now().or_else(|| self.song_now()) else {
            self.desktop = None;
            return;
        };
        match &mut self.desktop {
            Some(desktop) if !now.differs(&desktop.told) => desktop.told.position = now.position,
            Some(desktop) => desktop.tell(now),
            None => {
                let Some(window) = self.window.upgrade() else { return };
                self.desktop = Some(Desktop::start(&window, &self.runtime, now));
            }
        }
    }
}

/// The app in the desktop's list of players, for as long as something plays.
pub struct Desktop {
    told: Now,
    #[cfg(target_os = "linux")]
    link: tokio::sync::mpsc::UnboundedSender<Now>,
    #[cfg(any(windows, target_os = "macos"))]
    controls: Option<souvlaki::MediaControls>,
}

#[cfg(target_os = "linux")]
mod linux {
    use std::collections::HashMap;

    use tokio::sync::mpsc::UnboundedReceiver;
    use zbus::object_server::SignalEmitter;
    use zbus::zvariant::{ObjectPath, Value};
    use zbus::{connection, interface};

    use super::{Command, Now, send};

    const PLACE: &str = "/org/mpris/MediaPlayer2";

    struct Root;

    #[interface(name = "org.mpris.MediaPlayer2")]
    impl Root {
        fn raise(&self) {
            send(Command::Raise);
        }
        fn quit(&self) {
            send(Command::Stop);
        }
        #[zbus(property)]
        fn can_quit(&self) -> bool {
            true
        }
        #[zbus(property)]
        fn can_raise(&self) -> bool {
            true
        }
        #[zbus(property)]
        fn has_track_list(&self) -> bool {
            false
        }
        #[zbus(property)]
        fn identity(&self) -> &str {
            "NUVIO MAX"
        }
        #[zbus(property)]
        fn desktop_entry(&self) -> &str {
            "nuvio-max"
        }
        #[zbus(property)]
        fn supported_uri_schemes(&self) -> Vec<String> {
            Vec::new()
        }
        #[zbus(property)]
        fn supported_mime_types(&self) -> Vec<String> {
            Vec::new()
        }
    }

    struct Player(Now);

    fn micros(seconds: f64) -> i64 {
        (seconds * 1e6) as i64
    }

    #[interface(name = "org.mpris.MediaPlayer2.Player")]
    impl Player {
        fn next(&self) {
            send(Command::Next);
        }
        fn previous(&self) {
            send(Command::Previous);
        }
        fn pause(&self) {
            send(Command::Pause);
        }
        fn play_pause(&self) {
            send(Command::Toggle);
        }
        fn stop(&self) {
            send(Command::Stop);
        }
        fn play(&self) {
            send(Command::Play);
        }
        fn seek(&self, offset: i64) {
            send(Command::By(offset as f64 / 1e6));
        }
        fn set_position(&self, _track: ObjectPath<'_>, position: i64) {
            send(Command::To(position as f64 / 1e6));
        }
        fn open_uri(&self, _uri: String) {}
        #[zbus(signal)]
        async fn seeked(emitter: &SignalEmitter<'_>, position: i64) -> zbus::Result<()>;
        #[zbus(property)]
        fn playback_status(&self) -> &str {
            if self.0.paused { "Paused" } else { "Playing" }
        }
        #[zbus(property)]
        fn rate(&self) -> f64 {
            1.0
        }
        #[zbus(property)]
        fn minimum_rate(&self) -> f64 {
            1.0
        }
        #[zbus(property)]
        fn maximum_rate(&self) -> f64 {
            1.0
        }
        #[zbus(property)]
        fn volume(&self) -> f64 {
            1.0
        }
        #[zbus(property)]
        fn metadata(&self) -> HashMap<&str, Value<'_>> {
            let track = ObjectPath::from_static_str_unchecked("/com/nuviomax/playing");
            let mut all = HashMap::from([
                ("mpris:trackid", Value::from(track)),
                ("xesam:title", Value::from(self.0.title.as_str())),
            ]);
            if !self.0.detail.is_empty() {
                all.insert("xesam:artist", Value::from(vec![self.0.detail.as_str()]));
            }
            if self.0.art.starts_with("http") {
                all.insert("mpris:artUrl", Value::from(self.0.art.as_str()));
            }
            if self.0.duration > 0.0 && !self.0.live {
                all.insert("mpris:length", Value::from(micros(self.0.duration)));
            }
            all
        }
        #[zbus(property(emits_changed_signal = "false"))]
        fn position(&self) -> i64 {
            micros(self.0.position)
        }
        #[zbus(property)]
        fn can_go_next(&self) -> bool {
            true
        }
        #[zbus(property)]
        fn can_go_previous(&self) -> bool {
            true
        }
        #[zbus(property)]
        fn can_play(&self) -> bool {
            true
        }
        #[zbus(property)]
        fn can_pause(&self) -> bool {
            true
        }
        #[zbus(property)]
        fn can_seek(&self) -> bool {
            !self.0.live
        }
        #[zbus(property(emits_changed_signal = "const"))]
        fn can_control(&self) -> bool {
            true
        }
    }

    /// Stays on the bus until the app stops telling.
    pub async fn serve(first: Now, mut news: UnboundedReceiver<Now>) -> zbus::Result<()> {
        let bus = connection::Builder::session()?
            .name("org.mpris.MediaPlayer2.nuviomax")?
            .serve_at(PLACE, Root)?
            .serve_at(PLACE, Player(first))?
            .build()
            .await?;
        let player = bus.object_server().interface::<_, Player>(PLACE).await?;
        while let Some(now) = news.recv().await {
            let emitter = player.signal_emitter();
            let mut known = player.get_mut().await;
            let before = std::mem::replace(&mut known.0, now);
            if before.paused != known.0.paused {
                known.playback_status_changed(emitter).await?;
            }
            let other = Now { paused: before.paused, position: before.position, ..known.0.clone() };
            if other != before {
                known.metadata_changed(emitter).await?;
                known.can_seek_changed(emitter).await?;
            }
            if (before.position - known.0.position).abs() > 5.0 {
                Player::seeked(emitter, micros(known.0.position)).await?;
            }
        }
        Ok(())
    }
}

#[cfg(target_os = "linux")]
impl Desktop {
    fn start(_window: &crate::MainWindow, runtime: &tokio::runtime::Runtime, now: Now) -> Self {
        let (link, news) = tokio::sync::mpsc::unbounded_channel();
        let first = now.clone();
        runtime.spawn(async move {
            if let Err(error) = linux::serve(first, news).await {
                eprintln!("The desktop's media keys aren't available: {error}");
            }
        });
        Self { told: now, link }
    }

    fn tell(&mut self, now: Now) {
        let _ = self.link.send(now.clone());
        self.told = now;
    }
}

#[cfg(any(windows, target_os = "macos"))]
impl Desktop {
    fn start(window: &crate::MainWindow, _runtime: &tokio::runtime::Runtime, now: Now) -> Self {
        // Windows ties them to a window, and `souvlaki` panics without one.
        let ready = cfg!(target_os = "macos") || handle(window).is_some();
        let controls = ready.then(|| Self::controls(window)).and_then(|controls| {
            controls.inspect_err(|error| eprintln!("The desktop's media keys aren't available: {error:?}")).ok()
        });
        let mut desktop = Self { told: Now::default(), controls };
        desktop.tell(now);
        desktop
    }

    fn controls(window: &crate::MainWindow) -> Result<souvlaki::MediaControls, souvlaki::Error> {
        use souvlaki::{MediaControlEvent as Event, MediaControls, PlatformConfig, SeekDirection};
        let config = PlatformConfig { dbus_name: "nuviomax", display_name: "NUVIO MAX", hwnd: handle(window) };
        let mut controls = MediaControls::new(config)?;
        controls.attach(|event| match event {
            Event::Play => send(Command::Play),
            Event::Pause => send(Command::Pause),
            Event::Toggle => send(Command::Toggle),
            Event::Next => send(Command::Next),
            Event::Previous => send(Command::Previous),
            Event::Stop => send(Command::Stop),
            Event::Raise => send(Command::Raise),
            Event::SetPosition(to) => send(Command::To(to.0.as_secs_f64())),
            Event::Seek(SeekDirection::Forward) => send(Command::By(10.0)),
            Event::Seek(SeekDirection::Backward) => send(Command::By(-10.0)),
            Event::SeekBy(SeekDirection::Forward, by) => send(Command::By(by.as_secs_f64())),
            Event::SeekBy(SeekDirection::Backward, by) => send(Command::By(-by.as_secs_f64())),
            _ => {}
        })?;
        Ok(controls)
    }

    fn tell(&mut self, now: Now) {
        use std::time::Duration;

        use souvlaki::{MediaMetadata, MediaPlayback, MediaPosition};
        if let Some(controls) = &mut self.controls {
            if (&now.title, &now.detail, now.duration) != (&self.told.title, &self.told.detail, self.told.duration) {
                let length = (now.duration > 0.0 && !now.live).then(|| Duration::from_secs_f64(now.duration));
                let _ = controls.set_metadata(MediaMetadata {
                    title: Some(&now.title),
                    artist: Some(&now.detail),
                    cover_url: Some(&now.art).filter(|art| art.starts_with("http")).map(String::as_str),
                    duration: length,
                    ..MediaMetadata::default()
                });
            }
            let progress = Some(MediaPosition(Duration::from_secs_f64(now.position.max(0.0))));
            let _ = controls.set_playback(if now.paused {
                MediaPlayback::Paused { progress }
            } else {
                MediaPlayback::Playing { progress }
            });
        }
        self.told = now;
    }
}

#[cfg(target_os = "macos")]
fn handle(_window: &crate::MainWindow) -> Option<*mut std::ffi::c_void> {
    None
}

#[cfg(windows)]
fn handle(window: &crate::MainWindow) -> Option<*mut std::ffi::c_void> {
    use raw_window_handle::{HasWindowHandle, RawWindowHandle};
    use slint::ComponentHandle;
    let handle = window.window().window_handle();
    match handle.window_handle().ok()?.as_raw() {
        RawWindowHandle::Win32(handle) => Some(handle.hwnd.get() as *mut std::ffi::c_void),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tells_only_what_the_desktop_cannot_know() {
        let before = Now { title: "Halfway".into(), position: 10.0, duration: 100.0, ..Now::default() };
        assert!(!Now { position: 11.0, ..before.clone() }.differs(&before));
        assert!(Now { position: 40.0, ..before.clone() }.differs(&before));
        assert!(Now { paused: true, ..before.clone() }.differs(&before));
    }
}
