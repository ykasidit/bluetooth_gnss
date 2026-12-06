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
	diag_count(d, kind, 1);
	let key = format!("{kind} {id}");
	// bounded: ids are 3 letters or a UBX class-id pair, kinds a fixed set
	if d.seen.len() < 256 && d.seen.insert(key) {
		diag_event(d, &format!("first {kind} on {id}"));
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

/// Sentence id ("GGA") of a raw NMEA packet, "?" when it has none.
pub fn sentence_id(pkt: &[u8]) -> String {
	let id = pkt.get(3..6).unwrap_or(b"");
	if id.len() == 3 && id.iter().all(|b| b.is_ascii_uppercase()) {
		String::from_utf8_lossy(id).into_owned()
	} else {
		"?".to_string()
	}
}
