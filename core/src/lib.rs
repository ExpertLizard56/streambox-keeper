//! StreamBox Keeper's core, in Rust; the Java side (the app's screens, alarms and the TV remote service) calls it
//! through `Core.java`.
//!
//! - `adb`: the box's own ADB (127.0.0.1:5555) and a Fire TV's, with its key (the same files as before, so a box that
//!   allowed this app once isn't asked again). Every call has a time limit.
//! - `keep`: Keep my settings' decision.
//! - `drops`: Back on Wi-Fi after a drop: the next step, and the drop log in words.
//! - `dumps`: reading what the box's own commands print (Google Assistant, the remote's set-up and mic, what's in use)
//!   and picking an update's file.
//!
//! Lists come back to Java as text records: a line each, tab-separated (`out`).

pub mod adb;
pub mod drops;
pub mod dumps;
pub mod keep;
pub mod out;

#[cfg(target_os = "android")]
mod android;
