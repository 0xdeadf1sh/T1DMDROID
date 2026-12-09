//! Sparks and speed streaks in the runner's frame: decimetres, the runner at z 0.

use super::game::Rng;
use std::f32::consts::PI;

/// Floats per vertex: head xyz, tail xyz, how far along (0 head, 1 tail), signed half-width, rgba.
pub const STRIDE: usize = 12;
/// Past this the ground has carried a particle behind the camera.
const BEHIND: f32 = -38.0;
const CORNERS: [[f32; 2]; 6] = [[0.0, -1.0], [0.0, 1.0], [1.0, 1.0], [0.0, -1.0], [1.0, 1.0], [1.0, -1.0]];

#[derive(Clone, Copy)]
struct Particle {
    pos: [f32; 3],
    vel: [f32; 3],
    rgb: [f32; 3],
    life: f32,
    span: f32,
    alpha: f32,
    width: f32,
    tail: f32,
    gravity: f32,
    anchored: bool,
}

/// How a spark looks and falls; `tail_s` stretches it back along its motion.
#[derive(Clone, Copy)]
pub struct Look {
    pub rgb: [f32; 3],
    pub alpha: f32,
    pub seconds: f32,
    pub width: f32,
    pub tail_s: f32,
    pub gravity: f32,
    /// Left behind with the ground instead of travelling with the runner.
    pub anchored: bool,
}

pub struct Particles {
    cap: usize,
    live: Vec<Particle>,
    rng: Rng,
}

impl Particles {
    pub fn new(cap: usize) -> Particles {
        Particles { cap, live: Vec::with_capacity(cap), rng: Rng::new(7) }
    }

    #[cfg(test)]
    pub fn count(&self) -> usize {
        self.live.len()
    }

    pub fn clear(&mut self) {
        self.live.clear();
    }

    pub fn random(&mut self) -> f32 {
        self.rng.unit()
    }

    pub fn emit(&mut self, pos: [f32; 3], vel: [f32; 3], look: Look) {
        if self.live.len() == self.cap {
            return;
        }
        self.live.push(Particle {
            pos,
            vel,
            rgb: look.rgb,
            life: look.seconds,
            span: look.seconds,
            alpha: look.alpha,
            width: look.width,
            tail: look.tail_s,
            gravity: look.gravity,
            anchored: look.anchored,
        });
    }

    /// `n` sparks thrown out from `pos` at up to `speed`, biased upwards by `up`.
    pub fn burst(&mut self, pos: [f32; 3], n: usize, speed: f32, up: f32, look: Look) {
        for _ in 0..n {
            let az = self.rng.unit() * 2.0 * PI;
            let el = (self.rng.unit() - 0.5) * PI;
            let s = speed * (0.35 + 0.65 * self.rng.unit());
            let vel = [az.cos() * el.cos() * s, el.sin() * s + up, az.sin() * el.cos() * s];
            let seconds = look.seconds * (0.5 + 0.5 * self.rng.unit());
            self.emit(pos, vel, Look { seconds, ..look });
        }
    }

    /// `scroll`: how fast the ground runs towards -z (dm/s).
    pub fn step(&mut self, dt: f32, scroll: f32) {
        self.live.retain_mut(|p| {
            p.life -= dt;
            p.vel[1] -= p.gravity * dt;
            p.pos[0] += p.vel[0] * dt;
            p.pos[1] += p.vel[1] * dt;
            p.pos[2] += (p.vel[2] - if p.anchored { scroll } else { 0.0 }) * dt;
            if p.pos[1] < 0.0 && p.gravity > 0.0 {
                p.pos[1] = 0.0;
                p.vel[1] *= -0.4;
            }
            p.life > 0.0 && p.pos[2] >= BEHIND
        });
    }

    /// Six vertices per particle appended to `out`, which is cleared first.
    pub fn fill(&self, out: &mut Vec<f32>, scroll: f32) {
        out.clear();
        for p in &self.live {
            let v = [p.vel[0], p.vel[1], p.vel[2] - if p.anchored { scroll } else { 0.0 }];
            let a = p.alpha * (p.life / p.span).max(0.0).sqrt();
            for c in CORNERS {
                out.extend_from_slice(&p.pos);
                out.extend_from_slice(&[p.pos[0] - v[0] * p.tail, p.pos[1] - v[1] * p.tail, p.pos[2] - v[2] * p.tail]);
                out.extend_from_slice(&[c[0], c[1] * p.width, p.rgb[0], p.rgb[1], p.rgb[2], a]);
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn particles_age_out_are_left_behind_and_never_exceed_the_pool() {
        let look = Look { rgb: [1.0; 3], alpha: 1.0, seconds: 0.5, width: 0.4, tail_s: 0.05, gravity: 100.0, anchored: false };
        let mut p = Particles::new(32);
        p.burst([0.0, 5.0, 0.0], 100, 50.0, 10.0, look);
        assert_eq!(p.count(), 32);
        let mut out = Vec::new();
        p.fill(&mut out, 0.0);
        assert_eq!(out.len(), 32 * 6 * STRIDE);
        assert!(out.iter().all(|v| v.is_finite()));
        for _ in 0..60 {
            p.step(1.0 / 60.0, 0.0);
        }
        assert_eq!(p.count(), 0);
        p.emit([0.0, 5.0, 100.0], [0.0; 3], Look { seconds: 10.0, gravity: 0.0, anchored: true, ..look });
        for _ in 0..30 {
            p.step(1.0 / 60.0, 400.0);
        }
        assert_eq!(p.count(), 0, "the ground carried it past the camera");
    }
}
