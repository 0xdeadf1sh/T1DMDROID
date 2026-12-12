//! Draws the runner off the phone into `RUN_SHOT_DIR` as PPM, on the host's EGL: `--ignored shots`.

use super::game::{Barrier, Obstacle, STAGE_M};
use super::*;
use std::ffi::c_void;
use std::io::Write;

type Egl = *mut c_void;

#[link(name = "EGL")]
extern "C" {
    fn eglGetPlatformDisplay(platform: u32, native: Egl, attrs: *const isize) -> Egl;
    fn eglInitialize(display: Egl, major: *mut i32, minor: *mut i32) -> u32;
    fn eglBindAPI(api: u32) -> u32;
    fn eglChooseConfig(display: Egl, attrs: *const i32, out: *mut Egl, cap: i32, n: *mut i32) -> u32;
    fn eglCreatePbufferSurface(display: Egl, config: Egl, attrs: *const i32) -> Egl;
    fn eglCreateContext(display: Egl, config: Egl, share: Egl, attrs: *const i32) -> Egl;
    fn eglMakeCurrent(display: Egl, draw: Egl, read: Egl, context: Egl) -> u32;
}

#[link(name = "GLESv2")]
extern "C" {
    fn glViewport(x: i32, y: i32, w: i32, h: i32);
    fn glReadPixels(x: i32, y: i32, w: i32, h: i32, format: u32, kind: u32, out: *mut c_void);
}

const W: i32 = 540;
const H: i32 = 1200;
const SURFACELESS: u32 = 0x31DD;
const NONE: i32 = 0x3038;

unsafe fn context() {
    let display = eglGetPlatformDisplay(SURFACELESS, std::ptr::null_mut(), std::ptr::null());
    assert!(!display.is_null() && eglInitialize(display, std::ptr::null_mut(), std::ptr::null_mut()) != 0, "no EGL");
    eglBindAPI(0x30A0);
    // A pbuffer with 8-bit rgba and depth, drawable by GLES 3.
    let want = [0x3033, 0x0001, 0x3040, 0x0040, 0x3024, 8, 0x3023, 8, 0x3022, 8, 0x3021, 8, 0x3025, 24, NONE];
    let (mut config, mut n) = (std::ptr::null_mut(), 0);
    assert!(eglChooseConfig(display, want.as_ptr(), &mut config, 1, &mut n) != 0 && n == 1, "no config");
    let surface = eglCreatePbufferSurface(display, config, [0x3057, W, 0x3056, H, NONE].as_ptr());
    let ctx = eglCreateContext(display, config, std::ptr::null_mut(), [0x3098, 3, NONE].as_ptr());
    assert!(!surface.is_null() && !ctx.is_null() && eglMakeCurrent(display, surface, surface, ctx) != 0, "no context");
    glViewport(0, 0, W, H);
}

/// The panel's shader `name`, read out of the Kotlin that owns it.
fn panel_shader(name: &str) -> String {
    let path = concat!(env!("CARGO_MANIFEST_DIR"), "/../../feature/twin/src/main/kotlin/com/polyphemus/feature/twin/TwinShaders.kt");
    let src = std::fs::read_to_string(path).expect("the panel's shaders are checked in");
    let open = format!("const val {name} = \"\"\"");
    let from = src.find(&open).expect("the shader is there") + open.len();
    let len = src[from..].find("\"\"\"").expect("the shader ends");
    src[from..from + len].to_string()
}

fn save(dir: &str, name: &str) {
    let mut px = vec![0u8; (W * H * 4) as usize];
    unsafe { glReadPixels(0, 0, W, H, 0x1908, 0x1401, px.as_mut_ptr().cast()) };
    let mut out = format!("P6\n{W} {H}\n255\n").into_bytes();
    for row in px.chunks_exact((W * 4) as usize).rev() {
        out.extend(row.chunks_exact(4).flat_map(|p| [p[0], p[1], p[2]]));
    }
    std::fs::File::create(format!("{dir}/{name}.ppm")).and_then(|mut f| f.write_all(&out)).expect("the shot is written");
}

fn draw(w: &mut World, frames: usize) {
    for _ in 0..frames {
        let f = w.step(1.0 / 60.0);
        w.draw().expect("the frame draws");
        w.overlay = f.panel > 0.0;
    }
}

#[test]
#[ignore = "needs a host EGL; writes images to RUN_SHOT_DIR"]
fn shots() {
    let dir = std::env::var("RUN_SHOT_DIR").expect("RUN_SHOT_DIR names where the shots go");
    unsafe { context() };
    let spec = RunSpec {
        fullscreen_vs: panel_shader("FULLSCREEN_VS"),
        backdrop_fs: panel_shader("BACKDROP_FS"),
        body_vs: panel_shader("BODY_VS"),
        body_fs: panel_shader("BODY_FS"),
        eye: vec![12.0, 12.0, 34.0],
        look_y: 9.5,
        bg: vec![0.02, 0.02, 0.05],
        primary: vec![0.0, 0.9, 1.0],
        secondary: vec![1.0, 0.1, 0.55],
        accent: vec![1.0, 0.85, 0.1],
        width: W as u32,
        height: H as u32,
        ..tests::spec()
    };
    let mut w = World::new(spec).expect("the spec is valid");
    w.game.order = game::STAGES;
    draw(&mut w, 90);
    save(&dir, "0-fly-in");
    while w.game.phase != RunPhase::Running {
        draw(&mut w, 1);
    }
    for (name, at) in [("1-vessel", 150.0), ("2-boundary", STAGE_M - 8.0), ("3-heart", STAGE_M * 1.4), ("4-brain", STAGE_M * 2.4)] {
        w.game.obstacles.clear();
        w.game.items.clear();
        w.game.dist = at;
        w.was_dist = at;
        w.spin += 1.1;
        w.sway.turn = scene::Turn::Full(1.0);
        w.sway.phase = 1.4 + at / 500.0;
        // The first tick lays the rows from here on; none may stand on the runner.
        w.game.advance(game::TICK_S);
        w.game.obstacles.retain(|o| o.z > at + 20.0);
        draw(&mut w, 12);
        save(&dir, name);
    }
    w.game.obstacles.clear();
    w.game.obstacles.push(Obstacle { z: w.game.dist + 9.0, lane: 0, kind: Barrier::Wall });
    w.game.input(RunInput::Jump);
    for (name, frames) in [("5-struck", 22), ("6-fallen", 60)] {
        draw(&mut w, frames);
        save(&dir, name);
    }
    assert_eq!((w.game.phase, w.game.y), (RunPhase::Crashed, 0.0));
}
