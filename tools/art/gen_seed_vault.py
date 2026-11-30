#!/usr/bin/env python3
"""Seed Vault art: an oak seed-merchant's cabinet, two blocks tall, 3 x 3 small drawers per block.

Each drawer is kitbashed from oak planks (grain kept, framed by dark oak rails), with a brass label plate on its upper
part (the block entity renderer draws the stored species' seed icon onto it) and an iron cup pull under that. Sides
are panelled oak, the top is oak planks; the models add a moulded cornice over the upper block and a plinth under the
lower one.

Writes textures/block/seed_vault/{front,side,side_unassayed,side_assayed,top,trim}.png (side_unassayed / side_assayed: the lower left / right sides,
where pipes pull unassayed / assayed seeds only), models/block/seed_vault_{lower,upper}.json,
textures/item/seed_vault.png + models/item/seed_vault.json (a flat front-view icon) and blockstates/seed_vault.json.

Usage: python3 tools/art/gen_seed_vault.py [<assets/minecraft/textures dir>]
"""
import json
import os
import sys
from PIL import Image

SRC = sys.argv[1] if len(sys.argv) > 1 else '/home/claude/src/excalibur/pack/assets/minecraft/textures'
ASSETS = 'src/main/resources/assets/cultivar'
TEX = f'{ASSETS}/textures/block/seed_vault'


def load(path):
    return Image.open(f'{SRC}/{path}.png').convert('RGBA').crop((0, 0, 16, 16))


def lum(c):
    return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2]


def ramp(im):
    """The texture's colours, dark to light."""
    cs = sorted({im.getpixel((x, y))[:3] for y in range(16) for x in range(16)}, key=lum)
    return [c + (255,) for c in cs]


def shade(c, f):
    return tuple(max(0, min(255, round(v * f))) for v in c[:3]) + (255,)


def hexes(*cs):
    return [tuple(int(c[i:i + 2], 16) for i in (0, 2, 4)) + (255,) for c in cs]


BRASS = hexes('845125', 'ab7531', 'c4943d', 'd6b055', 'dfbe5e', 'f4df8d')  # spec §4 brass ramp
oak = load('block/oak_planks')
dark = ramp(load('block/dark_oak_planks'))
iron = ramp(load('block/iron_block'))
RAIL = (0, 5, 10, 15)  # frame lines; drawers are the 4 x 4 cells between them


def front():
    im = Image.new('RGBA', (16, 16))
    for y in range(16):
        for x in range(16):
            if x in RAIL or y in RAIL:
                lit = (x in RAIL and x < 15 and y not in RAIL) or y == 0
                im.putpixel((x, y), dark[len(dark) * 2 // 3] if lit else dark[len(dark) // 4])
            else:
                c = oak.getpixel((x, (y * 3) % 16))  # plank grain, offset so drawers don't line up
                cx, cy = (x - 1) % 5, (y - 1) % 5
                im.putpixel((x, y), shade(c, 0.86 if cy == 0 or cx == 0 else 0.62 if cy == 3 or cx == 3 else 0.74))  # oiled oak, darker than the carcass
    for ox in (1, 6, 11):
        for oy in (1, 6, 11):
            # Brass label plate across the drawer's top half, a lit top edge and a dark bottom.
            for dx in range(4):
                im.putpixel((ox + dx, oy), BRASS[4])
                im.putpixel((ox + dx, oy + 1), BRASS[2] if 0 < dx < 3 else BRASS[1])
            # Iron cup pull, centred under the plate.
            im.putpixel((ox + 1, oy + 3), shade(iron[len(iron) * 3 // 4], 0.62))
            im.putpixel((ox + 2, oy + 3), shade(iron[0], 0.45))
    return im


def side():
    im = Image.new('RGBA', (16, 16))
    for y in range(16):
        for x in range(16):
            if x in (0, 15) or y in (0, 15):
                im.putpixel((x, y), dark[len(dark) // 2 if x == 0 or y == 0 else len(dark) // 5])
            else:
                c = oak.getpixel((y, x))  # grain runs upright on the panels
                edge = x == 1 or y == 1
                im.putpixel((x, y), shade(c, 1.1 if edge else 0.82 if x == 14 or y == 14 else 0.95))
    return im


QUESTION = ((7, 5), (8, 5), (9, 5), (9, 6), (8, 7), (9, 7), (8, 9))
BANG = ((8, 5), (8, 6), (8, 7), (8, 9))


def marked_side(glyph):
    """A lower side panel with a small brass plaque: '?' (left: unassayed seeds only) or '!' (right: assayed only)."""
    im = side()
    for y in range(4, 11):
        for x in range(5, 11):
            edge = x == 5 or y == 4
            im.putpixel((x, y), BRASS[5] if edge else BRASS[1] if x == 10 or y == 10 else BRASS[3])
    ink = shade(dark[0], 0.7)
    for x, y in glyph:
        im.putpixel((x, y), ink)
    return im


def trim():
    """Cornice and plinth: dark oak, a lit bead along the top row."""
    im = Image.new('RGBA', (16, 16))
    for y in range(16):
        for x in range(16):
            i = [len(dark) - 1, len(dark) * 2 // 3, len(dark) // 2, len(dark) // 3][min(3, y % 4)]
            im.putpixel((x, y), dark[i])
    return im


os.makedirs(TEX, exist_ok=True)
front().save(f'{TEX}/front.png')
side().save(f'{TEX}/side.png')
marked_side(QUESTION).save(f'{TEX}/side_unassayed.png')
marked_side(BANG).save(f'{TEX}/side_assayed.png')
trim().save(f'{TEX}/trim.png')
oak.save(f'{TEX}/top.png')

T = {'front': 'cultivar:block/seed_vault/front', 'side': 'cultivar:block/seed_vault/side',
     'top': 'cultivar:block/seed_vault/top', 'marked': 'cultivar:block/seed_vault/side_unassayed',
     'marked_assayed': 'cultivar:block/seed_vault/side_assayed', 'trim': 'cultivar:block/seed_vault/trim',
     'particle': 'cultivar:block/seed_vault/side'}


def faces(up, down, uvs=None):
    f = {d: {'texture': '#side'} for d in ('east', 'west', 'south')}
    f['north'] = {'texture': '#front'}
    if up:
        f['up'] = {'texture': '#top'}
    if down:
        f['down'] = {'texture': '#top'}
    return f


def box(frm, to, tex='#trim'):
    return {'from': frm, 'to': to, 'faces': {d: {'texture': tex} for d in ('north', 'south', 'east', 'west', 'up', 'down')}}


lower_body = {'from': [0, 1, 0], 'to': [16, 16, 16], 'faces': faces(False, False)}
lower_body['faces']['east'] = {'texture': '#marked'}  # the left side seen from the front (the front is north)
lower_body['faces']['west'] = {'texture': '#marked_assayed'}  # the right side
for d in lower_body['faces'].values():
    pass
# The drawers fill the full front face; the body sits a pixel above the plinth, so remap its UVs to 0..16 regardless.
for d, f in lower_body['faces'].items():
    f['uv'] = [0, 0, 16, 16]
lower = {'parent': 'block/block', 'textures': T, 'elements': [
    box([0, 0, -0.5], [16, 1, 16]),
    lower_body,
]}
upper_body = {'from': [0, 0, 0], 'to': [16, 15, 16], 'faces': faces(False, False)}
for f in upper_body['faces'].values():
    f['uv'] = [0, 0, 16, 16]
upper = {'parent': 'block/block', 'textures': T, 'elements': [
    upper_body,
    box([-0.5, 15, -1], [16.5, 16, 16.5]),
    {'from': [0, 15.9, 0], 'to': [16, 16.1, 16], 'faces': {'up': {'texture': '#top'}}},
]}
os.makedirs(f'{ASSETS}/models/block', exist_ok=True)
json.dump(lower, open(f'{ASSETS}/models/block/seed_vault_lower.json', 'w'), indent=2)
json.dump(upper, open(f'{ASSETS}/models/block/seed_vault_upper.json', 'w'), indent=2)


def icon():
    """Inventory icon: the cabinet seen from the front, flat. Cornice on top, 3 x 4 drawers, plinth."""
    im = Image.new('RGBA', (16, 16), (0, 0, 0, 0))
    edge, rail, lit = dark[0], dark[len(dark) // 4], dark[len(dark) * 2 // 3]
    for x in range(2, 14):  # cornice, overhanging a pixel each side
        im.putpixel((x, 0), lit)
        im.putpixel((x, 1), rail)
    for y in range(2, 15):
        for x in range(3, 13):
            im.putpixel((x, y), rail)
    for x in range(3, 13):  # plinth
        im.putpixel((x, 15), edge)
    for y in range(2, 15):
        im.putpixel((3, y), lit)
        im.putpixel((12, y), edge)
    for top in (3, 6, 9, 12):
        for left in (4, 7, 10):
            w = 2
            for dx in range(w):
                im.putpixel((left + dx, top), BRASS[4] if dx == 0 else BRASS[2])      # label plate
                im.putpixel((left + dx, top + 1), shade(oak.getpixel((left + dx, top)), 0.74))
            im.putpixel((left + 1, top + 1), shade(iron[0], 0.45))                    # pull
    return im


os.makedirs(f'{ASSETS}/textures/item', exist_ok=True)
icon().save(f'{ASSETS}/textures/item/seed_vault.png')
item = {'parent': 'minecraft:item/generated', 'textures': {'layer0': 'cultivar:item/seed_vault'}}
os.makedirs(f'{ASSETS}/models/item', exist_ok=True)
json.dump(item, open(f'{ASSETS}/models/item/seed_vault.json', 'w'), indent=2)

ROT = {'north': 0, 'east': 90, 'south': 180, 'west': 270}
variants = {}
for half in ('lower', 'upper'):
    for facing, y in ROT.items():
        v = {'model': f'cultivar:block/seed_vault_{half}'}
        if y:
            v['y'] = y
        variants[f'facing={facing},half={half}'] = v
json.dump({'variants': variants}, open(f'{ASSETS}/blockstates/seed_vault.json', 'w'), indent=2)
