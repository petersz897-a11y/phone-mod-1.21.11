"""Draws the phone cases as pixel art in Minecraft's style: python icons/cases.py

A back is 16 x 32 pixels, seen from behind, in the colours of the animal that hangs on it (pets.py); the camera covers columns 1-7 and
rows 1-7 (to 9 on the rugged model). Written are one picture per case and one sheet with small pictures to choose from.
Order: as in PhoneCosmetics.java.
"""
import pathlib, random
from PIL import Image, ImageDraw
import pets

OUT = pathlib.Path(__file__).parent.parent / 'src/main/resources/assets/craftphone/textures/gui/cases'
W, H, SIZE, CELL = 16, 32, 512, 256
PIXEL, LEFT, TOP, TALLEST = CELL * 6.25 / 250, CELL * 32 / 250, CELL * 24 / 250, 96  # the small pictures: the proportions of Gfx.phoneCase


def rgb(colour): return tuple(int(colour[i:i + 2], 16) for i in (0, 2, 4))
def shade(c, k): return tuple(max(0, min(255, round(v * k))) for v in c)


class Case:
    def __init__(self, seed, *fur):
        self.r, self.back = random.Random(seed), {}
        self.fill(0, 0, W, H, *fur)

    def fill(self, x, y, w, h, *colours):
        """Every pixel is one of these shades, as on Minecraft's blocks."""
        for b in range(y, y + h):
            for a in range(x, x + w): self.back[a, b] = rgb(self.r.choice(colours))

    def hem(self, at, wave, *colours):
        """From a stepped line downwards another colour."""
        for a in range(W): self.fill(a, at - wave[a % len(wave)], 1, H - at + wave[a % len(wave)], *colours)

    def spots(self, n, colours, sizes=((2, 2), (3, 2), (2, 1))):
        for _ in range(n):
            w, h = self.r.choice(sizes)
            x, y = self.r.randrange(-1, W), self.r.randrange(H)
            for b in range(y, min(H, y + h)):
                for a in range(max(0, x), min(W, x + w)): self.back[a, b] = rgb(self.r.choice(colours.split()))


def skin():
    c = Case(3, '79B8F2', '74B3EE', '7EBCF4')
    c.hem(25, (0, 0, 1, 1, 1, 0, 0, -1), '6DAA3C', '629C34', '78B746')
    c.hem(28, (0, 1, 0, 0, -1, 0, 1, 0), '8A6240', '7C5636', '966C48')
    return c


def dog():
    c = Case(1, 'B4824F', 'AE7D4B', 'BA8855')
    c.hem(25, (0, 0, 1, 1, 0, -1, -1, 0), 'F0E3CE', 'EADBC4', 'F4E9D7')
    return c


def frog():
    c = Case(2, '6DB545', '66AD3F', '74BC4C')
    c.spots(13, '4F9133 488A2E')
    c.hem(26, (0, 1, 1, 0, 0, 0, -1, 0), 'DCEBAA', 'D5E5A1', 'E2F0B4')
    return c


def cat():
    c = Case(5, '9A9DA8', '9598A3', 'A0A3AE')
    for i, y in enumerate(range(2, 25, 4)): # tabby stripes from both edges
        for side in (0, 1):
            w = (6, 4, 5)[(i + side) % 3]
            c.fill(0 if side else W - w, y + side, w, 1, '62656F', '6A6D78')
            c.fill(0 if side else W - w + 1, y + 1 + side, w - 2, 1, '62656F', '6A6D78')
    c.hem(27, (0, 0, 1, 0, 0, 1, 1, 0), 'F6F6F4', 'ECECEA')
    return c


def panda():
    c = Case(6, 'F4F4EF', 'EEEEE8', 'FAFAF6')
    c.hem(20, (0, 0, 1, 1, 1, 1, 0, 0), '26262C', '202025', '2C2C33')
    return c


def bunny():
    c = Case(7, 'F8F4EF', 'F2ECE5', 'FCF9F6')
    c.spots(6, 'DDBF9C D5B590', ((4, 3), (3, 3), (5, 2)))
    c.hem(28, (0, 1, 1, 0), 'F8C3CE', 'F5B8C5')
    return c


def axolotl():
    c = Case(8, 'F9BFD7', 'F5B7D1', 'FCC8DD')
    c.spots(8, 'EE9DC2 EA93BB', ((1, 1), (2, 1), (2, 2)))
    c.hem(26, (0, 0, 1, 1, 0, -1, 0, 0), 'DC4886', 'D34280', 'E5558F')
    return c


def bee():
    c = Case(9, 'F6C445', 'F1BC3A', 'FACC52')
    for y in (11, 18, 25): c.fill(0, y, W, 4, '4A2C1A', '432716', '51311E')
    return c


def creeper():
    c = Case(12, '5FB551', '55AB48', '6BC05C', '5FB551', '55AB48', '7ACB6C', '459A3C')
    c.spots(10, '8FD383 82CB75', ((1, 1), (2, 1)))
    return c


def melon():
    c = Case(13, '7DBB38', '76B233', '85C340')
    for a in range(W):
        if a % 5 in (0, 1):
            for b in range(H): c.back[a + (b // 4 % 2 if a < W - 1 else 0), b] = rgb(c.r.choice(('4A8723', '427D1F', '52902A')))
    c.hem(26, (0, 0, 0, 0), 'E6F2B4', 'DFECAA')
    c.hem(27, (0, 0, 0, 0), 'EE4B42', 'E8443B', 'F2554B')
    for a in (2, 6, 10, 14): c.back[a, 29 + a // 4 % 2] = rgb('2B1512')
    return c


def ender():
    c = Case(14, '1B1722', '17131D', '201B28')
    for _ in range(30):
        x, y = c.r.randrange(W), int(H - 1 - c.r.random() ** 1.7 * H)
        c.back[x, y] = rgb(c.r.choice(('8A2FC0', 'B650E8', '5B1F86', '5B1F86', 'E07CFA')))
    return c


def magma():
    c = Case(15, '4A2018')
    points = [(x * 5.3 + c.r.uniform(0, 4.6), y * 4.6 + c.r.uniform(0, 4)) for x in range(-1, 4) for y in range(-1, 8)]
    for (x, y) in c.back:
        near = sorted(((x - a) ** 2 + (y - b) ** 2) ** .5 for a, b in points)
        gap = near[1] - near[0]
        c.back[x, y] = rgb(c.r.choice(('FFD65A', 'FFE88A', 'FDB93A')) if gap < .45 else c.r.choice(('F58A1F', 'E8741A')) if gap < 1.05 else c.r.choice(('4A2018', '3B1812', '57281D', '431C14')))
    return c


def cherry():
    c = Case(16, 'F7C3DE', 'F3BAD8', 'FACBE3')
    c.spots(22, 'FDE3EF FBDBEA', ((1, 1), (2, 1)))
    c.spots(9, 'E79CC3 E391BC', ((1, 1), (1, 2)))
    c.hem(28, (0, 1, 1, 1, 0, 0, 0, -1), '4E2E3C', '48293A', '573444')
    return c


CASES = [skin, dog, frog, cat, panda, bunny, axolotl, bee, creeper, melon, ender, magma, cherry]


def small(c, name):
    """The phone in its case as in the store: seen from behind, with the camera, and what hangs on it."""
    im = Image.new('RGBA', (CELL, CELL))
    d = ImageDraw.Draw(im)
    def dot(x, y, colour, k=1): d.rectangle((round(LEFT + x * PIXEL), round(TOP + y * PIXEL), round(LEFT + (x + k) * PIXEL) - 1, round(TOP + (y + k) * PIXEL) - 1), fill=colour)
    for (x, y), p in c.back.items():
        if (x in (0, 15)) + (y in (0, 31)) < 2: dot(x, y, shade(p, .86 if x == 15 or y == 31 else 1.05 if x == 0 or y == 0 else 1))
    for y in range(1, 8):
        for x in range(1, 8):
            if (x in (1, 7)) + (y in (1, 7)) < 2: dot(x, y, rgb('1B1E24'))
    for y in (2, 5):
        for a, b, p in ((2, 0, '0A0B0E'), (3, 0, '0A0B0E'), (2, 1, '0A0B0E'), (3, 1, '2C3568')): dot(a, y + b, rgb(p))
        dot(2, y, rgb('8FA0D8'))
    dot(6, 2, rgb('F3EACB'))
    arm = LEFT + W * PIXEL
    for k in range(5): d.rectangle((round(arm + k * 7), round(TOP + 12), round(arm + k * 7 + 6), round(TOP + 18)), fill=shade(c.back[15, 2], .8))
    hang = (round(arm + 31), round(TOP + 17))
    for k in range(4): d.rectangle((hang[0] - (1 if k % 2 else 3), hang[1] + k * 5, hang[0] + (1 if k % 2 else 3), hang[1] + k * 5 + 4), fill=rgb('C9CDD4' if k % 2 else '9BA1AB'))
    if name == 'skin': return im, (hang[0], hang[1] + 18)  # the game draws the player's own
    f = next(make for make in pets.FIGURES if make.__name__ == name)()
    im.alpha_composite(pets.picture(f, 0, -32, 12, TALLEST / max(f.size, 14), CELL, (hang[0], hang[1] + 18)))
    return im, None


if __name__ == '__main__':
    OUT.mkdir(parents=True, exist_ok=True)
    sheet = Image.new('RGBA', (4 * CELL, 4 * CELL))
    for i, make in enumerate(CASES):
        c, name = make(), make.__name__
        im = Image.new('RGB', (W, H))
        im.putdata([c.back[x, y] for y in range(H) for x in range(W)])
        im.resize((SIZE, SIZE), Image.NEAREST).save(OUT / f'{name}.png', optimize=True)
        sheet.paste(small(c, name)[0], (i % 4 * CELL, i // 4 * CELL))
    sheet.save(OUT / 'previews.png', optimize=True)
