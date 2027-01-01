//! Reading what the box's own commands print, and choosing between releases: the Google Assistant check, the
//! remote's set-up and mic, whether an app is in use, which release file fits this box, and which version is newer.

/// Assistant's one shell call: lines "installed=", "disabled=", "tts=" (each true when it has anything after the
/// "="), and "voice=" (none when empty or "null").
pub struct Assistant {
    pub installed: bool,
    pub disabled: bool,
    pub tts: bool,
    pub voice: Option<String>,
}

pub fn assistant(out: &str) -> Assistant {
    let mut a = Assistant {
        installed: false,
        disabled: false,
        tts: false,
        voice: None,
    };
    for l in out.split('\n').map(str::trim) {
        if let Some(v) = l.strip_prefix("installed=") {
            a.installed |= !v.is_empty();
        } else if let Some(v) = l.strip_prefix("disabled=") {
            a.disabled |= !v.is_empty();
        } else if let Some(v) = l.strip_prefix("tts=") {
            a.tts |= !v.is_empty();
        } else if let Some(v) = l.strip_prefix("voice=") {
            let v = v.trim();
            a.voice = (!v.is_empty() && v != "null").then(|| v.to_string());
        }
    }
    a
}

/// Google TV's remote set-up (dumpsys of its IrService): Power, Volume, Input and Magic (★); none when neither power
/// nor volume is there.
pub fn remote_setup(dump: &str) -> Option<[Option<String>; 4]> {
    let mut found: [Option<String>; 4] = Default::default();
    for l in dump.split('\n').map(str::trim) {
        for (i, name) in ["Power: ", "Volume: ", "Input: ", "Magic: "]
            .iter()
            .enumerate()
        {
            if let Some(v) = l.strip_prefix(name) {
                found[i] = Some(v.trim().to_string());
            }
        }
    }
    (found[0].is_some() || found[1].is_some()).then_some(found)
}

/// Where RemoteMic's two dumps meet: before it the Bluetooth one, after it the remote service's.
const SPLIT: &str = "===remote service===";

/// The remote mic check: None when it can't tell (no remote service dump, or no "BLE remotes:" list in it); else the
/// name of the first bonded remote the remote service doesn't have READY, or Some(None) when every one is.
pub fn remote_mic(dump: &str) -> Option<Option<String>> {
    let split = dump.find(SPLIT)?;
    let known = known_remotes(&dump[split + SPLIT.len()..])?;
    for (address, name) in bonded_remotes(&dump[..split]) {
        // The address is the key: the remote service has its own idea of the name, which needn't match.
        match known.iter().find(|(a, _)| *a == address) {
            Some((_, state)) if state.eq_ignore_ascii_case("READY") => {}
            _ => return Some(Some(name)),
        }
    }
    Some(None)
}

/// A MAC address at the start of `s` ("AA:BB:CC:DD:EE:FF", either case), upper-cased, and what follows it.
fn address(s: &str) -> Option<(String, &str)> {
    let b = s.as_bytes();
    if b.len() < 17 {
        return None;
    }
    for (i, &c) in b[..17].iter().enumerate() {
        let ok = if i % 3 == 2 {
            c == b':'
        } else {
            c.is_ascii_hexdigit()
        };
        if !ok {
            return None;
        }
    }
    Some((s[..17].to_ascii_uppercase(), &s[17..]))
}

/// The bonded LE devices named like a remote, as (address, name), in the dump's order. A bonded line is
/// "ADDRESS [transports] name"; anything else ends the list.
fn bonded_remotes(dump: &str) -> Vec<(String, String)> {
    let mut found = Vec::new();
    let mut bonded = false;
    for l in dump.split('\n').map(str::trim) {
        if l.starts_with("Bonded devices:") {
            bonded = true;
            continue;
        }
        if !bonded || l.is_empty() {
            continue;
        }
        let parsed = address(l).and_then(|(addr, rest)| {
            let rest = rest.trim_start().strip_prefix('[')?;
            let (transports, name) = rest.split_once(']')?;
            Some((addr, transports.to_string(), name.trim().to_string()))
        });
        let Some((addr, transports, name)) = parsed else {
            bonded = false; // the list ended: another section's heading, or anything else
            continue;
        };
        // BR/EDR alone is a phone, a soundbar or an older remote: its mic isn't this service's business.
        if transports.contains("LE") && name.to_lowercase().contains("remote") {
            found.push((addr, name));
        }
    }
    found
}

/// The remotes the remote service knows, (address, state); None when it has no "BLE remotes:" list. A line is
/// "name (ADDRESS): state, ..."; anything else ends the list.
fn known_remotes(dump: &str) -> Option<Vec<(String, String)>> {
    let mut found: Option<Vec<(String, String)>> = None;
    let mut section = false;
    for l in dump.split('\n').map(str::trim) {
        if l.starts_with("BLE remotes:") {
            found = Some(Vec::new());
            section = true;
            continue;
        }
        if !section || l.is_empty() {
            continue;
        }
        match known_line(l) {
            Some(entry) => found.get_or_insert_with(Vec::new).push(entry),
            None => section = false, // another list's heading, or the dump's end
        }
    }
    found
}

fn known_line(l: &str) -> Option<(String, String)> {
    // The name is at least one character; the first "(" followed by an address and ")" ends it.
    for (i, _) in l.match_indices('(').filter(|(i, _)| *i > 0) {
        let Some((addr, rest)) = address(l[i + 1..].trim_start()) else {
            continue;
        };
        let Some(rest) = rest.trim_start().strip_prefix(')') else {
            continue;
        };
        let Some(rest) = rest.trim_start().strip_prefix(':') else {
            continue;
        };
        let state = rest.split(',').next().unwrap_or("").trim();
        return Some((addr, state.to_string()));
    }
    None
}

/// Whether AppSources' IN_USE output shows the app on screen (only counted while the box is awake) or playing sound
/// (its uid in a started player; uid below 0 when it isn't installed).
pub fn in_use(report: &str, pkg: &str, uid: i32, asleep: bool) -> bool {
    let on_screen = format!(" {pkg}/");
    let player = format!("u/pid:{uid}/");
    report.split('\n').any(|line| {
        if line.contains("ResumedActivity") {
            !asleep && line.contains(&on_screen)
        } else {
            uid >= 0 && line.contains("state:started") && line.contains(&player)
        }
    })
}

/// The release file for this box, as an index into `names`: an .apk named for one of its processor types (in the
/// box's order), else a universal one, else the first that names no processor type; None if there's none.
/// Where the release holds several versions of that file (tv-412.apk, tv-415.apk), the highest.
pub fn apk_for(names: &[&str], abis: &[&str]) -> Option<usize> {
    let apks: Vec<usize> = (0..names.len())
        .filter(|&i| names[i].to_lowercase().ends_with(".apk"))
        .collect();
    for abi in abis {
        if let Some(&i) = apks.iter().find(|&&i| names[i].contains(abi)) {
            return Some(newest(names, &apks, i));
        }
    }
    if let Some(&i) = apks
        .iter()
        .find(|&&i| names[i].to_lowercase().contains("universal"))
    {
        return Some(newest(names, &apks, i));
    }
    let others = ["arm64", "armeabi", "x86", "mips"];
    apks.iter()
        .find(|&&i| !others.iter().any(|o| names[i].contains(o)))
        .map(|&i| newest(names, &apks, i))
}

/// The highest version of the file `first`: among the names that differ from it only in their numbers.
fn newest(names: &[&str], apks: &[usize], first: usize) -> usize {
    let words = |i: usize| {
        names[i]
            .split(|c: char| c.is_ascii_digit() || c == '.')
            .filter(|w| !w.is_empty())
            .collect::<Vec<_>>()
    };
    apks.iter().fold(first, |best, &i| {
        if words(i) == words(first) && compare(names[i], names[best]) > 0 {
            i
        } else {
            best
        }
    })
}

/// Compares the first run of numbers in each, like 31.0 vs v30.5: negative, zero or positive.
pub fn compare(a: &str, b: &str) -> i32 {
    let (x, y) = (numbers(a), numbers(b));
    for i in 0..x.len().max(y.len()) {
        let (p, q) = (
            x.get(i).copied().unwrap_or(0),
            y.get(i).copied().unwrap_or(0),
        );
        if p != q {
            return if p < q { -1 } else { 1 };
        }
    }
    0
}

/// The first "1.2.3"-like run in the text, as its numbers.
fn numbers(text: &str) -> Vec<u64> {
    let Some(start) = text.find(|c: char| c.is_ascii_digit()) else {
        return Vec::new();
    };
    let mut out = Vec::new();
    let mut rest = &text[start..];
    loop {
        let end = rest
            .find(|c: char| !c.is_ascii_digit())
            .unwrap_or(rest.len());
        out.push(rest[..end].parse().unwrap_or(u64::MAX));
        rest = &rest[end..];
        // A dot continues the run only when a digit follows it.
        match rest.strip_prefix('.') {
            Some(next) if next.starts_with(|c: char| c.is_ascii_digit()) => rest = next,
            _ => return out,
        }
    }
}
