// Review round "log 12" of the trace-log work (commit 56fe8a8), Rust side: no finding.
// The test PASSES on 56fe8a8 and records what was run for this round: what a receiver that
// sends many sentence kinds the parser does not take costs per link, and that nothing of a
// sentence's body reaches an event. The Java finding of this round (L12-J1) rests on the
// last fact pinned here: diag_session() forgets what was told, so every link tells its
// first-seen events again; whether a link is "new" or the 500th try of one outage is the
// caller's knowledge (mechanism low, policy in callers), so the fix belongs in Java.
use crate::diag::{diag_session, diag_take};
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;

fn ck(body: &str) -> String {
	let c = body.bytes().fold(0u8, |a, b| a ^ b);
	format!("${body}*{c:02X}\r\n")
}

fn epoch(t: &str) -> String {
	let mut s = String::new();
	s += &ck(&format!("GNRMC,{t},A,4807.03800,N,01131.00000,E,0.020,,230394,,,A,V"));
	s += &ck("GNVTG,,T,,M,0.020,N,0.037,K,A");
	s += &ck(&format!("GNGGA,{t},4807.03800,N,01131.00000,E,1,12,0.80,545.4,M,46.9,M,,"));
	s += &ck("GNGSA,A,3,01,02,03,04,05,06,07,08,09,10,11,12,1.5,0.8,1.2,1");
	s += &ck("GPGSV,1,1,04,01,40,083,46,02,17,308,41,03,07,344,39,04,22,228,45,1");
	s += &ck(&format!("GNGLL,4807.03800,N,01131.00000,E,{t},A,A"));
	s += &ck(&format!("GNGST,{t},0.5,1.2,0.9,45.0,0.9,1.0,1.5"));
	s += &ck(&format!("GNZDA,{t},23,03,1994,00,00"));
	s += &ck("GNTXT,01,01,02,ANTSTATUS=OK");
	s += &ck(&format!("GNGNS,{t},4807.03800,N,01131.00000,E,AANN,12,0.80,545.4,46.9,,,V"));
	s += &ck(&format!("GNGBS,{t},1.6,1.4,3.2,,,,,,"));
	s += &ck(&format!("GNGRS,{t},1,0.5,0.4,0.3,,,,,,,,,,1,1"));
	s += &ck("GNDTM,W84,,0.0,N,0.0,E,0.0,W84");
	s += &ck("GNTHS,77.52,A");
	s += &ck("GPHDT,77.52,T");
	s += &ck("PGRME,3.1,M,4.2,M,5.2,M");
	s += &ck("PGRMT,GLO VERSION 2.1,,,,,,,,");
	s += &ck("PUBX,03,1,23,-,,,45,010");
	s += &ck("GBGSV,1,1,01,01,40,083,46,1");
	s += &ck("GQGSV,1,1,01,01,40,083,46,1");
	s += &ck("PQTMVER,1,2");
	s += &ck("PUBX,00,101010.00,4807.03800,N,01131.00000,E,545.4,G3,2.1,2.0,0.007,77.52,0.007,,0.92,1.19,0.77,9,0,0");
	s
}

// A receiver set up for survey work and a Garmin-style one in one stream: GST, ZDA, GNS,
// GBS, GRS, DTM, THS, HDT, PGRME, PGRMT (its body names the model and firmware), a QZSS GSV
// and a vendor sentence, around the usual six, for three links of 20 epochs joined
// mid-sentence. Every fix is taken; each link costs one event per kind and sentence id (12
// here, never one per sentence), an event carries the kind and the id only, and a new link
// tells them again.
#[test]
fn l12_checked_many_unsupported_sentences_cost_one_event_per_id_per_link_and_no_body() {
	let mut s = State::new();
	let mut per_link = Vec::new();
	for link in 0..3 {
		diag_session(&mut s.diag);
		feed_and_parse(&mut s, b"7.03800,N,01131.00000,E,1,12,0.80,545.4,M,46.9,M,,*4F\r\n", ProtocolHint::AutoDetectStream);
		let mut fixes = 0;
		let mut events = Vec::new();
		for i in 0..20u32 {
			let t = format!("10{:02}{:02}.00", link, i);
			if feed_and_parse(&mut s, epoch(&t).as_bytes(), ProtocolHint::AutoDetectStream).contains("\"name\":\"RMC\"") {
				fixes += 1;
			}
			let raw = diag_take(&mut s.diag);
			assert!(!raw.contains("4807") && !raw.contains("01131") && !raw.contains("GLO VERSION"), "a sentence body in the diagnostics: {raw}");
			let v: serde_json::Value = serde_json::from_str(&raw).unwrap();
			for e in v["events"].as_array().unwrap() {
				let e = e.as_str().unwrap().to_string();
				assert!(e.len() <= 120 && e.starts_with("first nmea_"), "an event is a kind and an id: {e}");
				events.push(e);
			}
		}
		assert_eq!(fixes, 20, "every fix of link {link} is taken");
		let mut once = events.clone();
		once.sort();
		once.dedup();
		assert_eq!(once.len(), events.len(), "an event is told once per link: {events:?}");
		per_link.push(events);
	}
	println!("L12 checked: events per link {:?}: {:?}", per_link.iter().map(|e| e.len()).collect::<Vec<_>>(), per_link[0]);
	assert!(per_link[0].len() >= 8 && per_link[0].len() <= 16, "one event per unsupported id: {:?}", per_link[0]);
	// GST is read since WP2 (status_fields.rs): no longer an unsupported sentence
	assert!(!per_link[0].iter().any(|e| e.ends_with(" on GST")), "{:?}", per_link[0]);
	// by design: a new link tells them again (the caller knows whether the link is a retry)
	assert_eq!(per_link[1], per_link[0]);
	assert_eq!(per_link[2], per_link[0]);
}
