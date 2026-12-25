#!/bin/bash
# Release build (APK + AAB), signed with ../key.properties (read by android/app/build.gradle only).
# The web screen's suites first; gradle builds the Rust .so (tool/build_rust_android.sh, pinned engine).
set -e
cd "$(dirname "$0")"
tool/engine_pinned.sh # the APK and the tests must run the pinned engine
set -o pipefail
set -u
(cd panels && npm ci && node --test test/*.test.mjs)
(cd android && ./gradlew clean :app:lintBtgnssDebug :app:assembleBtgnssRelease :app:bundleBtgnssRelease)
apk=build/app/outputs/apk/btgnss/release/app-btgnss-release.apk
aab=build/app/outputs/bundle/btgnssRelease/app-btgnss-release.aab
ls -l "$apk" "$aab"
apk_files=$(unzip -l "$apk")
if [[ $apk_files != *lib/arm64-v8a/librust_lib_bluetooth_gnss.so* || $apk_files != *lib/armeabi-v7a/librust_lib_bluetooth_gnss.so* || $apk_files != *assets/web/index.html* ]]; then
	echo "BUILD FAILED: the APK lacks librust_lib_bluetooth_gnss.so or the web screen"
	exit 1
fi
if [[ $apk_files == *x86* || $apk_files == *libflutter.so* ]]; then
	echo "BUILD FAILED: the APK carries an ABI other than ARM, or Flutter"
	exit 1
fi
aab_files=$(unzip -l "$aab")
if [[ $aab_files != *base/lib/arm64-v8a/librust_lib_bluetooth_gnss.so* || $aab_files != *base/lib/armeabi-v7a/librust_lib_bluetooth_gnss.so* || $aab_files == *x86* ]]; then
	echo "BUILD FAILED: AAB lacks a Rust .so or carries an ABI other than ARM"
	exit 1
fi
cp "$aab" app-release.aab
cp "$apk" app-release.apk
ls -l app-release.apk app-release.aab
echo "BUILD SUCCESS"
