#!/usr/bin/env python3
"""Fine-tune an ImageNet timm backbone on Food-101 (101 dishes).

Usage: python3 -I train_dish.py --data DIR --model mobilenetv3_large_100 --out DIR
DIR holds train/ and validation/ as ImageFolder trees named by zero-padded ethz/food101 label id.
"""

import argparse
import json
import math
import os
import time

import timm
import torch
import torch.nn as nn
from torch.utils.data import DataLoader
from torchvision import datasets, transforms as T


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--data", required=True)
    p.add_argument("--model", required=True)
    p.add_argument("--epochs", type=int, default=8)
    p.add_argument("--lr", type=float, default=1e-3)
    p.add_argument("--bs", type=int, default=64)
    p.add_argument("--size", type=int, default=224)
    p.add_argument("--workers", type=int, default=7)
    p.add_argument("--mem", type=float, default=0.2)
    p.add_argument("--out", required=True)
    a = p.parse_args()

    torch.cuda.set_per_process_memory_fraction(a.mem)
    torch.backends.cudnn.benchmark = True
    m = timm.create_model(a.model, pretrained=True, num_classes=101)
    cfg = timm.data.resolve_data_config({}, model=m)
    mean, std = list(cfg["mean"]), list(cfg["std"])
    train_tf = T.Compose([
        T.RandomResizedCrop(a.size, scale=(0.3, 1.0)), T.RandomHorizontalFlip(),
        T.TrivialAugmentWide(), T.ToTensor(), T.Normalize(mean, std),
    ])
    val_tf = T.Compose([T.Resize(int(a.size * 256 / 224)), T.CenterCrop(a.size), T.ToTensor(), T.Normalize(mean, std)])
    tr = datasets.ImageFolder(os.path.join(a.data, "train"), train_tf)
    va = datasets.ImageFolder(os.path.join(a.data, "validation"), val_tf)
    assert tr.classes == va.classes == [f"{i:03d}" for i in range(101)]
    tl = DataLoader(tr, a.bs, shuffle=True, num_workers=a.workers, pin_memory=True, drop_last=True,
                    persistent_workers=True)
    vl = DataLoader(va, 128, num_workers=a.workers, pin_memory=True, persistent_workers=True)

    dev = "cuda"
    m = m.to(dev).to(memory_format=torch.channels_last)
    head = {id(x) for x in m.get_classifier().parameters()}
    opt = torch.optim.AdamW([
        {"params": [x for x in m.parameters() if id(x) not in head], "lr": a.lr * 0.5},
        {"params": list(m.get_classifier().parameters()), "lr": a.lr * 2},
    ], weight_decay=0.02)
    steps = a.epochs * len(tl)
    warm = len(tl) // 2
    base = [g["lr"] for g in opt.param_groups]
    crit = nn.CrossEntropyLoss(label_smoothing=0.1)
    os.makedirs(a.out, exist_ok=True)

    def evaluate():
        m.eval()
        c1 = c5 = n = 0
        with torch.no_grad(), torch.autocast("cuda", torch.bfloat16):
            for x, y in vl:
                x, y = x.to(dev, non_blocking=True).to(memory_format=torch.channels_last), y.to(dev)
                top = m(x).float().topk(5, 1).indices
                c1 += (top[:, 0] == y).sum().item()
                c5 += (top == y[:, None]).any(1).sum().item()
                n += y.numel()
        m.train()
        return c1 / n, c5 / n

    step, best, best5, log = 0, 0.0, 0.0, []
    t0 = time.time()
    for ep in range(a.epochs):
        for x, y in tl:
            f = step / warm if step < warm else 0.5 * (1 + math.cos(math.pi * (step - warm) / (steps - warm)))
            for g, b in zip(opt.param_groups, base):
                g["lr"] = b * f
            x = x.to(dev, non_blocking=True).to(memory_format=torch.channels_last)
            y = y.to(dev, non_blocking=True)
            with torch.autocast("cuda", torch.bfloat16):
                loss = crit(m(x), y)
            opt.zero_grad(set_to_none=True)
            loss.backward()
            opt.step()
            step += 1
            if step % 200 == 0:
                print(f"ep{ep} step{step}/{steps} loss {loss.item():.3f} {time.time() - t0:.0f}s", flush=True)
        t1, t5 = evaluate()
        log.append({"epoch": ep, "top1": t1, "top5": t5, "sec": round(time.time() - t0)})
        print(json.dumps(log[-1]), flush=True)
        if t1 > best:
            best, best5 = t1, t5
            torch.save(m.state_dict(), os.path.join(a.out, "best.pt"))
    json.dump({"model": a.model, "size": a.size, "mean": mean, "std": std, "classes": tr.classes, "log": log,
               "best_top1": best, "best_top5": best5}, open(os.path.join(a.out, "train.json"), "w"), indent=1)


if __name__ == "__main__":
    main()
