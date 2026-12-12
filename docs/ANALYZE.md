# Encrypted analysis

The wire protocol and the cryptographic contract are specified in the polyphemus-backend
repository and are not restated here:

- Server API: `polyphemus-backend/platform/SPEC.md` §1 and §3 (`slow`, public API).
- Face model: `polyphemus-backend/docs/contract.md` (contract `face-v2.1`).
- Specialist models: `polyphemus-backend/docs/contract_specialists.md` (contract version 2).
- Reference client: `polyphemus-backend/fhe/src/heads.hpp` and `main.cpp`.

What follows is only what is true of this app.

## Modules

| Module | Role |
|---|---|
| `:fhe` | OpenFHE 1.6.1 (static, `NATIVE_SIZE=64`, no OpenMP) and a JNI library, `libpolyphemus_fhe.so`: key generation, encryption, decryption. |
| `:analyze` | HTTP client, storage (key set, pending jobs, captures), the face and specialist pipelines, and `AnalyzeController`, which runs the flow. |
| `:feature:analyze` | The captures gallery (**Twin → Captures**), the eye and skin camera, and the code-and-keys section of **Settings → Polyphemus server settings**. |

`fhe/src/main/cpp/vendor/heads.hpp` is an unmodified copy of polyphemus-backend
`fhe/src/heads.hpp`; `vendor/SOURCE` records the commit and SHA-256 it was taken
from. The JNI code calls its `load_layout`, `rotation_indices`, `param_set`,
`make_context`, `replicate` and `check_year_rule`, and serialises with
`SerType::BINARY` as `main.cpp` does. The parameter set ids the app knows are
read from `kParamSets` through JNI (`CkksClient.paramSets`); Kotlin keeps no list
of its own.

## What leaves the phone

Sent to the analysis server, encrypted under the phone's CKKS key set:

- the input vector: features computed from the photo, the capture date (the
  day the photo was taken), the image type of an eye or skin photo, and the
  age, sex, condition and skin-metadata (age, sex, body site) answers entered
  before **Analyze**;
- the evaluation keys (`cc`, `mult`, `rot`), which are public key material.

Visible to the server without encryption: the time and size of every request,
the model addressed, the access code each request belongs to (through the bearer
token), and the phone's network address.

Never sent: the photo, anything in clear, the secret key, decrypted results.

## Flow

1. **Code.** A six-digit code is redeemed (`POST /v1/redeem`). The returned token
   is kept in the app's Keystore-wrapped token store under the id `polyphemus`,
   together with the origin (scheme, host and port) the redemption was sent to.
   Redeeming clears the upload record, the committed flag and the pending jobs
   left from an earlier token, since the server keeps those per token.
2. **Model packs.** `GET /v1/models` lists the packs. Every file of every
   available model is downloaded to app-private storage through a `.part` file
   and kept only if its size and SHA-256 equal the manifest's.
3. **Keys.** One CKKS key set serves every model (below). The secret key never
   leaves the phone.
4. **Key upload.** `cc`, `mult` and `rot` are streamed from their files with
   `PUT /v1/keys/{part}`, one at a time; each part is recorded once
   acknowledged, so an interrupted setup re-sends only the parts not yet
   recorded. `POST /v1/keys/commit?set=<set>&id=<id>` follows, with a 330 s read timeout
   for this call alone (`fast` may take up to 300 s); while it runs the screen
   says that it can take several minutes. `<id>` is 32 random hex characters
   chosen at key generation and stored with the key set (SPEC §3 Key set id).
   `<set>` is the parameter set the key set was made in (below). The key set
   counts as committed only when the commit reply or `GET /v1/me` reports
   `keys_id` equal to that id, and a commit reply's `param_set`, when present,
   equals `<set>`; then the server copies are deleted from the phone.
   Unless **Use mobile data** is on, every transfer of setup (each model-pack
   file and each key part) first waits for an unmetered network ("Waiting for
   Wi-Fi") and continues by itself once there is one or the switch is turned on,
   for as long as the app process runs; it re-checks every 2 s. The network
   counts as unmetered when it has the Wi-Fi or Ethernet transport or is not
   metered. Through a VPN, Android reports the transports of the network
   underneath, so a VPN over Wi-Fi counts as Wi-Fi; a VPN that reports neither
   Wi-Fi, Ethernet nor cellular leaves the type unknown, and the wait line names
   the VPN as the cause.
5. **Job.** Photo → embedding → input vector → the secret key is unsealed once as
   a check → ciphertext → `POST /v1/jobs?model=…` → the job is recorded on the
   phone → `GET /v1/jobs/{id}?wait=30` until `done` or `failed` →
   `GET /v1/jobs/{id}/result` → decryption → decoding → `DELETE /v1/jobs/{id}`
   → the record is removed. Before the delete, the decrypted output is stored
   with its capture (see *Captures*); a failure to store it is logged.
   While the ciphertext is sent the screen offers **Cancel**. Once OkHttp has
   started writing the request body, cancelling no longer stops the request: the
   server may accept and charge the job, so its 202 is awaited and the record
   written, after which the operation stops with the job pending.
   A poll that ran its full wait (at least 24 s of the 30 s, on the monotonic
   clock) and returned `queued` or `running` is followed at once by the next.
   One that returned `queued` or `running` sooner (SPEC §3 Jobs: the server's
   long-poll places are full) is followed by a pause of 2 s, or the
   `Retry-After` value when it is longer, capped at 60 s. The pause is
   cancellable, and the next poll passes the same Offline and switch checks as
   any request.

### Server refusals and recovery

- `503 busy` and `429 too_many_pending` on a key `PUT`, the commit or
  `POST /v1/jobs` arrive before the body is read. Without a `Retry-After` (or
  with `Retry-After: 0`), the request is repeated after 1, 2, 4, 8, 15 and 30 s,
  then the operation stops with "Server overloaded" or "Too many pending jobs". On a
  key `PUT` or the commit, a `429 too_many_pending` without `Retry-After` means
  that another key operation of the same token is still running on the server
  (for example a commit whose reply was lost); the screen shows "Waiting for the
  previous key operation" during the waits and "Previous key operation still
  running" when they run out.
- A `Retry-After` in seconds (SPEC §3 Cooldown and Key upload budget) is obeyed
  as given: up to 60 s it is waited out without sending anything, at most three
  times per request and without using up the waits above; a longer one stops the
  operation at once with "Server limit, try again in N min". An HTTP-date
  `Retry-After` is treated as absent.
- A key part the server ends with `400 bad_request` (sent too slowly) stops setup
  with "Connection too slow"; the parts already acknowledged stay recorded and
  only **Set up** sends the rest. Nothing re-sends a part by itself after that.
- A job body the server ends with `400 bad_request` (sent too slowly) stops
  with "Too slow to send, job not charged": `slow` reads the body before it
  reserves a job, and no record is written.
- A commit answered `409 incomplete` or `400 bad_request` clears the record of
  acknowledged parts and sends all three parts of the same key set again. A
  first `400 bad_keys` does the same; a second generates a new key set. Three
  rejected commits in one setup end it with an error, so one **Set up** starts
  at most three `rot` uploads (SPEC §3 Key upload budget); a 503 or 429 that
  arrives before the upload gets its slot is not a rejected commit.
- A commit answered `400 bad_set` stops setup with "No security level shared
  with the server"; nothing is re-sent.
- A commit reply whose `keys_id` differs from the key set's id means the server
  holds another key set and not this one: the key set is not marked committed,
  the record of acknowledged parts is cleared and the three parts are sent
  again once. A second such reply in the same setup stops it with "Server kept
  another key set".
- A commit that ends without an HTTP answer (connection lost, timeout,
  cancelled) keeps the record of acknowledged parts and writes
  `server/unanswered`: the server may have committed the set, may still be
  committing it, or may have dropped it. The next **Set up** (like every
  refresh) asks `GET /v1/me` first. While it reports `committing: true`, `keys`
  and `keys_id` are not final and no key state is changed; after an unanswered
  commit **Set up** then uploads nothing and polls `GET /v1/me` every 5 s
  ("Waiting for the previous key operation"), cancellable and through the same
  Offline and switch checks, for at most 6 minutes, after which it stops with
  "Previous key operation still running" and keeps the record. A reply without
  the field counts as `committing: false`. Once it is false, `keys: ready` with
  `keys_id` equal to the key set's id marks it committed and nothing is
  uploaded. Otherwise, with all
  parts recorded, the commit is sent once more; only a `409 incomplete` or a
  reply naming another key set then clears the record and sends the parts
  again.
- A server that sends no `keys_id` field at all (one that predates the key set
  id) is handled as before the id existed: a `200` commit reply marks the key
  set committed, and after a commit without an answer the next **Set up** clears
  the record and sends all three parts again. When the unanswered commit had in
  fact succeeded, `fast` refuses the same key set under a new server-side set
  with `bad_keys` twice, and a new key set is generated and uploaded.
- When `GET /v1/me` reports `keys: none` while parts are recorded as
  acknowledged and not committed, the record is cleared and the parts are sent
  again. When it reports anything but `ready` for a committed key set, or
  `ready` with a `keys_id` other than the key set's id, the key set is no longer
  counted as committed; it is generated again (the server copies are no longer
  on the phone).
- `POST /v1/jobs` answered `409 no_keys` likewise stops counting the key set as
  committed, so the screen offers **Set up** at once.
- Only `GET` requests (job state, result) are retried on transport errors and
  5xx answers, with the same waits. The HTTP client never re-sends a request by
  itself (`retryOnConnectionFailure(false)`), so a `POST` whose answer is lost is
  not sent twice. A job whose `202` is lost after its body was sent is still
  charged by the server, and the phone holds no record of it, so its result is
  never collected; the same holds when the app process ends between sending the
  body and writing the record.

### Messages

Each refusal is shown as a line of its own, worded by the app in the four
locales from the SPEC error code, never as the code or HTTP status alone:

| Cause | Line (English) |
|---|---|
| `503 busy` | Server overloaded, try later |
| `502 fast_down` | Evaluation service restarting, try later |
| `429 too_many_pending` | Too many pending jobs, try later (key operations: above) |
| `429` with a long `Retry-After` | Server limit, try again in N min |
| `402 no_jobs_left` | No jobs left on this code |
| `403 bad_code` | Code invalid, used or expired |
| `429 rate_limited` | Too many tries, wait 15 min |
| `401 unauthorized` | Code revoked or expired |
| `404 no_model` | Model not on server |
| `413 too_large` | Too large for the server |
| `409 no_keys`, `incomplete`, `bad_keys` | Keys not on server, run setup |
| another code | "Server says: " and the reply's `message` field, else "Server error, try later" |
| host name not resolved | Server address not found |
| connection refused, no route | Server unreachable |
| read or connect timeout | Server not responding |
| TLS failure | Secure connection to server failed |
| connection dropped | Connection to server lost |
| any of the last five with no network on the phone | No network |

The `message` field is shown only for codes the app does not know. It is cleaned
first: control, format (bidirectional controls included) and separator
characters are removed, whitespace runs become one space, and the text is cut to
120 code points. A message that is empty after cleaning gives the generic line.
The prefix ("Server says:" in English) is localised; the message itself is the
server's text as sent. No other server text reaches the screen: the `detail`
of a refused job body and a commit reply's `keys_id` are logged, not shown,
and a failed pack check shows no file or key names.

A job that ends `failed` is named by its error: `fast_unreachable` "Evaluation
service unavailable, job not charged", `keys_replaced` "Keys replaced, job not
charged", `no_keyset` "Keys not on server, job not charged", `revoked` "Code
revoked", `cancelled` "Job cancelled", `bad_ciphertext` "Server refused the
encrypted input, job not charged"; any other error "Job failed, job not
charged".
While the server retries a job whose evaluation service is restarting, the job
stays `queued` or `running` and the screen shows "Queued" or "Evaluating"; the
phone sets no time limit on that wait.

### Pending jobs

A submitted job is charged. Its record (`jobs/<id>.json`) holds the job id, the
model, the output count, the model's `heads_packed.json` as it was at submission,
the modality token, the id of the capture the photo came from, and for the face
model the stated covariates with the capture date; it is written as soon as the
202 arrives.

- **Stop waiting**, shown once the record is written and while the job is
  queued, evaluating or being decrypted, ends the wait and keeps the record; the
  server does not refund a running job.
- **Polyphemus server settings** shows the number of pending results. Only **Fetch**
  there collects them: pending jobs are polled and the first finished one is
  fetched, decrypted and stored as a report (below). A result whose capture was
  deleted is stored with the time its job was sent in place of the time the
  photo was taken; one from a record with no capture id is also shown on that
  page until **Done**. Opening the gallery collects nothing.
- Each report carries a line naming its model and the time its photo was sent.
- A record is removed after its result was decoded and shown, when the server
  answers `404` for it, when the job `failed` (the server returns its allowance),
  or when the server cannot be reached more than 24 h after the job was first
  seen `done` (or after submission, if never seen `done`).
- When **Fetch** drops a record (`404`, `failed`) or cannot decode its result,
  the first such failure is shown on its own line and the other records are
  still collected. The line stays after **Fetch** ends for any reason, including
  **Stop waiting** on a later job or an error, until the next operation or
  **Done**.
- The job count drops by one at the 202. Every operation that can change the
  server's count ends by reading it again from `GET /v1/me`, after its result
  or error is already shown and for at most 5 s: a submission however it ends
  (result shown, `failed`, **Stop waiting**, or an error, including a `202`
  that never arrived), a **Fetch** pass over pending records however it ends,
  and the confirmed reset of a lost secret key. The read is skipped after
  **Forget** or a data reset. If it fails, the count on the phone stands,
  except that a job seen `queued` or `running` and then `failed` (its
  reservation returned) is added back; a fresh job always counts as seen. A
  `done` job was already counted at the 202.
- A new key set is not generated while pending jobs exist, because their results
  need the current secret key; setup then stops with "Fetch pending results
  first". Exception: when the secret key is lost and the reset is confirmed
  (below), pending jobs are deleted on the server and dropped.

## Key set

`keygen` takes the face pack's `heads_packed.hdr` as the primary layout and one
layout per specialist: the specialist pack's `heads_packed.hdr` when present,
otherwise a header line built from the contract_specialists §2 dimensions
(`AnalyzeController.SPECIALIST_LAYOUTS`). It generates rotation keys for the
union of `rotation_indices` over all five layouts and refuses to proceed when
that union is larger than the face layout's own set; under the current
contracts the face set (50 indices) contains every specialist set. `encrypt`
refuses a layout whose rotations the stored key set does not cover, a contract
identifier other than the layout's, non-finite input, and any input that fails
`check_year_rule`.

### Parameter set

A key set is made in one parameter set of polyphemus-backend `docs/contract.md` §5,
passed to `keygen` by id; `param_set` throws on an id `kParamSets` does not hold.
The sets offered are those in the manifest's top-level `param_sets` that
`kParamSets` holds and that every available model lists in its own
`param_sets`, in the manifest's order. The level used for a new key set is the
one chosen under **Security level** (kv `analyze.param_set`) when offered,
otherwise the first offered set, which is the server's default. With none
offered, setup stops with "No security level shared with the server" before
key generation.

The id is written to `client/param_set` after everything else of the key set,
so it marks a complete key set: `hasKeySet()` requires it. Key material in
`client/` without it is not a key set; at controller start it is deleted, with
the pending jobs, and the next **Set up** generates a new one.

Picking another level asks first, then stores it and, with a code stored, runs
setup: a new key set in that level is generated, its three parts uploaded and
committed with the new `set`. The server replaces the old key set on that
commit, so no `DELETE /v1/keys` is sent and the old set stays usable until the
new one is committed. Pending results refuse the switch ("Fetch pending
results first") and leave the key set as it was. A ready key set in another
level than the chosen one is regenerated on the next **Set up** the same way.

Every `keygen` logs its wall time and peak RSS (`VmHWM`, reset through
`/proc/self/clear_refs` just before), covering key generation and serialisation.

## Storage

Under `filesDir/analyze/`, which Android backup and device transfer exclude
(`data_extraction_rules.xml`, `full_backup_content.xml`):

| Path | Content |
|---|---|
| `client/cc.bin`, `client/public.key` | crypto context and public key |
| `client/layout.txt` | copy of the primary layout header |
| `client/rotations.txt` | rotation indices of the key set |
| `client/secret.key.enc` | secret key, sealed (below) |
| `client/keys_id` | the key set's 32-hex id, sent with every commit |
| `client/committed` | present once the server reported this key set's id as ready |
| `client/param_set` | the key set's parameter set id, written last |
| `client/lost` | present once the secret key was found lost (below) |
| `server/{cc.bin,mult.key,rot.key}` | registration payloads, deleted after commit |
| `server/uploaded` | parts acknowledged by the server |
| `server/bad_keys` | `bad_keys` commit rejections of the current key set |
| `server/unanswered` | present while the last commit of this key set got no reply |
| `jobs/<id>.json` | pending jobs (above) |
| `models/<id>/…`, `models/<id>/verified` | pack files and the SHA-256 each was verified against |
| `layouts/<id>.hdr` | contract-derived layouts of absent specialist packs |

Small state files are written to a temporary name and renamed.

**Secret key at rest.** `keygen` returns the serialised secret key to Kotlin
without writing it to disk. It is sealed with AES-256-GCM under a
non-exportable Android Keystore key (alias `t1dm_analyze_secret_key`), written
as `secret.key.enc` (12-byte IV, ciphertext, tag) through a temporary file and a
rename, and opened once to check it before key generation counts as done.
Opening never creates a Keystore key. Decryption opens it into a heap array that
is zeroed after the call. The JNI wrapper zeroes its own copy after decryption;
the copies OpenFHE makes while deserialising are freed without being zeroed.

**Lost secret key.** The key counts as lost only when the Keystore reports no
entry under the alias, or when the sealed file fails its GCM tag
(`AEADBadTagException`). Then "Keys lost" is shown, `client/lost` is written and
nothing is deleted; setup and jobs are refused. **Reset keys** asks for
confirmation, naming the number of pending results that will be lost; on
confirmation the pending jobs are deleted on the server and dropped, the local
key set and the Keystore key are deleted, and **Set up** generates and registers
a new key set. The code and its remaining allowance are kept. Any other
Keystore failure ends the current operation with "Keystore error, try again" and
deletes nothing.

**Forget** first stops the running operation and waits for it to end, then
deletes the pending jobs and the key set on the server when it is reachable,
then the token, every file above and the Keystore key. The app-wide data reset
also stops and waits for the running operation, then deletes the local part
under the same lock every write takes. Every reset advances a generation
counter; a write that belongs to an operation begun before the reset (a pending
record, key files, an upload record, a result) is dropped.

## Transport

- Every request first checks **Offline**, then the **Encrypted analysis**
  switch, then the server URL (present, and valid by the rule below, else
  "Server address invalid"), then the scheme: HTTPS, or plain `http://` to the
  one host opted in when the URL was saved (`analyze.cleartext_host`, the rule of
  `core/common` `transportAllowed`). A refused request sends nothing.
- Uploads and downloads check the same gates again every 4 MiB, and stop between
  chunks when the operation is cancelled; cancelling an operation also cancels
  its HTTP call.
- The bearer token is sent only to the origin it was redeemed against. When the
  configured URL's origin differs from it, or a stored token carries no origin,
  no authenticated request is sent and the screen shows "Code is for another
  server, nothing sent" with the bound origin; only a `401` from the bound origin
  removes the token.
- The server URL is edited in **Settings → Polyphemus server settings**, as **Server**
  below the **Encrypted analysis** switch; **Settings → Privacy** links there
  from its list of destinations. It is empty by default
  and no address is built in. A non-empty URL is saved only when it is `http://`
  or `https://`, a host, an optional port (1 to 65535) and an optional path; userinfo, a
  query and a fragment are refused (`core/common` `serverUrlValid`). Trailing
  slashes are dropped. For an `http://` URL a checkbox allows plain http to that
  URL's host alone. The tick belongs to the host it was given for: typing a
  different host shows the box unticked, so a new host is opted in only by
  ticking it again. While a code is stored, the URL cannot be saved: the field
  asks for **Forget** first (under **Code and keys** on the same page), and the
  controller refuses the save as well.
- Redirects are not followed, so the bearer token never follows one to another
  host.
- Client-side limits mirror SPEC §1: ciphertext ≤ 1,572,864 bytes in `q128`
  and ≤ 3,145,728 bytes in `q192` and `q256`, by the key set's parameter set;
  key parts ≤ 1 MiB / 8 MiB / 384 MiB. A job submission has a 135 s call
  timeout: the server ends a job body after at most 120 s (SPEC §3 Body
  timeouts), plus 15 s for the reply.
- Key parts stream from their files in 256 KiB chunks, so a `rot` part (157 MB
  in `q128`, 315 MB in `q192` and `q256`) is never held in memory; progress
  counts bytes as a `Long`.
- One operation runs at a time, so key parts and job bodies are never sent
  concurrently. While one runs, the screen's controls are disabled.
- kv keys: `privacy.analyze` (switch, off by default), `analyze.url` (empty by
  default), `analyze.cleartext_host`, `analyze.metered_ok`, `analyze.keep_faces`
  (on unless `0`), `analyze.keep_reports` (on unless `0`), `analyze.param_set` (empty: the server's default).

## Captures

Every photo analysed is a stored capture; nothing else reaches the pipelines.

- **Face.** **Twin → Scan face**: while **Keep captured faces** is on, Capture
  also takes a front-camera CameraX still (4:3, requested near 4000 × 3000,
  minimum-latency mode) beside the preview and the landmark stream. The camera
  stays bound, hidden, until the still lands or 5 s past the capture animation.
  A camera that cannot add the still use case scans without one. The capture
  keeps the scan's vitals. A scan that kept its photo opens the photo in the
  gallery with the analyze prompt; one without returns to Twin.
- **Eye and skin.** **Twin → Scan eye** and **Scan skin**: a CameraX still
  (back camera, switchable, 4:3, requested near 4000 × 3000, maximum-quality
  mode), stored as model `eye` with modality `external`, or model `skin` with
  modality `clinical`, then opened in the gallery with the analyze prompt. A
  failed capture returns to
  Twin. Fundus, slit-lamp, dermoscopic, total-body and tongue photos need
  hardware the phone lacks and have no capture flow.
- **Storage.** `noBackupFilesDir/captures/`, per capture: `<id>.img` (the JPEG
  as CameraX gave it, or the frame encoded at quality 95), `<id>.thumb` (upright,
  longer side 384 px, quality 80) and `<id>.meta` (kind, time taken, rotation,
  vitals). Each file is
  AES-256-GCM under a random 256-bit data key with the file name as associated
  data, so a file opens only under its own name. The data key is kept in
  `captures/key`, sealed by a non-exportable Android Keystore AES-256-GCM key
  (`t1dm_captures_key`). Files are written to a temporary file and renamed. A
  capture whose files do not open is deleted when the store loads.
- **Lifetime.** **Forget** keeps captures. Deleting one in the gallery removes
  its files; the app-wide data reset removes every file and the Keystore key.
- **Photo for a job.** The stored JPEG is decoded off the main thread at a
  power-of-two subsample that brings the longer side to at most 4096 px and
  turned upright from the stored rotation. At most one bitmap and one pixel
  array of the photo are alive at a time.
- **Capture date.** The local date the photo was taken. The age field asks for
  the age at the photo (contract.md §7, covariate age).
- **Numbers entered.** The age fields (face and skin) take `,` or `.` as the
  decimal separator and accept 0 to 120; empty means unknown. A field never
  drops part of what is typed: a keystroke that would make the text longer than
  8 characters is refused as a whole, and text that is not such a number, or is
  out of range, marks the field in error with the accepted range while **Run**
  stays disabled. The face and skin input builders refuse an age outside 0 to
  120 as well. The access code field takes six ASCII digits; spaces in pasted
  text are removed and any other character refuses the keystroke.

### Gallery

**Twin → Captures** shows every capture, newest first, as a grid of
thumbnails; one with a report is labelled with its model.

- A tap opens the capture: the photo above, its details below. Swiping turns to
  the next capture. Pinch zooms from 1× to 6× and pans while zoomed; a double
  tap toggles 1× and 2.5×; a single tap hides or shows the details.
- A long press starts a selection; taps then add or remove captures, **All**
  selects every one, and **Delete** removes them after confirmation. An open
  capture is deleted the same way.
- Details: model, time taken, the vitals of a face scan, **Analyze**, and a row
  for each report made from the capture, newest first; a tap opens the report.
- Deleting a capture keeps its reports.
- **Analyze** opens the analyze prompt, as each new capture does.

### Analyze prompt

"Analyze with Polyphemus server?", a dialog over the capture.

- When the phone is ready to send (switch on, online, server and code set, key
  set on the server, model available) it shows the face form (age, sex, known
  conditions) or, for skin, the age, sex and body-site form; eye takes no
  answers. **Run** sends the job and closes the dialog; the capture shows its
  progress and **Cancel**; once the result is decrypted its report opens.
- When no code is stored, it asks for the server address (with the plain-http
  box for an `http://` URL) and the six-digit invite code. **Yes** turns the
  switch on, saves the address (an address `serverUrlValid` refuses is marked
  and nothing else happens), then runs one operation: redeem the code, then
  setup (model packs, key generation, key upload, commit). With a code stored
  but the switch off or no key set on the server, **Yes** runs the same steps
  without the fields. The form follows once setup ends.
- While the operation runs, the dialog shows an animation and the progress line,
  and cannot be dismissed. Key generation shows falling hexadecimal glyphs;
  model downloads and key uploads show a segmented bar filled to the transfer's
  fraction with packets streaming down or up; waits (connecting, Wi-Fi,
  commit) show counter-rotating dashed rings around the eye logo. Scanlines and
  a brief offset glitch every 1.7 s run over all three. **Cancel** stops the
  operation as on the settings page.
- An error shows its line with **Retry** and **Close**. Offline, a build
  without the FHE library, lost keys or an unavailable model show the reason
  with a link to Polyphemus server settings.

### Key set panel

**Settings → Polyphemus server settings → Code and keys** shows, while a key set
exists: its id; the time it was made, registered (first commit the server
confirmed) and last used (last job submitted); the number of jobs submitted
with it; the level of the server's ready key set, from `GET /v1/me`
`param_set` ("None on server" when it is null; absent until `/v1/me` has been
read); and the SHA-256 of the public parts `cc`, `mult` and `rot`, computed
right after key generation, before upload. The record is `client/info.json`
and goes with the key set. A key set made before the record existed shows the
id alone. The secret key is never hashed or shown.
- **Face result.** Shown with the capture date and the age the job was
  submitted with, taken from its job record, under their own heading,
  **Entered**. The note on a calibrated S(T) says that it holds for the date
  and age entered.

## Reports

Every decrypted result is a report: the job record it was submitted with and
the decrypted output vector. Nothing decoded is stored; a report is decoded
from those two each time it is read, so every screen shows what `FaceDecode`
and `SpecialistMath` give for the stored record.

- **Storage.** `noBackupFilesDir/reports/`, per report: `<id>.rep` (job record,
  decrypted output, time decrypted, time the photo was taken) and `<id>.thumb`
  (a copy of the capture's thumbnail, when it had one). Files are sealed as
  capture files are, under their own data key (`reports/key`) and Keystore key
  (`t1dm_reports_key`). A report whose file does not open is deleted when the
  store loads.
- **Keep reports** (`analyze.keep_reports`, on by default). Off: a result is
  held in memory until the process ends, shown as a report marked **Not
  saved**, and no file is written.
- **Earlier results.** Results an earlier build kept inside a capture's `.meta`
  are moved to the report store when it first loads, under ids derived from the
  capture id and position, and then removed from the capture.
- **Lifetime.** Deleting a capture keeps its reports. **Discard** deletes
  reports, after a confirmation naming how many: on a report's header, on a row
  or a selection in the list, on a point of a trend (that point's report), and
  on a whole trend (every report that gave it a point). A trend holds no data of
  its own, so a discard made from a trend removes those reports' points from
  every other trend as well, and its confirmation says so. The app-wide data
  reset removes every file and the Keystore key. **Forget** keeps reports.

### Report screen

Opens when a result sent from the gallery is decrypted, from a capture's
details, from **Twin → Reports**, and from a point on a trend.

- Sections, in order: a header (thumbnail, model, time taken, the research
  caveat); for a face, **Model output** (age dial with the entered age marked,
  BMI on a 15–45 track with ticks at 18.5, 25 and 30, P(female)), **Race7**,
  **S(T)** (its reading note, a curve over the horizons on a fixed 0–1 axis),
  **Health logits** and **Specialist logits** (highest first, bars signed
  around zero and scaled to the largest magnitude shown, under the ranking
  note); for a specialist, **Model output** with each task as the earlier text
  form listed it; then **Entered** (job line, time received, and for a face the
  date, age, sex and revealed conditions).
- A row whose metric is tracked carries a sparkline of that metric over every
  report once two points exist, and opens the metric's trend.
- **Theme.** One layout; the section frame, the bar stroke, the header backdrop
  and the way sections come in follow the theme:

  | Theme | Sections come in | Frame | Numbers |
  |---|---|---|---|
  | Polyphemus | scan line, top to bottom | cut corners | resolve from hex glyphs |
  | Tron | wipe from the left behind a light bar | lit outline | resolve from hex glyphs |
  | Umbrella | clockwise sector | cut corners | resolve from hex glyphs |
  | Hello Kitty | scale up with overshoot | rounded | count up |
  | Matrix | columns filling downward | corner brackets | resolve from hex glyphs |
  | E-ink | at once | hairline | static |

  Sections start 0.16 s apart and take 0.75 s each. With animations off, every
  theme draws the final state at once and the backdrop does not move.

### Reports list and trends

**Twin → Reports** lists every report, newest first, with its thumbnail,
model, time taken and, for a face, age and BMI. Chips switch to **Trends** and
filter by model when more than one has reports. A long press starts a
selection, as in the gallery. The first eight entries come in one after
another; the rest come in with the eighth.

- **Tracked metrics.** Face: predicted age; age gap (predicted minus entered,
  only where an age was entered); BMI; each live health and specialist group
  logit not revealed in that job; S(T) per horizon. Specialist, per model and
  modality: each binary task's probability, each regression value, each
  ordinal task's expected level, each class of a categorical task.
- **S(T) is tracked only under the probability reading** of contract.md §7. A
  report read as a ranking or a risk score adds no S(T) point. A capture dated
  after `claims.capture_year_max` is read as a risk score, so a photo taken now
  adds none.
- A point's time is when its photo was taken. A value that is not finite is
  not a point.
- **Trends** lists each metric with at least one point, in framed groups: the
  face model's output, S(T), health logits and specialist logits, then one
  group per specialist model and modality. A row shows a filled sparkline, the
  latest value and its change since the previous point.
- **A metric's screen** has three sections, drawn and brought in as the report
  screen's are. The header shows one point's value and time, its change since
  the previous and since the first point, the number of points, and the
  minimum, maximum and mean of the series. The chart draws the line over time,
  on a fixed 0–1 axis for S(T) and a fitted one otherwise, with dashed guides
  at the lowest and highest value. Touching or dragging on the chart picks the
  nearest point, which the header then shows; until a point is picked it shows
  the latest. The points follow, newest first, each with its change from the
  one before; a row opens its report.
- **Line by theme.** Tron: glow. Polyphemus, Umbrella, Matrix: square caps,
  square markers and a drop line under each point. Hello Kitty: eased curve,
  round markers. E-ink: hairline, hollow markers, no fill.

## Face pipeline

contract.md §3–4, with these local facts:

- **Keypoints.** MediaPipe Face Landmarker (`face_landmarker.task`, image mode)
  stands in for SCRFD-10G, which the training crops used, so the keypoints are
  an approximation of the training distribution. Landmarks used: iris centres
  468 and 473 for the eyes (eye-corner midpoints 33/133 and 362/263 when the
  model returns no iris points), 1 for the nose tip, 61 and 291 for the mouth
  corners. Each pair is ordered by image x, index 0 being the smaller x.
- **Alignment.** The FFHQ quad and `S` are computed exactly as written. The quad
  is mapped to the `S × S` square by a homography solved from the four corners.
  When `side > S` the warp samples each crop pixel bilinearly at its mapped
  point. This follows the training code (`harmonize/align.py`), which requests
  `cv2.INTER_AREA` from `cv2.warpPerspective`; OpenCV's perspective warp has no
  area mode and executes that flag as `INTER_LINEAR`. contract.md §3 step 3
  names area interpolation for this case. Otherwise the warp is bicubic
  (a = −0.75). Out-of-frame pixels are black. Both warps are evaluated in
  doubles, without OpenCV's 1/32-pixel coordinate grid and fixed-point weights.
- **JPEG.** The crop is encoded at quality 95 with Android's encoder and decoded
  before the resize, mirroring the training crops' storage. The encoder is not
  OpenCV's libjpeg build, so the round trip is close but not bit-identical.
- **Resize.** `S > 224`: OpenCV `INTER_AREA` weights (`cv2.resize`, which has an
  area mode); otherwise OpenCV `INTER_CUBIC` taps (half-pixel centres,
  a = −0.75, edge replicated). Both are evaluated in doubles and rounded to 8
  bits after each pass, where OpenCV uses fixed-point coefficients; outputs can
  differ by one level.
- **Embedder.** The `.pte` named by `heads_packed.json` `embedder.file` runs
  `forward` on `[1, 3, 224, 224]` through the app's ExecuTorch runtime. A pack
  whose `.pte` SHA-256 (from the verified manifest) does not begin with
  `embedder.sha256_16` is refused before any computation.
- **Input vector.** Built from `heads_packed.json`: slot offsets follow
  `d_embed`, the group count, `age_knots`, `year_slot` and `year_hinge_slot`, and
  a metadata file whose offsets disagree with the §4 table is refused. The
  photo's capture date (above) enters `year` and the year hinges; an unknown
  date enters as `year_max`. Only `revealable_groups` can be revealed; every
  reveal defaults to off.
- **Decoding.** §7: age, age log-variance, P(female), the race7 softmax, BMI and
  its variance, S(T) for T ∈ {1, 2, 3, 5, 7, 10} with the calibration applied
  only when `gate` is `passed`, the reading of the §7 table taken from `claims`
  and the same capture date, health logits for `health_live` groups not revealed
  in the input, and specialist logits by `spec_groups` name.

## Specialist models

| Part | State |
|---|---|
| Key set coverage | all four layouts, from the pack or the contract dimensions; the contract lines equal the first lines of the served packs' `heads_packed.hdr` |
| Pack download, SHA-256 checks of `.pte` and `proj.bin` | implemented; the served files' hashes begin with `embedder_pte_sha256_16` and `projection.sha256_16` |
| §3 crops (fundus, dermoscopic), size cap, JPEG round trip | implemented; greyscale and percentile as OpenCV/NumPy define them; the area resizes follow `cv2.resize(INTER_AREA)`, which `specialists/common/prep.py` uses, and which is a true area filter |
| §3 tongue framing | the camera shows a square guide (outer square: the crop; inner square, 1/1.35 of its side: the tongue's bounding box); photos are cropped to the centred square of the shorter side; no capture flow takes tongue photos |
| §3 step 5 Pillow bicubic resize | implemented (antialiased, a = −0.5, in doubles) |
| §4 test-time views, aggregation, `proj.bin` projection | implemented; the vertical-flip views apply to the modalities in `tta.rotatable_modalities`, which must equal the model's modalities that §4 names rotatable (skin: `dermoscopic`, `clinical`, `tbp`; none for the other models), and `tta.views` must be `id,hflip,+rotatable:vflip,rot180;mean;l2` |
| §5 input (modality one-hot, skin metadata) | implemented; the metadata's `inputs` block (embedding range, modality range and order, metadata range and order) must equal the layout the app writes |
| §8 decoding (calibration, ordinal running minimum, masks) | implemented on the keys the packs carry: `outputs[task]` (`slice`, `kind`, `classes`, `mean`, `sd`), `calibration.params[task][token]`, `output_masks[token]`, `tta.use`, `tta.views`, `tta.rotatable_modalities`, `inputs`, `res`, `embedder_pte_sha256_16`, `projection.sha256_16` |

Metadata that lacks any of these keys where the app needs it, names an unknown
`kind`, has calibration parameters of the wrong shape, has no mask or
calibration for a modality token, has an `inputs` block other than the §5
layout, or has `tta` views or rotatable modalities other than §4 makes the model
unavailable; no default replaces a missing value. Names that can reach the
screen (task, class, modality token, metadata field, and the face model's
group and race7 names) must be at most 40 characters of `A-Z a-z 0-9 _ . -`,
with single inner spaces, or the pack is refused. The screen names the model
as unavailable without the pack's text; the reason goes to the log. The check runs when the pack is on the phone and again before a
job is submitted. The packs' calibration `fallback` rule (a token without its own
fit uses the fit over all tokens, else identity) is not applied: the served packs
carry parameters for every token of every calibrated task, and a pack that does
not is refused.

A task is labelled calibrated only when its parameters for the token are not the
identity (`(1, 0)` for every output, or `T = 1`); regression tasks and identity
parameters are labelled "Not calibrated: raw output".

The tongue guide is drawn on the 4:3 preview frame; when CameraX falls back to
another aspect ratio, the guide and the crop no longer coincide exactly. The
crop is a fixed centred square, not a crop around a detected tongue, so the
framing depends on the photo following the guide.

A model is shown unavailable when the manifest says `available: false`, lists no
pack for it, its pack lacks a required file, or its metadata fails the checks
above.

### Reference data in the unit tests

`analyze/src/test/resources/specialist/<model>/` holds each specialist pack's
`heads_packed.json` and `heads_packed.hdr` as the server serves them, and
`reference.json`: rows of the model's `check_ref.json` (two for fundus and
tongue, three for external eye, four for skin), covering every modality token,
with the input entries after the projected embedding, the packed outputs and the
decoded values. `analyze/src/test/resources/face/` holds the face pack's
`heads_packed.json` and `heads_packed.hdr`.

| Stage | Reference data |
|---|---|
| Metadata checks, header lines, hashes, `res`, `tta` | all four served specialist packs and the face pack |
| §5 input entries after the projection (modality one-hot, skin metadata) | reference `x`, to 1e-12 |
| §8 decoding from the packed outputs, masks included | reference decoded values, to 1e-9 |
| §4 aggregation and `proj.bin` projection | none in the repository (`proj.bin` is not committed) |
| §3 preprocessing and the embedder | none: `check_ref.json` starts after §3 step 4, and ExecuTorch does not run in a JVM unit test |
| Encryption, evaluation, decryption | none in the unit tests |

## Building

`scripts/build-openfhe-android.sh [abi …]` cross-builds OpenFHE v1.6.1 (commit
`b59e1f29`) for every `polyphemus.abis` entry into
`fhe/third_party/install/<abi>`, which is gitignored. `OPENFHE_SRC` may name an existing `openfhe-development`
checkout at that commit (with its `cereal` submodule); otherwise the script
clones it. It builds from a copy, patched in two places: the call-stack helper's
`backtrace()` branch is compiled out on Android (bionic declares `backtrace`
from API 33, above `minSdk` 31), and `-Werror` is dropped from OpenFHE's flags.
Unit tests, examples, benchmarks, OpenMP, native optimisation and shared
libraries are off. `JOBS` sets the ninja parallelism (default 3).

The `:fhe` build reads the prefix from the Gradle property
`polyphemus.openfhe.prefix`, else the environment variable
`POLYPHEMUS_OPENFHE_PREFIX`,
else `fhe/third_party/install`. When the prefix lacks an ABI's
`lib/OpenFHE/OpenFHEConfig.cmake`:

- debug variants: Gradle prints a warning and builds `:fhe` without its native
  library (a stub);
- release variants: the build fails at `:fhe:preReleaseBuild`, naming the prefix
  and the missing ABIs, unless the Gradle property `polyphemus.fhe.stub=true` is
  set (`-Ppolyphemus.fhe.stub=true`), in which case it builds the stub with the same
  warning.

In a stub build `Fhe.available` is false and Polyphemus server settings and the
gallery show "Not in this build". With the prefix present, the JNI
library is linked with `--gc-sections`, `--icf=all`, `--exclude-libs,ALL`, a
version script exporting only the JNI entry points, and 16 KB segment alignment
(`-z max-page-size=16384`); stripped, it is about 3.5 MB per ABI.
