#![cfg_attr(all(windows, not(debug_assertions)), windows_subsystem = "windows")]

#[cfg(not(target_os = "android"))]
fn main() -> Result<(), slint::PlatformError> {
    use std::env::{args, var_os};
    use std::path::PathBuf;

    #[cfg(all(target_os = "linux", target_env = "gnu"))]
    nuvio_max::share_memory();
    let folder = |name: &str| var_os(name).map(PathBuf::from).filter(|path| path.is_absolute());
    let home = folder(if cfg!(windows) { "USERPROFILE" } else { "HOME" }).unwrap_or_else(std::env::temp_dir);
    let (data, cache) = if let Some(own) = folder("NUVIO_MAX_HOME") {
        (own.clone(), own.join("cache"))
    } else if cfg!(windows) {
        let local = folder("LOCALAPPDATA").unwrap_or_else(|| home.join("AppData/Local"));
        (
            folder("APPDATA").unwrap_or_else(|| home.join("AppData/Roaming")).join("NUVIO MAX"),
            local.join("NUVIO MAX/cache"),
        )
    } else if cfg!(target_os = "macos") {
        (home.join("Library/Application Support/NUVIO MAX"), home.join("Library/Caches/NUVIO MAX"))
    } else {
        (
            folder("XDG_CONFIG_HOME").unwrap_or_else(|| home.join(".config")).join("nuvio-max"),
            folder("XDG_CACHE_HOME").unwrap_or_else(|| home.join(".cache")).join("nuvio-max"),
        )
    };
    let link = args().skip(1).find(|arg| arg.starts_with("http://") || arg.starts_with("https://"));
    // `--tv` is for a computer connected to a TV.
    nuvio_max::run(nuvio_max::Platform { tv: args().any(|arg| arg == "--tv"), data, cache, link })
}

#[cfg(target_os = "android")]
fn main() {}
