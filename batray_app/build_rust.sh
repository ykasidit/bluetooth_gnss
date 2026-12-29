#!/bin/sh
# Builds rust/ for Android (64- and 32-bit ARM) into <out>/<abi>/libbatray_native.so. Usage: build_rust.sh <out dir>
set -e
out=${1:?out dir}
cd "$(dirname "$0")/rust"
NDK=${ANDROID_NDK_HOME:-${ANDROID_HOME:-/opt/sdk/android}/ndk/28.2.13676358}
BIN="$NDK/toolchains/llvm/prebuilt/$(ls "$NDK/toolchains/llvm/prebuilt" | head -1)/bin"
export CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$BIN/aarch64-linux-android26-clang"
export CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_LINKER="$BIN/armv7a-linux-androideabi26-clang"
# SQLite is C
export CC_aarch64_linux_android="$CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER" AR_aarch64_linux_android="$BIN/llvm-ar"
export CC_armv7_linux_androideabi="$CARGO_TARGET_ARMV7_LINUX_ANDROIDEABI_LINKER" AR_armv7_linux_androideabi="$BIN/llvm-ar"
cargo build --locked --release --target aarch64-linux-android --target armv7-linux-androideabi --lib
for a in arm64-v8a:aarch64-linux-android armeabi-v7a:armv7-linux-androideabi; do
	mkdir -p "$out/${a%%:*}"
	cp "target/${a##*:}/release/libbatray_native.so" "$out/${a%%:*}/"
done
