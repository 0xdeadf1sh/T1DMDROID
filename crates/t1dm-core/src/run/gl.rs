//! The slice of OpenGL ES 3 the runner draws with; off Android every call is a no-op.

#![allow(non_snake_case, clippy::missing_safety_doc, clippy::too_many_arguments)]

use std::ffi::{c_char, c_void};

pub const TRIANGLES: u32 = 0x0004;
pub const TRIANGLE_STRIP: u32 = 0x0005;
pub const DEPTH_BUFFER_BIT: u32 = 0x0100;
pub const COLOR_BUFFER_BIT: u32 = 0x4000;
pub const SRC_ALPHA: u32 = 0x0302;
pub const ONE_MINUS_SRC_ALPHA: u32 = 0x0303;
pub const ONE: u32 = 1;
pub const CONSTANT_ALPHA: u32 = 0x8003;
pub const ONE_MINUS_CONSTANT_ALPHA: u32 = 0x8004;
pub const DEPTH_TEST: u32 = 0x0B71;
pub const BLEND: u32 = 0x0BE2;
pub const FLOAT: u32 = 0x1406;
pub const ARRAY_BUFFER: u32 = 0x8892;
pub const STATIC_DRAW: u32 = 0x88E4;
pub const DYNAMIC_DRAW: u32 = 0x88E8;
pub const FRAGMENT_SHADER: u32 = 0x8B30;
pub const VERTEX_SHADER: u32 = 0x8B31;
pub const COMPILE_STATUS: u32 = 0x8B81;
pub const LINK_STATUS: u32 = 0x8B82;

// Android links libGLESv3; a host gets stubs returning zero, or its own GLES under `host-gl`.
macro_rules! gl_api {
    ($(fn $name:ident($($arg:ident: $ty:ty),*) $(-> $ret:ty)?;)*) => {
        #[cfg(any(target_os = "android", feature = "host-gl"))]
        #[cfg_attr(target_os = "android", link(name = "GLESv3"))]
        #[cfg_attr(not(target_os = "android"), link(name = "GLESv2"))]
        extern "C" {
            $(pub fn $name($($arg: $ty),*) $(-> $ret)?;)*
        }
        $(
            #[cfg(not(any(target_os = "android", feature = "host-gl")))]
            pub unsafe fn $name($(_: $ty),*) $(-> $ret)? {
                $(<$ret>::default())?
            }
        )*
    };
}

gl_api! {
    fn glCreateShader(kind: u32) -> u32;
    fn glShaderSource(shader: u32, count: i32, strings: *const *const c_char, lengths: *const i32);
    fn glCompileShader(shader: u32);
    fn glGetShaderiv(shader: u32, name: u32, out: *mut i32);
    fn glGetShaderInfoLog(shader: u32, cap: i32, len: *mut i32, log: *mut c_char);
    fn glDeleteShader(shader: u32);
    fn glCreateProgram() -> u32;
    fn glAttachShader(program: u32, shader: u32);
    fn glLinkProgram(program: u32);
    fn glGetProgramiv(program: u32, name: u32, out: *mut i32);
    fn glGetProgramInfoLog(program: u32, cap: i32, len: *mut i32, log: *mut c_char);
    fn glUseProgram(program: u32);
    fn glGetUniformLocation(program: u32, name: *const c_char) -> i32;
    fn glUniform1f(loc: i32, x: f32);
    fn glUniform2f(loc: i32, x: f32, y: f32);
    fn glUniform3f(loc: i32, x: f32, y: f32, z: f32);
    fn glUniform4f(loc: i32, x: f32, y: f32, z: f32, w: f32);
    fn glUniformMatrix4fv(loc: i32, count: i32, transpose: u8, value: *const f32);
    fn glGenVertexArrays(n: i32, out: *mut u32);
    fn glBindVertexArray(vao: u32);
    fn glGenBuffers(n: i32, out: *mut u32);
    fn glBindBuffer(target: u32, buffer: u32);
    fn glBufferData(target: u32, size: isize, data: *const c_void, usage: u32);
    fn glEnableVertexAttribArray(index: u32);
    fn glVertexAttribPointer(index: u32, size: i32, kind: u32, normalized: u8, stride: i32, offset: *const c_void);
    fn glVertexAttribDivisor(index: u32, divisor: u32);
    fn glDrawArrays(mode: u32, first: i32, count: i32);
    fn glDrawArraysInstanced(mode: u32, first: i32, count: i32, instances: i32);
    fn glEnable(cap: u32);
    fn glDisable(cap: u32);
    fn glBlendFunc(src: u32, dst: u32);
    fn glBlendColor(r: f32, g: f32, b: f32, a: f32);
    fn glDepthMask(on: u8);
    fn glClearColor(r: f32, g: f32, b: f32, a: f32);
    fn glClear(mask: u32);
}
