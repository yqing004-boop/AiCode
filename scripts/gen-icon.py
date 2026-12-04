#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""生成 Ai Lite 图标全套（PIL 手绘，可复现）。

输出：
  app/src/main/res/mipmap-*/ic_launcher{,_round,_foreground}.webp
  art/ic_launcher_source.webp
  docs/icon.webp
  app/src/main/res/values/ic_launcher_background.xml
跑完即可删除本脚本。
"""
import os
from pathlib import Path
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parent.parent
S = 1024
BG = (17, 24, 39, 255)      # #111827
BG_HEX = "#111827"
C1 = (52, 211, 153)         # #34D399
C2 = (34, 211, 238)         # #22D3EE


def gradient(size: int) -> Image.Image:
    im = Image.new("RGB", (size, size))
    px = im.load()
    n = float(size - 1)
    for y in range(size):
        for x in range(size):
            t = (x + y) / (2.0 * n)
            px[x, y] = (
                int(C1[0] + (C2[0] - C1[0]) * t),
                int(C1[1] + (C2[1] - C1[1]) * t),
                int(C1[2] + (C2[2] - C1[2]) * t),
            )
    return im


def mark_mask(size: int, scale: float = 1.0) -> Image.Image:
    m = Image.new("L", (size, size), 0)
    d = ImageDraw.Draw(m)
    c = size / 2.0
    h = size * 0.46 * scale
    w = size * 0.40 * scale
    stroke = size * 0.145 * scale
    r = stroke * 0.5
    left = c - w / 2
    top = c - h / 2
    d.rounded_rectangle([left, top, left + stroke, top + h], radius=r, fill=255)
    d.rounded_rectangle([left, top + h - stroke, left + w, top + h], radius=r, fill=255)
    dr = size * 0.070 * scale
    dcx = left + w * 0.94
    dcy = top + h * 0.08
    d.ellipse([dcx - dr, dcy - dr, dcx + dr, dcy + dr], fill=255)
    return m


def main() -> int:
    grad = gradient(S)

    base = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    ImageDraw.Draw(base).rounded_rectangle([0, 0, S - 1, S - 1], radius=int(S * 0.225), fill=BG)
    base.paste(grad, (0, 0), mark_mask(S))

    circle = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    ImageDraw.Draw(circle).ellipse([0, 0, S - 1, S - 1], fill=BG)
    circle.paste(grad, (0, 0), mark_mask(S))

    fg = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    fg.paste(grad, (0, 0), mark_mask(S, 0.76))

    dens = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
    for name, px in dens.items():
        out = ROOT / "app/src/main/res" / f"mipmap-{name}"
        out.mkdir(parents=True, exist_ok=True)
        base.resize((px, px), Image.LANCZOS).save(out / "ic_launcher.webp", "WEBP", lossless=True)
        circle.resize((px, px), Image.LANCZOS).save(out / "ic_launcher_round.webp", "WEBP", lossless=True)
        fgpx = int(round(px * 2.25))
        fg.resize((fgpx, fgpx), Image.LANCZOS).save(out / "ic_launcher_foreground.webp", "WEBP", lossless=True)
        print(f"{name}: icon {px}px, foreground {fgpx}px")

    for rel, img in (("art/ic_launcher_source.webp", base), ("docs/icon.webp", base)):
        p = ROOT / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        img.save(p, "WEBP", lossless=True)
        print(f"wrote {rel}")

    bg = ROOT / "app/src/main/res/values/ic_launcher_background.xml"
    bg.write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<resources>\n'
        f'    <color name="ic_launcher_background">{BG_HEX}</color>\n'
        '</resources>\n',
        encoding="utf-8",
    )
    print("wrote ic_launcher_background.xml")

    print("ICON DONE")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
