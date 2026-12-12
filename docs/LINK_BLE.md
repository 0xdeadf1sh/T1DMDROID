# Link

The specification is [`SPEC/link.md`](https://github.com/0xdeadf1sh/polyphemus-common/blob/main/SPEC/link.md)
in polyphemus-common, checked out beside this repository at `../polyphemus-common/SPEC/link.md`. This stub
carries only what is local to Polyphemus.

| Part | Where |
| --- | --- |
| Session crypto, record and frame codecs | `crates/polyphemus-link`; its uniffi face is `crates/polyphemus-core/src/link.rs` |
| Golden vectors | `crates/polyphemus-link/testdata/` |
| Links, pairing, push schedule | `link/`: `LinkHub`, `DeviceLink`, `ble/AndroidLinkCentral` |
| Record sources, key storage | `app/src/main/kotlin/com/polyphemus/app/link/` |
| Pairing UI | Security panel |

Stored state keeps its earlier names, so pairings survive: the KV keys `watch.*` and the
Keystore alias `t1dm_watch_key`.

Debug builds forward these actions to the service for bring-up without the UI:
`adb shell am broadcast -n com.t1dm.app/com.polyphemus.app.service.CgmDebugReceiver -a <action>`.

| Action | Extra |
| --- | --- |
| `com.t1dm.app.LINK_PAIR` | — |
| `com.t1dm.app.LINK_CONFIRM` | `--es id <device_id>` for that device's rotation; none for a new pairing |
| `com.t1dm.app.LINK_ROTATE` | `--es id <device_id>`, optional with one pairing |
| `com.t1dm.app.LINK_UNPAIR` | `--es id <device_id>`, optional with one pairing |
| `com.t1dm.app.LINK_PUSH` | — |
