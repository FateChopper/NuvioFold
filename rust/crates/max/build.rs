fn main() {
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
    }
}
