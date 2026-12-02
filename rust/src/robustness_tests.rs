// Negative-case tests for the JNI path: garbage, truncated and mutated
// streams through feed_and_parse must never panic (a panic in the JNI
// extern "C" fn aborts the app) and must not stall valid output.
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;

const GGA: &[u8] = b"$GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,*47\r\n";
const RMC: &[u8] = b"$GPRMC,123519,A,4807.038,N,01131.000,E,022.4,084.4,230394,003.1,W*6A\r\n";
const GSA: &[u8] = b"$GNGSA,A,3,01,02,03,04,05,06,07,08,,,,,1.5,0.9,1.2*2D\r\n";

// Small deterministic PRNG so the test needs no dependency.
fn rng(seed: &mut u64) -> u64 {
	*seed ^= *seed << 13;
	*seed ^= *seed >> 7;
	*seed ^= *seed << 17;
	*seed
}

fn ubx(class: u8, id: u8, payload: &[u8]) -> Vec<u8> {
	let len = payload.len() as u16;
	let mut f = vec![0xB5, 0x62, class, id, len as u8, (len >> 8) as u8];
	f.extend_from_slice(payload);
	let (mut a, mut b) = (0u8, 0u8);
	for &x in &f[2..] {
		a = a.wrapping_add(x);
		b = b.wrapping_add(a);
	}
	f.push(a);
	f.push(b);
	f
}

fn good_stream() -> Vec<u8> {
	let mut v = Vec::new();
	for _ in 0..20 {
		v.extend_from_slice(GGA);
		v.extend_from_slice(RMC);
		v.extend_from_slice(GSA);
		v.extend(ubx(0x01, 0x07, &[0u8; 92]));
		v.extend(ubx(0x01, 0x35, &[0u8; 8 + 12 * 30]));
	}
	v
}

fn feed_chunks(s: &mut State, data: &[u8], seed: &mut u64) -> usize {
	let mut i = 0;
	let mut objects = 0;
	while i < data.len() {
		let n = 1 + (rng(seed) % 300) as usize;
		let end = (i + n).min(data.len());
		let out = feed_and_parse(s, &data[i..end], ProtocolHint::AutoDetectStream);
		if let Ok(serde_json::Value::Array(a)) = serde_json::from_str(&out) {
			objects += a.len();
		}
		i = end;
	}
	objects
}

#[test]
fn random_garbage_never_panics() {
	let mut seed = 0x9E3779B97F4A7C15u64;
	for _ in 0..200 {
		let mut s = State::new();
		let len = (rng(&mut seed) % 4096) as usize;
		let data: Vec<u8> = (0..len).map(|_| rng(&mut seed) as u8).collect();
		feed_chunks(&mut s, &data, &mut seed);
	}
}

#[test]
fn mutated_streams_never_panic() {
	let base = good_stream();
	let mut seed = 42u64;
	for _ in 0..300 {
		let mut d = base.clone();
		let flips = 1 + rng(&mut seed) % 20;
		for _ in 0..flips {
			let i = (rng(&mut seed) as usize) % d.len();
			match rng(&mut seed) % 4 {
				0 => d[i] = rng(&mut seed) as u8,
				1 => {
					d.remove(i);
				}
				2 => d.insert(i, b"$,*\r\n\xB5\x62"[(rng(&mut seed) % 7) as usize]),
				_ => d.truncate(i),
			}
			if d.is_empty() {
				d.push(b'$');
			}
		}
		let mut s = State::new();
		feed_chunks(&mut s, &d, &mut seed);
	}
}

#[test]
fn qstarz_chunks_never_panic() {
	let mut seed = 7u64;
	let mut s = State::new();
	for _ in 0..2000 {
		let len = (rng(&mut seed) % 24) as usize;
		let mut d: Vec<u8> = (0..len).map(|_| rng(&mut seed) as u8).collect();
		if len > 0 && rng(&mut seed) % 2 == 0 {
			d[0] = 1 + (rng(&mut seed) % 3) as u8;
		}
		feed_and_parse(&mut s, &d, ProtocolHint::QstarzBleChunk);
	}
}

#[test]
fn valid_stream_parses() {
	let mut seed = 1u64;
	let mut s = State::new();
	let n = feed_chunks(&mut s, &good_stream(), &mut seed);
	assert!(n >= 60, "only {n} objects from a clean stream");
}

// A stray '$' with no newline after it must not hold back the fixes that follow.
#[test]
fn stray_dollar_does_not_stall_ubx() {
	let mut s = State::new();
	feed_and_parse(&mut s, b"$", ProtocolHint::AutoDetectStream);
	let mut seed = 3u64;
	let mut d = Vec::new();
	for _ in 0..50 {
		d.extend(ubx(0x01, 0x07, &[0x11u8; 92]));
	}
	let n = feed_chunks(&mut s, &d, &mut seed);
	assert!(n >= 40, "stray '$' swallowed UBX frames: {n} of 50 parsed");
}

// A corrupt UBX length field must not hold back the NMEA that follows.
#[test]
fn bad_ubx_length_does_not_stall_nmea() {
	let mut s = State::new();
	feed_and_parse(&mut s, &[0xB5, 0x62, 0x01, 0x07, 0xFF, 0xFF], ProtocolHint::AutoDetectStream);
	let mut seed = 5u64;
	let mut d = Vec::new();
	for _ in 0..30 {
		d.extend_from_slice(GGA);
	}
	let n = feed_chunks(&mut s, &d, &mut seed);
	assert!(n >= 25, "bad UBX length swallowed NMEA: {n} of 30 parsed");
	assert!(s.buffer.len() < 4096, "buffer grew to {}", s.buffer.len());
}
