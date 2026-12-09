//! The roadside, a pure function of the slot index, and the camera that flies in behind the runner.

use super::game::{Game, MAX_SPEED, START_SPEED};
use super::math::ease;
use super::RunPhase;
use std::f32::consts::PI;

pub const BUILDING_PITCH_M: f32 = 16.0;
pub const PALM_PITCH_M: f32 = 11.0;
pub const ARCH_PITCH_M: f32 = 90.0;
pub const PALM_X_M: f32 = 4.3;
pub const ARCH_HALF_W_M: f32 = 3.4;
pub const ARCH_H_M: f32 = 6.5;
/// Floats per palm vertex: xyz, then 0 on the trunk rising to 1 at a frond's tip.
pub const PALM_STRIDE: usize = 4;
const PALM_H: f32 = 55.0;
const FRONDS: usize = 9;
const FROND_LEN: f32 = 24.0;

/// 0 until 1, the same for the same `i` and `salt`.
pub fn hash(i: i32, salt: i32) -> f32 {
    let mut h = (i.wrapping_mul(374_761_393).wrapping_add(salt.wrapping_mul(668_265_263))) as u32;
    h = (h ^ (h >> 13)).wrapping_mul(1_274_126_177);
    h ^= h >> 16;
    (h & 0xFF_FFFF) as f32 / 16_777_216.0
}

/// A tower beside the track, in metres; `seed` picks its lit windows.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Block {
    pub x: f32,
    pub z: f32,
    pub half_w: f32,
    pub h: f32,
    pub half_d: f32,
    pub seed: f32,
}

/// `side` is -1 or 1; `row` 0 lines the track, 1 is the skyline behind it.
pub fn building(slot: i32, side: i32, row: i32) -> Option<Block> {
    // The start stays open: the camera swings through it from wherever the panel left it.
    if row == 0 && (-1..=1).contains(&slot) {
        return None;
    }
    let k = slot.wrapping_mul(4) + (side + 1) + row;
    let tall = hash(k, 3);
    let z = slot as f32 * BUILDING_PITCH_M + (hash(k, 5) - 0.5) * 4.0;
    let seed = hash(k, 6) * 97.0;
    let s = side as f32;
    Some(if row == 0 {
        Block {
            x: s * (12.0 + 5.0 * hash(k, 1)),
            z,
            half_w: 3.0 + 2.5 * hash(k, 2),
            h: 7.0 + 24.0 * tall * tall,
            half_d: 4.5 + 2.0 * hash(k, 4),
            seed,
        }
    } else {
        Block { x: s * (31.0 + 12.0 * hash(k, 1)), z, half_w: 5.0 + 4.0 * hash(k, 2), h: 26.0 + 48.0 * tall, half_d: 6.0, seed }
    })
}

/// A palm's size (0.8 to 1.3) and turn (rad); some slots stand empty, as does the start.
pub fn palm(slot: i32, side: i32) -> Option<(f32, f32)> {
    let k = slot.wrapping_mul(2) + (side + 1) / 2;
    if (-1..=1).contains(&slot) || hash(k, 11) >= 0.8 {
        return None;
    }
    Some((0.8 + 0.5 * hash(k, 12), 2.0 * PI * hash(k, 13)))
}

/// One palm as triangles in decimetres, its foot at the origin.
pub fn palm_mesh() -> Vec<f32> {
    let mut out = Vec::new();
    let rings = 8;
    let ring = |i: usize, corner: usize| -> [f32; 4] {
        let t = i as f32 / (rings - 1) as f32;
        let r = 1.7 - 0.8 * t;
        let a = (corner % 4) as f32 * PI / 2.0 + PI / 4.0;
        [9.0 * t * t + a.cos() * r, PALM_H * t, a.sin() * r, 0.0]
    };
    for i in 0..rings - 1 {
        for c in 0..4 {
            let (a, b, d, e) = (ring(i, c), ring(i, c + 1), ring(i + 1, c), ring(i + 1, c + 1));
            for p in [a, b, e, a, e, d] {
                out.extend_from_slice(&p);
            }
        }
    }
    let segs = 6;
    for f in 0..FRONDS {
        let a = f as f32 * 2.0 * PI / FRONDS as f32;
        let lift = if f % 2 == 0 { 0.55 } else { 0.2 };
        let at = |s: usize, edge: f32| -> [f32; 4] {
            let t = s as f32 / segs as f32;
            let along = FROND_LEN * t;
            let half = 3.4 * (PI * (0.08 + 0.92 * t)).sin() * edge;
            let y = PALM_H + FROND_LEN * (lift * t - 0.95 * t * t);
            [9.0 + a.cos() * along - a.sin() * half, y, a.sin() * along + a.cos() * half, 0.35 + 0.65 * t]
        };
        for s in 0..segs {
            let (p0, p1, p2, p3) = (at(s, -1.0), at(s, 1.0), at(s + 1, -1.0), at(s + 1, 1.0));
            for p in [p0, p1, p3, p0, p3, p2] {
                out.extend_from_slice(&p);
            }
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
const CRASH_PULL: f32 = 12.0;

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
        let r = self.from_r + (CHASE_R - self.from_r) * s - self.pull * CRASH_PULL - self.pace * PACE_PULL;
        let f = self.from;
        self.eye = [
            self.x * s + a.sin() * r + self.shake * (self.t * 61.0).sin(),
            f.eye[1] + (CHASE_Y - f.eye[1]) * s - self.pace * PACE_DROP + self.shake * (self.t * 47.0).cos(),
            a.cos() * r,
        ];
        // The aim leaves the body late, or the swing would carry it out of a portrait frame.
        self.look = [self.x * s, f.look_y + (LOOK_Y - f.look_y) * s, LOOK_Z * s.powi(6)];
        self.fov_deg = f.fov_deg + (CHASE_FOV - f.fov_deg) * s + self.pace * PACE_FOV;
    }
}

#[cfg(test)]
mod tests {
    use super::super::game::{HANDOFF_S, LANE_W, WALL_H};
    use super::*;

    #[test]
    fn the_roadside_is_fixed_per_slot_and_stays_clear_of_the_lanes() {
        let edge = LANE_W * 1.5;
        for slot in -50..500 {
            for side in [-1, 1] {
                for row in 0..2 {
                    let Some(a) = building(slot, side, row) else {
                        assert!(row == 0 && slot.abs() <= 1);
                        continue;
                    };
                    assert_eq!(Some(a), building(slot, side, row));
                    assert!(a.x.abs() - a.half_w > PALM_X_M);
                    assert!(a.x * side as f32 > 0.0);
                }
            }
        }
        assert!(palm(0, 1).is_none() && (2..40).any(|s| palm(s, 1).is_some()));
        assert!(PALM_X_M > edge + 1.0 && ARCH_HALF_W_M > edge && ARCH_H_M > WALL_H);
        let mesh = palm_mesh();
        assert_eq!(mesh.len() % (PALM_STRIDE * 3), 0);
        assert!(mesh.iter().all(|v| v.is_finite()));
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
