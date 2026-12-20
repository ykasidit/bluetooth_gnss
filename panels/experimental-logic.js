// Experimental features (batray_merge phase 4, WP-P1a; the port of lib/experimental.dart): what the developer has not
// confirmed on a real device ships behind one switch, off by default. ONE registry, kept equal to lib/experimental.dart
// and experimental.java by test/experimental_logic.test.mjs. Promoting a feature = `tested: true` in all three. Pure.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.

// one entry per line: the parity test reads this list
export const EXP_FEATURES = [
	{ id: 'ble', name: 'Bluetooth LE receivers', why: 'Not yet tested by the developer with a real Bluetooth LE receiver: the scan, the connection, the receiver battery level and Qstarz receivers (they connect over Bluetooth LE).', tested: false, built: true },
	{ id: 'usb', name: 'USB receivers', why: 'Not yet tested by the developer with a real USB receiver: standard CDC devices and the FTDI, CP210x, PL2303 and CH34x chips.', tested: false, built: true },
	{ id: 'tcp', name: 'Network (TCP) receivers', why: 'Not yet tested by the developer with a real receiver or bridge that sends NMEA over a network.', tested: false, built: true },
	{ id: 'ublox', name: 'u-blox receiver settings', why: 'Sends configuration commands to a u-blox receiver. Not yet tested by the developer on a real u-blox receiver.', tested: false, built: true },
	{ id: 'racebox', name: 'RaceBox receivers', why: 'Not yet tested by the developer with a real RaceBox Mini or Micro: its binary data message over Bluetooth LE, read from a public description of the protocol. Needs Bluetooth LE receivers turned on too.', tested: false, built: true },
	{ id: 'ubx_only', name: 'u-blox receivers without NMEA', why: 'Not yet tested by the developer with a real receiver set to send only u-blox binary messages: the position is made from NAV-PVT (with NAV-DOP and NAV-SAT) while no NMEA RMC arrives.', tested: false, built: true },
	{ id: 'usb_radio', name: 'Corrections from a USB serial radio', why: 'Not yet tested by the developer with a real radio: RTCM corrections read from a second USB serial device and sent to the receiver instead of NTRIP.', tested: false, built: true },
	{ id: 'serial_port', name: 'Device serial ports', why: 'Not yet tested by the developer on a real device: a serial port (/dev/tty*) of a car head unit or similar. Most phones and tablets do not let apps open one.', tested: false, built: true },
	{ id: 'pointperfect', name: 'u-blox PointPerfect corrections', why: 'Not built: u-blox switched off PointPerfect over MQTT on 30 September 2026. Its NTRIP service works with the NTRIP client in Settings > Corrections (RTK / NTRIP).', tested: false, built: false },
	{ id: 'out_udp_bt', name: 'UDP and Bluetooth output', why: 'Sends the receiver\'s NMEA sentences over UDP, and to a device that connects to this phone over Bluetooth (serial port). Not yet tested by the developer with real devices.', tested: false, built: true },
	{ id: 'ntrip_server', name: 'NTRIP server and local caster', why: 'Sends the receiver\'s RTCM corrections to an NTRIP caster, or serves them to NTRIP clients from this phone. Not yet tested by the developer with a real base receiver or caster.', tested: false, built: true },
	{ id: 'ublox_base', name: 'u-blox base station setup', why: 'Survey-in, a fixed base position, RTCM output, raw data (RAWX / SFRBX) and reading settings back on a u-blox receiver. Not yet tested by the developer on a real u-blox receiver.', tested: false, built: true },
	{ id: 'septentrio', name: 'Septentrio receiver setup', why: 'Sends setup commands (rover, NMEA output, corrections input, RTCM output, base) to a Septentrio receiver. Not yet tested by the developer on a real Septentrio receiver.', tested: false, built: true },
];

export const P_EXP_ON = 'exp_on';
export const expPref = (id) => `exp_${id}`;
export const expFeature = (id) => EXP_FEATURES.find((f) => f.id === id) || null;

/** The features listed in Settings: built and not yet confirmed. */
export const EXP_SHOWN = EXP_FEATURES.filter((f) => f.built && !f.tested);

/** Every stored switch (the master and one per listed feature). */
export const EXP_PREF_KEYS = [P_EXP_ON, ...EXP_SHOWN.map((f) => expPref(f.id))];

/** A feature may be used: not in the registry, confirmed, or both switches on (only a real true counts). */
export function expAllowedOf(id, masterOn, featureOn) {
	const f = expFeature(id);
	if (f === null || f.tested)
		return true;
	return masterOn === true && featureOn === true;
}

/** @param {string} id @param {(k: string) => any} get */
export const expAllowed = (id, get) => expAllowedOf(id, get(P_EXP_ON), get(expPref(id)));

/** The ids switched on (master on and the feature on): what the service is told. */
export const expOnIds = (masterOn, get) => (masterOn !== true ? [] : EXP_SHOWN.filter((f) => get(expPref(f.id)) === true).map((f) => f.id));

/** The set_experimental args. @param {(k: string) => any} get */
export function expTell(get) {
	const on = get(P_EXP_ON) === true;
	return { on, ids: expOnIds(on, get) };
}

/** The experimental feature a receiver choice needs, or null (experimental.feature_of). */
export function expFeatureOfSource(source, ble = false) {
	switch (source) {
	case 'usb': return 'usb';
	case 'tcp': return 'tcp';
	case 'serial': return 'serial_port';
	case 'bt': return ble ? 'ble' : null;
	default: return null;
	}
}

/** Why the service did not connect; the same words as experimental.java refusal_text. */
export function expRefusalText(id) {
	const f = expFeature(id);
	return `Not connected: this receiver needs an experimental feature that is turned off (${f ? f.name : id}). Turn it on in Settings > Experimental features.`;
}

/** The trace line of a change: ids and on/off only. */
export const expLogLine = (masterOn, ids) => `experimental: ${masterOn ? 'on' : 'off'}, features on: ${ids.length === 0 ? 'none' : ids.join(',')}`;

/** The line under a choice that is off. */
export const expOffHint = (tr) => tr('Experimental, turned off. Turn it on in Settings > Experimental features.');
