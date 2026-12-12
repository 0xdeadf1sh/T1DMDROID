//! The runner's music: one loop per stage, alike in tempo and length so any two cross-fade.

use super::game::{Rng, Stage};
use super::synth::RATE;
use std::f32::consts::{PI, TAU};

const BPM: usize = 128;
const BARS: usize = 16;
/// Sixteenths in a bar, and in the loop.
const BAR: usize = 16;
const STEPS: usize = BARS * BAR;
/// Samples in the loop: a whole number at this tempo, so the loop point falls on a sample.
pub const LEN: usize = RATE as usize * 60 * BARS * 4 / BPM;
/// Each chord holds two bars.
const CHORD_STEPS: usize = 2 * BAR;
const REST: u8 = 255;

fn at(step: usize) -> usize {
    step * LEN / STEPS
}

fn hz(midi: f32) -> f32 {
    440.0 * 2f32.powf((midi - 69.0) / 12.0)
}

/// A subtractive voice: detuned saws and a pulse through an enveloped low-pass.
struct Patch {
    saws: usize,
    detune_cents: f32,
    pulse: f32,
    cutoff: f32,
    env: f32,
    env_decay: f32,
    damp: f32,
    attack: f32,
    /// The level decays towards `sustain` at this rate; 0 holds it.
    decay: f32,
    sustain: f32,
    release: f32,
    vibrato: f32,
    /// How far the corner opens over the loop, peaking three quarters through.
    sweep: f32,
}

struct Song {
    /// The bass root, the arpeggio's four tones and the pad's three, per chord.
    roots: [i32; 8],
    tones: [[i32; 4]; 8],
    pads: [[i32; 3]; 8],
    /// Per bar: the bass's steps with their lift in semitones, and the arpeggio's tone per step.
    bass: &'static [(usize, i32)],
    arp: [u8; BAR],
    kick: &'static [usize],
    snare: &'static [usize],
    /// Steps, and whether the hat is open.
    hats: &'static [(usize, bool)],
    /// From the ninth bar: step, length in steps, note.
    lead: &'static [(usize, usize, i32)],
    bass_patch: Patch,
    arp_patch: Patch,
    lead_patch: Patch,
    /// How deep each beat ducks the bass and pad.
    pump: f32,
}

const BASS: Patch = Patch {
    saws: 1,
    detune_cents: 0.0,
    pulse: 0.5,
    cutoff: 420.0,
    env: 1900.0,
    env_decay: 22.0,
    damp: 0.5,
    attack: 0.003,
    decay: 7.0,
    sustain: 0.35,
    release: 0.02,
    vibrato: 0.0,
    sweep: 0.6,
};
const PLUCK: Patch = Patch {
    saws: 2,
    detune_cents: 9.0,
    pulse: 0.6,
    cutoff: 700.0,
    env: 2600.0,
    env_decay: 26.0,
    damp: 0.45,
    attack: 0.002,
    decay: 16.0,
    sustain: 0.0,
    release: 0.03,
    vibrato: 0.0,
    sweep: 1.4,
};
const LEAD: Patch = Patch {
    saws: 3,
    detune_cents: 14.0,
    pulse: 0.4,
    cutoff: 1500.0,
    env: 2500.0,
    env_decay: 6.0,
    damp: 0.7,
    attack: 0.012,
    decay: 3.0,
    sustain: 0.6,
    release: 0.09,
    vibrato: 0.006,
    sweep: 0.0,
};
const PAD: Patch = Patch {
    saws: 3,
    detune_cents: 18.0,
    pulse: 0.0,
    cutoff: 900.0,
    env: 0.0,
    env_decay: 0.0,
    damp: 1.0,
    attack: 0.35,
    decay: 0.0,
    sustain: 1.0,
    release: 0.5,
    vibrato: 0.0,
    sweep: 1.2,
};

const AM: [i32; 4] = [57, 60, 64, 69];
const F: [i32; 4] = [53, 57, 60, 65];
const C: [i32; 4] = [55, 60, 64, 67];
const G: [i32; 4] = [55, 59, 62, 67];

/// A minor, i-VI-III-VII: a rolling octave bass under a broken-chord arpeggio.
const VESSEL: Song = Song {
    roots: [45, 41, 48, 43, 45, 41, 48, 43],
    tones: [AM, F, C, G, AM, F, C, G],
    pads: [[57, 60, 64], [53, 57, 60], [55, 60, 64], [55, 59, 62], [57, 60, 64], [53, 57, 60], [55, 60, 64], [55, 59, 62]],
    bass: &[
        (0, 0), (1, 0), (2, 12), (3, 0), (4, 0), (5, 12), (6, 0), (7, 0),
        (8, 0), (9, 0), (10, 12), (11, 0), (12, 0), (13, 12), (14, 0), (15, 12),
    ],
    arp: [0, 2, 1, 2, 3, 2, 1, 2, 0, 2, 1, 2, 3, 2, 3, 1],
    kick: &[0, 6, 10],
    snare: &[4, 12],
    hats: &[
        (0, false), (2, false), (3, false), (4, false), (6, false), (7, false),
        (8, false), (10, true), (12, false), (14, false), (15, false),
    ],
    lead: &[
        (0, 6, 76), (6, 2, 74), (8, 4, 72), (12, 4, 69), (16, 6, 72), (22, 2, 74), (24, 8, 76),
        (32, 6, 77), (38, 2, 76), (40, 4, 72), (44, 4, 69), (48, 4, 69), (52, 4, 72), (56, 8, 77),
        (64, 6, 79), (70, 2, 76), (72, 4, 72), (76, 4, 76), (80, 6, 79), (86, 2, 81), (88, 8, 79),
        (96, 6, 74), (102, 2, 71), (104, 4, 67), (108, 4, 71), (112, 4, 74), (116, 4, 76), (120, 4, 71), (124, 4, 74),
    ],
    bass_patch: BASS,
    arp_patch: PLUCK,
    lead_patch: LEAD,
    pump: 0.35,
};

const DM: [i32; 4] = [62, 65, 69, 74];
const BB: [i32; 4] = [58, 62, 65, 70];
const GM: [i32; 4] = [58, 62, 67, 70];
const A: [i32; 4] = [57, 61, 64, 69];

/// D minor, i-VI-iv-V: four on the floor, the bass off the beat, everything ducking to the kick.
const HEART: Song = Song {
    roots: [50, 46, 43, 45, 50, 46, 43, 45],
    tones: [DM, BB, GM, A, DM, BB, GM, A],
    pads: [[62, 65, 69], [62, 65, 70], [62, 67, 70], [61, 64, 69], [62, 65, 69], [62, 65, 70], [62, 67, 70], [61, 64, 69]],
    bass: &[(2, 0), (3, 0), (6, 0), (7, 12), (10, 0), (11, 0), (14, 0), (15, 12)],
    arp: [0, REST, 2, REST, 1, REST, 3, REST, 2, REST, 1, REST, 2, REST, 3, 2],
    kick: &[0, 4, 8, 12],
    snare: &[4, 12],
    hats: &[
        (0, false), (2, true), (4, false), (6, true), (8, false), (10, true), (12, false), (14, true), (15, false),
    ],
    lead: &[
        (0, 4, 69), (4, 4, 74), (8, 6, 77), (14, 2, 76), (16, 8, 74), (24, 4, 69), (28, 4, 74),
        (32, 4, 74), (36, 4, 77), (40, 6, 82), (46, 2, 81), (48, 8, 77), (56, 8, 74),
        (64, 6, 79), (70, 2, 77), (72, 4, 74), (76, 4, 70), (80, 4, 74), (84, 4, 79), (88, 8, 82),
        (96, 6, 81), (102, 2, 79), (104, 4, 76), (108, 4, 73), (112, 4, 76), (116, 4, 79), (120, 8, 81),
    ],
    bass_patch: Patch { cutoff: 520.0, env: 2200.0, sustain: 0.5, ..BASS },
    arp_patch: Patch { decay: 9.0, env_decay: 14.0, ..PLUCK },
    lead_patch: Patch { pulse: 0.0, cutoff: 1900.0, ..LEAD },
    pump: 0.8,
};

const EM: [i32; 4] = [64, 67, 71, 76];
const F2: [i32; 4] = [65, 69, 72, 77];
const DM2: [i32; 4] = [62, 65, 69, 74];
const G2: [i32; 4] = [67, 71, 74, 79];

/// E Phrygian around its flat second: a half-time beat under an arpeggio cycling in threes.
const BRAIN: Song = Song {
    roots: [52, 53, 52, 50, 52, 53, 55, 53],
    tones: [EM, F2, EM, DM2, EM, F2, G2, F2],
    pads: [[59, 64, 67], [60, 65, 69], [59, 64, 67], [57, 62, 65], [59, 64, 67], [60, 65, 69], [59, 62, 67], [60, 65, 69]],
    bass: &[(0, 0), (3, 0), (6, 0), (8, 0), (11, 0), (14, 12)],
    arp: [0, 1, 2, 0, 1, 2, 0, 1, 2, 0, 1, 2, 3, 2, 3, 1],
    kick: &[0, 3, 10],
    snare: &[8],
    hats: &[
        (0, false), (1, false), (2, false), (4, false), (5, false), (6, true), (8, false),
        (9, false), (10, false), (12, false), (13, false), (14, true), (15, false),
    ],
    lead: &[
        (0, 2, 76), (3, 1, 76), (4, 2, 77), (6, 2, 76), (8, 4, 71), (12, 2, 79), (14, 2, 77),
        (16, 6, 76), (22, 2, 74), (24, 8, 76),
        (32, 2, 77), (35, 1, 77), (36, 2, 81), (38, 2, 79), (40, 4, 77), (44, 2, 72), (46, 2, 76),
        (48, 6, 77), (54, 2, 79), (56, 8, 81),
        (64, 2, 79), (67, 1, 79), (68, 2, 83), (70, 2, 81), (72, 4, 79), (76, 4, 74),
        (80, 4, 71), (84, 4, 74), (88, 8, 79),
        (96, 3, 81), (99, 3, 79), (102, 2, 77), (104, 3, 76), (107, 3, 77), (110, 2, 72),
        (112, 4, 77), (116, 4, 76), (120, 2, 77), (122, 2, 74), (124, 2, 77), (126, 2, 74),
    ],
    bass_patch: Patch { pulse: 0.9, env: 2400.0, env_decay: 30.0, damp: 0.3, ..BASS },
    arp_patch: Patch { pulse: 1.0, saws: 1, cutoff: 1100.0, decay: 24.0, ..PLUCK },
    lead_patch: Patch { pulse: 1.0, saws: 1, vibrato: 0.0, sustain: 0.4, release: 0.04, ..LEAD },
    pump: 0.3,
};

/// The beat `seconds` into a loop, 0 to 1, struck where the heart's kick falls and then fading.
pub fn pulse(seconds: f32) -> f32 {
    (-seconds.rem_euclid(60.0 / BPM as f32) * 9.0).exp()
}

/// The loop for `stage`.
pub fn render(stage: Stage) -> Vec<i16> {
    let song = match stage {
        Stage::Vessel => &VESSEL,
        Stage::Heart => &HEART,
        Stage::Brain => &BRAIN,
    };
    let mut rng = Rng::new(0xC0FFEE);
    let (mut drums, mut low, mut echo) = (vec![0.0f32; LEN], vec![0.0f32; LEN], vec![0.0f32; LEN]);
    for bar in 0..BARS {
        let (first, chord) = (bar * BAR, bar * BAR / CHORD_STEPS);
        for &k in song.kick {
            kick(&mut drums, at(first + k));
        }
        for &s in song.snare {
            snare(&mut drums, at(first + s), 0.5, &mut rng);
        }
        // Each half ends on a snare roll into the next.
        if bar % 8 == 7 {
            for s in 12..BAR {
                snare(&mut drums, at(first + s), 0.2 + 0.08 * (s - 12) as f32, &mut rng);
            }
        }
        for &(h, open) in song.hats {
            hat(&mut drums, at(first + h), open, &mut rng);
        }
        for &(s, lift) in song.bass {
            let midi = (song.roots[chord] + lift) as f32;
            note(&mut low, at(first + s), 0.105, midi, 0.42, &song.bass_patch);
        }
        for (s, &tone) in song.arp.iter().enumerate() {
            if tone != REST {
                let midi = song.tones[chord][tone as usize] as f32;
                note(&mut echo, at(first + s), 0.1, midi, 0.36, &song.arp_patch);
            }
        }
    }
    let chord_s = (at(CHORD_STEPS) as f32) / RATE as f32;
    for (c, pad) in song.pads.iter().enumerate() {
        for &midi in pad {
            note(&mut low, at(c * CHORD_STEPS), chord_s - 0.2, midi as f32, 0.12, &PAD);
        }
    }
    for &(s, steps, midi) in song.lead {
        let seconds = at(steps) as f32 / RATE as f32 * 0.92;
        note(&mut echo, at(STEPS / 2 + s), seconds, midi as f32, 0.4, &song.lead_patch);
    }

    // Every beat ducks the bass and pad, whether or not this song's kick lands on it.
    let beat = at(4) as f32;
    for (i, s) in low.iter_mut().enumerate() {
        *s *= 1.0 - song.pump * (-(i as f32 % beat) / beat * 5.0).exp();
    }
    // A dotted-eighth echo, run round the loop until its tail has wrapped onto the start.
    let delay = at(3);
    let mut wet = echo.clone();
    for _ in 0..3 {
        for i in 0..LEN {
            wet[i] = echo[i] + 0.42 * wet[(i + LEN - delay) % LEN];
        }
    }
    let mix: Vec<f32> = (0..LEN).map(|i| (drums[i] + low[i] + echo[i] * 0.6 + wet[i] * 0.4).tanh()).collect();
    let peak = mix.iter().fold(1e-6f32, |m, s| m.max(s.abs()));
    mix.iter().map(|s| (s / peak * 0.89 * i16::MAX as f32) as i16).collect()
}

/// A saw's step, rounded off over one sample either side so it does not alias.
fn blep(t: f32, dt: f32) -> f32 {
    if t < dt {
        let x = t / dt;
        2.0 * x - x * x - 1.0
    } else if t > 1.0 - dt {
        let x = (t - 1.0) / dt;
        x * x + 2.0 * x + 1.0
    } else {
        0.0
    }
}

fn saw(t: f32, dt: f32) -> f32 {
    2.0 * t - 1.0 - blep(t, dt)
}

/// Adds one note at `start`, wrapping past the loop's end onto its start.
fn note(bus: &mut [f32], start: usize, seconds: f32, midi: f32, gain: f32, p: &Patch) {
    let rate = RATE as f32;
    let f0 = hz(midi);
    let held = (seconds * rate) as usize;
    let total = held + (p.release * rate) as usize;
    let voices = p.saws.max(1);
    let mut phases = [0.0f32, 0.37, 0.71];
    let (mut low, mut band) = (0.0f32, 0.0f32);
    for i in 0..total {
        let t = i as f32 / rate;
        let at = (start + i) % LEN;
        let bend = 1.0 + p.vibrato * (TAU * 5.5 * t).sin() * ((t - 0.12) * 6.0).clamp(0.0, 1.0);
        let mut raw = 0.0;
        for (v, phase) in phases.iter_mut().enumerate().take(voices) {
            let spread = if voices > 1 { v as f32 / (voices - 1) as f32 - 0.5 } else { 0.0 };
            let dt = f0 * bend * 2f32.powf(spread * p.detune_cents / 1200.0) / rate;
            *phase = (*phase + dt).fract();
            let s = saw(*phase, dt);
            // A square is a saw less the same saw half a cycle on.
            let pulse = s - saw((*phase + 0.5).fract(), dt);
            raw += s * (1.0 - p.pulse) + pulse * p.pulse;
        }
        raw /= voices as f32;
        let x = at as f32 / LEN as f32;
        let open = 1.0 + p.sweep * 0.5 * (1.0 - (TAU * (x - 0.25)).cos());
        let corner = ((p.cutoff + p.env * (-p.env_decay * t).exp()) * open).min(7000.0);
        let f = 2.0 * (PI * corner / rate).sin();
        low += f * band;
        band += f * (raw - low - p.damp * band);
        let level = if p.decay > 0.0 { p.sustain + (1.0 - p.sustain) * (-p.decay * t).exp() } else { 1.0 };
        let tail = if i < held { 1.0 } else { 1.0 - (i - held) as f32 / (total - held).max(1) as f32 };
        bus[at] += low * (t / p.attack).min(1.0) * level * tail * gain;
    }
}

fn kick(bus: &mut [f32], start: usize) {
    let rate = RATE as f32;
    let mut phase = 0.0f32;
    for i in 0..(0.3 * rate) as usize {
        let t = i as f32 / rate;
        phase += (58.0 + 240.0 * (-t * 30.0).exp()) / rate;
        let tail = ((0.3 - t) / 0.02).min(1.0);
        bus[(start + i) % LEN] += (TAU * phase).sin() * (-t * 14.0).exp() * tail * 0.7;
    }
}

fn snare(bus: &mut [f32], start: usize, gain: f32, rng: &mut Rng) {
    let rate = RATE as f32;
    let (mut phase, mut low) = (0.0f32, 0.0f32);
    for i in 0..(0.2 * rate) as usize {
        let t = i as f32 / rate;
        phase += (150.0 + 60.0 * (-t * 30.0).exp()) / rate;
        let white = rng.unit() * 2.0 - 1.0;
        // The noise with its lows taken out.
        low += (white - low) * 0.25;
        let hiss = (white - low) * (-t * 20.0).exp();
        let body = (TAU * phase).sin() * (-t * 32.0).exp();
        bus[(start + i) % LEN] += (hiss * 0.8 + body * 0.6) * ((0.2 - t) / 0.01).min(1.0) * gain;
    }
}

fn hat(bus: &mut [f32], start: usize, open: bool, rng: &mut Rng) {
    let rate = RATE as f32;
    let (seconds, decay) = if open { (0.22, 16.0) } else { (0.05, 70.0) };
    let mut low = 0.0f32;
    for i in 0..(seconds * rate) as usize {
        let t = i as f32 / rate;
        let white = rng.unit() * 2.0 - 1.0;
        low += (white - low) * 0.6;
        bus[(start + i) % LEN] += (white - low) * (-t * decay).exp() * ((seconds - t) / 0.005).min(1.0) * 0.22;
    }
}

#[cfg(test)]
mod tests {
    use super::super::game::STAGES;
    use super::*;

    #[test]
    fn every_stage_has_a_loop_of_whole_bars_that_joins_without_a_click() {
        assert_eq!(LEN * BPM, RATE as usize * 60 * BARS * 4, "the loop point falls on a sample");
        for stage in STAGES {
            let pcm = render(stage);
            assert_eq!(pcm.len(), LEN, "{stage:?}");
            let peak = pcm.iter().map(|s| s.unsigned_abs()).max().unwrap_or(0);
            assert!((20_000..i16::MAX as u16).contains(&peak), "{stage:?} peaks at {peak}");
            // The step across the loop point is no larger than the steps either side of it.
            let step = |a: usize, b: usize| (pcm[a] as i32 - pcm[b] as i32).abs();
            let near = (1..64).map(|i| step(i, i - 1).max(step(LEN - i, LEN - i - 1))).max().unwrap_or(0);
            assert!(step(0, LEN - 1) <= near.max(64) * 2, "{stage:?} clicks at the loop point");
            for bar in 0..BARS {
                let loud = pcm[at(bar * BAR)..at((bar + 1) * BAR)].iter().any(|s| s.unsigned_abs() > 4000);
                assert!(loud, "{stage:?} bar {bar} is silent");
            }
        }
    }

    #[test]
    fn the_pulse_strikes_on_each_of_the_hearts_kicks_and_fades_before_the_next() {
        let rate = RATE as f32;
        for bar in [0, 7, 15] {
            for &k in HEART.kick {
                let s = at(bar * BAR + k) as f32 / rate;
                assert!(pulse(s + 0.002) > 0.95 && pulse(s + 0.4) < 0.05, "bar {bar} step {k}");
            }
        }
        assert!((0..2000).all(|i| (0.0..=1.0).contains(&pulse(i as f32 * 0.013))));
    }

    #[test]
    fn the_songs_differ() {
        let (a, b, c) = (render(Stage::Vessel), render(Stage::Heart), render(Stage::Brain));
        assert!(a != b && b != c && a != c);
    }

    /// Writes each loop to `RUN_SONG_DIR` as WAV, to be heard: `--ignored wav`.
    #[test]
    #[ignore]
    fn the_songs_as_wav() {
        let dir = std::env::var("RUN_SONG_DIR").expect("RUN_SONG_DIR names where the songs go");
        for stage in STAGES {
            let pcm = render(stage);
            let bytes = pcm.len() as u32 * 2;
            let mut wav = Vec::with_capacity(44 + bytes as usize);
            wav.extend(b"RIFF");
            wav.extend((36 + bytes).to_le_bytes());
            wav.extend(b"WAVEfmt ");
            wav.extend(16u32.to_le_bytes());
            wav.extend(1u16.to_le_bytes());
            wav.extend(1u16.to_le_bytes());
            wav.extend(RATE.to_le_bytes());
            wav.extend((RATE * 2).to_le_bytes());
            wav.extend(2u16.to_le_bytes());
            wav.extend(16u16.to_le_bytes());
            wav.extend(b"data");
            wav.extend(bytes.to_le_bytes());
            wav.extend(pcm.iter().flat_map(|s| s.to_le_bytes()));
            let name = format!("{stage:?}").to_lowercase();
            std::fs::write(format!("{dir}/{name}.wav"), wav).expect("the song is written");
        }
    }
}
