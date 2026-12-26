//! llama.cpp asks macOS for its version through a function of Apple's own compiler library, which Rust doesn't link.

use std::process::Command;

fn main() {
    println!("cargo:rerun-if-changed=build.rs");
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() != Ok("macos") {
        return;
    }
    let output = Command::new("clang").arg("--print-runtime-dir").output().expect("clang should run");
    let folder = String::from_utf8(output.stdout).expect("clang should name a folder");
    println!("cargo:rustc-link-search=native={}", folder.trim());
    println!("cargo:rustc-link-lib=clang_rt.osx");
}
