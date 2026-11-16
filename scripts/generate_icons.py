#!/usr/bin/env python3
"""Reproduce LogNekko's original geometric terminal icon (requires Pillow)."""
from pathlib import Path
from PIL import Image, ImageDraw

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT / "desktopApp/icons"
OUT.mkdir(parents=True, exist_ok=True)
size = 1024
image = Image.new("RGBA", (size, size), (0, 0, 0, 0))
draw = ImageDraw.Draw(image)
draw.rounded_rectangle((64, 64, 960, 960), radius=204, fill="#123C30")
draw.rounded_rectangle((86, 86, 938, 938), radius=182, outline="#2C6954", width=5)
# Terminal prompt + caret, recognizable even in a small dock icon.
draw.line([(286, 354), (450, 512), (286, 670)], fill="#93EFCA", width=70, joint="curve")
draw.rounded_rectangle((512, 628, 750, 690), radius=22, fill="#93EFCA")
image.save(OUT / "lognekko.png")
image.save(OUT / "lognekko.ico", sizes=[(16,16),(24,24),(32,32),(48,48),(64,64),(128,128),(256,256)])
image.save(OUT / "lognekko.icns")
assert image.size == (1024,1024)
print("Generated original LogNekko icons: PNG, ICO, ICNS")
