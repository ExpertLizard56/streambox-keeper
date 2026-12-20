//! An ADB client over the network (port 5555): the box's own (SelfAdb, 127.0.0.1) and a Fire TV's (FireTv).
//!
//! The key is the app's own pair in its files folder, `adbkey` (PKCS#8, PEM) and `adbkey.pub` (ADB's own public key
//! format, "<base64> unknown@unknown"), the same files the app has used since 0.1.0, so a box or TV that allowed it
//! once isn't asked again. Made on first use when missing.
//!
//! One connection carries one stream: a one-off command (`shell`), a file copy (`push`), or a long-lived stream
//! (`Live`, a pointer-free handle Java holds as a number) read and written while it runs. Until the box answers its
//! "Allow USB debugging?" question a connection waits; every wait here has a time limit, so nothing hangs.

use base64::Engine;
use base64::engine::general_purpose::STANDARD;
use rsa::pkcs1::DecodeRsaPrivateKey;
use rsa::pkcs8::{DecodePrivateKey, EncodePrivateKey};
use rsa::traits::PublicKeyParts;
use rsa::{BigUint, Pkcs1v15Sign, RsaPrivateKey};
use std::collections::HashMap;
use std::io::{self, Read, Write};
use std::net::{Shutdown, TcpStream, ToSocketAddrs};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicI64, Ordering};
use std::sync::{Arc, Condvar, Mutex, OnceLock};
use std::time::{Duration, Instant};

const CNXN: u32 = 0x4e58_4e43;
const AUTH: u32 = 0x4854_5541;
const OPEN: u32 = 0x4e45_504f;
const OKAY: u32 = 0x5941_4b4f;
const CLSE: u32 = 0x4553_4c43;
const WRTE: u32 = 0x4554_5257;
const VERSION: u32 = 0x0100_0000;
/// The most this side takes in one packet; the device says its own in its CNXN.
const MAX_DATA: u32 = 256 * 1024;
const AUTH_TOKEN: u32 = 1;
const AUTH_SIGNATURE: u32 = 2;
const AUTH_RSAPUBLICKEY: u32 = 3;
/// The sync protocol's largest DATA piece.
const SYNC_DATA: usize = 64 * 1024;
/// The most a long-lived stream holds that hasn't been read.
const KEEP_UNREAD: usize = 64 * 1024;

pub type Result<T> = std::result::Result<T, String>;

fn err(what: &str, e: impl std::fmt::Display) -> String {
    format!("{what}: {e}")
}

// --- the key ---

pub struct Key {
    private: RsaPrivateKey,
    /// adbkey.pub as it is, with the terminating zero ADB expects.
    public: Vec<u8>,
}

/// The key in this folder, read once per folder and kept; made when either file is missing.
pub fn key(dir: &Path) -> Result<Arc<Key>> {
    static KEYS: OnceLock<Mutex<HashMap<PathBuf, Arc<Key>>>> = OnceLock::new();
    let keys = KEYS.get_or_init(Default::default);
    if let Some(k) = keys.lock().unwrap().get(dir) {
        return Ok(k.clone());
    }
    let private_file = dir.join("adbkey");
    let public_file = dir.join("adbkey.pub");
    if !private_file.exists() || !public_file.exists() {
        make_key(&private_file, &public_file)?;
    }
    let pem = std::fs::read_to_string(&private_file).map_err(|e| err("reading adbkey", e))?;
    let b64: String = pem
        .lines()
        .filter(|l| !l.starts_with("-----"))
        .flat_map(|l| l.chars())
        .filter(|c| !c.is_whitespace())
        .collect();
    let der = STANDARD.decode(b64).map_err(|e| err("adbkey", e))?;
    let private = RsaPrivateKey::from_pkcs8_der(&der)
        .or_else(|_| RsaPrivateKey::from_pkcs1_der(&der))
        .map_err(|e| err("adbkey", e))?;
    let mut public = std::fs::read(&public_file).map_err(|e| err("reading adbkey.pub", e))?;
    public.push(0);
    let k = Arc::new(Key { private, public });
    keys.lock().unwrap().insert(dir.to_path_buf(), k.clone());
    Ok(k)
}

fn make_key(private_file: &Path, public_file: &Path) -> Result<()> {
    let k = RsaPrivateKey::new(&mut rand::rngs::OsRng, 2048).map_err(|e| err("making a key", e))?;
    let der = k.to_pkcs8_der().map_err(|e| err("making a key", e))?;
    let b64 = STANDARD.encode(der.as_bytes());
    let mut pem = String::from("-----BEGIN PRIVATE KEY-----\n");
    for chunk in b64.as_bytes().chunks(64) {
        pem.push_str(std::str::from_utf8(chunk).unwrap_or_default());
        pem.push('\n');
    }
    pem.push_str("-----END PRIVATE KEY-----\n");
    let public = format!(
        "{} unknown@unknown",
        STANDARD.encode(adb_public(k.n(), k.e()))
    );
    std::fs::write(private_file, pem).map_err(|e| err("writing adbkey", e))?;
    std::fs::write(public_file, public).map_err(|e| err("writing adbkey.pub", e))
}

/// ADB's public key: 64 words of n with the Montgomery values its verifier wants, all little-endian.
fn adb_public(n: &BigUint, e: &BigUint) -> Vec<u8> {
    const WORDS: usize = 64;
    let n_bytes = padded(n, WORDS * 4);
    let n0 = u32::from_le_bytes([n_bytes[0], n_bytes[1], n_bytes[2], n_bytes[3]]);
    // The inverse of n0 mod 2^32 by Newton's method, then negated.
    let mut inv: u32 = n0;
    for _ in 0..5 {
        inv = inv.wrapping_mul(2u32.wrapping_sub(n0.wrapping_mul(inv)));
    }
    let rr = (BigUint::from(1u32) << (WORDS * 32 * 2)) % n;
    let e_bytes = padded(e, 4);
    let mut out = Vec::with_capacity(4 + 4 + WORDS * 8 + 4);
    out.extend_from_slice(&(WORDS as u32).to_le_bytes());
    out.extend_from_slice(&inv.wrapping_neg().to_le_bytes());
    out.extend_from_slice(&n_bytes);
    out.extend_from_slice(&padded(&rr, WORDS * 4));
    out.extend_from_slice(&e_bytes[..4]);
    out
}

fn padded(v: &BigUint, len: usize) -> Vec<u8> {
    let mut b = v.to_bytes_le();
    b.resize(len.max(b.len()), 0);
    b
}

// --- packets ---

struct Packet {
    cmd: u32,
    arg0: u32,
    arg1: u32,
    data: Vec<u8>,
}

fn packet(cmd: u32, arg0: u32, arg1: u32, data: &[u8]) -> Vec<u8> {
    let sum = data.iter().fold(0u32, |a, &b| a.wrapping_add(b as u32));
    let mut out = Vec::with_capacity(24 + data.len());
    for v in [cmd, arg0, arg1, data.len() as u32, sum, cmd ^ 0xffff_ffff] {
        out.extend_from_slice(&v.to_le_bytes());
    }
    out.extend_from_slice(data);
    out
}

fn recv(s: &mut impl Read) -> io::Result<Packet> {
    let mut h = [0u8; 24];
    s.read_exact(&mut h)?;
    let word = |i: usize| u32::from_le_bytes([h[i], h[i + 1], h[i + 2], h[i + 3]]);
    let (cmd, arg0, arg1, len, magic) = (word(0), word(4), word(8), word(12), word(20));
    if magic != cmd ^ 0xffff_ffff || len > 16 * 1024 * 1024 {
        return Err(io::Error::new(
            io::ErrorKind::InvalidData,
            "not an ADB answer",
        ));
    }
    let mut data = vec![0u8; len as usize];
    s.read_exact(&mut data)?;
    Ok(Packet {
        cmd,
        arg0,
        arg1,
        data,
    })
}

fn io_err(what: &str, e: io::Error) -> String {
    match e.kind() {
        io::ErrorKind::WouldBlock | io::ErrorKind::TimedOut => format!("{what}: no answer in time"),
        _ => err(what, e),
    }
}

// --- a connection ---

/// A connection that has said hello and been let in.
pub struct Conn {
    s: TcpStream,
    max: usize,
    next_local: u32,
    deadline: Instant,
}

impl Conn {
    /// Connects and logs in with the key; gives up at the time limit (also while the box's question is unanswered).
    pub fn new(key: &Key, host: &str, port: u16, limit: Duration) -> Result<Conn> {
        let deadline = Instant::now() + limit;
        let addr = (host, port)
            .to_socket_addrs()
            .map_err(|e| err("address", e))?
            .next()
            .ok_or("no address")?;
        let s = TcpStream::connect_timeout(&addr, limit.min(Duration::from_secs(10)))
            .map_err(|e| io_err("connecting", e))?;
        let _ = s.set_nodelay(true);
        let mut c = Conn {
            s,
            max: 4096,
            next_local: 1,
            deadline,
        };
        c.limit()?;
        c.send(CNXN, VERSION, MAX_DATA, b"host::\0")?;
        let (mut signed, mut offered) = (false, false);
        loop {
            let p = c.recv("logging in")?;
            match p.cmd {
                CNXN => {
                    c.max = (p.arg1.clamp(4096, MAX_DATA)) as usize;
                    return Ok(c);
                }
                AUTH if p.arg0 == AUTH_TOKEN => {
                    if !signed {
                        let sig = key
                            .private
                            .sign(Pkcs1v15Sign::new::<sha1::Sha1>(), &p.data)
                            .map_err(|e| err("signing", e))?;
                        c.send(AUTH, AUTH_SIGNATURE, 0, &sig)?;
                        signed = true;
                    } else if !offered {
                        // Not known yet: offer the key, and the box asks on its screen.
                        c.send(AUTH, AUTH_RSAPUBLICKEY, 0, &key.public)?;
                        offered = true;
                    } else {
                        return Err("not allowed on the device".into());
                    }
                }
                _ => {}
            }
        }
    }

    /// The socket's wait, set to what's left of the time limit.
    fn limit(&mut self) -> Result<()> {
        let left = self.deadline.saturating_duration_since(Instant::now());
        if left.is_zero() {
            return Err("no answer in time".into());
        }
        let _ = self.s.set_read_timeout(Some(left));
        let _ = self.s.set_write_timeout(Some(left));
        Ok(())
    }

    fn send(&mut self, cmd: u32, arg0: u32, arg1: u32, data: &[u8]) -> Result<()> {
        self.s
            .write_all(&packet(cmd, arg0, arg1, data))
            .map_err(|e| io_err("sending", e))
    }

    fn recv(&mut self, what: &str) -> Result<Packet> {
        self.limit()?;
        recv(&mut self.s).map_err(|e| io_err(what, e))
    }

    /// Opens a stream to a service ("shell:...", "sync:"); its ids, ours and the device's.
    fn open(&mut self, service: &str) -> Result<(u32, u32)> {
        let local = self.next_local;
        self.next_local += 1;
        let mut name = service.as_bytes().to_vec();
        name.push(0);
        self.send(OPEN, local, 0, &name)?;
        loop {
            let p = self.recv("opening")?;
            match p.cmd {
                OKAY if p.arg1 == local => return Ok((local, p.arg0)),
                CLSE if p.arg1 == local || p.arg1 == 0 => {
                    return Err(format!("the device refused {service}"));
                }
                _ => {}
            }
        }
    }

    /// Writes to the stream, a packet at a time, each once the device has taken the last.
    fn write(&mut self, ids: (u32, u32), data: &[u8], early: &mut Vec<u8>) -> Result<()> {
        for chunk in data.chunks(self.max) {
            self.send(WRTE, ids.0, ids.1, chunk)?;
            loop {
                let p = self.recv("writing")?;
                match p.cmd {
                    OKAY if p.arg1 == ids.0 => break,
                    WRTE if p.arg1 == ids.0 => {
                        early.extend_from_slice(&p.data);
                        self.send(OKAY, ids.0, ids.1, &[])?;
                    }
                    CLSE if p.arg1 == ids.0 => return Err("the device closed the stream".into()),
                    _ => {}
                }
            }
        }
        Ok(())
    }

    /// Reads until the stream ends, or until `enough` says what's come is enough.
    fn read(
        &mut self,
        ids: (u32, u32),
        mut out: Vec<u8>,
        enough: impl Fn(&[u8]) -> bool,
    ) -> Result<Vec<u8>> {
        while !enough(&out) {
            let p = self.recv("reading")?;
            match p.cmd {
                WRTE if p.arg1 == ids.0 => {
                    out.extend_from_slice(&p.data);
                    self.send(OKAY, ids.0, ids.1, &[])?;
                }
                CLSE if p.arg1 == ids.0 => {
                    let _ = self.send(CLSE, ids.0, ids.1, &[]);
                    return Ok(out);
                }
                _ => {}
            }
        }
        Ok(out)
    }

    /// A shell command's output (its errors mixed in, as the shell prints them).
    pub fn shell(&mut self, command: &str) -> Result<String> {
        let ids = self.open(&format!("shell:{command}"))?;
        let out = self.read(ids, Vec::new(), |_| false)?;
        Ok(String::from_utf8_lossy(&out).into_owned())
    }

    /// Copies a file to the device (the sync protocol's SEND), with its mode and change time.
    pub fn push(&mut self, local: &Path, remote: &str, mode: u32) -> Result<()> {
        let data = std::fs::read(local).map_err(|e| err("reading the file", e))?;
        let mtime = std::fs::metadata(local)
            .and_then(|m| m.modified())
            .ok()
            .and_then(|t| t.duration_since(std::time::UNIX_EPOCH).ok())
            .map(|d| d.as_secs() as u32)
            .unwrap_or(0);
        let ids = self.open("sync:")?;
        // The mode as a whole st_mode, a regular file.
        let spec = format!("{remote},{}", 0o100000 | (mode & 0o7777));
        let mut msg = Vec::with_capacity(data.len() + data.len() / SYNC_DATA * 8 + 64);
        msg.extend_from_slice(b"SEND");
        msg.extend_from_slice(&(spec.len() as u32).to_le_bytes());
        msg.extend_from_slice(spec.as_bytes());
        for chunk in data.chunks(SYNC_DATA) {
            msg.extend_from_slice(b"DATA");
            msg.extend_from_slice(&(chunk.len() as u32).to_le_bytes());
            msg.extend_from_slice(chunk);
        }
        msg.extend_from_slice(b"DONE");
        msg.extend_from_slice(&mtime.to_le_bytes());
        let mut early = Vec::new();
        self.write(ids, &msg, &mut early)?;
        let answer = self.read(ids, early, |got| {
            got.len() >= 8 && (got.starts_with(b"OKAY") || got.len() >= 8 + u32_at(got, 4) as usize)
        })?;
        let _ = self.write(ids, b"QUIT\0\0\0\0", &mut Vec::new());
        if answer.starts_with(b"OKAY") {
            Ok(())
        } else if answer.starts_with(b"FAIL") && answer.len() >= 8 {
            let n = (u32_at(&answer, 4) as usize).min(answer.len() - 8);
            Err(format!(
                "copy refused: {}",
                String::from_utf8_lossy(&answer[8..8 + n])
            ))
        } else {
            Err("copy: no answer".into())
        }
    }
}

fn u32_at(b: &[u8], i: usize) -> u32 {
    u32::from_le_bytes([b[i], b[i + 1], b[i + 2], b[i + 3]])
}

// --- the calls Java makes ---

/// A one-off shell command.
pub fn shell(dir: &Path, host: &str, port: u16, command: &str, limit: Duration) -> Result<String> {
    Conn::new(&*key(dir)?, host, port, limit)?.shell(command)
}

/// Copies a file over.
pub fn push(
    dir: &Path,
    host: &str,
    port: u16,
    local: &Path,
    remote: &str,
    mode: u32,
    limit: Duration,
) -> Result<()> {
    Conn::new(&*key(dir)?, host, port, limit)?.push(local, remote, mode)
}

/// Installs an APK over the installed app (pm install -r), through a copy in /data/local/tmp; pm's answer.
pub fn install(dir: &Path, host: &str, port: u16, apk: &Path, limit: Duration) -> Result<String> {
    let name = apk
        .file_name()
        .and_then(|n| n.to_str())
        .unwrap_or("update.apk")
        .replace('\'', "");
    let remote = format!("/data/local/tmp/{name}");
    let mut c = Conn::new(&*key(dir)?, host, port, limit)?;
    c.push(apk, &remote, 0o644)?;
    Ok(
        c.shell(&format!("pm install -r '{remote}'; rm -f '{remote}'"))?
            .trim()
            .to_string(),
    )
}

// --- long-lived streams ---

struct LiveState {
    buf: Vec<u8>,
    closed: bool,
    can_write: bool,
}

/// A stream that stays open (the Fire TV's watch loop, its key shell, FireKeys): a thread of its own takes what
/// arrives; Java reads lines and writes text. Closing it from any thread ends a read waiting on it.
pub struct Live {
    out: Mutex<TcpStream>,
    ids: (u32, u32),
    max: usize,
    state: Mutex<LiveState>,
    changed: Condvar,
}

impl Live {
    fn open(
        dir: &Path,
        host: &str,
        port: u16,
        service: &str,
        limit: Duration,
    ) -> Result<Arc<Live>> {
        let mut c = Conn::new(&*key(dir)?, host, port, limit)?;
        let ids = c.open(service)?;
        let _ = c.s.set_read_timeout(None);
        let _ = c.s.set_write_timeout(Some(Duration::from_secs(15)));
        let reader = c.s.try_clone().map_err(|e| err("stream", e))?;
        let live = Arc::new(Live {
            out: Mutex::new(c.s),
            ids,
            max: c.max,
            state: Mutex::new(LiveState {
                buf: Vec::new(),
                closed: false,
                can_write: true,
            }),
            changed: Condvar::new(),
        });
        let pump = live.clone();
        std::thread::Builder::new()
            .name("adb-stream".into())
            .spawn(move || pump.pump(reader))
            .map_err(|e| err("stream", e))?;
        Ok(live)
    }

    fn pump(&self, mut reader: TcpStream) {
        while let Ok(p) = recv(&mut reader) {
            if p.arg1 != self.ids.0 {
                continue;
            }
            match p.cmd {
                WRTE => {
                    {
                        let mut st = self.state.lock().unwrap();
                        st.buf.extend_from_slice(&p.data);
                        // A stream nobody reads (a key shell's echo) keeps only its latest output.
                        if st.buf.len() > KEEP_UNREAD {
                            let extra = st.buf.len() - KEEP_UNREAD;
                            st.buf.drain(..extra);
                        }
                    }
                    self.changed.notify_all();
                    let ok = packet(OKAY, self.ids.0, self.ids.1, &[]);
                    if self.out.lock().unwrap().write_all(&ok).is_err() {
                        break;
                    }
                }
                OKAY => {
                    self.state.lock().unwrap().can_write = true;
                    self.changed.notify_all();
                }
                CLSE => break,
                _ => {}
            }
        }
        self.close();
    }

    /// The next line without its ending; None once the stream has ended and nothing's left.
    fn read_line(&self) -> Option<String> {
        let mut st = self.state.lock().unwrap();
        loop {
            if let Some(i) = st.buf.iter().position(|&b| b == b'\n') {
                let line: Vec<u8> = st.buf.drain(..=i).collect();
                let text = String::from_utf8_lossy(&line[..i]);
                return Some(text.trim_end_matches('\r').to_string());
            }
            if st.closed {
                if st.buf.is_empty() {
                    return None;
                }
                let rest = std::mem::take(&mut st.buf);
                return Some(String::from_utf8_lossy(&rest).into_owned());
            }
            st = self.changed.wait(st).unwrap();
        }
    }

    fn write(&self, data: &[u8]) -> Result<()> {
        for chunk in data.chunks(self.max) {
            {
                let mut st = self.state.lock().unwrap();
                while !st.can_write && !st.closed {
                    let (s, timeout) = self
                        .changed
                        .wait_timeout(st, Duration::from_secs(15))
                        .unwrap();
                    st = s;
                    if timeout.timed_out() && !st.can_write {
                        return Err("the device stopped taking input".into());
                    }
                }
                if st.closed {
                    return Err("the stream is closed".into());
                }
                st.can_write = false;
            }
            self.out
                .lock()
                .unwrap()
                .write_all(&packet(WRTE, self.ids.0, self.ids.1, chunk))
                .map_err(|e| io_err("writing", e))?;
        }
        Ok(())
    }

    fn close(&self) {
        {
            let mut st = self.state.lock().unwrap();
            if st.closed {
                return;
            }
            st.closed = true;
        }
        self.changed.notify_all();
        if let Ok(s) = self.out.lock() {
            let _ = s.shutdown(Shutdown::Both);
        }
    }
}

fn streams() -> &'static Mutex<HashMap<i64, Arc<Live>>> {
    static STREAMS: OnceLock<Mutex<HashMap<i64, Arc<Live>>>> = OnceLock::new();
    STREAMS.get_or_init(Default::default)
}

fn stream(handle: i64) -> Option<Arc<Live>> {
    streams().lock().unwrap().get(&handle).cloned()
}

/// Opens a long-lived stream; its handle (never 0).
pub fn live_open(dir: &Path, host: &str, port: u16, service: &str, limit: Duration) -> Result<i64> {
    static NEXT: AtomicI64 = AtomicI64::new(1);
    let live = Live::open(dir, host, port, service, limit)?;
    let handle = NEXT.fetch_add(1, Ordering::Relaxed);
    streams().lock().unwrap().insert(handle, live);
    Ok(handle)
}

pub fn live_read_line(handle: i64) -> Option<String> {
    stream(handle)?.read_line()
}

pub fn live_write(handle: i64, text: &str) -> Result<()> {
    stream(handle)
        .ok_or("the stream is closed")?
        .write(text.as_bytes())
}

/// Closes it (a read waiting on it then ends) and forgets the handle.
pub fn live_close(handle: i64) {
    if let Some(live) = streams().lock().unwrap().remove(&handle) {
        live.close();
    }
}
