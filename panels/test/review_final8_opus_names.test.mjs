// Final review round 8 (Opus), F3: Rename accepts a name of up to 64 characters in any script (recLabelProblem, the
// field's maxlength), but the shell refuses a file name over 180 bytes of UTF-8 (shell_logic.NAME_BYTES_MAX): from
// 50 Japanese or Thai letters on the page says only "Could not rename. See Report a problem in the menu.", and since the files of one
// recording end differently ("_rx.txt" is shorter than "_location.csv"), some can be renamed and the rest not. The
// page must refuse such a name with its reason, or the shell take every name the page accepts.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { recRenamePlan } from '../recording-logic.js';

const SHELL = fs.readFileSync(new URL('../../android/app/src/main/java/com/clearevo/bluetooth_gnss/shell_logic.java', import.meta.url), 'utf8');
const MAX = Number(/NAME_BYTES_MAX = (\d+);/.exec(SHELL)[1]);
const T = (en) => en;
const STAMP = '2026-12-07_10-00-00';
const GROUP = [`${STAMP}_location.csv`, `${STAMP}_rx.txt`];
const refused = (label) => {
	const plan = recRenamePlan(T, GROUP[0], label, GROUP, new Set());
	return plan.moves.filter(([, to]) => Buffer.byteLength(to) > MAX).length;
};

test('F3: every name the Rename dialog accepts is one the shell takes', () => {
	assert.equal(refused('a'.repeat(64)), 0, 'premise: 64 Latin letters fit');
	assert.equal(refused('\u6e2c'.repeat(40)), 0, 'premise: 40 Japanese letters fit');
	assert.equal(refused('\u6e2c'.repeat(50)), 0, '50 Japanese letters: files of the recording the shell will not rename');
	assert.equal(refused('\u6e2c'.repeat(64)), 0, '64 Japanese letters: files of the recording the shell will not rename');
});
