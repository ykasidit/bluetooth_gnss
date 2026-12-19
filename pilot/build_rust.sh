#!/bin/sh
# Builds ../rust for arm64 Android with the NDK and copies the .so into the pilot's jniLibs (gitignored).
set -e
cd "$(dirname "$0")"
../tool/engine_pinned.sh
NDK=${ANDROID_NDK_HOME:-/opt/sdk/android/ndk/28.2.13676358}
CC="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android26-clang"
[ -x "$CC" ] || { echo "no NDK clang at $CC" >&2; exit 1; }
(cd ../rust && CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER="$CC" CC_aarch64_linux_android="$CC" \
	AR_aarch64_linux_android="$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-ar" \
	cargo build --release --target aarch64-linux-android --lib)
mkdir -p app/src/main/jniLibs/arm64-v8a
cp ../rust/target/aarch64-linux-android/release/librust_lib_bluetooth_gnss.so app/src/main/jniLibs/arm64-v8a/
echo "ok: app/src/main/jniLibs/arm64-v8a/librust_lib_bluetooth_gnss.so"
