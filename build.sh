#!/bin/bash
set -e
set -o pipefail
set -u
flutter analyze --fatal-warnings
flutter clean
flutter build apk --flavor btgnss -t lib/main.dart
ls -l build/app/outputs/flutter-apk/app-btgnss-release.apk
# cargokit silently skips the Rust build when it cannot find Flutter's Gradle plugin
apk_files=$(unzip -l build/app/outputs/flutter-apk/app-btgnss-release.apk)
if [[ $apk_files != *lib/arm64-v8a/librust_lib_bluetooth_gnss.so* ]]; then
	echo "BUILD FAILED: librust_lib_bluetooth_gnss.so missing from the APK"
	exit 1
fi
cp build/app/outputs/flutter-apk/app-btgnss-release.apk app-release.apk
ls -l app-release.apk
echo "BUILD SUCCESS"
