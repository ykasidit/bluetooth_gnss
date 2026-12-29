// The stream of one JK BMS link: notifications in, decoded messages out (pure). The framing and the decoders are
// clearevo_engine::jkbms, the ones BatRay's page runs as WebAssembly; this only keeps the bytes between two
// notifications and the firmware version that chooses the frame layout.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
use clearevo_engine::jkbms::{self, json::W};
use serde_json::{json, Value};

/// A notification is at most 512 bytes and the framing keeps under one frame: more means it lost its way.
const BUF_MAX: usize = 4096;
const OTHER_MAX: usize = 40; // a chunk this short with no frame header is the module's own talk (an echo, "AT")

#[derive(Default)]
pub struct Link {
    buf: Vec<u8>,
    sw_major: Option<i32>,
}

/// Decoder JSON -> a value; NaN and the infinities (written as "\u0000NaN" and so on) become null.
fn value(f: impl FnOnce(&mut W)) -> Value {
    let mut b = vec![0u8; 16 * 1024];
    let mut w = W::new(&mut b);
    f(&mut w);
    let mut v: Value = serde_json::from_slice(w.bytes()).unwrap_or(Value::Null);
    clean(&mut v);
    v
}

fn clean(v: &mut Value) {
    match v {
        Value::String(s) if s.starts_with('\0') => *v = Value::Null,
        Value::Array(a) => a.iter_mut().for_each(clean),
        Value::Object(o) => o.values_mut().for_each(clean),
        _ => {}
    }
}

/// One notification: what it completed, in order. [{"k": "info" | "settings" | "data" | "bad" | "note" | "other", ...}]
pub fn feed(l: &mut Link, chunk: &[u8]) -> Value {
    let mut out: Vec<Value> = Vec::new();
    if l.buf.len() + chunk.len() > BUF_MAX {
        l.buf.clear();
        out.push(json!({ "k": "note", "text": "too many bytes without a frame, starting again" }));
    }
    let chunk = &chunk[chunk.len().saturating_sub(BUF_MAX)..];
    l.buf.extend_from_slice(chunk);
    let (mut frames, mut notes) = (Vec::new(), Vec::new());
    let rest = jkbms::feed(&l.buf, |o| frames.push(o), |n| notes.push(n));
    if frames.is_empty() && chunk.len() <= OTHER_MAX && jkbms::find_header(chunk, 0).is_none() {
        let hex: Vec<String> = chunk.iter().map(|b| format!("{b:02x}")).collect();
        out.push(json!({ "k": "other", "hex": hex.join(" ") }));
    }
    for n in notes {
        out.push(json!({ "k": "note", "text": match n {
            jkbms::Note::Checksum => "checksum mismatch, resyncing".to_string(),
            jkbms::Note::Spliced => "spliced frame dropped".to_string(),
            jkbms::Note::Unknown(t) => format!("unknown frame type 0x{t:x}"),
        } }));
    }
    for o in frames {
        let f = &l.buf[o..o + jkbms::FRAME_LEN];
        match f[4] {
            jkbms::FRAME_DEVICE_INFO => {
                let v = value(|w| jkbms::device_info_json(f, w));
                l.sw_major = v["swMajor"].as_f64().map(|x| x as i32);
                out.push(json!({ "k": "info", "v": v }));
            }
            jkbms::FRAME_SETTINGS => out.push(json!({ "k": "settings", "v": value(|w| jkbms::settings_json(f, w)) })),
            jkbms::FRAME_CELL_INFO => {
                let v = value(|w| jkbms::cell_info_json(f, l.sw_major.unwrap_or(jkbms::NO_HINT), w));
                let ok = v["ok"] == json!(true);
                out.push(json!({ "k": if ok { "data" } else { "bad" }, "v": v }));
            }
            _ => {} // the logbook: not decoded
        }
    }
    l.buf.drain(..rest.min(l.buf.len()));
    Value::Array(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn frame(kind: u8, set: &[(usize, &[u8])]) -> Vec<u8> {
        let mut f = vec![0u8; 300];
        f[..4].copy_from_slice(&jkbms::HDR);
        f[4] = kind;
        for (o, b) in set {
            f[*o..*o + b.len()].copy_from_slice(b);
        }
        f[299] = f[..299].iter().fold(0u8, |a, b| a.wrapping_add(*b));
        f
    }
    fn info() -> Vec<u8> {
        frame(3, &[(6, b"JK_PB2A16S20P"), (22, b"19A"), (30, b"19.05"), (46, b"Bank 1")])
    }
    /// 32-slot layout: 14 cells of 3.700 V, 51.800 V, -10.000 A, 55 %.
    fn cells() -> Vec<u8> {
        let mv: Vec<u8> = (0..14).flat_map(|_| 3700u16.to_le_bytes()).collect();
        frame(2, &[(6, &mv), (70, &0x3fffu32.to_le_bytes()), (150, &51800u32.to_le_bytes()), (158, &(-10000i32).to_le_bytes()), (173, &[55])])
    }
    fn kinds(v: &Value) -> Vec<&str> {
        v.as_array().unwrap().iter().map(|e| e["k"].as_str().unwrap()).collect()
    }

    #[test]
    fn a_link_from_the_first_byte_to_a_reading_in_twenty_byte_pieces() {
        let mut l = Link::default();
        let mut all = info();
        all.extend_from_slice(b"AT\r\n");
        all.extend(cells());
        let mut got = Vec::new();
        for c in all.chunks(20) {
            got.extend(feed(&mut l, c).as_array().unwrap().iter().filter(|e| e["k"] != "other").cloned().collect::<Vec<_>>());
        }
        assert_eq!(got.len(), 2, "{got:?}");
        assert_eq!(got[0]["v"]["name"], "Bank 1");
        let d = &got[1]["v"];
        assert_eq!((d["soc"].as_i64(), d["current"].as_f64()), (Some(55), Some(-10.0)));
        assert!((d["packV"].as_f64().unwrap() - 51.8).abs() < 1e-9);
        assert_eq!(d["cells"].as_array().unwrap().len(), 14);
    }

    #[test]
    fn damage_never_makes_a_reading_and_the_next_frame_is_read() {
        let mut l = Link::default();
        feed(&mut l, &info());
        let mut bad = cells();
        bad[150] ^= 1;
        assert!(!kinds(&feed(&mut l, &bad)).contains(&"data"));
        assert_eq!(kinds(&feed(&mut l, &cells())), ["data"]);
    }

    #[test]
    fn the_echo_is_told_and_junk_is_bounded() {
        let mut l = Link::default();
        assert_eq!(kinds(&feed(&mut l, &[0xaa, 0x55, 0x90, 0xeb, 0xc8, 1, 1])), ["other"]);
        for i in 0..200u32 {
            let junk: Vec<u8> = (0..512u32).map(|j| (i.wrapping_mul(31) ^ j.wrapping_mul(17)) as u8).collect();
            feed(&mut l, &junk);
            assert!(l.buf.len() <= BUF_MAX);
        }
        feed(&mut l, &[0u8; 9000]);
        assert_eq!(kinds(&feed(&mut l, &cells())).last(), Some(&"data"));
    }

    #[test]
    fn numbers_that_are_not_numbers_leave_as_null() {
        let mut v = json!({ "a": "\u{0}NaN", "b": ["\u{0}-Infinity", 1.5], "c": "text" });
        clean(&mut v);
        assert_eq!(v, json!({ "a": null, "b": [null, 1.5], "c": "text" }));
    }
}
