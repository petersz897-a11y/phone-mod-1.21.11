"""Draws the white symbols of the phone's buttons: a 128x128 sheet of 32x32 cells. The order is the one in Gfx.SYMBOLS. Run: python icons/symbols.py"""
import math
import pathlib
from PIL import Image, ImageDraw

OUT = pathlib.Path(__file__).parent.parent / 'src/main/resources/assets/craftphone/textures/gui/symbols.png'
K = 8  # drawn larger, then scaled down for smooth edges
W = 3.4  # thickness of the lines


def cell(draw):
    im = Image.new('L', (32 * K, 32 * K))
    d = ImageDraw.Draw(im)

    def line(*pts):
        p = [(x * K, y * K) for x, y in pts]
        d.line(p, fill=255, width=round(W * K), joint='curve')
        for x, y in p[0], p[-1]:
            r = W * K / 2
            d.ellipse((x - r, y - r, x + r, y + r), fill=255)
    draw(d, line)
    return im.resize((32, 32), Image.LANCZOS)


def star(d, line):
    pts = [(16 + (11 if i % 2 == 0 else 4.8) * math.sin(math.pi * i / 5), 17 - (11 if i % 2 == 0 else 4.8) * math.cos(math.pi * i / 5)) for i in range(11)]
    line(*pts)


def reload(d, line):
    r, c = 9, 16
    line(*[(c + r * math.cos(math.radians(a)), c + r * math.sin(math.radians(a))) for a in range(-20, 271, 6)])
    d.polygon([(x * K, y * K) for x, y in ((14.5, 1.5), (22.5, 7), (14.5, 12.5))], fill=255)


def flip(d, line):
    for turn in 0, 180:
        at = lambda a, r: (16 + r * math.cos(math.radians(a + turn)), 16 + r * math.sin(math.radians(a + turn)))
        line(*[at(a, 10) for a in range(200, 321, 6)])
        d.polygon([(x * K, y * K) for x, y in (at(318, 4.5), at(318, 15.5), at(354, 10.5))], fill=255)


SYMBOLS = [
    lambda d, line: line((20, 7), (11, 16), (20, 25)),  # <
    lambda d, line: line((12, 7), (21, 16), (12, 25)),  # >
    lambda d, line: (line((9, 9), (23, 23)), line((23, 9), (9, 23))),  # x
    reload,
    lambda d, line: (line((5, 16), (16, 6), (27, 16)), line((9, 15), (9, 26), (23, 26), (23, 15))),  # home
    star,
    lambda d, line: (line((18, 6), (26, 6), (26, 14)), line((26, 6), (18, 14)), line((14, 26), (6, 26), (6, 18)), line((6, 26), (14, 18))),  # full screen
    lambda d, line: (line((7, 9), (25, 9)), line((7, 16), (25, 16)), line((7, 23), (25, 23))),  # menu
    lambda d, line: (d.arc([x * K for x in (1.5, 8, 30.5, 37)], 218, 322, fill=255, width=round(W * K)), d.arc([x * K for x in (1.5, -5, 30.5, 24)], 38, 142, fill=255, width=round(W * K)),
                     d.ellipse([x * K for x in (11.5, 11.5, 20.5, 20.5)], fill=255)),  # an eye: turn your view
    flip,
]

if __name__ == '__main__':
    sheet = Image.new('L', (128, 128))
    for i, s in enumerate(SYMBOLS):
        sheet.paste(cell(s), (i % 4 * 32, i // 4 * 32))
    out = Image.new('RGBA', (128, 128), (255, 255, 255, 0))
    out.putalpha(sheet)
    OUT.parent.mkdir(parents=True, exist_ok=True)
    out.save(OUT, optimize=True)
