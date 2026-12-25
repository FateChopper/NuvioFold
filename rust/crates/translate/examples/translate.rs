//! Translates each line of the standard input, with the files in a folder: `cargo run --example translate -- FOLDER`.

use std::io::BufRead;
use std::path::Path;
use std::time::Instant;

use nuvio_translate::Translator;

fn main() -> anyhow::Result<()> {
    let folder = std::env::args().nth(1).unwrap_or_default();
    let find = |start: &str| {
        let mut files = std::fs::read_dir(Path::new(&folder)).into_iter().flatten().flatten();
        files
            .find(|file| file.file_name().to_string_lossy().starts_with(start))
            .and_then(|file| std::fs::read(file.path()).ok())
    };
    let (source, target) = (find("vocab").or_else(|| find("srcvocab")).unwrap_or_default(), find("trgvocab"));
    let start = Instant::now();
    let translator =
        Translator::read(&find("model").unwrap_or_default(), find("lex").as_deref(), &source, target.as_deref())?;
    eprintln!("Read in {:.0?}", start.elapsed());
    let start = Instant::now();
    let lines = std::io::stdin().lock().lines().collect::<Result<Vec<_>, _>>()?;
    let together = std::env::args().nth(2).and_then(|count| count.parse().ok()).unwrap_or(16);
    for lines in lines.chunks(together) {
        let lines: Vec<_> = lines.iter().map(String::as_str).collect();
        translator.translate(&lines).iter().for_each(|line| println!("{line}"));
    }
    eprintln!("Translated in {:.2?}", start.elapsed());
    Ok(())
}
