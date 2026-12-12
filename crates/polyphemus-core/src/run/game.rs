//! The endless runner's rules: metres and seconds, fixed ticks, no drawing.

use super::{RunEvent, RunInput, RunPhase};

pub const TICK_S: f32 = 1.0 / 120.0;
const MAX_CATCHUP_S: f32 = 0.1;
/// The panel's own frame cross-fades out over this, before the camera moves.
pub const HANDOFF_S: f32 = 0.35;
pub const INTRO_S: f32 = 2.0;
pub const COUNTS: u32 = 3;
pub const COUNT_S: f32 = 0.5;
pub const RETRY_COUNT_S: f32 = 0.28;
pub const LANE_W: f32 = 1.5;
pub const START_SPEED: f32 = 24.0;
pub const MAX_SPEED: f32 = 60.0;
const ACCEL: f32 = 0.8;
const LANE_RATE: f32 = 20.0;
const GRAVITY: f32 = 55.0;
const JUMP_V: f32 = 12.0;
const DIVE_V: f32 = 20.0;
pub const SLIDE_S: f32 = 0.5;
pub const RETRY_LOCK_S: f32 = 0.6;
/// Far enough that the fallen runner lies clear of a clot.
const RECOIL_M: f32 = 2.4;
pub const PICKUP_SCORE: u32 = 10;
/// A stage's length; passing its end is the milestone.
pub const STAGE_M: f32 = 500.0;
/// One stage's look gives way to the next over this, centred on the boundary.
pub const STAGE_BLEND_M: f32 = 60.0;
/// Feet this high clear a low barrier.
pub const LOW_H: f32 = 0.6;
pub const HIGH_BASE: f32 = 1.05;
pub const HIGH_BAR_H: f32 = 0.5;
pub const WALL_H: f32 = 2.6;
pub const BARRIER_HALF_W: f32 = 0.65;
const HIT_HALF_W: f32 = 0.8;
const BODY_HALF_DEPTH: f32 = 0.25;
const BODY_MID: f32 = 0.9;
pub const PICKUP_Y: f32 = 0.8;
const PICKUP_ARC_Y: f32 = 1.9;
const PICKUP_REACH: f32 = 0.7;
const PICKUP_CHANCE: f32 = 0.7;
const PICKUP_LEAD_M: f32 = 6.0;
const PICKUP_STEP_M: f32 = 5.0;
const FIRST_ROW_M: f32 = 70.0;
const MIN_GAP_M: f32 = 18.0;
const REACT_S: f32 = 0.6;
const AHEAD_M: f32 = 330.0;
const BEHIND_M: f32 = 10.0;
const NEAR_M: f32 = 4.0;

/// Which of a lap's stages `z` metres falls in.
fn lap_slot(z: f32) -> usize {
    (z.max(0.0) / STAGE_M) as usize % STAGES.len()
}

/// The body the run passes through; each game shuffles their order, then laps it.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Stage {
    Vessel,
    Heart,
    Brain,
}

pub const STAGES: [Stage; 3] = [Stage::Vessel, Stage::Heart, Stage::Brain];

impl Stage {
    /// A lane's draw: below `.0` open, then plaque, then a valve, then a clot.
    fn odds(self) -> (f32, f32, f32) {
        match self {
            Stage::Vessel => (0.35, 0.60, 0.80),
            Stage::Heart => (0.30, 0.45, 0.82),
            Stage::Brain => (0.30, 0.45, 0.58),
        }
    }
}

/// `Low` (plaque) is jumped, `High` (a valve) is slid under, `Wall` (a clot) is dodged.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum Barrier {
    Low,
    High,
    Wall,
}

impl Barrier {
    pub fn half_depth(self) -> f32 {
        match self {
            Barrier::Low => 0.2,
            Barrier::High => 0.15,
            Barrier::Wall => 1.0,
        }
    }
}

/// `lane` -1..=1, screen left to right; `z` metres along the track.
#[derive(Debug, Clone, Copy)]
pub struct Obstacle {
    pub z: f32,
    pub lane: i32,
    pub kind: Barrier,
}

#[derive(Debug, Clone, Copy)]
pub struct Pickup {
    pub z: f32,
    pub lane: i32,
    pub y: f32,
    pub taken: bool,
}

/// SplitMix64: small, seedable, and good enough to lay out a track.
pub struct Rng(u64);

impl Rng {
    pub fn new(seed: u64) -> Rng {
        Rng(seed)
    }

    pub fn next(&mut self) -> u64 {
        self.0 = self.0.wrapping_add(0x9E37_79B9_7F4A_7C15);
        let mut z = self.0;
        z = (z ^ (z >> 30)).wrapping_mul(0xBF58_476D_1CE4_E5B9);
        z = (z ^ (z >> 27)).wrapping_mul(0x94D0_49BB_1331_11EB);
        z ^ (z >> 31)
    }

    /// 0 until 1.
    pub fn unit(&mut self) -> f32 {
        (self.next() >> 40) as f32 / (1u64 << 24) as f32
    }

    pub fn below(&mut self, n: usize) -> usize {
        (self.next() % n as u64) as usize
    }
}

pub struct Game {
    /// This game's order for the stages.
    pub order: [Stage; 3],
    pub phase: RunPhase,
    /// Seconds in `phase`.
    pub phase_s: f32,
    pub count: u32,
    pub dist: f32,
    pub speed: f32,
    pub lane: i32,
    /// Sideways position, easing to `lane` × `LANE_W`.
    pub x: f32,
    /// Feet above the ground.
    pub y: f32,
    pub slide_s: f32,
    pub pickups: u32,
    pub obstacles: Vec<Obstacle>,
    pub items: Vec<Pickup>,
    /// Appended as they happen; the reader drains it.
    pub events: Vec<RunEvent>,
    rng: Rng,
    vy: f32,
    slide_queued: bool,
    next_row_z: f32,
    next_milestone: f32,
    acc: f32,
    count_step: f32,
    /// Rows laid this run; the heart spaces them by its parity.
    rows: u32,
    /// The lane the brain's pickups last ran in.
    weave: i32,
}

impl Game {
    pub fn new(seed: u64) -> Game {
        let mut g = Game {
            order: STAGES,
            phase: RunPhase::Intro,
            phase_s: 0.0,
            count: COUNTS,
            dist: 0.0,
            speed: START_SPEED,
            lane: 0,
            x: 0.0,
            y: 0.0,
            slide_s: 0.0,
            pickups: 0,
            obstacles: Vec::new(),
            items: Vec::new(),
            events: Vec::new(),
            rng: Rng::new(seed),
            vy: 0.0,
            slide_queued: false,
            next_row_z: FIRST_ROW_M,
            next_milestone: STAGE_M,
            acc: 0.0,
            count_step: COUNT_S,
            rows: 0,
            weave: 0,
        };
        g.shuffle(None);
        g
    }

    pub fn score(&self) -> u32 {
        self.dist as u32 + self.pickups * PICKUP_SCORE
    }

    pub fn stage(&self) -> Stage {
        self.stage_at(self.dist)
    }

    pub fn stage_at(&self, z: f32) -> Stage {
        self.order[lap_slot(z)]
    }

    /// A new order for the stages; after the first game, never opening on the last one's opener.
    fn shuffle(&mut self, after: Option<Stage>) {
        loop {
            for i in (1..self.order.len()).rev() {
                self.order.swap(i, self.rng.below(i + 1));
            }
            if Some(self.order[0]) != after {
                return;
            }
        }
    }

    /// Each stage's share of the look, summing to 1; two are above 0 only near a boundary.
    pub fn stage_mix(&self) -> [f32; 3] {
        let at = self.dist.max(0.0) / STAGE_M;
        let here = lap_slot(self.dist);
        let into = at.fract().min(1.0 - at.fract()) * STAGE_M;
        let mut mix = [0.0; 3];
        // The first stage has nothing before it to blend from.
        if into >= STAGE_BLEND_M / 2.0 || at < 0.5 {
            mix[self.order[here] as usize] = 1.0;
            return mix;
        }
        let w = 0.5 + into / STAGE_BLEND_M;
        let w = w * w * (3.0 - 2.0 * w);
        let step = if at.fract() < 0.5 { STAGES.len() - 1 } else { 1 };
        mix[self.order[here] as usize] = w;
        mix[self.order[(here + step) % STAGES.len()] as usize] = 1.0 - w;
        mix
    }

    /// Where the view stands along the track: a crash throws the runner back off what it struck.
    pub fn view_dist(&self) -> f32 {
        if self.phase == RunPhase::Crashed { self.dist - RECOIL_M * (1.0 - (-self.phase_s * 6.0).exp()) } else { self.dist }
    }

    pub fn airborne(&self) -> bool {
        self.y > 0.0 || self.vy > 0.0
    }

    /// 0 to 1 over the hand-off from the panel, 1 from then on.
    pub fn handoff(&self) -> f32 {
        if self.phase == RunPhase::Intro { (self.phase_s / HANDOFF_S).min(1.0) } else { 1.0 }
    }

    /// 0 to 1 over the camera's fly-in, which follows the hand-off; 1 from then on.
    pub fn intro(&self) -> f32 {
        if self.phase == RunPhase::Intro { ((self.phase_s - HANDOFF_S) / INTRO_S).clamp(0.0, 1.0) } else { 1.0 }
    }

    /// 0 at the start speed, 1 at the top.
    pub fn pace(&self) -> f32 {
        (self.speed - START_SPEED) / (MAX_SPEED - START_SPEED)
    }

    pub fn input(&mut self, i: RunInput) {
        match self.phase {
            RunPhase::Intro => {}
            RunPhase::Countdown => {
                if i == RunInput::Pause {
                    self.enter(RunPhase::Paused);
                }
            }
            RunPhase::Paused => match i {
                RunInput::Tap => self.countdown(RETRY_COUNT_S),
                RunInput::Restart => self.restart(),
                _ => {}
            },
            RunPhase::Crashed => {
                if i == RunInput::Restart && self.phase_s >= RETRY_LOCK_S {
                    self.restart();
                }
            }
            RunPhase::Running => {
                if i == RunInput::Pause {
                    self.enter(RunPhase::Paused);
                } else {
                    self.act(i);
                }
            }
        }
    }

    fn enter(&mut self, p: RunPhase) {
        self.phase = p;
        self.phase_s = 0.0;
    }

    fn countdown(&mut self, step: f32) {
        self.enter(RunPhase::Countdown);
        self.count_step = step;
        self.count = COUNTS;
        self.events.push(RunEvent::Count);
    }

    fn act(&mut self, i: RunInput) {
        match i {
            RunInput::Left | RunInput::Right => {
                let to = (self.lane + if i == RunInput::Left { -1 } else { 1 }).clamp(-1, 1);
                self.events.push(if to == self.lane { RunEvent::Bump } else { RunEvent::Lane });
                self.lane = to;
            }
            RunInput::Jump => {
                if !self.airborne() {
                    self.vy = JUMP_V;
                    self.slide_s = 0.0;
                    self.events.push(RunEvent::Jump);
                }
            }
            RunInput::Slide => {
                if self.airborne() {
                    self.vy = self.vy.min(-DIVE_V);
                    self.slide_queued = true;
                } else {
                    self.slide_s = SLIDE_S;
                    self.events.push(RunEvent::Slide);
                }
            }
            RunInput::Tap | RunInput::Pause | RunInput::Restart => {}
        }
    }

    fn restart(&mut self) {
        self.reset();
        self.countdown(RETRY_COUNT_S);
    }

    /// Wall-clock `dt`; a stall is capped, never caught up.
    pub fn advance(&mut self, dt: f32) {
        self.phase_s += dt;
        match self.phase {
            RunPhase::Intro => {
                if self.phase_s >= HANDOFF_S + INTRO_S {
                    self.countdown(COUNT_S);
                }
            }
            RunPhase::Countdown => {
                let done = (self.phase_s / self.count_step) as u32;
                if done >= COUNTS {
                    self.enter(RunPhase::Running);
                    self.events.push(RunEvent::Go);
                } else if COUNTS - done != self.count {
                    self.count = COUNTS - done;
                    self.events.push(RunEvent::Count);
                }
            }
            RunPhase::Running => {
                self.acc = (self.acc + dt).min(MAX_CATCHUP_S);
                while self.acc >= TICK_S && self.phase == RunPhase::Running {
                    self.acc -= TICK_S;
                    self.tick();
                }
            }
            // A runner struck in the air still comes down.
            RunPhase::Crashed => {
                if self.y > 0.0 {
                    self.vy -= GRAVITY * dt;
                    self.y = (self.y + self.vy * dt).max(0.0);
                }
            }
            RunPhase::Paused => {}
        }
    }

    fn tick(&mut self) {
        let h = TICK_S;
        self.speed = (self.speed + ACCEL * h).min(MAX_SPEED);
        self.dist += self.speed * h;
        let dx = self.lane as f32 * LANE_W - self.x;
        self.x += dx.clamp(-LANE_RATE * h, LANE_RATE * h);
        if self.airborne() {
            self.vy -= GRAVITY * h;
            self.y += self.vy * h;
            if self.y <= 0.0 {
                self.y = 0.0;
                self.vy = 0.0;
                self.events.push(RunEvent::Land);
                if self.slide_queued {
                    self.slide_s = SLIDE_S;
                    self.events.push(RunEvent::Slide);
                }
                self.slide_queued = false;
            }
        }
        if self.slide_s > 0.0 {
            self.slide_s = (self.slide_s - h).max(0.0);
        }
        if self.dist >= self.next_milestone {
            self.next_milestone += STAGE_M;
            self.events.push(RunEvent::Milestone);
        }
        while self.next_row_z < self.dist + AHEAD_M {
            self.spawn_row();
        }
        let behind = self.dist - BEHIND_M;
        self.obstacles.retain(|o| o.z >= behind);
        self.items.retain(|p| p.z >= behind);
        self.collect();
        if self.hit() {
            self.vy = self.vy.min(0.0);
            self.slide_queued = false;
            self.enter(RunPhase::Crashed);
            self.events.push(RunEvent::Crash);
        }
    }

    fn hit(&self) -> bool {
        for o in &self.obstacles {
            if o.z - self.dist > NEAR_M {
                break;
            }
            if (o.z - self.dist).abs() > o.kind.half_depth() + BODY_HALF_DEPTH {
                continue;
            }
            if (self.x - o.lane as f32 * LANE_W).abs() >= HIT_HALF_W {
                continue;
            }
            let struck = match o.kind {
                Barrier::Low => self.y < LOW_H,
                Barrier::High => self.slide_s <= 0.0,
                Barrier::Wall => true,
            };
            if struck {
                return true;
            }
        }
        false
    }

    fn collect(&mut self) {
        let (x, mid, dist) = (self.x, self.y + BODY_MID, self.dist);
        for p in self.items.iter_mut() {
            if p.z - dist > NEAR_M {
                break;
            }
            if p.taken || (p.z - dist).abs() > PICKUP_REACH {
                continue;
            }
            if (x - p.lane as f32 * LANE_W).abs() > PICKUP_REACH || (mid - p.y).abs() > PICKUP_REACH {
                continue;
            }
            p.taken = true;
            self.pickups += 1;
            self.events.push(RunEvent::Pickup);
        }
    }

    /// One barrier row and its pickups; at least one lane is never a wall.
    fn spawn_row(&mut self) {
        let z = self.next_row_z;
        let stage = self.stage_at(z);
        let (open, low, high) = stage.odds();
        let mut kinds: [Option<Barrier>; 3] = [None; 3];
        for k in kinds.iter_mut() {
            let r = self.rng.unit();
            *k = if r < open {
                None
            } else if r < low {
                Some(Barrier::Low)
            } else if r < high {
                Some(Barrier::High)
            } else {
                Some(Barrier::Wall)
            };
        }
        if kinds.iter().all(|k| *k == Some(Barrier::Wall)) {
            kinds[self.rng.below(3)] = None;
        }
        for (l, k) in kinds.iter().enumerate() {
            if let Some(kind) = *k {
                self.obstacles.push(Obstacle { z, lane: l as i32 - 1, kind });
            }
        }
        let spread = self.rng.unit();
        let gap = MIN_GAP_M.max(self.speed * REACT_S)
            * match stage {
                // Lub-dub: a close pair of rows, then a rest.
                Stage::Heart if self.rows % 2 == 0 => 1.0,
                Stage::Heart => 1.9 + spread * 0.3,
                _ => 1.0 + spread * 0.5,
            };
        self.rows += 1;
        if self.rng.unit() < PICKUP_CHANCE {
            let open: Vec<usize> = (0..3).filter(|&l| kinds[l] != Some(Barrier::Wall)).collect();
            let mut l = open[self.rng.below(open.len())];
            // The brain's trail crosses a lane each row where it can.
            if stage == Stage::Brain {
                if let Some(&o) = open.iter().find(|&&o| o as i32 - 1 != self.weave) {
                    l = o;
                }
            }
            let lane = l as i32 - 1;
            self.weave = lane;
            if kinds[l] == Some(Barrier::Low) {
                self.items.push(Pickup { z, lane, y: PICKUP_ARC_Y, taken: false });
            }
            let mut pz = z + PICKUP_LEAD_M;
            while pz <= z + gap - PICKUP_LEAD_M && pz <= z + PICKUP_LEAD_M + PICKUP_STEP_M * 4.0 {
                self.items.push(Pickup { z: pz, lane, y: PICKUP_Y, taken: false });
                pz += PICKUP_STEP_M;
            }
        }
        self.next_row_z = z + gap;
    }

    fn reset(&mut self) {
        self.dist = 0.0;
        self.speed = START_SPEED;
        self.lane = 0;
        self.x = 0.0;
        self.y = 0.0;
        self.vy = 0.0;
        self.slide_s = 0.0;
        self.slide_queued = false;
        self.pickups = 0;
        self.acc = 0.0;
        self.next_row_z = FIRST_ROW_M;
        self.next_milestone = STAGE_M;
        self.rows = 0;
        self.weave = 0;
        self.shuffle(Some(self.order[0]));
        self.obstacles.clear();
        self.items.clear();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const FRAME: f32 = 1.0 / 60.0;

    /// Past the hand-off, the fly-in and the countdown.
    fn started(seed: u64) -> Game {
        let mut g = Game::new(seed);
        while g.phase != RunPhase::Running {
            g.advance(FRAME);
        }
        g.events.clear();
        g
    }

    fn run(g: &mut Game, seconds: f32) {
        for _ in 0..(seconds / FRAME) as usize {
            g.advance(FRAME);
        }
    }

    /// Runs to `lead` metres short of `z`.
    fn run_to(g: &mut Game, z: f32, lead: f32) {
        while g.dist < z - lead && g.phase == RunPhase::Running {
            g.advance(FRAME);
        }
    }

    fn with(kind: Barrier, ahead: f32) -> Game {
        let mut g = started(1);
        g.obstacles.push(Obstacle { z: g.dist + ahead, lane: 0, kind });
        g
    }

    #[test]
    fn the_fly_in_counts_down_into_the_run_without_a_touch() {
        let mut g = Game::new(1);
        g.input(RunInput::Tap);
        run(&mut g, HANDOFF_S * 0.5);
        assert_eq!(g.phase, RunPhase::Intro);
        assert!(g.handoff() < 1.0 && g.intro() == 0.0);
        run(&mut g, HANDOFF_S * 0.5 + INTRO_S * 0.5);
        assert!(g.handoff() == 1.0 && (g.intro() - 0.5).abs() < 0.05);
        run(&mut g, INTRO_S * 0.5 + 0.1);
        assert_eq!(g.phase, RunPhase::Countdown);
        assert_eq!((g.count, g.dist), (COUNTS, 0.0));
        run(&mut g, COUNT_S * COUNTS as f32 + 0.1);
        assert_eq!(g.phase, RunPhase::Running);
        assert_eq!(g.events.iter().filter(|e| **e == RunEvent::Count).count(), COUNTS as usize);
        assert_eq!(g.events.iter().filter(|e| **e == RunEvent::Go).count(), 1);
        assert!(g.dist > 0.0);
    }

    #[test]
    fn a_pause_holds_it_still_and_a_tap_counts_back_in() {
        let mut g = started(1);
        run(&mut g, 0.5);
        let at = g.dist;
        g.input(RunInput::Pause);
        run(&mut g, 0.5);
        assert_eq!((g.phase, g.dist), (RunPhase::Paused, at));
        g.input(RunInput::Slide);
        assert_eq!(g.phase, RunPhase::Paused);
        g.input(RunInput::Tap);
        assert_eq!(g.phase, RunPhase::Countdown);
        run(&mut g, RETRY_COUNT_S * COUNTS as f32 + 0.2);
        assert_eq!(g.phase, RunPhase::Running);
        assert!(g.dist > at);
    }

    #[test]
    fn the_lanes_stop_at_the_outer_two() {
        let mut g = started(1);
        for _ in 0..3 {
            g.input(RunInput::Left);
        }
        assert_eq!(g.lane, -1);
        assert_eq!(g.events, vec![RunEvent::Lane, RunEvent::Bump, RunEvent::Bump]);
        for _ in 0..5 {
            g.input(RunInput::Right);
        }
        assert_eq!(g.lane, 1);
        run(&mut g, 0.5);
        assert!((g.x - LANE_W).abs() < 1e-3);
    }

    #[test]
    fn a_low_barrier_is_jumped_and_crashes_a_runner_who_does_not() {
        let mut hit = with(Barrier::Low, 14.0);
        run(&mut hit, 1.0);
        assert_eq!(hit.phase, RunPhase::Crashed);
        assert_eq!(hit.events.last(), Some(&RunEvent::Crash));

        let mut clear = with(Barrier::Low, 14.0);
        let z = clear.obstacles[0].z;
        let lead = clear.speed * 0.2;
        run_to(&mut clear, z, lead);
        clear.input(RunInput::Jump);
        run(&mut clear, 0.8);
        assert_eq!(clear.phase, RunPhase::Running);
        assert_eq!(clear.events, vec![RunEvent::Jump, RunEvent::Land]);
    }

    #[test]
    fn a_high_barrier_is_slid_under_and_a_jump_does_not_clear_it() {
        let mut jumped = with(Barrier::High, 14.0);
        let z = jumped.obstacles[0].z;
        let lead = jumped.speed * 0.2;
        run_to(&mut jumped, z, lead);
        jumped.input(RunInput::Jump);
        run(&mut jumped, 0.8);
        assert_eq!(jumped.phase, RunPhase::Crashed);

        let mut slid = with(Barrier::High, 14.0);
        run_to(&mut slid, z, lead);
        slid.input(RunInput::Slide);
        run(&mut slid, 0.8);
        assert_eq!(slid.phase, RunPhase::Running);
    }

    #[test]
    fn a_wall_is_dodged_by_changing_lane() {
        let mut g = with(Barrier::Wall, 20.0);
        g.input(RunInput::Right);
        run(&mut g, 1.5);
        assert_eq!(g.phase, RunPhase::Running);
        let mut straight = with(Barrier::Wall, 20.0);
        run(&mut straight, 1.5);
        assert_eq!(straight.phase, RunPhase::Crashed);
    }

    #[test]
    fn a_slide_asked_for_in_the_air_dives_and_starts_on_landing() {
        let mut g = started(1);
        g.input(RunInput::Jump);
        run(&mut g, 0.12);
        assert!(g.airborne());
        g.input(RunInput::Slide);
        run(&mut g, 0.2);
        assert!(!g.airborne() && g.slide_s > 0.0);
        assert_eq!(g.events, vec![RunEvent::Jump, RunEvent::Land, RunEvent::Slide]);
    }

    #[test]
    fn a_pickup_in_the_lane_scores_and_a_retry_starts_from_nothing() {
        let mut g = started(1);
        let at = g.dist;
        g.items.push(Pickup { z: at + 5.0, lane: 0, y: PICKUP_Y, taken: false });
        g.items.push(Pickup { z: at + 6.0, lane: 1, y: PICKUP_Y, taken: false });
        g.obstacles.push(Obstacle { z: at + 10.0, lane: 0, kind: Barrier::Wall });
        run_to(&mut g, at + 20.0, 0.0);
        assert_eq!((g.phase, g.pickups), (RunPhase::Crashed, 1));
        assert_eq!(g.score(), g.dist as u32 + PICKUP_SCORE);
        g.input(RunInput::Restart);
        assert_eq!(g.phase, RunPhase::Crashed, "a restart right after the crash is ignored");
        g.advance(RETRY_LOCK_S);
        g.input(RunInput::Tap);
        assert_eq!(g.phase, RunPhase::Crashed, "the menu restarts, a stray tap does not");
        g.input(RunInput::Restart);
        assert_eq!((g.phase, g.score()), (RunPhase::Countdown, 0));
        assert!(g.obstacles.is_empty());
    }

    #[test]
    fn a_runner_struck_in_the_air_falls_to_the_ground() {
        let mut g = with(Barrier::Wall, 14.0);
        let z = g.obstacles[0].z;
        let lead = g.speed * 0.12;
        run_to(&mut g, z, lead);
        g.input(RunInput::Jump);
        run_to(&mut g, z + 5.0, 0.0);
        assert_eq!(g.phase, RunPhase::Crashed);
        assert!(g.y > 0.3, "struck mid-jump at {}", g.y);
        let at = g.dist;
        run(&mut g, 1.0);
        assert_eq!((g.y, g.dist), (0.0, at));
        assert!(!g.airborne());
    }

    #[test]
    fn a_restart_from_the_pause_menu_starts_from_nothing() {
        let mut g = started(1);
        run(&mut g, 1.0);
        g.input(RunInput::Pause);
        g.input(RunInput::Left);
        assert_eq!(g.phase, RunPhase::Paused, "a swipe does not leave the menu");
        g.input(RunInput::Restart);
        assert_eq!((g.phase, g.dist), (RunPhase::Countdown, 0.0));
    }

    #[test]
    fn the_stages_follow_in_order_and_blend_only_at_their_boundaries() {
        let mut g = started(1);
        g.order = STAGES;
        assert_eq!((g.stage(), g.stage_mix()), (Stage::Vessel, [1.0, 0.0, 0.0]));
        g.dist = STAGE_M - 1.0;
        let m = g.stage_mix();
        assert!(m[0] > 0.5 && m[1] > 0.4 && m[2] == 0.0);
        g.dist = STAGE_M * 1.5;
        assert_eq!((g.stage(), g.stage_mix()), (Stage::Heart, [0.0, 1.0, 0.0]));
        g.dist = STAGE_M * 3.0 + 1.0;
        let m = g.stage_mix();
        assert!(g.stage() == Stage::Vessel && m[0] > 0.5 && m[2] > 0.4);
        for k in 0..3000 {
            g.dist = k as f32 * 1.7;
            let m = g.stage_mix();
            assert!((m.iter().sum::<f32>() - 1.0).abs() < 1e-5 && m.iter().all(|w| (0.0..=1.0).contains(w)));
        }
        g.order = [Stage::Brain, Stage::Vessel, Stage::Heart];
        g.dist = STAGE_M - 1.0;
        let m = g.stage_mix();
        assert!(g.stage() == Stage::Brain && m[2] > 0.5 && m[0] > 0.4 && m[1] == 0.0);
    }

    #[test]
    fn every_game_shuffles_the_stages_and_a_retry_opens_on_another() {
        let mut openers = [0; 3];
        for seed in 1..=60u64 {
            let mut g = started(seed);
            let mut sorted = g.order.map(|s| s as usize);
            sorted.sort_unstable();
            assert_eq!(sorted, [0, 1, 2]);
            openers[g.order[0] as usize] += 1;
            for _ in 0..8 {
                let was = g.order[0];
                g.input(RunInput::Pause);
                g.input(RunInput::Restart);
                assert_ne!(g.order[0], was);
                while g.phase != RunPhase::Running {
                    g.advance(FRAME);
                }
            }
        }
        assert!(openers.iter().all(|n| *n >= 8), "{openers:?}");
    }

    #[test]
    fn the_heart_beats_in_pairs_and_the_brain_is_mostly_clots() {
        let mut g = started(3);
        g.order = STAGES;
        g.speed = MAX_SPEED;
        g.obstacles.clear();
        g.next_row_z = STAGE_M + 1.0;
        while g.next_row_z < STAGE_M * 40.0 {
            g.spawn_row();
        }
        let mut rows: Vec<f32> = g.obstacles.iter().map(|o| o.z).collect();
        rows.dedup();
        let in_heart = |w: &&[f32]| g.stage_at(w[0]) == Stage::Heart && g.stage_at(w[1]) == Stage::Heart;
        let gaps: Vec<f32> = rows.windows(2).filter(in_heart).map(|w| w[1] - w[0]).collect();
        let fair = MAX_SPEED * REACT_S;
        assert!(gaps.iter().all(|d| *d >= fair - 1e-3), "no gap is under the reaction distance");
        assert!(gaps.iter().filter(|d| **d < fair * 1.2).count() > gaps.len() / 3);
        assert!(gaps.iter().filter(|d| **d > fair * 1.8).count() > gaps.len() / 3);
        let share = |stage: Stage, kind: Barrier| {
            let all: Vec<_> = g.obstacles.iter().filter(|o| g.stage_at(o.z) == stage).collect();
            all.iter().filter(|o| o.kind == kind).count() as f32 / all.len() as f32
        };
        assert!(share(Stage::Heart, Barrier::High) > 0.45 && share(Stage::Brain, Barrier::Wall) > 0.5);
        assert!(share(Stage::Vessel, Barrier::High) < 0.4 && share(Stage::Vessel, Barrier::Wall) < 0.4);
    }

    /// Reads the next row and takes its nearest lane that is not a wall.
    fn bot(g: &mut Game) {
        let Some(z) = g.obstacles.iter().find(|o| o.z > g.dist - 1.5).map(|o| o.z) else { return };
        let kind = |lane: i32| g.obstacles.iter().find(|o| o.z == z && o.lane == lane).map(|o| o.kind);
        let target = (-1..=1)
            .filter(|&l| kind(l) != Some(Barrier::Wall))
            .min_by_key(|&l| (l - g.lane).abs())
            .expect("a row leaves a lane open");
        let at = kind(target);
        let ahead = z - g.dist;
        if target < g.lane {
            g.input(RunInput::Left);
        }
        if target > g.lane {
            g.input(RunInput::Right);
        }
        match at {
            Some(Barrier::Low) if !g.airborne() && ahead < g.speed * 0.2 => g.input(RunInput::Jump),
            Some(Barrier::High) if g.slide_s <= 0.0 && ahead < g.speed * 0.25 => g.input(RunInput::Slide),
            _ => {}
        }
    }

    #[test]
    fn every_row_can_be_passed_up_to_top_speed() {
        for seed in 1..=6u64 {
            let mut g = started(seed);
            let mut rows = 0;
            let mut last_z = -1.0;
            while g.speed < MAX_SPEED && g.phase == RunPhase::Running {
                bot(&mut g);
                g.advance(FRAME);
                if let Some(z) = g.obstacles.last().map(|o| o.z) {
                    if z != last_z {
                        last_z = z;
                        rows += 1;
                        let walls = g.obstacles.iter().filter(|o| o.z == z && o.kind == Barrier::Wall).count();
                        assert!(walls < 3);
                    }
                }
            }
            assert_eq!(g.phase, RunPhase::Running, "seed {seed} at {} m", g.dist);
            assert!(rows > 50);
            assert!(g.events.iter().filter(|e| **e == RunEvent::Milestone).count() >= 2);
        }
    }
}
