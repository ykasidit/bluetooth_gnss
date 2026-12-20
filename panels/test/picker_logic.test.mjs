// The receiver chooser's rules (pages/picker-logic.js; lib/connection_reach.dart, receiver_picker.dart).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import * as P from '../pages/picker-logic.js';
import { trIn, LANG_EN } from '../i18n-logic.js';

const T = (en, a) => trIn(LANG_EN, en, a);
const g = (o) => (k) => (k in o ? o[k] : null);

test('sources: experimental ones only with their switch; a saved one that is off opens on Bluetooth', () => {
	assert.equal(P.sourceAllowed('bt', g({})), true);
	assert.equal(P.sourceAllowed('usb', g({})), false);
	assert.equal(P.sourceAllowed('usb', g({ exp_on: true, exp_usb: true })), true);
	assert.equal(P.sourceAllowed('serial', g({ exp_on: true, exp_serial_port: true })), true);
	assert.equal(P.startSource(g({ source: 'tcp' })), 'bt');
	assert.equal(P.startSource(g({ source: 'tcp', exp_on: true, exp_tcp: true })), 'tcp');
	assert.equal(P.startSource(g({ source: 'demo' })), 'bt');
});

test('the BLE scan list: paired, unnamed and unlikely devices left out; UART first, then strongest', () => {
	const [l, p] = P.bleScanResult({ devices: [{ addr: 'A', name: 'Speaker', rssi: -40 }, { addr: 'B', name: 'GNSS 1', rssi: -80 }, { addr: 'C', name: 'Q', nus: true, rssi: -90 },
		{ addr: 'D', name: ' ', nus: true }, { addr: 'E', name: 'GPS x', rssi: -50 }, 'junk', { addr: 'F', name: 'paired GPS' }], problem: '' }, ['F'], T);
	assert.deepEqual(l.map((d) => d.addr), ['C', 'E', 'B']);
	assert.equal(p, null);
	assert.deepEqual(P.bleScanResult(null, [], T), [[], 'The scan gave no answer.']);
	assert.equal(P.bleScanResult({ devices: [], problem: 'Bluetooth is off' }, [], T)[1], 'Bluetooth is off');
});

test('USB lines', () => {
	assert.equal(P.usbDeviceSubtitle({ cdc: true }, T), 'USB serial (standard CDC)');
	assert.equal(P.usbDeviceSubtitle({ chip: 'ftdi', ports: 2 }, T), 'USB serial (FTDI), 2 ports');
	assert.equal(P.usbDeviceSubtitle({ chip: 'x', ports: 0 }, T), 'Not a USB serial device Bluetooth GNSS can drive');
	assert.equal(P.usbDeviceSubtitle({}, T), 'USB serial, may not work: not a standard CDC device or a known chip');
	assert.equal(P.usbName({ product_name: ' u-blox GNSS ' }, T), 'u-blox GNSS');
	assert.equal(P.usbName({}, T), 'USB device');
});
