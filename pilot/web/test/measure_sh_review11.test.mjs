// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
//
// Review round 11: pilot/measure.sh as of 5597194, against a fake adb that only records the calls.
//
// R11-M1 (medium-low; not run on a phone: read in AOSP ActivityStarter.complyActivityFlags / Task.isSameIntentFilter)
// measure.sh starts the pilot with `am start -n <component>` alone: an intent with no action and no category. The
// launcher's icon sends ACTION_MAIN + CATEGORY_LAUNCHER for the same component. Android compares the two with
// Intent.filterEquals(); they differ, and for a standard-mode root activity that is "launching the root activity of
// the task, but with a different intent. We should start a new instance on top." (the reason Android Studio starts
// apps with `-a android.intent.action.MAIN -c android.intent.category.LAUNCHER`). So one tap on the pilot's icon
// while a measure.sh-started pilot is alive - bringing it back to the front during the 24 h soak, or opening it after
// the soak to press "Share report" - puts a SECOND pilot_activity on the first, in the same process, and nothing in
// the report says so (starts does not rise). From then on, until the process dies:
//   - two WebViews, two pages, two MapLibre maps: the soak's "app .. MB renderer .. MB" columns and pss_app_mb (the
//     numbers the pilot exists for) measure two shells;
//   - two reader threads feed the ONE process-wide parser (CLAUDE.md "one loop, one writer per lifecycle ... start
//     refuses a second loop"); the hidden one offers 10 states a second that nobody takes, so offered doubles and
//     dropped / dropped_hidden grow by 600 a minute;
//   - two reporter threads write the one pilot_report.json in turn, the hidden one with the measure of the page that
//     was covered (its fps, render p95, ctx counts frozen at the tap), and both add a PSS sample a minute (the
//     1440-sample ring then holds 12 h).
// Fix: every pilot start in measure.sh carries the launcher's action and category (a later icon tap then only brings
// the task to the front); and the activity itself keeps one instance however it is started (test_review11.java).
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

const FAKE_ADB = `#!/bin/sh
echo "$*" >> "$FAKE_ADB_LOG"
case "$*" in
get-state) echo device ;;
"shell am start -W"*) echo "TotalTime: 321" ;;
"shell pm path"*) echo "package:/data/app/x/base.apk" ;;
"shell ps"*) echo "PID NAME"; echo "111 com.google.android.webview:sandboxed_process0" ;;
"shell dumpsys meminfo"*) echo "           TOTAL PSS:   204800            TOTAL RSS:   300000" ;;
"exec-out run-as"*) printf '{\\n "v": 1,\\n "java": {\\n  "starts": 3\\n }\\n}\\n' ;;
*) ;;
esac
`;

function run(args, env = {}) {
	const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'pilot_measure11_'));
	try {
		const bin = path.join(dir, 'bin');
		fs.mkdirSync(bin);
		fs.writeFileSync(path.join(bin, 'adb'), FAKE_ADB, { mode: 0o755 });
		fs.writeFileSync(path.join(bin, 'sleep'), '#!/bin/sh\nexit 0\n', { mode: 0o755 });
		fs.copyFileSync(SCRIPT, path.join(dir, 'measure.sh'));
		fs.mkdirSync(path.join(dir, 'app/build/outputs/apk/debug'), { recursive: true });
		fs.writeFileSync(path.join(dir, 'app/build/outputs/apk/debug/app-debug.apk'), '');
		const r = spawnSync('sh', [path.join(dir, 'measure.sh'), ...args], { encoding: 'utf8', timeout: 60000, input: '\n',
			env: { ...process.env, ...env, PATH: bin + ':' + process.env.PATH, FAKE_ADB_LOG: path.join(dir, 'adb.log') } });
		return { out: r.stdout + r.stderr, status: r.status, calls: fs.readFileSync(path.join(dir, 'adb.log'), 'utf8').trim().split('\n') };
	} finally {
		fs.rmSync(dir, { recursive: true, force: true });
	}
}

const pilotStarts = (calls) => calls.filter((c) => c.startsWith('shell am start') && c.includes(` ${PILOT}/`));
// the launcher's intent for the component: what a tap on the icon sends (flags do not count in filterEquals)
const asLauncher = (c) => /(^| )-a android\.intent\.action\.MAIN( |$)/.test(c) && /(^| )-c android\.intent\.category\.LAUNCHER( |$)/.test(c);

test('R11-M1 premise: the measurement starts the pilot six times, the soak once and again after each HOME but the last', () => {
	const m = run([]);
	assert.equal(m.status, 0, m.out);
	assert.equal(pilotStarts(m.calls).length, 6, m.calls.join('\n'));
	const s = run(['soak'], { SOAK_CYCLES: '3' });
	assert.equal(s.status, 0, s.out);
	assert.equal(pilotStarts(s.calls).length, 3, s.calls.join('\n'));
});

test('R11-M1 the measurement starts the pilot as the launcher does (MAIN / LAUNCHER): an icon tap later resumes it, never a second activity on top', () => {
	const bad = pilotStarts(run([]).calls).filter((c) => !asLauncher(c));
	assert.deepEqual(bad, [], `${bad.length} starts with a component-only intent`);
});

test('R11-M1 the soak starts and reopens the pilot as the launcher does: a tap on the icon during the 24 h does not stack a second shell', () => {
	const bad = pilotStarts(run(['soak'], { SOAK_CYCLES: '3' }).calls).filter((c) => !asLauncher(c));
	assert.deepEqual(bad, [], `${bad.length} starts with a component-only intent`);
});
