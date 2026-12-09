//! The runner's pose per frame: baked clips cross-faded by what the game is doing.

use super::body::{mix_into, rest_pose, Anim, Clip};
use super::game::{Game, LANE_W, SLIDE_S};
use super::math::{ease, quat_mul, smooth};
use super::RunPhase;

const RUN_RATE: f32 = 1.05;
const RUN_RATE_GAIN: f32 = 0.45;
/// The jump clip opens on a crouch; play starts at the take-off.
const JUMP_FROM_S: f32 = 0.17;
const JUMP_RATE: f32 = 1.8;
/// The drop into the slide, taken from past its wind-up and played fast.
const DROP_FROM_S: f32 = 0.1;
const DROP_RATE: f32 = 2.6;
const RISE_RATE: f32 = 2.2;
const DEATH_FROM_S: f32 = 0.2;
const DEATH_RATE: f32 = 1.4;
/// The share of the fly-in over which the panel's pose gives way to the idle clip.
const REST_FRAC: f32 = 0.35;

pub struct Pose {
    /// Laid out as [`rest_pose`] describes.
    pub out: Vec<f32>,
    idle: Clip,
    sprint: Clip,
    jump: Clip,
    drop: Clip,
    slide: Clip,
    rise: Clip,
    death: Clip,
    scratch: Vec<f32>,
    /// The pose the panel was showing when the game began.
    start: Vec<f32>,
    idle_t: f32,
    run_t: f32,
    jump_t: f32,
    slide_t: f32,
    rise_t: f32,
    run: f32,
    air: f32,
    low: f32,
    fall: f32,
    lean: f32,
    was_air: bool,
    was_sliding: bool,
}

impl Pose {
    pub fn new(anim: &mut Anim, bones: usize, start: Vec<f32>) -> Result<Pose, String> {
        if start.len() != 3 + bones * 4 {
            return Err("the starting pose does not fit the skeleton".into());
        }
        Ok(Pose {
            out: rest_pose(bones),
            idle: anim.take("idle")?,
            sprint: anim.take("sprint")?,
            jump: anim.take("jump")?,
            drop: anim.take("slide_start")?,
            slide: anim.take("slide")?,
            rise: anim.take("slide_exit")?,
            death: anim.take("death")?,
            scratch: rest_pose(bones),
            start,
            idle_t: 0.0,
            run_t: 0.0,
            jump_t: 0.0,
            slide_t: 0.0,
            rise_t: 0.0,
            run: 0.0,
            air: 0.0,
            low: 0.0,
            fall: 0.0,
            lean: 0.0,
            was_air: false,
            was_sliding: false,
        })
    }

    pub fn step(&mut self, dt: f32, g: &Game) {
        let running = g.phase == RunPhase::Running;
        let crashed = g.phase == RunPhase::Crashed;
        let sliding = g.slide_s > 0.0;
        self.idle_t += dt;
        if running {
            self.run_t += dt * (RUN_RATE + RUN_RATE_GAIN * g.pace());
        }
        if g.airborne() && !self.was_air {
            self.jump_t = JUMP_FROM_S;
        }
        if g.airborne() && running {
            self.jump_t += dt * JUMP_RATE;
        }
        self.was_air = g.airborne();
        if sliding {
            self.slide_t = SLIDE_S - g.slide_s;
            self.rise_t = 0.0;
        } else if self.was_sliding || self.rise_t > 0.0 {
            self.rise_t += dt * RISE_RATE;
        }
        self.was_sliding = sliding;

        let moving = running || g.phase == RunPhase::Paused;
        self.run = ease(self.run, if moving { 1.0 } else { 0.0 }, 6.0, dt);
        self.air = ease(self.air, if g.airborne() { 1.0 } else { 0.0 }, 16.0, dt);
        self.low = ease(self.low, if sliding { 1.0 } else { 0.0 }, if sliding { 22.0 } else { 9.0 }, dt);
        self.fall = ease(self.fall, if crashed { 1.0 } else { 0.0 }, 12.0, dt);
        let off = ((g.lane as f32 * LANE_W - g.x) / LANE_W).clamp(-1.0, 1.0);
        self.lean = ease(self.lean, if running { off } else { 0.0 }, 16.0, dt);

        self.idle.sample(self.idle_t, &mut self.out);
        blend(&self.sprint, self.run_t, self.run, &mut self.out, &mut self.scratch);
        blend(&self.jump, self.jump_t, self.air, &mut self.out, &mut self.scratch);
        if self.low > 0.001 {
            let drop_t = DROP_FROM_S + self.slide_t * DROP_RATE;
            if !sliding {
                self.rise.sample(self.rise_t, &mut self.scratch);
            } else if drop_t < self.drop.seconds() {
                self.drop.sample(drop_t, &mut self.scratch);
            } else {
                self.slide.sample(self.slide_t, &mut self.scratch);
            }
            mix_into(&mut self.out, &self.scratch, self.low);
        }
        let death_t = DEATH_FROM_S + g.phase_s * DEATH_RATE;
        blend(&self.death, death_t, self.fall, &mut self.out, &mut self.scratch);
        let rest = 1.0 - smooth(g.intro() / REST_FRAC);
        if rest > 0.0 {
            mix_into(&mut self.out, &self.start, rest);
        }
        self.lean_root();
    }

    /// Banks and turns the whole body into a lane change; screen right is -x.
    fn lean_root(&mut self) {
        let (sr, cr) = (0.1 * self.lean).sin_cos();
        let (sy, cy) = (-0.125 * self.lean).sin_cos();
        // Ry · Rz, applied outside the root's own rotation.
        let l = [sy * sr, sy * cr, cy * sr, cy * cr];
        let q = quat_mul(l, [self.out[3], self.out[4], self.out[5], self.out[6]]);
        self.out[3..7].copy_from_slice(&q);
    }
}

fn blend(clip: &Clip, t: f32, w: f32, out: &mut [f32], scratch: &mut [f32]) {
    if w < 0.001 {
        return;
    }
    clip.sample(t, scratch);
    mix_into(out, scratch, w);
}
