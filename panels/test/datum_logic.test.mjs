// Datum and geoid (WP18), pure: port of test/wp18_test.dart group "datum and geoid (pure)" plus the dialog's checks.
// Run: node --test test/datum_logic.test.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import { trIn } from '../i18n-logic.js';
import {
	PREF_DATUM, PREF_DATUM_CUSTOM, datumArgs, datumCustomFromFields, datumCustomOf, datumCustomText, datumFieldTexts, datumLabel,
	datumNotice, datumNumber, geoidErrorText, geoidHas, geoidInfoText, javaTrim,
} from '../datum-logic.js';

const t = (en, a) => trIn('en', en, a);
const get = (m) => (k) => (k in m ? m[k] : null);

test('custom parameters: what Java\'s datum.custom refuses, refused here', () => {
	const ok = datumCustomOf('-446.448,125.157,-542.060,-0.1502,-0.2470,-0.8421,20.4894,pv,airy');
	assert.deepEqual(ok.t, [-446.448, 125.157, -542.06]);
	assert.equal(ok.coordinateFrame, false);
	assert.equal(datumCustomOf(datumCustomText(ok)).s, 20.4894);
	assert.equal(datumCustomOf(' 1 , +2 , .5 , 1. ,0,0,1e2, cf , grs80 ').coordinateFrame, true);
	for (const bad of [null, 7, '', '1,2,3,4,5,6,7,pv', '1,2,3,4,5,6,7,pv,airy,x', 'a,2,3,4,5,6,7,pv,airy', 'NaN,0,0,0,0,0,0,pv,wgs84', 'Infinity,0,0,0,0,0,0,pv,wgs84',
		'0x10,0,0,0,0,0,0,pv,wgs84', '1,2,3,4,5,6,7,xx,airy', '1,2,3,4,5,6,7,pv,mars', '10001,0,0,0,0,0,0,pv,wgs84', '0,0,0,101,0,0,0,pv,wgs84',
		'0,0,0,0,0,0,1001,pv,wgs84', '1\u00a0,0,0,0,0,0,0,pv,wgs84', '\uff11,0,0,0,0,0,0,pv,wgs84', '1,2,3,4,5,6,7,pv,toString'])
		assert.equal(datumCustomOf(bad), null, String(bad));
	assert.equal(datumNumber('1e400'), null);
	assert.equal(datumNumber(' -3.5 '), -3.5);
	assert.equal(javaTrim('\u00a0x '), '\u00a0x', 'Java keeps a no-break space');
});

test('the stored text as the Dart dialog wrote it (Dart double.toString)', () => {
	const c = { t: [1, -2.5, 0], r: [0, 0, 0.1], s: 3, coordinateFrame: true, ellipsoid: 'wgs84' };
	assert.equal(datumCustomText(c), '1.0,-2.5,0.0,0.0,0.0,0.1,3.0,cf,wgs84');
	assert.deepEqual(datumFieldTexts(c), ['1.0', '-2.5', '', '', '', '0.1', '3.0']);
	assert.deepEqual(datumFieldTexts(null), ['', '', '', '', '', '', '']);
});

test('the custom dialog: empty fields are 0, a bad number names its field, bounds as Java', () => {
	assert.equal(datumCustomFromFields(['', '', '', '', '', '', ''], false, 'grs80', t).text, '0.0,0.0,0.0,0.0,0.0,0.0,0.0,pv,grs80');
	assert.equal(datumCustomFromFields(['1', 'x', '', '', '', '', ''], false, 'grs80', t).error, 'Y shift (m): a number, for example -446.448');
	assert.equal(datumCustomFromFields(['10001', '', '', '', '', '', ''], false, 'grs80', t).error, 'Shifts up to 10000 m, rotations up to 100 arc seconds, scale up to 1000 ppm.');
	assert.equal(datumCustomFromFields(['1\u00a0', '', '', '', '', '', ''], true, 'airy', t).text, '1.0,0.0,0.0,0.0,0.0,0.0,0.0,cf,airy', 'the dialog trims as Dart (then stores a clean number)');
	assert.ok(datumCustomFromFields(['', '', '', '', '', '', ''], false, 'mars', t).error, 'an ellipsoid Java does not know');
});

test('args: an invalid custom is sent as off; notices', () => {
	assert.deepEqual(datumArgs(get({})), { [PREF_DATUM]: 'off', [PREF_DATUM_CUSTOM]: '' });
	assert.equal(datumArgs(get({ [PREF_DATUM]: 'etrf2014' }))[PREF_DATUM], 'etrf2014');
	assert.equal(datumArgs(get({ [PREF_DATUM]: 'nad83' }))[PREF_DATUM], 'off');
	assert.equal(datumArgs(get({ [PREF_DATUM]: 'custom', [PREF_DATUM_CUSTOM]: '1,2' }))[PREF_DATUM], 'off');
	assert.equal(datumArgs(get({ [PREF_DATUM]: 'custom', [PREF_DATUM_CUSTOM]: '1,2,3,0,0,0,0,pv,wgs84' }))[PREF_DATUM], 'custom');
	assert.equal(datumNotice(get({}), { send: true }, t), null);
	assert.match(datumNotice(get({ [PREF_DATUM]: 'etrf2020' }), { send: true }, t), /transformed to ETRF2020: it is not WGS84/);
	assert.match(datumNotice(get({ [PREF_DATUM]: 'etrf2020' }), { send: false }, t), /Nothing is sent/);
	assert.match(datumNotice(get({ [PREF_DATUM]: 'osgb36' }), { send: true, demo: 'local' }, t), /not transformed/);
	assert.equal(datumNotice(get({ [PREF_DATUM]: 'etrf2020' }), { send: true, id0: 'off' }, t), null, 'the running session\'s own datum wins');
	assert.equal(datumLabel('osgb36', t), 'OSGB36 (Great Britain, Helmert only)');
	assert.equal(datumLabel('x', t), 'Off: WGS84 as received');
	assert.notEqual(datumLabel('custom', (en, a) => trIn('ja', en, a)), 'Custom parameters', 'Japanese');
});

test('geoid texts', () => {
	assert.equal(geoidInfoText(null, t), 'No geoid model imported.');
	assert.equal(geoidInfoText({ rows: 721, cols: 1440, dlat: 0.25, dlon: 0.25, global: true }, t), "721 x 1440 points, 15.0' x 15.0' spacing, whole Earth");
	assert.equal(geoidInfoText({ rows: 10, cols: 10, dlat: 1 / 120, dlon: 1 / 120 }, t), "10 x 10 points, 0.50' x 0.50' spacing");
	assert.equal(geoidInfoText({ rows: '721' }, t), 'No geoid model imported.');
	assert.equal(geoidInfoText({ rows: 1.5, cols: 2, dlat: 1, dlon: 1 }, t), 'No geoid model imported.');
	assert.equal(geoidErrorText('larger than 1 GB', t), 'The file is larger than 1 GB.');
	assert.match(geoidErrorText('not a GTX header', t), /not a GTX/);
	assert.equal(geoidErrorText('anything', t), 'The file could not be read.');
	assert.equal(geoidHas(null), false);
	assert.equal(geoidHas({ rows: 1 }), true);
	assert.equal(geoidHas({ error: 'x' }), false);
});
