//! The twin's endless runner: rules, poses, scenery, sound and GLES drawing behind one object.

mod body;
mod draw;
mod game;
mod gl;
mod math;
mod particles;
mod pose;
mod scene;
mod shaders;
#[cfg(all(test, feature = "host-gl"))]
mod shots;
mod song;
mod synth;

use crate::CoreError;
use body::{rest_pose, Anim, Body, Skin};
use game::Game;
use particles::{Look, Particles};
use scene::{Camera, PanelView};
use std::cell::Cell;
use std::ffi::CString;
use std::sync::{Arc, Mutex};
use std::time::Instant;

/// The scene is in decimetres, like the body; the rules are in metres.
const DM: f32 = 10.0;
const SPARKS: usize = 420;
const VEIL_S: f32 = 0.4;
/// The vessel's turn about its axis at the start speed; it doubles by the top speed.
const SPIN_RAD_S: f32 = 0.16;
/// How fast a stretch of the level's roll runs at the start speed; twice it at the top.
const ROLL_RAD_S: f32 = 0.55;

/// `Intro` is the hand-off from the panel and the camera's fly-in; `Countdown` precedes every run.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum RunPhase {
    Intro,
    Countdown,
    Running,
    Paused,
    Crashed,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum RunInput {
    Left,
    Right,
    Jump,
    Slide,
    Tap,
    Pause,
    /// From a menu: the run begins again from nothing.
    Restart,
}

/// What the screen answers with sound and haptics; `Bump` is a lane change refused.
#[derive(Debug, Clone, Copy, PartialEq, Eq, uniffi::Enum)]
pub enum RunEvent {
    Count,
    Go,
    Lane,
    Bump,
    Jump,
    Land,
    Slide,
    Pickup,
    Crash,
    Milestone,
}

/// Everything the panel hands over when a run begins; colours are rgb, lengths decimetres.
#[derive(Debug, Clone, uniffi::Record)]
pub struct RunSpec {
    /// The `twin_body.bin` and `twin_anim.bin` assets.
    pub body: Vec<u8>,
    pub anim: Vec<u8>,
    pub seed: u64,
    /// The panel's own shaders, so its body and backdrop are drawn by the same source.
    pub fullscreen_vs: String,
    pub backdrop_fs: String,
    pub body_vs: String,
    pub body_fs: String,
    /// Morph weights, then the pose the panel shows: pitch, yaw, roll per bone and a root shift.
    pub weights: Vec<f32>,
    pub pose_euler: Vec<f32>,
    pub pose_shift: Vec<f32>,
    /// The panel's camera in its own frame, and the clock its body shader runs on.
    pub eye: Vec<f32>,
    pub look_y: f32,
    pub fov_deg: f32,
    pub time_s: f32,
    pub bg: Vec<f32>,
    pub primary: Vec<f32>,
    pub secondary: Vec<f32>,
    pub accent: Vec<f32>,
    pub width: u32,
    pub height: u32,
}

/// `panel` above 0: the panel must draw its own frame first; this one cross-fades over it.
#[derive(Debug, Clone, PartialEq, uniffi::Record)]
pub struct RunFrame {
    pub phase: RunPhase,
    pub score: u32,
    pub pickups: u32,
    /// The countdown's number while `phase` is `Countdown`.
    pub count: u32,
    /// 0 the vessel, 1 the heart, 2 the brain.
    pub stage: u32,
    pub panel: f32,
    pub events: Vec<RunEvent>,
}

/// Mono 16-bit little-endian PCM.
#[derive(Debug, Clone, PartialEq, Eq, uniffi::Record)]
pub struct RunSound {
    pub rate: u32,
    pub pcm: Vec<u8>,
}

/// The synthesised effect for `event`.
#[uniffi::export]
pub fn run_sound(event: RunEvent) -> RunSound {
    let pcm = synth::render(event).iter().flat_map(|s| s.to_le_bytes()).collect();
    RunSound { rate: synth::RATE, pcm }
}

/// The loop that plays through `stage`, numbered as [`RunFrame::stage`].
#[uniffi::export]
pub fn run_song(stage: u32) -> Result<RunSound, CoreError> {
    let stage = game::STAGES.get(stage as usize).ok_or_else(|| decode(format!("no stage {stage}")))?;
    let pcm = song::render(*stage).iter().flat_map(|s| s.to_le_bytes()).collect();
    Ok(RunSound { rate: synth::RATE, pcm })
}

/// What the last frame cost; times are CPU-side, so the GPU's own work is not in them.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, uniffi::Record)]
pub struct RunStats {
    pub draws: u32,
    pub triangles: u32,
    pub instances: u32,
    pub sparks: u32,
    pub step_us: u32,
    pub draw_us: u32,
}

struct Palette {
    bg: [f32; 3],
    primary: [f32; 3],
    secondary: [f32; 3],
    accent: [f32; 3],
}

/// The panel's shaders, NUL-terminated for GL.
struct Shared {
    fullscreen_vs: CString,
    backdrop_fs: CString,
    body_vs: CString,
    body_fs: CString,
}

struct World {
    body: Body,
    skin: Skin,
    pose: pose::Pose,
    game: Game,
    camera: Camera,
    sparks: Particles,
    colors: Palette,
    shared: Shared,
    /// The morphed rest body and its bone pivots.
    rest: Vec<f32>,
    pivots: Vec<f32>,
    posed: Vec<f32>,
    /// Three vertices per triangle, as the body shader's barycentric edges need.
    expanded: Vec<f32>,
    /// The cell, neuron and glucose meshes, and this frame's instances of each.
    meshes: [Vec<f32>; 3],
    props: [Vec<f32>; 3],
    instances: Vec<f32>,
    /// Box instances before sorting, and each group's z with its span in that list.
    box_scratch: Vec<f32>,
    box_order: Vec<(f32, usize, usize)>,
    streaks: Vec<f32>,
    floor_y: f32,
    hip: f32,
    body_x: f32,
    flash: f32,
    veil: f32,
    streak_due: f32,
    dust_due: f32,
    /// How far the vessel has turned about its axis (rad); it turns only while the run does.
    spin: f32,
    /// The whole level's roll about the track (rad), and what draws it.
    roll: f32,
    sway: scene::Roll,
    /// The distance last frame; a smaller one now is a restart.
    was_dist: f32,
    t: f32,
    time0: f32,
    aspect: f32,
    /// True while the panel still draws beneath this frame.
    overlay: bool,
    /// Where the listener is in the song (s); negative while none plays.
    song_s: f32,
    /// A `Cell`, so the passes that only read the world can still count what they draw.
    stats: Cell<RunStats>,
    gl: Option<draw::Gl>,
}

fn rgb(v: &[f32], what: &str) -> Result<[f32; 3], CoreError> {
    match v {
        [r, g, b] if r.is_finite() && g.is_finite() && b.is_finite() => Ok([*r, *g, *b]),
        _ => Err(CoreError::Decode { reason: format!("{what} is not three finite floats") }),
    }
}

fn decode(reason: String) -> CoreError {
    CoreError::Decode { reason }
}

fn shader(src: String) -> Result<CString, CoreError> {
    CString::new(src).map_err(|_| decode("a shader holds a NUL".into()))
}

impl World {
    fn new(spec: RunSpec) -> Result<World, CoreError> {
        let body = Body::parse(&spec.body).map_err(decode)?;
        let mut anim = Anim::parse(&spec.anim).map_err(decode)?;
        if anim.bone_names != body.bone_names {
            return Err(decode("the clips were baked for another skeleton".into()));
        }
        let nb = body.bones();
        if spec.weights.len() != body.morphs.len() || spec.pose_euler.len() != nb * 3 || spec.pose_shift.len() != 3 {
            return Err(decode("the panel's shape or pose does not fit the body".into()));
        }
        let all = spec.weights.iter().chain(&spec.pose_euler).chain(&spec.pose_shift);
        if !all.chain([&spec.look_y, &spec.fov_deg, &spec.time_s]).all(|v| v.is_finite()) {
            return Err(decode("the panel's hand-over is not finite".into()));
        }
        let eye = rgb(&spec.eye, "the camera")?;
        let mut rest = vec![0.0; body.neutral.len()];
        let mut pivots = vec![0.0; nb * 3];
        body.shape(&spec.weights, &mut rest, &mut pivots);
        let floor_y = rest.iter().skip(1).step_by(3).copied().fold(f32::MAX, f32::min);
        let hip = (pivots[1] - floor_y).max(1e-3);
        let mut start = rest_pose(nb);
        for k in 0..3 {
            start[k] = spec.pose_shift[k] / hip;
        }
        for b in 0..nb {
            let e = &spec.pose_euler[b * 3..b * 3 + 3];
            start[3 + b * 4..7 + b * 4].copy_from_slice(&math::euler_to_quat(e[0], e[1], e[2]));
        }
        let from = PanelView { eye: [eye[0], eye[1] - floor_y, eye[2]], look_y: spec.look_y - floor_y, fov_deg: spec.fov_deg };
        let tris = body.indices.len() / 3;
        Ok(World {
            skin: Skin::new(nb),
            pose: pose::Pose::new(&mut anim, nb, start).map_err(decode)?,
            game: Game::new(spec.seed),
            camera: Camera::new(from),
            sparks: Particles::new(SPARKS),
            colors: Palette {
                bg: rgb(&spec.bg, "the background")?,
                primary: rgb(&spec.primary, "the primary colour")?,
                secondary: rgb(&spec.secondary, "the secondary colour")?,
                accent: rgb(&spec.accent, "the accent colour")?,
            },
            shared: Shared {
                fullscreen_vs: shader(spec.fullscreen_vs)?,
                backdrop_fs: shader(spec.backdrop_fs)?,
                body_vs: shader(spec.body_vs)?,
                body_fs: shader(spec.body_fs)?,
            },
            posed: vec![0.0; rest.len()],
            expanded: vec![0.0; tris * 9],
            rest,
            pivots,
            meshes: [scene::cell_mesh(), scene::neuron_mesh(), scene::hex_mesh()],
            props: Default::default(),
            instances: Vec::new(),
            box_scratch: Vec::new(),
            box_order: Vec::new(),
            streaks: Vec::new(),
            floor_y,
            hip,
            body_x: 0.0,
            flash: 0.0,
            veil: 0.0,
            streak_due: 0.0,
            dust_due: 0.0,
            spin: 0.0,
            roll: 0.0,
            sway: scene::Roll::new(spec.seed ^ 0x5EED_0F_A_7117),
            was_dist: 0.0,
            t: 0.0,
            time0: spec.time_s,
            aspect: spec.width.max(1) as f32 / spec.height.max(1) as f32,
            overlay: true,
            song_s: -1.0,
            stats: Cell::default(),
            gl: None,
            body,
        })
    }

    /// Advances everything by `dt` seconds; drawing is separate, so a host can test this.
    fn step(&mut self, dt: f32) -> RunFrame {
        self.t += dt;
        self.game.advance(dt);
        self.body_x = -self.game.x * DM;
        let events = std::mem::take(&mut self.game.events);
        for e in &events {
            self.react(*e);
        }
        if self.game.dist < self.was_dist {
            self.veil = 1.0;
            self.sparks.clear();
            self.sway.reset();
        }
        self.was_dist = self.game.dist;
        // A crash rights the level by the shorter way round; a pause holds it as it is.
        self.roll = if self.game.phase == RunPhase::Crashed {
            let upright = (self.roll / std::f32::consts::TAU).round() * std::f32::consts::TAU;
            math::ease(self.roll, upright, 5.0, dt)
        } else {
            self.sway.angle()
        };
        if self.game.phase == RunPhase::Running {
            self.sway.step(dt * ROLL_RAD_S * (1.0 + self.game.pace()));
            self.spin = (self.spin + dt * SPIN_RAD_S * (1.0 + self.game.pace())) % (2.0 * std::f32::consts::PI);
        }
        self.pose.step(dt, &self.game);
        self.pose_body();
        self.camera.step(dt, &self.game);
        let scroll = self.scroll();
        self.emit(dt);
        self.sparks.step(dt, scroll);
        self.flash *= (-dt * 7.0).exp();
        self.veil = (self.veil - dt / VEIL_S).max(0.0);
        RunFrame {
            phase: self.game.phase,
            score: self.game.score(),
            pickups: self.game.pickups,
            count: self.game.count,
            stage: self.game.stage() as u32,
            panel: 1.0 - self.game.handoff(),
            events,
        }
    }

    /// How fast the ground runs under the runner (dm/s).
    fn scroll(&self) -> f32 {
        if self.game.phase == RunPhase::Running { self.game.speed * DM } else { 0.0 }
    }

    /// Skins the pose and stands it on the track, lifted by the jump.
    fn pose_body(&mut self) {
        self.skin.pose(&self.body, &self.pivots, &self.pose.out, self.hip);
        let lo = self.skin.apply(&self.body, &self.rest, &mut self.posed);
        let mut dy = self.game.y * DM - self.floor_y;
        // A slide or a fall must not sink into the track; the fly-in keeps the panel's stance.
        if self.game.phase != RunPhase::Intro {
            dy = dy.max(-lo);
        }
        for (n, &i) in self.body.indices.iter().enumerate() {
            let v = i as usize * 3;
            self.expanded[n * 3] = self.posed[v] + self.body_x;
            self.expanded[n * 3 + 1] = self.posed[v + 1] + dy;
            self.expanded[n * 3 + 2] = self.posed[v + 2];
        }
    }

    fn spark(&self, rgb: [f32; 3], seconds: f32, width: f32, gravity: f32, anchored: bool) -> Look {
        Look { rgb, alpha: 1.0, seconds, width, tail_s: 0.05, gravity, anchored }
    }

    /// The particles, shake and flash an event sets off.
    fn react(&mut self, e: RunEvent) {
        let (x, feet) = (self.body_x, self.game.y * DM);
        let (c1, c2, c3) = (self.colors.primary, self.colors.secondary, self.colors.accent);
        match e {
            RunEvent::Jump => self.sparks.burst([x, 0.5, 0.0], 12, 40.0, 10.0, self.spark(c1, 0.35, 0.4, 120.0, true)),
            RunEvent::Land => {
                self.sparks.burst([x, 0.5, 0.0], 18, 60.0, 15.0, self.spark(c2, 0.4, 0.45, 160.0, true));
                self.camera.kick(1.2);
            }
            RunEvent::Lane => self.sparks.burst([x, feet + 8.0, 0.0], 8, 30.0, 0.0, self.spark(c1, 0.25, 0.35, 0.0, true)),
            RunEvent::Bump => self.camera.kick(0.8),
            RunEvent::Pickup => self.sparks.burst([x, feet + 9.0, 3.0], 14, 70.0, 35.0, self.spark(c3, 0.45, 0.5, 150.0, false)),
            RunEvent::Go => self.sparks.burst([x, 0.5, 0.0], 30, 80.0, 20.0, self.spark(c3, 0.5, 0.5, 120.0, false)),
            RunEvent::Milestone => {
                self.flash = 0.3;
                self.sparks.burst([x, feet + 10.0, 0.0], 40, 110.0, 40.0, self.spark(c3, 0.7, 0.5, 120.0, false));
            }
            RunEvent::Crash => {
                self.flash = 0.8;
                self.camera.kick(7.0);
                self.sparks.burst([x, feet + 9.0, 2.0], 50, 130.0, 50.0, self.spark(c1, 0.9, 0.6, 260.0, false));
                self.sparks.burst([x, feet + 9.0, 2.0], 40, 90.0, 60.0, self.spark(c2, 1.1, 0.5, 260.0, false));
            }
            RunEvent::Count | RunEvent::Slide => {}
        }
    }

    /// The steady sources: speed streaks beside the track, foot dust, slide sparks.
    fn emit(&mut self, dt: f32) {
        if self.game.phase != RunPhase::Running {
            return;
        }
        let pace = self.game.pace();
        self.streak_due += dt * (24.0 + 130.0 * pace);
        while self.streak_due >= 1.0 {
            self.streak_due -= 1.0;
            let side = if self.sparks.random() < 0.5 { -1.0 } else { 1.0 };
            let pos = [side * (26.0 + 60.0 * self.sparks.random()), 2.0 + 65.0 * self.sparks.random(), 900.0 + 500.0 * self.sparks.random()];
            let rgb = if self.sparks.random() < 0.5 { self.colors.primary } else { self.colors.secondary };
            let look = Look { rgb, alpha: 0.25 + 0.5 * pace, seconds: 4.0, width: 0.45, tail_s: 0.04 + 0.03 * pace, gravity: 0.0, anchored: true };
            self.sparks.emit(pos, [0.0; 3], look);
        }
        if self.game.airborne() {
            return;
        }
        let sliding = self.game.slide_s > 0.0;
        self.dust_due += dt * if sliding { 110.0 } else { 30.0 };
        while self.dust_due >= 1.0 {
            self.dust_due -= 1.0;
            let vx = (self.sparks.random() - 0.5) * if sliding { 70.0 } else { 30.0 };
            let vy = 10.0 + self.sparks.random() * if sliding { 55.0 } else { 25.0 };
            let pos = [self.body_x + (self.sparks.random() - 0.5) * 3.0, 0.3, if sliding { 4.0 } else { 0.0 }];
            let rgb = if sliding { self.colors.accent } else { self.colors.secondary };
            let seconds = if sliding { 0.35 } else { 0.22 };
            self.sparks.emit(pos, [vx, vy, 0.0], Look { rgb, alpha: 0.85, seconds, width: 0.35, tail_s: 0.03, gravity: 150.0, anchored: true });
        }
    }
}

/// `Arc`-shared: `frame` runs on the GL thread, `input` on the UI thread.
#[derive(uniffi::Object)]
pub struct RunWorld {
    inner: Mutex<World>,
    /// Apart from `inner`, which a frame holds while it draws: a touch must never wait on one.
    inputs: Mutex<Vec<RunInput>>,
}

#[uniffi::export]
impl RunWorld {
    /// Parses the assets and takes the panel's shape, pose and camera; touches no GL.
    #[uniffi::constructor]
    pub fn new(spec: RunSpec) -> Result<Arc<Self>, CoreError> {
        Ok(Arc::new(Self { inner: Mutex::new(World::new(spec)?), inputs: Mutex::new(Vec::new()) }))
    }

    /// Taken up by the next frame.
    pub fn input(&self, input: RunInput) -> Result<(), CoreError> {
        self.queue()?.push(input);
        Ok(())
    }

    pub fn resize(&self, width: u32, height: u32) -> Result<(), CoreError> {
        self.lock()?.aspect = width.max(1) as f32 / height.max(1) as f32;
        Ok(())
    }

    /// The GL context was replaced: every program and buffer is rebuilt on the next frame.
    pub fn context_lost(&self) -> Result<(), CoreError> {
        self.lock()?.gl = None;
        Ok(())
    }

    /// Steps by `dt_s` and draws on the GL thread; `song_s` is negative while no song plays.
    pub fn frame(&self, dt_s: f32, song_s: f32) -> Result<RunFrame, CoreError> {
        let mut w = self.lock()?;
        w.song_s = if song_s.is_finite() { song_s } else { -1.0 };
        for i in self.queue()?.drain(..) {
            w.game.input(i);
        }
        let began = Instant::now();
        let frame = w.step(if dt_s.is_finite() { dt_s.clamp(0.0, 0.1) } else { 0.0 });
        let stepped = Instant::now();
        w.stats.set(RunStats { sparks: w.sparks.count() as u32, ..RunStats::default() });
        w.draw().map_err(|reason| CoreError::Internal { reason })?;
        let mut stats = w.stats.get();
        stats.step_us = (stepped - began).as_micros() as u32;
        stats.draw_us = stepped.elapsed().as_micros() as u32;
        w.stats.set(stats);
        w.overlay = frame.panel > 0.0;
        Ok(frame)
    }

    /// The last frame's counts and times.
    pub fn stats(&self) -> Result<RunStats, CoreError> {
        Ok(self.lock()?.stats.get())
    }
}

// Outside the exported block: uniffi exports every method in an impl.
impl RunWorld {
    fn lock(&self) -> Result<std::sync::MutexGuard<'_, World>, CoreError> {
        self.inner.lock().map_err(|_| CoreError::Internal { reason: "run world lock poisoned".into() })
    }

    fn queue(&self) -> Result<std::sync::MutexGuard<'_, Vec<RunInput>>, CoreError> {
        self.inputs.lock().map_err(|_| CoreError::Internal { reason: "run input lock poisoned".into() })
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn asset(name: &str) -> Vec<u8> {
        let dir = concat!(env!("CARGO_MANIFEST_DIR"), "/../../feature/twin/src/main/assets/");
        std::fs::read(format!("{dir}{name}")).expect("the twin assets are checked in")
    }

    pub(super) fn spec() -> RunSpec {
        let body = Body::parse(&asset("twin_body.bin")).expect("the body parses");
        let none = String::new;
        RunSpec {
            body: asset("twin_body.bin"),
            anim: asset("twin_anim.bin"),
            seed: 1,
            fullscreen_vs: none(),
            backdrop_fs: none(),
            body_vs: none(),
            body_fs: none(),
            weights: vec![0.0; body.morphs.len()],
            pose_euler: vec![0.0; body.bones() * 3],
            pose_shift: vec![0.0; 3],
            eye: vec![20.0, 4.0, 30.0],
            look_y: 1.0,
            fov_deg: 35.0,
            time_s: 0.0,
            bg: vec![0.0; 3],
            primary: vec![0.0, 1.0, 1.0],
            secondary: vec![1.0, 0.0, 1.0],
            accent: vec![1.0, 1.0, 0.0],
            width: 1080,
            height: 2400,
        }
    }

    fn unit(pose: &[f32]) -> bool {
        pose.iter().all(|v| v.is_finite())
            && pose[3..].chunks_exact(4).all(|q| (q.iter().map(|v| v * v).sum::<f32>() - 1.0).abs() < 1e-3)
    }

    #[test]
    fn a_run_opens_on_the_panels_pose_and_stays_sane_through_a_jump_a_slide_and_a_crash() {
        let mut w = World::new(spec()).expect("the spec is valid");
        let first = w.step(1.0 / 60.0);
        assert!(first.panel > 0.0 && first.phase == RunPhase::Intro);
        let rest = rest_pose(w.body.bones());
        assert!(w.pose.out.iter().zip(&rest).all(|(a, b)| (a - b).abs() < 1e-3), "it opens on the panel's pose");
        let feet = w.expanded.iter().skip(1).step_by(3).copied().fold(f32::MAX, f32::min);
        assert!(feet.abs() < 1e-3, "the feet stand on the track");
        while w.game.phase != RunPhase::Running {
            assert!(w.step(1.0 / 60.0).events.iter().all(|e| matches!(e, RunEvent::Count | RunEvent::Go)));
        }
        w.game.obstacles.clear();
        let wall = game::Obstacle { z: w.game.dist + 45.0, lane: 0, kind: game::Barrier::Wall };
        w.game.obstacles.push(wall);
        w.game.input(RunInput::Jump);
        let (mut slid, mut lowest_head, mut seen, mut sparks) = (false, f32::MAX, Vec::new(), 0);
        for _ in 0..400 {
            if !slid && !w.game.airborne() {
                slid = true;
                w.game.input(RunInput::Slide);
            }
            let f = w.step(1.0 / 60.0);
            seen.extend(f.events);
            sparks = sparks.max(w.sparks.count());
            assert!(unit(&w.pose.out) && w.expanded.iter().all(|v| v.is_finite()));
            if w.game.slide_s > 0.0 && w.game.slide_s < game::SLIDE_S * 0.5 {
                let top = w.expanded.iter().skip(1).step_by(3).copied().fold(f32::MIN, f32::max);
                lowest_head = lowest_head.min(top);
            }
            let low = w.expanded.iter().skip(1).step_by(3).copied().fold(f32::MAX, f32::min);
            assert!(low > -1e-3, "nothing sinks below the track");
        }
        assert!(lowest_head < game::HIGH_BASE * DM, "the slide passes under a high bar: {lowest_head}");
        assert_eq!(w.game.phase, RunPhase::Crashed);
        for e in [RunEvent::Jump, RunEvent::Land, RunEvent::Slide, RunEvent::Crash] {
            assert!(seen.contains(&e), "{e:?}");
        }
        assert!(w.pose.out[1] < -0.5, "the fall ends on the ground");
        assert!(sparks > 50, "the run threw sparks");
    }

    #[test]
    fn a_bad_hand_over_is_refused_not_crashed_on() {
        let short = RunSpec { body: vec![1, 2, 3], ..spec() };
        assert!(World::new(short).is_err());
        let wrong = RunSpec { pose_euler: vec![0.0; 5], ..spec() };
        assert!(World::new(wrong).is_err());
        let nan = RunSpec { eye: vec![f32::NAN, 0.0, 0.0], ..spec() };
        assert!(World::new(nan).is_err());
        let mut cut = asset("twin_anim.bin");
        cut.truncate(cut.len() / 2);
        assert!(World::new(RunSpec { anim: cut, ..spec() }).is_err());
    }

    #[test]
    fn the_sounds_cross_as_even_length_pcm() {
        let s = run_sound(RunEvent::Crash);
        assert_eq!((s.rate, s.pcm.len() % 2), (44_100, 0));
    }

    #[test]
    fn each_stage_has_a_song_and_no_other_does() {
        for stage in 0..3 {
            let s = run_song(stage).expect("the stage has a song");
            assert_eq!((s.rate, s.pcm.len()), (44_100, song::LEN * 2));
        }
        assert!(run_song(3).is_err());
    }
}
