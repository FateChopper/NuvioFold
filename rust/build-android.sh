#!/usr/bin/env bash
# Builds the phone app's library into build/jniLibs, and for parts that aren't connected yet, the
# UniFFI library and its Kotlin side into build/uniffi.
# Needs ANDROID_NDK_ROOT and: rustup target add aarch64-linux-android x86_64-linux-android
set -euo pipefail
cd "$(dirname "$0")"

: "${ANDROID_NDK_ROOT:?Set ANDROID_NDK_ROOT to an Android NDK (r28 or newer)}"
toolchain="$ANDROID_NDK_ROOT/toolchains/llvm/prebuilt/linux-x86_64/bin"
min_sdk=24

rm -rf build
build() {
  local target=$1 abi=$2
  local variable="CARGO_TARGET_$(tr 'a-z-' 'A-Z_' <<<"$target")_LINKER"
  env "$variable=$toolchain/${target}${min_sdk}-clang" cargo build --locked --release --lib -p nuvio-android -p nuvio-bindings --target "$target"
  mkdir -p "build/jniLibs/$abi" "build/uniffi/jniLibs/$abi"
  cp "target/$target/release/libnuvio_engine.so" "build/jniLibs/$abi/"
  cp "target/$target/release/libnuvio_bindings.so" "build/uniffi/jniLibs/$abi/"
}
build aarch64-linux-android arm64-v8a
build x86_64-linux-android x86_64

# The release libraries are stripped of the metadata the generator reads, so it uses a debug build.
cargo build --locked --lib -p nuvio-bindings
cargo run --locked --quiet -p nuvio-bindings --features bindgen --bin uniffi-bindgen -- \
  generate --library target/debug/libnuvio_bindings.so --language kotlin --no-format --out-dir build/uniffi/kotlin
