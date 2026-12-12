//! Column-major 4×4 matrices and xyzw quaternions for the runner; f32 throughout.

pub type Mat4 = [f32; 16];

pub fn perspective(fov_y_deg: f32, aspect: f32, near: f32, far: f32) -> Mat4 {
    let f = 1.0 / (fov_y_deg.to_radians() * 0.5).tan();
    let mut m = [0.0; 16];
    m[0] = f / aspect;
    m[5] = f;
    m[10] = (far + near) / (near - far);
    m[11] = -1.0;
    m[14] = 2.0 * far * near / (near - far);
    m
}

/// A view from `eye` towards `at`, y up.
pub fn look_at(eye: [f32; 3], at: [f32; 3]) -> Mat4 {
    let f = normalize([at[0] - eye[0], at[1] - eye[1], at[2] - eye[2]]);
    let s = normalize(cross(f, [0.0, 1.0, 0.0]));
    let u = cross(s, f);
    let mut m = [0.0; 16];
    for (c, axis) in [(0, s), (1, u), (2, [-f[0], -f[1], -f[2]])] {
        m[c] = axis[0];
        m[4 + c] = axis[1];
        m[8 + c] = axis[2];
        m[12 + c] = -(axis[0] * eye[0] + axis[1] * eye[1] + axis[2] * eye[2]);
    }
    m[15] = 1.0;
    m
}

/// `a · b`: `b` applies first.
pub fn mul(a: &Mat4, b: &Mat4) -> Mat4 {
    let mut m = [0.0; 16];
    for c in 0..4 {
        for r in 0..4 {
            m[c * 4 + r] = (0..4).map(|k| a[k * 4 + r] * b[c * 4 + k]).sum();
        }
    }
    m
}

/// Gauss-Jordan with partial pivoting; the identity for a singular matrix.
pub fn invert(m: &Mat4) -> Mat4 {
    let mut a = [[0.0f64; 8]; 4];
    for r in 0..4 {
        for c in 0..4 {
            a[r][c] = m[c * 4 + r] as f64;
        }
        a[r][4 + r] = 1.0;
    }
    for i in 0..4 {
        let p = (i..4).max_by(|&x, &y| a[x][i].abs().total_cmp(&a[y][i].abs())).unwrap_or(i);
        if a[p][i].abs() < 1e-12 {
            return IDENTITY;
        }
        a.swap(i, p);
        let d = a[i][i];
        for v in a[i].iter_mut() {
            *v /= d;
        }
        for r in 0..4 {
            if r != i {
                let k = a[r][i];
                for c in 0..8 {
                    a[r][c] -= k * a[i][c];
                }
            }
        }
    }
    let mut out = [0.0; 16];
    for r in 0..4 {
        for c in 0..4 {
            out[c * 4 + r] = a[r][4 + c] as f32;
        }
    }
    out
}

pub const IDENTITY: Mat4 = [1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 0.0, 1.0];

fn cross(a: [f32; 3], b: [f32; 3]) -> [f32; 3] {
    [a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]]
}

fn normalize(v: [f32; 3]) -> [f32; 3] {
    let n = (v[0] * v[0] + v[1] * v[1] + v[2] * v[2]).sqrt().max(1e-9);
    [v[0] / n, v[1] / n, v[2] / n]
}

/// The unit quaternion xyzw at `q` as a row-major 3×3.
pub fn quat_to_mat3(q: &[f32]) -> [f32; 9] {
    let (x, y, z, w) = (q[0], q[1], q[2], q[3]);
    [
        1.0 - 2.0 * (y * y + z * z),
        2.0 * (x * y - z * w),
        2.0 * (x * z + y * w),
        2.0 * (x * y + z * w),
        1.0 - 2.0 * (x * x + z * z),
        2.0 * (y * z - x * w),
        2.0 * (x * z - y * w),
        2.0 * (y * z + x * w),
        1.0 - 2.0 * (x * x + y * y),
    ]
}

/// Pitch, yaw, roll (rad) as the quaternion of Ry · Rx · Rz, the panel's bone convention.
pub fn euler_to_quat(pitch: f32, yaw: f32, roll: f32) -> [f32; 4] {
    let (sx, cx) = (pitch * 0.5).sin_cos();
    let (sy, cy) = (yaw * 0.5).sin_cos();
    let (sz, cz) = (roll * 0.5).sin_cos();
    quat_mul(quat_mul([0.0, sy, 0.0, cy], [sx, 0.0, 0.0, cx]), [0.0, 0.0, sz, cz])
}

/// Hamilton product `a · b`, xyzw.
pub fn quat_mul(a: [f32; 4], b: [f32; 4]) -> [f32; 4] {
    [
        a[3] * b[0] + a[0] * b[3] + a[1] * b[2] - a[2] * b[1],
        a[3] * b[1] - a[0] * b[2] + a[1] * b[3] + a[2] * b[0],
        a[3] * b[2] + a[0] * b[1] - a[1] * b[0] + a[2] * b[3],
        a[3] * b[3] - a[0] * b[0] - a[1] * b[1] - a[2] * b[2],
    ]
}

pub fn smooth(v: f32) -> f32 {
    let c = v.clamp(0.0, 1.0);
    c * c * (3.0 - 2.0 * c)
}

/// One step of an exponential ease from `from` to `to` at `rate` per second.
pub fn ease(from: f32, to: f32, rate: f32, dt: f32) -> f32 {
    from + (to - from) * (1.0 - (-dt * rate).exp())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn an_inverse_undoes_a_view_projection() {
        let m = mul(&perspective(60.0, 0.5, 4.0, 5000.0), &look_at([3.0, 30.0, -50.0], [0.0, 12.0, 70.0]));
        let i = mul(&m, &invert(&m));
        for (k, v) in i.iter().enumerate() {
            assert!((v - IDENTITY[k]).abs() < 1e-3, "{k}: {v}");
        }
    }

    #[test]
    fn an_euler_quaternion_matches_the_panels_matrix() {
        let (p, y, r) = (0.3f32, -0.7f32, 0.2f32);
        let m = quat_to_mat3(&euler_to_quat(p, y, r));
        let (sx, cx, sy, cy, sz, cz) = (p.sin(), p.cos(), y.sin(), y.cos(), r.sin(), r.cos());
        let want = [
            cy * cz + sy * sx * sz,
            -cy * sz + sy * sx * cz,
            sy * cx,
            cx * sz,
            cx * cz,
            -sx,
            -sy * cz + cy * sx * sz,
            sy * sz + cy * sx * cz,
            cy * cx,
        ];
        for k in 0..9 {
            assert!((m[k] - want[k]).abs() < 1e-5, "{k}");
        }
    }
}
