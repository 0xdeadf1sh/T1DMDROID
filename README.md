<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="assets/banner-dark.svg">
  <source media="(prefers-color-scheme: light)" srcset="assets/banner-light.svg">
  <img alt="T1DMDROID" src="assets/banner-light.svg" width="100%">
</picture>

**A private health app for Android that keeps every record on the phone.**

[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
[![Android 12+](https://img.shields.io/badge/Android-12%2B-3DDC84?logo=android&logoColor=white)](#building)
[![Kotlin](https://img.shields.io/badge/Kotlin-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Rust](https://img.shields.io/badge/Rust-000000?logo=rust&logoColor=white)](https://www.rust-lang.org)

[Highlights](#highlights) |
[Features](#features) |
[Privacy](#privacy) |
[Your own model](#your-own-model) |
[Building](#building) |
[HyperOS](#running-on-xiaomi-hyperos--miui) |
[Related projects](#related-projects) |
[License](#license)

</div>

> [!CAUTION]
> Research use only: not a medical device, not clinically validated, and never to be used for treatment or insulin-dosing decisions.

T1DMDROID logs body measurements, vital signs, sleep, medications, meals and steps. Diabetes is one mode: in it the app is a testbed for biohackers and researchers who run and test machine-learning models on blood glucose. On the phone the app is named Polyphemus.

| Mode | Behaviour |
| --- | --- |
| General | Opens on the Twin screen. |
| Diabetic | Adds BG to the bar and opens on the BG graph. |

**Settings -> Display -> Mode** switches between them.


## Highlights

- **On the phone:** every record stays in the app's private storage.
- **Up to four CGMs at once** over Bluetooth LE: **AiDEX X / LinX**, **Anytime CT5**, **Libre 3**.
- **On-device inference:** user-supplied ExecuTorch models run on the live CGM output.
- **Encrypted link** to T1DMKDE (desktop) and other paired receivers.
- **Four off-phone paths,** each behind its own switch.
- **Platform:** Android 12+, arm64 and x86_64, sideloaded.


## Features

### Records

| Type | What it holds |
| --- | --- |
| Trackers | Weight (and BMI from a set height), blood pressure, pulse, resting heart rate, respiration, sleep, temperature, SpO2, ketones, HbA1c, cholesterol, LDL, HDL, triglycerides, caffeine and alcohol. Each is off until switched on under **Settings -> Trackers**; switching one off keeps its entries. |
| Medications | A list with schedules, reminders, and a taken or skipped log. |
| Meals | Carbohydrate and GI, with optional protein, fat and energy. |
| Steps | The phone's step counter, only while **Record steps** is on, with a daily goal. |
| Stats | Charts entries over time and against each other. |

Entries are recorded and charted as entered: no reference ranges, ratings or advice.

### Tools

| Feature | What it does |
| --- | --- |
| Alarms | Out-of-range and loss-of-signal. |
| Nightscout | Uploads readings. |
| Link | Pushes readings and forecasts over encrypted BLE to T1DMKDE (desktop) and any other paired receiver. |
| Backup | Export and restore as one gzipped JSON file. |
| Export | Chosen types over a date range as CSV or JSON. |
| Health report | A PDF over a date range, with a section per switched-on tracker that holds data. |
| Analyze | Encrypted evaluation of face and specialist image models on a remote server. See [`docs/ANALYZE.md`](docs/ANALYZE.md). |

### Diabetic mode

The BG graph shows readings, the forecast band, and carbohydrate and insulin curves; meal appearance and insulin action curves can be drawn by hand. The model fills gaps in the sensor record, extends the forecast past its horizon by feeding it back in, and estimates the hour of day. Past forecasts can be scrubbed against the readings that followed. Backtests report accuracy, calibration, and Clarke and DTS error grids. LoRA adapters for forecasting, infilling or backcasting train on the phone. Stats cover time in range, GMI, CV, LBGI/HBGI, ADRR and MAGE. The graph also takes freehand drawing and hosts minigames played on the trace.


## Privacy

Every record is stored on the phone, in the app's private storage. Four paths can send data off the phone. Each has its own switch, and **Settings -> Privacy** lists all four.

| Path | What leaves the phone |
| --- | --- |
| Nightscout | BG, carbohydrate and bolus, to a server set up in Settings. A plain `http://` server is refused unless allowed for that host. |
| Map tiles | The exercise map fetches OpenStreetMap tiles, which shows the tile server the area being viewed. |
| Encrypted analysis | Off by default. Details below. |
| System backup | Android backup and phone-to-phone transfer. Off by default. A cloud copy also needs the backup transport's own encryption while **Encrypted cloud backup only** is on, as it is by default. |

**Encrypted analysis** sends to the server set under **Analysis server** on the Privacy screen or on **Twin -> Analyze** (empty by default). A plain `http://` server is refused unless allowed for that host. See [`docs/ANALYZE.md`](docs/ANALYZE.md).

- **Sent, CKKS-encrypted:** the input vector (features computed from the photo, the capture date taken from the photo or entered, the image type chosen for an eye or skin photo, and the age, sex, condition and skin-site answers entered) and the evaluation keys.
- **Visible to the server without encryption:** the time and size of each request, the model addressed, the access code it belongs to, and the phone's network address.
- **Never sent:** the photo, anything in clear, the secret key, the decrypted results.

Other protections:

- **Offline** stops Nightscout, map tile and analysis requests at once.
- **Link:** readings and forecasts go only to receivers paired on the **Link** screen. Health logs and medications never go to Nightscout or the link.
- **Exports and reports** are written only to a file chosen in the system file picker.
- **App lock:** biometric or screen lock to open the app.
- **Block screenshots:** blocks screenshots and screen recording of every screen and blanks its card in Recents.
- **Encrypted backups:** with a passphrase set, backup files are encrypted with AES-256-GCM under a key derived by Argon2id.


## Your own model

The app loads an ExecuTorch `.pte` for the XNNPACK backend with its descriptor, as [T1DMAI](https://github.com/0xdeadf1sh/T1DMAI) exports them. The descriptor format is specified in [T1DMCOMMON](https://github.com/0xdeadf1sh/T1DMCOMMON): [`SPEC/inference.md`](https://github.com/0xdeadf1sh/T1DMCOMMON/blob/main/SPEC/inference.md) and, for zoo bundles, [`SPEC/zoo.md`](https://github.com/0xdeadf1sh/T1DMCOMMON/blob/main/SPEC/zoo.md).

- **Import a zip:** the descriptor, the `.pte` and the head file the descriptor names, picked under **Models -> Import zip**. A zip holds one model.
- **Zoo bundles** from T1DMAI (classical baselines, LSTM, PatchTST, Chronos-Bolt and others) import the same way. They forecast for display and backtest only.
- **Compare:** **Models -> Compare** ranks every loaded model on the same windows.
- **Push the files** instead:

```sh
adb push my.xnnpack.pte my.descriptor.json /sdcard/Android/data/com.t1dm.app.pub/files/models/
```

Each descriptor in that folder loads as one model. Its `artifact` key names the `.pte`; without it, `<id>.xnnpack.pte`.


## Building

| Requirement | Version |
| --- | --- |
| Android SDK | 36, with the NDK |
| JDK | 21 |
| Rust | targets `aarch64-linux-android` and `x86_64-linux-android` |
| [`cargo-ndk`](https://github.com/bbqsrc/cargo-ndk) | on `PATH` |
| OpenFHE | 1.6.1, cross-built once per checkout for the `:fhe` module |

```sh
scripts/build-openfhe-android.sh
./gradlew :app:assemblePublicRelease
```

Without OpenFHE, debug builds succeed with Analyze reported unavailable, and release builds fail unless `-Pt1dm.fhe.stub=true` is passed. See [`docs/ANALYZE.md`](docs/ANALYZE.md), *Building*.


## Running on Xiaomi HyperOS / MIUI

- **Settings -> Apps -> T1DMDROID:** Autostart on, battery **No restrictions**, **Pause app activity if unused** off.
- **System Bluetooth app:** battery **Unrestricted**.
- **Recents:** lock the app's card.
- **Lock-screen glucose:** `adb shell settings put secure lock_screen_show_silent_notifications 1`


## Related projects

| Project | Role |
| --- | --- |
| [T1DMSIM](https://github.com/0xdeadf1sh/T1DMSIM) | The simulator whose synthetic traces pretrain the model. |
| [T1DMAI](https://github.com/0xdeadf1sh/T1DMAI) | Trains the model and exports it to ExecuTorch. |


## License

MIT, (c) 2026 [0xdeadf1sh](https://github.com/0xdeadf1sh). See [LICENSE](LICENSE).

The twin's heart, brain, blood vessels and spinal cord are derived from BodyParts3D, (c) The Database
Center for Life Science, licensed under [CC Attribution 4.0 International](https://creativecommons.org/licenses/by/4.0/).
Its peripheral nerves are derived from [Z-Anatomy](https://github.com/Z-Anatomy/Models-of-human-anatomy),
licensed under [CC Attribution-ShareAlike 4.0 International](https://creativecommons.org/licenses/by-sa/4.0/);
`feature/twin/src/main/assets/twin_systems.bin` is shared under the same licence.
