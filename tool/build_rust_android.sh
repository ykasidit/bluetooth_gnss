#!/bin/sh
# Builds ../rust for arm64 Android with the NDK's clang and puts librust_lib_bluetooth_gnss.so into
# <out>/arm64-v8a (a jniLibs dir). Run by the app's gradle task buildRust before its native libraries
# are merged; tool/engine_pinned.sh first, so the APK carries the pinned engine.
# Usage: tool/build_rust_android.sh <out dir> [ndk dir]
set -e
out=${1:?out dir}
cd "$(dirname "$0")/.."
tool/engine_pinned.sh
NDK=${2:-${ANDROID_NDK_HOME:-/opt/sdk/android/ndk/28.2.13676358}}
HOST=$(ls "$NDK/toolchains/llvm/prebuilt" | head -1) # linux-x86_64, darwin-x86_64, windows-x86_64
BIN="$NDK/toolchains/llvm/prebuilt/$HOST/bin"
CC="$BIN/aarch64-linux-android26-clang"
[ -x "$CC" ] || { echo "no NDK clang at $CC" >&2; exit 1; }
(cd rust && CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$CC" CC_aarch64_linux_android="$CC" \
	AR_aarch64_linux_android="$BIN/llvm-ar" \
	cargo build --release --target aarch64-linux-android --lib)
mkdir -p "$out/arm64-v8a"
cp rust/target/aarch64-linux-android/release/librust_lib_bluetooth_gnss.so "$out/arm64-v8a/"
echo "ok: $out/arm64-v8a/librust_lib_bluetooth_gnss.so"
