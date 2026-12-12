package com.polyphemus.feature.twin

internal const val FULLSCREEN_VS = """#version 300 es
out vec2 vUv;
void main() {
    vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
    vUv = p;
    gl_Position = vec4(p * 2.0 - 1.0, 0.999, 1.0);
}
"""

internal const val BACKDROP_FS = """#version 300 es
precision highp float;
in vec2 vUv;
uniform vec3 uC1;
uniform vec3 uBg;
out vec4 o;
void main() {
    vec2 e = smoothstep(0.0, 0.15, vUv) * smoothstep(0.0, 0.15, 1.0 - vUv);
    float glow = exp(-pow((vUv.y - 0.32) * 4.0, 2.0)) * 0.05 * e.x * e.y;
    o = vec4(uBg + uC1 * glow, 1.0);
}
"""

internal const val FLOOR_VS = """#version 300 es
uniform mat4 uMvp;
uniform float uY;
uniform float uSize;
out vec3 vW;
void main() {
    vec2 c = vec2(gl_VertexID & 1, (gl_VertexID >> 1) & 1) * 2.0 - 1.0;
    vW = vec3(c.x * uSize, uY, c.y * uSize);
    gl_Position = uMvp * vec4(vW, 1.0);
}
"""

internal const val FLOOR_FS = """#version 300 es
precision highp float;
in vec3 vW;
uniform float uT;
uniform vec3 uC1;
uniform vec3 uC2;
uniform vec2 uRes;
out vec4 o;
void main() {
    vec2 uv = gl_FragCoord.xy / uRes;
    vec2 e = smoothstep(0.0, 0.15, uv) * smoothstep(0.0, 0.15, 1.0 - uv);
    vec2 p = vW.xz / 2.0;
    vec2 g = abs(fract(p - 0.5) - 0.5) / fwidth(p);
    float line = 1.0 - min(min(g.x, g.y), 1.0);
    float d = length(vW.xz);
    float fade = exp(-d * 0.055);
    float ring = exp(-pow(d - mod(uT * 5.0, 50.0), 2.0) * 0.1);
    float disc = exp(-d * d * 0.06);
    vec3 c = uC1 * (line * 0.5 + disc * 0.35) * fade + uC2 * ring * (0.25 + line) * 0.4 * fade;
    // Zero at the view's edges, so they meet the page behind it exactly.
    float a = clamp((line * 0.8 + ring * 0.4 + disc * 0.4 + 0.08) * fade, 0.0, 1.0) * e.x * e.y;
    o = vec4(c, a);
}
"""

internal const val BODY_VS = """#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aBary;
uniform mat4 uMvp;
out vec3 vW;
out vec3 vB;
void main() {
    vW = aPos;
    vB = aBary;
    gl_Position = uMvp * vec4(vW, 1.0);
}
"""

internal const val BODY_FS = """#version 300 es
precision highp float;
in vec3 vW;
in vec3 vB;
uniform vec3 uEye;
uniform float uT;
uniform vec3 uC1;
uniform vec3 uC2;
uniform float uHeadY;
uniform float uHeadFade;
// A wave from xyz, now at radius w; none at 0.
uniform vec4 uPulse;
out vec4 o;
const float PULSE_REACH = 22.0;
const float BAYER[16] = float[16](0.0, 8.0, 2.0, 10.0, 12.0, 4.0, 14.0, 6.0, 3.0, 11.0, 1.0, 9.0, 15.0, 7.0, 13.0, 5.0);
void main() {
    vec3 n = normalize(cross(dFdx(vW), dFdy(vW)));
    vec3 v = normalize(uEye - vW);
    if (dot(n, v) < 0.0) n = -n;
    float rim = pow(1.0 - max(dot(n, v), 0.0), 2.5);
    float diff = 0.3 + 0.7 * max(dot(n, normalize(vec3(0.4, 0.8, 0.5))), 0.0);
    float w = min(min(vB.x, vB.y), vB.z);
    float edge = 1.0 - smoothstep(0.0, fwidth(w) * 1.2, w);
    float flick = 0.94 + 0.06 * sin(uT * 37.0 + vW.y * 2.0);
    vec3 c = uC1 * (0.05 + 0.13 * diff) + uC1 * rim * 0.75 + uC1 * edge * 0.5;
    // Zoomed to the face the head thins to its wireframe: screen-door, so depth stays opaque.
    float hf = smoothstep(uHeadY - 0.2, uHeadY + 0.3, vW.y) * uHeadFade;
    ivec2 q = ivec2(gl_FragCoord.xy) & 3;
    if (hf * (1.0 - edge) > (BAYER[q.y * 4 + q.x] + 0.5) / 16.0) discard;
    c *= 1.0 - 0.55 * hf;
    if (uPulse.w > 0.0) {
        float off = (distance(vW, uPulse.xyz) - uPulse.w) / 0.8;
        float wave = exp(-off * off) * max(1.0 - uPulse.w / PULSE_REACH, 0.0);
        c += (uC2 * 0.8 + uC1 * 0.5) * wave * (0.3 + edge);
    }
    o = vec4(c * flick, 1.0);
}
"""

internal const val ORGAN_VS = """#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aBary;
layout(location = 2) in vec4 aMotion;
uniform mat4 uMvp;
uniform vec3 uCentre;
uniform mat3 uRot;
uniform float uScale;
uniform float uAtria;
uniform float uVentricles;
out vec3 vW;
out vec3 vB;
void main() {
    // Each chamber squeezes toward its own centre: atria first, then the ventricles.
    float squeeze = aMotion.w < 0.5 ? uAtria * 0.14 : (aMotion.w < 1.5 ? uVentricles * 0.12 : 0.0);
    vW = uCentre + uRot * (mix(aPos, aMotion.xyz, squeeze) * uScale);
    vB = aBary;
    gl_Position = uMvp * vec4(vW, 1.0);
}
"""

/** Additive x-ray: drawn over the body with no depth test, so it shows through the skin. */
internal const val ORGAN_FS = """#version 300 es
precision highp float;
in vec3 vW;
in vec3 vB;
uniform vec3 uEye;
uniform vec3 uColor;
uniform float uGain;
out vec4 o;
void main() {
    vec3 n = normalize(cross(dFdx(vW), dFdy(vW)));
    vec3 v = normalize(uEye - vW);
    float rim = pow(1.0 - abs(dot(n, v)), 2.0);
    float w = min(min(vB.x, vB.y), vB.z);
    float edge = 1.0 - smoothstep(0.0, fwidth(w) * 1.2, w);
    o = vec4(uColor * (0.05 + rim * 0.5 + edge * 0.35) * uGain, 1.0);
}
"""

internal const val SYSTEM_VS = """#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec2 aAttr;
uniform mat4 uMvp;
out vec3 vW;
out float vD;
out float vC;
void main() {
    vW = aPos;
    vD = aAttr.x;
    vC = aAttr.y;
    gl_Position = uMvp * vec4(vW, 1.0);
}
"""

/** Arteries pulse out from the heart each beat, veins drift back, nerves fire from the brain. */
internal const val SYSTEM_FS = """#version 300 es
precision highp float;
in vec3 vW;
in float vD;
in float vC;
uniform vec3 uEye;
uniform float uT;
uniform float uBeat;
uniform float uLines;
uniform float uVessels;
uniform float uNerves;
uniform vec3 uC1;
uniform vec3 uC2;
out vec4 o;
void main() {
    vec3 col;
    if (vC < 0.5) {
        float front = uBeat * 22.0;
        float d = (vD - front) / 0.7;
        col = uC2 * (0.22 + 1.3 * exp(-d * d) * max(0.0, 1.0 - front / 22.0)) * uVessels;
    } else if (vC < 1.5) {
        col = uC1 * (0.12 + 0.18 * (0.5 + 0.5 * sin(vD * 5.0 + uT * 3.0))) * uVessels;
    } else {
        float i = 0.15;
        for (int k = 0; k < 3; k++) {
            float d = (vD - fract(uT * 0.6 + float(k) / 3.0) * 16.0) / 0.3;
            i += 1.5 * exp(-d * d);
        }
        col = mix(uC1, vec3(1.0), 0.4) * i * uNerves;
    }
    if (uLines < 0.5) {
        vec3 n = normalize(cross(dFdx(vW), dFdy(vW)));
        float rim = pow(1.0 - abs(dot(n, normalize(uEye - vW))), 1.5);
        col *= 0.35 + 0.9 * rim;
    }
    o = vec4(col, 1.0);
}
"""

internal const val SPARK_VS = """#version 300 es
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec4 aDist;
uniform mat4 uMvp;
uniform vec3 uCentre;
uniform mat3 uRot;
uniform float uScale;
out vec4 vDist;
void main() {
    vDist = aDist;
    gl_Position = uMvp * vec4(uCentre + uRot * (aPos * uScale), 1.0);
}
"""

/** Each seed fires in turn; its front runs outward along the edges and fades as it spreads. */
internal const val SPARK_FS = """#version 300 es
precision highp float;
in vec4 vDist;
uniform float uT;
uniform vec3 uColor;
uniform float uGain;
out vec4 o;
void main() {
    float i = 0.06;
    for (int k = 0; k < 4; k++) {
        float age = mod(uT + float(k) * 0.37, 1.5);
        float front = age * 1.4;
        float d = vDist[k] - front;
        i += exp(-d * d * 900.0) * (1.0 - age / 1.5) * 1.6;
    }
    o = vec4(uColor * i * uGain, 1.0);
}
"""

internal const val HALO_VS = """#version 300 es
uniform mat4 uMvp;
uniform vec3 uCentre;
uniform vec3 uRight;
uniform vec3 uUp;
uniform float uSize;
out vec2 vQ;
void main() {
    vQ = vec2(gl_VertexID & 1, (gl_VertexID >> 1) & 1) * 2.0 - 1.0;
    gl_Position = uMvp * vec4(uCentre + (uRight * vQ.x + uUp * vQ.y) * uSize, 1.0);
}
"""

/** A soft core and rings leaving it like a radio wave; all of it scales with the link's glow. */
internal const val HALO_FS = """#version 300 es
precision highp float;
in vec2 vQ;
uniform float uT;
uniform float uGlow;
uniform vec3 uColor;
out vec4 o;
void main() {
    float d = length(vQ);
    if (d > 1.0) discard;
    float i = exp(-d * d * 18.0) * 1.2;
    for (int k = 0; k < 3; k++) {
        float r = fract(uT * 0.45 + float(k) / 3.0);
        float x = (d - r) / 0.035;
        i += exp(-x * x) * (1.0 - r) * 0.8;
    }
    o = vec4(mix(uColor, vec3(1.0), exp(-d * d * 40.0)) * i * uGlow, 1.0);
}
"""

internal const val LINE_VS = """#version 300 es
uniform mat4 uMvp;
uniform vec3 uA;
uniform vec3 uB;
void main() {
    gl_Position = uMvp * vec4(gl_VertexID == 0 ? uA : uB, 1.0);
}
"""

internal const val LINE_FS = """#version 300 es
precision mediump float;
uniform vec3 uColor;
uniform float uGain;
out vec4 o;
void main() {
    o = vec4(uColor * uGain, 1.0);
}
"""

internal const val LABEL_VS = """#version 300 es
uniform mat4 uMvp;
uniform vec3 uCentre;
uniform vec3 uRight;
uniform vec3 uUp;
uniform vec2 uHalf;
out vec2 vQ;
void main() {
    vQ = vec2(gl_VertexID & 1, (gl_VertexID >> 1) & 1) * 2.0 - 1.0;
    gl_Position = uMvp * vec4(uCentre + uRight * vQ.x * uHalf.x + uUp * vQ.y * uHalf.y, 1.0);
}
"""

/** A faint fill, a pixel-thin frame, and the label's alpha from [uText]. */
internal const val LABEL_FS = """#version 300 es
precision highp float;
in vec2 vQ;
uniform sampler2D uText;
uniform vec3 uColor;
uniform float uGain;
out vec4 o;
void main() {
    vec2 d = (1.0 - abs(vQ)) / fwidth(vQ);
    float frame = 1.0 - smoothstep(0.0, 1.5, min(d.x, d.y));
    float text = texture(uText, vec2(vQ.x * 0.5 + 0.5, 0.5 - vQ.y * 0.5)).a;
    o = vec4(uColor * (0.08 + frame * 0.8 + text * 1.1) * uGain, 1.0);
}
"""

internal const val PARTICLE_VS = """#version 300 es
uniform mat4 uMvp;
uniform float uT;
uniform float uMinY;
uniform float uMaxY;
uniform float uPx;
out float vA;
float h(float n) { return fract(sin(n * 12.9898) * 43758.5453); }
void main() {
    float id = float(gl_VertexID) * 7.0;
    float r = 3.0 + h(id) * 12.0;
    float a = h(id + 1.0) * 6.2831 + uT * 0.06 * (h(id + 2.0) - 0.5);
    float span = uMaxY - uMinY + 8.0;
    float y = uMinY - 1.0 + mod(h(id + 3.0) * span + uT * (0.3 + h(id + 4.0)), span);
    vec4 p = uMvp * vec4(cos(a) * r, y, sin(a) * r, 1.0);
    gl_Position = p;
    gl_PointSize = clamp((1.0 + h(id + 5.0) * 2.5) * uPx / p.w, 1.0, 10.0);
    vA = 0.3 + 0.7 * h(id + 6.0);
}
"""

internal const val PARTICLE_FS = """#version 300 es
precision mediump float;
in float vA;
uniform vec3 uC1;
out vec4 o;
void main() {
    vec2 q = gl_PointCoord * 2.0 - 1.0;
    float d = dot(q, q);
    if (d > 1.0) discard;
    o = vec4(uC1, (1.0 - d) * vA * 0.7);
}
"""
