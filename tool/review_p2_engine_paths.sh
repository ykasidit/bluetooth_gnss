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
tool/engine_pinned.sh 2>/dev/null; guard=$?
rm -rf rust/.cargo
callers=0
for f in build.sh tool/longrun.sh pilot/build_rust.sh; do grep -q "engine_pinned.sh" "$f" && callers=$((callers + 1)); done
# fixed after review: every path that builds or tests the glue refuses a local patch (the app
# build cannot see it, so the two would differ)
if [ "$guard" -ne 0 ] && [ "$callers" -eq 3 ] && tool/engine_pinned.sh; then
	echo "ok 1 (a patch is refused by tool/engine_pinned.sh in build.sh, tool/longrun.sh, pilot/build_rust.sh)"
else
	echo "FAIL 1: with a local [patch], cargo inside rust/ uses it and the app build's cargo (cargokit) ignores it, and not every build path refuses it (guard $guard, callers $callers)"
	fail=1
fi

# 2. The pinned revision is on the engine repository's default branch. Today it is the tip of a
#    session branch only; if that branch is merged by squash or rebase, or deleted, no branch
#    holds the commit any more and a fresh clone of a released tag cannot fetch its engine.
rev=$(sed -n 's/^clearevo_engine.*rev = "\([0-9a-f]*\)".*/\1/p' rust/Cargo.toml | head -1)
url=$(sed -n 's/^clearevo_engine.*git = "\([^"]*\)".*/\1/p' rust/Cargo.toml | head -1)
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
