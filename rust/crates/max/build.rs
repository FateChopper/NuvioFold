fn main() {
    slint_build::compile("ui/main.slint").expect("the screens don't compile");
    if std::env::var("CARGO_CFG_TARGET_OS").as_deref() == Ok("windows") {
        let mut resource = winresource::WindowsResource::new();
        resource.set_icon("pack/icons/icon.ico").set("ProductName", "NUVIO MAX").set("FileDescription", "NUVIO MAX");
        resource.compile().expect("the icon can be added");
    }
}
