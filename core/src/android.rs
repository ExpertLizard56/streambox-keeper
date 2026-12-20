//! The Java side's calls (`Core.java`), one function each. Text in and out; lists as tab-separated lines (`out`). An
//! ADB failure comes back to Java as an IOException with its reason, as it did before.

use crate::{adb, drops, dumps, keep, out};
use jni::JNIEnv;
use jni::objects::{JClass, JString};
use jni::sys::{JNI_TRUE, jboolean, jint, jlong, jstring};
use std::collections::HashMap;
use std::path::Path;
use std::time::Duration;

fn opt(env: &mut JNIEnv, s: &JString) -> Option<String> {
    if s.is_null() {
        return None;
    }
    env.get_string(s).ok().map(Into::into)
}

fn text(env: &mut JNIEnv, s: &JString) -> String {
    opt(env, s).unwrap_or_default()
}

fn give(env: &mut JNIEnv, s: Option<String>) -> jstring {
    match s {
        Some(s) => env
            .new_string(s)
            .map(|j| j.into_raw())
            .unwrap_or(std::ptr::null_mut()),
        None => std::ptr::null_mut(),
    }
}

/// The value, or an IOException in Java with the reason.
fn result<T>(env: &mut JNIEnv, r: adb::Result<T>) -> Option<T> {
    match r {
        Ok(v) => Some(v),
        Err(e) => {
            let _ = env.throw_new("java/io/IOException", e);
            None
        }
    }
}

fn limit(ms: jint) -> Duration {
    Duration::from_millis(ms.max(1) as u64)
}

fn records(text: &str) -> HashMap<String, String> {
    out::read(text)
        .into_iter()
        .filter(|f| f.len() == 2)
        .map(|f| (f[0].to_string(), f[1].to_string()))
        .collect()
}

fn lines(values: &keep::Values, tag: &str) -> String {
    values
        .iter()
        .map(|(k, v)| out::line(&[tag, k, v]))
        .collect()
}

// --- ADB ---

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_expertlizard56_streamingboxkeeper_Core_adbShell<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    dir: JString<'l>,
    host: JString<'l>,
    port: jint,
    command: JString<'l>,
    ms: jint,
) -> jstring {
    let (dir, host, command) = (
        text(&mut env, &dir),
        text(&mut env, &host),
        text(&mut env, &command),
    );
    let r = adb::shell(Path::new(&dir), &host, port as u16, &command, limit(ms));
    let r = result(&mut env, r);
    give(&mut env, r)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_expertlizard56_streamingboxkeeper_Core_adbInstall<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    dir: JString<'l>,
    host: JString<'l>,
    port: jint,
    apk: JString<'l>,
    ms: jint,
) -> jstring {
    let (dir, host, apk) = (
        text(&mut env, &dir),
        text(&mut env, &host),
        text(&mut env, &apk),
    );
    let r = adb::install(
        Path::new(&dir),
        &host,
        port as u16,
        Path::new(&apk),
        limit(ms),
    );
    let r = result(&mut env, r);
    give(&mut env, r)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_expertlizard56_streamingboxkeeper_Core_adbPush<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    dir: JString<'l>,
    host: JString<'l>,
    port: jint,
    local: JString<'l>,
    remote: JString<'l>,
    mode: jint,
    ms: jint,
) {
    let (dir, host) = (text(&mut env, &dir), text(&mut env, &host));
    let (local, remote) = (text(&mut env, &local), text(&mut env, &remote));
    let r = adb::push(
        Path::new(&dir),
        &host,
        port as u16,
        Path::new(&local),
        &remote,
        mode as u32,
        limit(ms),
    );
    result(&mut env, r);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_expertlizard56_streamingboxkeeper_Core_adbOpen<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    dir: JString<'l>,
    host: JString<'l>,
    port: jint,
    service: JString<'l>,
    ms: jint,
) -> jlong {
    let (dir, host, service) = (
        text(&mut env, &dir),
        text(&mut env, &host),
        text(&mut env, &service),
    );
    let r = adb::live_open(Path::new(&dir), &host, port as u16, &service, limit(ms));
    result(&mut env, r).unwrap_or(0)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_expertlizard56_streamingboxkeeper_Core_adbReadLine<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    handle: jlong,
) -> jstring {
    let line = adb::live_read_line(handle);
    give(&mut env, line)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_expertlizard56_streamingboxkeeper_Core_adbWrite<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    handle: jlong,
    data: JString<'l>,
) {
    let data = text(&mut env, &data);
    let r = adb::live_write(handle, &data);
    result(&mut env, r);
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_expertlizard56_streamingboxkeeper_Core_adbClose<'l>(
    _: JNIEnv<'l>,
    _: JClass<'l>,
    handle: jlong,
) {
    adb::live_close(handle);
}

// --- Keep my settings ---

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_expertlizard56_streamingboxkeeper_Core_keepParse<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    read: JString<'l>,
    pkg: JString<'l>,
) -> jstring {
    let (read, pkg) = (text(&mut env, &read), text(&mut env, &pkg));
    let found: String = keep::parse(&read, &pkg)
        .iter()
        .map(|(k, v)| out::line(&[k, v]))
        .collect();
    give(&mut env, Some(found))
}

/// "r\tkey\tvalue" lines to remember and "p\tkey\tvalue" lines to put back; null when nothing's decided.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_expertlizard56_streamingboxkeeper_Core_keepDecide<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    remembered_fp: JString<'l>,
    remembered: JString<'l>,
    fp: JString<'l>,
    now: JString<'l>,
) -> jstring {
    let remembered_fp = opt(&mut env, &remembered_fp);
    let (remembered, fp, now) = (
        text(&mut env, &remembered),
        text(&mut env, &fp),
        text(&mut env, &now),
    );
    let d = keep::decide(
        remembered_fp.as_deref(),
        &records(&remembered),
        &fp,
        &records(&now),
    );
    let out = d.map(|d| lines(&d.remember, "r") + &lines(&d.put_back, "p"));
    give(&mut env, out)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_expertlizard56_streamingboxkeeper_Core_keepHelperState<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    services: JString<'l>,
    pkg: JString<'l>,
) -> jstring {
    let (services, pkg) = (text(&mut env, &services), text(&mut env, &pkg));
    give(&mut env, Some(keep::helper_state(&services, &pkg).into()))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_expertlizard56_streamingboxkeeper_Core_keepWithHelper<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    services: JString<'l>,
    pkg: JString<'l>,
    service: JString<'l>,
    on: jboolean,
) -> jstring {
    let (services, pkg, service) = (
        text(&mut env, &services),
        text(&mut env, &pkg),
        text(&mut env, &service),
    );
    give(
        &mut env,
        Some(keep::with_helper(&services, &pkg, &service, on == JNI_TRUE)),
    )
}

// --- Back on Wi-Fi after a drop ---

#[unsafe(no_mangle)]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_io_github_expertlizard56_streamingboxkeeper_Core_dropsNext<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    offline: jlong,
    wifi_off_on_at: jlong,
    restarted: jboolean,
    last_restart_at: jlong,
    last_network: JString<'l>,
    now: jlong,
    may_restart: jboolean,
) -> jint {
    let net = text(&mut env, &last_network);
    drops::next(
        offline,
        wifi_off_on_at,
        restarted == JNI_TRUE,
        last_restart_at,
        &net,
        now,
        may_restart == JNI_TRUE,
    )
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_expertlizard56_streamingboxkeeper_Core_dropsNextCheck<'l>(
    _: JNIEnv<'l>,
    _: JClass<'l>,
    elapsed: jlong,
) -> jlong {
    drops::next_check(elapsed)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_expertlizard56_streamingboxkeeper_Core_dropsAdd<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    log: JString<'l>,
    ended_at: jlong,
    lasted: jlong,
) -> jstring {
    let log = text(&mut env, &log);
    give(&mut env, Some(drops::add(&log, ended_at, lasted)))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_expertlizard56_streamingboxkeeper_Core_dropsWeek<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    log: JString<'l>,
    now: jlong,
) -> jstring {
    let log = text(&mut env, &log);
    give(&mut env, Some(drops::week(&log, now)))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_expertlizard56_streamingboxkeeper_Core_dropsWords<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    lasted: jlong,
    fixed_by: JString<'l>,
    log: JString<'l>,
    now: jlong,
) -> jstring {
    let (fixed_by, log) = (text(&mut env, &fixed_by), text(&mut env, &log));
    give(&mut env, Some(drops::words(lasted, &fixed_by, &log, now)))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_expertlizard56_streamingboxkeeper_Core_dropsDuration<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    ms: jlong,
) -> jstring {
    give(&mut env, Some(drops::duration(ms)))
}

// --- what the box prints ---

/// "installed\tdisabled\ttts\tvoice", the first three 1 or 0, the voice empty when there's none.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_expertlizard56_streamingboxkeeper_Core_assistant<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    read: JString<'l>,
) -> jstring {
    let read = text(&mut env, &read);
    let a = dumps::assistant(&read);
    let flag = |b: bool| if b { "1" } else { "0" };
    let voice = a.voice.unwrap_or_default();
    give(
        &mut env,
        Some(out::line(&[
            flag(a.installed),
            flag(a.disabled),
            flag(a.tts),
            &voice,
        ])),
    )
}

/// Power, Volume, Input and ★ as four tab-separated fields, each "=value" or empty when missing; null when neither
/// Power nor Volume is there.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_expertlizard56_streamingboxkeeper_Core_remoteSetup<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    dump: JString<'l>,
) -> jstring {
    let dump = text(&mut env, &dump);
    let found = dumps::remote_setup(&dump).map(|f| {
        let fields: Vec<String> = f
            .iter()
            .map(|v| v.as_ref().map(|v| format!("={v}")).unwrap_or_default())
            .collect();
        fields
            .iter()
            .map(|f| out::field(f))
            .collect::<Vec<_>>()
            .join("\t")
    });
    give(&mut env, found)
}

/// Null when it can't tell; "" when every remote is ready; else the first remote's name that isn't.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_expertlizard56_streamingboxkeeper_Core_remoteMic<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    dump: JString<'l>,
) -> jstring {
    let dump = text(&mut env, &dump);
    let found = dumps::remote_mic(&dump).map(Option::unwrap_or_default);
    give(&mut env, found)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_expertlizard56_streamingboxkeeper_Core_inUse<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    report: JString<'l>,
    pkg: JString<'l>,
    uid: jint,
    asleep: jboolean,
) -> jboolean {
    let (report, pkg) = (text(&mut env, &report), text(&mut env, &pkg));
    dumps::in_use(&report, &pkg, uid, asleep == JNI_TRUE) as jboolean
}

/// The index of the release file for this box among the names (one a line), or -1.
#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_expertlizard56_streamingboxkeeper_Core_apkFor<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    names: JString<'l>,
    abis: JString<'l>,
) -> jint {
    let (names, abis) = (text(&mut env, &names), text(&mut env, &abis));
    let names: Vec<&str> = names.split('\n').collect();
    let abis: Vec<&str> = abis.split('\n').filter(|a| !a.is_empty()).collect();
    dumps::apk_for(&names, &abis).map_or(-1, |i| i as jint)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_io_github_expertlizard56_streamingboxkeeper_Core_compare<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    a: JString<'l>,
    b: JString<'l>,
) -> jint {
    let (a, b) = (text(&mut env, &a), text(&mut env, &b));
    dumps::compare(&a, &b)
}
