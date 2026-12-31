//! Keep my settings' decision (KeepSettings does the reading and writing on the box).
//!
//! The box's own values are what's kept; nothing is built in. Each check reads the firmware's fingerprint
//! (ro.build.fingerprint) and the watched settings:
//!  - same fingerprint as remembered (or nothing remembered yet): the values read now become the remembered ones, since
//!    a change made on the box is the person's own choice;
//!  - a different fingerprint (a firmware update): every watched setting that differs from what's remembered gets the
//!    remembered value back, then the new fingerprint is remembered.
//!
//! A setting that couldn't be read (missing) is never put back, never remembered over and never written blank. One the
//! box says is unset ("") was reset, since choosing something always writes it: what's remembered stays remembered, and
//! goes back after a firmware update.
//!
//! The apps the person turned off ("appsOff", "pm disable-user") and the other apps' accessibility services
//! ("helpers") are kept the same way, as sets: after a firmware update, any remembered one that's missing goes back;
//! one the person changed stays changed. Apps the firmware itself keeps off (enabled=2) aren't the person's choice and
//! aren't remembered.

use std::collections::{BTreeSet, HashMap};

pub const FRAME_RATE: &str = "frameRate";
pub const HDR: &str = "hdr";
pub const SCREENSAVER: &str = "screensaver";
pub const HOME: &str = "home";
pub const REMOTE_HELPER: &str = "remoteHelper";
pub const APPS_OFF: &str = "appsOff";
pub const HELPERS: &str = "helpers";
pub const SOUND_FORMATS: &str = "soundFormats";
/// The settings read as they stand: the remembered key, and its name in the shell call's output.
const PLAIN: [(&str, &str); 11] = [
    (FRAME_RATE, "frame"),
    (HDR, "hdr"),
    (SCREENSAVER, "saver"),
    ("sound", "sound"),
    ("location", "location"),
    ("wifiScan", "wifiScan"),
    ("bluetoothScan", "bluetoothScan"),
    ("internetCheck", "internetCheck"),
    ("autoUpdate", "autoUpdate"),
    ("boxName", "boxName"),
    ("voice", "voice"),
];
/// Every key, in the order the screen shows them (KeptSettings.ALL).
pub const ALL: [&str; 16] = [
    FRAME_RATE,
    HDR,
    "sound",
    SOUND_FORMATS,
    SCREENSAVER,
    HOME,
    "boxName",
    REMOTE_HELPER,
    HELPERS,
    "voice",
    "location",
    "wifiScan",
    "bluetoothScan",
    "internetCheck",
    "autoUpdate",
    APPS_OFF,
];

pub type Values = Vec<(String, String)>;

pub struct Decision {
    /// The values to remember from now on.
    pub remember: Values,
    /// The settings to put back, with their remembered values; empty unless the firmware changed.
    pub put_back: Values,
}

/// Compares what's remembered with what was read now. None when the fingerprint couldn't be read: without it a
/// firmware update can't be told from the person's own change, so nothing is done.
pub fn decide(
    remembered_fp: Option<&str>,
    remembered: &HashMap<String, String>,
    fp: &str,
    now: &HashMap<String, String>,
) -> Option<Decision> {
    if fp.is_empty() {
        return None;
    }
    let firmware_changed = remembered_fp.is_some_and(|r| r != fp);
    let (mut remember, mut put_back) = (Values::new(), Values::new());
    for key in ALL {
        let was = remembered.get(key);
        let Some(is) = now.get(key) else {
            // Unreadable now: keep what we knew, write nothing.
            if let Some(was) = was {
                remember.push((key.into(), was.clone()));
            }
            continue;
        };
        if key == APPS_OFF || key == HELPERS {
            let now_set = set(Some(is));
            let back: BTreeSet<String> = set(was.map(String::as_str))
                .difference(&now_set)
                .cloned()
                .collect();
            if firmware_changed && !back.is_empty() {
                put_back.push((key.into(), join(&back)));
                // Until KeepSettings knows which went back (an uninstalled one can't), keep them all.
                let all: BTreeSet<String> = now_set.union(&back).cloned().collect();
                remember.push((key.into(), join(&all)));
            } else {
                remember.push((key.into(), is.clone()));
            }
            continue;
        }
        match was {
            // Unset: reset, not chosen.
            Some(was) if is.is_empty() => {
                if firmware_changed {
                    put_back.push((key.into(), was.clone()));
                }
                remember.push((key.into(), was.clone()));
            }
            None if is.is_empty() => {}
            Some(was) if firmware_changed && was != is => {
                put_back.push((key.into(), was.clone()));
                remember.push((key.into(), was.clone()));
            }
            _ => remember.push((key.into(), is.clone())),
        }
    }
    Some(Decision { remember, put_back })
}

/// A comma-separated list as a sorted set; empty for none or "".
pub fn set(list: Option<&str>) -> BTreeSet<String> {
    list.unwrap_or("")
        .split(',')
        .map(str::trim)
        .filter(|p| !p.is_empty())
        .map(String::from)
        .collect()
}

pub fn join(names: &BTreeSet<String>) -> String {
    names.iter().cloned().collect::<Vec<_>>().join(",")
}

/// "on" when the accessibility list has this app's own service in it, else "off".
pub fn helper_state(services: &str, pkg: &str) -> &'static str {
    let own = format!("{pkg}/");
    if services.split(':').any(|s| s.trim().starts_with(&own)) {
        "on"
    } else {
        "off"
    }
}

/// The accessibility list with this app's own service added (on) or taken out (off), every other service kept as it
/// was, in its place.
pub fn with_helper(services: &str, pkg: &str, service: &str, on: bool) -> String {
    let own = format!("{pkg}/");
    let mut out: Vec<&str> = Vec::new();
    let mut had = false;
    for t in services.split(':').map(str::trim) {
        if t.is_empty() || t == "null" {
            continue;
        }
        if t.starts_with(&own) {
            if !on || had {
                continue;
            }
            had = true;
        }
        out.push(t);
    }
    if on && !had {
        out.push(service);
    }
    out.join(":")
}

/// The other apps' services in the accessibility list, as a set.
fn helpers(services: &str, pkg: &str) -> BTreeSet<String> {
    let own = format!("{pkg}/");
    services
        .split(':')
        .map(str::trim)
        .filter(|s| s.contains('/') && !s.contains(',') && !s.starts_with(&own))
        .map(String::from)
        .collect()
}

/// Reads KeepSettings' one shell call: "name=value" lines (PLAIN's names, "fp", "formats", "a11y", "home", "off").
/// Gives the fingerprint under "fp" and the watched settings by their keys: "" for one the box says is unset ("null"),
/// and nothing for one that's empty or missing (the read failed).
pub fn parse(out: &str, pkg: &str) -> Values {
    let mut raw: HashMap<&str, &str> = HashMap::new();
    for line in out.split('\n') {
        if let Some(eq) = line.find('=').filter(|&i| i > 0) {
            raw.insert(line[..eq].trim(), line[eq + 1..].trim());
        }
    }
    let mut found = Values::new();
    if let Some(fp) = raw.get("fp").filter(|v| !v.is_empty() && **v != "null") {
        found.push(("fp".into(), fp.to_string()));
    }
    for (key, name) in PLAIN {
        if let Some(v) = raw.get(name).filter(|v| !v.is_empty()) {
            let v = if *v == "null" { "" } else { v };
            found.push((key.into(), v.to_string()));
        }
    }
    // Sorted, so the box writing the same formats in another order isn't a change.
    if let Some(formats) = raw.get("formats").filter(|v| !v.is_empty()) {
        let list = if *formats == "null" { "" } else { formats };
        found.push((SOUND_FORMATS.into(), join(&set(Some(list)))));
    }
    // No Home chosen yet (the system's chooser), or no component at all: nothing to keep.
    if let Some(home) = raw.get("home")
        && home.contains('/')
        && !home.contains("ResolverActivity")
        && !home.contains(' ')
    {
        found.push((HOME.into(), home.to_string()));
    }
    // An empty list reads as "null": that's a real answer (no services on), unlike a line that's missing.
    if let Some(a11y) = raw.get("a11y") {
        let list = if *a11y == "null" { "" } else { a11y };
        found.push((REMOTE_HELPER.into(), helper_state(list, pkg).into()));
        found.push((HELPERS.into(), join(&helpers(list, pkg))));
    }
    // An empty "off=" is a real answer (none turned off); no line at all means the app list wasn't read.
    if let Some(off) = raw.get("off") {
        found.push((APPS_OFF.into(), join(&set(Some(off)))));
    }
    found
}
