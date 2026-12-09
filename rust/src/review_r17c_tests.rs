// Review round R17, reviewer C: the whole feed path fuzzed with mixed NMEA / UBX / RTCM /
// Qstarz bytes, random splits and mutations that keep the checksums.
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::{feed_guarded, State};
use serde_json::Value;

struct Rng(u64);
impl Rng {
	fn next(&mut self) -> u64 {
		self.0 ^= self.0 << 13;
		self.0 ^= self.0 >> 7;
		self.0 ^= self.0 << 17;
		self.0
	}
	fn below(&mut self, n: usize) -> usize {
		(self.next() % n as u64) as usize
	}
}

fn ck(body: &str) -> Vec<u8> {
	let c = body.bytes().fold(0u8, |a, b| a ^ b);
	format!("${body}*{c:02X}\r\n").into_bytes()
}

fn ubx(class: u8, id: u8, payload: &[u8]) -> Vec<u8> {
	let mut f = vec![0xB5, 0x62, class, id, payload.len() as u8, (payload.len() >> 8) as u8];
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

const NMEA: &[&str] = &[
	"GNRMC,095520.00,A,2733.35607,S,15302.15703,E,0.042,084.4,240719,,,A,V",
	"GPRMC,074955.000,A,0641.0037,N,10139.4031,E,0.14,118.40,101223,,,D",
	"GNGGA,095520.00,2733.35607,S,15302.15703,E,4,12,0.60,33.0,M,-13.0,M,1.2,0123",
	"GNGNS,095520.00,2733.35607,S,15302.15703,E,RRNN,12,0.60,33.0,-13.0,1.2,0123,V",
	"GNGSA,A,3,17,05,12,19,09,28,02,06,,,,,1.10,0.49,0.99,1",
	"GNGSA,A,3,81,67,66,79,78,,,,,,,,1.10,0.49,0.99,2",
	"GPGSV,3,1,12,02,30,352,41,05,67,295,38,06,18,039,28,09,03,049,37,1",
	"GPGSV,3,2,12,12,44,295,46,13,32,171,31,15,12,204,32,17,34,106,31,1",
	"GPGSV,3,3,12,19,43,089,27,24,06,235,,25,08,315,,28,06,154,,1",
	"GPGSV,1,1,03,02,30,352,22,05,67,295,23,06,18,039,35,6",
	"GLGSV,1,1,02,66,14,029,43,67,66,046,39,3",
	"GAGSV,1,1,02,01,14,165,18,04,53,180,30,7",
	"GBGSV,1,1,02,05,40,264,,06,54,132,10,B",
	"GNGST,095520.00,1.2,0.9,0.7,45.0,0.011,0.012,0.021",
	"GNVTG,84.4,T,,M,0.206,N,0.382,K,A",
	"GNGLL,2733.35607,S,15302.15703,E,095520.00,A,A",
	"GNZDA,095520.00,24,07,2019,00,00",
	"PUBX,00,035231.00,0641.64673,N,10137.05675,E,19.144,G3,1.2,2.2,0.015,0.00,0.037,,0.51,0.93,0.58,26,0,0",
];

const TOKENS: &[&str] = &[
	"", "nan", "NaN", "inf", "-inf", "-0", "-0.0", "1e999", "1e-999", "99999999999999999999999", "-", ".", "0x10", "+5",
	"é", "0", "00", "9", "360.0", "360.1", "9000.0000", "18000.0000", "240000", "235960.99", "320219", "V", "A", "N", "W",
	"1.", ".5", "65535", "4294967296", "\u{0}", " ", "1,2", "*", "$",
];

fn nav_pvt(rng: &mut Rng, len: usize) -> Vec<u8> {
	let mut p = vec![0u8; len];
	p[0..4].copy_from_slice(&((rng.next() % 604_800_000) as u32).to_le_bytes());
	p[4..6].copy_from_slice(&2026u16.to_le_bytes());
	p[6] = 12;
	p[7] = 9;
	p[8] = 10;
	p[11] = 0x07;
	p[20] = 3;
	p[21] = 0x01 | ((rng.below(3) as u8) << 6);
	p[23] = 12;
	p[24..28].copy_from_slice(&1_015_000_000i32.to_le_bytes());
	p[28..32].copy_from_slice(&137_500_000i32.to_le_bytes());
	p[32..36].copy_from_slice(&50_000i32.to_le_bytes());
	p[36..40].copy_from_slice(&80_000i32.to_le_bytes());
	p[40..44].copy_from_slice(&1500u32.to_le_bytes());
	p[60..64].copy_from_slice(&3000i32.to_le_bytes());
	p[64..68].copy_from_slice(&9_000_000i32.to_le_bytes());
	p[76..78].copy_from_slice(&150u16.to_le_bytes());
	ubx(0x01, 0x07, &p)
}

fn hnr_pvt(rng: &mut Rng) -> Vec<u8> {
	let mut p = vec![0u8; 72];
	p[0..4].copy_from_slice(&((rng.next() % 604_800_000) as u32).to_le_bytes());
	p[4..6].copy_from_slice(&2026u16.to_le_bytes());
	p[6] = 12;
	p[7] = 9;
	p[11] = 0x07;
	p[16] = 3;
	p[17] = 1;
	p[20..24].copy_from_slice(&1_015_000_000i32.to_le_bytes());
	p[24..28].copy_from_slice(&137_500_000i32.to_le_bytes());
	ubx(0x28, 0x00, &p)
}

fn nav_sat(rng: &mut Rng) -> Vec<u8> {
	let n = rng.below(40);
	let mut p = vec![0u8; 8 + 12 * n];
	p[5] = n as u8;
	for i in 0..n {
		let b = 8 + 12 * i;
		p[b] = rng.below(8) as u8;
		p[b + 1] = rng.next() as u8;
		p[b + 2] = rng.below(60) as u8;
		p[b + 3] = rng.next() as u8;
		p[b + 4..b + 6].copy_from_slice(&(rng.next() as i16).to_le_bytes());
		p[b + 8] = rng.next() as u8;
	}
	ubx(0x01, 0x35, &p)
}

fn mon_ver() -> Vec<u8> {
	let mut p = vec![0u8; 40 + 60];
	p[..9].copy_from_slice(b"EXT CORE ");
	p[30..38].copy_from_slice(b"00190000");
	p[40..50].copy_from_slice(b"FWVER=HPG ");
	p[70..82].copy_from_slice(b"MOD=ZED-F9P\0");
	ubx(0x0A, 0x04, &p)
}

fn rtcm(rng: &mut Rng) -> Vec<u8> {
	let n = rng.below(60);
	let mut f = vec![0xD3, 0, n as u8];
	for _ in 0..n + 3 {
		f.push(rng.next() as u8);
	}
	f
}

fn one(rng: &mut Rng) -> Vec<u8> {
	match rng.below(16) {
		0 => nav_pvt(rng, 92),
		1 => nav_pvt(rng, 84),
		2 => hnr_pvt(rng),
		3 => nav_sat(rng),
		4 => {
			let mut p = vec![0u8; 18];
			p[0..4].copy_from_slice(&((rng.next() % 604_800_000) as u32).to_le_bytes());
			p[10] = 120;
			p[12] = 80;
			ubx(0x01, 0x04, &p)
		}
		5 => mon_ver(),
		6 => {
			let mut p = vec![0u8; 80];
			p[20] = 3;
			p[21] = 1;
			ubx(0xFF, 0x01, &p)
		}
		7 => rtcm(rng),
		_ => {
			let s = NMEA[rng.below(NMEA.len())];
			ck(s)
		}
	}
}

/// A frame damaged in a way that keeps its checksum (so it reaches the field parsers).
fn mutate(rng: &mut Rng, frame: &[u8]) -> Vec<u8> {
	if frame.first() == Some(&b'$') {
		let text = String::from_utf8_lossy(frame);
		let body = text.trim().trim_start_matches('$');
		let body = body.rsplit_once('*').map_or(body, |(b, _)| b);
		let mut f: Vec<String> = body.split(',').map(str::to_string).collect();
		for _ in 0..1 + rng.below(3) {
			let i = rng.below(f.len());
			match rng.below(6) {
				0 => {
					f.remove(i);
				}
				1 => f.insert(i, TOKENS[rng.below(TOKENS.len())].to_string()),
				2 => {
					let x = f[i].clone();
					f.insert(i, x);
				}
				3 if !f[i].is_empty() => {
					let mut b = f[i].clone().into_bytes();
					let k = rng.below(b.len());
					b[k] = b"0123456789.-,AVNSEW"[rng.below(19)];
					f[i] = String::from_utf8_lossy(&b).into_owned();
				}
				_ => f[i] = TOKENS[rng.below(TOKENS.len())].to_string(),
			}
			if f.is_empty() {
				f.push(String::new());
			}
		}
		return ck(&f.join(","));
	}
	if frame.len() > 8 && frame[0] == 0xB5 {
		let mut payload = frame[6..frame.len() - 2].to_vec();
		match rng.below(4) {
			0 if !payload.is_empty() => {
				let cut = rng.below(payload.len());
				payload.truncate(cut);
			}
			1 => payload.extend((0..rng.below(40)).map(|_| rng.next() as u8)),
			_ => {
				for _ in 0..1 + rng.below(6) {
					if payload.is_empty() {
						break;
					}
					let k = rng.below(payload.len());
					payload[k] = [0u8, 0xFF, 0x7F, 0x80, rng.next() as u8][rng.below(5)];
				}
			}
		}
		return ubx(frame[2], frame[3], &payload);
	}
	let mut v = frame.to_vec();
	if !v.is_empty() {
		let k = rng.below(v.len());
		v[k] = rng.next() as u8;
	}
	v
}

fn nulls(v: &Value, path: &str, out: &mut Vec<String>) {
	match v {
		Value::Null => out.push(path.to_string()),
		Value::Object(m) => m.iter().for_each(|(k, x)| nulls(x, &format!("{path}.{k}"), out)),
		Value::Array(a) => a.iter().enumerate().for_each(|(i, x)| nulls(x, &format!("{path}[{i}]"), out)),
		_ => {}
	}
}

fn check_state(o: &Value) {
	for key in ["state", "pvt_state"] {
		let Some(st) = o.get(key) else { continue };
		if st["status"] == "Valid" || st["status"] == "Autonomous" || st["status"] == "Differential" {
			let (la, lo) = (st["lat"].as_f64(), st["lon"].as_f64());
			if key == "pvt_state" {
				assert!(la.is_some() && lo.is_some(), "a valid binary fix has its position: {st}");
			}
			if let (Some(la), Some(lo)) = (la, lo) {
				assert!(la.abs() <= 90.0 && lo.abs() <= 180.0, "{st}");
			}
		}
		for k in ["gst_rms", "gst_lat_sd", "gst_lon_sd", "gst_alt_sd", "diff_age_s", "pvt_hacc_m", "pvt_vacc_m"] {
			if let Some(v) = st.get(k) {
				assert!(v.as_f64().is_some_and(|x| x.is_finite() && x >= 0.0), "{k} = {v}");
			}
		}
		if let Some(c) = st.get("true_course").and_then(Value::as_f64) {
			assert!((0.0..=360.0).contains(&c), "course {c}");
		}
		if let Some(s) = st.get("speed_over_ground").and_then(Value::as_f64) {
			assert!(s >= 0.0, "speed {s}");
		}
		if key == "pvt_state" {
			let mut n = Vec::new();
			nulls(st, "pvt_state", &mut n);
			assert!(n.is_empty(), "null (NaN) values: {n:?}");
		}
		if let Some(sats) = st.get("sats") {
			let mut n = Vec::new();
			nulls(sats, "sats", &mut n);
			assert!(n.is_empty(), "null (NaN) values: {n:?}");
		}
	}
}

fn run(seed: u64, rounds: usize) {
	let mut rng = Rng(seed);
	let mut s = State::new();
	let mut pending: Vec<u8> = Vec::new();
	for _ in 0..rounds {
		let f = one(&mut rng);
		let f = match rng.below(10) {
			0..=4 => mutate(&mut rng, &f),
			5 => {
				// raw link damage: bytes dropped, checksum left as it was
				let mut v = f.clone();
				if v.len() > 4 {
					let a = rng.below(v.len() - 2);
					let n = 1 + rng.below(3.min(v.len() - a - 1));
					v.drain(a..a + n);
				}
				v
			}
			_ => f,
		};
		pending.extend_from_slice(&f);
		while pending.len() > 200 || (!pending.is_empty() && rng.below(3) == 0) {
			let n = (1 + rng.below(120)).min(pending.len());
			let chunk: Vec<u8> = pending.drain(..n).collect();
			let hint = if rng.below(50) == 0 { ProtocolHint::QstarzBleChunk } else { ProtocolHint::AutoDetectStream };
			let out = feed_guarded(&mut s, &chunk, hint, feed_and_parse);
			let v: Value = serde_json::from_str(&out).unwrap_or_else(|e| panic!("not JSON ({e}): {out}"));
			for o in v.as_array().expect("an array") {
				check_state(o);
			}
		}
		assert!(s.buffer.len() <= 8192 + 8 + 2048, "buffer {}", s.buffer.len());
		assert!(s.params.len() <= crate::nmea_parser::PARAMS_MAX + 64, "params {}", s.params.len());
		assert!(s.shapes.keys() <= crate::nmea_parser::SHAPE_KEYS_MAX, "shape keys {}", s.shapes.keys());
		assert!(s.qstarz_buf.len() <= 4);
	}
	let p = s.diag.counts.get("panic").copied().unwrap_or(0);
	assert_eq!(p, 0, "seed {seed}: parser panics caught (each resets the parser): {:?}", s.diag.events);
}

#[test]
fn r17c_fuzz_mixed_stream_never_panics_and_values_stay_sane() {
	for seed in 1..=40u64 {
		run(seed.wrapping_mul(0x9E37_79B9_7F4A_7C15) | 1, 4000);
	}
}
