#![allow(warnings)]
// Bluetooth GNSS's native glue: the JNI entry points of NativeParser and the serial-port
// syscalls. Every parser lives in clearevo_engine (clearevo_online_tools, rust/engine), pinned
// by git revision in Cargo.toml; this crate holds no parsing.
pub mod serial_port;

extern crate jni;

use std::sync::{LazyLock, Mutex};
use clearevo_engine::protocol::ProtocolHint;
use clearevo_engine::parser::feed_and_parse;
use clearevo_engine::{diag, feed_guarded, inspect, State};
use jni::JNIEnv;
use jni::objects::{JClass};
use jni::sys::{jbyteArray, jint, jstring};

static CONTEXT: LazyLock<Mutex<State>> = LazyLock::new(|| {
    let mut s = State::new();
    s.diag.insp = Some(Box::default()); // live data: every line and what it did
    Mutex::new(s)
});

// Live data (clearevo_engine::inspect): the last lines, memory only. Lock order: CONTEXT, then this; nothing takes them
// the other way.
static LIVE: LazyLock<Mutex<inspect::Ring>> = LazyLock::new(|| Mutex::new(inspect::Ring::default()));

fn now_ms() -> u64 {
    std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).map_or(0, |d| d.as_millis() as u64)
}

/// `f` over the ring once it holds every row the parser has made, in the order of arrival.
fn live<T>(f: impl FnOnce(&mut inspect::Ring) -> T) -> T {
    let mut ctx = CONTEXT.lock().unwrap_or_else(|e| e.into_inner());
    let mut ring = LIVE.lock().unwrap_or_else(|e| e.into_inner());
    live_move(&mut ctx, &mut ring);
    drop(ctx); // reading many rows must not hold the parser back
    f(&mut ring)
}

fn live_move(ctx: &mut State, ring: &mut inspect::Ring) {
    if let Some(p) = ctx.diag.insp.as_mut() {
        inspect::ring_add(ring, inspect::take(p));
    }
}

#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_feed_1bytes(
    env: JNIEnv,
    _class: JClass,
    byte_array: jbyteArray,
    nread: jint,
    protocol_hint: jint,
) -> jstring {
    // nothing here may panic: outside feed_guarded a panic aborts the app (a null array, a
    // length the array does not have: "[]", as a parse that found nothing)
    let byte_vec: Vec<u8> = match env.convert_byte_array(byte_array) {
        Ok(v) => v,
        Err(_) => return empty_or_null(&env),
    };
    let Some(data) = usize::try_from(nread).ok().and_then(|n| byte_vec.get(..n)) else {
        return empty_or_null(&env);
    };
    let hint = ProtocolHint::from_i32(protocol_hint).unwrap_or(ProtocolHint::AutoDetectStream);
    // a poisoned lock only means an earlier parse panicked; feed_guarded reset the state
    let mut ctx = CONTEXT.lock().unwrap_or_else(|e| e.into_inner());
    if let Some(p) = ctx.diag.insp.as_mut() {
        p.now_ms = now_ms();
    }
    let json_str = feed_guarded(&mut ctx, data, hint, feed_and_parse);
    live_move(&mut ctx, &mut LIVE.lock().unwrap_or_else(|e| e.into_inner()));
    env.new_string(json_str).map(|s| s.into_inner()).unwrap_or(std::ptr::null_mut())
}

fn empty_or_null(env: &JNIEnv) -> jstring {
    env.new_string("[]").map(|s| s.into_inner()).unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_reset(
    _env: JNIEnv,
    _class: JClass,
) {
    let mut ctx = CONTEXT.lock().unwrap_or_else(|e| e.into_inner());
    if let Some(p) = ctx.diag.insp.as_mut() {
        p.now_ms = now_ms(); // the row "values start again" is of this moment
    }
    ctx.reset();
    ctx.buffer.clear(); // bytes from the previous connection must not prefix the next
    diag::diag_session(&mut ctx.diag);
}

/// Parser diagnostics since the last call (diag.rs), JSON; the caller logs them.
#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_diag(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    let mut ctx = CONTEXT.lock().unwrap_or_else(|e| e.into_inner());
    let json = diag::diag_take(&mut ctx.diag);
    drop(ctx);
    env.new_string(json).map(|s| s.into_inner()).unwrap_or(std::ptr::null_mut())
}

/// Live data rows (inspect.rs ring_rows): after >= 0 the ones behind it, else the newest in front of `before`.
#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_live_1rows(env: JNIEnv, _class: JClass, after: jni::sys::jlong, before: jni::sys::jlong, max: jint) -> jstring {
    live_json(&env, |g| inspect::ring_rows(g, after, before, max.clamp(0, LIVE_ROWS_MAX) as usize))
}

/// The rows a viewer of a live share gets, at most `bytes` of JSON (inspect.rs ring_share).
#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_live_1share(env: JNIEnv, _class: JClass, after: jni::sys::jlong, floor: jni::sys::jlong, bytes: jint) -> jstring {
    live_json(&env, |g| inspect::ring_share(g, after, floor, bytes.max(0) as usize))
}

const LIVE_ROWS_MAX: jint = 5000;

fn live_json(env: &JNIEnv, f: impl FnOnce(&mut inspect::Ring) -> serde_json::Value) -> jstring {
    let s = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| live(f).to_string())).unwrap_or_else(|_| "{}".to_string());
    env.new_string(s).map(|s| s.into_inner()).unwrap_or(std::ptr::null_mut())
}

/// Bytes that did not come from the receiver: what 1 = corrections in, 2 = sent to the receiver, 3 = sent to the caster.
#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_live_1bytes(env: JNIEnv, _class: JClass, what: jint, data: jbyteArray) {
    let Ok(b) = env.convert_byte_array(data) else { return };
    let now = now_ms();
    let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
        live(|g| match what {
            1 => inspect::ring_corr(g, &b, now),
            2 => inspect::ring_sent(g, "tx", &b, now),
            3 => inspect::ring_sent(g, "up", &b, now),
            _ => {}
        })
    }));
}

/// A line about the link itself ("connected", "link lost").
#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_live_1event(env: JNIEnv, _class: JClass, id: jni::objects::JString) {
    let Ok(id) = env.get_string(id) else { return };
    let id: String = id.into();
    let now = now_ms();
    let _ = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| live(|g| inspect::ring_shell(g, "ev", "ev", &id, "", 0, now))));
}

#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_live_1clear(_env: JNIEnv, _class: JClass) {
    live(inspect::ring_clear);
}

// Device serial ports (serial_port.rs): fd or -errno, bytes or 0 (timeout) or -errno.
// Every error path returns a number: nothing here may panic across JNI.
#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_serial_1open(
    env: JNIEnv,
    _class: JClass,
    path: jni::objects::JString,
    baud: jint,
) -> jint {
    let p: String = match env.get_string(path) {
        Ok(s) => s.into(),
        Err(_) => return -(libc::EINVAL),
    };
    if baud <= 0 {
        return -(libc::EINVAL);
    }
    match serial_port::open(&p, baud as u32) {
        Ok(fd) => fd,
        Err(e) => -e,
    }
}

#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_serial_1read(
    env: JNIEnv,
    _class: JClass,
    fd: jint,
    buf: jbyteArray,
    timeout_ms: jint,
) -> jint {
    let len = match env.get_array_length(buf) {
        Ok(n) if n > 0 => (n as usize).min(64 * 1024),
        _ => return -(libc::EINVAL),
    };
    let mut tmp = vec![0u8; len];
    let n = serial_port::read(fd, &mut tmp, timeout_ms);
    if n > 0 {
        let signed: Vec<i8> = tmp[..n as usize].iter().map(|&b| b as i8).collect();
        if env.set_byte_array_region(buf, 0, &signed).is_err() {
            return -(libc::EIO);
        }
    }
    n
}

#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_serial_1write(
    env: JNIEnv,
    _class: JClass,
    fd: jint,
    buf: jbyteArray,
    len: jint,
    timeout_ms: jint,
) -> jint {
    let data = match env.convert_byte_array(buf) {
        Ok(d) => d,
        Err(_) => return -(libc::EINVAL),
    };
    let n = (len.max(0) as usize).min(data.len());
    serial_port::write(fd, &data[..n], timeout_ms)
}

#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_serial_1close(
    _env: JNIEnv,
    _class: JClass,
    fd: jint,
) -> jint {
    serial_port::close(fd)
}

// The view state (clearevo_engine::view, batray_merge phase 3/4): one per process, fed by the
// service with every event, its 1 s tick and the session resets; the web screen reads view_json
// when view_version moved. Nothing here may panic across JNI: a panic resets the view.
static VIEW: LazyLock<Mutex<clearevo_engine::view::View>> = LazyLock::new(|| Mutex::new(clearevo_engine::view::view_new()));
static VIEW_VERSION: std::sync::atomic::AtomicI64 = std::sync::atomic::AtomicI64::new(0);

fn view_guarded(f: impl FnOnce(&mut clearevo_engine::view::View)) {
    let mut v = VIEW.lock().unwrap_or_else(|e| e.into_inner());
    if std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| f(&mut v))).is_err() {
        *v = clearevo_engine::view::view_new();
    }
    VIEW_VERSION.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
}

/// One engine event as JSON (view_feed.json_of keeps Java's int / double apart); 0 = taken,
/// -1 = not a JSON object (nothing changed).
#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_view_1event(
    env: JNIEnv,
    _class: JClass,
    json: jni::objects::JString,
    now_ms: jni::sys::jlong,
) -> jint {
    let Ok(s) = env.get_string(json) else { return -1 };
    let s: String = s.into();
    match serde_json::from_str::<serde_json::Value>(&s) {
        Ok(serde_json::Value::Object(ev)) => {
            view_guarded(|v| clearevo_engine::view::view_event(v, &ev, now_ms));
            0
        }
        _ => -1,
    }
}

#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_view_1tick(
    _env: JNIEnv,
    _class: JClass,
    now_ms: jni::sys::jlong,
) {
    view_guarded(|v| clearevo_engine::view::view_tick(v, now_ms));
}

/// what: 1 = status (connect, link lost), 2 = plot (a new session), 3 = both.
#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_view_1reset(
    _env: JNIEnv,
    _class: JClass,
    what: jint,
) {
    view_guarded(|v| {
        if what & 1 != 0 {
            clearevo_engine::view::view_reset_status(v);
        }
        if what & 2 != 0 {
            clearevo_engine::view::view_reset_plot(v);
        }
    });
}

#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_view_1json(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    let v = VIEW.lock().unwrap_or_else(|e| e.into_inner());
    let out = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| clearevo_engine::view::view_json(&v).to_string())).unwrap_or_else(|_| "{}".to_string());
    drop(v);
    env.new_string(out).map(|s| s.into_inner()).unwrap_or(std::ptr::null_mut())
}

/// The map's track (which 1) or the plot's samples (2) after the reader's cursor: view_rows JSON,
/// "{}" for another `which` or a panic.
#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_view_1rows(
    env: JNIEnv,
    _class: JClass,
    which: jint,
    after_ms: jni::sys::jlong,
) -> jstring {
    let v = VIEW.lock().unwrap_or_else(|e| e.into_inner());
    let out = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| match which {
        1 => clearevo_engine::view_rows::view_track_rows(&v, after_ms, clearevo_engine::view_rows::ROWS_MAX).to_string(),
        2 => clearevo_engine::view_rows::view_samples_rows(&v, after_ms, clearevo_engine::view_rows::ROWS_MAX).to_string(),
        _ => "{}".to_string(),
    }))
    .unwrap_or_else(|_| "{}".to_string());
    drop(v);
    env.new_string(out).map(|s| s.into_inner()).unwrap_or(std::ptr::null_mut())
}

/// The map's Clear track (which 1), the plot's Clear (2) or the trip figures' start again (3).
#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_view_1clear(
    _env: JNIEnv,
    _class: JClass,
    which: jint,
) {
    view_guarded(|v| match which {
        1 => clearevo_engine::view::view_clear_track(v),
        2 => clearevo_engine::view::view_clear_samples(v),
        3 => clearevo_engine::view::view_clear_trip(v),
        _ => {}
    });
}

#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_view_1version(
    _env: JNIEnv,
    _class: JClass,
) -> jni::sys::jlong {
    VIEW_VERSION.load(std::sync::atomic::Ordering::Relaxed)
}

// Offline map download (clearevo_engine::pmtiles, phase 7): one extract per handle, held here
// between the shell's range fetches. JSON out; nothing here may panic across JNI.
struct Pm {
    x: clearevo_engine::pmtiles::Extract,
    data: Vec<(u64, u32)>,
}
static PM: LazyLock<Mutex<std::collections::HashMap<i64, Pm>>> = LazyLock::new(|| Mutex::new(std::collections::HashMap::new()));
static PM_NEXT: std::sync::atomic::AtomicI64 = std::sync::atomic::AtomicI64::new(1);
const PM_OPEN_MAX: usize = 4;

fn pm_json(env: &JNIEnv, v: serde_json::Value) -> jstring {
    env.new_string(v.to_string()).map(|s| s.into_inner()).unwrap_or(std::ptr::null_mut())
}
fn pm_err(env: &JNIEnv, e: impl ToString) -> jstring {
    pm_json(env, serde_json::json!({"error": e.to_string()}))
}
fn pm_bytes(env: &JNIEnv, b: jbyteArray) -> Option<Vec<u8>> {
    env.convert_byte_array(b).ok()
}
fn pm_guard<T>(f: impl FnOnce() -> T) -> Option<T> {
    std::panic::catch_unwind(std::panic::AssertUnwindSafe(f)).ok()
}
fn pm_ranges_json(r: &[(u64, u64)]) -> serde_json::Value {
    serde_json::Value::Array(r.iter().map(|(o, l)| serde_json::json!([o, l])).collect())
}

/// first: the file's first bytes; region: {"min_lon","min_lat","max_lon","max_lat","min_zoom","max_zoom"}.
#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_pm_1open(env: JNIEnv, _class: JClass, first: jbyteArray, region: jni::objects::JString) -> jstring {
    use clearevo_engine::pmtiles::*;
    let Some(first) = pm_bytes(&env, first) else { return pm_err(&env, "no bytes") };
    let Ok(r) = env.get_string(region) else { return pm_err(&env, "no region") };
    let r: String = r.into();
    let Ok(j) = serde_json::from_str::<serde_json::Value>(&r) else { return pm_err(&env, "region is not JSON") };
    let f = |k: &str| j[k].as_f64().unwrap_or(f64::NAN);
    let z = |k: &str| j[k].as_u64().filter(|v| *v <= 30).map(|v| v as u8);
    let (Some(z0), Some(z1)) = (z("min_zoom"), z("max_zoom")) else { return pm_err(&env, "zoom levels") };
    let reg = Region { min_lon: f("min_lon"), min_lat: f("min_lat"), max_lon: f("max_lon"), max_lat: f("max_lat"), min_zoom: z0, max_zoom: z1 };
    let out = pm_guard(|| -> Result<serde_json::Value, String> {
        let x = extract_open(&first, reg)?;
        let h = x.header.clone();
        let mut m = PM.lock().unwrap_or_else(|e| e.into_inner());
        if m.len() >= PM_OPEN_MAX {
            return Err("too many downloads at once".into());
        }
        let need = extract_leaves_needed(&x);
        let id = PM_NEXT.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        m.insert(id, Pm { x, data: Vec::new() });
        Ok(serde_json::json!({"h": id, "meta": [h.metadata_offset, h.metadata_length], "tile_type": h.tile_type,
            "tile_compression": h.tile_compression, "min_zoom": h.min_zoom, "max_zoom": h.max_zoom, "leaves": pm_ranges_json(&need)}))
    });
    match out {
        Some(Ok(v)) => pm_json(&env, v),
        Some(Err(e)) => pm_err(&env, e),
        None => pm_err(&env, "internal error"),
    }
}

/// One fetched leaf directory; answers the leaves still needed.
#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_pm_1leaf(env: JNIEnv, _class: JClass, h: jni::sys::jlong, offset: jni::sys::jlong, stored: jbyteArray) -> jstring {
    use clearevo_engine::pmtiles::*;
    let Some(b) = pm_bytes(&env, stored) else { return pm_err(&env, "no bytes") };
    let mut m = PM.lock().unwrap_or_else(|e| e.into_inner());
    let Some(p) = m.get_mut(&h) else { return pm_err(&env, "no such download") };
    match pm_guard(|| extract_add_leaf(&mut p.x, offset.max(0) as u64, &b).map(|_| extract_leaves_needed(&p.x))) {
        Some(Ok(need)) => pm_json(&env, serde_json::json!({"leaves": pm_ranges_json(&need)})),
        Some(Err(e)) => pm_err(&env, e),
        None => pm_err(&env, "internal error"),
    }
}

/// The byte ranges of tile data to fetch, [[offset, length], ...].
#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_pm_1ranges(env: JNIEnv, _class: JClass, h: jni::sys::jlong) -> jstring {
    let m = PM.lock().unwrap_or_else(|e| e.into_inner());
    let Some(p) = m.get(&h) else { return pm_err(&env, "no such download") };
    // the layout's own checks (overlap, compression, empty area) before a tile range is fetched (R4-J2)
    match pm_guard(|| clearevo_engine::pmtiles::extract_layout(&p.x, &[]).map(|_| clearevo_engine::pmtiles::extract_ranges(&p.x))) {
        Some(Ok(r)) => pm_json(&env, serde_json::json!({"ranges": pm_ranges_json(&r)})),
        Some(Err(e)) => pm_err(&env, e),
        None => pm_err(&env, "internal error"),
    }
}

/// The new file's head (header, root, metadata, leaves); null on a failure. Keeps the data order.
#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_pm_1head(env: JNIEnv, _class: JClass, h: jni::sys::jlong, meta: jbyteArray) -> jbyteArray {
    let Some(meta) = pm_bytes(&env, meta) else { return std::ptr::null_mut() };
    let mut m = PM.lock().unwrap_or_else(|e| e.into_inner());
    let Some(p) = m.get_mut(&h) else { return std::ptr::null_mut() };
    match pm_guard(|| clearevo_engine::pmtiles::extract_layout(&p.x, &meta)) {
        Some(Ok(lay)) => {
            p.data = lay.data;
            env.byte_array_from_slice(&lay.head).unwrap_or(std::ptr::null_mut())
        }
        _ => std::ptr::null_mut(),
    }
}

/// Data blobs from..from+n of the new file's order, as [offset, length, offset, length, ...].
#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_pm_1data(env: JNIEnv, _class: JClass, h: jni::sys::jlong, from: jint, n: jint) -> jni::sys::jlongArray {
    let m = PM.lock().unwrap_or_else(|e| e.into_inner());
    let Some(p) = m.get(&h) else { return std::ptr::null_mut() };
    let from = from.max(0) as usize;
    let end = from.saturating_add(n.clamp(0, 1 << 16) as usize).min(p.data.len());
    let mut v: Vec<i64> = Vec::with_capacity(2 * end.saturating_sub(from));
    for &(o, l) in p.data.get(from..end).unwrap_or(&[]) {
        v.push(o as i64);
        v.push(l as i64);
    }
    match env.new_long_array(v.len() as i32) {
        Ok(a) => {
            if env.set_long_array_region(a, 0, &v).is_err() {
                return std::ptr::null_mut();
            }
            a
        }
        Err(_) => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_pm_1close(_env: JNIEnv, _class: JClass, h: jni::sys::jlong) {
    PM.lock().unwrap_or_else(|e| e.into_inner()).remove(&h);
}

// Offline map files on the phone: one reader per open file, the shell reads the bytes each step names.
static PMR: LazyLock<Mutex<std::collections::HashMap<i64, clearevo_engine::pmtiles::Reader>>> = LazyLock::new(|| Mutex::new(std::collections::HashMap::new()));
// every saved map (offline_map_logic.FILES_MAX 10) open at once, with room for a list while a map is deleted (R3-T1)
const PMR_OPEN_MAX: usize = 16;

/// first: the file's first bytes; answers {"h", "tile_type", "tile_compression", "min_zoom", "max_zoom", "bounds", "center"}.
#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_pm_1ropen(env: JNIEnv, _class: JClass, first: jbyteArray) -> jstring {
    let Some(first) = pm_bytes(&env, first) else { return pm_err(&env, "no bytes") };
    let out = pm_guard(|| -> Result<serde_json::Value, String> {
        let r = clearevo_engine::pmtiles::reader_open(&first)?;
        let h = r.header.clone();
        let mut m = PMR.lock().unwrap_or_else(|e| e.into_inner());
        if m.len() >= PMR_OPEN_MAX {
            return Err("too many map files open".into());
        }
        let id = PM_NEXT.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        m.insert(id, r);
        let d = |v: i32| v as f64 / 1e7;
        Ok(serde_json::json!({"h": id, "tile_type": h.tile_type, "tile_compression": h.tile_compression,
            "min_zoom": h.min_zoom, "max_zoom": h.max_zoom,
            "bounds": [d(h.min_lon_e7), d(h.min_lat_e7), d(h.max_lon_e7), d(h.max_lat_e7)],
            "center": [d(h.center_lon_e7), d(h.center_lat_e7), h.center_zoom],
            "meta": [h.metadata_offset, h.metadata_length], "internal_compression": h.internal_compression}))
    });
    match out {
        Some(Ok(v)) => pm_json(&env, v),
        Some(Err(e)) => pm_err(&env, e),
        None => pm_err(&env, "internal error"),
    }
}

/// [kind, offset, length]: kind 0 = no such tile, 1 = the tile's bytes, 2 = read this leaf and give it to pm_rleaf.
#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_pm_1rstep(env: JNIEnv, _class: JClass, h: jni::sys::jlong, z: jint, x: jint, y: jint) -> jni::sys::jlongArray {
    use clearevo_engine::pmtiles::Step;
    let m = PMR.lock().unwrap_or_else(|e| e.into_inner());
    let step = match m.get(&h) {
        Some(r) if (0..=30).contains(&z) && x >= 0 && y >= 0 => pm_guard(|| clearevo_engine::pmtiles::reader_step(r, z as u8, x as u32, y as u32)).unwrap_or(Step::Missing),
        _ => Step::Missing,
    };
    drop(m);
    let v: [i64; 3] = match step {
        // an offset past i64::MAX (a damaged file) is no tile: Java's file positions are signed (R3-T3)
        Step::Tile(o, l) if o <= i64::MAX as u64 => [1, o as i64, l as i64],
        Step::Leaf(o, l) if o <= i64::MAX as u64 && l <= i64::MAX as u64 => [2, o as i64, l as i64],
        _ => [0, 0, 0],
    };
    match env.new_long_array(3) {
        Ok(a) => {
            if env.set_long_array_region(a, 0, &v).is_err() {
                return std::ptr::null_mut();
            }
            a
        }
        Err(_) => std::ptr::null_mut(),
    }
}

/// 0 = taken, -1 = refused (not a directory, or no such reader).
#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_pm_1rleaf(env: JNIEnv, _class: JClass, h: jni::sys::jlong, offset: jni::sys::jlong, stored: jbyteArray) -> jint {
    let Some(b) = pm_bytes(&env, stored) else { return -1 };
    let mut m = PMR.lock().unwrap_or_else(|e| e.into_inner());
    let Some(r) = m.get_mut(&h) else { return -1 };
    match pm_guard(|| clearevo_engine::pmtiles::reader_add_leaf(r, offset.max(0) as u64, &b)) {
        Some(Ok(())) => 0,
        _ => -1,
    }
}

#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_pm_1rclose(_env: JNIEnv, _class: JClass, h: jni::sys::jlong) {
    PMR.lock().unwrap_or_else(|e| e.into_inner()).remove(&h);
}

// ---- sharing (phase 6): clearevo_engine share.rs; the glue only marshals. Every entry answers a value (null on
// bad input or a caught panic) and never panics across JNI.
fn share_str(env: &JNIEnv, s: jni::objects::JString) -> Option<String> {
    env.get_string(s).ok().map(|s| s.into())
}

fn share_out(env: &JNIEnv, s: Option<String>) -> jstring {
    match s {
        Some(s) => env.new_string(s).map(|s| s.into_inner()).unwrap_or(std::ptr::null_mut()),
        None => std::ptr::null_mut(),
    }
}

#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_share_1seal(
    env: JNIEnv,
    _class: JClass,
    key: jni::objects::JString,
    iv: jbyteArray,
    kind: jni::objects::JString,
    id: jni::objects::JString,
    name: jni::objects::JString,
    v_json: jni::objects::JString,
    t_ms: jni::sys::jdouble,
) -> jstring {
    let args = (|| Some((share_str(&env, key)?, env.convert_byte_array(iv).ok()?, share_str(&env, kind)?, share_str(&env, id)?, share_str(&env, name)?, share_str(&env, v_json)?)))();
    let Some((key, iv, kind, id, name, v)) = args else { return std::ptr::null_mut() };
    let out = std::panic::catch_unwind(|| clearevo_engine::share::seal_envelope(&key, &iv, &kind, &id, &name, &v, t_ms).ok()).ok().flatten();
    share_out(&env, out)
}

#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_share_1open(env: JNIEnv, _class: JClass, key: jni::objects::JString, b64: jni::objects::JString) -> jstring {
    let (Some(key), Some(b)) = (share_str(&env, key), share_str(&env, b64)) else { return std::ptr::null_mut() };
    let out = std::panic::catch_unwind(|| clearevo_engine::share::open_wire(&key, &b).ok().map(|v| v.to_string())).ok().flatten();
    share_out(&env, out)
}

#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_share_1link(env: JNIEnv, _class: JClass, room: jni::objects::JString, key: jni::objects::JString) -> jstring {
    let (Some(room), Some(key)) = (share_str(&env, room), share_str(&env, key)) else { return std::ptr::null_mut() };
    share_out(&env, clearevo_engine::share::share_link(&room, &key))
}

#[cfg(test)]
mod golden_tests;

#[cfg(test)]
mod serial_port_path_tests;

#[cfg(test)]
mod glue_tests;

#[cfg(test)]
mod view_vectors_tests;

#[cfg(test)]
mod review_p3_view_tests;

#[cfg(test)]
mod live_rows_tests;
