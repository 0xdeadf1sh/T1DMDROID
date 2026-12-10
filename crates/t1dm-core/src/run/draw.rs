//! Draws a stepped [`World`] into the current GLES 3 context.

use super::game::{self, Barrier, Stage};
use super::gl::*;
use super::math::{invert, look_at, mul, perspective, Mat4};
use super::particles::STRIDE;
use super::scene::{self, PROP_STRIDE};
use super::shaders::*;
use super::{World, DM};
use std::collections::HashMap;
use std::ffi::{c_void, CStr, CString};

const NEAR: f32 = 4.0;
const FAR: f32 = 5200.0;
const SCENERY_BEHIND_M: f32 = 30.0;
const SCENERY_AHEAD_M: f32 = 430.0;
const DRIFT_AHEAD_M: f32 = 300.0;
const POST: f32 = 0.4;
const PICKUP: f32 = 2.2;
const PAD: f32 = 4.5;
const ARCH_BAR: f32 = 0.9;
/// The height on the runner the level rolls about (dm).
const ROLL_PIVOT: f32 = 9.0;
/// A drifter of size 1 is this wide (dm).
const DRIFTER: f32 = 8.0;
/// Floats per instance: centre, half-extents, tint (rgb, fill), yaw.
const BOX_STRIDE: usize = 11;
/// Centre, then size, turn and tumble, then tint.
const PROP_INSTANCE: usize = 9;
/// The prop meshes, in the order `World::props` holds their instances.
pub(super) const CELL: usize = 0;
pub(super) const NEURON: usize = 1;
pub(super) const HEX: usize = 2;

/// A ±1 cube as 12 triangles.
fn cube() -> Vec<f32> {
    let mut out = Vec::with_capacity(108);
    for axis in 0..3 {
        for s in [-1.0f32, 1.0] {
            let (u, v) = ((axis + 1) % 3, (axis + 2) % 3);
            for q in [(-1.0, -1.0), (1.0, -1.0), (1.0, 1.0), (-1.0, -1.0), (1.0, 1.0), (-1.0, 1.0)] {
                let mut p = [0.0f32; 3];
                p[axis] = s;
                p[u] = q.0;
                p[v] = q.1;
                out.extend_from_slice(&p);
            }
        }
    }
    out
}

struct Prog {
    id: u32,
    uniforms: HashMap<&'static str, i32>,
}

impl Prog {
    unsafe fn build(vs: &CStr, fs: &CStr, uniforms: &[&'static str]) -> Result<Prog, String> {
        let id = glCreateProgram();
        for (kind, src) in [(VERTEX_SHADER, vs), (FRAGMENT_SHADER, fs)] {
            let s = glCreateShader(kind);
            let ptr = src.as_ptr();
            glShaderSource(s, 1, &ptr, std::ptr::null());
            glCompileShader(s);
            let mut ok = 0;
            glGetShaderiv(s, COMPILE_STATUS, &mut ok);
            if ok == 0 {
                let mut log = [0u8; 512];
                let mut len = 0;
                glGetShaderInfoLog(s, log.len() as i32, &mut len, log.as_mut_ptr().cast());
                return Err(format!("shader: {}", String::from_utf8_lossy(&log[..(len.max(0) as usize).min(log.len())])));
            }
            glAttachShader(id, s);
            glDeleteShader(s);
        }
        glLinkProgram(id);
        let mut ok = 0;
        glGetProgramiv(id, LINK_STATUS, &mut ok);
        if ok == 0 {
            let mut log = [0u8; 512];
            let mut len = 0;
            glGetProgramInfoLog(id, log.len() as i32, &mut len, log.as_mut_ptr().cast());
            return Err(format!("link: {}", String::from_utf8_lossy(&log[..(len.max(0) as usize).min(log.len())])));
        }
        let mut map = HashMap::new();
        for &name in uniforms {
            let c = CString::new(name).map_err(|_| "uniform name".to_string())?;
            map.insert(name, glGetUniformLocation(id, c.as_ptr()));
        }
        Ok(Prog { id, uniforms: map })
    }

    fn at(&self, name: &str) -> i32 {
        self.uniforms.get(name).copied().unwrap_or(-1)
    }

    unsafe fn f1(&self, name: &str, v: f32) {
        glUniform1f(self.at(name), v);
    }

    unsafe fn f2(&self, name: &str, x: f32, y: f32) {
        glUniform2f(self.at(name), x, y);
    }

    unsafe fn f3(&self, name: &str, v: [f32; 3]) {
        glUniform3f(self.at(name), v[0], v[1], v[2]);
    }

    unsafe fn mat(&self, name: &str, m: &Mat4) {
        glUniformMatrix4fv(self.at(name), 1, 0, m.as_ptr());
    }
}

/// Every program, array and buffer; valid for one GL context.
pub struct Gl {
    backdrop: Prog,
    tunnel: Prog,
    track: Prog,
    body: Prog,
    boxes: Prog,
    props: Prog,
    streaks: Prog,
    veil: Prog,
    empty_vao: u32,
    body_vao: u32,
    body_vbo: u32,
    box_vao: u32,
    box_vbo: u32,
    /// Per prop mesh: its array, its instance buffer and its vertex count.
    prop: [(u32, u32, i32); 3],
    streak_vao: u32,
    streak_vbo: u32,
}

unsafe fn gen_vao() -> u32 {
    let mut v = 0;
    glGenVertexArrays(1, &mut v);
    glBindVertexArray(v);
    v
}

unsafe fn gen_buffer() -> u32 {
    let mut b = 0;
    glGenBuffers(1, &mut b);
    glBindBuffer(ARRAY_BUFFER, b);
    b
}

unsafe fn upload(data: &[f32], usage: u32) {
    glBufferData(ARRAY_BUFFER, std::mem::size_of_val(data) as isize, data.as_ptr().cast(), usage);
}

/// Float attributes of `sizes` packed in the bound buffer, from location `first`.
unsafe fn attributes(first: u32, sizes: &[i32], divisor: u32) {
    let stride = sizes.iter().sum::<i32>() * 4;
    let mut at = 0;
    for (i, &size) in sizes.iter().enumerate() {
        let index = first + i as u32;
        glEnableVertexAttribArray(index);
        glVertexAttribPointer(index, size, FLOAT, 0, stride, (at * 4) as usize as *const c_void);
        glVertexAttribDivisor(index, divisor);
        at += size;
    }
}

fn c(src: &str) -> Result<CString, String> {
    CString::new(src).map_err(|_| "a shader holds a NUL".to_string())
}

impl Gl {
    unsafe fn build(w: &World) -> Result<Gl, String> {
        let s = &w.shared;
        let full = s.fullscreen_vs.as_c_str();
        let world = ["uC1", "uC2", "uC3", "uBg", "uReveal"];
        let backdrop = Prog::build(full, &s.backdrop_fs, &["uC1", "uBg"])?;
        let bore = ["uInvVp", "uEye", "uT", "uMix", "uBore", "uScroll", "uSpin", "uBeat"];
        let tunnel = Prog::build(full, &c(TUNNEL_FS)?, &[&world[..], &bore[..]].concat())?;
        let lanes = ["uMvp", "uLane", "uWall", "uScroll"];
        let track = Prog::build(&c(TRACK_VS)?, &c(TRACK_FS)?, &[&world[..], &lanes[..]].concat())?;
        let body = Prog::build(&s.body_vs, &s.body_fs, &["uMvp", "uEye", "uT", "uC1", "uC2", "uHeadY", "uHeadFade"])?;
        let boxes = Prog::build(&c(BOX_VS)?, &c(BOX_FS)?, &["uMvp", "uReveal"])?;
        let props = Prog::build(&c(PROP_VS)?, &c(PROP_FS)?, &["uMvp", "uEye", "uBg", "uHaze", "uReveal"])?;
        let streaks = Prog::build(&c(STREAK_VS)?, &c(STREAK_FS)?, &["uMvp", "uAspect", "uFocal"])?;
        let veil = Prog::build(full, &c(VEIL_FS)?, &["uColor"])?;

        let empty_vao = gen_vao();
        let body_vao = gen_vao();
        let body_vbo = gen_buffer();
        attributes(0, &[3], 0);
        gen_buffer();
        let bary: Vec<f32> = (0..w.expanded.len() / 9).flat_map(|_| [1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0]).collect();
        upload(&bary, STATIC_DRAW);
        attributes(1, &[3], 0);

        let instanced = |mesh: &[f32], width: i32, sizes: &[i32]| {
            let vao = gen_vao();
            gen_buffer();
            upload(mesh, STATIC_DRAW);
            attributes(0, &[width], 0);
            let vbo = gen_buffer();
            attributes(1, sizes, 1);
            (vao, vbo)
        };
        let (box_vao, box_vbo) = instanced(&cube(), 3, &[3, 3, 4, 1]);
        let mut prop = [(0, 0, 0); 3];
        for (slot, mesh) in prop.iter_mut().zip(&w.meshes) {
            let (vao, vbo) = instanced(mesh, PROP_STRIDE as i32, &[3, 3, 3]);
            *slot = (vao, vbo, (mesh.len() / PROP_STRIDE) as i32);
        }
        let streak_vao = gen_vao();
        let streak_vbo = gen_buffer();
        attributes(0, &[3, 3, 2, 4], 0);
        glBindVertexArray(0);
        Ok(Gl {
            backdrop,
            tunnel,
            track,
            body,
            boxes,
            props,
            streaks,
            veil,
            empty_vao,
            body_vao,
            body_vbo,
            box_vao,
            box_vbo,
            prop,
            streak_vao,
            streak_vbo,
        })
    }
}

/// One box instance appended to `out`.
fn push_box(out: &mut Vec<f32>, centre: [f32; 3], half: [f32; 3], rgb: [f32; 3], fill: f32, yaw: f32) {
    out.extend_from_slice(&centre);
    out.extend_from_slice(&half);
    out.extend_from_slice(&rgb);
    out.extend_from_slice(&[fill, yaw]);
}

impl World {
    /// Draws the frame `step` left behind; builds the GL objects on first use.
    pub(super) fn draw(&mut self) -> Result<(), String> {
        // SAFETY: called on the thread that owns the current GLES 3 context, as `frame` requires.
        unsafe {
            if self.gl.is_none() {
                self.gl = Some(Gl::build(self)?);
            }
            self.render();
        }
        Ok(())
    }

    unsafe fn render(&mut self) {
        let Some(gl) = self.gl.take() else { return };
        let look = self.camera.look;
        let proj = perspective(self.camera.fov_deg, self.aspect, NEAR, FAR);
        // The level rolls about the track through the runner; the eye is taken back into its frame.
        let (sin, cos) = self.roll.sin_cos();
        let (px, py) = (look[0], ROLL_PIVOT);
        let mut roll = [0.0; 16];
        (roll[0], roll[1], roll[4], roll[5], roll[10], roll[15]) = (cos, sin, -sin, cos, 1.0, 1.0);
        (roll[12], roll[13]) = (px - cos * px + sin * py, py - sin * px - cos * py);
        let (ex, ey) = (self.camera.eye[0] - px, self.camera.eye[1] - py);
        let eye = [px + cos * ex + sin * ey, py - sin * ex + cos * ey, self.camera.eye[2]];
        let mvp = mul(&proj, &mul(&look_at(self.camera.eye, look), &roll));
        let col = &self.colors;
        let (bg, c1, c2, c3) = (col.bg, col.primary, col.secondary, col.accent);
        let reveal = self.camera.reveal;
        let dist = self.game.view_dist();

        if self.overlay {
            // The panel's frame is beneath: fade this one in over it by constant alpha.
            glClear(DEPTH_BUFFER_BIT);
            glEnable(BLEND);
            glBlendColor(0.0, 0.0, 0.0, self.game.handoff());
            glBlendFunc(CONSTANT_ALPHA, ONE_MINUS_CONSTANT_ALPHA);
            glEnable(DEPTH_TEST);
            glDepthMask(1);
            // Body first: the backdrop then fails the depth test under it, so no pixel fades twice.
            self.body_pass(&gl, &mvp, eye);
            self.backdrop_pass(&gl);
            glBlendFunc(SRC_ALPHA, ONE_MINUS_SRC_ALPHA);
            glBindVertexArray(0);
            self.gl = Some(gl);
            return;
        }
        glClearColor(bg[0], bg[1], bg[2], 1.0);
        glClear(COLOR_BUFFER_BIT | DEPTH_BUFFER_BIT);
        glDisable(BLEND);
        glDisable(DEPTH_TEST);
        self.backdrop_pass(&gl);

        let palette = |p: &Prog| {
            p.f3("uC1", c1);
            p.f3("uC2", c2);
            p.f3("uC3", c3);
            p.f3("uBg", bg);
            p.f1("uReveal", reveal);
        };
        if reveal > 0.0 {
            let haze = [bg[0] + c2[0] * 0.3, bg[1] + c2[1] * 0.3, bg[2] + c2[2] * 0.3];
            glEnable(BLEND);
            glBlendFunc(SRC_ALPHA, ONE_MINUS_SRC_ALPHA);
            // With the music on the heart beats to its kick, not to its own clock.
            let beat = if self.song_s >= 0.0 { super::song::pulse(self.song_s) } else { scene::beat(self.t) };
            let (bore, axis) = (scene::TUNNEL_R_M * DM, scene::TUNNEL_Y_M * DM);
            glUseProgram(gl.tunnel.id);
            palette(&gl.tunnel);
            gl.tunnel.mat("uInvVp", &invert(&mvp));
            gl.tunnel.f3("uEye", eye);
            gl.tunnel.f1("uT", self.t);
            gl.tunnel.f3("uMix", self.game.stage_mix());
            gl.tunnel.f2("uBore", bore, axis);
            // Every pattern along the wall repeats within this, so the wrap never shows.
            gl.tunnel.f1("uScroll", (dist * DM) % 6300.0);
            gl.tunnel.f1("uSpin", self.spin / std::f32::consts::PI);
            gl.tunnel.f1("uBeat", beat);
            self.arrays(TRIANGLES, 3);

            glEnable(DEPTH_TEST);
            glDepthMask(1);
            glDisable(BLEND);
            self.drifters(beat);
            glUseProgram(gl.props.id);
            gl.props.mat("uMvp", &mvp);
            gl.props.f3("uEye", eye);
            gl.props.f3("uBg", bg);
            gl.props.f3("uHaze", haze);
            gl.props.f1("uReveal", reveal);
            for (&(vao, vbo, verts), instances) in gl.prop.iter().zip(&self.props) {
                if instances.is_empty() {
                    continue;
                }
                glBindVertexArray(vao);
                glBindBuffer(ARRAY_BUFFER, vbo);
                upload(instances, DYNAMIC_DRAW);
                self.instanced(verts, (instances.len() / PROP_INSTANCE) as i32);
            }

            glEnable(BLEND);
            glDepthMask(0);
            glUseProgram(gl.track.id);
            palette(&gl.track);
            gl.track.mat("uMvp", &mvp);
            gl.track.f1("uLane", game::LANE_W * DM);
            gl.track.f1("uWall", (bore * bore - axis * axis).sqrt());
            gl.track.f1("uScroll", (dist * DM) % 60.0);
            glBindVertexArray(gl.empty_vao);
            self.arrays(TRIANGLE_STRIP, 4);

            glDepthMask(1);
            self.boxes();
            glUseProgram(gl.boxes.id);
            gl.boxes.mat("uMvp", &mvp);
            gl.boxes.f1("uReveal", reveal);
            glBindVertexArray(gl.box_vao);
            glBindBuffer(ARRAY_BUFFER, gl.box_vbo);
            upload(&self.instances, DYNAMIC_DRAW);
            self.instanced(36, (self.instances.len() / BOX_STRIDE) as i32);
            glDisable(BLEND);
        }

        glEnable(DEPTH_TEST);
        glDepthMask(1);
        self.body_pass(&gl, &mvp, eye);

        glEnable(BLEND);
        glDepthMask(0);
        let scroll = self.scroll();
        self.sparks.fill(&mut self.streaks, scroll);
        if !self.streaks.is_empty() {
            glBlendFunc(SRC_ALPHA, ONE);
            glUseProgram(gl.streaks.id);
            gl.streaks.mat("uMvp", &mvp);
            gl.streaks.f1("uAspect", self.aspect);
            gl.streaks.f1("uFocal", proj[5]);
            glBindVertexArray(gl.streak_vao);
            glBindBuffer(ARRAY_BUFFER, gl.streak_vbo);
            upload(&self.streaks, DYNAMIC_DRAW);
            self.arrays(TRIANGLES, (self.streaks.len() / STRIDE) as i32);
        }
        glDisable(DEPTH_TEST);
        glBlendFunc(SRC_ALPHA, ONE_MINUS_SRC_ALPHA);
        for (rgb, alpha) in [(c1, self.flash), (bg, self.veil)] {
            if alpha > 0.01 {
                glUseProgram(gl.veil.id);
                glUniform4f(gl.veil.at("uColor"), rgb[0], rgb[1], rgb[2], alpha.min(1.0));
                glBindVertexArray(gl.empty_vao);
                self.arrays(TRIANGLES, 3);
            }
        }
        glDepthMask(1);
        glBindVertexArray(0);
        self.gl = Some(gl);
    }

    unsafe fn backdrop_pass(&self, gl: &Gl) {
        glBindVertexArray(gl.empty_vao);
        glUseProgram(gl.backdrop.id);
        gl.backdrop.f3("uC1", self.colors.primary);
        gl.backdrop.f3("uBg", self.colors.bg);
        self.arrays(TRIANGLES, 3);
    }

    unsafe fn arrays(&self, mode: u32, verts: i32) {
        glDrawArrays(mode, 0, verts);
        self.count(mode, verts, 0);
    }

    unsafe fn instanced(&self, verts: i32, instances: i32) {
        glDrawArraysInstanced(TRIANGLES, 0, verts, instances);
        self.count(TRIANGLES, verts * instances, instances);
    }

    fn count(&self, mode: u32, verts: i32, instances: i32) {
        let mut s = self.stats.get();
        s.draws += 1;
        s.triangles += if mode == TRIANGLE_STRIP { verts - 2 } else { verts / 3 }.max(0) as u32;
        s.instances += instances as u32;
        self.stats.set(s);
    }

    unsafe fn body_pass(&self, gl: &Gl, mvp: &Mat4, eye: [f32; 3]) {
        glUseProgram(gl.body.id);
        gl.body.mat("uMvp", mvp);
        gl.body.f3("uEye", eye);
        gl.body.f1("uT", self.time0 + self.t);
        gl.body.f3("uC1", self.colors.primary);
        gl.body.f3("uC2", self.colors.secondary);
        gl.body.f1("uHeadY", 0.0);
        gl.body.f1("uHeadFade", 0.0);
        glBindVertexArray(gl.body_vao);
        glBindBuffer(ARRAY_BUFFER, gl.body_vbo);
        upload(&self.expanded, DYNAMIC_DRAW);
        self.arrays(TRIANGLES, (self.expanded.len() / 3) as i32);
    }

    /// The cells, neurons and glucose in view, as instances per mesh.
    fn drifters(&mut self, beat: f32) {
        let g = &self.game;
        let dist = g.view_dist();
        let col = &self.colors;
        for list in self.props.iter_mut() {
            list.clear();
        }
        let pitch = scene::DRIFTER_PITCH_M;
        let (sin, cos) = self.spin.sin_cos();
        let slots = ((dist - SCENERY_BEHIND_M) / pitch).floor() as i32..=((dist + DRIFT_AHEAD_M) / pitch).floor() as i32;
        for slot in slots {
            for side in [-1, 1] {
                for row in 0..2 {
                    let Some(d) = scene::drifter(slot, side, row) else { continue };
                    // Carried round the vessel's axis with its wall.
                    let (x, y) = (-d.x, d.y - scene::TUNNEL_Y_M);
                    let up = scene::TUNNEL_Y_M + x * sin + y * cos;
                    // Gone before the floor: under its glass a cell would read as on the track.
                    let shown = ((up - 1.2) / 1.5).clamp(0.0, 1.0);
                    if shown == 0.0 {
                        continue;
                    }
                    let at = [(x * cos - y * sin) * DM, up * DM, (d.z - dist) * DM];
                    let spin = self.t * (0.3 + d.seed * 0.02) + d.seed;
                    let (mesh, size, tint) = match g.stage_at(d.z) {
                        Stage::Vessel => (CELL, d.size, col.primary),
                        // The heart's cells swell on the beat.
                        Stage::Heart => (CELL, d.size * (1.0 + 0.25 * beat), col.secondary),
                        Stage::Brain => (NEURON, d.size * 1.6, col.accent),
                    };
                    let list = &mut self.props[mesh];
                    list.extend_from_slice(&at);
                    list.extend_from_slice(&[size * shown * DRIFTER, spin * 0.7, spin]);
                    list.extend_from_slice(&tint);
                }
            }
        }
        for p in g.items.iter().filter(|p| !p.taken) {
            let list = &mut self.props[HEX];
            list.extend_from_slice(&[-p.lane as f32 * game::LANE_W * DM, p.y * DM, (p.z - dist) * DM]);
            list.extend_from_slice(&[PICKUP, self.t * 3.0 + p.z, 0.0]);
            list.extend_from_slice(&col.accent);
        }
    }

    /// The arches, barriers and the runner's pad as instances, farthest first.
    fn boxes(&mut self) {
        let g = &self.game;
        let dist = g.view_dist();
        let col = &self.colors;
        let (c1, c2, c3) = (col.primary, col.secondary, col.accent);
        let mixed = [(c1[0] + c2[0]) * 0.5, (c1[1] + c2[1]) * 0.5, (c1[2] + c2[2]) * 0.5];
        // Each group goes to the scratch list with its z, so the blend order sorts across kinds.
        let v = &mut self.box_scratch;
        let order = &mut self.box_order;
        v.clear();
        order.clear();
        let pitch = scene::ARCH_PITCH_M;
        let (aw, ah) = (scene::ARCH_HALF_W_M * DM, scene::ARCH_H_M * DM);
        for slot in (dist / pitch).floor() as i32..=((dist + SCENERY_AHEAD_M) / pitch).floor() as i32 {
            let z = ((slot as f32 + 0.5) * pitch - dist) * DM;
            let from = v.len();
            push_box(v, [0.0, ah, z], [aw + ARCH_BAR, ARCH_BAR, ARCH_BAR], c3, 0.5, 0.0);
            push_box(v, [-aw, ah / 2.0, z], [ARCH_BAR, ah / 2.0, ARCH_BAR], c2, 0.3, 0.0);
            push_box(v, [aw, ah / 2.0, z], [ARCH_BAR, ah / 2.0, ARCH_BAR], c2, 0.3, 0.0);
            order.push((z, from, v.len()));
        }
        let w = game::BARRIER_HALF_W * DM;
        for o in &g.obstacles {
            let x = -o.lane as f32 * game::LANE_W * DM;
            let z = (o.z - dist) * DM;
            let d = o.kind.half_depth() * DM;
            let from = v.len();
            match o.kind {
                // Plaque: a slab with a ragged crest, none of it above the height to clear.
                Barrier::Low => {
                    let slab = game::LOW_H * DM * 0.36;
                    push_box(v, [x, slab, z], [w, slab, d], c1, 0.25, 0.0);
                    for k in -1..=1 {
                        let lump = slab * (0.38 - 0.08 * (k as f32).abs());
                        let turn = 0.6 + 0.5 * scene::hash(o.z as i32, k);
                        push_box(v, [x + k as f32 * w * 0.6, slab * 2.0 + lump, z], [lump * 1.5, lump, lump * 1.5], c1, 0.5, turn);
                    }
                }
                // A clot: slabs stacked askew, inside the lane and up to the wall's height.
                Barrier::Wall => {
                    let layer = game::WALL_H * DM / 8.0;
                    for k in 0..4 {
                        let turn = (scene::hash(o.z as i32, 20 + k) - 0.5) * 0.7;
                        let half = w * (0.9 - 0.12 * k as f32);
                        push_box(v, [x, layer * (2 * k + 1) as f32, z], [half, layer, d * 0.8], mixed, 0.25, turn);
                    }
                }
                // A valve: a bar on posts, its lit lip marking what to slide under.
                Barrier::High => {
                    let base = game::HIGH_BASE * DM;
                    let bar = game::HIGH_BAR_H * DM / 2.0;
                    push_box(v, [x, base + bar, z], [w, bar, d], c2, 0.2, 0.0);
                    push_box(v, [x, base + 0.3, z], [w - POST * 2.0, 0.3, d * 1.3], c3, 0.7, 0.0);
                    push_box(v, [x - w + POST, base / 2.0, z], [POST, base / 2.0, POST], c2, 0.2, 0.0);
                    push_box(v, [x + w - POST, base / 2.0, z], [POST, base / 2.0, POST], c2, 0.2, 0.0);
                }
            }
            order.push((z, from, v.len()));
        }
        // A pad under the runner that shrinks as the feet leave it, so a jump's height reads.
        let pad = PAD / (1.0 + g.y);
        let from = v.len();
        push_box(v, [self.body_x, 0.05, 0.0], [pad, 0.05, pad], c1, 0.35, 0.0);
        order.push((0.0, from, v.len()));
        order.sort_by(|a, b| b.0.total_cmp(&a.0));
        self.instances.clear();
        for &(_, from, to) in order.iter() {
            self.instances.extend_from_slice(&v[from..to]);
        }
    }
}
