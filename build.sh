#!/bin/bash
set -e
"$(dirname "$0")/tool/engine_pinned.sh" # the APK and the tests must run the pinned engine
set -o pipefail
set -u
flutter analyze --fatal-warnings
flutter clean
# arm64-v8a only: Flutter 3.50 packages every ABI unless told, whatever abiFilters says
flutter build apk --flavor btgnss -t lib/main.dart --target-platform android-arm64
ls -l build/app/outputs/flutter-apk/app-btgnss-release.apk
# cargokit silently skips the Rust build when it cannot find Flutter's Gradle plugin
apk_files=$(unzip -l build/app/outputs/flutter-apk/app-btgnss-release.apk)
if [[ $apk_files != *lib/arm64-v8a/librust_lib_bluetooth_gnss.so* ]]; then
	echo "BUILD FAILED: librust_lib_bluetooth_gnss.so missing from the APK"
	exit 1
fi
flutter build appbundle --flavor btgnss -t lib/main.dart
aab_files=$(unzip -l build/app/outputs/bundle/btgnssRelease/app-btgnss-release.aab)
if [[ $aab_files != *base/lib/arm64-v8a/librust_lib_bluetooth_gnss.so* || $aab_files == *armeabi-v7a* || $aab_files == *x86* ]]; then
	echo "BUILD FAILED: AAB lacks the Rust .so or carries a non-arm64 ABI"
	exit 1
fi
cp build/app/outputs/bundle/btgnssRelease/app-btgnss-release.aab app-release.aab
cp build/app/outputs/flutter-apk/app-btgnss-release.apk app-release.apk
ls -l app-release.apk app-release.aab
echo "BUILD SUCCESS"
