// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
//
// Review round 9: pilot/measure.sh as of 107653e, against a fake adb that only records the calls.
// R9-M1 (low) the cold-start comparison is timed with the OTHER app alive. Round 2 stops the other app for the
// memory samples (R2 S5) but not for `am start -W`:
//   - the pilot's five starts come first, and nothing stops the Flutter app before them: a session the owner left
//     running there (its service parses at the receiver's rate) runs beside every pilot start;
//   - the Flutter app's five starts follow at once, with the pilot's process left alive by its fifth start: the
//     first Flutter start pays the pilot's onPause / onStop (a measure, a report write with fsync), all five run
//     beside its 10 Hz reader thread (the activity has no onStop for it) and its WebView's timers.
// Expected size: small beside the run-to-run spread of TotalTime, but it leans one way for each app.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const SCRIPT = path.resolve(HERE, '..', '..', 'measure.sh');
const PILOT = 'com.clearevo.btgnss_pilot', FLUTTER = 'com.clearevo.bluetooth_gnss';

const FAKE_ADB = `#!/bin/sh
echo "$*" >> "$FAKE_ADB_LOG"
case "$*" in
get-state) echo device ;;
"shell am start -W"*) echo "TotalTime: 321" ;;
"shell pm path"*) echo "package:/data/app/x/base.apk" ;;
"shell ps"*) echo "PID NAME"; echo "111 com.google.android.webview:sandboxed_process0" ;;
"shell dumpsys meminfo"*) echo "           TOTAL PSS:   204800            TOTAL RSS:   300000" ;;
"exec-out run-as"*) printf '{\\n "v": 1\\n}\\n' ;;
*) ;;
esac
`;

function run() {
	const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'pilot_measure9_'));
	try {
		const bin = path.join(dir, 'bin');
		fs.mkdirSync(bin);
		fs.writeFileSync(path.join(bin, 'adb'), FAKE_ADB, { mode: 0o755 });
		fs.writeFileSync(path.join(bin, 'sleep'), '#!/bin/sh\nexit 0\n', { mode: 0o755 });
		fs.copyFileSync(SCRIPT, path.join(dir, 'measure.sh'));
		fs.mkdirSync(path.join(dir, 'app/build/outputs/apk/debug'), { recursive: true });
		fs.writeFileSync(path.join(dir, 'app/build/outputs/apk/debug/app-debug.apk'), '');
		const r = spawnSync('sh', [path.join(dir, 'measure.sh')], { encoding: 'utf8', timeout: 60000, input: '\n',
			env: { ...process.env, PATH: bin + ':' + process.env.PATH, FAKE_ADB_LOG: path.join(dir, 'adb.log') } });
		return { out: r.stdout + r.stderr, status: r.status, calls: fs.readFileSync(path.join(dir, 'adb.log'), 'utf8').trim().split('\n') };
	} finally {
		fs.rmSync(dir, { recursive: true, force: true });
	}
}

// For every timed start of `app`: was `other` stopped by the script, and not started since? `other` counts as
// alive until the script has stopped it (the owner may have left it running).
function timedBeside(calls, app, other) {
	let alive = true;
	const beside = [];
	calls.forEach((c, i) => {
		if (c === `shell am force-stop ${other}`)
			alive = false;
		else if (c.startsWith('shell am start') && c.includes(` ${other}/`))
			alive = true;
		else if (c.startsWith('shell am start -W') && c.includes(` ${app}/`) && alive)
			beside.push(i);
	});
	return beside;
}

test('R9-M1 premise: both apps get five timed cold starts', () => {
	const r = run();
	assert.equal(r.status, 0, r.out);
	for (const app of [PILOT, FLUTTER])
		assert.equal(r.calls.filter((c) => c.startsWith('shell am start -W') && c.includes(` ${app}/`)).length, 5, r.calls.join('\n'));
});

test('R9-M1 the Flutter app\'s cold starts are not timed beside a live pilot process', () => {
	const r = run();
	const beside = timedBeside(r.calls, FLUTTER, PILOT);
	assert.equal(beside.length, 0, `${beside.length} of 5 Flutter starts were timed with the pilot alive (its fifth start is never stopped: 10 Hz reader, WebView)`);
});

test('R9-M1 the pilot\'s cold starts are not timed beside a Flutter app the script never stopped', () => {
	const r = run();
	const beside = timedBeside(r.calls, PILOT, FLUTTER);
	assert.equal(beside.length, 0, `${beside.length} of 5 pilot starts were timed before any force-stop of the Flutter app (a session left running there runs beside them)`);
});
