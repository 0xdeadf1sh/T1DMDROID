//! The twin's body and its baked clips, as `tools/twin-mesh` and `tools/twin-anim` write them.

use super::math::quat_to_mat3;
use std::collections::HashMap;

/// A little-endian cursor that fails instead of panicking on a short asset.
struct Reader<'a> {
    bytes: &'a [u8],
    at: usize,
}

impl<'a> Reader<'a> {
    fn take(&mut self, n: usize) -> Result<&'a [u8], String> {
        let end = self.at.checked_add(n).filter(|&e| e <= self.bytes.len()).ok_or("asset is truncated")?;
        let s = &self.bytes[self.at..end];
        self.at = end;
        Ok(s)
    }

    fn u8(&mut self) -> Result<u8, String> {
        Ok(self.take(1)?[0])
    }

    fn u32(&mut self) -> Result<usize, String> {
        let b = self.take(4)?;
        Ok(u32::from_le_bytes([b[0], b[1], b[2], b[3]]) as usize)
    }

    fn f32(&mut self) -> Result<f32, String> {
        let b = self.take(4)?;
        Ok(f32::from_le_bytes([b[0], b[1], b[2], b[3]]))
    }

    fn floats(&mut self, n: usize) -> Result<Vec<f32>, String> {
        let b = self.take(n.checked_mul(4).ok_or("asset size overflows")?)?;
        Ok(b.chunks_exact(4).map(|c| f32::from_le_bytes([c[0], c[1], c[2], c[3]])).collect())
    }

    fn name(&mut self) -> Result<String, String> {
        let n = self.u8()? as usize;
        String::from_utf8(self.take(n)?.to_vec()).map_err(|_| "a name is not UTF-8".to_string())
    }
}

/// The TWN3 body: decimetres, y up, facing +z.
pub struct Body {
    pub neutral: Vec<f32>,
    pub indices: Vec<u16>,
    pub morphs: Vec<Vec<f32>>,
    pub bone_names: Vec<String>,
    /// -1 for the root; a parent always precedes its children.
    pub parents: Vec<i32>,
    pub pivots: Vec<f32>,
    pub pivot_morphs: Vec<Vec<f32>>,
    /// Four bone indices and four weights per vertex.
    pub skin_bones: Vec<u8>,
    pub skin_weights: Vec<f32>,
}

impl Body {
    pub fn parse(bytes: &[u8]) -> Result<Body, String> {
        let mut r = Reader { bytes, at: 0 };
        if r.take(4)? != b"TWN3" {
            return Err("not a twin body".into());
        }
        let (nv, nt, nm, nb) = (r.u32()?, r.u32()?, r.u32()?, r.u32()?);
        let neutral = r.floats(nv * 3)?;
        let idx = r.take(nt * 6)?;
        let indices: Vec<u16> = idx.chunks_exact(2).map(|c| u16::from_le_bytes([c[0], c[1]])).collect();
        let mut morphs = Vec::with_capacity(nm);
        for _ in 0..nm {
            r.name()?;
            morphs.push(r.floats(nv * 3)?);
        }
        let mut bone_names = Vec::with_capacity(nb);
        let mut parents = Vec::with_capacity(nb);
        let mut pivots = Vec::with_capacity(nb * 3);
        let mut pivot_morphs = vec![vec![0.0f32; nb * 3]; nm];
        for i in 0..nb {
            bone_names.push(r.name()?);
            let p = r.u8()? as i8 as i32;
            if p >= i as i32 {
                return Err("a bone precedes its parent".into());
            }
            parents.push(p);
            pivots.extend(r.floats(3)?);
            for m in pivot_morphs.iter_mut() {
                m[i * 3..i * 3 + 3].copy_from_slice(&r.floats(3)?);
            }
        }
        let skin_bones = r.take(nv * 4)?.to_vec();
        let skin_weights = r.floats(nv * 4)?;
        if r.at != bytes.len() {
            return Err("trailing bytes in twin body".into());
        }
        if nb == 0 || indices.iter().any(|&i| i as usize >= nv) || skin_bones.iter().any(|&b| b as usize >= nb) {
            return Err("twin body indexes out of range".into());
        }
        Ok(Body { neutral, indices, morphs, bone_names, parents, pivots, pivot_morphs, skin_bones, skin_weights })
    }

    pub fn bones(&self) -> usize {
        self.bone_names.len()
    }

    /// The morphed rest vertices and bone pivots for `weights`, one per morph.
    pub fn shape(&self, weights: &[f32], verts: &mut [f32], pivots: &mut [f32]) {
        verts.copy_from_slice(&self.neutral);
        pivots.copy_from_slice(&self.pivots);
        for (m, &w) in weights.iter().enumerate().take(self.morphs.len()) {
            if w == 0.0 {
                continue;
            }
            for (o, d) in verts.iter_mut().zip(&self.morphs[m]) {
                *o += w * d;
            }
            for (o, d) in pivots.iter_mut().zip(&self.pivot_morphs[m]) {
                *o += w * d;
            }
        }
    }
}

/// Linear-blend skinning; the rest pose is the morphed body itself.
pub struct Skin {
    world: Vec<[f32; 9]>,
    posed: Vec<[f32; 3]>,
    /// Per bone: a row-major 3×3 then a translation, mapping rest to posed.
    matrices: Vec<[f32; 12]>,
}

impl Skin {
    pub fn new(bones: usize) -> Skin {
        Skin { world: vec![[0.0; 9]; bones], posed: vec![[0.0; 3]; bones], matrices: vec![[0.0; 12]; bones] }
    }

    /// `pose` as [`rest_pose`] lays it out; its root shift is scaled by `hip` (dm).
    pub fn pose(&mut self, body: &Body, pivots: &[f32], pose: &[f32], hip: f32) {
        for b in 0..body.bones() {
            let local = quat_to_mat3(&pose[3 + b * 4..7 + b * 4]);
            let pv = &pivots[b * 3..b * 3 + 3];
            let p = body.parents[b];
            if p < 0 {
                self.world[b] = local;
                self.posed[b] = [pv[0] + pose[0] * hip, pv[1] + pose[1] * hip, pv[2] + pose[2] * hip];
            } else {
                let p = p as usize;
                let pw = self.world[p];
                let mut w = [0.0; 9];
                for r in 0..3 {
                    for c in 0..3 {
                        w[r * 3 + c] = pw[r * 3] * local[c] + pw[r * 3 + 1] * local[3 + c] + pw[r * 3 + 2] * local[6 + c];
                    }
                }
                self.world[b] = w;
                let pp = &pivots[p * 3..p * 3 + 3];
                let d = [pv[0] - pp[0], pv[1] - pp[1], pv[2] - pp[2]];
                for k in 0..3 {
                    self.posed[b][k] = self.posed[p][k] + pw[k * 3] * d[0] + pw[k * 3 + 1] * d[1] + pw[k * 3 + 2] * d[2];
                }
            }
            let w = self.world[b];
            let m = &mut self.matrices[b];
            m[..9].copy_from_slice(&w);
            for k in 0..3 {
                m[9 + k] = self.posed[b][k] - (w[k * 3] * pv[0] + w[k * 3 + 1] * pv[1] + w[k * 3 + 2] * pv[2]);
            }
        }
    }

    /// Skins `rest` into `out`; returns the lowest y it wrote.
    pub fn apply(&self, body: &Body, rest: &[f32], out: &mut [f32]) -> f32 {
        let mut lo = f32::MAX;
        for v in 0..rest.len() / 3 {
            let (x, y, z) = (rest[v * 3], rest[v * 3 + 1], rest[v * 3 + 2]);
            let mut o = [0.0f32; 3];
            for i in 0..4 {
                let w = body.skin_weights[v * 4 + i];
                if w == 0.0 {
                    continue;
                }
                let m = &self.matrices[body.skin_bones[v * 4 + i] as usize];
                for k in 0..3 {
                    o[k] += w * (m[k * 3] * x + m[k * 3 + 1] * y + m[k * 3 + 2] * z + m[9 + k]);
                }
            }
            out[v * 3..v * 3 + 3].copy_from_slice(&o);
            lo = lo.min(o[1]);
        }
        lo
    }
}

/// A pose: the root's shift in hip heights (xyz), then a parent-relative xyzw per bone.
pub fn rest_pose(bones: usize) -> Vec<f32> {
    let mut p = vec![0.0; 3 + bones * 4];
    for b in 0..bones {
        p[6 + b * 4] = 1.0;
    }
    p
}

/// `a` towards `b` by `w` into `out`, each quaternion the short way round.
pub fn mix(a: &[f32], b: &[f32], w: f32, out: &mut [f32]) {
    for k in 0..3 {
        out[k] = a[k] + (b[k] - a[k]) * w;
    }
    for q in (3..out.len()).step_by(4) {
        let dot: f32 = (0..4).map(|k| a[q + k] * b[q + k]).sum();
        let wb = if dot < 0.0 { -w } else { w };
        let mut v = [0.0f32; 4];
        let mut n = 0.0;
        for k in 0..4 {
            v[k] = a[q + k] * (1.0 - w) + b[q + k] * wb;
            n += v[k] * v[k];
        }
        let inv = 1.0 / n.sqrt().max(1e-9);
        for k in 0..4 {
            out[q + k] = v[k] * inv;
        }
    }
}

/// `into` towards `b` by `w`, in place.
pub fn mix_into(into: &mut [f32], b: &[f32], w: f32) {
    for k in 0..3 {
        into[k] += (b[k] - into[k]) * w;
    }
    for q in (3..into.len()).step_by(4) {
        let dot: f32 = (0..4).map(|k| into[q + k] * b[q + k]).sum();
        let wb = if dot < 0.0 { -w } else { w };
        let mut n = 0.0;
        for k in 0..4 {
            into[q + k] = into[q + k] * (1.0 - w) + b[q + k] * wb;
            n += into[q + k] * into[q + k];
        }
        let inv = 1.0 / n.sqrt().max(1e-9);
        for k in 0..4 {
            into[q + k] *= inv;
        }
    }
}

/// One baked clip: a pose per frame.
pub struct Clip {
    fps: f32,
    frames: usize,
    loops: bool,
    stride: usize,
    data: Vec<f32>,
}

impl Clip {
    pub fn seconds(&self) -> f32 {
        (if self.loops { self.frames } else { self.frames - 1 }) as f32 / self.fps
    }

    /// The pose at `t` seconds into `out`; a loop wraps, a one-shot holds its last frame.
    pub fn sample(&self, t: f32, out: &mut [f32]) {
        let f = t * self.fps;
        let n = self.frames as f32;
        let at = if self.loops { f - (f / n).floor() * n } else { f.clamp(0.0, n - 1.0) };
        let a = (at as usize).min(self.frames - 1);
        let b = if self.loops { (a + 1) % self.frames } else { (a + 1).min(self.frames - 1) };
        let s = self.stride;
        mix(&self.data[a * s..(a + 1) * s], &self.data[b * s..(b + 1) * s], at - a as f32, out);
    }
}

/// The TWA1 clips, retargeted onto the body's bones.
pub struct Anim {
    pub bone_names: Vec<String>,
    clips: HashMap<String, Clip>,
}

impl Anim {
    pub fn parse(bytes: &[u8]) -> Result<Anim, String> {
        let mut r = Reader { bytes, at: 0 };
        if r.take(4)? != b"TWA1" {
            return Err("not a twin animation".into());
        }
        let (nb, nc) = (r.u32()?, r.u32()?);
        let mut bone_names = Vec::with_capacity(nb);
        for _ in 0..nb {
            bone_names.push(r.name()?);
        }
        let stride = 3 + nb * 4;
        let mut clips = HashMap::new();
        for _ in 0..nc {
            let name = r.name()?;
            let fps = r.f32()?;
            let frames = r.u32()?;
            let loops = r.u8()? != 0;
            if frames == 0 || !(fps > 0.0) {
                return Err(format!("empty clip {name}"));
            }
            let data = r.floats(frames.checked_mul(stride).ok_or("clip size overflows")?)?;
            if data.iter().any(|v| !v.is_finite()) {
                return Err(format!("clip {name} is not finite"));
            }
            clips.insert(name, Clip { fps, frames, loops, stride, data });
        }
        if r.at != bytes.len() {
            return Err("trailing bytes in twin animation".into());
        }
        Ok(Anim { bone_names, clips })
    }

    /// Removes and returns a clip, so the pose owns the ones it plays.
    pub fn take(&mut self, name: &str) -> Result<Clip, String> {
        self.clips.remove(name).ok_or_else(|| format!("no clip named {name}"))
    }
}
