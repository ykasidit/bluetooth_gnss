// Accuracy and status values (WP2): GST, GGA age/station, UBX MON-VER, packet counts.
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::status_fields::{mon_ver_json, MON_VER_EXT, MON_VER_HEAD};
use crate::State;
use serde_json::Value;

fn ck(body: &str) -> String {
    let c = body.bytes().fold(0u8, |a, b| a ^ b);
    format!("${body}*{c:02X}\r\n")
}

fn objs(s: &mut State, bytes: &[u8]) -> Vec<Value> {
    let out = feed_and_parse(s, bytes, ProtocolHint::AutoDetectStream);
    match serde_json::from_str(&out).unwrap_or(Value::Null) {
        Value::Array(a) => a,
        _ => vec![],
    }
}

fn feed(s: &mut State, body: &str) -> Vec<Value> {
    objs(s, ck(body).as_bytes())
}

fn rmc(s: &mut State, i: usize) -> Value {
    let out = feed(
        s,
        &format!("GPRMC,1000{i:02}.00,A,4807.0380,N,01131.0000,E,0.5,84.4,031226,,,A"),
    );
    assert_eq!(out.len(), 1);
    out[0]["state"].clone()
}

fn gst(s: &mut State, i: usize, f: &str) -> Vec<Value> {
    feed(s, &format!("GPGST,1000{i:02}.00,{f}"))
}

#[test]
fn gst_values_reach_the_rmc_state() {
    let mut s = State::new();
    let o = gst(&mut s, 0, "1.8,2.1,1.2,45.0,1.7,1.3,2.2");
    assert_eq!(o.len(), 1, "a GST is an object, not an error");
    let st = rmc(&mut s, 0);
    assert_eq!(st["gst_rms"], 1.8);
    assert_eq!(st["gst_lat_sd"], 1.7);
    assert_eq!(st["gst_lon_sd"], 1.3);
    assert_eq!(st["gst_alt_sd"], 2.2);
    assert_eq!(st["status_keys_v"], 1);
}

#[test]
fn gst_empty_fields_stay_absent_never_zero() {
    let mut s = State::new();
    gst(&mut s, 0, ",,,,1.7,1.3,");
    let st = rmc(&mut s, 0);
    assert!(st.get("gst_rms").is_none(), "{st}");
    assert!(st.get("gst_alt_sd").is_none(), "{st}");
    assert_eq!(st["gst_lat_sd"], 1.7);
    // a later GST without the lat sigma removes the old value
    gst(&mut s, 1, "1.0,,,,,1.3,2.0");
    let st = rmc(&mut s, 1);
    assert!(
        st.get("gst_lat_sd").is_none(),
        "an old value must not stay: {st}"
    );
    assert_eq!(st["gst_alt_sd"], 2.0);
}

#[test]
fn gst_after_rmc_counts_for_the_next_epoch_and_expires_when_it_stops() {
    let mut s = State::new();
    rmc(&mut s, 0);
    gst(&mut s, 0, "1.8,,,,1.7,1.3,2.2"); // this receiver puts GST after RMC
    assert_eq!(rmc(&mut s, 1)["gst_lat_sd"], 1.7);
    assert_eq!(rmc(&mut s, 2)["gst_lat_sd"], 1.7, "kept over one epoch");
    // by the receiver's time since R22-B1: kept while under 5 s old, gone after
    assert_eq!(rmc(&mut s, 5)["gst_lat_sd"], 1.7);
    let st = rmc(&mut s, 6);
    assert!(
        st.get("gst_lat_sd").is_none(),
        "GST stopped: the value must go: {st}"
    );
    assert!(st.get("ANY_gst_lat_sd").is_none());
}

#[test]
fn damaged_gst_is_refused_and_sets_nothing() {
    for bad in [
        "1.8,,,,-1.7,1.3,2.2", // negative sigma
        "1.8,,,,1.7,1.3",      // truncated
        "1.8,,,,1.7,1.3,2.2x",
        "1.8,,,400.0,1.7,1.3,2.2", // orientation past 360
        "1.8,,,,1..7,1.3,2.2",
    ] {
        let mut s = State::new();
        let o = gst(&mut s, 0, bad);
        assert!(o.is_empty(), "refused: {bad}");
        let st = rmc(&mut s, 0);
        assert!(
            st.get("gst_lat_sd").is_none() && st.get("gst_rms").is_none(),
            "{bad}: {st}"
        );
        assert!(
            st["rx_bad"].as_u64().unwrap() >= 1,
            "counted as damage: {bad}"
        );
    }
    // bad time field
    let mut s = State::new();
    assert!(feed(&mut s, "GPGST,1000.00,1.8,,,,1.7,1.3,2.2").is_empty());
    // garbage and a truncated line never panic
    let mut s = State::new();
    objs(
        &mut s,
        b"$GPGST,\r\n$GPGST*00\r\n$GPGST,1,2,3,4,5,6,7,8,9,10*\r\n",
    );
    objs(&mut s, ck("GPGST").as_bytes());
    objs(&mut s, ck("GPGST,,,,,,,,").as_bytes());
    assert!(rmc(&mut s, 0).get("gst_rms").is_none());
}

#[test]
fn gst_time_shape_change_is_refused_once_then_taken() {
    let mut s = State::new();
    gst(&mut s, 0, "1.8,,,,1.7,1.3,2.2");
    rmc(&mut s, 0);
    // time printed with three decimals now (a splice, or a reconfigured receiver)
    assert!(
        feed(&mut s, "GPGST,100001.000,1.8,,,,1.5,1.3,2.2").is_empty(),
        "refused once"
    );
    assert_eq!(
        rmc(&mut s, 1)["gst_lat_sd"],
        1.7,
        "the earlier value, one epoch"
    );
    assert_eq!(
        feed(&mut s, "GPGST,100002.000,1.8,,,,1.4,1.3,2.2").len(),
        1,
        "taken on the second"
    );
    assert_eq!(rmc(&mut s, 2)["gst_lat_sd"], 1.4);
}

#[test]
fn gga_age_and_station() {
    let mut s = State::new();
    feed(
        &mut s,
        "GPGGA,100000.00,4807.0380,N,01131.0000,E,4,12,0.6,545.4,M,46.9,M,1.2,0031",
    );
    let st = rmc(&mut s, 0);
    assert_eq!(st["diff_age_s"], 1.2);
    assert_eq!(st["diff_station"], 31);
    // no corrections: both fields empty -> both keys gone
    feed(
        &mut s,
        "GPGGA,100001.00,4807.0380,N,01131.0000,E,1,12,0.6,545.4,M,46.9,M,,",
    );
    let st = rmc(&mut s, 1);
    assert!(
        st.get("diff_age_s").is_none() && st.get("diff_station").is_none(),
        "{st}"
    );
    // out of range / malformed: absent, GGA still taken
    for (age, stn) in [("-1.0", "2000"), ("1.x", "12a"), ("", "10234")] {
        let mut s = State::new();
        let o = feed(
            &mut s,
            &format!(
                "GPGGA,100000.00,4807.0380,N,01131.0000,E,2,12,0.6,545.4,M,46.9,M,{age},{stn}"
            ),
        );
        assert_eq!(o.len(), 1, "GGA itself is fine");
        let st = rmc(&mut s, 0);
        assert!(
            st.get("diff_age_s").is_none() && st.get("diff_station").is_none(),
            "{age} {stn}: {st}"
        );
    }
    // a GGA without fields 13/14 at all (short old receivers) leaves them absent
    let mut s = State::new();
    feed(
        &mut s,
        "GPGGA,100000.00,4807.0380,N,01131.0000,E,1,12,0.6,545.4,M,46.9,M",
    );
    assert!(rmc(&mut s, 0).get("diff_age_s").is_none());
}

fn ubx(class: u8, id: u8, payload: &[u8]) -> Vec<u8> {
    let len = payload.len() as u16;
    let mut f = vec![0xB5, 0x62, class, id, (len & 0xFF) as u8, (len >> 8) as u8];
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

fn field(s: &str, n: usize) -> Vec<u8> {
    let mut v = s.as_bytes().to_vec();
    v.resize(n, 0);
    v
}

fn mon_ver(sw: &str, hw: &str, ext: &[&str]) -> Vec<u8> {
    let mut p = field(sw, 30);
    p.extend(field(hw, 10));
    for e in ext {
        p.extend(field(e, MON_VER_EXT));
    }
    p
}

#[test]
fn mon_ver_model_and_firmware() {
    let p = mon_ver(
        "EXT CORE 1.00 (f10c36)",
        "00190000",
        &[
            "ROM BASE 0x118B2060",
            "FWVER=HPG 1.32",
            "PROTVER=27.31",
            "MOD=ZED-F9P",
            "GPS;GLO;GAL;BDS",
            "SBAS;QZSS",
        ],
    );
    let mut s = State::new();
    let o = objs(&mut s, &ubx(0x0A, 0x04, &p));
    assert_eq!(o.len(), 1);
    assert_eq!(o[0]["ubx_type"], "MON-VER");
    let st = rmc(&mut s, 0);
    assert_eq!(st["rx_model"], "ZED-F9P");
    assert_eq!(st["rx_fw"], "HPG 1.32");
    assert_eq!(st["rx_hw"], "00190000");
    assert_eq!(st["rx_protver"], "27.31");
    // still there later in the link
    assert_eq!(rmc(&mut s, 5)["rx_model"], "ZED-F9P");
    // an M8 without extensions: firmware = the software version, no model
    let m = mon_ver_json(&mon_ver("ROM CORE 3.01 (107888)", "00080000", &[])).unwrap();
    assert_eq!(m["rx_fw"], "ROM CORE 3.01 (107888)");
    assert!(m.get("rx_model").is_none());
}

#[test]
fn mon_ver_damaged_is_refused() {
    assert!(mon_ver_json(&[0u8; MON_VER_HEAD - 1]).is_err(), "truncated");
    assert!(
        mon_ver_json(&[0u8; MON_VER_HEAD + 7]).is_err(),
        "partial extension"
    );
    let mut p = mon_ver("ROM CORE 3.01", "00080000", &["MOD=NEO-M8N"]);
    p[3] = 0xFF;
    assert!(mon_ver_json(&p).is_err(), "not printable text");
    assert!(
        mon_ver_json(&vec![b'A'; MON_VER_HEAD + 40 * MON_VER_EXT]).is_err(),
        "too many extensions"
    );
    // through the stream: nothing set, no panic
    let mut s = State::new();
    objs(&mut s, &ubx(0x0A, 0x04, &[0x41; 17]));
    let st = rmc(&mut s, 0);
    assert!(st.get("rx_model").is_none() && st.get("rx_fw").is_none());
    // all zero text: empty strings are not passed on
    let m = mon_ver_json(&[0u8; MON_VER_HEAD]).unwrap();
    assert!(m.get("rx_fw").is_none() && m.get("rx_hw").is_none());
}

#[test]
fn packet_counts() {
    let mut s = State::new();
    feed(&mut s, "GPGSA,A,3,02,05,12,,,,,,,,,,1.8,0.9,1.5");
    objs(&mut s, b"$GPGSA,A,3,02,05,12,,,,,,,,,,1.8,0.9,1.5*00\r\n"); // bad checksum
    let st = rmc(&mut s, 0);
    assert_eq!(st["rx_pkts"], 3);
    assert_eq!(st["rx_bad"], 1);
    // a reset (new link) starts again
    s.reset();
    assert_eq!(rmc(&mut s, 1)["rx_pkts"], 1);
}
