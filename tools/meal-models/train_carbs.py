#!/usr/bin/env python3
"""Total-carbs regressor on Nutrition5k overhead RGB (CC BY 4.0); multi-task on all five totals.

Usage: python3 -I train_carbs.py --n5k DIR --model mobilenetv3_large_100 [--init dish.pt] --out DIR
DIR holds meta/ (dish_metadata_cafe*.csv, rgb_*_ids.txt) and rgb/<dish_id>.png.
"""

import argparse
import csv
import json
import math
import os
import random
import time

import timm
import torch
import torch.nn as nn
from PIL import Image
from torch.utils.data import DataLoader, Dataset
from torchvision import transforms as T

TARGETS = ("total_mass", "total_calories", "total_fat", "total_carb", "total_protein")
CARB = 3


def read_meta(n5k):
    rows = {}
    for f in ("dish_metadata_cafe1.csv", "dish_metadata_cafe2.csv"):
        with open(os.path.join(n5k, "meta", f)) as fh:
            for r in csv.reader(fh):
                # dish_id, calories, mass, fat, carb, protein, then per-ingredient fields
                rows[r[0]] = dict(total_calories=float(r[1]), total_mass=float(r[2]), total_fat=float(r[3]),
                                  total_carb=float(r[4]), total_protein=float(r[5]))
    return rows


def split(n5k, name):
    with open(os.path.join(n5k, "meta", f"rgb_{name}_ids.txt")) as fh:
        return [line.strip() for line in fh if line.strip()]


class Dishes(Dataset):
    def __init__(self, n5k, ids, meta, tf, mu, sd):
        self.items = [(os.path.join(n5k, "rgb", i + ".png"), [meta[i][k] for k in TARGETS]) for i in ids]
        self.tf, self.mu, self.sd = tf, mu, sd

    def __len__(self):
        return len(self.items)

    def __getitem__(self, i):
        p, y = self.items[i]
        x = self.tf(Image.open(p).convert("RGB"))
        return x, (torch.tensor(y) - self.mu) / self.sd, torch.tensor(y)


class Rot90:
    def __call__(self, img):
        return img.rotate(90 * random.randrange(4), expand=True)


class CarbsOnly(nn.Module):
    """Export wrapper: grams of carbohydrate, denormalised and floored at zero."""

    def __init__(self, net, mu, sd):
        super().__init__()
        self.net = net
        self.register_buffer("mu", mu[CARB:CARB + 1].clone())
        self.register_buffer("sd", sd[CARB:CARB + 1].clone())

    def forward(self, x):
        return torch.relu(self.net(x)[:, CARB:CARB + 1] * self.sd + self.mu)


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--n5k", required=True)
    p.add_argument("--model", default="mobilenetv3_large_100")
    p.add_argument("--init", help="dish classifier state_dict to start the backbone from")
    p.add_argument("--epochs", type=int, default=40)
    p.add_argument("--lr", type=float, default=6e-4)
    p.add_argument("--bs", type=int, default=32)
    p.add_argument("--size", type=int, default=224)
    p.add_argument("--workers", type=int, default=7)
    p.add_argument("--mem", type=float, default=0.2)
    p.add_argument("--seed", type=int, default=0)
    p.add_argument("--out", required=True)
    a = p.parse_args()

    random.seed(a.seed)
    torch.manual_seed(a.seed)
    if torch.cuda.is_available():
        torch.cuda.set_per_process_memory_fraction(a.mem)
    dev = "cuda" if torch.cuda.is_available() else "cpu"
    meta = read_meta(a.n5k)
    have = {f[:-4] for f in os.listdir(os.path.join(a.n5k, "rgb")) if f.endswith(".png")}
    train_all = [i for i in split(a.n5k, "train") if i in have and i in meta]
    test = [i for i in split(a.n5k, "test") if i in have and i in meta]
    random.shuffle(train_all)
    nval = len(train_all) // 10
    val, train = train_all[:nval], train_all[nval:]
    ys = torch.tensor([[meta[i][k] for k in TARGETS] for i in train])
    mu, sd = ys.mean(0), ys.std(0)

    net = timm.create_model(a.model, pretrained=a.init is None, num_classes=101 if a.init else len(TARGETS))
    if a.init:
        net.load_state_dict(torch.load(a.init, map_location="cpu", weights_only=True))
        net.reset_classifier(len(TARGETS))
    cfg = timm.data.resolve_data_config({}, model=net)
    mean, std = list(cfg["mean"]), list(cfg["std"])
    resize = int(a.size * 256 / 224)
    tr_tf = T.Compose([
        Rot90(), T.RandomHorizontalFlip(), T.RandomResizedCrop(a.size, scale=(0.5, 1.0), ratio=(0.8, 1.25)),
        T.ColorJitter(0.3, 0.3, 0.2, 0.03), T.ToTensor(), T.Normalize(mean, std),
    ])
    ev_tf = T.Compose([T.Resize(resize), T.CenterCrop(a.size), T.ToTensor(), T.Normalize(mean, std)])
    tl = DataLoader(Dishes(a.n5k, train, meta, tr_tf, mu, sd), a.bs, shuffle=True, num_workers=a.workers,
                    drop_last=True, persistent_workers=True)
    vl = DataLoader(Dishes(a.n5k, val, meta, ev_tf, mu, sd), 64, num_workers=a.workers)
    sl = DataLoader(Dishes(a.n5k, test, meta, ev_tf, mu, sd), 64, num_workers=a.workers)

    net = net.to(dev)
    opt = torch.optim.AdamW(net.parameters(), lr=a.lr, weight_decay=0.05)
    steps = a.epochs * len(tl)
    w = torch.tensor([1.0, 1.0, 0.5, 2.0, 0.5], device=dev)
    mu_d, sd_d = mu.to(dev), sd.to(dev)

    def carb_mae(loader):
        net.eval()
        err, n, preds = 0.0, 0, []
        with torch.no_grad():
            for x, _, raw in loader:
                g = (net(x.to(dev)).float() * sd_d + mu_d)[:, CARB].clamp(min=0).cpu()
                err += (g - raw[:, CARB]).abs().sum().item()
                n += len(g)
                preds += g.tolist()
        net.train()
        return err / n, preds

    os.makedirs(a.out, exist_ok=True)
    best, step, log, t0 = math.inf, 0, [], time.time()
    for ep in range(a.epochs):
        for x, y, _ in tl:
            for g in opt.param_groups:
                g["lr"] = a.lr * 0.5 * (1 + math.cos(math.pi * step / steps))
            x, y = x.to(dev, non_blocking=True), y.to(dev, non_blocking=True)
            with torch.autocast(dev, torch.bfloat16):
                out = net(x).float()
            loss = (nn.functional.smooth_l1_loss(out, y, reduction="none", beta=0.5) * w).mean()
            opt.zero_grad(set_to_none=True)
            loss.backward()
            opt.step()
            step += 1
        v, _ = carb_mae(vl)
        log.append({"epoch": ep, "val_carb_mae": v, "sec": round(time.time() - t0)})
        print(json.dumps(log[-1]), flush=True)
        if v < best:
            best = v
            torch.save(net.state_dict(), os.path.join(a.out, "best.pt"))

    net.load_state_dict(torch.load(os.path.join(a.out, "best.pt"), map_location=dev, weights_only=True))
    test_mae, preds = carb_mae(sl)
    truth = [meta[i]["total_carb"] for i in test]
    mean_c = sum(truth) / len(truth)
    train_mean = float(mu[CARB])
    base = sum(abs(t - train_mean) for t in truth) / len(truth)
    within = sum(abs(p_ - t) <= 10 for p_, t in zip(preds, truth)) / len(truth)
    res = {
        "model": a.model, "init": a.init, "size": a.size, "resize": resize, "mean": mean, "std": std,
        "targets": TARGETS, "mu": mu.tolist(), "sd": sd.tolist(), "n_train": len(train), "n_val": len(val),
        "n_test": len(test), "test_carb_mae_g": test_mae, "test_carb_mean_g": mean_c,
        "test_carb_mae_pct_of_mean": 100 * test_mae / mean_c, "baseline_train_mean_mae_g": base,
        "test_within_10g": within, "log": log,
    }
    json.dump(res, open(os.path.join(a.out, "train.json"), "w"), indent=1)
    print(json.dumps({k: v for k, v in res.items() if k != "log"}))


if __name__ == "__main__":
    main()
