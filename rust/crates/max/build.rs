use std::io::Write;

/// Packs the words of all languages into one file.
fn pack_languages() -> std::io::Result<()> {
    println!("cargo::rerun-if-changed=lang");
    let out = std::path::PathBuf::from(std::env::var("OUT_DIR").expect("Cargo sets it")).join("lang.gz");
    let mut pack = flate2::write::GzEncoder::new(std::fs::File::create(out)?, flate2::Compression::best());
    let mut files: Vec<_> = std::fs::read_dir("lang")?.collect::<Result<_, _>>()?;
    files.sort_by_key(std::fs::DirEntry::file_name);
    for file in files.iter().map(std::fs::DirEntry::path) {
        writeln!(pack, "#{}\t", file.file_stem().unwrap_or_default().to_string_lossy())?;
        pack.write_all(&std::fs::read(file)?)?;
    }
    pack.finish()?.flush()
}

fn main() {
    pack_languages().expect("the languages can be packed");
    slint_build::compile("ui/main.slint").expect("the screens don't compile");
    let target = |name: &str| std::env::var(format!("CARGO_CFG_TARGET_{name}")).unwrap_or_default();
    if target("OS") == "linux" && target("ARCH") == "x86_64" && std::env::var("PROFILE").as_deref() == Ok("release") {
        // Equal functions are kept once, and the start-up table is packed. Both only save space.
        for part in ["--icf=all", "-z,pack-relative-relocs"] {
            println!("cargo::rustc-link-arg-bins=-Wl,{part}");
        }
    }
    if target("OS") == "windows" {
        let mut resource = winresource::WindowsResource::new();
        resource.set_icon("pack/icons/icon.ico").set("ProductName", "NUVIO MAX").set("FileDescription", "NUVIO MAX");
        resource.compile().expect("the icon can be added");
        // llama.cpp asks the registry for the processor's name.
        println!("cargo::rustc-link-arg=-ladvapi32");
    }
}
