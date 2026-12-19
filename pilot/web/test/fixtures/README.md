# Fixtures

`states.ndjson`: 100 view states (10 s of `demo_10hz` at 10 Hz through the real Rust parser and `view_logic`), one
JSON object per line. Written by the Java unit test `test_fixture_golden` only with `GOLDEN_WRITE=1`; otherwise that
test fails when the file differs from what the code produces. `browser_check.mjs` replays it. Never edit by hand.
