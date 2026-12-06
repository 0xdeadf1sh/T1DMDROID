#!/usr/bin/env python3
"""Export a trained meal model to ExecuTorch XNNPACK fp32 and zip it with its .meal.json.

Usage: python3 -I package.py --kind dish|carbs --run DIR --id NAME --out DIR [--metric TEXT]
DIR holds best.pt and train.json from train_dish.py or train_carbs.py. Needs executorch==1.3.1.
"""

import argparse
import json
import os
import statistics
import sys
import time
import zipfile

import timm
import torch

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import labels  # noqa: E402
from train_carbs import CarbsOnly  # noqa: E402

EXECUTORCH = "1.3.1"


def build(kind, run):
    meta = json.load(open(os.path.join(run, "train.json")))
    if kind == "dish":
        net = timm.create_model(meta["model"], pretrained=False, num_classes=len(labels.FOOD101))
        net.load_state_dict(torch.load(os.path.join(run, "best.pt"), map_location="cpu", weights_only=True))
        mod = net
    else:
        net = timm.create_model(meta["model"], pretrained=False, num_classes=len(meta["targets"]))
        net.load_state_dict(torch.load(os.path.join(run, "best.pt"), map_location="cpu", weights_only=True))
        mod = CarbsOnly(net, torch.tensor(meta["mu"]), torch.tensor(meta["sd"]))
    return mod.eval(), meta


def export(mod, size, path):
    from executorch.backends.xnnpack.partition.xnnpack_partitioner import XnnpackPartitioner
    from executorch.exir import to_edge_transform_and_lower

    x = torch.randn(1, 3, size, size)
    ep = torch.export.export(mod, (x,))
    prog = to_edge_transform_and_lower(ep, partitioner=[XnnpackPartitioner()]).to_executorch()
    with open(path, "wb") as f:
        f.write(prog.buffer)


def check(mod, size, path, reps=30):
    """Eager vs .pte on random input; median host latency in ms (a proxy, not the phone)."""
    from executorch.runtime import Runtime

    method = Runtime.get().load_program(path).load_method("forward")
    x = torch.randn(1, 3, size, size)
    with torch.no_grad():
        ref = mod(x)
    got = method.execute([x])[0]
    diff = (ref - got).abs().max().item()
    ts = []
    for _ in range(reps):
        t0 = time.perf_counter()
        method.execute([x])
        ts.append((time.perf_counter() - t0) * 1000)
    return diff, statistics.median(ts)


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--kind", choices=("dish", "carbs"), required=True)
    p.add_argument("--run", required=True)
    p.add_argument("--id", required=True)
    p.add_argument("--out", required=True)
    p.add_argument("--metric")
    p.add_argument("--license")
    a = p.parse_args()
    a.license = a.license or ("Food-101, research use" if a.kind == "dish" else "Nutrition5k, CC BY 4.0")

    torch.set_num_threads(4)
    mod, meta = build(a.kind, a.run)
    size = meta["size"]
    os.makedirs(a.out, exist_ok=True)
    pte = os.path.join(a.out, f"{a.id}.pte")
    export(mod, size, pte)
    diff, ms = check(mod, size, pte)
    if diff > 1e-3 * (1 if a.kind == "dish" else 100):
        raise SystemExit(f"pte disagrees with eager: max |diff| {diff}")

    desc = {
        "format": 1,
        "id": a.id,
        "kind": a.kind,
        "artifact": os.path.basename(pte),
        "executorch_version": EXECUTORCH,
        "input": {"size": size, "resize": int(size * 256 / 224), "mean": meta["mean"], "std": meta["std"]},
        "params": sum(t.numel() for t in mod.parameters()),
        "license": a.license,
    }
    if a.metric:
        desc["metric"] = a.metric
    if a.kind == "dish":
        desc["labels"] = labels.labels(list(labels.FOOD101))
    else:
        desc["output"] = {"max_g": 300.0}
    dpath = os.path.join(a.out, f"{a.id}.meal.json")
    with open(dpath, "w") as f:
        json.dump(desc, f, indent=1)
    zpath = os.path.join(a.out, f"{a.id}.zip")
    with zipfile.ZipFile(zpath, "w", zipfile.ZIP_STORED) as z:
        z.write(pte, os.path.basename(pte))
        z.write(dpath, os.path.basename(dpath))
    print(json.dumps({"id": a.id, "pte_mb": round(os.path.getsize(pte) / 2**20, 2), "max_diff": diff,
                      "host_ms": round(ms, 1), "params": desc["params"], "zip": zpath}))


if __name__ == "__main__":
    main()
