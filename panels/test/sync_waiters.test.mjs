// Everyone waiting for one Flag / Channel is woken: a waiter that leaves the list while the list is walked made every
// second one sleep for good (found with eight map layers read one after the other, final review 8).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import { Channel, Flag } from '../sync.js';

test('a Flag set wakes every waiter', async () => {
	const f = new Flag(false);
	const got = Promise.all(Array.from({ length: 7 }, () => f.wait(true, { ms: 200 })));
	f.set(true);
	assert.deepEqual(await got, Array(7).fill('set'));
});

test('a Channel push wakes every arm that waits for it', async () => {
	const c = new Channel();
	const got = Promise.all(Array.from({ length: 5 }, () => c.ready({ ms: 200 })));
	c.push(1);
	assert.deepEqual(await got, Array(5).fill('item'));
});
