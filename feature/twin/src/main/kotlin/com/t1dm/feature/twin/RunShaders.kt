package com.t1dm.feature.twin

internal const val TRACK_VS = """#version 300 es
uniform mat4 uMvp;
out vec3 vW;
void main() {
    vec2 c = vec2(gl_VertexID & 1, (gl_VertexID >> 1) & 1);
    vW = vec3((c.x * 2.0 - 1.0) * 400.0, 0.0, c.y * 1500.0 - 150.0);
    gl_Position = uMvp * vec4(vW, 1.0);
}
"""

/** Decimetres. Three lanes of [uLane] between bright rails; the cross lines scroll by [uScroll]. */
internal const val TRACK_FS = """#version 300 es
precision highp float;
in vec3 vW;
uniform float uLane;
uniform float uScroll;
uniform vec3 uC1;
uniform vec3 uC2;
out vec4 o;
float grid(float v) {
    return 1.0 - min(abs(fract(v - 0.5) - 0.5) / fwidth(v), 1.0);
}
void main() {
    float ax = abs(vW.x);
    float inside = step(ax, uLane * 1.5);
    float rail = grid(vW.x / uLane - 0.5) * step(ax, uLane * 1.6);
    float cross_ = grid((vW.z + uScroll) / 20.0);
    float side = grid(vW.x / 20.0);
    float fog = exp(-max(vW.z, 0.0) * 0.0032);
    vec3 c = uC1 * rail * 0.9 + uC2 * cross_ * (0.12 + 0.3 * inside) + uC1 * side * 0.1 * (1.0 - inside);
    float a = clamp(rail + cross_ * (0.2 + 0.4 * inside) + side * 0.15 * (1.0 - inside) + 0.25 * inside, 0.0, 1.0);
    o = vec4(c, a * fog);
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
out vec4 o;
void main() {
    // On a face one of these is 0; the middle one is the distance to the nearest edge.
    vec3 d = (1.0 - abs(vL)) * uHalf;
    float mid = d.x + d.y + d.z - min(d.x, min(d.y, d.z)) - max(d.x, max(d.y, d.z));
    float edge = 1.0 - smoothstep(0.25, 0.25 + fwidth(mid) * 1.5, mid);
    float fog = exp(-max(vZ, 0.0) * 0.0032);
    o = vec4(uC * (uFill + edge), fog);
}
"""
