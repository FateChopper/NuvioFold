//! What the screen with the window can show, so that films and the app's own colours suit it.
//!
//! macOS and Wayland desktops turn everything a window draws into the screen's own colours. X11 and most
//! Windows computers don't: there a screen with wide colour shows everything too strong, unless the app
//! turns the colours itself. `tint.rs` does that for the app and mpv for the film.

#[cfg(not(target_os = "android"))]
use crate::Screen;
use crate::app::App;

/// How many colours a screen can show. A screen counts as the one its own range is closest to.
#[cfg_attr(target_os = "android", allow(dead_code))]
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub enum Range {
    /// What nearly all pictures, and films without HDR, are made for.
    #[default]
    Standard,
    P3,
    Adobe,
    Rec2020,
}

/// Kinds of HDR the screen takes.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct Hdr {
    pub hdr: bool,
    pub dolby_vision: bool,
}

#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct Colours {
    pub range: Range,
    /// The system turns what the window draws into the screen's colours.
    pub managed: bool,
    pub hdr: Hdr,
}

impl Colours {
    /// The colours that the window's own pixels have to be in. Where the system turns them, only a film has use
    /// for more than the standard ones.
    #[cfg(not(target_os = "android"))]
    fn drawn_in(self, playing: bool) -> Range {
        if self.managed && !playing { Range::Standard } else { self.range }
    }

    /// For the settings, below "Screen colours".
    pub fn describe(self, tv: bool) -> &'static str {
        match (self.hdr, self.range) {
            (Hdr { hdr: true, dolby_vision: true }, _) => {
                "This screen shows HDR and Dolby Vision, so streams with them come first"
            }
            (Hdr { hdr: true, .. }, _) => "This screen shows HDR, so streams with it come first",
            (Hdr { dolby_vision: true, .. }, _) => "This screen shows Dolby Vision, so streams with it come first",
            _ if tv => "This TV shows no HDR, so streams made without it come first",
            (_, Range::Standard) => "Your screen shows standard colours. Films and the app are matched to it",
            (_, Range::P3) => "Your screen shows wide colour (P3). Films and the app are matched to it",
            (_, Range::Adobe) => "Your screen shows wide colour (Adobe RGB). Films and the app are matched to it",
            (_, Range::Rec2020) => "Your screen shows wide colour (Rec. 2020). Films and the app are matched to it",
        }
    }
}

impl App {
    #[cfg(target_os = "android")]
    pub fn screen_colours(&self) -> Colours {
        let kinds = crate::android::hdr_kinds();
        Colours { hdr: Hdr { hdr: kinds & 1 != 0, dolby_vision: kinds & 2 != 0 }, ..Colours::default() }
    }

    #[cfg(not(target_os = "android"))]
    pub fn screen_colours(&self) -> Colours {
        self.screen_watch.colours
    }

    /// The HDR to prefer when streams are otherwise equal. `None` when the viewer doesn't want that.
    pub fn wanted_hdr(&self) -> Option<Hdr> {
        self.store.data.settings.screen_colours.then(|| self.screen_colours().hdr)
    }

    /// Call before each frame. Returns the colours that the app's own part of the frame has to be turned into.
    #[cfg(not(target_os = "android"))]
    pub fn suit_screen(&mut self, window: &slint::winit_030::winit::window::Window) -> Range {
        self.screen_watch.look(window);
        let on = self.store.data.settings.screen_colours;
        let colours = self.screen_watch.colours;
        let playing = self.screen == Screen::Player;
        let range = if on { colours.drawn_in(playing) } else { Range::Standard };
        #[cfg(target_os = "macos")]
        self.screen_watch.tell(window, on.then_some(range));
        if let Some(player) = &self.player {
            player.draw_in(range);
        }
        // mpv turns the film's colours itself, and better, as it knows all the colours the film has.
        if playing || colours.managed { Range::Standard } else { range }
    }
}

#[cfg(not(target_os = "android"))]
pub use desktop::{Watch, matrix};

#[cfg(not(target_os = "android"))]
mod desktop {
    use std::time::{Duration, Instant};

    use slint::winit_030::winit::monitor::MonitorHandle;
    use slint::winit_030::winit::window::Window;

    use super::{Colours, Range};

    /// Red, green, blue and white, as x and y.
    type Corners = [[f64; 2]; 4];

    const D65: [f64; 2] = [0.3127, 0.3290];
    const EVERY: Duration = Duration::from_secs(2);

    impl Range {
        const ALL: [Self; 4] = [Self::Standard, Self::P3, Self::Adobe, Self::Rec2020];

        fn corners(self) -> Corners {
            match self {
                Self::Standard => [[0.640, 0.330], [0.300, 0.600], [0.150, 0.060], D65],
                Self::P3 => [[0.680, 0.320], [0.265, 0.690], [0.150, 0.060], D65],
                Self::Adobe => [[0.640, 0.330], [0.210, 0.710], [0.150, 0.060], D65],
                Self::Rec2020 => [[0.708, 0.292], [0.170, 0.797], [0.131, 0.046], D65],
            }
        }

        /// mpv's name for it. `None` leaves the choice to mpv, which is right for standard screens.
        pub fn in_mpv(self) -> Option<&'static str> {
            match self {
                Self::Standard => None,
                Self::P3 => Some("display-p3"),
                Self::Adobe => Some("adobe"),
                Self::Rec2020 => Some("bt.2020"),
            }
        }

        fn closest(found: [[f64; 2]; 3], corners: impl Fn(Self) -> [[f64; 2]; 3]) -> Self {
            let far = |range: &Self| {
                let pairs = found.iter().flatten().zip(corners(*range).into_iter().flatten().collect::<Vec<_>>());
                pairs.map(|(a, b)| (a - b).powi(2)).sum::<f64>()
            };
            Self::ALL.into_iter().min_by(|a, b| far(a).total_cmp(&far(b))).unwrap_or_default()
        }
    }

    /// Looks again when the window goes to another screen.
    #[derive(Default)]
    pub struct Watch {
        looked: Option<Instant>,
        monitor: Option<MonitorHandle>,
        pub colours: Colours,
        /// What macOS was told last.
        #[cfg(target_os = "macos")]
        told: Option<Range>,
    }

    impl Watch {
        #[cfg(target_os = "macos")]
        pub fn tell(&mut self, window: &Window, range: Option<Range>) {
            if self.told != range {
                self.told = range;
                super::system::draw_in(window, range);
            }
        }

        pub fn look(&mut self, window: &Window) {
            if self.looked.is_some_and(|looked| looked.elapsed() < EVERY) {
                return;
            }
            self.looked = Some(Instant::now());
            let monitor = window.current_monitor();
            if let Some(found) = &monitor
                && monitor != self.monitor
            {
                self.colours = super::system::colours(window, found);
                self.monitor = monitor;
            }
        }
    }

    /// Turns linear standard colours into linear ones of `range`, row by row.
    pub fn matrix(range: Range) -> [f32; 9] {
        let turned = multiply(invert(to_xyz(range.corners())), to_xyz(Range::Standard.corners()));
        let mut rows = [0.0; 9];
        for (at, value) in turned.into_iter().flatten().enumerate() {
            rows[at] = value as f32;
        }
        rows
    }

    type Matrix = [[f64; 3]; 3];

    fn to_xyz(corners: Corners) -> Matrix {
        let [red, green, blue, white] = corners.map(|[x, y]| [x / y, 1.0, (1.0 - x - y) / y]);
        let columns: Matrix = std::array::from_fn(|row| [red[row], green[row], blue[row]]);
        let inverse = invert(columns);
        let light: [f64; 3] = std::array::from_fn(|row| (0..3).map(|at| inverse[row][at] * white[at]).sum());
        columns.map(|row| std::array::from_fn(|at| row[at] * light[at]))
    }

    fn multiply(a: Matrix, b: Matrix) -> Matrix {
        std::array::from_fn(|row| std::array::from_fn(|column| (0..3).map(|at| a[row][at] * b[at][column]).sum()))
    }

    fn invert(m: Matrix) -> Matrix {
        let minor = |row: usize, column: usize| {
            let ([r0, r1], [c0, c1]) = ([(row + 1) % 3, (row + 2) % 3], [(column + 1) % 3, (column + 2) % 3]);
            m[r0][c0] * m[r1][c1] - m[r0][c1] * m[r1][c0]
        };
        let size: f64 = (0..3).map(|column| m[0][column] * minor(0, column)).sum();
        std::array::from_fn(|row| std::array::from_fn(|column| minor(column, row) / size))
    }

    /// Reads a colour profile, which has its colours as they look under the light of paper (D50).
    #[cfg_attr(target_os = "macos", allow(dead_code))]
    pub fn from_profile(profile: &[u8]) -> Option<Range> {
        let number = |at: usize| Some(u32::from_be_bytes(profile.get(at..at + 4)?.try_into().ok()?));
        if profile.get(36..40)? != b"acsp" || profile.get(16..20)? != b"RGB " {
            return None;
        }
        let corner = |name: &[u8; 4]| {
            let entries = (0..number(128)?.min(200) as usize).map(|at| 132 + at * 12);
            let entry = entries.into_iter().find(|at| profile.get(*at..at + 4) == Some(name))?;
            let start = number(entry + 4)? as usize;
            let part = |at: usize| Some(f64::from(number(start.checked_add(8 + at * 4)?)?.cast_signed()) / 65536.0);
            let (x, y, z) = (part(0)?, part(1)?, part(2)?);
            (x + y + z > 0.01).then_some([x / (x + y + z), y / (x + y + z)])
        };
        let found = [corner(b"rXYZ")?, corner(b"gXYZ")?, corner(b"bXYZ")?];
        Some(Range::closest(found, |range| {
            // As the profiles of these ranges have them.
            match range {
                Range::Standard => [[0.6484, 0.3309], [0.3212, 0.5979], [0.1559, 0.0660]],
                Range::P3 => [[0.6820, 0.3194], [0.2846, 0.6746], [0.1559, 0.0661]],
                Range::Adobe => [[0.6484, 0.3309], [0.2302, 0.7016], [0.1559, 0.0660]],
                Range::Rec2020 => [[0.7084, 0.2935], [0.1902, 0.7754], [0.1293, 0.0471]],
            }
        }))
    }

    /// Reads what a screen says about itself (EDID).
    #[cfg_attr(target_os = "macos", allow(dead_code))]
    pub fn from_edid(edid: &[u8]) -> Option<Range> {
        let edid = edid.get(..128)?;
        if edid[..8] != [0, 255, 255, 255, 255, 255, 255, 0]
            || edid.iter().fold(0, |sum: u8, b| sum.wrapping_add(*b)) != 0
        {
            return None;
        }
        const STANDARD: u8 = 1 << 2;
        if edid[24] & STANDARD != 0 {
            return Some(Range::Standard);
        }
        // Ten bits each: the upper eight stand alone, the lower two share two bytes.
        let part = |high: usize, low: u8| f64::from(u16::from(edid[high]) << 2 | u16::from(low & 3)) / 1024.0;
        let (low, more) = (edid[25], edid[26]);
        let found = [
            [part(27, low >> 6), part(28, low >> 4)],
            [part(29, low >> 2), part(30, low)],
            [part(31, more >> 6), part(32, more >> 4)],
        ];
        // Some screens leave this empty or fill in nonsense.
        let [red, green, blue] = found;
        let sane = (0.55..0.75).contains(&red[0])
            && (0.25..0.38).contains(&red[1])
            && (0.10..0.40).contains(&green[0])
            && (0.50..0.85).contains(&green[1])
            && (0.10..0.20).contains(&blue[0])
            && (0.01..0.15).contains(&blue[1]);
        sane.then(|| {
            Range::closest(found, |range| {
                let [red, green, blue, _] = range.corners();
                [red, green, blue]
            })
        })
    }

    #[cfg(test)]
    mod tests {
        use super::*;

        fn edid(corners: [[f64; 2]; 3], features: u8) -> Vec<u8> {
            let mut edid = vec![0; 128];
            edid[1..7].fill(255);
            edid[24] = features;
            let parts: Vec<u16> = corners.iter().flatten().map(|part| (part * 1024.0).round() as u16).collect();
            for (at, part) in parts.iter().enumerate() {
                edid[27 + at] = (part >> 2) as u8;
                edid[25 + at / 4] |= ((part & 3) as u8) << (6 - at % 4 * 2);
            }
            edid[127] = edid.iter().fold(0, |sum: u8, b| sum.wrapping_sub(*b));
            edid
        }

        #[test]
        fn reads_what_a_screen_says() {
            for range in Range::ALL {
                let [red, green, blue, _] = range.corners();
                assert_eq!(from_edid(&edid([red, green, blue], 0)), Some(range));
            }
            // An ordinary laptop, one with a P3 panel, and the same one set to standard colours.
            assert_eq!(from_edid(&edid([[0.64, 0.35], [0.33, 0.60], [0.15, 0.07]], 0)), Some(Range::Standard));
            let wide = [[0.678, 0.313], [0.270, 0.670], [0.147, 0.057]];
            assert_eq!(from_edid(&edid(wide, 0)), Some(Range::P3));
            assert_eq!(from_edid(&edid(wide, 4)), Some(Range::Standard));
            assert_eq!(from_edid(&edid([[0.0; 2]; 3], 0)), None);
            let mut broken = edid(wide, 0);
            broken[40] ^= 1;
            assert_eq!(from_edid(&broken), None);
            assert_eq!(from_edid(&[]), None);
        }

        fn profile(corners: [[f64; 3]; 3]) -> Vec<u8> {
            let mut profile = vec![0; 132];
            profile[16..20].copy_from_slice(b"RGB ");
            profile[36..40].copy_from_slice(b"acsp");
            profile[131] = 3;
            for (at, name) in [b"rXYZ", b"gXYZ", b"bXYZ"].into_iter().enumerate() {
                profile.extend(name);
                profile.extend((132 + 36 + at as u32 * 20).to_be_bytes());
                profile.extend(20u32.to_be_bytes());
            }
            for corner in corners {
                profile.extend(b"XYZ \0\0\0\0");
                for part in corner {
                    profile.extend(((part * 65536.0).round() as i32).to_be_bytes());
                }
            }
            profile
        }

        #[test]
        fn reads_colour_profiles() {
            let standard = [[0.4361, 0.2225, 0.0139], [0.3851, 0.7169, 0.0971], [0.1431, 0.0606, 0.7141]];
            let p3 = [[0.5151, 0.2412, -0.0011], [0.2920, 0.6922, 0.0419], [0.1571, 0.0666, 0.7841]];
            let adobe = [[0.6097, 0.3111, 0.0195], [0.2053, 0.6257, 0.0609], [0.1492, 0.0632, 0.7446]];
            let wide = [[0.6735, 0.2790, -0.0019], [0.1657, 0.6753, 0.0299], [0.1251, 0.0456, 0.7969]];
            assert_eq!(from_profile(&profile(standard)), Some(Range::Standard));
            assert_eq!(from_profile(&profile(p3)), Some(Range::P3));
            assert_eq!(from_profile(&profile(adobe)), Some(Range::Adobe));
            assert_eq!(from_profile(&profile(wide)), Some(Range::Rec2020));
            assert_eq!(from_profile(&profile(p3)[..170]), None);
            assert_eq!(from_profile(b"not a profile"), None);
        }

        #[test]
        fn grey_stays_grey_and_red_gets_milder() {
            for range in Range::ALL {
                for row in matrix(range).chunks(3) {
                    assert!((row.iter().sum::<f32>() - 1.0).abs() < 1e-4);
                }
            }
            let p3 = matrix(Range::P3);
            for (found, known) in p3.iter().zip([0.8225, 0.1774, 0.0, 0.0332, 0.9669, 0.0, 0.0171, 0.0724, 0.9108]) {
                assert!((found - known).abs() < 5e-4, "{p3:?}");
            }
        }
    }
}

#[cfg(all(unix, not(any(target_os = "macos", target_os = "android"))))]
mod system {
    use slint::winit_030::winit::monitor::MonitorHandle;
    use slint::winit_030::winit::platform::x11::MonitorHandleExtX11;
    use slint::winit_030::winit::window::Window;
    use x11rb::connection::Connection;
    use x11rb::protocol::randr::ConnectionExt as _;
    use x11rb::protocol::xproto::{AtomEnum, ConnectionExt as _};

    use super::desktop::{from_edid, from_profile};
    use super::{Colours, Range};

    pub fn colours(_window: &Window, monitor: &MonitorHandle) -> Colours {
        // Under Wayland the desktop knows the screen and turns the colours, for old X11 windows too.
        if std::env::var_os("WAYLAND_DISPLAY").is_some() {
            return Colours { managed: true, ..Colours::default() };
        }
        let range = ask(monitor.native_id()).ok().flatten().unwrap_or_default();
        Colours { range, ..Colours::default() }
    }

    /// The profile the desktop set for this screen, or else what the screen says about itself.
    fn ask(crtc: u32) -> Result<Option<Range>, Box<dyn std::error::Error>> {
        const MOST: u32 = 4 << 20;
        let (x11, at) = x11rb::connect(None)?;
        let root = x11.setup().roots[at].root;
        let monitors = x11.randr_get_monitors(root, true)?.reply()?.monitors;
        let mut found = None;
        for (index, monitor) in monitors.iter().enumerate() {
            for output in &monitor.outputs {
                if x11.randr_get_output_info(*output, 0)?.reply()?.crtc == crtc {
                    found = Some((index, *output));
                }
            }
        }
        let Some((index, output)) = found else { return Ok(None) };
        let name = if index == 0 { "_ICC_PROFILE".to_owned() } else { format!("_ICC_PROFILE_{index}") };
        let atom =
            |name: &str| Ok::<_, Box<dyn std::error::Error>>(x11.intern_atom(true, name.as_bytes())?.reply()?.atom);
        let profile = atom(&name)?;
        if profile != 0 {
            let profile = x11.get_property(false, root, profile, AtomEnum::ANY, 0, MOST / 4)?.reply()?;
            if let Some(range) = from_profile(&profile.value) {
                return Ok(Some(range));
            }
        }
        let edid = atom("EDID")?;
        if edid == 0 {
            return Ok(None);
        }
        let edid = x11.randr_get_output_property(output, edid, AtomEnum::ANY, 0, 32, false, false)?.reply()?;
        Ok(from_edid(&edid.data))
    }
}

#[cfg(target_os = "macos")]
mod system {
    use objc2::runtime::AnyObject;
    use objc2::{class, msg_send};
    use raw_window_handle::{HasWindowHandle, RawWindowHandle};
    use slint::winit_030::winit::monitor::MonitorHandle;
    use slint::winit_030::winit::window::Window;

    use super::{Colours, Range};

    pub fn colours(window: &Window, _monitor: &MonitorHandle) -> Colours {
        const P3: isize = 2;
        let Some(window) = handle(window) else { return Colours { managed: true, ..Colours::default() } };
        // SAFETY: the window lives while it is asked, and this runs on the main thread.
        let wide = unsafe {
            let screen: *mut AnyObject = msg_send![window, screen];
            !screen.is_null() && msg_send![screen, canRepresentDisplayGamut: P3]
        };
        Colours { range: if wide { Range::P3 } else { Range::Standard }, managed: true, ..Colours::default() }
    }

    /// Tells macOS which colours the window draws. Without this it takes them for the screen's own.
    pub fn draw_in(window: &Window, range: Option<Range>) {
        let Some(window) = handle(window) else { return };
        // SAFETY: as above. macOS keeps the colour space for as long as the window needs it.
        unsafe {
            let space: *mut AnyObject = match range {
                Some(Range::Standard) => msg_send![class!(NSColorSpace), sRGBColorSpace],
                Some(_) => msg_send![class!(NSColorSpace), displayP3ColorSpace],
                None => std::ptr::null_mut(),
            };
            let _: () = msg_send![window, setColorSpace: space];
        }
    }

    fn handle(window: &Window) -> Option<*mut AnyObject> {
        let RawWindowHandle::AppKit(handle) = window.window_handle().ok()?.as_raw() else { return None };
        // SAFETY: winit's view lives as long as its window.
        let window: *mut AnyObject = unsafe { msg_send![handle.ns_view.as_ptr().cast::<AnyObject>(), window] };
        (!window.is_null()).then_some(window)
    }
}

#[cfg(windows)]
mod system {
    use std::os::windows::ffi::OsStringExt;
    use std::ptr::{null, null_mut};

    use slint::winit_030::winit::monitor::MonitorHandle;
    use slint::winit_030::winit::platform::windows::MonitorHandleExtWindows;
    use slint::winit_030::winit::window::Window;
    use windows_sys::Win32::Devices::Display::{
        DISPLAYCONFIG_DEVICE_INFO_GET_ADVANCED_COLOR_INFO, DISPLAYCONFIG_DEVICE_INFO_GET_SOURCE_NAME,
        DISPLAYCONFIG_DEVICE_INFO_HEADER, DISPLAYCONFIG_GET_ADVANCED_COLOR_INFO, DISPLAYCONFIG_MODE_INFO,
        DISPLAYCONFIG_PATH_INFO, DISPLAYCONFIG_SOURCE_DEVICE_NAME, DisplayConfigGetDeviceInfo,
        GetDisplayConfigBufferSizes, QDC_ONLY_ACTIVE_PATHS, QueryDisplayConfig,
    };
    use windows_sys::Win32::Graphics::Gdi::{CreateDCW, DISPLAY_DEVICEW, DeleteDC, EnumDisplayDevicesW};
    use windows_sys::Win32::System::Registry::{HKEY_LOCAL_MACHINE, RRF_RT_REG_BINARY, RegGetValueW};
    use windows_sys::Win32::UI::ColorSystem::GetICMProfileW;

    use super::Colours;
    use super::desktop::{from_edid, from_profile};

    pub fn colours(_window: &Window, monitor: &MonitorHandle) -> Colours {
        // Such as "\\.\DISPLAY1".
        let name = wide(&monitor.native_id());
        if is_managed(&name) {
            return Colours { managed: true, ..Colours::default() };
        }
        let range = profile(&name).as_deref().and_then(from_profile);
        let range = range.or_else(|| edid(&name).as_deref().and_then(from_edid));
        Colours { range: range.unwrap_or_default(), ..Colours::default() }
    }

    fn wide(text: &str) -> Vec<u16> {
        text.encode_utf16().chain([0]).collect()
    }

    fn until_zero(text: &[u16]) -> &[u16] {
        text.split(|unit| *unit == 0).next().unwrap_or_default()
    }

    /// Whether Windows turns the colours itself, as it does with HDR and with automatic colour management.
    fn is_managed(name: &[u16]) -> bool {
        const TURNED_ON: u32 = 2;
        let (mut paths, mut modes) = (0, 0);
        // SAFETY: Windows fills in no more than the counts and sizes it is given.
        unsafe {
            if GetDisplayConfigBufferSizes(QDC_ONLY_ACTIVE_PATHS, &mut paths, &mut modes) != 0 {
                return false;
            }
            let mut path = vec![std::mem::zeroed::<DISPLAYCONFIG_PATH_INFO>(); paths as usize];
            let mut mode = vec![std::mem::zeroed::<DISPLAYCONFIG_MODE_INFO>(); modes as usize];
            let (path_at, mode_at) = (path.as_mut_ptr(), mode.as_mut_ptr());
            if QueryDisplayConfig(QDC_ONLY_ACTIVE_PATHS, &mut paths, path_at, &mut modes, mode_at, null_mut()) != 0 {
                return false;
            }
            path.truncate(paths as usize);
            path.iter().any(|path| {
                let mut source = DISPLAYCONFIG_SOURCE_DEVICE_NAME {
                    header: DISPLAYCONFIG_DEVICE_INFO_HEADER {
                        r#type: DISPLAYCONFIG_DEVICE_INFO_GET_SOURCE_NAME,
                        size: size_of::<DISPLAYCONFIG_SOURCE_DEVICE_NAME>() as u32,
                        adapterId: path.sourceInfo.adapterId,
                        id: path.sourceInfo.id,
                    },
                    ..std::mem::zeroed()
                };
                let mut colour = DISPLAYCONFIG_GET_ADVANCED_COLOR_INFO {
                    header: DISPLAYCONFIG_DEVICE_INFO_HEADER {
                        r#type: DISPLAYCONFIG_DEVICE_INFO_GET_ADVANCED_COLOR_INFO,
                        size: size_of::<DISPLAYCONFIG_GET_ADVANCED_COLOR_INFO>() as u32,
                        adapterId: path.targetInfo.adapterId,
                        id: path.targetInfo.id,
                    },
                    ..std::mem::zeroed()
                };
                DisplayConfigGetDeviceInfo(&mut source.header) == 0
                    && until_zero(&source.viewGdiDeviceName) == until_zero(name)
                    && DisplayConfigGetDeviceInfo(&mut colour.header) == 0
                    && colour.Anonymous.value & TURNED_ON != 0
            })
        }
    }

    /// The screen's colour profile, unless Windows only has the one it uses for every screen.
    fn profile(name: &[u16]) -> Option<Vec<u8>> {
        let mut path = [0; 1024];
        let mut length = path.len() as u32;
        // SAFETY: the name ends with a zero, and Windows writes no more than `length`.
        let found = unsafe {
            let screen = CreateDCW(name.as_ptr(), name.as_ptr(), null(), null());
            if screen.is_null() {
                return None;
            }
            let found = GetICMProfileW(screen, &mut length, path.as_mut_ptr());
            DeleteDC(screen);
            found
        };
        let path = std::path::PathBuf::from(std::ffi::OsString::from_wide(until_zero(&path)));
        let usual = path.file_name()?.eq_ignore_ascii_case("sRGB Color Space Profile.icm");
        (found != 0 && !usual).then(|| std::fs::read(path).ok()).flatten()
    }

    fn edid(name: &[u16]) -> Option<Vec<u8>> {
        const AS_INTERFACE: u32 = 1;
        // SAFETY: plain data, whose size Windows is told. The strings end with a zero.
        unsafe {
            let mut device: DISPLAY_DEVICEW = std::mem::zeroed();
            device.cb = size_of::<DISPLAY_DEVICEW>() as u32;
            if EnumDisplayDevicesW(name.as_ptr(), 0, &mut device, AS_INTERFACE) == 0 {
                return None;
            }
            // Such as "\\?\DISPLAY#GSM5B7F#5&1a2b&0&UID4352#{...}".
            let id = String::from_utf16_lossy(until_zero(&device.DeviceID));
            let mut parts = id.split('#').skip(1);
            let place =
                format!(r"SYSTEM\CurrentControlSet\Enum\DISPLAY\{}\{}\Device Parameters", parts.next()?, parts.next()?);
            let mut edid = vec![0; 1024];
            let mut length = edid.len() as u32;
            let (place, value) = (wide(&place), wide("EDID"));
            let answer = RegGetValueW(
                HKEY_LOCAL_MACHINE,
                place.as_ptr(),
                value.as_ptr(),
                RRF_RT_REG_BINARY,
                null_mut(),
                edid.as_mut_ptr().cast(),
                &mut length,
            );
            edid.truncate(length as usize);
            (answer == 0).then_some(edid)
        }
    }
}
