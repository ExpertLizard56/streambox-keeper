# StreamBox Keeper

A free app for Google TV and Android TV boxes that makes the box's remote run your TV too, and quietly looks after
the box while nobody is using it.

## What it does

- **Your box's remote controls the TV.** When the TV is on another input (a game console, a PC, antenna TV, the
  TV's own home screen), the box's remote arrows, OK and Back go to the TV. Any other button brings you back to
  the box. Works with **Roku TVs** and **Fire TV smart TVs**.
- **A full-screen input menu.** Press the remote's Input button: every input your TV has, by the names you gave
  them, with the one you're on highlighted. Pick one with OK; Back takes you back where you were.
- **Back on Wi-Fi after a drop.** Some boxes don't rejoin Wi-Fi by themselves while they sleep, so after a router
  restart they stay offline until someone wakes them. StreamBox Keeper rejoins within 5 minutes, screen off.
- **Nightly cleanup.** Closes background apps once a day, after 3 AM when the box has been asleep for 30 minutes, so it
  stays quick. If it doesn't finish it tries again, and the Upkeep page says so.
- **Weekly restart when needed.** After 3 AM while the box sleeps, only if memory is full, and never while the TV
  is on.
- **Sleep when the TV is off.** If the TV is off but the box is still awake, with nothing playing and no button pressed
  for about 10 minutes, the box goes to sleep.
- **Google Assistant off (optional).** The remote's mic button stops starting Google Assistant, while voice search in
  apps keeps the mic. Switched back on any time; if the mic then sends no sound at all, pair the remote again
  (Settings > Remotes & Accessories).
- **Remote mic check.** If the remote's buttons work but Google TV never set up its mic (so voice search hears
  nothing), the app's home page says so and how to fix it: forget the remote and pair it again.
- **Keep my settings (optional).** After a system update, puts back the box settings it reset to what you had: frame
  rate matching, HDR output, sound format, screen saver, home screen, box name, voice typing, button helpers, location,
  background scanning, the internet check and automatic updates. It also turns back off any app you'd turned off.
  Changes you make yourself are kept: it remembers your box as it is, nothing is preset. **Put back now** lists what
  changed in the last 30 days, and you pick what to put back.
- **Disable remote buttons.** Press a remote button on its page to disable it, such as an app button for an app
  you don't have (which would open the Play Store).
- **App updates (optional).** Keeps any app you choose up to date: give it the app's Downloader code (the numbers
  you'd type into the Downloader app), its GitHub page, or a link to its .apk. Checked once a day, installed when the
  app isn't on screen or playing sound. It only installs the same app, newer, and Android refuses an update signed by anyone else.
  StreamBox Keeper itself, SmartTube, Moonlight, [Home Watch](https://github.com/ExpertLizard56/home-watch) and
  the [StreamBox Home](https://github.com/ExpertLizard56/streambox-home) home screen, StreamBox Remote Access, and the TV and Music apps for
  [Media Hub](https://github.com/ExpertLizard56/media-hub) go on
  the list by themselves when they're on the box (take one off and it stays off). Its own updates install right away;
  switch app updates on to get them.
- **Magisk modules (only on a box that already has Magisk).** Shows the modules on the box and installs, updates,
  disables, enables or deletes them when you press OK, never by itself. Changes work after a restart. Add any module by its GitHub page; a few for the Onn 4K Pro (2026) are listed
  already. It always gets the newest release. It doesn't root a box. The modules are other people's work, nobody checks
  them for you, and a bad one can stop a box from starting: install them at your own risk.
- **Root warnings (only on a box that has Magisk).** The home page says so if root, a module, or what blocks system
  updates on your box goes missing.

Every feature has its own switch in the app. Nothing happens on screen while you're watching.

## What it needs

- A Google TV or Android TV box with Android 9 or newer. Tested on the Walmart Onn 4K Pro.
- For the TV remote: a Roku TV or Fire TV smart TV on the same network.
  - Roku: Settings > System > Advanced system settings > Control by mobile apps > Network access: **Enabled**.
  - Fire TV: Settings > My Fire TV > Developer options > ADB debugging: **On**. The TV asks once to allow the box.
- **Network debugging on the box.** StreamBox Keeper uses the box's own debugging connection to do what normal apps
  can't (rejoin Wi-Fi while asleep, install updates, read which HDMI port it's on). It only ever connects to the box
  itself. The app's home page walks you through it.

## Install

1. On the box, install **Downloader** (by AFTVnews) from the Play Store.
2. In Downloader, open the newest `streambox-keeper-<version>.apk` from the
   [Android TV boxes page](https://github.com/ExpertLizard56/android-tv-boxes/releases/tag/keeper), and install it.
3. Open **StreamBox Keeper** from your apps and follow the set-up steps at the top.

## Privacy

No accounts, ads, analytics or tracking. StreamBox Keeper talks only to your own box, your TV on your home network, and
GitHub (to check for updates, only if app updates are on or you open the Magisk modules page). See [PRIVACY.md](PRIVACY.md).

## Building it yourself

JDK 17, the Android SDK (platform 34) with the NDK named in gradle.properties, and Rust with the Android targets
(`rustup target add aarch64-linux-android armv7-linux-androideabi`): `./gradlew :app:assembleRelease`. Without a `keystore.properties` the
build is signed with your debug key, which installs fine but can't update a copy installed from Releases (Android
only updates an app signed with the same key).

## License

MIT, see [LICENSE](LICENSE).
