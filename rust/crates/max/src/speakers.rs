//! What the speakers or headphones can play, and how surround sound is mixed down to it.

use std::io::{BufRead, BufReader};
use std::process::{Child, Command, Stdio};
use std::sync::mpsc::{Receiver, channel};

/// What sound is mixed down to.
#[derive(Clone, Copy, Debug, Default, PartialEq, Eq)]
pub enum Mix {
    /// The output takes every channel, or isn't known yet.
    #[default]
    None,
    Surround,
    Stereo,
}

impl Mix {
    /// For an output with this many channels.
    pub fn onto(channels: u32) -> Self {
        match channels {
            8.. => Self::None,
            6.. => Self::Surround,
            _ => Self::Stereo,
        }
    }

    /// The filter for it, as mpv's `af`. It knows the channels by name, so it fits every format, and leaves mono and
    /// stereo as they are. The levels are those of ITU-R BS.775, as in `Downmix.kt` on Android: the center and the
    /// surrounds at -3 dB to each side. The subwoofer channel, which FFmpeg's own downmix leaves out, comes along at
    /// -6 dB, so no music is lost. The limiter holds back the moments where the sum would distort.
    pub fn filter(self) -> Option<String> {
        let levels = match self {
            Self::None => return None,
            Self::Surround => "5.1|FL=FL|FR=FR|FC=FC|LFE=LFE|BL=BL+SL+0.7071*BC|BR=BR+SR+0.7071*BC",
            Self::Stereo => {
                "stereo|FL=FL+0.7071*FC+0.5*LFE+0.7071*BL+0.7071*SL+0.5*BC\
                 |FR=FR+0.7071*FC+0.5*LFE+0.7071*BR+0.7071*SR+0.5*BC"
            }
        };
        Some(format!("lavfi=[pan={levels},alimiter=limit=0.98:level=0]"))
    }

    pub fn name(self) -> Option<&'static str> {
        match self {
            Self::None => None,
            Self::Surround => Some("5.1"),
            Self::Stereo => Some("stereo"),
        }
    }
}

/// Tells how many channels the output has, each time another one becomes the default. mpv can't tell on Linux, because
/// PulseAudio and PipeWire take everything and mix it down themselves, without the subwoofer or quieter.
pub struct SoundServer {
    answers: Receiver<Option<u32>>,
    changes: Option<Child>,
}

impl SoundServer {
    pub fn follow() -> Self {
        let (answer, answers) = channel();
        let mut changes = cfg!(target_os = "linux").then(|| pactl(&["subscribe"]).spawn().ok()).flatten();
        let lines = changes.as_mut().and_then(|child| child.stdout.take());
        // A sound server that hangs must not stop the app.
        std::thread::spawn(move || {
            if answer.send(lines.as_ref().and_then(|_| server_channels())).is_err() {
                return;
            }
            for line in lines.into_iter().flat_map(|lines| BufReader::new(lines).lines().map_while(Result::ok)) {
                // Another default output is a change of the server itself.
                if line.contains(" on server ") && answer.send(server_channels()).is_err() {
                    return;
                }
            }
        });
        Self { answers, changes }
    }

    /// The latest answer since the last time. It is `None` inside where only mpv can tell.
    pub fn news(&self) -> Option<Option<u32>> {
        self.answers.try_iter().last()
    }
}

impl Drop for SoundServer {
    fn drop(&mut self) {
        if let Some(mut changes) = self.changes.take() {
            let _ = changes.kill();
            let _ = changes.wait();
        }
    }
}

fn pactl(words: &[&str]) -> Command {
    let mut command = Command::new("pactl");
    command.args(words).env("LC_ALL", "C").stdin(Stdio::null()).stdout(Stdio::piped()).stderr(Stdio::null());
    command
}

fn server_channels() -> Option<u32> {
    let said = |words: &[&str]| {
        let output = pactl(words).output().ok()?;
        output.status.success().then(|| String::from_utf8_lossy(&output.stdout).into_owned())
    };
    channels_of(&said(&["info"])?, &said(&["list", "short", "sinks"])?)
}

/// The channels of the default output, from what `pactl info` and `pactl list short sinks` say.
fn channels_of(info: &str, sinks: &str) -> Option<u32> {
    let default = info.lines().find_map(|line| line.strip_prefix("Default Sink: "))?.trim();
    let sink = sinks.lines().find(|line| line.split('\t').nth(1) == Some(default))?;
    sink.split_whitespace().find_map(|word| word.strip_suffix("ch")?.parse().ok())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_default_output_is_read() {
        let info =
            "Server Name: PulseAudio (on PipeWire 1.0.5)\nDefault Sink: alsa_output.usb.2ch\nDefault Source: x\n";
        let sinks = "57\talsa_output.hdmi\tPipeWire\ts32le 8ch 48000Hz\tSUSPENDED\n\
                     58\talsa_output.usb.2ch\tPipeWire\ts16le 2ch 48000Hz\tRUNNING\n";
        assert_eq!(channels_of(info, sinks), Some(2));
        assert_eq!(channels_of("Default Sink: gone", sinks), None);
        assert_eq!(channels_of("", ""), None);
    }

    #[test]
    fn each_output_gets_what_it_can_play() {
        assert_eq!([1, 2, 4, 6, 7, 8].map(Mix::onto), {
            use Mix::{None, Stereo, Surround};
            [Stereo, Stereo, Stereo, Surround, Surround, None]
        });
        assert_eq!(Mix::None.filter(), None);
    }
}
