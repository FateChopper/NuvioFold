//! Translates a subtitle file: `cargo run --release --example subtitle -- en el film.srt`. The models are looked for
//! in the folder `NUVIO_MODELS`, by the last part of their path, and downloaded there with curl when they are missing.

use std::io::Read;
use std::path::PathBuf;
use std::time::Instant;

use anyhow::{Context, Result, ensure};
use nuvio_translate::languages::{BASE, File, Language, route};
use nuvio_translate::{Chain, captions};

fn contents(file: &File) -> Result<Vec<u8>> {
    let folder = PathBuf::from(std::env::var_os("NUVIO_MODELS").context("Set NUVIO_MODELS to a folder")?);
    let path = folder.join(file.path.rsplit('/').next().unwrap_or_default());
    if !path.exists() {
        let url = format!("{BASE}/{}", file.path);
        ensure!(std::process::Command::new("curl").args(["-sSfo"]).arg(&path).arg(url).status()?.success());
    }
    let mut contents = Vec::new();
    let mut unpack =
        std::process::Command::new("gzip").arg("-dc").arg(path).stdout(std::process::Stdio::piped()).spawn()?;
    unpack.stdout.take().context("gzip says nothing")?.read_to_end(&mut contents)?;
    ensure!(unpack.wait()?.success(), "The file is damaged");
    Ok(contents)
}

fn main() -> Result<()> {
    let arguments: Vec<String> = std::env::args().skip(1).collect();
    let [from, to, file] = arguments.as_slice() else { anyhow::bail!("Usage: subtitle FROM TO FILE") };
    let language = |code: &str| Language::find(code).with_context(|| format!("{code} isn't covered"));
    let (from, to) = (language(from)?, language(to)?);
    let chain = Chain::read(&route(from, to).context("There is no way")?, to, contents)?;
    let cues = captions::read(&std::fs::read_to_string(file)?);
    let start = Instant::now();
    let threads = std::thread::available_parallelism().map_or(1, usize::from);
    let texts = chain.translate(&cues, threads);
    eprintln!("{} captions in {:.1?} on {threads} threads", cues.len(), start.elapsed());
    print!("{}", captions::write(cues.iter().zip(texts.iter().map(String::as_str))));
    Ok(())
}
