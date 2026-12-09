"""Retargets Quaternius' Universal Animation Library (CC0) onto the twin; layout in TwinAnim.kt.
Usage: blender -b -P bake.py -- --glb UAL1_Standard.glb --body twin_body.bin --out twin_anim.bin
The pack is the free Standard download at https://quaternius.itch.io/universal-animation-library.
"""

import argparse
import struct
import sys
from pathlib import Path

import bpy
import numpy as np
from mathutils import Matrix

FPS = 30
# Asset clip name, the pack's action, and whether it loops.
CLIPS = (
    ("idle", "Idle_Loop", True),
    ("sprint", "Sprint_Loop", True),
    ("jump", "Jump_Start", False),
    ("slide_start", "Slide_Start", False),
    ("slide", "Slide_Loop", True),
    ("slide_exit", "Slide_Exit", False),
    ("death", "Death01", False),
)
# Twin bone to the pack's bone.
SOURCE = {
    "root": "pelvis", "spine05": "spine_01", "spine03": "spine_02", "spine01": "spine_03",
    "neck01": "neck_01", "head": "Head",
    "clavicle.L": "clavicle_l", "upperarm01.L": "upperarm_l", "lowerarm01.L": "lowerarm_l", "wrist.L": "hand_l",
    "clavicle.R": "clavicle_r", "upperarm01.R": "upperarm_r", "lowerarm01.R": "lowerarm_r", "wrist.R": "hand_r",
    "upperleg01.L": "thigh_l", "lowerleg01.L": "calf_l", "foot.L": "foot_l",
    "upperleg01.R": "thigh_r", "lowerleg01.R": "calf_r", "foot.R": "foot_r",
}
# Limbs whose rest direction differs between the rigs (A-pose here, T-pose there), with their child.
ALIGNED = {
    "upperarm01.L": "lowerarm01.L", "lowerarm01.L": "wrist.L",
    "upperarm01.R": "lowerarm01.R", "lowerarm01.R": "wrist.R",
    "upperleg01.L": "lowerleg01.L", "lowerleg01.L": "foot.L",
    "upperleg01.R": "lowerleg01.R", "lowerleg01.R": "foot.R",
}
# A hand has no child here; it takes its forearm's alignment.
INHERIT = {"wrist.L": "lowerarm01.L", "wrist.R": "lowerarm01.R"}
# Blender (x right, y back, z up) to the twin (x right, y up, z front).
C = np.array([[1.0, 0.0, 0.0], [0.0, 0.0, 1.0], [0.0, -1.0, 0.0]])


def read_body(path: Path):
    """Bone names, parents and rest pivots of a TWN3 body."""
    b = path.read_bytes()
    assert b[:4] == b"TWN3", "not a twin body"
    nv, nt, nm, nb = struct.unpack_from("<4I", b, 4)
    at = 20 + nv * 12 + nt * 6
    for _ in range(nm):
        at += 1 + b[at] + nv * 12
    names, parents, pivots = [], [], []
    for _ in range(nb):
        n = b[at]
        names.append(b[at + 1:at + 1 + n].decode())
        at += 1 + n
        parents.append(struct.unpack_from("<b", b, at)[0])
        pivots.append(struct.unpack_from("<3f", b, at + 1))
        at += 1 + 12 * (1 + nm)
    return names, parents, np.asarray(pivots, np.float64)


def shortest_arc(a: np.ndarray, b: np.ndarray) -> np.ndarray:
    """The smallest rotation taking direction [a] to [b]."""
    a, b = a / np.linalg.norm(a), b / np.linalg.norm(b)
    v, c = np.cross(a, b), float(a @ b)
    k = np.array([[0, -v[2], v[1]], [v[2], 0, -v[0]], [-v[1], v[0], 0]])
    return np.eye(3) + k + k @ k / (1.0 + c)


def rotation(m: Matrix) -> np.ndarray:
    return np.asarray(m.to_3x3().normalized())


def quat(m: np.ndarray) -> np.ndarray:
    q = Matrix(m.tolist()).to_quaternion()
    return np.array([q.x, q.y, q.z, q.w])


def main() -> None:
    ap = argparse.ArgumentParser()
    ap.add_argument("--glb", type=Path, required=True, nargs="+")
    ap.add_argument("--body", type=Path, required=True)
    ap.add_argument("--out", type=Path, required=True)
    args = ap.parse_args(sys.argv[sys.argv.index("--") + 1:])

    names, parents, pivots = read_body(args.body)
    baked = {}
    for glb in args.glb:
        baked.update(bake(glb, names, parents, pivots))
    out = bytearray(b"TWA1" + struct.pack("<2I", len(names), len(CLIPS)))
    for n in names:
        out += bytes([len(n)]) + n.encode()
    for clip, _, _ in CLIPS:
        out += baked[clip]
    args.out.write_bytes(out)
    print(f"WROTE {args.out} ({len(out)} bytes)")


def bake(glb: Path, names: list, parents: list, pivots: np.ndarray) -> dict:
    """The [CLIPS] whose action [glb] carries, each as its bytes in the asset."""
    bpy.ops.wm.read_factory_settings(use_empty=True)
    scene = bpy.context.scene
    scene.render.fps = FPS
    bpy.ops.import_scene.gltf(filepath=str(glb))
    arm = next(o for o in bpy.data.objects if o.type == "ARMATURE")
    world = arm.matrix_world
    rest = {s: world @ arm.data.bones[s].matrix_local for s in SOURCE.values()}
    rest_rot = {s: rotation(m) for s, m in rest.items()}
    head = {s: np.asarray(m.translation) for s, m in rest.items()}
    hip = head["pelvis"]

    align = {}
    for bone, child in ALIGNED.items():
        ours = pivots[names.index(child)] - pivots[names.index(bone)]
        theirs = C @ (head[SOURCE[child]] - head[SOURCE[bone]])
        align[bone] = shortest_arc(ours, theirs)
    for bone, like in INHERIT.items():
        align[bone] = align[like]

    baked = {}
    arm.animation_data_create()
    for clip, action, loops in CLIPS:
        act = bpy.data.actions.get(action)
        if act is None:
            continue
        out = bytearray()
        arm.animation_data.action = act
        slots = getattr(act, "slots", None)
        if slots:
            arm.animation_data.action_slot = slots[0]
        end = int(round(act.frame_range[1]))
        frames = range(0, end if loops else end + 1)
        out += bytes([len(clip)]) + clip.encode() + struct.pack("<fIB", FPS, len(frames), loops)
        last = [None] * len(names)
        lo, hi = np.full(3, np.inf), np.full(3, -np.inf)
        for f in frames:
            scene.frame_set(f)
            bpy.context.view_layer.update()
            posed = {s: world @ arm.pose.bones[s].matrix for s in SOURCE.values()}
            shift = C @ (np.asarray(posed["pelvis"].translation) - hip) / hip[2]
            lo, hi = np.minimum(lo, shift), np.maximum(hi, shift)
            out += struct.pack("<3f", *shift)
            w = []
            for b, name in enumerate(names):
                s = SOURCE[name]
                delta = C @ rotation(posed[s]) @ rest_rot[s].T @ C.T
                w.append(delta @ align.get(name, np.eye(3)))
                q = quat(w[b] if parents[b] < 0 else w[parents[b]].T @ w[b])
                if last[b] is not None and q @ last[b] < 0:
                    q = -q
                last[b] = q
                out += struct.pack("<4f", *q)
        baked[clip] = bytes(out)
        print(f"CLIP {clip}: {len(frames)} frames, hip shift {np.round(lo, 2)} .. {np.round(hi, 2)}")
    return baked


main()
