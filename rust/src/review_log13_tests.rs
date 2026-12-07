// Review round "log 13" of the trace-log work (commit 5524747), Rust side: no finding.
// The test PASSES on 5524747 and records what was run for this round: the network and USB
// sources hand the parser whatever the other end sends, and a wrong end sends text that
// names hosts, accounts and positions. None of it may reach the diagnostics Java writes.
use crate::diag::{diag_session, diag_take};
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;

// The network source set to the wrong port or the wrong box: a web server's answer, an NTRIP
// caster's sourcetable (stream names, the caster's own host, base positions), a modem's AT
// chatter and a serial console's login prompt with a '$' in it, sent over and over for an
// hour of retries, in chunks that cut lines anywhere. No fix comes out, nothing panics, the
// diagnostics hold counts and at most a few events, and no word of the text.
#[test]
fn l13_checked_a_source_that_is_not_a_receiver_leaves_no_text_in_the_diagnostics() {
	let page = "HTTP/1.1 400 Bad Request\r\nServer: nginx/1.24.0\r\nHost: rtkbase.fritz.box\r\nSet-Cookie: sid=tanaka.h; Path=/\r\n\r\n<html><title>rtkbase.fritz.box</title></html>\r\n";
	let table = "SOURCETABLE 200 OK\r\nSTR;KASAMA_BASE;Kasama;RTCM 3.2;1004(1),1005(10);2;GPS+GLO;SNIP;JPN;36.35;140.46;1;0;sNTRIP;none;B;N;0;\r\nCAS;caster.kasama-farm.example;2101;Farm;Tanaka;0;JPN;36.35;140.46;http://caster.kasama-farm.example\r\nENDSOURCETABLE\r\n";
	let chatter = "AT+CGDCONT=1,\"IP\",\"internet.kasama\"\r\nOK\r\n+CSQ: 21,99\r\nlogin: tanaka\r\n$ cat /etc/hostname\r\nrtkbase\r\n$HOME=/home/tanaka*7F\r\n$GPXXX,36.3456789,N,140.4567891,E*00\r\n";
	let stream = format!("{page}{table}{chatter}").repeat(240);
	let bytes = stream.as_bytes();
	let secrets = ["fritz", "rtkbase", "tanaka", "kasama", "KASAMA", "nginx", "36.35", "36.3456", "140.46", "140.4567", "hostname", "HOME"];
	let mut s = State::new();
	diag_session(&mut s.diag);
	let mut events = Vec::new();
	let mut at = 0;
	let mut n = 0usize;
	while at < bytes.len() {
		let len = 1 + (n * 37 + 11) % 193; // cuts anywhere, deterministic
		let end = (at + len).min(bytes.len());
		let out = feed_and_parse(&mut s, &bytes[at..end], ProtocolHint::AutoDetectStream);
		assert!(!out.contains("\"lat\"") && !out.contains("\"name\":\"RMC\""), "text that is not a receiver's gave a position: {out}");
		at = end;
		n += 1;
		if n % 50 == 0 || at == bytes.len() {
			let raw = diag_take(&mut s.diag);
			for x in secrets {
				assert!(!raw.contains(x), "the diagnostics hold '{x}' of what the other end sent: {raw}");
			}
			let v: serde_json::Value = serde_json::from_str(&raw).unwrap();
			for e in v["events"].as_array().unwrap() {
				events.push(e.as_str().unwrap().to_string());
			}
		}
	}
	println!("L13 checked: {} chunks, {} bytes, events {:?}", n, bytes.len(), events);
	assert!(events.len() <= 8, "an hour of it is a few events, not one per line: {} {:?}", events.len(), events);
	for e in &events {
		assert!(e.len() <= 120, "an event is short: {e}");
	}
}
