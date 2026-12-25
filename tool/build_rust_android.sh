#!/bin/sh
# Builds ../rust for Android (64- and 32-bit ARM) with the NDK's clang and puts librust_lib_bluetooth_gnss.so into
# <out>/arm64-v8a and <out>/armeabi-v7a (a jniLibs dir). Run by the app's gradle task buildRust before its native
# libraries are merged; tool/engine_pinned.sh first, so the APK carries the pinned engine.
# Usage: tool/build_rust_android.sh <out dir> [ndk dir]
set -e
out=${1:?out dir}
cd "$(dirname "$0")/.."
tool/engine_pinned.sh
NDK=${2:-${ANDROID_NDK_HOME:-/opt/sdk/android/ndk/28.2.13676358}}
HOST=$(ls "$NDK/toolchains/llvm/prebuilt" | head -1) # linux-x86_64, darwin-x86_64, windows-x86_64
BIN="$NDK/toolchains/llvm/prebuilt/$HOST/bin"
CC64="$BIN/aarch64-linux-android26-clang"
CC32="$BIN/armv7a-linux-androideabi26-clang"
for cc in "$CC64" "$CC32"; do
	[ -x "$cc" ] || { echo "no NDK clang at $cc" >&2; exit 1; }
done
(cd rust && CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$CC64" CC_aarch64_linux_android="$CC64" \
	AR_aarch64_linux_android="$BIN/llvm-ar" \
	CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_LINKER="$CC32" CC_armv7_linux_androideabi="$CC32" \
	AR_armv7_linux_androideabi="$BIN/llvm-ar" \
	cargo build --release --target aarch64-linux-android --target armv7-linux-androideabi --lib)
for abi in arm64-v8a:aarch64-linux-android armeabi-v7a:armv7-linux-androideabi; do
	mkdir -p "$out/${abi%%:*}"
	cp "rust/target/${abi##*:}/release/librust_lib_bluetooth_gnss.so" "$out/${abi%%:*}/"
	echo "ok: $out/${abi%%:*}/librust_lib_bluetooth_gnss.so"
done
