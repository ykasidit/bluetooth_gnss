#!/bin/sh
# A month (default) of a 10 Hz receiver on a simulated clock from now: truth -> NMEA bytes -> Rust
# parser (JNI) -> fix -> location CSV, every row checked against the truth. Run between review
# rounds and before every release.   DAYS=1 HZ=1 tool/longrun.sh   for a day at 1 Hz.
set -e
cd "$(dirname "$0")/.."
tool/engine_pinned.sh
(cd rust && cargo build --release)
cd android && ./gradlew :app:testBtgnssDebugUnitTest --tests '*test_longrun*' -PlongrunDays="${DAYS:-30}" -PlongrunHz="${HZ:-10}" --rerun-tasks
