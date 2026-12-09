//! The runner's sound effects, synthesised rather than sampled: mono 16-bit PCM.

use super::game::Rng;
use super::RunEvent;
use std::f32::consts::PI;

pub const RATE: u32 = 44_100;
const ATTACK_S: f32 = 0.004;
const RELEASE_S: f32 = 0.01;

#[derive(Clone, Copy)]
enum Wave {
    Sine,
    Square,
    Saw,
    Noise,
}

/// One voice: a glide from `f0` to `f1` Hz under a fast attack and an exponential decay.
struct Voice {
    wave: Wave,
    f0: f32,
    f1: f32,
    seconds: f32,
    gain: f32,
    decay: f32,
    delay: f32,
}

fn v(wave: Wave, f0: f32, f1: f32, seconds: f32, gain: f32, decay: f32, delay: f32) -> Voice {
    Voice { wave, f0, f1, seconds, gain, decay, delay }
}

/// The effect for `e` as samples at [`RATE`].
pub fn render(e: RunEvent) -> Vec<i16> {
    use Wave::*;
    match e {
        RunEvent::Count => mix(&[v(Square, 440.0, 440.0, 0.11, 0.35, 22.0, 0.0), v(Sine, 880.0, 880.0, 0.11, 0.3, 22.0, 0.0)]),
        RunEvent::Go => mix(&[v(Square, 880.0, 880.0, 0.32, 0.35, 8.0, 0.0), v(Sine, 1320.0, 1320.0, 0.32, 0.3, 8.0, 0.0)]),
        RunEvent::Lane => mix(&[v(Noise, 2600.0, 700.0, 0.09, 0.4, 26.0, 0.0), v(Sine, 520.0, 760.0, 0.07, 0.25, 30.0, 0.0)]),
        RunEvent::Bump => mix(&[v(Square, 130.0, 95.0, 0.09, 0.45, 28.0, 0.0)]),
        RunEvent::Jump => mix(&[v(Sine, 280.0, 920.0, 0.2, 0.5, 9.0, 0.0), v(Saw, 140.0, 460.0, 0.2, 0.15, 12.0, 0.0)]),
        RunEvent::Land => mix(&[v(Sine, 150.0, 55.0, 0.14, 0.8, 20.0, 0.0), v(Noise, 900.0, 300.0, 0.08, 0.3, 40.0, 0.0)]),
        RunEvent::Slide => mix(&[v(Noise, 3200.0, 500.0, 0.42, 0.5, 6.0, 0.0), v(Saw, 220.0, 90.0, 0.3, 0.15, 9.0, 0.0)]),
        RunEvent::Pickup => mix(&[v(Square, 988.0, 988.0, 0.07, 0.3, 18.0, 0.0), v(Square, 1319.0, 1319.0, 0.16, 0.3, 14.0, 0.06)]),
        RunEvent::Crash => mix(&[
            v(Noise, 5000.0, 200.0, 0.75, 0.8, 5.0, 0.0),
            v(Saw, 240.0, 38.0, 0.75, 0.45, 4.0, 0.0),
            v(Sine, 90.0, 40.0, 0.5, 0.6, 6.0, 0.0),
        ]),
        RunEvent::Milestone => mix(&[
            v(Square, 659.0, 659.0, 0.1, 0.28, 14.0, 0.0),
            v(Square, 880.0, 880.0, 0.1, 0.28, 14.0, 0.09),
            v(Square, 1319.0, 1319.0, 0.3, 0.3, 8.0, 0.18),
        ]),
    }
}

fn mix(voices: &[Voice]) -> Vec<i16> {
    let rate = RATE as f32;
    let end = voices.iter().map(|v| v.delay + v.seconds).fold(0.0, f32::max);
    let mut sum = vec![0.0f32; (end * rate) as usize + 1];
    let mut rng = Rng::new(1);
    for voice in voices {
        let len = (voice.seconds * rate) as usize;
        let from = (voice.delay * rate) as usize;
        let (mut phase, mut low) = (0.0f32, 0.0f32);
        for i in 0..len.min(sum.len() - from) {
            let f = voice.f0 * (voice.f1 / voice.f0).powf(i as f32 / len as f32);
            phase = (phase + f / rate).fract();
            let raw = match voice.wave {
                Wave::Sine => (2.0 * PI * phase).sin(),
                Wave::Square => {
                    if phase < 0.5 {
                        1.0
                    } else {
                        -1.0
                    }
                }
                Wave::Saw => 2.0 * phase - 1.0,
                Wave::Noise => {
                    // White noise through a one-pole low-pass whose corner follows the glide.
                    low += (rng.unit() * 2.0 - 1.0 - low) * (1.0 - (-2.0 * PI * f / rate).exp());
                    low * 1.6
                }
            };
            let t = i as f32 / rate;
            let env = (t / ATTACK_S).min(1.0) * (-voice.decay * t).exp() * ((len - i) as f32 / (RELEASE_S * rate)).min(1.0);
            sum[from + i] += raw * env * voice.gain;
        }
    }
    sum.iter().map(|s| (s.clamp(-1.0, 1.0) * i16::MAX as f32) as i16).collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn every_event_has_a_sound_that_starts_and_ends_near_silence() {
        use RunEvent::*;
        for e in [Count, Go, Lane, Bump, Jump, Land, Slide, Pickup, Crash, Milestone] {
            let pcm = render(e);
            assert!(pcm.len() > RATE as usize / 25, "{e:?} is too short");
            assert!(pcm.iter().any(|s| s.unsigned_abs() > 3000), "{e:?} is silent");
            let edge = |s: Option<&i16>| s.map_or(0, |v| v.unsigned_abs());
            assert!(edge(pcm.first()) < 2000 && edge(pcm.last()) < 2000, "{e:?} clicks");
        }
    }
}
