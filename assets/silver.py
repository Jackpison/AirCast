"""Turns the pictures from scenes.js into the silver ones with a golden sun: silver.py <folder with the PNGs>"""
import sys
from pathlib import Path

import numpy as np
from PIL import Image

SILVER = [(0, (6, 6, 7)), (.25, (32, 32, 34)), (.5, (92, 92, 94)), (.75, (178, 177, 174)), (1, (252, 250, 245))]
GOLD = [(0, (6, 5, 4)), (.22, (38, 24, 8)), (.45, (122, 74, 6)), (.68, (240, 170, 24)), (.86, (255, 214, 110)), (1, (255, 250, 236))]
W, H = 1600, 900
y, x = np.mgrid[0:H, 0:W]
x, y = x / W, y / H


def blob(cx, cy, rx, ry):
    return np.exp(-(((x - cx) / rx) ** 2 + ((y - cy) / ry) ** 2))


def shade(light, stops):
    return np.stack([np.interp(light, [s[0] for s in stops], [s[1][k] for s in stops]) for k in range(3)], -1)


# How much darker each picture gets, and where it stays golden
SCENES = {
    "lake": (1.05, lambda a: blob(.62, .44, .24, .13) + .9 * blob(.6, .72, .09, .3)),
    "race": (.8, lambda a: 1.3 * blob(.5, .33, .16, .3) * (y < .5)),
    "beach": (1.5, lambda a: np.clip((a[..., 0] - np.maximum(a[..., 1], a[..., 2])) * 3, 0, 1) * (a.max(-1) > .5) * (a[..., 1] < .55)),
    "aurora": (.72, lambda a: 1.3 * blob(.79, .62, .05, .08)),
}
out = Path(__file__).parent.parent / "docs/img"
for name, (gamma, golden) in SCENES.items():
    a = np.asarray(Image.open(Path(sys.argv[1]) / f"{name}.png").convert("RGB").resize((W, H))).astype(float) / 255
    light = a @ np.array([.36, .5, .14])
    low, high = np.percentile(light, [.5, 99.6])
    light = np.clip((light - low) / (high - low), 0, 1) ** gamma
    m = np.clip(golden(a), 0, 1)[..., None]
    mixed = (shade(light, SILVER) * (1 - m) + shade(light, GOLD) * m).clip(0, 255).astype("uint8")
    Image.fromarray(mixed).resize((960, 540), Image.LANCZOS).save(out / f"house-{name}.webp", quality=80)
