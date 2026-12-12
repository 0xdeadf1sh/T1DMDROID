---
name: android-device-testing
description: >-
  Deploy, screenshot, and verify the Polyphemus app on the physical phone using the `android` CLI
  (with adb for on-device inspection). Use whenever you need to run / install / launch the app on
  device, capture a screenshot, inspect the UI layout, or confirm a change actually works on-device
  (foreground-service liveness, BLE scan mode, CGM readings landing in the DB). Covers the
  variant→package map, APK output paths, the launcher-alias activity ambiguity, and the dumpsys / DB
  verification patterns. Builds go through the `polyphemus-install` skill, never a bare `./gradlew`.
  Prefer this over hand-rolled adb for the deploy→screenshot loop.
---

# Testing Polyphemus on-device with the `android` CLI

There is a first-class `android` command-line tool on PATH. **Reach for it** to locate build
artifacts, deploy to the phone, take screenshots, and inspect the UI — it is faster and less
error-prone than hand-assembling `adb` invocations. Run `android help` (do not truncate it) for the
full command list, and `android <cmd> -h` for any subcommand. For general, non-project usage also see
the built-in `android-cli` skill (`android skills list` / `android skills find android`).

Use plain `adb` only where the `android` tool has no equivalent: `dumpsys`, `input keyevent`, and
pulling the app database during verification.

## The loop: build → deploy → observe

1. **Build the APK** through the `polyphemus-install` skill (`~/.claude/skills/`). A bare `./gradlew`
   is uncapped and freezes the development machine. Default to the **personalRelease** variant — the
   build on the phone.

2. **Find the built APK** without starting Gradle, which `android describe` does:

   ```bash
   cat app/build/outputs/apk/personal/release/output-metadata.json   # versionCode, versionName, outputFile
   ```

   The two release variants land at:

   - personalRelease → `app/build/outputs/apk/personal/release/app-personal-release.apk` → package **`com.t1dm.app`**
   - publicRelease   → `app/build/outputs/apk/public/release/app-public-release.apk`      → package **`com.t1dm.app.pub`**

   personalDebug exports `CgmDebugReceiver` with no permission. Install it only for a receiver test,
   then reinstall personalRelease.

3. **Deploy + launch** (installs and starts the activity):

   ```bash
   android run --apks app/build/outputs/apk/personal/release/app-personal-release.apk \
     --device <serial> --activity com.polyphemus.app.MainActivity
   ```

   - `--device` is the serial from `adb devices`; optional when exactly one device is attached.
   - `--activity` is optional now that `MainActivity` is the only LAUNCHER entry; pass it when
     `android run` reports *"Multiple candidates for type ACTIVITY"*.
   - `adb shell am start -n com.t1dm.app/com.polyphemus.app.MainActivity` always works.
   - `android run` reinstalls each call, so it is the iterate-loop primitive — rebuild, `android run`,
     re-observe.

4. **Observe.** Screenshot and UI inspection are `android`, not raw `adb`:

   ```bash
   android screen capture -o shot.png        # PNG of the current screen; -a annotates UI bounding boxes
   android layout -p                          # pretty-printed layout tree (add --device for the serial)
   android screen resolve                      # visually target UI elements
   ```

   Read the PNG back with the Read tool. Two on-device-testing rules worth keeping: **never verify a
   transient visual defect from a still** — use `adb shell screenrecord`, pull it, and scan frames —
   and **sweep all three themes** for any colour-role bug (the default Tron palette hides several).

## Verifying behaviour, not just pixels

The app's real work happens in the always-on foreground service, so verification usually means
inspecting service + DB state, which is `adb` territory:

- **Foreground-service liveness + BLE scan mode:**

  ```bash
  adb shell dumpsys activity services com.t1dm.app | grep -iE "CgmScanService|isForeground"
  adb shell dumpsys bluetooth_manager | grep -iE "ScanMode|t1dm"   # current vs historical scan config
  ```

  `isForeground=true` means the monitor is up; the newest `Scan Config: [ ScanMode=… ]` for
  `com.t1dm.app` is the mode actually in effect.

- **Readings + the service heartbeat** (pull the WAL and shm too — the DB uses the BundledSQLite
  driver and the reader replays the WAL on open):

  ```bash
  adb exec-out run-as com.t1dm.app cat databases/t1dm.db     > t1dm.db
  adb exec-out run-as com.t1dm.app cat databases/t1dm.db-wal > t1dm.db-wal
  adb exec-out run-as com.t1dm.app cat databases/t1dm.db-shm > t1dm.db-shm
  # then: python3 -c "import sqlite3; ..."  (system `sqlite3` CLI lacks features; use python)
  ```

  `run-as` needs a debuggable build; personalRelease refuses it.

  `kv.last_alive_ts` advances every 60 s **iff the process lives**; the newest `cgm_reading.tsMs`
  advances **iff the CGM source is delivering**. Heartbeat-advances-but-readings-stall ⇒ a CGM read
  problem, not a process kill — the discriminator for background-collection bugs.

- **Background / screen-off tests:** `adb shell input keyevent KEYCODE_HOME` then `… KEYCODE_SLEEP`
  reproduces "exit the app and lock the phone"; confirm the screen is dark with
  `dumpsys power | grep mWakefulness`. Pulling the DB does not wake the screen, so you can sample
  across the dark window. **Reading the real CGM is a sensor test — announce it to the user first**.
  On `main`, a passive read only works while the official AiDEX app (on the user's other phone) isn't
  holding the sensor in a connection, so they need to free it.

## Install gotchas on this device (HyperOS / K90 Max)

The ones that bite deployment on this Xiaomi/HyperOS device:

- A **fresh-package** install (first-ever `com.t1dm.app.pub`) returns `INSTALL_FAILED_USER_RESTRICTED`
  and needs a physical on-screen tap (or Developer options → *Install via USB* + disable MIUI install
  confirmation). An already-installed package (`com.t1dm.app`) reinstalls fine.
- `POST_NOTIFICATIONS` still prompts after install; `pm grant com.t1dm.app
  android.permission.POST_NOTIFICATIONS` before a scripted launch, or the dialog stalls it.
- After `am force-stop`, an intent that starts the FGS trips
  `ForegroundServiceStartNotAllowedException` — relaunch `MainActivity` first.
- **Debug build only.** The non-exported `CgmScanService` cannot be poked directly over adb (HyperOS refuses "Requires
  permission not exported"); the debug build ships an **exported** `CgmDebugReceiver` that forwards
  intents to the running FGS via an app-internal `startForegroundService`. Broadcast to it explicitly,
  e.g. `adb shell am broadcast -n com.t1dm.app/com.polyphemus.app.service.CgmDebugReceiver -a
  com.t1dm.app.INJECT_READING --ei bg 45 --ei ageMin 0 --ei trend -20`.
