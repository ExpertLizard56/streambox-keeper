# StreamBox Keeper (public)

StreamBox Keeper, for any Google TV / Android TV box. Any AI tool starts here (Claude Code reads it through
`CLAUDE.md`). Made Nov 8 from the owner's private app. Since Nov 14 there is only this one version: the owner's boxes
run it too, set up on its own screen like anyone's. A home-only need goes in a separate app (the box health report is
Home Watch's box app, which reads `StatusProvider`), never into this one.

## Rules

- **Nothing from the owner's home goes in here:** no addresses, names, device lists, or home apps.
  This repository is meant to be public.
- Same package for good: `io.github.expertlizard56.streamingboxkeeper`. Releases are signed with the release key
  (`keystore.properties`, never committed). Losing it means installed copies can't be updated.
- Every feature has a switch (`Features`); app updates are off until the person turns them on.
- Onn-only behaviour (its remote's TV and star buttons) only on an Onn box (`LinkService.ONN`).
- Test on the Onn box emulators first (`scripts/tv-emulator`); real boxes need no ask,
  and only after checking nobody's using them.
- Commit with explicit paths, ending with a line naming the AI and model.

## Tests

None (removed Dec 19). Nothing runs on commit or push.
- The private build gets all of this by building this repository's code, so what has to pass there is its own
  `assembleRelease`.

## Building

Rust (stable) with the Android targets (`rustup target add aarch64-linux-android armv7-linux-androideabi`) and the NDK
named by `rustNdk` in gradle.properties. Gradle builds the core first (`cargo build --release` per processor, into
`~/.cargo-target/keeper-core`). Releases carry the two ARM builds; for an emulator add `-Pabis=x86` (or `x86_64`).
The core's code is in `core/src`: adb.rs, keep.rs, drops.rs, dumps.rs, android.rs (the JNI calls).

## Map (app/src/main/java/io/github/expertlizard56/streamingboxkeeper)

| File | What |
| --- | --- |
| `MainActivity`, `Page`, `SetUp` | The home page: set-up steps only while one needs doing (yellow), then a card per page with how it stands. `SetUp` reads how the box is set up through its own ADB, off the main thread; `Page` draws at once from the last reading and again when the new one is in, and holds the set-up cards the pages share |
| `RemoteActivity`, `UpkeepActivity`, `BoxActivity`, `AboutActivity` | The pages behind it: TV & Remote; Upkeep (Wi-Fi, cleanup, restart, sleep with the TV, each with its switch and what it last did: `lastRejoin`, `lastTidy`, `lastRestart`, `lastSleep`); Box Settings (Keep my settings, Google Assistant); About (version, system access, `lastSelfUpdate`, and `selfUpdateCheck`: every self-update check's result, worded by `Updater.checkWords`). A new setting goes on the page it belongs to, never on the home page |
| `Features` | The switches |
| `Check` | 5-minute wake-up alarm: Keep my settings first (`KeepSettings`), then Wi-Fi rejoin (offline: a minute of `cmd wifi start-scan`, then the step `WifiDrops` picks: `svc wifi disable; sleep 3; svc wifi enable` and up to a minute's wait, or a quiet restart like Jobs' (skipped while the TV is on, one-touch play off for it, switched back on at the first check after the box is up, online or not). The outage is in the "keeper" prefs, so it outlasts a restart: `offlineBoot`, `offlineFrom`, `offlineEarlier` and `offlineSoFar` (`WifiDrops.Outage`, saved every round and right before the restart) and the steps tried; one round at a time. After a boot there is one extra check, 15 s before the 3 start-up minutes are over (`WifiDrops.nextCheck`), so a box online by then is seen in time: Android freezes the app 10 s after a broadcast when LinkService is off, so a thread waiting for it would not do. Back online it records the drop (`wifiDropLog`, `lastRejoin`), or nothing if the box was only starting up. The first check after updating from 0.1.10 or older forgets the drops recorded until then, once (`oldDropsForgotten`). `lastNetwork` is the interface it was last online on), then the Google Assistant re-check (`Assistant`), then Jobs, then `RootWatch`, then the daily self-update (when app updates are on and it's on their list) |
| `Jobs` | Cleanup (once a day, the first time after 3 AM the box has been asleep 30 minutes; done only when its result file is read, else up to 3 tries and "Didn't finish" in `lastTidy`), weekly restart (reads swap itself, works with the cleanup off or failed; one-touch play off just for the restart); sleep when the TV is off (`sleepWithTv`, every check, online or not: the TV says standby, nothing playing, no remote button, for 9 minutes; `AskTv` asks the TV over CEC now, since `dumpsys hdmi_control` only has its last answer, and Keeper's own link to the TV wins when it says on; no answer never counts as off); runs the app updates. A job left running in the box's shell must start with `trap '' HUP;`: `nohup` alone is too late, the hangup when Keeper disconnects kills it (0.1.12 to 0.1.18 never finished a cleanup) |
| `AppSources`, `AppsActivity` | App updates for any app: a Downloader code (its aftv.news page names the link), a GitHub page (newest release, or the one a `/releases/tag/x` link names; the file for this box's processor, the highest version of it) or a direct .apk link; only the same package, newer, installs. It installs when that app isn't in use (`inUse`: on screen while awake, or playing sound, from one `IN_USE` shell call), asleep or not. `KNOWN` apps (SmartTube, Moonlight, Home Watch, the StreamBox Home home screen, Media Hub's TV and Music apps, which also update themselves while open) go on the list once, when first seen on the box, even after setup (`knownOffered`); one taken off stays off |
| `Updater` | Self-update from this repository's GitHub releases (`streambox-keeper-<version>.apk`), for StreamBox Keeper's own listing in the app updates (AppSources skips it); writes that listing's status |
| `Core` | The Java side of the Rust core (`core/`, crate keeper-core, `libkeeper_core.so`): ADB (login with the app's own key files in filesDir, shell, install, push, live streams), Keep my settings' decisions, Wi-Fi drop steps and log, the parse of dumpsys/shell output, version compare. Records go across as lines of tab-separated fields |
| `SelfAdb` | The box's own ADB (127.0.0.1:5555) through Core, allowed once on the box |
| `Assistant` | Google Assistant switched off (switch `ASSISTANT`, off until turned on), so the remote's mic button can't start it (on Google TV it does so from the remote's own voice signal, which no key filter sees): `pm disable-user --user 0 com.google.android.katniss`, then, only where `com.google.android.tts` is installed, Google TTS's recognition service put in `voice_recognition_service`, so apps' voice search keeps the mic (tested by hand on an Onn 4K Plus Nov 14). Back on: `pm enable`. Check re-reads both in one shell call at every wake-up and redoes whichever a system update undid. If the mic then sends no sound at all, the remote needs pairing again (the screen says so) |
| `KeepSettings`, `KeptSettings`, `KeepNames`, `core/src/keep.rs` | Keep my settings (switch `KEEP_SETTINGS`, off until turned on): after a firmware update (`ro.build.fingerprint` changed) puts back what the person had. Same fingerprint: the box's current values become the remembered ones, so the person's own changes stand. Kept: frame rate matching, HDR conversion (takes effect at the next restart; the box isn't restarted for it), sound format and the formats picked by hand, screen saver, Home app, apps turned off (enabled=3 for user 0, a set; enabled=2 is the firmware's and isn't kept; an app gone from the box is forgotten), box name, voice typing service (left alone while `ASSISTANT` is on, which has its own), button helpers (accessibility services, a set: missing ones are added back next to whatever else is there, never removed), its own LinkService entry, location, Wi-Fi and Bluetooth scanning, the internet check and automatic system updates. A setting the box says is unset counts as reset, not chosen: what's remembered stays, and one never set isn't remembered; an unreadable value is skipped. Nothing built in. Security settings (adb install checks) are not kept on purpose. `keep.rs` is the decision, `KeptSettings` parses the one SelfAdb read and holds the plain words, `KeepNames` the apps' names (needs `QUERY_ALL_PACKAGES`). Runs first in each Check and when switched on. "Put back now" (`offers`, `putBack`): each remembered value that was replaced stays in `was.<key>` / `was.at.<key>` for 30 days, and the person ticks what to put back. Last put-back in `lastSettingsFix` |
| `AskTv` | Asks the TV over CEC whether it's on. Run from the app's own APK as the box's shell (`CLASSPATH=<apk> app_process / …AskTv`), so `app/proguard-rules.pro` keeps its name |
| `InstallFor` | Another app hands over its own newer version (broadcast `…INSTALL_UPDATE`, APK as a content: link, a PendingIntent for the answer) and it goes in through SelfAdb: an ADB install, which Google's 2027 developer verification leaves alone. Only the asker's own package, installed, same key, newer (switch `INSTALL_FOR_APPS`, on by default). Tested on the emulator Nov 9 with a TV app update (300 to 308) |
| `LinkService` | The TV remote (accessibility service): forwards keys while the TV is elsewhere, the Input button; every 15 min puts the saved TV input right if the box's HDMI-CEC port says another (a wrong input makes Back do nothing and Home switch the TV away) |
| `InputKey`, `InputKeyActivity` | Which button opens the input menu: the Input button (screen-with-arrow symbol, `res/drawable/input_button.xml`, drawn into text by `InputKey.label`) and ★ always (the same symbol on different remotes: MACRO_1 on an Onn remote, FEATURED_APP_1 on others, so on an Onn remote FEATURED_APP_1 — its "Free TV" button — is not Input), plus an Onn remote's TV button; someone with another remote adds its button by pressing it (arrows, OK, Back, Home, power, volume can't be). While that screen is open LinkService takes no keys |
| `RemoteSetup` | The remote's own power, volume and Input buttons as Google TV set them up (`dumpsys activity service com.google.android.tv.axel/.remote.IrService` through SelfAdb: NONE, IR, CEC, BROADCAST or a device name); TV & Remote's card opens Google TV's own wizard (`com.google.android.tv.IR_WIZARD`); warns when Input or ★ ("Magic", anything but "Software [...]") is set to switch the TV by infrared while it also opens the menu. Not on the emulator (no axel) |
| `RemoteMic` | A remote whose buttons work but whose mic Google TV never set up (paired during first setup, Onn 4K Plus Nov 14: voice search heard nothing): a bonded LE device named like a remote ("Remote" in its name) whose address is missing from, or not READY in, the remote service's "BLE remotes:" list (`dumpsys bluetooth_manager` and `dumpsys activity service com.google.android.tv.remote.service/.RemoteService`, one SelfAdb call). The home page then says to forget the remote and pair it again; nothing when there's no remote service (the emulator) |
| `RemapApps` | A button-remapping app (Button Mapper...) gets the remote's buttons, except the Input button: the CleanYourTV home screen's own button helpers are switched off while one is on. Android hands each key to every key-filtering app at once, so a remapper mapped to the Input button acts too; if that pushes the input menu away within 0.9 s, LinkService opens it again |
| `BlockedKeys`, `BlockedKeysActivity` | Disable remote buttons (an app button for an app that isn't installed): added on their own page by pressing them, each one a card that removes it; LinkService takes them first, after the Input button. The buttons InputKey refuses, and Input itself, can't be added |
| `WifiDrops` | Back on Wi-Fi after a drop's decision (in the Rust core, `core/src/drops.rs`): only on a box last online on Wi-Fi (`wlan`; Ethernet or never seen online gets the scan only), about 10 min offline Wi-Fi off and on (again every 30 min), about 30 min a restart, once per outage and never within 6 hours of the last one (`rejoinRestartAt` or the weekly `restartedAt`). `Outage` counts how long it has lasted on the time since boot plus what earlier boots built up, never the wall clock (a box has no battery clock: after a restart it can be days behind until network time sets it; 0.1.10 recorded a 30-second start-up as 62 hours). The wall clock is only for when a drop ended and the 6 hours. Online within 3 minutes of booting with no outage open before it is a start-up, not a drop. Also keeps the last 7 days' drops and words them ("Back after 12 min (Wi-Fi off and on); 2 drops this week, longest 40 min") |
| `StatusProvider` | Read only, for another app on the box (a health monitor): `content://io.github.expertlizard56.streamingboxkeeper.status`, rows of name and value (version, lastTidy, lastRestart, lastSleep, lastAppUpdate, lastSettingsFix, wifiDrops: "2 drops this week, longest 40 min" or empty, tvRemote, tvRemoteProblem, tvOn, tvShowing, tvShowingName, tvChangedAt, tvVolume: 1 when volume buttons would be heard, a Roku or the box's volume keys going to the TV over CEC, looked at every 10 min through SelfAdb). Nothing private goes in it: any app can read it |
| `TvState` | What the TV is doing as LinkService last saw it settle (1.5 s, since a switch passes through the TV's home screen): on, what it shows, that input's name. Each change goes as an explicit `…TV_CHANGED` broadcast to every app with a receiver for it (at most one in 3 s), so a health monitor on the box can report it at once; nothing about the TV leaves the box from Keeper |
| `TvCommand` | Works the TV for a shell user on the box: `adb shell am broadcast -a io.github.expertlizard56.streamingboxkeeper.RUN --es tv <state, on, off, box, home, up, down, mute, inputs, input:<id>, key:<up|down|left|right|ok|back|play|rew|ff|info>, level, level:<0-100>, apps, launch:<id>, picture, sleep:<minutes>, text:<base64 UTF-8>>`, the answer in the broadcast's result data (tab-separated name=value, or error=...). TestRun takes it (shell only, DUMP permission). `level` answers level=<0-100 or -1> sleep=<minutes left>; the sleep timer turns the TV off from Keeper itself (gone if the app restarts); a Roku has no level to read, so level:<n> goes all the way down then n steps up; text types into the TV's search box |
| `Tv`, `Roku`, `FireTv`, `TvConfig`, `TvFinder` | The TV: which one (found by itself), and talking to it. FireTv watches the TV from a shell loop on it that looks (three dumpsys calls) only when the TV's event log says something changed, plus every 20 s (`WATCH`); never poll dumpsys in a tight loop there (Dec 6: a 0.4 s loop used ~40% of a core and made the TV lag). Whatever it leaves running on the TV must print something every 10 s: a sleeping TV doesn't notice a closed connection, and a silent program there stays for good (0.1.20 and older left one FireKeys per drop; `connect` closes those) |
| `InputPanelActivity`, `SetupActivity` | The input menu; finding and picking the TV |
| `Modules`, `ModuleSources`, `ModulesActivity` | Magisk modules, shown only on a box that has Magisk: what's on it, and installing the ones on `LISTED` when the person presses OK, never by itself. Any module on the box can be disabled, enabled or deleted (`Modules.change`: Magisk's own `disable` and `remove` marker files, read at the next restart; not while an install waits for one). Root is `su -c` through the box's own ADB, asked for only when the page is opened, and by `RootWatch` after that. The newest version comes from each maker's latest GitHub release when the page opens, checked against GitHub's SHA-256 and the id inside the file: a new version never waits for a StreamBox Keeper release or for anyone to check it (the owner's rule). A module whose variants share an id is an update only, matched by its name (`updates`). The list holds only modules' names and links: none of their code goes in here. `ModuleSources`: the ones the person added by GitHub page. The file picked is remembered by its name without version numbers (`shape`); a new release's file is downloaded once to read its `module.prop`, and versionCode decides what is newer |
| `RootWatch` | On a box that has or had Magisk: yellow cards on the home page (`Page.rootCards`) when root, a module, the block on Google's update server (`ota.googlezip.net` leading nowhere) or Google's updater being off is gone. Only what this box was once seen to have can go missing; it only warns, and "Stop warning" forgets it. Looks once an hour from Check, without root. The modules need root: read when the Modules page is opened, and after that once per restart, with the box asleep |
| `Screen` | The one look of the app's own pages (title, line, cards with a white edge when chosen, some with a switch): every page uses it. `start`, the cards, then `settle`, which keeps the remote's place when a page is drawn again |
| `app/firekeys` | FireKeys, kept running on a Fire TV for fast input switching (build.sh puts it in assets). Runs on the Fire TV's Android 9; on an Android 14 emulator it crashes at once |

## Releasing

Raise `versionCode` and `versionName` in `app/build.gradle`, build with the release key, and attach
`streambox-keeper-<versionName>.apk` to a GitHub release tagged `v<versionName>`. Installed copies with "Update
StreamBox Keeper" on pick it up within a day.

## Emulator notes

`adb shell input keyevent` (any source) never reaches LinkService's key filter, and the emulator console's key events
don't arrive either, so what a remote button does there is only tested with a real remote. The `onn_s905x5m` emulator
(Android 14) does show the "Allow USB debugging?" question (Nov 14: Ask now, tick Always allow, allow it), so system
access (and with it installing and switching the remote on in one press, and the Assistant switch) can be tested there.
The app only makes the box ask when its Allow system access step is pressed (`SelfAdb.knownAllowed`). Its network is Ethernet (eth0) and can't be taken down without root, so Back on Wi-Fi after a drop is tested with
TestRun's debug-only `offline:on`/`offline:off`, `rejoin:<minutes>` (one round, the outage made that old), `tv:1`/`tv:0`/`tv:` (what the TV answers, for `sleep` and `sleep:due`) and `check`
(Dec 6: scan only on Ethernet, Wi-Fi off and on at 10 min, the restart at 30 min and nothing more after it, the drop
recorded once back). Whether Wi-Fi off and on brings a real box back can only be seen on one.

## Real box notes (Onn 4K Pro, Android 14)

- Testing a remote button without a remote: the box's own `uinput` tool makes a pretend remote whose presses go through
  the key filter like a real one (`input keyevent` doesn't). A file of JSON lines, run as `uinput <file>`; the
  configuration types are numbers (100 = UI_SET_EVBIT with data [1], 101 = UI_SET_KEYBIT with the Linux key codes):
  `{"id":1,"command":"register","name":"Test remote","vid":4660,"pid":22136,"bus":"usb","configuration":[{"type":100,"data":[1]},{"type":101,"data":[264]}]}`,
  then `{"id":1,"command":"delay","duration":1500}`, `{"id":1,"command":"inject","events":[1,264,1,0,0,0]}`, a 100 ms
  delay and the release (`[1,264,0,0,0,0]`). Linux 264/265 are BUTTON_9/BUTTON_10 (Generic.kl), the Onn remote's app buttons.
- An Onn remote's app buttons (keycodes 196, 197...) are taken by `com.droidlogic.GlobalKeyReceiver`, which opens the
  app or its Play Store page before any window sees them; only the key filter (LinkService) gets them first. So
  InputKeyActivity and BlockedKeysActivity get their presses from LinkService while open (0.1.1).
- "Allow USB debugging?" jam: an ask the person didn't start (right after install, the box asleep) can leave adbd with
  "prompt currently pending, skipping" and no question on screen; every later ask then hangs. A reboot clears it, and
  the question shows at boot. Turn one-touch play off for that reboot or the TV wakes, and back on after.
- Wi-Fi asleep: the box's chip (rtl8852bs) never looks for the network again after an access point restarts, and
  Android ignores an app's own scan request, so Check asks for `cmd wifi start-scan` through SelfAdb (back within 3
  minutes in a test). Offline is read from the interfaces, not ConnectivityManager, which hides the network from a
  background app on a sleeping box. Can't be tested on an emulator.
- Deep sleep (Doze) gives a wake-up alarm about 10 s of network, the box's own ADB included, so network jobs first ask
  for 10 minutes (`SelfAdb.allowNetworkWhileAsleep`). A test broadcast to a box in deep sleep (`dumpsys deviceidle`,
  mState=IDLE) times out unless it's first given `cmd deviceidle tempwhitelist -d 10000 <package>`.
- From the PC, `input keyevent` on the box never reaches the TV, so what goes to the TV is only proven by a real press.
