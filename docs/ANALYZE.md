# Encrypted analysis

The wire protocol and the cryptographic contract are specified in the POLYPHEMUS
repository and are not restated here:

- Server API: `POLYPHEMUS/platform/SPEC.md` §1 and §3 (`slow`, public API).
- Face model: `POLYPHEMUS/docs/contract.md` (contract `face-v2.1`).
- Specialist models: `POLYPHEMUS/docs/contract_specialists.md` (contract version 2).
- Reference client: `POLYPHEMUS/fhe/src/heads.hpp` and `main.cpp`.

What follows is only what is true of this app.

## Modules

| Module | Role |
|---|---|
| `:fhe` | OpenFHE 1.6.1 (static, `NATIVE_SIZE=64`, no OpenMP) and a JNI library, `libt1dm_fhe.so`: key generation, encryption, decryption. |
| `:analyze` | HTTP client, storage, the face and specialist pipelines, and `AnalyzeController`, which runs the flow. |
| `:feature:analyze` | The screen, reached from **Twin → Analyze**. |

`fhe/src/main/cpp/vendor/heads.hpp` is an unmodified copy of POLYPHEMUS
`fhe/src/heads.hpp`; `vendor/SOURCE` records the commit and SHA-256 it was taken
from. The JNI code calls its `load_layout`, `rotation_indices`, `make_context`,
`replicate` and `check_year_rule`, and serialises with `SerType::BINARY` as
`main.cpp` does.

## Flow

1. **Code.** A six-digit code is redeemed (`POST /v1/redeem`). The returned token
   is kept in the app's Keystore-wrapped token store under the id `polyphemus`.
2. **Model packs.** `GET /v1/models` lists the packs. Every file of every
   available model is downloaded to app-private storage through a `.part` file
   and kept only if its size and SHA-256 equal the manifest's.
3. **Keys.** One CKKS key set serves every model (below). The secret key never
   leaves the phone.
4. **Key upload.** `cc`, `mult` and `rot` are streamed from their files with
   `PUT /v1/keys/{part}`; each part is recorded once acknowledged, so an
   interrupted setup re-sends only the parts not yet recorded. `POST
   /v1/keys/commit` follows; on success the server copies are deleted from the
   phone. While the network is metered, setup waits unless **Use mobile data**
   is on.
5. **Job.** Photo → embedding → input vector → ciphertext →
   `POST /v1/jobs?model=…` → `GET /v1/jobs/{id}?wait=30` until `done` or
   `failed` → `GET /v1/jobs/{id}/result` → `DELETE /v1/jobs/{id}` → decryption →
   decoding. Results are held in memory only, until dismissed.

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

## Storage

Under `filesDir/analyze/`:

| Path | Content |
|---|---|
| `client/cc.bin`, `client/public.key` | crypto context and public key |
| `client/layout.txt` | copy of the primary layout header |
| `client/rotations.txt` | rotation indices of the key set |
| `client/secret.key.enc` | secret key, sealed (below) |
| `client/committed` | present once the server accepted the key set |
| `server/{cc.bin,mult.key,rot.key}` | registration payloads, deleted after commit |
| `server/uploaded` | parts acknowledged by the server |
| `models/<id>/…`, `models/<id>/verified` | pack files and the SHA-256 each was verified against |
| `layouts/<id>.hdr` | contract-derived layouts of absent specialist packs |

**Secret key at rest.** `keygen` returns the serialised secret key to Kotlin
without writing it to disk. It is sealed with AES-256-GCM under a
non-exportable Android Keystore key (alias `t1dm_analyze_secret_key`) and
written as `secret.key.enc` (12-byte IV, ciphertext, tag). Decryption opens it
into a heap array that is zeroed after the call. The JNI wrapper zeroes its own
copy after decryption; the copies OpenFHE makes while deserialising are freed
without being zeroed.

**Forget** deletes the server key set when the server is reachable, then the
token, every file above and the Keystore key. The app-wide data reset deletes
the local part.

## Transport

- Every request first checks **Offline**, then the **Encrypted analysis**
  switch, then the server URL, then the scheme: HTTPS, or plain `http://` to the
  one host opted in when the URL was saved (`analyze.cleartext_host`, the rule of
  `core/common` `transportAllowed`). A refused request sends nothing.
- Redirects are not followed, so the bearer token reaches only the configured
  host.
- Client-side limits mirror SPEC §1: ciphertext ≤ 1,572,864 bytes, key parts
  ≤ 1 MiB / 8 MiB / 256 MiB.
- kv keys: `privacy.analyze` (switch, off by default), `analyze.url` (empty by
  default), `analyze.cleartext_host`, `analyze.metered_ok`.

## Face pipeline

contract.md §3–4, with these local facts:

- **Orientation.** A picked photo is decoded with `BitmapFactory` and turned
  upright from its EXIF orientation tag (all eight values). A camera capture is
  turned upright from CameraX's rotation. Photos whose longer side exceeds 4096
  px are decoded at a power-of-two subsample.
- **Keypoints.** MediaPipe Face Landmarker (`face_landmarker.task`, image mode)
  stands in for SCRFD-10G, which the training crops used, so the keypoints are
  an approximation of the training distribution. Landmarks used: iris centres
  468 and 473 for the eyes (eye-corner midpoints 33/133 and 362/263 when the
  model returns no iris points), 1 for the nose tip, 61 and 291 for the mouth
  corners. Each pair is ordered by image x, index 0 being the smaller x.
- **Alignment.** The FFHQ quad and `S` are computed exactly as written. The quad
  is mapped to the `S × S` square by a homography solved from the four corners.
  When `side > S` the warp averages a `ceil(side / S)²` grid of bilinear samples
  per output pixel; OpenCV's perspective warp has no area mode, so this is an
  area approximation. Otherwise the warp is bicubic (a = −0.75). Out-of-frame
  pixels are black.
- **JPEG.** The crop is encoded at quality 95 with Android's encoder and decoded
  before the resize, mirroring the training crops' storage. The encoder is not
  OpenCV's libjpeg build, so the round trip is close but not bit-identical.
- **Resize.** `S > 224`: OpenCV `INTER_AREA` weights; otherwise OpenCV
  `INTER_CUBIC` taps (half-pixel centres, a = −0.75, edge replicated). Both are
  evaluated in doubles and rounded to 8 bits after each pass, where OpenCV uses
  fixed-point coefficients; outputs can differ by one level.
- **Embedder.** The `.pte` named by `heads_packed.json` `embedder.file` runs
  `forward` on `[1, 3, 224, 224]` through the app's ExecuTorch runtime. A pack
  whose `.pte` SHA-256 (from the verified manifest) does not begin with
  `embedder.sha256_16` is refused before any computation.
- **Input vector.** Built from `heads_packed.json`: slot offsets follow
  `d_embed`, the group count, `age_knots`, `year_slot` and `year_hinge_slot`, and
  a metadata file whose offsets disagree with the §4 table is refused. A camera
  capture enters with today's date; a picked photo with its EXIF
  `DateTimeOriginal` (or `DateTime`), else as an unknown capture year. Only
  `revealable_groups` can be revealed; every reveal defaults to off.
- **Decoding.** §7: age, age log-variance, P(female), the race7 softmax, BMI and
  its variance, S(T) for T ∈ {1, 2, 3, 5, 7, 10} with the calibration applied
  only when `gate` is `passed`, the reading of the §7 table taken from `claims`,
  health logits for `health_live` groups not revealed in the input, and
  specialist logits by `spec_groups` name.

## Specialist models

| Part | State |
|---|---|
| Key set coverage | all four layouts, from the pack or the contract dimensions |
| Pack download, SHA-256 checks of `.pte` and `proj.bin` | implemented |
| §3 crops (fundus, dermoscopic), size cap, JPEG round trip | implemented; greyscale and percentile as OpenCV/NumPy define them, resizes as above |
| §3 step 5 Pillow bicubic resize | implemented (antialiased, a = −0.5, in doubles) |
| §4 test-time views, aggregation, `proj.bin` projection | implemented |
| §5 input (modality one-hot, skin metadata) | implemented |
| §8 decoding (calibration, ordinal running minimum, masks) | implemented against key names inferred from the contract's prose: `outputs` (`slice`/`start`+`end`, `kind`, `classes`, `mean`, `sd`), `calibration.params[task][token]`, `output_masks[token]`, `tta.use`, `res`, `embedder_pte_sha256_16`, `projection.sha256_16` |

No specialist `heads_packed.json`, `.pte` or `proj.bin` was available when this
was written; the specialist path has run only against synthetic metadata in unit
tests. A model is shown unavailable when the manifest says `available: false`,
lists no pack for it, or its pack lacks a required file.

## Building

`scripts/build-openfhe-android.sh [abi …]` cross-builds OpenFHE v1.6.1 (commit
`b59e1f29`) for every `t1dm.abis` entry into `fhe/third_party/install/<abi>`,
which is gitignored. `OPENFHE_SRC` may name an existing `openfhe-development`
checkout at that commit (with its `cereal` submodule); otherwise the script
clones it. It builds from a copy, patched in two places: the call-stack helper's
`backtrace()` branch is compiled out on Android (bionic declares `backtrace`
from API 33, above `minSdk` 31), and `-Werror` is dropped from OpenFHE's flags.
Unit tests, examples, benchmarks, OpenMP, native optimisation and shared
libraries are off. `JOBS` sets the ninja parallelism (default 3).

The `:fhe` CMake build reads that prefix and stops with a message naming the
script when it is absent. The JNI library is linked with `--gc-sections`,
`--icf=all`, `--exclude-libs,ALL`, a version script exporting only the JNI
entry points, and 16 KB segment alignment (`-z max-page-size=16384`); stripped,
it is about 3.5 MB per ABI.
