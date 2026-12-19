#![allow(warnings)]
// Bluetooth GNSS's native glue: the JNI entry points of NativeParser and the serial-port
// syscalls. Every parser lives in clearevo_engine (clearevo_online_tools, rust/engine), pinned
// by git revision in Cargo.toml; this crate holds no parsing.
pub mod api;
mod frb_generated;
pub mod serial_port;

extern crate jni;

use std::sync::{LazyLock, Mutex};
use clearevo_engine::protocol::ProtocolHint;
use clearevo_engine::parser::feed_and_parse;
use clearevo_engine::{diag, feed_guarded, State};
use jni::JNIEnv;
use jni::objects::{JClass};
use jni::sys::{jbyteArray, jint, jstring};

static CONTEXT: LazyLock<Mutex<State>> = LazyLock::new(|| Mutex::new(State::new()));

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
    let json_str = feed_guarded(&mut ctx, data, hint, feed_and_parse);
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

#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_view_1version(
    _env: JNIEnv,
    _class: JClass,
) -> jni::sys::jlong {
    VIEW_VERSION.load(std::sync::atomic::Ordering::Relaxed)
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
