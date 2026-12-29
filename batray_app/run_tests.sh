#!/bin/sh
# The app's JVM tests (they load the host build of rust/), then a line per class. Usage: run_tests.sh [--tests name]
cd "$(dirname "$0")" && node tool/sync_page.mjs --check && (cd rust && cargo build --locked --release -q) && ../android/gradlew -p . :app:testDebugUnitTest "$@" -q && ../android/gradlew -p . :app:lintDebug -q
rc=$?
grep -ho '<testsuite [^>]*' app/build/test-results/testDebugUnitTest/*.xml | sed 's/ timestamp.*time=/ time=/'
exit $rc
