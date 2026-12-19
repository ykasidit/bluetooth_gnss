// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
//
// Review round 1: pilot/measure.sh against a fake adb (and a fake sleep), run from a temp copy so the owner's
// measure_out/ is never touched. The table is what the owner reads to decide; what it leaves out misleads.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SCRIPT = path.resolve(HERE, '..', '..', 'measure.sh');

const FAKE_ADB = `#!/bin/sh
echo "$*" >> "$FAKE_ADB_LOG"
case "$*" in
get-state) echo device ;;
install*) ;;
"shell am start -W"*) echo "Status: ok"; echo "TotalTime: 321"; echo "WaitTime: 330" ;;
"shell pm path"*) exit 1 ;;
"shell ps"*) echo "PID NAME"; echo "111 com.google.android.webview:sandboxed_process0:org.chromium.content.app.SandboxedProcessService0:0" ;;
"shell dumpsys meminfo"*) echo "           TOTAL PSS:   204800            TOTAL RSS:   300000" ;;
"shell dumpsys gfxinfo"*) echo "Total frames rendered: 600"; echo "Janky frames: 3 (0.50%)" ;;
"exec-out run-as"*) cat "$FAKE_REPORT" ;;
*) ;;
esac
`;

function run(args, report) {
	const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'pilot_measure_'));
	try {
		const bin = path.join(dir, 'bin');
		fs.mkdirSync(bin);
		fs.writeFileSync(path.join(bin, 'adb'), FAKE_ADB, { mode: 0o755 });
		fs.writeFileSync(path.join(bin, 'sleep'), '#!/bin/sh\nexit 0\n', { mode: 0o755 });
		fs.copyFileSync(SCRIPT, path.join(dir, 'measure.sh'));
		fs.mkdirSync(path.join(dir, 'app/build/outputs/apk/debug'), { recursive: true });
		fs.writeFileSync(path.join(dir, 'app/build/outputs/apk/debug/app-debug.apk'), '');
		fs.writeFileSync(path.join(dir, 'report.json'), JSON.stringify(report));
		const r = spawnSync('sh', [path.join(dir, 'measure.sh'), ...args], { encoding: 'utf8', timeout: 60000,
			env: { ...process.env, PATH: bin + ':' + process.env.PATH, FAKE_ADB_LOG: path.join(dir, 'adb.log'),
				FAKE_REPORT: path.join(dir, 'report.json'), SOAK_CYCLES: '2' } });
		return { out: r.stdout + r.stderr, status: r.status, adb: fs.readFileSync(path.join(dir, 'adb.log'), 'utf8') };
	} finally {
		fs.rmSync(dir, { recursive: true, force: true });
	}
}

const report = (java) => ({ v: 1, java: { webview_pkg: 'com.google.android.webview', webview_version: '158.0',
	cold_start_ms: 1234, dropped: 77, renderer_gone: 0, blanks_java: 0, bg_fg_cycles: 2, starts: 1, uptime_ms: 1300000,
	pss_app_mb: [80.5], talkback: false, ...java },
web: { k: 'measure', v: 1, fps: 59.9, jank: 0, blanks: 0, ctx_lost: 0, ctx_rebuilt: 0 } });

// A9: "A soak whose starts rose says so in the table: it measured cold restarts, not resumes."
test('R1-M1 a soak whose starts rose says so in what measure.sh prints', () => {
	const r = run(['soak'], report({ starts: 4 }));
	assert.equal(r.status, 0, r.out);
	assert.match(r.adb, /KEYCODE_HOME/, 'premise: the soak cycled HOME');
	assert.match(r.out, /starts?\b[^\n]*4|4[^\n]*\bstarts?\b|restart/i,
		'the pilot was killed and started 4 times during the soak, and the output never says so:\n' + r.out);
});

// The soak looks for blanks and renderer deaths; the report has them, the table must show them.
test('R1-M2 the soak table shows the blank and renderer counts of the report it pulled', () => {
	const r = run(['soak'], report({ blanks_java: 3, renderer_gone: 2 }));
	assert.equal(r.status, 0, r.out);
	assert.match(r.out, /blank[^\n]*3/i, 'blanks_java 3 is in the pulled report but not printed:\n' + r.out);
	assert.match(r.out, /renderer[^\n]*gone[^\n]*2|renderer_gone[^\n]*2/i, 'renderer_gone 2 is not printed:\n' + r.out);
});

// A7: am start -W times the activity's first (empty) frame; only the report's cold_start_ms reaches the first
// rendered state. A table with only the am start numbers answers the wrong question.
test('R1-M3 the one table carries the pilot\'s own cold_start_ms from the report', () => {
	const r = run([], report({}));
	assert.equal(r.status, 0, r.out);
	assert.match(r.out, /321/, 'premise: the am start times are printed');
	assert.match(r.out, /1234/, 'cold_start_ms 1234 (process start to first rendered state) is not in the table:\n' + r.out);
});
