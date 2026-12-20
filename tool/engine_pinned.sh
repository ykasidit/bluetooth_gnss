#!/bin/sh
# Refuses (exit 1) when this checkout would build or test another engine than the pinned one:
# a local [patch] in rust/.cargo/config.toml (cargo reads it inside rust/, so the tests and,
# since phase 8, the APK's .so would run the local engine), or a Cargo.lock whose
# clearevo_engine source is not the rev in rust/Cargo.toml. Called by build.sh, the gradle task
# buildRust (tool/build_rust_android.sh), tool/longrun.sh and pilot/build_rust.sh;
# ENGINE_PATCH_OK=1 lets local side by side work through, said once.
cd "$(dirname "$0")/.." || exit 2
why=""
[ -e rust/.cargo/config.toml ] && why="rust/.cargo/config.toml patches the engine to a local checkout"
rev=$(sed -n 's/^clearevo_engine.*rev = "\([0-9a-f]*\)".*/\1/p' rust/Cargo.toml | head -1)
grep -q "^source = \"git+https://github.com/ykasidit/clearevo_online_tools?rev=$rev#$rev\"" rust/Cargo.lock ||
	why="${why:+$why; }rust/Cargo.lock does not hold the pinned engine $rev"
[ -z "$why" ] && exit 0
if [ "${ENGINE_PATCH_OK:-}" = 1 ]; then
	echo "WARNING: not the pinned engine ($why); the tests and an APK built now use it too: never release one" >&2
	exit 0
fi
echo "refused: $why. Remove it to build or test what ships (ENGINE_PATCH_OK=1 for local side by side work)." >&2
exit 1
