//! The vessel the run passes through, a pure function of the slot index, and the chase camera.

use super::game::{Game, Stage, MAX_SPEED, START_SPEED};
use super::math::ease;
use super::RunPhase;
use std::f32::consts::PI;

pub const DRIFTER_PITCH_M: f32 = 5.0;
pub const ARCH_PITCH_M: f32 = 90.0;
pub const ARCH_HALF_W_M: f32 = 3.4;
pub const ARCH_H_M: f32 = 6.5;
/// The vessel's bore and the height of its axis above the track.
pub const TUNNEL_R_M: f32 = 11.5;
pub const TUNNEL_Y_M: f32 = 3.8;
/// Floats per prop vertex: xyz, then how strongly it glows.
pub const PROP_STRIDE: usize = 4;
const BEAT_S: f32 = 0.83;

/// 0 until 1, the same for the same `i` and `salt`.
pub fn hash(i: i32, salt: i32) -> f32 {
    let mut h = (i.wrapping_mul(374_761_393).wrapping_add(salt.wrapping_mul(668_265_263))) as u32;
    h = (h ^ (h >> 13)).wrapping_mul(1_274_126_177);
    h ^= h >> 16;
    (h & 0xFF_FFFF) as f32 / 16_777_216.0
}

/// The heartbeat at `t` seconds, 0 to 1: a strong stroke, then a weaker one.
pub fn beat(t: f32) -> f32 {
    let p = t.rem_euclid(BEAT_S) / BEAT_S;
    let stroke = |at: f32, gain: f32| if p < at { 0.0 } else { gain * (-(p - at) * 14.0).exp() };
    (stroke(0.0, 1.0) + stroke(0.28, 0.6)).min(1.0)
}

/// Something adrift in the stream, in metres; `seed` sets how it turns.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Drifter {
    pub x: f32,
    pub y: f32,
    pub z: f32,
    pub size: f32,
    pub seed: f32,
    pub stage: Stage,
}

/// `side` is -1 or 1; `row` 0 or 1. Some slots stand empty, as does the start.
pub fn drifter(slot: i32, side: i32, row: i32) -> Option<Drifter> {
    let k = slot.wrapping_mul(4) + (side + 1) + row;
    if (-2..=2).contains(&slot) || hash(k, 11) >= 0.7 {
        return None;
    }
    // From just under the vessel's axis on one side, up over the top.
    let a = -0.35 + hash(k, 1) * (PI / 2.0 + 0.3);
    let r = TUNNEL_R_M * (0.52 + 0.36 * hash(k, 2));
    let (x, y) = (r * a.cos(), TUNNEL_Y_M + r * a.sin());
    // Clear of the lanes and their arches, or well above them.
    if y < 0.9 || (x < ARCH_HALF_W_M + 0.9 && y < ARCH_H_M + 1.2) {
        return None;
    }
    let z = (slot as f32 + hash(k, 3)) * DRIFTER_PITCH_M;
    Some(Drifter { x: side as f32 * x, y, z, size: 0.55 + 0.6 * hash(k, 4), seed: hash(k, 5) * 40.0, stage: Stage::at(z) })
}

fn tri(out: &mut Vec<f32>, p: [[f32; 4]; 3]) {
    for v in p {
        out.extend_from_slice(&v);
    }
}

/// A red cell: a disc of radius 1, dished on both faces, its rim glowing.
pub fn cell_mesh() -> Vec<f32> {
    let (sectors, rings) = (12, 4);
    let at = |ring: usize, sector: usize, face: f32| -> [f32; 4] {
        let r = ring as f32 / rings as f32;
        let a = sector as f32 * 2.0 * PI / sectors as f32;
        let half = (0.1 + 0.24 * r * r) * (1.0 - r.powi(8)).max(0.0).sqrt();
        [a.cos() * r, face * half, a.sin() * r, r * r]
    };
    let mut out = Vec::new();
    for face in [-1.0, 1.0] {
        for s in 0..sectors {
            for ring in 0..rings {
                let (a, b, c, d) = (at(ring, s, face), at(ring, s + 1, face), at(ring + 1, s, face), at(ring + 1, s + 1, face));
                if ring > 0 {
                    tri(&mut out, [a, b, d]);
                }
                tri(&mut out, [a, d, c]);
            }
        }
    }
    out
}

/// A neuron: a body of radius 0.45 and dendrites reaching to 1, glowing towards their tips.
pub fn neuron_mesh() -> Vec<f32> {
    let b = 0.45;
    let axes = [[1.0, 0.0, 0.0], [0.0, 1.0, 0.0], [0.0, 0.0, 1.0]];
    let mut out = Vec::new();
    for sx in [-1.0f32, 1.0] {
        for sy in [-1.0f32, 1.0] {
            for sz in [-1.0f32, 1.0] {
                tri(&mut out, [[sx * b, 0.0, 0.0, 0.0], [0.0, sy * b, 0.0, 0.0], [0.0, 0.0, sz * b, 0.0]]);
            }
        }
    }
    for (i, dir) in [[0.9, 0.4, 0.2], [-0.7, 0.6, 0.3], [0.1, -0.9, 0.4], [-0.2, 0.3, -0.95], [0.5, -0.3, -0.8]].iter().enumerate() {
        let l = (dir[0] * dir[0] + dir[1] * dir[1] + dir[2] * dir[2] as f32).sqrt();
        let d = [dir[0] / l, dir[1] / l, dir[2] / l];
        // Two thin blades crossed along the dendrite, so it reads from any side.
        for side in [axes[i % 3], axes[(i + 1) % 3]] {
            let w = 0.07;
            let foot = |s: f32| [d[0] * 0.3 + side[0] * w * s, d[1] * 0.3 + side[1] * w * s, d[2] * 0.3 + side[2] * w * s, 0.15];
            tri(&mut out, [foot(-1.0), foot(1.0), [d[0], d[1], d[2], 1.0]]);
        }
    }
    out
}

/// Glucose: a six-sided ring of radius 1 standing in the xy plane.
pub fn hex_mesh() -> Vec<f32> {
    let (inner, half) = (0.62, 0.2);
    let at = |i: usize, r: f32, z: f32| -> [f32; 4] {
        let a = i as f32 * PI / 3.0 + PI / 6.0;
        [a.cos() * r, a.sin() * r, z, 1.0 - 0.6 * (r - inner) / (1.0 - inner)]
    };
    let mut out = Vec::new();
    let mut quad = |a: [f32; 4], b: [f32; 4], c: [f32; 4], d: [f32; 4]| {
        tri(&mut out, [a, b, c]);
        tri(&mut out, [a, c, d]);
    };
    for i in 0..6 {
        for z in [-half, half] {
            quad(at(i, inner, z), at(i, 1.0, z), at(i + 1, 1.0, z), at(i + 1, inner, z));
        }
        for r in [inner, 1.0] {
            quad(at(i, r, -half), at(i + 1, r, -half), at(i + 1, r, half), at(i, r, half));
        }
    }
    out
}

const CHASE_FOV: f32 = 60.0;
const CHASE_R: f32 = 52.0;
const CHASE_Y: f32 = 31.0;
const LOOK_Y: f32 = 13.0;
const LOOK_Z: f32 = 70.0;
const FOLLOW: f32 = 0.65;
const PACE_FOV: f32 = 24.0;
const PACE_DROP: f32 = 5.0;
const PACE_PULL: f32 = 8.0;
const CRASH_BACK: f32 = 14.0;
const CRASH_RISE: f32 = 16.0;
const CRASH_AIM: f32 = 6.0;

/// Where the panel's camera stood when the game began; decimetres, feet at y 0.
#[derive(Debug, Clone, Copy)]
pub struct PanelView {
    pub eye: [f32; 3],
    pub look_y: f32,
    pub fov_deg: f32,
}

/// The view: it opens on the panel's own framing and swings round behind the runner.
pub struct Camera {
    pub eye: [f32; 3],
    pub look: [f32; 3],
    pub fov_deg: f32,
    /// 0 on the panel's framing, 1 once the world is in view.
    pub reveal: f32,
    from: PanelView,
    from_yaw: f32,
    from_r: f32,
    x: f32,
    pace: f32,
    pull: f32,
    shake: f32,
    t: f32,
}

impl Camera {
    pub fn new(from: PanelView) -> Camera {
        let yaw = from.eye[0].atan2(from.eye[2]);
        let r = from.eye[0].hypot(from.eye[2]);
        Camera {
            eye: from.eye,
            look: [0.0, from.look_y, 0.0],
            fov_deg: from.fov_deg,
            reveal: 0.0,
            from,
            from_yaw: yaw,
            from_r: r,
            x: 0.0,
            pace: 0.0,
            pull: 0.0,
            shake: 0.0,
            t: 0.0,
        }
    }

    /// Shakes the view; `amount` in decimetres.
    pub fn kick(&mut self, amount: f32) {
        self.shake = self.shake.max(amount);
    }

    pub fn step(&mut self, dt: f32, g: &Game) {
        self.t += dt;
        let fast = (g.speed - START_SPEED) / (MAX_SPEED - START_SPEED);
        let moving = matches!(g.phase, RunPhase::Running | RunPhase::Paused);
        self.x = ease(self.x, -g.x * 10.0 * FOLLOW, 12.0, dt);
        self.pace = ease(self.pace, if moving { 0.25 + 0.75 * fast } else { 0.0 }, 2.5, dt);
        self.pull = ease(self.pull, if g.phase == RunPhase::Crashed { 1.0 } else { 0.0 }, 3.0, dt);
        self.shake *= (-dt * 9.0).exp();
        let u = g.intro();
        let s = u * u * u * (u * (u * 6.0 - 15.0) + 10.0);
        self.reveal = ((u - 0.12) / 0.6).clamp(0.0, 1.0);
        // Behind the runner is ±π; take whichever is nearer the panel's angle.
        let behind = if self.from_yaw >= 0.0 { PI } else { -PI };
        let a = self.from_yaw + (behind - self.from_yaw) * s;
        // A crash backs the view off and up, and brings its aim down onto the fallen runner.
        let r = self.from_r + (CHASE_R - self.from_r) * s + self.pull * CRASH_BACK - self.pace * PACE_PULL;
        let f = self.from;
        let rise = self.pull * CRASH_RISE - self.pace * PACE_DROP;
        self.eye = [
            self.x * s + a.sin() * r + self.shake * (self.t * 61.0).sin(),
            f.eye[1] + (CHASE_Y - f.eye[1]) * s + rise + self.shake * (self.t * 47.0).cos(),
            a.cos() * r,
        ];
        // The aim leaves the body late, or the swing would carry it out of a portrait frame.
        let ahead = LOOK_Z * s.powi(6) * (1.0 - self.pull) - CRASH_AIM * self.pull;
        self.look = [self.x * s, f.look_y + (LOOK_Y - f.look_y) * s * (1.0 - 0.6 * self.pull), ahead];
        self.fov_deg = f.fov_deg + (CHASE_FOV - f.fov_deg) * s + self.pace * PACE_FOV;
    }
}

#[cfg(test)]
mod tests {
    use super::super::game::{HANDOFF_S, LANE_W, STAGE_M, WALL_H};
    use super::*;

    #[test]
    fn the_stream_is_fixed_per_slot_inside_the_vessel_and_clear_of_the_lanes() {
        let mut seen = [0; 3];
        for slot in -50..700 {
            for side in [-1, 1] {
                for row in 0..2 {
                    let Some(d) = drifter(slot, side, row) else { continue };
                    assert_eq!(Some(d), drifter(slot, side, row));
                    assert!(d.x * side as f32 > 0.0 && d.y - d.size * 0.5 > 0.0);
                    assert!(d.x.hypot(d.y - TUNNEL_Y_M) + d.size < TUNNEL_R_M, "inside the wall");
                    assert!(d.x.abs() - d.size > LANE_W * 1.5 || d.y - d.size > WALL_H, "clear of the lanes");
                    assert_eq!(d.stage, Stage::at(d.z));
                    seen[d.stage as usize] += 1;
                }
            }
        }
        assert!(drifter(0, 1, 0).is_none() && seen.iter().all(|n| *n > 100), "{seen:?}");
        assert!(TUNNEL_R_M.powi(2) - TUNNEL_Y_M.powi(2) > (ARCH_HALF_W_M + 1.0).powi(2), "the arches fit the floor");
        assert!(ARCH_HALF_W_M > LANE_W * 1.5 && ARCH_H_M > WALL_H && STAGE_M > ARCH_PITCH_M);
        for mesh in [cell_mesh(), neuron_mesh(), hex_mesh()] {
            assert!(!mesh.is_empty() && mesh.len() % (PROP_STRIDE * 3) == 0);
            assert!(mesh.chunks_exact(PROP_STRIDE).all(|v| v[..3].iter().all(|c| c.abs() <= 1.0 + 1e-4) && (0.0..=1.0).contains(&v[3])));
        }
    }

    #[test]
    fn the_beat_strikes_twice_a_cycle_and_stays_in_range() {
        let v: Vec<f32> = (0..500).map(|i| beat(i as f32 * 0.01)).collect();
        assert!(v.iter().all(|b| (0.0..=1.0).contains(b)));
        assert!(beat(0.001) > 0.9 && beat(BEAT_S * 0.27) < 0.1 && beat(BEAT_S * 0.29) > 0.5 && beat(BEAT_S * 0.95) < 0.1);
    }

    #[test]
    fn the_camera_holds_the_panels_view_then_ends_behind_the_runner() {
        for eye in [[20.0, 14.0, 30.0], [-70.0, 40.0, -10.0], [0.0, 9.5, 37.4]] {
            let from = PanelView { eye, look_y: 9.5, fov_deg: 35.0 };
            let mut g = Game::new(1);
            let mut cam = Camera::new(from);
            while g.phase_s < HANDOFF_S {
                cam.step(1.0 / 60.0, &g);
                for k in 0..3 {
                    assert!((cam.eye[k] - eye[k]).abs() < 1e-3, "the hand-off moved the camera");
                }
                assert_eq!((cam.reveal, cam.fov_deg), (0.0, 35.0));
                g.advance(1.0 / 60.0);
            }
            while g.phase == RunPhase::Intro {
                g.advance(1.0 / 60.0);
                cam.step(1.0 / 60.0, &g);
            }
            assert!(cam.eye[2] < -40.0 && cam.eye[0].abs() < 0.5);
            assert!(cam.reveal == 1.0 && cam.look[2] > 50.0);
        }
    }
}
