// BatRay for Android: the native glue. The JNI entry points of native_bms (com.clearevo.batray); no logic, no unsafe.
// Every entry answers a value on any input; a panic is caught and never crosses JNI.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
pub mod bms;

use batray_store::Store;
use clearevo_engine::share;
use jni::objects::{JClass, JString};
use jni::sys::{jbyteArray, jdouble, jint, jstring};
use jni::JNIEnv;
use std::collections::HashMap;
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::sync::{Arc, LazyLock, Mutex};

const LINKS_MAX: usize = 16; // the app keeps at most 8 batteries
static LINKS: LazyLock<Mutex<HashMap<i32, bms::Link>>> = LazyLock::new(|| Mutex::new(HashMap::new()));

fn string(env: &JNIEnv, s: JString) -> Option<String> {
    if s.is_null() {
        return None;
    }
    env.get_string(s).ok().map(|x| x.into())
}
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

/// A share message sealed for the relay: base64, or null when it cannot be sealed.
#[no_mangle]
pub extern "C" fn Java_com_clearevo_batray_native_1bms_seal(env: JNIEnv, _class: JClass, key: JString, iv: jbyteArray, text_: JString) -> jstring {
    let out = (|| {
        let (key, t) = (string(&env, key)?, string(&env, text_)?);
        let iv: [u8; share::IV_LEN] = env.convert_byte_array(iv).ok()?.try_into().ok()?;
        let k = share::key_from_b64url(&key).ok()?;
        catch_unwind(|| share::seal(&k, &iv, t.as_bytes()).ok()).ok().flatten().map(|b| share::to_b64(&b))
    })();
    text(&env, out)
}

/// A sealed message (base64) opened with the share key; null when it was not sealed with it.
#[no_mangle]
pub extern "C" fn Java_com_clearevo_batray_native_1bms_unseal(env: JNIEnv, _class: JClass, key: JString, b64: JString) -> jstring {
    let out = (|| {
        let (key, b) = (string(&env, key)?, string(&env, b64)?);
        let k = share::key_from_b64url(&key).ok()?;
        catch_unwind(|| share::from_b64(&b).ok().and_then(|m| share::open(&k, &m).ok())).ok().flatten().and_then(|t| String::from_utf8(t).ok())
    })();
    text(&env, out)
}

/// BatRay's rules (batray_core::call): JSON in, JSON out.
#[no_mangle]
pub extern "C" fn Java_com_clearevo_batray_native_1bms_core(env: JNIEnv, _class: JClass, call: JString) -> jstring {
    let r = string(&env, call).and_then(|c| catch_unwind(|| batray_core::call(&c)).ok());
    text(&env, Some(r.unwrap_or_else(|| "{\"e\":\"the rule failed\"}".into())))
}

/// The stored history: one store a process (the service and the screen share it).
static STORE: Mutex<Option<(String, Arc<Store>)>> = Mutex::new(None);

/// Opens the store in `dir` (again = the open one). Null when it is open, else why not.
#[no_mangle]
pub extern "C" fn Java_com_clearevo_batray_native_1bms_store_1open(env: JNIEnv, _class: JClass, dir: JString, now: jdouble) -> jstring {
    let r = string(&env, dir).ok_or("no folder".to_string()).and_then(|d| {
        let mut s = STORE.lock().unwrap_or_else(|e| e.into_inner());
        if s.as_ref().is_some_and(|(x, _)| *x == d) {
            return Ok(());
        }
        *s = None; // another folder: nothing goes on into the old one
        let n = catch_unwind(|| Store::open(std::path::Path::new(&d), now)).map_err(|_| "the store failed".to_string())?.map_err(|e| e.to_string())?;
        *s = Some((d, Arc::new(n)));
        Ok(())
    });
    text(&env, r.err())
}

/// batray_store's calls: JSON in, JSON out.
#[no_mangle]
pub extern "C" fn Java_com_clearevo_batray_native_1bms_store(env: JNIEnv, _class: JClass, call: JString) -> jstring {
    let s = STORE.lock().unwrap_or_else(|e| e.into_inner()).as_ref().map(|(_, s)| s.clone()); // not held during the call
    let r = s.zip(string(&env, call)).and_then(|(s, c)| catch_unwind(AssertUnwindSafe(|| s.call(&c))).ok());
    text(&env, Some(r.unwrap_or_else(|| "{\"error\":\"the store is not open\",\"corrupt\":null}".into())))
}

// ---- smart plugs (smart_home): not on any screen yet

/// Random bytes of the system, for smart_home (nonces and IVs). Without them it fails loudly, never weakly: the panic is
/// caught at the entry.
struct Os;
impl smart_home::rand_core::TryRng for Os {
    type Error = std::convert::Infallible;
    fn try_next_u32(&mut self) -> Result<u32, Self::Error> {
        Ok(getrandom::u32().expect("random"))
    }
    fn try_next_u64(&mut self) -> Result<u64, Self::Error> {
        Ok(getrandom::u64().expect("random"))
    }
    fn try_fill_bytes(&mut self, b: &mut [u8]) -> Result<(), Self::Error> {
        getrandom::fill(b).expect("random");
        Ok(())
    }
}

const PLUGS_MAX: usize = 64;
static PLUGS: LazyLock<Mutex<HashMap<i32, smart_home::tuya::Plug>>> = LazyLock::new(|| Mutex::new(HashMap::new()));

/// smart_home's rules that keep no state (Shelly, Sonoff): JSON in, JSON out.
#[no_mangle]
pub extern "C" fn Java_com_clearevo_batray_native_1bms_home(env: JNIEnv, _class: JClass, call: JString) -> jstring {
    let r = string(&env, call).and_then(|c| catch_unwind(|| smart_home::call(&c)).ok());
    text(&env, Some(r.unwrap_or_else(|| "{\"e\":\"the rule failed\"}".into())))
}

/// The link of Tuya plug `id` begins anew: {id, key, version}. Null, or why not.
#[no_mangle]
pub extern "C" fn Java_com_clearevo_batray_native_1bms_tuya_1open(env: JNIEnv, _class: JClass, id: jint, cfg: JString) -> jstring {
    let r = string(&env, cfg).and_then(|c| serde_json::from_str(&c).ok()).ok_or("not a plug".to_string());
    let r = r.and_then(|c| smart_home::tuya::open(&c)).and_then(|p| {
        let mut m = PLUGS.lock().unwrap_or_else(|e| e.into_inner());
        if m.len() >= PLUGS_MAX && !m.contains_key(&id) {
            return Err("too many plugs".into());
        }
        m.insert(id, p);
        Ok(())
    });
    text(&env, r.err())
}

/// One step of its loop (smart_home::tuya::step) -> {r} or {e}. A plug that made it panic is closed.
#[no_mangle]
pub extern "C" fn Java_com_clearevo_batray_native_1bms_tuya_1step(env: JNIEnv, _class: JClass, id: jint, o: JString) -> jstring {
    let r = string(&env, o).and_then(|o| serde_json::from_str(&o).ok()).ok_or("not a step".to_string()).and_then(|o| {
        let mut m = PLUGS.lock().unwrap_or_else(|e| e.into_inner());
        let p = m.get_mut(&id).ok_or("no such plug".to_string())?;
        catch_unwind(AssertUnwindSafe(|| smart_home::tuya::step(p, &o, &mut Os))).unwrap_or_else(|_| {
            m.remove(&id);
            Err("the link failed".into())
        })
    });
    let r = r.map_or_else(|e| serde_json::json!({ "e": e }), |r| serde_json::json!({ "r": r }));
    text(&env, Some(r.to_string()))
}

#[no_mangle]
pub extern "C" fn Java_com_clearevo_batray_native_1bms_tuya_1close(_env: JNIEnv, _class: JClass, id: jint) {
    PLUGS.lock().unwrap_or_else(|e| e.into_inner()).remove(&id);
}
