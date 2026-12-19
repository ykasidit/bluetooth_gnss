//! What went wrong in the parser, as counts and short events, for the app's trace log.
//! Pure: the parser fills it, Java takes it (NativeParser.diag) and writes the log.
//! Never sentence text: an NMEA error can quote the sentence, which holds the position.

use std::collections::{BTreeMap, BTreeSet, VecDeque};

/// Events kept between two takes; older ones are counted in `events_dropped`.
pub const EVENTS_MAX: usize = 16;
/// Longest event text.
const EVENT_LEN: usize = 120;

#[derive(Default)]
pub struct Diag {
	pub counts: BTreeMap<&'static str, u64>,
	pub events: VecDeque<String>,
	pub events_dropped: u64,
	/// "kind id" pairs already reported as an event this session
	seen: BTreeSet<String>,
}

pub fn diag_count(d: &mut Diag, kind: &'static str, n: u64) {
	*d.counts.entry(kind).or_insert(0) += n;
}

pub fn diag_event(d: &mut Diag, text: &str) {
	if d.events.len() >= EVENTS_MAX {
		d.events.pop_front();
		d.events_dropped += 1;
	}
	d.events.push_back(clean(text));
}

/// One event the first time `kind` happens on sentence `id` this session, a count every time.
pub fn diag_first(d: &mut Diag, kind: &'static str, id: &str) {
	diag_once(d, kind, id, &format!("first {kind} on {id}"));
}

/// Counts `kind`; logs `text` only the first time `key` is seen this session.
pub fn diag_once(d: &mut Diag, kind: &'static str, key: &str, text: &str) {
	diag_count(d, kind, 1);
	let key = format!("{kind} {key}");
	// bounded: keys are a fixed set of kinds x known ids (unknown ids share one key)
	if d.seen.len() < 256 && d.seen.insert(key) {
		diag_event(d, text);
	}
}

/// A new link: the first-seen events may fire again.
pub fn diag_session(d: &mut Diag) {
	d.seen.clear();
}

/// Counts and events since the last take, as versioned JSON; clears them.
pub fn diag_take(d: &mut Diag) -> String {
	let v = serde_json::json!({
		"v": 1,
		"counts": d.counts,
		"events": d.events,
		"events_dropped": d.events_dropped,
	});
	d.counts.clear();
	d.events.clear();
	d.events_dropped = 0;
	v.to_string()
}

/// Kind of a parse error, from its text (the text itself never leaves the parser).
pub fn error_kind(msg: &str) -> &'static str {
	let m = msg.to_ascii_lowercase();
	if m.contains("checksum") {
		"nmea_checksum"
	} else if m.contains("field format refused") {
		"nmea_refused"
	} else if m.contains("field shape changed") {
		"nmea_shape_changed"
	} else if m.contains("gsv page") {
		"nmea_gsv_page"
	} else if m.contains("unsupported nmea sentence") || m.contains("unknown") {
		"nmea_unsupported"
	} else if m.contains("utf") || m.contains("ascii") {
		"nmea_bad_text"
	} else {
		"nmea_unparsed"
	}
}

/// Printable ASCII, at most EVENT_LEN chars, runs of 4+ digits masked (a value may be a position).
fn clean(text: &str) -> String {
	let mut out = String::new();
	let mut run = String::new();
	let flush = |out: &mut String, run: &mut String| {
		if run.len() >= 4 {
			out.push('#');
		} else {
			out.push_str(run);
		}
		run.clear();
	};
	for c in text.chars() {
		if c.is_ascii_digit() {
			run.push(c);
			continue;
		}
		flush(&mut out, &mut run);
		out.push(if c.is_ascii_graphic() || c == ' ' { c } else { '?' });
	}
	flush(&mut out, &mut run);
	out.chars().take(EVENT_LEN).collect()
}

/// `text` with every run of digits as one '#'.
pub fn digits_masked(text: &str) -> String {
	let mut out = String::new();
	for c in text.chars() {
		if c.is_ascii_digit() {
			if !out.ends_with('#') {
				out.push('#');
			}
		} else {
			out.push(c);
		}
	}
	out
}

/// What a valid sentence says about the fix, for counts only: "rmc_void" (status V),
/// "gga_no_fix" (quality 0), "gll_void", "gsv_no_sats" (0 in view); None otherwise.
pub fn no_fix_kind(pkt: &[u8], id: &str) -> Option<&'static str> {
	let text = std::str::from_utf8(pkt).ok()?;
	let body = text.split('*').next()?;
	let f: Vec<&str> = body.split(',').collect();
	let field = |i: usize| f.get(i).map(|s| s.trim()).unwrap_or("");
	match id {
		"RMC" if field(2) == "V" || field(2).is_empty() => Some("rmc_void"),
		"GGA" if field(6) == "0" || field(6).is_empty() => Some("gga_no_fix"),
		"GLL" if field(6) == "V" || field(1).is_empty() => Some("gll_void"),
		"GSV" if !field(3).is_empty() && field(3).bytes().all(|b| b == b'0') => Some("gsv_no_sats"),
		_ => None,
	}
}

/// Text of a caught panic's payload.
pub fn panic_text(p: &(dyn std::any::Any + Send)) -> String {
	if let Some(s) = p.downcast_ref::<&str>() {
		s.to_string()
	} else if let Some(s) = p.downcast_ref::<String>() {
		s.clone()
	} else {
		"(no message)".to_string()
	}
}

/// Standard sentence ids and proprietary prefixes the trace names; anything else (a damaged id
/// on a noisy link) is "other", so damage cannot use up the first-seen events.
const KNOWN_IDS: &[&str] = &[
	"GGA", "RMC", "GSA", "GSV", "VTG", "GLL", "ZDA", "GST", "GNS", "GBS", "TXT", "DTM", "HDT", "THS", "ROT", "GRS",
];
/// Count key of a taken sentence by its id ("got_GGA", ...), so the trace says which
/// sentences a receiver sends: a trace with fixes and no satellite list could not tell
/// whether any GSV came (R40-4). Ids outside the table are counted under "nmea_ok" only.
pub fn got_kind(id: &str) -> Option<&'static str> {
	const GOT: &[(&str, &str)] = &[
		("GGA", "got_GGA"), ("RMC", "got_RMC"), ("GSA", "got_GSA"), ("GSV", "got_GSV"), ("VTG", "got_VTG"),
		("GLL", "got_GLL"), ("ZDA", "got_ZDA"), ("GST", "got_GST"), ("GNS", "got_GNS"), ("GBS", "got_GBS"),
		("TXT", "got_TXT"), ("DTM", "got_DTM"), ("HDT", "got_HDT"), ("THS", "got_THS"), ("ROT", "got_ROT"),
		("GRS", "got_GRS"),
	];
	GOT.iter().find(|(k, _)| *k == id).map(|(_, v)| *v)
}

const KNOWN_PROPRIETARY: &[&str] = &["PUBX", "PMTK", "PQTM", "PSRF", "PGRM", "PAIR", "PSTM", "PTNL"];

/// Sentence id of a raw NMEA packet: "GGA", a proprietary name ("PUBX", "PMTK001"), else "other".
pub fn sentence_id(pkt: &[u8]) -> String {
	let name: Vec<u8> = pkt.iter().skip(1).take_while(|&&b| b != b',' && b != b'*').take(9).copied().collect();
	if name.first() == Some(&b'P') && name.len() <= 8 && name.iter().all(|b| b.is_ascii_alphanumeric()) {
		let n = String::from_utf8_lossy(&name).into_owned();
		if KNOWN_PROPRIETARY.iter().any(|p| n.starts_with(p)) {
			return n;
		}
		return "other".to_string();
	}
	let id = pkt.get(3..6).unwrap_or(b"");
	let id = String::from_utf8_lossy(id);
	if KNOWN_IDS.contains(&id.as_ref()) {
		id.into_owned()
	} else {
		"other".to_string()
	}
}
