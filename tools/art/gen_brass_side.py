#!/usr/bin/env python3
"""block/assayer/brass_side.png: the Assayers' and Trial Bed's side in brass, from andesite_side.png on the brass ramp.

Slagworks has no Mechanical Crafter yet, so the crafter side texture the brass models used on 1.21.1 isn't there.
Usage: python3 tools/art/gen_brass_side.py [textures dir]
"""
import pathlib
import sys

from PIL import Image

TEX = pathlib.Path(sys.argv[1]) if len(sys.argv) > 1 else \
    pathlib.Path(__file__).resolve().parents[2] / 'src/main/resources/assets/cultivar/textures'
BRASS = [(0x84, 0x51, 0x25), (0xab, 0x75, 0x31), (0xc4, 0x94, 0x3d), (0xd6, 0xb0, 0x55), (0xea, 0xcd, 0x74), (0xf4, 0xdf, 0x8d)]

im = Image.open(TEX / 'block/assayer/andesite_side.png').convert('RGBA')
greys = [p[1] for p in (im.getpixel((x, y)) for x in range(16) for y in range(16)) if p[3] and max(p[:3]) - min(p[:3]) < 16]
lo, hi = min(greys), max(greys)
for y in range(16):
    for x in range(16):
        r, g, b, a = im.getpixel((x, y))
        if a and max(r, g, b) - min(r, g, b) < 16:  # the casing; the dark wood and the window stay
            im.putpixel((x, y), BRASS[min(5, (g - lo) * 6 // (hi - lo + 1))] + (a,))
im.save(TEX / 'block/assayer/brass_side.png')
