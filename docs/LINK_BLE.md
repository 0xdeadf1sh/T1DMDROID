# Link

The specification is [`SPEC/link.md`](https://github.com/0xdeadf1sh/T1DMCOMMON/blob/main/SPEC/link.md)
in T1DMCOMMON, checked out beside this repository at `../T1DMCOMMON/SPEC/link.md`. This stub
carries only what is local to Polyphemus.

| Part | Where |
| --- | --- |
| Session crypto, record and frame codecs | `crates/t1dm-link`; its uniffi face is `crates/t1dm-core/src/link.rs` |
| Golden vectors | `crates/t1dm-link/testdata/` |
| Links, pairing, push schedule | `link/`: `LinkHub`, `DeviceLink`, `ble/AndroidLinkCentral` |
| Record sources, key storage | `app/src/main/kotlin/com/t1dm/app/link/` |
| Pairing UI | Security panel |

Stored state keeps its earlier names, so pairings survive: the KV keys `watch.*` and the
Keystore alias `t1dm_watch_key`.

Debug builds forward these actions to the service for bring-up without the UI:
`adb shell am broadcast -n com.t1dm.app/.service.CgmDebugReceiver -a <action>`.

| Action | Extra |
| --- | --- |
| `com.t1dm.app.LINK_PAIR` | — |
| `com.t1dm.app.LINK_CONFIRM` | `--es id <device_id>` for that device's rotation; none for a new pairing |
| `com.t1dm.app.LINK_ROTATE` | `--es id <device_id>`, optional with one pairing |
| `com.t1dm.app.LINK_UNPAIR` | `--es id <device_id>`, optional with one pairing |
| `com.t1dm.app.LINK_PUSH` | — |
