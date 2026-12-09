#![allow(warnings)]
pub mod api;
mod frb_generated;
mod qstarz_parser;
mod gnss_parser;
mod nmea_parser;
mod utils;
mod protocol;
mod ubx_parser;
mod parser;
pub mod diag;
mod status_fields;
mod gsv_signals;

extern crate jni;

use std::collections::{HashMap, VecDeque};
use serde_json::{json, Value};
use std::sync::{LazyLock, Mutex};
use nmea::Nmea;
use crate::protocol::ProtocolHint;
use crate::parser::feed_and_parse;
use jni::JNIEnv;
use jni::objects::{JClass};
use jni::sys::{jbyteArray, jint, jstring};

pub struct State {
    pub buffer: VecDeque<u8>,
    pub params: HashMap<String, Value>,
    pub nmea: Nmea,
    pub qstarz_buf: Vec<Vec<u8>>,
    pub shapes: nmea_parser::Shapes,
    /// what went wrong since Java last asked; survives reset (a reset is itself news)
    pub diag: diag::Diag,
}

impl State {
    pub fn new() -> Self {
        Self {
            buffer: VecDeque::with_capacity(1024),
            params: HashMap::new(),
            nmea: Nmea::default(),
            qstarz_buf: Vec::new(),
            shapes: nmea_parser::Shapes::new(),
            diag: diag::Diag::default(),
        }
    }

    pub fn reset(&mut self) {
        self.nmea = Nmea::default();
        self.params.clear();
        self.qstarz_buf.clear();
        self.shapes.clear();
    }
}

static CONTEXT: LazyLock<Mutex<State>> = LazyLock::new(|| Mutex::new(State::new()));

#[no_mangle]
pub extern "C" fn Java_com_clearevo_libbluetooth_1gnss_1service_NativeParser_feed_1bytes(
    env: JNIEnv,
    _class: JClass,
    byte_array: jbyteArray,
    nread: jint,
    protocol_hint: jint,
) -> jstring {
    let byte_vec: Vec<u8> = env.convert_byte_array(byte_array).unwrap();
    let data = &byte_vec[0..nread as usize];
    let hint = ProtocolHint::from_i32(protocol_hint).unwrap_or(ProtocolHint::AutoDetectStream);
    // a poisoned lock only means an earlier parse panicked; feed_guarded reset the state
    let mut ctx = CONTEXT.lock().unwrap_or_else(|e| e.into_inner());
    let json_str = feed_guarded(&mut ctx, data, hint, feed_and_parse);
    let output = env.new_string(json_str).unwrap();
    output.into_inner()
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

#[cfg(test)]
mod robustness_tests;

#[cfg(test)]
mod review_tests;

#[cfg(test)]
mod longrun_tests;

#[cfg(test)]
mod review_jr1_tests;

#[cfg(test)]
mod review_jr2_tests;

#[cfg(test)]
mod review_jr3_tests;

#[cfg(test)]
mod review_jr4_tests;

#[cfg(test)]
mod diag_tests;

#[cfg(test)]
mod review_log1_tests;

#[cfg(test)]
mod review_log2_tests;

#[cfg(test)]
mod review_log3_tests;

#[cfg(test)]
mod review_log4_tests;

#[cfg(test)]
mod review_log5_tests;

#[cfg(test)]
mod review_log6_tests;

#[cfg(test)]
mod review_log7_tests;

#[cfg(test)]
mod review_log8_tests;

#[cfg(test)]
mod review_log9_tests;

#[cfg(test)]
mod review_log10_tests;

#[cfg(test)]
mod review_log11_tests;

#[cfg(test)]
mod review_log12_tests;

#[cfg(test)]
mod review_log13_tests;

#[cfg(test)]
mod review_log14_tests;

#[cfg(test)]
mod review_log15_tests;

#[cfg(test)]
mod review_log16_tests;

#[cfg(test)]
mod review_log17_tests;

#[cfg(test)]
mod review_log18_tests;

#[cfg(test)]
mod review_log19_tests;

#[cfg(test)]
mod review_log20_tests;

#[cfg(test)]
mod review_log21_tests;

#[cfg(test)]
mod review_log22_tests;

/// Runs one parse; a panic (ours or a dependency's) resets the state instead of
/// unwinding into JNI, where it would abort the app.
pub fn feed_guarded(ctx: &mut State, data: &[u8], hint: ProtocolHint, parse: impl FnOnce(&mut State, &[u8], ProtocolHint) -> String) -> String {
	match std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| parse(ctx, data, hint))) {
		Ok(out) => out,
		Err(p) => {
			let why = diag::panic_text(p.as_ref());
			// one line per panic text per link; the count says how often
			// numbers in a panic text change per read ("index 61"): not part of its key
			let key: String = diag::digits_masked(&why).chars().take(60).collect();
			diag::diag_once(&mut ctx.diag, "panic", &key, &format!("parser panic: {why} - parser reset"));
			ctx.reset();
			ctx.buffer.clear();
			"[]".to_string()
		}
	}
}

#[cfg(test)]
mod sky_tests;

#[cfg(test)]
mod status_fields_tests;

#[cfg(test)]
mod review_r11c_tests;

#[cfg(test)]
mod gsv_signals_tests;
