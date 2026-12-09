package com.t1dm.feature.twin

/** The sky by view ray: haze, stars, a striped sun down the track and a ridge on the horizon. */
internal const val SKY_FS = """#version 300 es
precision highp float;
in vec2 vUv;
uniform mat4 uInvVp;
uniform vec3 uEye;
uniform vec3 uC1;
uniform vec3 uC2;
uniform vec3 uC3;
uniform vec3 uBg;
uniform float uT;
uniform float uReveal;
out vec4 o;
const float PI = 3.14159265;
const float SUN_EL = 0.2;
const float SUN_R = 0.125;
float hash(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}
float peaks(float az, float n, float salt) {
    float x = (az / PI * 0.5 + 0.5) * n;
    float i = floor(x);
    return mix(hash(vec2(mod(i, n), salt)), hash(vec2(mod(i + 1.0, n), salt)), fract(x));
}
void main() {
    vec4 far = uInvVp * vec4(vUv * 2.0 - 1.0, 1.0, 1.0);
    vec3 d = normalize(far.xyz / far.w - uEye);
    float el = d.y / max(length(d.xz), 1e-4);
    float az = atan(d.x, d.z);
    float up = max(el, 0.0);
    vec3 c = uBg + uC2 * 0.32 * exp(-up * 5.0) + uC1 * 0.07 * exp(-up * 1.5);

    vec2 g = vec2(az, el) * 46.0;
    vec2 id = floor(g);
    float star = step(0.986, hash(id)) * smoothstep(0.3, 0.0, length(fract(g) - 0.5)) * step(0.06, el);
    c += vec3(star) * (0.55 + 0.45 * sin(uT * 2.0 + hash(id + 3.0) * 6.28));

    vec2 sp = vec2(az, el - SUN_EL);
    float sr = length(sp);
    vec3 sun = mix(uC2, uC3, clamp((el - SUN_EL + SUN_R) / (2.0 * SUN_R), 0.0, 1.0));
    float low = clamp((SUN_EL + 0.04 - el) / (SUN_R + 0.04), 0.0, 1.0);
    float gap = step(fract(el * 24.0 - uT * 0.12), low * 0.62);
    float disc = smoothstep(SUN_R, SUN_R - 0.006, sr) * (1.0 - gap);
    c = mix(c, sun * 1.3, disc);
    c += sun * 0.3 * exp(-max(sr - SUN_R, 0.0) * 6.0) * (1.0 - disc);

    float m = 0.03 + 0.085 * peaks(az, 36.0, 1.0) + 0.03 * peaks(az, 110.0, 2.0);
    c = mix(c, uBg * 0.55 + uC1 * 0.025, smoothstep(m, m - 0.004, el));
    c += uC1 * 0.7 * smoothstep(0.005, 0.0, abs(el - m));
    c = mix(c, uBg, smoothstep(0.0, -0.02, el));
    o = vec4(c, uReveal);
}
"""

internal const val TRACK_VS = """#version 300 es
uniform mat4 uMvp;
out vec3 vW;
void main() {
    vec2 c = vec2(gl_VertexID & 1, (gl_VertexID >> 1) & 1);
    vW = vec3((c.x * 2.0 - 1.0) * 2500.0, 0.0, c.y * 4700.0 - 200.0);
    gl_Position = uMvp * vec4(vW, 1.0);
}
"""

/** Decimetres. Three lanes of [uLane] between bright rails; the cross lines scroll by [uScroll]. */
internal const val TRACK_FS = """#version 300 es
precision highp float;
in vec3 vW;
uniform float uLane;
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
    float inside = step(ax, uLane * 1.5);
    float lane = vW.x / uLane - 0.5;
    float rail = (1.0 - min(abs(fract(lane - 0.5) - 0.5) / (fwidth(lane) * 2.5), 1.0)) * step(ax, uLane * 1.6);
    float cross_ = grid((vW.z + uScroll) / 40.0);
    float side = grid(vW.x / 40.0);
    float fog = exp(-max(vW.z, 0.0) * 0.0009);
    float glare = exp(-ax / 90.0) * (1.0 - fog);
    vec3 c = uC1 * rail + uC2 * cross_ * (0.14 + 0.3 * inside) + uC1 * side * 0.12 * (1.0 - inside);
    c += uC3 * glare * 0.5;
    float a = rail + cross_ * (0.25 + 0.4 * inside) + side * 0.2 * (1.0 - inside) + 0.3 * inside + glare * 0.5;
    o = vec4(c, clamp(a, 0.0, 1.0) * fog * uReveal);
}
"""

/** A box of half-extents [uHalf] about [uCentre], turned [uYaw] about y. */
internal const val BOX_VS = """#version 300 es
layout(location = 0) in vec3 aPos;
uniform mat4 uMvp;
uniform vec3 uCentre;
uniform vec3 uHalf;
uniform float uYaw;
out vec3 vL;
out float vZ;
void main() {
    vec3 p = aPos * uHalf;
    float c = cos(uYaw);
    float s = sin(uYaw);
    vec3 w = uCentre + vec3(c * p.x + s * p.z, p.y, c * p.z - s * p.x);
    vL = aPos;
    vZ = w.z;
    gl_Position = uMvp * vec4(w, 1.0);
}
"""

internal const val BOX_FS = """#version 300 es
precision highp float;
in vec3 vL;
in float vZ;
uniform vec3 uHalf;
uniform vec3 uC;
uniform float uFill;
uniform float uReveal;
out vec4 o;
void main() {
    // On a face one of these is 0; the middle one is the distance to the nearest edge.
    vec3 d = (1.0 - abs(vL)) * uHalf;
    float mid = d.x + d.y + d.z - min(d.x, min(d.y, d.z)) - max(d.x, max(d.y, d.z));
    float edge = 1.0 - smoothstep(0.25, 0.25 + fwidth(mid) * 1.5, mid);
    float fog = exp(-max(vZ, 0.0) * 0.0009);
    o = vec4(uC * (uFill + edge), fog * uReveal);
}
"""

/** A [BOX_VS] box as a tower: dark faces, lit windows picked by [uSeed], neon edges. */
internal const val BUILDING_FS = """#version 300 es
precision highp float;
in vec3 vL;
in float vZ;
uniform vec3 uHalf;
uniform vec3 uC1;
uniform vec3 uC2;
uniform vec3 uC3;
uniform vec3 uBg;
uniform vec3 uHaze;
uniform float uSeed;
uniform float uReveal;
out vec4 o;
float hash(vec2 p) {
    return fract(sin(dot(p, vec2(127.1, 311.7))) * 43758.5453);
}
void main() {
    vec3 d = (1.0 - abs(vL)) * uHalf;
    float mid = d.x + d.y + d.z - min(d.x, min(d.y, d.z)) - max(d.x, max(d.y, d.z));
    float edge = 1.0 - smoothstep(0.6, 0.6 + fwidth(mid) * 1.5, mid);
    vec3 a = abs(vL);
    float roof = step(max(a.x, a.z), a.y);
    vec2 uv = a.x > a.z ? vec2(vL.z * uHalf.z, vL.y * uHalf.y) : vec2(vL.x * uHalf.x, vL.y * uHalf.y);
    vec2 cell = uv / vec2(11.0, 15.0);
    vec2 f = fract(cell);
    float h = hash(floor(cell) + uSeed);
    float pane = step(0.2, f.x) * step(f.x, 0.8) * step(0.25, f.y) * step(f.y, 0.8) * step(0.6, h);
    // Far off, a window is smaller than a pixel: fade to the wall's mean glow.
    float sharp = clamp(1.0 - max(fwidth(cell.x), fwidth(cell.y)), 0.0, 1.0);
    vec3 lamp = mix(uC1, uC3, step(0.88, h));
    vec3 c = uBg * 0.5 + uC2 * 0.035;
    c += (lamp * pane * sharp * 0.8 + uC1 * 0.1 * (1.0 - sharp)) * (1.0 - roof);
    c += uC2 * edge * 0.9;
    c = mix(uHaze, c, exp(-max(vZ, 0.0) * 0.0009));
    o = vec4(mix(uBg, c, uReveal), 1.0);
}
"""

/** One palm from [RunScenery.palmMesh], stood at [uAt]; its fronds sway. */
internal const val PALM_VS = """#version 300 es
layout(location = 0) in vec4 aPos;
uniform mat4 uMvp;
uniform vec3 uAt;
uniform float uSize;
uniform float uTurn;
uniform float uT;
out float vGlow;
out float vZ;
out float vY;
void main() {
    float c = cos(uTurn);
    float s = sin(uTurn);
    vec3 p = aPos.xyz * uSize;
    vec3 w = uAt + vec3(c * p.x + s * p.z, p.y, c * p.z - s * p.x);
    w.x += aPos.w * sin(uT * 1.7 + uAt.z * 0.02 + uTurn) * 1.3;
    vGlow = aPos.w;
    vZ = w.z;
    vY = aPos.y;
    gl_Position = uMvp * vec4(w, 1.0);
}
"""

internal const val PALM_FS = """#version 300 es
precision highp float;
in float vGlow;
in float vZ;
in float vY;
uniform vec3 uC1;
uniform vec3 uC2;
uniform vec3 uBg;
uniform vec3 uHaze;
uniform float uReveal;
out vec4 o;
void main() {
    vec3 trunk = uBg * 0.5 + uC2 * (0.1 + 0.35 * step(0.55, fract(vY * 0.22)));
    vec3 frond = uC1 * (0.2 + 0.8 * vGlow);
    vec3 c = mix(trunk, frond, step(0.01, vGlow));
    c = mix(uHaze, c, exp(-max(vZ, 0.0) * 0.0009));
    o = vec4(mix(uBg, c, uReveal), 1.0);
}
"""

/** A particle as a screen-facing streak from its head to its tail; see [RunParticles.STRIDE]. */
internal const val STREAK_VS = """#version 300 es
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
"""

internal const val STREAK_FS = """#version 300 es
precision highp float;
in vec4 vColor;
in vec2 vUv;
out vec4 o;
void main() {
    float across = 1.0 - vUv.y * vUv.y;
    o = vec4(vColor.rgb, vColor.a * across * mix(1.0, 0.2, vUv.x));
}
"""

/** A flat wash over the whole view, for the crash flash and the fade between runs. */
internal const val VEIL_FS = """#version 300 es
precision highp float;
uniform vec4 uColor;
out vec4 o;
void main() {
    o = uColor;
}
"""
