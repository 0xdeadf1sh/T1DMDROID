# T1DMDROID

A private health app for Android that keeps every record on the phone. It logs body measurements, vital signs, sleep, medications, meals and steps. Diabetes is one mode: in it the app is a testbed for biohackers and researchers who run and test machine-learning models on blood glucose. It reads up to four CGMs at once (**AiDEX X / LinX**, **Anytime CT5**, **Libre 3**) over Bluetooth LE and runs your ExecuTorch models on their live output, on the phone. Android 12+, arm64 and x86_64, sideloaded. On the phone the app is named Polyphemus.

> [!CAUTION]
> **Research use only.** It is not a medical device and not clinically validated. Its forecasts and calculators may be wrong and **must not** be used for medical or dosing decisions, nor to replace a real CGM, its official app, or professional care. No warranty, no liability.
> Its health logs, statistics and reports show what was entered or measured; they are not medical advice and must not replace professional care.

- **General mode:** opens on the Twin screen.
- **Diabetic mode:** adds BG to the bar and opens on the BG graph.

**Settings → Display → Mode** switches between them.


## What it records

- **Trackers:** weight (and BMI from a set height), blood pressure, pulse, resting heart rate, respiration, sleep, temperature, SpO₂, ketones, HbA1c, cholesterol, LDL, HDL, triglycerides, caffeine and alcohol. Each is off until switched on under **Settings → Trackers**; switching one off keeps its entries.
- **Medications:** a list with schedules, reminders, and a taken or skipped log.
- **Meals:** carbohydrate and GI, with optional protein, fat and energy.
- **Steps:** the phone's step counter, only while **Record steps** is on, with a daily goal.

Entries are recorded and charted as entered: no reference ranges, ratings or advice. **Stats** charts them over time and against each other.


## Video Gallery

<table>
<tr><td align="center"><video src="https://github.com/user-attachments/assets/0f52cf8b-5122-4d68-ba36-b0f84b7090b7" width="320" controls></video><br>Readings, the forecast band, and carbohydrate and insulin curves on one graph.</td></tr>
<tr><td align="center"><video src="https://github.com/user-attachments/assets/e7d7a001-f89f-475b-9446-823c71ec5ae3" width="320" controls></video><br>Up to four CGMs read at once and recorded side by side.</td></tr>
<tr><td align="center"><video src="https://github.com/user-attachments/assets/7704a16f-3539-4345-9c17-5330ad572e46" width="320" controls></video><br>Freehand drawing on the graph.</td></tr>
<tr><td align="center"><video src="https://github.com/user-attachments/assets/970528b8-9494-4861-94ce-05db97fa3843" width="320" controls></video><br>Minigames played on the glucose trace.</td></tr>
<tr><td align="center"><video src="https://github.com/user-attachments/assets/22db9310-0cea-4283-b328-7d66f2bb77be" width="320" controls></video><br>Extends the forecast past the model's horizon by feeding it back in.</td></tr>
<tr><td align="center"><video src="https://github.com/user-attachments/assets/21c5ab35-24fc-42be-9720-2de01283ca97" width="320" controls></video><br>Scrub through past forecasts against the readings that followed.</td></tr>
<tr><td align="center"><video src="https://github.com/user-attachments/assets/434dfd60-c53a-4bca-b50d-9a8e5aae45bd" width="320" controls></video><br>The model fills gaps in the sensor record.</td></tr>
<tr><td align="center"><video src="https://github.com/user-attachments/assets/49221852-40a6-4bec-bdfd-8ddd313d9d3a" width="320" controls></video><br>The model's estimate of the hour of day, against the local clock.</td></tr>
<tr><td align="center"><video src="https://github.com/user-attachments/assets/d3374eb4-f7f3-42b5-bf1e-99e328fbefc6" width="320" controls></video><br>Backtests, accuracy, calibration, and Clarke and DTS error grids.</td></tr>
<tr><td align="center"><video src="https://github.com/user-attachments/assets/2b77341c-9f8c-46f8-893f-9fdfaab3709d" width="320" controls></video><br>Train LoRA adapters on the phone for forecasting, infilling or backcasting.</td></tr>
<tr><td align="center"><video src="https://github.com/user-attachments/assets/a6dcc3eb-f52b-4bf2-8803-b3e13068edf6" width="320" controls></video><br>Meals, with a carbohydrate appearance curve you can draw.</td></tr>
<tr><td align="center"><video src="https://github.com/user-attachments/assets/296c5f4e-feac-44bd-b342-f3dafa270075" width="320" controls></video><br>Insulin doses, with an action curve you can draw.</td></tr>
<tr><td align="center"><video src="https://github.com/user-attachments/assets/6533d16f-3953-4410-b155-2cffecfde8f4" width="320" controls></video><br>Time in range, GMI, CV, LBGI/HBGI, ADRR and MAGE.</td></tr>
<tr><td align="center"><video src="https://github.com/user-attachments/assets/ef631f0b-0cc8-4353-8d8a-c27599a725d2" width="320" controls></video><br>Targets, alarms, dose rails, display and backups.</td></tr>
</table>


## More

- **Alarms:** out-of-range and loss-of-signal.
- **Nightscout:** uploads readings.
- **Link:** pushes readings and forecasts over encrypted BLE to T1DMKDE (desktop) and any other paired receiver.
- **Backup:** export and restore as one gzipped JSON file.
- **Export:** chosen types over a date range as CSV or JSON.
- **Health report:** a PDF over a date range, with a section per switched-on tracker that holds data.
- **Analyze:** encrypted evaluation of face and specialist image models on a remote server; see [`docs/ANALYZE.md`](docs/ANALYZE.md).


## Privacy

- Every record is stored on the phone, in the app's private storage.
- Four paths can send data off the phone. Each has its own switch, and **Settings → Privacy** lists all four:
  - **Nightscout:** BG, carbohydrate and bolus, to a server set up in Settings. A plain `http://` server is refused unless allowed for that host.
  - **Map tiles:** the exercise map fetches OpenStreetMap tiles, which shows the tile server the area being viewed.
  - **Encrypted analysis:** off by default. Sends to the analysis server set under **Analysis server** on this screen or on **Twin → Analyze** (empty by default), CKKS-encrypted: the input vector (features computed from the photo, the capture date taken from the photo or entered, the image type chosen for an eye or skin photo, and the age, sex, condition and skin-site answers entered) and the evaluation keys. Visible to the server without encryption: the time and size of each request, the model addressed, the access code it belongs to, and the phone's network address. Never sent: the photo, anything in clear, the secret key, the decrypted results. A plain `http://` server is refused unless allowed for that host. See [`docs/ANALYZE.md`](docs/ANALYZE.md).
  - **System backup:** Android backup and phone-to-phone transfer. Off by default. A cloud copy also needs the backup transport's own encryption while **Encrypted cloud backup only** is on, as it is by default.
- **Offline** stops Nightscout, map tile and analysis requests at once.
- The link sends readings and forecasts only to receivers paired on the **Link** screen. Health logs and medications never go to Nightscout or the link.
- Exports and reports are written only to a file chosen in the system file picker.
- **App lock:** biometric or screen lock to open the app.
- **Block screenshots:** blocks screenshots and screen recording of every screen and blanks its card in Recents.
- **Encrypted backups:** with a passphrase set, backup files are encrypted with AES-256-GCM under a key derived by Argon2id.


## Your own model

Export an ExecuTorch `.pte` for the XNNPACK backend and its descriptor, as [T1DMAI](https://github.com/0xdeadf1sh/T1DMAI) does. Zip the descriptor, the `.pte` and the head file the descriptor names, and pick the zip under **Models → Import zip**. A zip holds one model. T1DMAI's zoo bundles (classical baselines, LSTM, PatchTST, Chronos-Bolt and others) import the same way; they forecast for display and backtest only, and **Models → Compare** ranks every loaded model on the same windows. Or push the files:

```sh
adb push my.xnnpack.pte my.descriptor.json /sdcard/Android/data/com.t1dm.app.pub/files/models/
```

Each descriptor in that folder loads as one model. Its `artifact` key names the `.pte`; without it, `<id>.xnnpack.pte`.

## Building

Android SDK 36 and the NDK, JDK 21, and Rust with the `aarch64-linux-android` and `x86_64-linux-android` targets and [`cargo-ndk`](https://github.com/bbqsrc/cargo-ndk) on `PATH`. The `:fhe` module links OpenFHE 1.6.1, cross-built once per checkout. Without it, debug builds succeed with Analyze reported unavailable, and release builds fail unless `-Pt1dm.fhe.stub=true` is passed (docs/ANALYZE.md, Building):

```sh
scripts/build-openfhe-android.sh
./gradlew :app:assemblePublicRelease
```


## Running on Xiaomi HyperOS / MIUI

- **Settings → Apps → T1DMDROID:** Autostart on, battery **No restrictions**, **Pause app activity if unused** off.
- **System Bluetooth app:** battery **Unrestricted**.
- **Recents:** lock the app's card.
- **Lock-screen glucose:** `adb shell settings put secure lock_screen_show_silent_notifications 1`


## Related projects

- **[T1DMSIM](https://github.com/0xdeadf1sh/T1DMSIM):** the simulator whose synthetic traces pretrain the model.
- **[T1DMAI](https://github.com/0xdeadf1sh/T1DMAI):** trains the model and exports it to ExecuTorch.


## License

MIT, © 2026 [0xdeadf1sh](https://github.com/0xdeadf1sh). See [LICENSE](LICENSE).

The twin's heart, brain, blood vessels and spinal cord are derived from BodyParts3D, © The Database
Center for Life Science, licensed under [CC Attribution 4.0 International](https://creativecommons.org/licenses/by/4.0/).
Its peripheral nerves are derived from [Z-Anatomy](https://github.com/Z-Anatomy/Models-of-human-anatomy),
licensed under [CC Attribution-ShareAlike 4.0 International](https://creativecommons.org/licenses/by-sa/4.0/);
`feature/twin/src/main/assets/twin_systems.bin` is shared under the same licence.
