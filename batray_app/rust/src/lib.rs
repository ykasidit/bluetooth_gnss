// BatRay for Android: the native glue. The JNI entry points of native_bms (com.clearevo.batray); no logic, no unsafe.
// Every entry answers a value on any input; a panic is caught and never crosses JNI.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
pub mod bms;

use jni::objects::{JClass, JString};
use jni::sys::{jbyteArray, jdouble, jint, jstring};
use jni::JNIEnv;
use std::collections::HashMap;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::{LazyLock, Mutex};

const LINKS_MAX: usize = 16; // the app keeps at most 8 batteries
static LINKS: LazyLock<Mutex<HashMap<i32, bms::Link>>> = LazyLock::new(|| Mutex::new(HashMap::new()));

fn text(env: &JNIEnv, s: Option<String>) -> jstring {
    s.and_then(|t| env.new_string(t).ok()).map_or(std::ptr::null_mut(), |o| o.into_inner())
}

/// A new link of battery `id`: what was kept of its last one is forgotten.
#[no_mangle]
pub extern "C" fn Java_com_clearevo_batray_native_1bms_open(_env: JNIEnv, _class: JClass, id: jint) {
    let mut m = LINKS.lock().unwrap_or_else(|e| e.into_inner());
    if m.len() < LINKS_MAX || m.contains_key(&id) {
        m.insert(id, bms::Link::default());
    }
}

/// One notification of battery `id`: JSON list of what it completed (bms::feed); "[]" for anything unusable.
#[no_mangle]
pub extern "C" fn Java_com_clearevo_batray_native_1bms_feed(env: JNIEnv, _class: JClass, id: jint, data: jbyteArray) -> jstring {
    let json = env.convert_byte_array(data).ok().and_then(|b| {
        let mut m = LINKS.lock().unwrap_or_else(|e| e.into_inner());
        let l = m.get_mut(&id)?;
        match catch_unwind(AssertUnwindSafe(|| bms::feed(l, &b).to_string())) {
            Ok(s) => Some(s),
            Err(_) => {
                *l = bms::Link::default();
                Some("[{\"k\":\"note\",\"text\":\"the decoder failed on a frame and was reset\"}]".to_string())
            }
        }
    });
    text(&env, Some(json.unwrap_or_else(|| "[]".to_string())))
}

/// clearevo_engine::share::seal_envelope: base64 for the relay, or null when it cannot be sealed.
#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "C" fn Java_com_clearevo_batray_native_1bms_seal(env: JNIEnv, _class: JClass, key: JString, iv: jbyteArray, kind: JString, id: JString, name: JString, v_json: JString, t_ms: jdouble) -> jstring {
    let s = |j: JString| -> Option<String> { env.get_string(j).ok().map(|x| x.into()) };
    let out = (|| {
        let (key, kind, id, name, v) = (s(key)?, s(kind)?, s(id)?, s(name)?, s(v_json)?);
        let iv = env.convert_byte_array(iv).ok()?;
        catch_unwind(|| clearevo_engine::share::seal_envelope(&key, &iv, &kind, &id, &name, &v, t_ms).ok()).ok().flatten()
    })();
    text(&env, out)
}
