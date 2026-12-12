# Polyphemus — local rules

## Orient before you edit

The suite's shared rules and this project's accumulated working knowledge live
one directory up, in `../polyphemus-common`. Read them first; nothing they hold is
restated here, and this file is only what is local and operational.

- `../polyphemus-common/CLAUDE.md` — the suite map, the never-a-second-copy rule, the
  branch policy this file implements, and what may never be published.
- `../polyphemus-common/SPEC/invariants.md` — the five-minute grid, `tz_offset`, units
  and sign conventions, **the two risk spaces**, curve semantics, the forecast
  layout, authority and ordering. Normative: where this repository's code
  disagrees with it, one of the two is a defect and neither may be assumed right.
- `../polyphemus-common/PROJECTS/polyphemus-android.md` — the target device, the HyperOS traps,
  the build traps, the debugging discipline, the link.

`docs/` is the interface documentation — `CGM.md`, `INFERENCE.md` and
`LINK_BLE.md`. `CGM.md` is tracked on `private` only; on `main` it is a
gitignored local file and never pushed. Read the one your change touches, and keep
it true afterwards.

## The skills are gates, not suggestions

Read the description of each before starting, not after being blocked.

- **`publish-audit`** — before `git push`, before adding a remote, before
  creating the repository. Non-negotiable: this repository has been deleted twice
  after private content reached GitHub, and a push cannot be retracted.
- **`terse-ui-text`** — before writing or editing any string a user will see.
- **`android-device-testing`** — the build → deploy → observe loop, the `android`
  CLI, and the `dumpsys`/database patterns that verify behaviour rather than
  pixels.

## Two branches, one body of work

Both branches carry the connected sensor sessions. They differ at one seam,
sensor expiry: `private` reads a sensor past its rated life; `main` keeps expired
readings out of storage and alarms. `main` is published to `origin`. `private` is
never published: it is pushed only to the private backup remote `personal`, as
`private`, so that the work survives this machine.

`.git/hooks/pre-push` matches the backup by URL and lets it take `private:private`
alone, ungated. Every other remote takes `refs/heads/main` alone, never a tag, after
`private`'s `scripts/check-no-reset.sh` and `scripts/publish-audit.sh` pass on the
commit being pushed. The hook is untracked; a fresh clone has none. `publish-audit.sh` and `scripts/check-no-reset.sh`
live on `private` only: they name what they hunt for, so do not name it in a file
that lives on `main`, this one included.

**Everything outside that seam belongs on both branches** — see *Polyphemus has
two branches, and most work belongs on both* in `../polyphemus-common/CLAUDE.md`.
Inference, calculators, alarms, storage, sync, the link, the UI, the build: a
change to any of it applies to `main` as much as to `private`. Land it as its own
commit on each branch. Never merge or cherry-pick across the seam — that is
precisely how private content reached `main` the first time.

Some differences are **not** drift and must not be reconciled. Diff a file before
mirroring it if it is one of these:

- `LICENSE` — carried on `main`, the branch that is published.
- `README.md` — both branches keep the CAUTION block; `main` builds the `public`
  flavor and does not link `docs/CGM.md`.
- `docs/CGM.md` — tracked on `private`; on `main`, listed in `.gitignore`.
- The launcher icon — `private` adds a red border (`ic_launcher_border`) to
  tell it apart from `main` when both are installed.
- The expiry seam, and every file that wires it.

## Build both branches, every time

Both branches get built, every time, one after the other, through the
`polyphemus-install` skill (`~/.claude/skills/`): it holds the resource-capped
invocation, the order, and the install. Never run a bare `./gradlew` or `cargo`
build; uncapped, it freezes the development machine.

The wrapper's `PATH=` and `env -u JAVA_HOME` are load-bearing. Without `PATH=`,
`cargo` and `cargo-ndk` are off the path and the build fails; without
`env -u JAVA_HOME`, AGP picks up the too-new system JDK. The silent case is no NDK
found: `cargoNdkBuild` skips with a warning, and the APK packages the **stale**
`.so` an earlier build left against fresh bindings.

What differs is the purpose, and therefore what you do with the result.

**`main` — proof that it still compiles.** A change written against `private` can
reference something `main` drops at the expiry seam, and nothing will notice until
the day it is pushed. Build it, read
the result, discard the APK. Add `:app:assemblePublicRelease` when the change
touches flavour-gated code: the `public` flavour compiles a different
`Disclaimer.kt` and stubs the fail-open override out entirely
(`BiohackerFlavor.SUPPORTED = false`), so it is the only build exercising those paths.

**`private` — the artifact that goes on the phone.** Fully optimized: R8-minified
and resource-shrunk, the variant the user actually runs. This one gets installed.

### Bump the version when it matters

`versionCode` and `versionName` in `app/build.gradle.kts`. Bump both whenever the
build you are about to install differs from the one on the phone in anything the
user would notice — a feature, a fix, a behaviour change — so that the About
screen names what is actually running. A pure refactor that
changes nothing observable does not need one. The bump is its own commit, on both
branches: `Bump to 0.21.4 (versionCode 56).`

### Install it

Check `adb devices` first. If nothing is attached, build anyway, say the install
was skipped, and do not treat an absent phone as a failed task.

If it is attached, install it as `polyphemus-install` describes; HyperOS install
traps are in `android-device-testing`. Worth knowing before the first install of a session: without a
`keystore.properties` the release build is signed with the **debug** key, so it
installs straight over an existing debug build rather than failing on a signature
mismatch.

The phone is the user's daily driver and this app is its CGM monitor. An install
stops the foreground service and the CGM read until the app is relaunched, so
make it the last step of a task, relaunch, and confirm the service came back
(`adb shell dumpsys activity services com.t1dm.app | grep isForeground`).

## Gates

No CI fires. `.github/workflows/*` is identical on both branches and runs on
`pull_request` only, and both branches are pushed directly. Keep it that way:
a `push` trigger made GitHub build an APK on every push, and `publish-audit` fails
a push of `main` that adds one. The gates are local; run the ones your change
touches:

- `:calc:testDebugUnitTest` — the dose-calculator rail invariants.
- `cargo test -p polyphemus-core` — bit-for-bit golden vectors.
- `cargo test --workspace --all-targets` — every Rust crate.
- `:app:assemblePersonalRelease` — the build that goes on the phone.

The rail invariants and the golden vectors are cheap and catch the errors that
matter most.

For the Rust core, run **both** `cargo test` and `cargo build --release`; see
*Build traps* in `../polyphemus-common/PROJECTS/polyphemus-android.md` for why the first alone
lets a broken release through.

## Keep `polyphemus-common` true

If a change here falsifies something written up there — a backend that no longer
exists, a constant now read from the descriptor, a gate that moved — update
`polyphemus-common` in the same task, deleting what is no longer so rather than
annotating it. If it is not yours to change, say which file and which claim is
now wrong. See *Keeping this repository true* in `../polyphemus-common/CLAUDE.md`.
