#!/bin/sh
# Review of batray_merge phase 2: which engine does each build path use?
# Both checks FAIL on 9142264. Run from anywhere; needs network for check 2. Leaves no file behind.
cd "$(dirname "$0")/.." || exit 2
fail=0
[ -e rust/.cargo/config.toml ] && { echo "rust/.cargo/config.toml exists: move it away first"; exit 2; }

# 1. One engine for every build path. CLAUDE.md offers rust/.cargo/config.toml for side by side
#    work. cargo reads that file only when run inside rust/ (cargo test, tool/longrun.sh,
#    pilot/build_rust.sh, the host .so of the Java tests); cargokit builds the app's .so with
#    --manifest-path from another directory and never sees it. So the app on the phone keeps the
#    pinned engine while every test and the long run use the local one, and nothing says so.
#    Shown with a patch cargo cannot use: one path stops, the other builds.
mkdir -p rust/.cargo
printf '[patch."https://github.com/ykasidit/clearevo_online_tools"]\nclearevo_engine = { path = "/nonexistent/engine" }\n' > rust/.cargo/config.toml
(cd rust && cargo build --release >/dev/null 2>&1); in_rust=$?
cargo build --release --manifest-path rust/Cargo.toml --target-dir rust/target >/dev/null 2>&1; cargokit_way=$?
rm -rf rust/.cargo
git checkout -q rust/Cargo.lock
if [ "$in_rust" -ne 0 ] && [ "$cargokit_way" -eq 0 ]; then
	echo "FAIL 1: with a local [patch], cargo inside rust/ uses it (exit $in_rust) and the app build's cargo (--manifest-path, cargokit) ignores it (exit 0): tests and APK run different engines"
	fail=1
else
	echo "ok 1 (in rust/: $in_rust, cargokit way: $cargokit_way)"
fi

# 2. The pinned revision is on the engine repository's default branch. Today it is the tip of a
#    session branch only; if that branch is merged by squash or rebase, or deleted, no branch
#    holds the commit any more and a fresh clone of a released tag cannot fetch its engine.
rev=$(sed -n 's/^clearevo_engine.*rev = "\([0-9a-f]*\)".*/\1/p' rust/Cargo.toml)
url=$(sed -n 's/^clearevo_engine.*git = "\([^"]*\)".*/\1/p' rust/Cargo.toml)
tmp=$(mktemp -d)
git init -q --bare "$tmp"
if git -C "$tmp" fetch -q "$url" HEAD 2>/dev/null; then
	if git -C "$tmp" merge-base --is-ancestor "$rev" FETCH_HEAD 2>/dev/null; then
		echo "ok 2"
	else
		echo "FAIL 2: engine rev $rev is not in the default branch of $url ($(git -C "$tmp" rev-parse --short FETCH_HEAD))"
		git ls-remote "$url" | grep "$rev" | sed 's/^/        only at: /'
		fail=1
	fi
else
	echo "skip 2: cannot fetch $url"
fi
rm -rf "$tmp"
exit $fail
