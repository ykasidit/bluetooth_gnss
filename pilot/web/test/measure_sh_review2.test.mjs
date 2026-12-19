// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
//
// Review round 2: pilot/measure.sh as fixed in 2c3224b, against a fake adb (and a fake sleep), from a temp copy.
// The table is what the owner reads to decide; a line that is untrue or missing misleads.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SCRIPT = path.resolve(HERE, '..', '..', 'measure.sh');

// FAKE_FLUTTER=1: the Flutter app is installed (pm path answers).
const FAKE_ADB = `#!/bin/sh
echo "$*" >> "$FAKE_ADB_LOG"
case "$*" in
get-state) echo device ;;
install*) ;;
"shell am start -W"*) echo "Status: ok"; echo "TotalTime: 321"; echo "WaitTime: 330" ;;
"shell pm path"*) [ "$FAKE_FLUTTER" = 1 ] || exit 1; echo "package:/data/app/x/base.apk" ;;
"shell ps"*) echo "PID NAME"; echo "111 com.google.android.webview:sandboxed_process0:org.chromium.content.app.SandboxedProcessService0:0" ;;
"shell dumpsys meminfo"*) echo "           TOTAL PSS:   204800            TOTAL RSS:   300000" ;;
"shell dumpsys gfxinfo"*) echo "Total frames rendered: 600"; echo "Janky frames: 3 (0.50%)" ;;
"exec-out run-as"*) cat "$FAKE_REPORT" ;;
*) ;;
esac
`;

function run(args, report, opt = {}) {
	const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'pilot_measure2_'));
	try {
		const bin = path.join(dir, 'bin');
		fs.mkdirSync(bin);
		fs.writeFileSync(path.join(bin, 'adb'), FAKE_ADB, { mode: 0o755 });
		fs.writeFileSync(path.join(bin, 'sleep'), '#!/bin/sh\nexit 0\n', { mode: 0o755 });
		fs.copyFileSync(SCRIPT, path.join(dir, 'measure.sh'));
		fs.mkdirSync(path.join(dir, 'app/build/outputs/apk/debug'), { recursive: true });
		fs.writeFileSync(path.join(dir, 'app/build/outputs/apk/debug/app-debug.apk'), '');
		// as Java writes it: JSONObject.toString(1)
		fs.writeFileSync(path.join(dir, 'report.json'), JSON.stringify(report, null, 1));
		const r = spawnSync('sh', [path.join(dir, 'measure.sh'), ...args], { encoding: 'utf8', timeout: 60000,
			input: opt.input === undefined ? '' : opt.input,
			env: { ...process.env, PATH: bin + ':' + process.env.PATH, FAKE_ADB_LOG: path.join(dir, 'adb.log'),
				FAKE_REPORT: path.join(dir, 'report.json'), SOAK_CYCLES: '2', FAKE_FLUTTER: opt.flutter ? '1' : '0' } });
		return { out: r.stdout + r.stderr, status: r.status, adb: fs.readFileSync(path.join(dir, 'adb.log'), 'utf8') };
	} finally {
		fs.rmSync(dir, { recursive: true, force: true });
	}
}

const report = (java) => ({ v: 1, java: { webview_pkg: 'com.google.android.webview', webview_version: '158.0',
	cold_start_ms: 1234, offered: 600, sent: 590, dropped: 10, dropped_hidden: 0, dropped_visible: 0, dropped_not_ready: 10,
	renderer_gone: 0, blanks_java: 0, frozen_java: 0, bg_fg_cycles: 2, starts: 1, unknown_msgs: 0, uptime_ms: 1300000,
	pss_app_mb: [80.5], talkback: false, ...java },
web: { k: 'measure', v: 1, fps: 59.9, jank: 0, blanks: 0, ctx_lost: 0, ctx_rebuilt: 0 } });

const KILL_NOTE = /killed and restarted|cold restarts, not resumes/i;

// `starts` is kept in SharedPreferences since the install and never reset. The plain run force-stops and starts
// the pilot 6 times itself (5 cold starts + the 60 s run), so its report says starts >= 6 on a healthy phone.
test('R2-M1 the plain run does not say Android killed the pilot for the starts measure.sh made itself', () => {
	const r = run([], report({ starts: 6 }));
	assert.equal(r.status, 0, r.out);
	assert.equal((r.adb.match(/shell am force-stop com\.clearevo\.btgnss_pilot/g) || []).length, 6,
		'premise: measure.sh itself stopped and started the pilot 6 times');
	assert.doesNotMatch(r.out, KILL_NOTE,
		'starts 6 is what the script did; the output blames Android and calls the run cold restarts:\n' + r.out);
});

// A soak after earlier runs: starts was 9 when it began and is 9 in every report it pulled: no kill at all.
test('R2-M1 a soak in which starts never changed is not reported as cold restarts', () => {
	const r = run(['soak'], report({ starts: 9 }));
	assert.equal(r.status, 0, r.out);
	assert.match(r.out, /cycle 0\/2[^\n]*starts 9/, 'premise: the first cycle already had starts 9');
	assert.doesNotMatch(r.out, KILL_NOTE,
		'starts was 9 from the first pull to the last, yet the output says the pilot was killed 8 times:\n' + r.out);
});

// Round 1 added frozen_java (three PixelCopies of the beat block alike: the surface is not drawn) - the very
// thing the soak looks for - and dropped_visible (the page not keeping up). Neither reaches the table.
test('R2-M2 the table shows frozen_java of the report it pulled (plain run and each soak cycle)', () => {
	let r = run([], report({ frozen_java: 3 }));
	assert.equal(r.status, 0, r.out);
	assert.match(r.out, /frozen[^\n]*3/i, 'frozen_java 3 is in the pulled report but not printed:\n' + r.out);
	r = run(['soak'], report({ frozen_java: 3 }));
	assert.match(r.out, /cycle 0\/2[^\n]*frozen[^\n]*3/i, 'a soak cycle with a frozen surface is not shown:\n' + r.out);
});

test('R2-M2 the table shows dropped_visible (states the page did not keep up with)', () => {
	const r = run([], report({ dropped: 52, dropped_visible: 42 }));
	assert.equal(r.status, 0, r.out);
	assert.match(r.out, /dropped[^\n]*42/i, 'dropped_visible 42 is in the pulled report but not printed:\n' + r.out);
});

// The Flutter step waits for Enter with a bare `read` under `set -e`: at end of input (run from a script, an
// IDE task, ssh -n, Ctrl-D) read fails and the script dies there: no Flutter line, no report pulled.
test('R2-M3 with the Flutter app installed and no terminal input the run still pulls and prints the report', () => {
	const r = run([], report({}), { flutter: true, input: '' });
	assert.match(r.adb, /shell am start (?:-[ac] \S+ )*-n com\.clearevo\.bluetooth_gnss/, 'premise: the Flutter step was reached'); // launcher flags since R11-M1
	assert.match(r.adb, /exec-out run-as/, 'the pilot report was never pulled: the script stopped at `read`:\n' + r.out);
	assert.equal(r.status, 0, r.out);
	assert.match(r.out, /1234/, 'the report line (cold_start_ms 1234) is missing:\n' + r.out);
});

test('R2-M3 premise: with Enter typed the same run completes', () => {
	const r = run([], report({}), { flutter: true, input: '\n' });
	assert.equal(r.status, 0, r.out);
	assert.match(r.out, /flutter PSS after 60 s/);
	assert.match(r.out, /1234/);
});
