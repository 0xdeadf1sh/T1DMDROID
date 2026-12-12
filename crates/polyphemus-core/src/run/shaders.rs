//! The runner's own GLSL ES 3.00; the body and backdrop shaders are the panel's, passed in.

/// The vessel wall by view ray, turned `uSpin` half-turns; `uMix` weighs the three looks.
pub const TUNNEL_FS: &str = r#"#version 300 es
precision highp float;
in vec2 vUv;
uniform mat4 uInvVp;
uniform vec3 uEye;
uniform vec3 uC1;
uniform vec3 uC2;
uniform vec3 uC3;
uniform vec3 uBg;
uniform vec3 uMix;
uniform vec2 uBore;
uniform float uScroll;
uniform float uSpin;
uniform float uBeat;
uniform float uT;
uniform float uReveal;
out vec4 o;
const float PI = 3.14159265;
float hash(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}
float line(float v, float width) {
    return 1.0 - min(abs(fract(v - 0.5) - 0.5) / (fwidth(v) * width), 1.0);
}
void main() {
    vec4 far = uInvVp * vec4(vUv * 2.0 - 1.0, 1.0, 1.0);
    vec3 d = normalize(far.xyz / far.w - uEye);
    // The heart's wall swells on the beat.
    float bore = uBore.x * (1.0 + 0.05 * uBeat * uMix.y);
    vec2 e = uEye.xy - vec2(0.0, uBore.y);
    float a = max(dot(d.xy, d.xy), 1e-6);
    float b = dot(e, d.xy);
    float h = max(b * b - a * (dot(e, e) - bore * bore), 0.0);
    vec3 p = uEye + d * ((-b + sqrt(h)) / a);
    float turn = atan(p.x, p.y - uBore.y) / PI + uSpin;
    turn -= 2.0 * floor((turn + 1.0) / 2.0);
    float along = p.z + uScroll;
    float fog = exp(-max(p.z, 0.0) * 0.0009);

    vec3 c = vec3(0.0);
    if (uMix.x > 0.0) {
        float ring = line(along / 90.0, 1.5);
        float rib = line(turn * 9.0, 1.2);
        vec2 cell = vec2(turn * 10.0, along / 60.0);
        float blot = step(0.72, hash(floor(cell))) * smoothstep(0.5, 0.15, length(fract(cell) - 0.5));
        float pulse = 0.5 + 0.5 * sin(along * 0.012 - uT * 5.0);
        c += uMix.x * (uC2 * ring * (0.5 + 0.5 * pulse) + uC1 * rib * 0.18 + uC2 * blot * 0.22);
    }
    if (uMix.y > 0.0) {
        float fibre = smoothstep(0.35, 0.5, abs(fract(turn * 5.0 + along / 150.0) - 0.5));
        float ring = line(along / 150.0, 3.0);
        c += uMix.y * (uC1 * fibre * (0.1 + 0.3 * uBeat) + uC2 * ring * (0.4 + 0.6 * uBeat));
    }
    if (uMix.z > 0.0) {
        float fold = line(turn * 7.0 + sin(along / 45.0) * 0.35 + sin(along / 17.0) * 0.08, 1.6);
        float lane = floor(turn * 14.0);
        float run = fract(along / 700.0 - uT * (0.25 + 0.5 * hash(vec2(lane, 3.0))) + hash(vec2(lane, 7.0)));
        float spark = line(turn * 14.0 + 0.5, 2.0) * smoothstep(0.06, 0.0, run) * step(0.5, hash(vec2(lane, 9.0)));
        c += uMix.z * (uC2 * fold * 0.4 + uC1 * fold * 0.12 + uC3 * spark * 1.4);
    }
    vec3 haze = uBg + uC2 * 0.3;
    // The far end glows where the bore runs out of sight.
    float depth = clamp(1.0 - fog, 0.0, 1.0);
    vec3 end = haze + (uC3 * 0.35 + uC2 * 0.25) * pow(depth, 6.0);
    c = mix(end, uBg * 0.6 + c, fog);
    o = vec4(c, uReveal);
}
"#;

pub const TRACK_VS: &str = r#"#version 300 es
uniform mat4 uMvp;
out vec3 vW;
void main() {
    vec2 c = vec2(gl_VertexID & 1, (gl_VertexID >> 1) & 1);
    vW = vec3((c.x * 2.0 - 1.0) * 2500.0, 0.0, c.y * 4700.0 - 200.0);
    gl_Position = uMvp * vec4(vW, 1.0);
}
"#;

/// Decimetres. Three lanes of `uLane` between bright rails, out to the wall at `uWall`.
pub const TRACK_FS: &str = r#"#version 300 es
precision highp float;
in vec3 vW;
uniform float uLane;
uniform float uWall;
uniform float uScroll;
uniform float uReveal;
uniform vec3 uC1;
uniform vec3 uC2;
uniform vec3 uC3;
out vec4 o;
float grid(float v) {
    return 1.0 - min(abs(fract(v - 0.5) - 0.5) / fwidth(v), 1.0);
}
void main() {
    float ax = abs(vW.x);
    if (ax > uWall) discard;
    float inside = step(ax, uLane * 1.5);
    float lane = vW.x / uLane - 0.5;
    float rail = (1.0 - min(abs(fract(lane - 0.5) - 0.5) / (fwidth(lane) * 2.5), 1.0)) * step(ax, uLane * 1.6);
    float cross_ = grid((vW.z + uScroll) / 60.0);
    float side = grid(vW.x / 40.0);
    float fog = exp(-max(vW.z, 0.0) * 0.0009);
    float glare = exp(-ax / 90.0) * (1.0 - fog);
    vec3 c = uC1 * rail + uC2 * cross_ * (0.14 + 0.3 * inside) + uC1 * side * 0.12 * (1.0 - inside);
    c += uC3 * glare * 0.5;
    float a = rail + cross_ * (0.25 + 0.4 * inside) + side * 0.2 * (1.0 - inside) + 0.45 * inside + glare * 0.5;
    o = vec4(c, clamp(a, 0.0, 1.0) * fog * uReveal);
}
"#;

/// One instance per box: half-extents `aHalf` about `aCentre`, turned `aYaw` about y.
pub const BOX_VS: &str = r#"#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aCentre;
layout(location = 2) in vec3 aHalf;
layout(location = 3) in vec4 aTint;
layout(location = 4) in float aYaw;
uniform mat4 uMvp;
out vec3 vL;
out float vZ;
flat out vec3 vHalf;
flat out vec4 vTint;
void main() {
    vec3 p = aPos * aHalf;
    float c = cos(aYaw);
    float s = sin(aYaw);
    vec3 w = aCentre + vec3(c * p.x + s * p.z, p.y, c * p.z - s * p.x);
    vL = aPos;
    vZ = w.z;
    vHalf = aHalf;
    vTint = aTint;
    gl_Position = uMvp * vec4(w, 1.0);
}
"#;

/// A wire-edged box; `vTint` is its colour and how much of it fills the faces.
pub const BOX_FS: &str = r#"#version 300 es
precision highp float;
in vec3 vL;
in float vZ;
flat in vec3 vHalf;
flat in vec4 vTint;
uniform float uReveal;
out vec4 o;
void main() {
    // On a face one of these is 0; the middle one is the distance to the nearest edge.
    vec3 d = (1.0 - abs(vL)) * vHalf;
    float mid = d.x + d.y + d.z - min(d.x, min(d.y, d.z)) - max(d.x, max(d.y, d.z));
    float edge = 1.0 - smoothstep(0.25, 0.25 + fwidth(mid) * 1.5, mid);
    float fog = exp(-max(vZ, 0.0) * 0.0009);
    o = vec4(vTint.rgb * (vTint.a + edge), fog * uReveal);
}
"#;

/// One instance per prop: sized, tumbled about x and turned about y by `aLook`, at `aAt`.
pub const PROP_VS: &str = r#"#version 300 es
layout(location = 0) in vec4 aPos;
layout(location = 1) in vec3 aAt;
layout(location = 2) in vec3 aLook;
layout(location = 3) in vec3 aTint;
uniform mat4 uMvp;
out vec3 vW;
out float vGlow;
flat out vec3 vTint;
void main() {
    vec3 p = aPos.xyz * aLook.x;
    float cp = cos(aLook.z);
    float sp = sin(aLook.z);
    p = vec3(p.x, cp * p.y - sp * p.z, sp * p.y + cp * p.z);
    float cy = cos(aLook.y);
    float sy = sin(aLook.y);
    vW = aAt + vec3(cy * p.x + sy * p.z, p.y, cy * p.z - sy * p.x);
    vGlow = aPos.w;
    vTint = aTint;
    gl_Position = uMvp * vec4(vW, 1.0);
}
"#;

/// Faceted by the screen-space normal: dark faces, a lit rim, `vGlow` on top.
pub const PROP_FS: &str = r#"#version 300 es
precision highp float;
in vec3 vW;
in float vGlow;
flat in vec3 vTint;
uniform vec3 uEye;
uniform vec3 uBg;
uniform vec3 uHaze;
uniform float uReveal;
out vec4 o;
void main() {
    vec3 n = normalize(cross(dFdx(vW), dFdy(vW)));
    float facing = abs(dot(n, normalize(uEye - vW)));
    vec3 c = vTint * (0.1 + 0.35 * facing + 0.7 * pow(1.0 - facing, 3.0) + 0.9 * vGlow);
    c = mix(uHaze, c, exp(-max(vW.z, 0.0) * 0.0009));
    o = vec4(mix(uBg, c, uReveal), 1.0);
}
"#;

/// A particle as a screen-facing streak from its head to its tail.
pub const STREAK_VS: &str = r#"#version 300 es
layout(location = 0) in vec3 aHead;
layout(location = 1) in vec3 aTail;
layout(location = 2) in vec2 aCorner;
layout(location = 3) in vec4 aColor;
uniform mat4 uMvp;
uniform float uAspect;
uniform float uFocal;
out vec4 vColor;
out vec2 vUv;
void main() {
    vec4 a = uMvp * vec4(aHead, 1.0);
    vec4 b = uMvp * vec4(aTail, 1.0);
    vColor = aColor;
    vUv = vec2(aCorner.x, sign(aCorner.y));
    if (a.w < 1.0 || b.w < 1.0) {
        gl_Position = vec4(2.0, 2.0, 2.0, 1.0);
        return;
    }
    vec2 d = (a.xy / a.w - b.xy / b.w) * vec2(uAspect, 1.0);
    float l = length(d);
    d = l > 1e-5 ? d / l : vec2(1.0, 0.0);
    vec2 n = vec2(-d.y, d.x);
    vec4 p = mix(a, b, aCorner.x);
    vec2 off = n * sign(aCorner.y) + d * (1.0 - 2.0 * aCorner.x);
    p.xy += off * abs(aCorner.y) * uFocal * vec2(1.0 / uAspect, 1.0);
    gl_Position = p;
}
"#;

pub const STREAK_FS: &str = r#"#version 300 es
precision highp float;
in vec4 vColor;
in vec2 vUv;
out vec4 o;
void main() {
    float across = 1.0 - vUv.y * vUv.y;
    o = vec4(vColor.rgb, vColor.a * across * mix(1.0, 0.2, vUv.x));
}
"#;

/// A flat wash over the whole view, for the crash flash and the fade between runs.
pub const VEIL_FS: &str = r#"#version 300 es
precision highp float;
uniform vec4 uColor;
out vec4 o;
void main() {
    o = uColor;
}
"#;
