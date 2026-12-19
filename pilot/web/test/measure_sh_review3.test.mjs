// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
//
// Review round 3: pilot/measure.sh as fixed in 9f87d27, against a fake adb that keeps the pilot's state.
// Rounds 1 and 2 used a fake whose report never changed; the order of the adb calls decides what is in the
// report on the phone, so this fake models it (pilot_activity.java as reviewed):
//   - a new process writes a report at once (the reporter thread), with no "web" part: the page has not measured;
//   - the reporter writes again each minute with the page's last measure; the page's own timer measures every
//     60 s from its load, which is after the reporter's start, so the write at 60 s still has no "web" and the
//     one at 120 s has the first;
//   - HOME while the pilot is in front = onPause asks the page, onStop writes: a "web" part with the frames
//     drawn since the page was last shown (app.js clears frameTimes when it comes back);
//   - force-stop kills the process: nothing is asked, nothing is written;
//   - `adb shell input` and `am start` take no time here; on a phone each is well under two seconds.
// FAKE fps: 59.9 for a window of 10 s or more in front, 17.5 for a shorter one (the frames of a resume).
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SCRIPT = path.resolve(HERE, '..', '..', 'measure.sh');
const PILOT = 'com.clearevo.btgnss_pilot';

const JAVA = ` "java": {
  "cold_start_ms": 1234,
  "dropped_visible": 0,
  "blanks_java": 0,
  "frozen_java": 0,
  "blank_checks": 1,
  "renderer_gone": 0,
  "starts": 7,
  "uptime_ms": 61000
 }`;

// state in $FAKE_DIR: alive (the pilot's process), front (it is the app in front), front_s / alive_s (seconds
// slept since), disk (what files/pilot_report.json holds: none | noweb | good | resume)
const FAKE_ADB = `#!/bin/sh
echo "$*" >> "$FAKE_ADB_LOG"
D="$FAKE_DIR"
get() { cat "$D/$1" 2>/dev/null || echo 0; }
case "$*" in
get-state) echo device ;;
install*) ;;
"shell am force-stop ${PILOT}") rm -f "$D/alive" "$D/front" ;;
"shell am start"*"${PILOT}/"*)
	if [ ! -e "$D/alive" ]; then : > "$D/alive"; echo 0 > "$D/alive_s"; echo noweb > "$D/disk"; fi
	if [ ! -e "$D/front" ]; then : > "$D/front"; echo 0 > "$D/front_s"; fi
	case "$*" in *" -W "*) echo "Status: ok"; echo "TotalTime: 321" ;; esac ;;
"shell am start"*) rm -f "$D/front"
	case "$*" in *" -W "*) echo "Status: ok"; echo "TotalTime: 654" ;; esac ;;
"shell input keyevent KEYCODE_HOME")
	if [ -e "$D/alive" ] && [ -e "$D/front" ]; then
		if [ "$(get front_s)" -ge 10 ]; then echo good > "$D/disk"; else echo resume > "$D/disk"; fi
	fi
	rm -f "$D/front" ;;
"shell pm path"*) [ "$FAKE_FLUTTER" = 1 ] || exit 1; echo "package:/data/app/x/base.apk" ;;
"shell ps"*) echo "PID NAME"; echo "111 com.google.android.webview:sandboxed_process0" ;;
"shell dumpsys meminfo"*) echo "           TOTAL PSS:   204800            TOTAL RSS:   300000" ;;
"shell dumpsys gfxinfo"*) echo "Total frames rendered: 600" ;;
"exec-out run-as"*"pilot_report.json")
	case "$(cat "$D/disk" 2>/dev/null)" in
	noweb) printf '{\\n "v": 1,\\n%s\\n}\\n' '${JAVA}' ;;
	good) printf '{\\n "v": 1,\\n%s,\\n "web": {\\n  "fps": 59.9,\\n  "jank": 0,\\n  "render_ms": {\\n   "p95": 0.4\\n  },\\n  "blanks": 0,\\n  "ctx_lost": 0,\\n  "ctx_rebuilt": 0\\n }\\n}\\n' '${JAVA}' ;;
	resume) printf '{\\n "v": 1,\\n%s,\\n "web": {\\n  "fps": 17.5,\\n  "jank": 9,\\n  "render_ms": {\\n   "p95": 0.4\\n  },\\n  "blanks": 0,\\n  "ctx_lost": 0,\\n  "ctx_rebuilt": 0\\n }\\n}\\n' '${JAVA}' ;;
	*) exit 1 ;;
	esac ;;
*) ;;
esac
`;

// time passes only here: the reporter's minute writes, the frames the page draws while in front
const FAKE_SLEEP = `#!/bin/sh
D="$FAKE_DIR"
echo "sleep $1" >> "$FAKE_ADB_LOG"
if [ -e "$D/alive" ]; then
	a=$(( $(cat "$D/alive_s") + $1 )); echo "$a" > "$D/alive_s"
	if [ -e "$D/front" ]; then echo $(( $(cat "$D/front_s") + $1 )) > "$D/front_s"; fi
	# the reporter's write at 120 s and later carries the page's own measure, taken while it was shown
	if [ "$a" -ge 120 ] && [ -e "$D/front" ]; then echo good > "$D/disk"; fi
fi
exit 0
`;

function run(args, opt = {}) {
	const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'pilot_measure3_'));
	try {
		const bin = path.join(dir, 'bin'), state = path.join(dir, 'state');
		fs.mkdirSync(bin);
		fs.mkdirSync(state);
		fs.writeFileSync(path.join(bin, 'adb'), FAKE_ADB, { mode: 0o755 });
		fs.writeFileSync(path.join(bin, 'sleep'), FAKE_SLEEP, { mode: 0o755 });
		fs.copyFileSync(SCRIPT, path.join(dir, 'measure.sh'));
		fs.mkdirSync(path.join(dir, 'app/build/outputs/apk/debug'), { recursive: true });
		fs.writeFileSync(path.join(dir, 'app/build/outputs/apk/debug/app-debug.apk'), '');
		const r = spawnSync('sh', [path.join(dir, 'measure.sh'), ...args], { encoding: 'utf8', timeout: 60000, input: '\n',
			env: { ...process.env, PATH: bin + ':' + process.env.PATH, FAKE_ADB_LOG: path.join(dir, 'adb.log'),
				FAKE_DIR: state, SOAK_CYCLES: '2', FAKE_FLUTTER: opt.flutter ? '1' : '0' } });
		return { out: r.stdout + r.stderr, status: r.status, adb: fs.readFileSync(path.join(dir, 'adb.log'), 'utf8') };
	} finally {
		fs.rmSync(dir, { recursive: true, force: true });
	}
}

const reportLine = (out) => (out.match(/^report: first state[^\n]*/m) || [''])[0];

test('R3-M1 premise: without the Flutter app the plain run prints the page numbers (HOME reaches a live pilot)', () => {
	const r = run([]);
	assert.equal(r.status, 0, r.out);
	assert.match(reportLine(r.out), /fps 59\.9 jank 0 render p95 0\.4 /, r.out);
});

// The owner's phone has the Flutter app (the comparison is the point). Since round 2 the pilot is force-stopped
// before the Flutter sample (R2 S5) and the report is pulled only at the very end: HOME then goes to a dead
// app, nothing asks the page, and the file is the reporter's 60 s write, made before the page's first measure.
// The table's page numbers - fps, jank, render p95, page blanks, context losses - are all "?".
test('R3-M1 with the Flutter app installed the plain run still prints the page numbers of the pilot', () => {
	const r = run([], { flutter: true });
	assert.equal(r.status, 0, r.out);
	assert.match(r.out, /flutter PSS after 60 s/, 'premise: the Flutter step ran');
	const line = reportLine(r.out);
	assert.match(line, /first state 1234 ms/, 'premise: a report was pulled:\n' + r.out);
	const stop = r.adb.lastIndexOf(`shell am force-stop ${PILOT}`), home = r.adb.lastIndexOf('KEYCODE_HOME');
	assert.doesNotMatch(line, /fps \?|jank \?|p95 \?|page blanks \?|ctx lost \?/,
		`the pilot was force-stopped ${stop < home ? 'before' : 'after'} the only HOME + pull, so the report has no page measure:\n${line}`);
	assert.match(line, /fps 59\.9 /, line);
});

// Soak: the last cycle pulls its report, reopens the pilot, and the loop ends; the final pull sends HOME at
// once. The page was shown for the time of one adb call: its measure covers the frames of that resume only
// (frameTimes is cleared on coming back). That file is measure_out/pilot_report.json and its fps / jank are
// the "report:" line under a 24 h soak.
test('R3-M2 premise: each soak cycle line carries the fps of ten minutes in front', () => {
	const r = run(['soak']);
	assert.equal(r.status, 0, r.out);
	assert.match(r.out, /cycle 0\/2[^\n]*fps 59\.9/, r.out);
	assert.match(r.out, /cycle 1\/2[^\n]*fps 59\.9/, r.out);
});

test('R3-M2 the report line after a soak is not the measure of a pilot reopened a moment before', () => {
	const r = run(['soak']);
	assert.equal(r.status, 0, r.out);
	const calls = r.adb.trim().split('\n');
	const home = calls.lastIndexOf('shell input keyevent KEYCODE_HOME');
	let start = home;
	while (start >= 0 && !(calls[start].startsWith('shell am start') && calls[start].includes(PILOT + '/')))
		start--;
	const shown = calls.slice(start, home).filter((c) => c.startsWith('sleep ')).reduce((s, c) => s + Number(c.slice(6)), 0);
	const line = reportLine(r.out);
	assert.match(line, /fps 59\.9 /,
		`the final pull sent HOME ${shown} s after reopening the pilot; the report line is that resume's:\n${line}`);
});
