//! Draws a stepped [`World`] into the current GLES 3 context.

use super::game::{self, Barrier};
use super::gl::*;
use super::math::{invert, look_at, mul, perspective, Mat4};
use super::particles::STRIDE;
use super::scene::{self, PALM_STRIDE};
use super::shaders::*;
use super::{World, DM};
use std::collections::HashMap;
use std::ffi::{c_void, CStr, CString};

const NEAR: f32 = 4.0;
const FAR: f32 = 5200.0;
const SCENERY_BEHIND_M: f32 = 30.0;
const SCENERY_AHEAD_M: f32 = 430.0;
const PALMS_AHEAD_M: f32 = 320.0;
const POST: f32 = 0.4;
const PICKUP: f32 = 1.5;
const PAD: f32 = 4.5;
const ARCH_BAR: f32 = 0.9;
/// Floats per instance: centre, half-extents, tint (rgb, fill), yaw.
const BOX_STRIDE: usize = 11;
/// Centre, half-extents, window seed.
const BUILDING_STRIDE: usize = 7;
/// Foot, then size and turn.
const PALM_INSTANCE: usize = 5;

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
    sky: Prog,
    track: Prog,
    body: Prog,
    boxes: Prog,
    buildings: Prog,
    palms: Prog,
    streaks: Prog,
    veil: Prog,
    empty_vao: u32,
    body_vao: u32,
    body_vbo: u32,
    box_vao: u32,
    box_vbo: u32,
    building_vao: u32,
    building_vbo: u32,
    palm_vao: u32,
    palm_vbo: u32,
    palm_verts: i32,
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
        let sky = Prog::build(full, &c(SKY_FS)?, &[&world[..], &["uInvVp", "uEye", "uT"][..]].concat())?;
        let track = Prog::build(&c(TRACK_VS)?, &c(TRACK_FS)?, &[&world[..], &["uMvp", "uLane", "uScroll"][..]].concat())?;
        let body = Prog::build(&s.body_vs, &s.body_fs, &["uMvp", "uEye", "uT", "uC1", "uC2", "uHeadY", "uHeadFade"])?;
        let boxes = Prog::build(&c(BOX_VS)?, &c(BOX_FS)?, &["uMvp", "uReveal"])?;
        let buildings = Prog::build(&c(BUILDING_VS)?, &c(BUILDING_FS)?, &[&world[..], &["uMvp", "uHaze"][..]].concat())?;
        let palms = Prog::build(&c(PALM_VS)?, &c(PALM_FS)?, &[&world[..], &["uMvp", "uHaze", "uT"][..]].concat())?;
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

        let cube = cube();
        let instanced = |sizes: &[i32]| {
            let vao = gen_vao();
            gen_buffer();
            upload(&cube, STATIC_DRAW);
            attributes(0, &[3], 0);
            let vbo = gen_buffer();
            attributes(1, sizes, 1);
            (vao, vbo)
        };
        let (box_vao, box_vbo) = instanced(&[3, 3, 4, 1]);
        let (building_vao, building_vbo) = instanced(&[3, 3, 1]);
        let palm_vao = gen_vao();
        gen_buffer();
        upload(&w.palm, STATIC_DRAW);
        attributes(0, &[PALM_STRIDE as i32], 0);
        let palm_vbo = gen_buffer();
        attributes(1, &[3, 2], 1);
        let streak_vao = gen_vao();
        let streak_vbo = gen_buffer();
        attributes(0, &[3, 3, 2, 4], 0);
        glBindVertexArray(0);
        Ok(Gl {
            backdrop,
            sky,
            track,
            body,
            boxes,
            buildings,
            palms,
            streaks,
            veil,
            empty_vao,
            body_vao,
            body_vbo,
            box_vao,
            box_vbo,
            building_vao,
            building_vbo,
            palm_vao,
            palm_vbo,
            palm_verts: (w.palm.len() / PALM_STRIDE) as i32,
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
        let (eye, look) = (self.camera.eye, self.camera.look);
        let proj = perspective(self.camera.fov_deg, self.aspect, NEAR, FAR);
        let mvp = mul(&proj, &look_at(eye, look));
        let col = &self.colors;
        let (bg, c1, c2, c3) = (col.bg, col.primary, col.secondary, col.accent);
        let reveal = self.camera.reveal;
        let dist = self.game.dist;

        if self.overlay {
            // The panel's frame is beneath: fade this one in over it by constant alpha.
            glClear(DEPTH_BUFFER_BIT);
            glEnable(BLEND);
            glBlendColor(0.0, 0.0, 0.0, self.game.handoff());
            glBlendFunc(CONSTANT_ALPHA, ONE_MINUS_CONSTANT_ALPHA);
            glEnable(DEPTH_TEST);
            glDepthMask(1);
            // Body first: the backdrop then fails the depth test under it, so no pixel fades twice.
            self.body_pass(&gl, &mvp);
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
            glUseProgram(gl.sky.id);
            palette(&gl.sky);
            gl.sky.mat("uInvVp", &invert(&mvp));
            gl.sky.f3("uEye", eye);
            gl.sky.f1("uT", self.t);
            glDrawArrays(TRIANGLES, 0, 3);

            glEnable(DEPTH_TEST);
            glDepthMask(1);
            glDisable(BLEND);
            self.instances.clear();
            let slots = |pitch: f32, ahead: f32| {
                ((dist - SCENERY_BEHIND_M) / pitch).floor() as i32..=((dist + ahead) / pitch).floor() as i32
            };
            for row in 0..2 {
                for side in [-1, 1] {
                    for slot in slots(scene::BUILDING_PITCH_M, SCENERY_AHEAD_M) {
                        let Some(b) = scene::building(slot, side, row) else { continue };
                        let hy = b.h * DM / 2.0;
                        self.instances.extend_from_slice(&[-b.x * DM, hy, (b.z - dist) * DM, b.half_w * DM, hy, b.half_d * DM, b.seed]);
                    }
                }
            }
            glUseProgram(gl.buildings.id);
            palette(&gl.buildings);
            gl.buildings.mat("uMvp", &mvp);
            gl.buildings.f3("uHaze", haze);
            glBindVertexArray(gl.building_vao);
            glBindBuffer(ARRAY_BUFFER, gl.building_vbo);
            upload(&self.instances, DYNAMIC_DRAW);
            glDrawArraysInstanced(TRIANGLES, 0, 36, (self.instances.len() / BUILDING_STRIDE) as i32);

            self.instances.clear();
            for side in [-1, 1] {
                for slot in slots(scene::PALM_PITCH_M, PALMS_AHEAD_M) {
                    let Some((size, turn)) = scene::palm(slot, side) else { continue };
                    let z = (slot as f32 * scene::PALM_PITCH_M - dist) * DM;
                    self.instances.extend_from_slice(&[side as f32 * scene::PALM_X_M * DM, 0.0, z, size, turn]);
                }
            }
            glUseProgram(gl.palms.id);
            palette(&gl.palms);
            gl.palms.mat("uMvp", &mvp);
            gl.palms.f3("uHaze", haze);
            gl.palms.f1("uT", self.t);
            glBindVertexArray(gl.palm_vao);
            glBindBuffer(ARRAY_BUFFER, gl.palm_vbo);
            upload(&self.instances, DYNAMIC_DRAW);
            glDrawArraysInstanced(TRIANGLES, 0, gl.palm_verts, (self.instances.len() / PALM_INSTANCE) as i32);

            glEnable(BLEND);
            glDepthMask(0);
            glUseProgram(gl.track.id);
            palette(&gl.track);
            gl.track.mat("uMvp", &mvp);
            gl.track.f1("uLane", game::LANE_W * DM);
            gl.track.f1("uScroll", (dist * DM) % 60.0);
            glBindVertexArray(gl.empty_vao);
            glDrawArrays(TRIANGLE_STRIP, 0, 4);

            glDepthMask(1);
            self.boxes();
            glUseProgram(gl.boxes.id);
            gl.boxes.mat("uMvp", &mvp);
            gl.boxes.f1("uReveal", reveal);
            glBindVertexArray(gl.box_vao);
            glBindBuffer(ARRAY_BUFFER, gl.box_vbo);
            upload(&self.instances, DYNAMIC_DRAW);
            glDrawArraysInstanced(TRIANGLES, 0, 36, (self.instances.len() / BOX_STRIDE) as i32);
            glDisable(BLEND);
        }

        glEnable(DEPTH_TEST);
        glDepthMask(1);
        self.body_pass(&gl, &mvp);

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
            glDrawArrays(TRIANGLES, 0, (self.streaks.len() / STRIDE) as i32);
        }
        glDisable(DEPTH_TEST);
        glBlendFunc(SRC_ALPHA, ONE_MINUS_SRC_ALPHA);
        for (rgb, alpha) in [(c1, self.flash), (bg, self.veil)] {
            if alpha > 0.01 {
                glUseProgram(gl.veil.id);
                glUniform4f(gl.veil.at("uColor"), rgb[0], rgb[1], rgb[2], alpha.min(1.0));
                glBindVertexArray(gl.empty_vao);
                glDrawArrays(TRIANGLES, 0, 3);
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
        glDrawArrays(TRIANGLES, 0, 3);
    }

    unsafe fn body_pass(&self, gl: &Gl, mvp: &Mat4) {
        glUseProgram(gl.body.id);
        gl.body.mat("uMvp", mvp);
        gl.body.f3("uEye", self.camera.eye);
        gl.body.f1("uT", self.time0 + self.t);
        gl.body.f3("uC1", self.colors.primary);
        gl.body.f3("uC2", self.colors.secondary);
        gl.body.f1("uHeadY", 0.0);
        gl.body.f1("uHeadFade", 0.0);
        glBindVertexArray(gl.body_vao);
        glBindBuffer(ARRAY_BUFFER, gl.body_vbo);
        upload(&self.expanded, DYNAMIC_DRAW);
        glDrawArrays(TRIANGLES, 0, (self.expanded.len() / 3) as i32);
    }

    /// The arches, barriers, pickups and the runner's pad as instances, farthest first.
    fn boxes(&mut self) {
        let g = &self.game;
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
        for slot in (g.dist / pitch).floor() as i32..=((g.dist + SCENERY_AHEAD_M) / pitch).floor() as i32 {
            let z = ((slot as f32 + 0.5) * pitch - g.dist) * DM;
            let from = v.len();
            push_box(v, [0.0, ah, z], [aw + ARCH_BAR, ARCH_BAR, ARCH_BAR], c3, 0.5, 0.0);
            push_box(v, [-aw, ah / 2.0, z], [ARCH_BAR, ah / 2.0, ARCH_BAR], c2, 0.3, 0.0);
            push_box(v, [aw, ah / 2.0, z], [ARCH_BAR, ah / 2.0, ARCH_BAR], c2, 0.3, 0.0);
            order.push((z, from, v.len()));
        }
        let w = game::BARRIER_HALF_W * DM;
        for o in &g.obstacles {
            let x = -o.lane as f32 * game::LANE_W * DM;
            let z = (o.z - g.dist) * DM;
            let d = o.kind.half_depth() * DM;
            let from = v.len();
            match o.kind {
                Barrier::Low => push_box(v, [x, game::LOW_H * DM / 2.0, z], [w, game::LOW_H * DM / 2.0, d], c1, 0.2, 0.0),
                Barrier::Wall => push_box(v, [x, game::WALL_H * DM / 2.0, z], [w, game::WALL_H * DM / 2.0, d], mixed, 0.2, 0.0),
                Barrier::High => {
                    let base = game::HIGH_BASE * DM;
                    let bar = game::HIGH_BAR_H * DM / 2.0;
                    push_box(v, [x, base + bar, z], [w, bar, d], c2, 0.2, 0.0);
                    push_box(v, [x - w + POST, base / 2.0, z], [POST, base / 2.0, POST], c2, 0.2, 0.0);
                    push_box(v, [x + w - POST, base / 2.0, z], [POST, base / 2.0, POST], c2, 0.2, 0.0);
                }
            }
            order.push((z, from, v.len()));
        }
        for p in g.items.iter().filter(|p| !p.taken) {
            let z = (p.z - g.dist) * DM;
            let from = v.len();
            push_box(v, [-p.lane as f32 * game::LANE_W * DM, p.y * DM, z], [PICKUP; 3], c3, 0.5, self.t * 3.0 + p.z);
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
