"""Draws the pixel art of the games: python icons/games.py [preview.png]

Every picture is 16x16, like Minecraft's own items. Chess pieces are drawn as their left half and mirrored; edges are shaded
from the upper left. Output: src/main/resources/assets/craftphone/textures/gui/games.png (128x128: white pieces, black pieces,
then X, O, light and dark planks).
"""
import pathlib, random, sys
from PIL import Image

OUT = pathlib.Path(__file__).resolve().parent.parent / 'src/main/resources/assets/craftphone/textures/gui/games.png'
E = '........'
HALF = {
    'K': [E, '.......#', '......#o', '.....#oo', '......#o', '..###.#o', '.#ooo##o', '.#oooooo', '.#oooooo', '..#ooooo', '...#oooo', '....####', '...#oooo', '..#ooooo', '..######', E],
    'Q': [E, '.......#', '.#....#o', '#o#...#o', '.#o#.#oo', '.#oo##oo', '..#ooooo', '..#ooooo', '...#oooo', '...#oooo', '....####', '....#ooo', '...#oooo', '..#ooooo', '..######', E],
    'R': [E, E, '..###.##', '..#o###o', '..#ooooo', '...#oooo', '....####', '....#ooo', '....#ooo', '....#ooo', '....#ooo', '....####', '...#oooo', '..#ooooo', '..######', E],
    'B': [E, '.......#', '......#o', '.......#', '......#o', '.....#oo', '....#ooo', '....#ooo', '....#ooo', '.....#oo', '.....###', '......#o', '....##oo', '..##oooo', '..######', E],
    'P': [E, E, E, '......##', '.....#oo', '....#ooo', '....#ooo', '.....#oo', '....####', '......#o', '......#o', '.....#oo', '....#ooo', '...#oooo', '...#####', E],
}
KNIGHT = ['................', '......#..#......', '.....#o##o#.....', '....#ooooooo#...', '...#oo#oooooo#..', '..#ooooooooooo#.', '.#oooooooooooo#.', '.#oo#ooo#ooooo#.',
          '..##.###oooooo#.', '......#ooooooo#.', '.....#ooooooo#..', '....#oooooooo#..', '....#oooooooo#..', '...#oooooooooo#.', '...############.', '................']
X = ['................', '.###........###.', '.#oo#......#oo#.', '.#ooo#....#ooo#.', '..#ooo#..#ooo#..', '...#ooo##ooo#...', '....#oooooo#....', '.....#oooo#.....',
     '.....#oooo#.....', '....#oooooo#....', '...#ooo##ooo#...', '..#ooo#..#ooo#..', '.#ooo#....#ooo#.', '.#oo#......#oo#.', '.###........###.', '................']
O = ['................', '.....######.....', '...##oooooo##...', '..#oooooooooo#..', '..#ooo####ooo#..', '.#ooo#....#ooo#.', '.#oo#......#oo#.', '.#oo#......#oo#.',
     '.#oo#......#oo#.', '.#oo#......#oo#.', '.#ooo#....#ooo#.', '..#ooo####ooo#..', '..#oooooooooo#..', '...##oooooo##...', '.....######.....', '................']
# outline, light edge, body, dark edge
WHITE, BLACK = ('#4a3520', '#ffffff', '#f3e7cf', '#cdb78f'), ('#0c0b10', '#7b7488', '#4b4656', '#2d2936')
RED, BLUE = ('#5c1010', '#ff8f80', '#e23b32', '#a81f1f'), ('#0b4a55', '#c4fff8', '#4aedd9', '#1fa79a')


def rgb(c): return tuple(int(c[i:i + 2], 16) for i in (1, 3, 5)) + (255,)


def sprite(rows, pal):
    im = Image.new('RGBA', (16, 16))
    at = lambda x, y: rows[y][x] if 0 <= x < 16 and 0 <= y < 16 else '.'
    for y in range(16):
        for x in range(16):
            c = at(x, y)
            if c == '#': im.putpixel((x, y), rgb(pal[0]))
            if c == 'o':
                light, dark = at(x - 1, y) == '#' or at(x, y - 1) == '#', at(x + 1, y) == '#' or at(x, y + 1) == '#'
                im.putpixel((x, y), rgb(pal[3] if dark else pal[1] if light else pal[2]))
    return im


def planks(base, seam, grain, seed):
    r, im = random.Random(seed), Image.new('RGBA', (16, 16), rgb(base))
    for board in range(4):
        for y in range(3):
            x = r.randrange(16)
            for _ in range(r.randrange(3, 6)):
                for i in range(r.randrange(2, 6)): im.putpixel(((x + i) % 16, board * 4 + y), rgb(grain))
                x += r.randrange(5, 11)
        for x in range(16): im.putpixel((x, board * 4 + 3), rgb(seam))
        for y in range(3): im.putpixel(((board * 7 + 3) % 16, board * 4 + y), rgb(seam))
    return im


def pieces(pal):
    out = []
    for p in 'KQRBNP':
        rows = KNIGHT if p == 'N' else [h + h[::-1] for h in HALF[p]]
        out.append(sprite(rows, pal))
    return out


rows = [pieces(WHITE), pieces(BLACK), [sprite(X, RED), sprite(O, BLUE), planks('#d9c293', '#c7ad79', '#e3cfa4', 1), planks('#8a6238', '#74502c', '#966d41', 2)]]
sheet = Image.new('RGBA', (128, 128))
for y, row in enumerate(rows):
    for x, im in enumerate(row): sheet.paste(im, (x * 16, y * 16))
OUT.parent.mkdir(parents=True, exist_ok=True)
sheet.save(OUT, optimize=True)
if len(sys.argv) > 1:
    big = Image.new('RGBA', (8 * 16, 4 * 16))
    for y in range(4):
        for x in range(8): big.paste(rows[2][2 + (x + y) % 2], (x * 16, y * 16))
    for y, r in enumerate(rows[:2] + [rows[2][:2]]):
        for x, im in enumerate(r): big.alpha_composite(im, (x * 16, y * 16))
    big.resize((1024, 512), Image.NEAREST).save(sys.argv[1])
