//! Back on Wi-Fi after a drop: the next step, and the drop log (Check does the work; the Outage, how long one has
//! lasted across restarts, stays in Java with the prefs it's kept in).
//!
//! While the box is offline, every 5-minute check first asks for a Wi-Fi scan (a minute). If that doesn't bring it
//! back, it steps up, only on a box whose network is Wi-Fi (last online on a wlan interface; one last online on
//! Ethernet, or never seen online, only gets the scan):
//!  - about 10 minutes offline: Wi-Fi off and on, and again every 30 minutes while still offline;
//!  - about 30 minutes offline: a quiet restart, at most once per outage and never within 6 hours of the last one, so a
//!    router that's down for hours never restarts the box over and over. Check skips it while the TV is on.
//!
//! It also keeps the drops of the last 7 days (when each ended and how long it lasted) and words them.

const MINUTE_MS: i64 = 60 * 1000;
const HOUR_MS: i64 = 60 * MINUTE_MS;
/// "About 10 minutes": two failed rounds, with a little room for a late alarm.
const WIFI_OFF_ON_AFTER_MS: i64 = 9 * MINUTE_MS;
const WIFI_OFF_ON_EVERY_MS: i64 = 30 * MINUTE_MS;
const RESTART_AFTER_MS: i64 = 29 * MINUTE_MS;
const RESTART_GAP_MS: i64 = 6 * HOUR_MS;
const WEEK_MS: i64 = 7 * 24 * HOUR_MS;
/// A box that's online within this long of booting was starting up, not dropped.
pub const START_UP_MS: i64 = 3 * MINUTE_MS;
const CHECK_EVERY_MS: i64 = 5 * MINUTE_MS;

/// The steps, as Java's WifiDrops.Step ordinals.
pub const SCAN: i32 = 0;
pub const WIFI_OFF_ON: i32 = 1;
pub const RESTART: i32 = 2;

/// When to check next, as time since boot: in 5 minutes, but just after a boot already 15 s before the start-up time
/// is over. A box online only after the first check's scan (or while Android had the app frozen, which it does to an
/// app in the background 10 s after a broadcast) is then still seen in time to tell a start-up from a drop.
pub fn next_check(elapsed: i64) -> i64 {
    let last = START_UP_MS - 15_000;
    if elapsed < last {
        last.min(elapsed + CHECK_EVERY_MS)
    } else {
        elapsed + CHECK_EVERY_MS
    }
}

/// The step after a scan that didn't bring the box back. `wifi_off_on_at`: how long the outage had lasted when Wi-Fi
/// was last turned off and on in it, 0 if not yet; `last_restart_at`: the wall clock of this app's last restart, 0 if
/// none; `last_network`: the interface the box was last online on ("wlan", "eth"), empty if never seen;
/// `may_restart`: false while the TV is on.
pub fn next(
    offline: i64,
    wifi_off_on_at: i64,
    restarted: bool,
    last_restart_at: i64,
    last_network: &str,
    now: i64,
    may_restart: bool,
) -> i32 {
    if last_network != "wlan" {
        return SCAN;
    }
    // A clock that went back (no network time after a restart) counts as a recent restart, never as a long-ago one.
    let restarted_lately =
        last_restart_at > 0 && (now < last_restart_at || now - last_restart_at < RESTART_GAP_MS);
    if offline >= RESTART_AFTER_MS && may_restart && !restarted && !restarted_lately {
        return RESTART;
    }
    if offline >= WIFI_OFF_ON_AFTER_MS
        && (wifi_off_on_at == 0 || offline - wifi_off_on_at >= WIFI_OFF_ON_EVERY_MS)
    {
        return WIFI_OFF_ON;
    }
    SCAN
}

/// The drop log ("ended:lasted" in ms, comma-separated) with this one added and those over a week old dropped.
pub fn add(log: &str, ended_at: i64, lasted: i64) -> String {
    let mut drops = read(log, ended_at);
    drops.push((ended_at, lasted.max(0)));
    drops
        .iter()
        .map(|(e, l)| format!("{e}:{l}"))
        .collect::<Vec<_>>()
        .join(",")
}

/// "2 drops this week, longest 40 min"; empty when there was none in the last 7 days.
pub fn week(log: &str, now: i64) -> String {
    let drops = read(log, now);
    let Some(longest) = drops.iter().map(|d| d.1).max() else {
        return String::new();
    };
    let n = drops.len();
    format!(
        "{n} {} this week, longest {}",
        if n == 1 { "drop" } else { "drops" },
        duration(longest)
    )
}

/// The Wi-Fi rejoin line: "Back after 12 min (Wi-Fi off and on); 2 drops this week, longest 40 min".
pub fn words(lasted: i64, fixed_by: &str, log: &str, now: i64) -> String {
    let week = week(log, now);
    let tail = if week.is_empty() {
        String::new()
    } else {
        format!("; {week}")
    };
    format!("Back after {} ({fixed_by}){tail}", duration(lasted))
}

/// "40 s", "12 min", "2 h 5 min".
pub fn duration(ms: i64) -> String {
    let seconds = ms.max(0) / 1000;
    if seconds < 60 {
        return format!("{seconds} s");
    }
    let minutes = seconds / 60;
    if minutes < 60 {
        return format!("{minutes} min");
    }
    let rest = if minutes % 60 == 0 {
        String::new()
    } else {
        format!(" {} min", minutes % 60)
    };
    format!("{} h{rest}", minutes / 60)
}

/// The drops that ended in the 7 days before now; unreadable entries are skipped.
fn read(log: &str, now: i64) -> Vec<(i64, i64)> {
    log.split(',')
        .filter_map(|entry| {
            let (ended, lasted) = entry.split_once(':')?;
            if lasted.contains(':') {
                return None;
            }
            let (ended, lasted) = (
                ended.trim().parse::<i64>().ok()?,
                lasted.trim().parse::<i64>().ok()?,
            );
            (ended <= now && now - ended < WEEK_MS).then_some((ended, lasted))
        })
        .collect()
}
