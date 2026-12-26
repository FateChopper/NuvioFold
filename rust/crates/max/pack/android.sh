#!/usr/bin/env bash
# Builds the engine for Android TV and packs the APK.
# Needs ANDROID_HOME with NDK 28, a JDK, Gradle 8.13 and libclang.
# Usage: pack/android.sh [abi...]   (default: arm64-v8a armeabi-v7a)
set -euo pipefail
here=$(cd "$(dirname "$0")/.." && pwd)
ndk=${ANDROID_NDK_HOME:-$(ls -d "$ANDROID_HOME"/ndk/28.* | tail -1)}
bin=$(ls -d "$ndk"/toolchains/llvm/prebuilt/*/bin)
export ANDROID_NDK_HOME=$ndk ANDROID_NDK_ROOT=$ndk ANDROID_PLATFORM=${ANDROID_PLATFORM:-android-36}
[ $# -gt 0 ] || set -- arm64-v8a armeabi-v7a
jni="$here/android/app/src/main/jniLibs"
rm -rf "$jni"
for abi in "$@"; do
  case $abi in
    arm64-v8a) target=aarch64-linux-android; clang=aarch64-linux-android26 ;;
    armeabi-v7a) target=armv7-linux-androideabi; clang=armv7a-linux-androideabi26 ;;
    x86_64) target=x86_64-linux-android; clang=x86_64-linux-android26 ;;
    *) echo "Unknown ABI: $abi" >&2; exit 1 ;;
  esac
  upper=$(echo "$target" | tr 'a-z-' 'A-Z_')
  lower=${target//-/_}
  export "CARGO_TARGET_${upper}_LINKER=$bin/$clang-clang" "CC_$lower=$bin/$clang-clang" \
    "CXX_$lower=$bin/$clang-clang++" "AR_$lower=$bin/llvm-ar" \
    "BINDGEN_EXTRA_CLANG_ARGS_$lower=--sysroot=$bin/../sysroot --target=$clang" \
    "CARGO_TARGET_${upper}_RUSTFLAGS=-C link-arg=-Wl,-z,max-page-size=16384"
  (cd "$here" && cargo build --release --lib --target "$target")
  mkdir -p "$jni/$abi"
  "$bin/llvm-strip" --strip-unneeded -o "$jni/$abi/libnuvio_max.so" \
    "${CARGO_TARGET_DIR:-$here/../../target}/$target/release/libnuvio_max.so"
  "$here/pack/usenet.sh" "$abi" "$jni/$abi/libnuvio_usenet.so"
done
assets="$here/android/app/src/main/assets"
rm -rf "$assets"
mkdir -p "$assets/licenses"
cp "$here/../../../LICENSE" "$here/pack/usenet-license.txt" "$here/pack/plugins-license.txt" "$assets/licenses/"
[ -n "${RUST_ONLY:-}" ] || (cd "$here/android" && "${GRADLE:-gradle}" --no-daemon assembleRelease)
