"""Draws the mod's logo (512, 128 and 64 pixels) and the 16x16 phone item in the same colours. Run: python icons/logo.py"""
from pathlib import Path
from PIL import Image, ImageDraw

ASSETS = Path(__file__).parent.parent / 'src/main/resources/assets/craftphone'
S = 2048  # drawn large, scaled down for smooth edges
TOP, BOTTOM = (92, 141, 255), (108, 71, 232)
APPS = [(52, 211, 120), (255, 184, 58), (255, 99, 110), (74, 158, 255)]
BODY, SCREEN = (20, 24, 38), (244, 247, 255)


def gradient():
    strip = Image.new('RGB', (1, S))
    for y in range(S):
        k = y / (S - 1)
        strip.putpixel((0, y), tuple(round(a + (b - a) * k) for a, b in zip(TOP, BOTTOM)))
    return strip.resize((S, S))


def logo():
    mask = Image.new('L', (S, S), 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, S - 1, S - 1), 450, fill=255)
    out = Image.new('RGBA', (S, S), (0, 0, 0, 0))
    out.paste(gradient(), (0, 0), mask)
    d = ImageDraw.Draw(out)
    d.rounded_rectangle((530, 190, 1518, 1858), 210, fill=BODY)
    d.rounded_rectangle((610, 270, 1438, 1778), 140, fill=SCREEN)
    d.rounded_rectangle((874, 340, 1174, 424), 42, fill=BODY)
    for i, colour in enumerate(APPS):
        x, y = 702 + (i % 2) * 344, 590 + (i // 2) * 344
        d.rounded_rectangle((x, y, x + 300, y + 300), 76, fill=colour)
    d.rounded_rectangle((824, 1600, 1224, 1668), 34, fill=BODY)
    return out


def item():
    img = Image.new('RGBA', (16, 16), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rectangle((4, 0, 11, 15), fill=BODY)
    for corner in ((4, 0), (11, 0), (4, 15), (11, 15)):
        img.putpixel(corner, (0, 0, 0, 0))
    d.line((4, 1, 4, 14), fill=(58, 66, 96))   # light edge on the left, as vanilla items have
    d.rectangle((5, 2, 10, 13), fill=SCREEN)
    d.line((5, 13, 10, 13), fill=(200, 208, 232))
    for i, colour in enumerate(APPS):
        x, y = 5 + (i % 2) * 4, 4 + (i // 2) * 4
        d.rectangle((x, y, x + 1, y + 1), fill=colour)
    d.line((7, 12, 8, 12), fill=BODY)
    return img


big = logo()
for size, name in ((512, 'icon.png'), (128, 'icon_128.png'), (64, 'icon_64.png')):
    big.resize((size, size), Image.LANCZOS).save(ASSETS / name, optimize=True)
item().save(ASSETS / 'textures/item/phone.png')
