// Share live page logic (phase 6): the state model, the status words, the name rule (as Java's share_logic).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import { cleanName, consentOutcome, droppedText, shareModel, stateText, startRefusal, NAME_MAX, UNTICKED, WARNING } from '../share-logic.js';

const LINK = 'https://www.clearevo.com/btgnss/?view=rRrRrRrRrRrRrRrRrRrRr1#k=AAECAwQFBgcICQoLDA0ODw';

test('the model of share_status answers', () => {
	const off = shareModel({ state: 'off', viewers: 0, consent: false, name: 'Van' });
	assert.equal(off.canStart, true);
	assert.equal(off.canStop, false);
	assert.equal(off.on, false);
	assert.equal(off.name, 'Van');
	const live = shareModel({ state: 'live', viewers: 3, consent: true, link: LINK });
	assert.equal(live.on, true);
	assert.equal(live.canStart, false);
	assert.equal(live.canStop, true);
	assert.equal(live.link, LINK);
	assert.equal(live.viewers, 3);
	assert.equal(shareModel({ state: 'stopping', link: LINK }).canStop, false);
	assert.equal(shareModel({ state: 'retry', link: LINK }).canStop, true);
});

test('broken answers are "not known", never a share that runs or a foreign link', () => {
	for (const s of [null, undefined, 'x', 5, [], { state: 'running' }, { state: 7 }]) {
		const m = shareModel(s);
		assert.equal(m.state, 'unknown');
		assert.equal(m.canStart, false);
		assert.equal(m.canStop, false);
		assert.equal(m.link, '');
	}
	assert.equal(shareModel({ state: 'off', link: LINK }).link, '', 'no link while off');
	for (const bad of ['javascript:alert(1)', 'https://evil.example/btgnss/?view=rRrRrRrRrRrRrRrRrRrRr1#k=AAECAwQFBgcICQoLDA0ODw', LINK + 'x', LINK.replace('#k=', '#x=')])
		assert.equal(shareModel({ state: 'live', link: bad }).link, '', bad);
	assert.equal(shareModel({ state: 'live', viewers: -1 }).viewers, 0);
	assert.equal(shareModel({ state: 'live', viewers: 1.5 }).viewers, 0);
	assert.equal(shareModel({ state: 'live', consent: 'true' }).consent, false);
});

test('status words', () => {
	assert.deepEqual(stateText(shareModel({ state: 'live', viewers: 1 })), ['Sharing live - 1 viewer', null]);
	assert.deepEqual(stateText(shareModel({ state: 'live', viewers: 0 })), ['Sharing live - {n} viewers', { n: 0 }]);
	assert.deepEqual(stateText(shareModel({ state: 'off' })), ['Not sharing', null]);
	assert.deepEqual(stateText(shareModel({ state: 'retry' })), ['The relay is not reached - trying again', null]);
	assert.deepEqual(stateText(shareModel(null)), ['Share state not known', null]);
	assert.equal(startRefusal({ started: 'started' }), null);
	assert.equal(startRefusal({ started: 'no_consent' }), 'Read and accept the warning first.');
	assert.equal(startRefusal({ started: 'busy' }), 'A share is already running.');
	assert.equal(startRefusal(null), 'Sharing could not start.');
	assert.equal(startRefusal({ started: 'no_thread' }), 'Sharing could not start.');
});

test('names as Java keeps them', () => {
	assert.equal(cleanName(''), 'Bluetooth GNSS');
	assert.equal(cleanName(null), 'Bluetooth GNSS');
	assert.equal(cleanName('  Van 2 '), 'Van 2');
	assert.equal(cleanName('a\nb\u0085c'), 'a b c');
	assert.equal(Array.from(cleanName('車'.repeat(60))).length, NAME_MAX);
	assert.equal(Array.from(cleanName('\u{1F697}'.repeat(50))).length, NAME_MAX, 'a surrogate pair is never cut');
});

test('the warning says what, who, where, how long and when it stops', () => {
	const w = WARNING.join(' ');
	for (const word of ['position', 'anyone who has the link', 'relay at clearevo.com', 'cannot read it', 'no time limit', 'Stop', 'Disconnect'])
		assert.ok(w.includes(word), word);
});

test('review P46-O-b: updates dropped over the share size are said, only while a share runs', () => {
	assert.equal(droppedText(shareModel({ state: 'live', dropped: 0 })), null);
	assert.deepEqual(droppedText(shareModel({ state: 'live', dropped: 1 })), ['1 update was too big to share and was not sent.', null]);
	assert.deepEqual(droppedText(shareModel({ state: 'retry', dropped: 7 })), ['{n} updates were too big to share and were not sent.', { n: 7 }]);
	for (const d of [-1, 1.5, '3', null, undefined])
		assert.equal(droppedText(shareModel({ state: 'live', dropped: d })), null, String(d));
	assert.equal(droppedText(shareModel({ state: 'off', dropped: 5 })), null, 'no share, no line');
	assert.equal(droppedText(null), null);
});

test('review P46-O-d: Agree without the tick is told apart from Cancel', () => {
	assert.equal(consentOutcome(true, true), 'agree');
	assert.equal(consentOutcome(true, false), 'untick');
	assert.equal(consentOutcome(false, true), 'cancel');
	assert.equal(consentOutcome(null, false), 'cancel');
	assert.equal(consentOutcome('x', true), 'cancel');
	assert.ok(UNTICKED.length > 10);
});
