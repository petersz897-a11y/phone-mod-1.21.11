"""Builds the figures that hang on the phone cases: python icons/pets.py [preview.png]

Each is a little Minecraft-style model of our own: boxes of whole pixels with a pixel texture, in parts that move. Space: one unit
is a pixel, y up, the figure looks towards +z, its feet are at 0 and it hangs by a point on its head. Written are one texture per figure
and pets.txt (read by PhonePet.java):
  figure <case> <how many of its pixels are a tenth of a block> <the height it hangs by>
  part <number of its parent or -1> <the point it turns around>
  move <axis rx ry rz x y z> <swing wag pose fall> <how far> <seconds> <phase> <seconds between two times>
  box <place in the texture> <corner> <size> <puffed up by> <all, wide or slim: for the arms of the player's skin>
Boxes unfold in the texture as Minecraft's do.
"""
import math, pathlib, random, sys
from PIL import Image

OUT = pathlib.Path(__file__).parent.parent / 'src/main/resources/assets/craftphone/textures/gui/cases'
N, UP = 64, 8  # a texture has 64 x 64 pixels, each drawn 8 x 8 large, so that smooth filtering keeps them square
FACES = ('left', 'front', 'right', 'back', 'top', 'bottom')  # left and right as seen from the front


def rgb(c): return tuple(int(c[i:i + 2], 16) for i in (0, 2, 4))


class Figure:
    def __init__(self, name, seed, size, hook):
        self.name, self.r, self.size, self.hook = name, random.Random(seed), size, hook
        self.im, self.x, self.y, self.row = Image.new('RGB', (N, N)), 0, 0, 0
        self.parts = []

    def part(self, pivot, *moves, on=-1):
        self.parts.append((on, pivot, moves, []))
        return len(self.parts) - 1

    def box(self, x, y, z, w, h, d, colours, art=None, puff=0, **faces):
        """faces: rows of letters for a face, from its upper left corner; art: what the letters are. sides, ends and all stand for several."""
        fw, fh = 2 * (w + d), h + d
        if self.x + fw > N: self.x, self.y, self.row = 0, self.y + self.row, 0
        assert self.y + fh <= N, self.name + ': the texture is full'
        u, v = self.x, self.y
        self.x, self.row = u + fw, max(self.row, fh)
        for b in range(v, v + fh):
            for a in range(u, u + fw): self.im.putpixel((a, b), rgb(self.r.choice(colours.split())))
        at = {'top': (u + d, v, w, d), 'bottom': (u + d + w, v, w, d), 'left': (u, v + d, d, h), 'front': (u + d, v + d, w, h), 'right': (u + d + w, v + d, d, h), 'back': (u + 2 * d + w, v + d, w, h)}
        for name, rows in faces.items():
            for face in {'sides': ('left', 'right'), 'ends': ('front', 'back'), 'around': FACES[:4], 'all': FACES}.get(name, (name,)):
                a0, b0, fw, fh = at[face]
                for b, row in enumerate(rows.split()):
                    for a, letter in enumerate(row[::-1] if face == 'right' and name != 'right' else row):  # the right side mirrors the left one
                        if letter in (art or {}) and a < fw and b < fh: self.im.putpixel((a0 + a, b0 + b), rgb(self.r.choice(art[letter].split())))
        self.parts[-1][3].append((u, v, x, y, z, w, h, d, puff, 'all'))

    def skin(self, u, v, x, y, z, w, h, d, puff=0, kind='all'):
        self.parts[-1][3].append((u, v, x, y, z, w, h, d, puff, kind))


def swing(axis, far, seconds, phase=0): return axis, 'swing', far, seconds, phase, 0
def wag(axis, far, seconds, every, phase=0): return axis, 'wag', far, seconds, phase, every
def pose(axis, far, hold, every, phase=0): return axis, 'pose', far, hold, phase, every
def fall(axis, far, seconds, phase=0): return axis, 'fall', far, seconds, phase, 0


def skin():
    f = Figure('skin', 1, 21, 32)
    f.part((0, 0, 0))
    f.part((0, 12, 0), swing('rz', 1.5, 3), on=0)
    f.skin(16, 16, -4, 12, -2, 8, 12, 4); f.skin(16, 32, -4, 12, -2, 8, 12, 4, .25)
    f.part((0, 24, 0), pose('ry', 24, 2.2, 7), pose('rz', -9, 1.4, 9, .5), swing('rx', 2, 3.2), on=1)
    f.skin(0, 0, -4, 24, -4, 8, 8, 8); f.skin(32, 0, -4, 24, -4, 8, 8, 8, .5)
    f.part((-5, 22, 0), swing('rx', 16, 2.4), swing('rz', -3, 3), on=1)
    for kind, x, w in (('wide', -8, 4), ('slim', -7, 3)): f.skin(40, 16, x, 12, -2, w, 12, 4, 0, kind); f.skin(40, 32, x, 12, -2, w, 12, 4, .25, kind)
    f.part((5, 22, 0), swing('rx', -12, 2.4), pose('rz', 150, 2.6, 8, .3), wag('rz', 14, .45, 8, .27), on=1)  # waves
    for kind, w in (('wide', 4), ('slim', 3)): f.skin(32, 48, 4, 12, -2, w, 12, 4, 0, kind); f.skin(48, 48, 4, 12, -2, w, 12, 4, .25, kind)
    f.part((-2, 12, 0), swing('rx', -14, 2.4), on=0)
    f.skin(0, 16, -4, 0, -2, 4, 12, 4); f.skin(0, 32, -4, 0, -2, 4, 12, 4, .25)
    f.part((2, 12, 0), swing('rx', 14, 2.4), on=0)
    f.skin(16, 48, 0, 0, -2, 4, 12, 4); f.skin(0, 48, 0, 0, -2, 4, 12, 4, .25)
    return f


def legs(f, colours, places, h, far=9, seconds=1.6, art=None, **faces):
    for i, (x, z) in enumerate(places):
        f.part((x + 1, h, z + 1), swing('rx', far if i in (0, 3) else -far, seconds), on=0)
        f.box(x, 0, z, 2, h, 2, colours, art, **faces)


def dog():
    fur, dark, cream = 'B4824F AB7A48 BD8C59', '7E5230 74492A 885A36', 'F0E3CE E6D6BD'
    f = Figure('dog', 2, 15, 15)
    f.part((0, 0, 0))
    f.part((0, 3, -2), on=0)
    f.box(-3, 3, -6, 6, 5, 8, fur, {'D': dark, 'C': cream}, top='.DDDD. DDDDDD DDDDDD .DDDD. ..DD.. ..DD.. ...... ......', front='...... .CCCC. .CCCC. .CCCC. ..CC..', bottom='CCCCCC ' * 8)
    f.part((0, 7.5, 1.5), on=1)
    f.box(-3, 7, .5, 6, 1, 2, 'D23A3A C22B2B')  # the collar
    f.box(-1, 5.5, 2.5, 2, 2, 1, 'FBDB4B F0C030', {'O': 'C98A1C'}, front='.. .O')
    f.part((0, 9, 1), pose('rz', 17, 1.8, 6), swing('rx', 3, 1.8), on=1)
    f.box(-4, 8, 0, 8, 7, 6, fur, {'D': dark, 'K': '1A1210', 'W': 'FFFFFF', 'C': cream}, front='DDDCCDDD .DDCCDD. .WKCCKW. .KKCCKK. ...CC... ..CCCC.. ..CCCC..', top='DDDDDDDD ' * 5 + 'DDDCCDDD', back='DDDDDDDD DDDDDDDD DDDDDDDD .DDDDDD.', sides='DDDDD. DDDD.. DD....')
    f.box(-2, 8, 6, 4, 3, 2, cream, {'K': '1A1210', 'N': '4A3A33', 'P': 'F0808C'}, front='.KK. .NN. .PP.', top='.KK. ....')
    f.part((-4, 14.5, 3), swing('rz', -6, 1.8), on=3)
    f.box(-5, 9.5, 1.5, 1, 5, 3, dark)
    f.part((4, 14.5, 3), swing('rz', 6, 1.8), on=3)
    f.box(4, 9.5, 1.5, 1, 5, 3, dark)
    f.part((0, 7, -6), wag('rz', 34, .42, 3.2), ('rx', 'pose', 0, 1, 0, 1), on=1)
    f.box(-1, 6.5, -8, 2, 5, 2, fur, {'C': cream}, around='CC CC')
    legs(f, fur, ((-3, 0), (1, 0), (-3, -6), (1, -6)), 3, art={'C': cream}, around='.. CC CC', bottom='CC CC')
    return f


def frog():
    skin_, dark, belly = '6DB545 62A83C 78C050', '3F7E2A 47892F', 'DCEBAA D2E29C'
    f = Figure('frog', 3, 12, 11)
    f.part((0, 0, 0), pose('y', 2.2, .55, 4.2), pose('rx', -9, .55, 4.2))
    f.box(-4, 1, -4, 8, 4, 9, skin_, {'D': dark, 'B': belly, 'K': '2B5A1C'}, top='..DD.... ..DD..D. ........ .D...... .DD..DD. .....DD. ..D..... ........ ........', front='........ KKKKKKKK BBBBBBBB BBBBBBBB', sides='.DD...... ........K ..DD..BBB BBBBBBBBB', bottom='BBBBBBBB ' * 9)
    f.box(-4, 5, -2, 8, 2, 7, skin_, {'D': dark}, top='.DD..... .DD...D. ......D. ...DD...', front='........ .D....D.')
    f.part((0, 2, 5), swing('z', .55, 1.1), on=0)
    f.box(-3, .9, 4, 6, 2, 1, belly)  # its throat
    for s in (-1, 1):
        f.part((3 * s, 7, 3), on=0)
        f.box(-4 if s < 0 else 1, 7, 1, 3, 3, 3, skin_, {'Y': 'FFE58A FFDC70', 'K': '15180F'}, front='YYY YKK YKK' if s < 0 else 'YYY KKY KKY', sides='... YYY .YY')
    for s in (-1, 1):
        f.part((4 * s, 4, -2), pose('rx', 30, .55, 4.2), on=0)
        f.box(-6 if s < 0 else 4, 0, -5, 2, 4, 5, skin_, {'D': dark}, sides='.DD.. ..... .DD..')
        f.box(-7 if s < 0 else 3, 0, 0, 4, 1, 2, 'F39A48 E98B38')
        f.part((4 * s, 3, 3), pose('rx', -35, .55, 4.2), on=0)
        f.box(-5.5 if s < 0 else 3.5, 0, 3, 2, 3, 2, skin_, {'O': 'F39A48 E98B38'}, around='.. .. OO')
    return f


def cat():
    fur, dark, white = '9A9DA8 9093 A4A7B1'.replace('9093', '9093A0'), '5D606C 666975', 'F6F6F4 ECECEA'
    f = Figure('cat', 4, 15, 14)
    f.part((0, 0, 0))
    f.part((0, 3, -2), on=0)
    f.box(-2.5, 3, -7, 5, 5, 8, fur, {'D': dark, 'W': white}, top='DDDDD ..... DDDDD ..... DDDDD ..... .DDD. .....', sides='D.D.D.D. D.D.D.D. D...D... ........ WWWWWWWW', front='.WWW. ' * 5, bottom='WWWWW ' * 8)
    f.part((0, 8, 1), on=1)
    f.box(-3, 7, 0, 6, 1, 2, '3F7BE0 356CD0')
    f.box(-.5, 5.8, 2, 1, 1, 1, 'FFE04F')
    f.part((0, 9, 1), pose('ry', 26, 2.2, 7.5), pose('rz', -12, 1.5, 9, .55), on=1)
    f.box(-4, 8, 0, 8, 6, 6, fur, {'D': dark, 'G': '9BE564 86D24F', 'K': '12160E', 'W': white, 'P': 'F48FA0'}, front='..D..D.. ..D..D.. GKG..GKG .KG..GK. ..WPPW.. .WWWWWW.', top='..D..D.. ' * 4, sides='.DDD.. ...... .DDD.. ......', back='..D..D.. ' * 2)
    f.box(-1.5, 8, 6, 3, 2, 1, white, {'P': 'F48FA0', 'K': '6B5A5E'}, front='.P. K.K')
    for s in (-1, 1):
        f.part((2.5 * s, 14, 3), wag('rz', 11, .3, 5, .2 if s < 0 else .6), on=3)
        x = -4 if s < 0 else 1
        f.box(x, 14, 2, 3, 1, 2, fur, {'P': 'F4A3B0'}, front='.P.')
        f.box(x if s < 0 else x + 1, 15, 2, 2, 1, 2, fur, {'P': 'F4A3B0'}, front='.P' if s < 0 else 'P.')
        f.box(x if s < 0 else x + 2, 16, 2, 1, 1, 2, dark)
    f.part((0, 7, -7), swing('rz', 16, 2.6), swing('rx', 7, 3.4), on=1)
    f.box(-1, 6, -9, 2, 6, 2, fur, {'D': dark}, around='.. DD .. DD ..')
    f.part((0, 12, -8), swing('rz', 26, 2.6, -.14), on=len(f.parts) - 1)
    f.box(-1, 12, -9, 2, 4, 2, fur, {'D': dark, 'W': white}, around='WW WW .. DD', top='WW WW')
    legs(f, fur, ((-2.5, -1), (.5, -1), (-2.5, -7), (.5, -7)), 3, 7, 2.2, {'W': white}, around='.. WW WW', bottom='WW WW')
    return f


def panda():
    white, black = 'F6F6F1 ECECE6 FBFBF8', '26262C 1F1F24 2D2D34'
    f = Figure('panda', 5, 15, 16)
    f.part((0, 0, 0))
    f.part((0, 2, 0), swing('rz', 3, 2.8), on=0)
    f.box(-4, 1, -3, 8, 8, 6, white, {'K': black}, around='KKKKKKKK KKKKKKKK KKKKKKKK', top='KKKKKKKK ' * 6)
    f.part((0, 9, 0), swing('rx', 5, .8), pose('rz', 13, 2, 7), on=1)
    f.box(-4.5, 8.5, -3, 9, 7, 7, white, {'K': black, 'W': 'FFFFFF', 'B': '0A0A0C'}, front='......... ......... .KK...KK. KWB...BWK KBB...BBK .K.....K. .........')
    f.box(-2, 8.5, 4, 4, 3, 1, 'FFFFFF F6F6F2', {'K': black}, front='.KK. .... K..K')
    for s in (-1, 1):
        f.part((3.5 * s, 15, 0), wag('rz', 8, .35, 6, .5), on=2)
        f.box(-5.5 if s < 0 else 2.5, 14, -1, 3, 3, 2, black)
    f.part((-4, 8, 1), swing('rx', 6, 1.6), on=1)
    f.box(-5.5, 3, 0, 2, 5, 3, black)
    f.part((4, 7, 1), ('rx', 'swing', 10, .8, 0, 0), on=1)
    f.box(3.5, 5, 1, 2, 3, 6, black)
    f.box(3.7, 1, 6, 2, 13, 2, '86BE4A 7AB23F', {'D': '4F7E28', 'L': 'A8DB68'}, around='L. L. DD L. L. L. DD L. L. DD L. L. L.')
    f.box(1, 12, 6.5, 3, 1, 1, '5FA335 549530')
    f.box(5.5, 9, 6.5, 2, 1, 1, '5FA335 549530')
    for s in (-1, 1):
        f.part((3 * s, 2, 2), swing('rx', 7 * s, 1.6), on=0)
        f.box(-5 if s < 0 else 1.5, 0, 1, 3, 3, 5, black, {'P': '7C6A70'}, front='... .P. ...')
    return f


def bunny():
    fur, tan, pink = 'F8F4EF F0EAE3 FDFBF8', 'CDA982 C39D76', 'F5AFBD ECA0AF'
    f = Figure('bunny', 6, 16, 12)
    f.part((0, 0, 0), pose('y', 2, .5, 3.4), pose('rx', -6, .5, 3.4))
    f.box(-3, 1, -5, 6, 6, 7, fur, {'T': tan}, top='.TTT.. TTTT.. TTT... ...... ....TT ....TT', sides='.TTT... TTTT... .TT....', back='.TTT.. TTTT.. .TTT..')
    f.box(-1.5, 2, -7, 3, 3, 2, 'FFFFFF F8F5F2')  # the tail
    f.part((0, 7, 1), swing('rx', 3, .5), pose('ry', -22, 1.8, 6, .4), on=0)
    f.box(-3.5, 6, -1, 7, 6, 6, fur, {'K': '2A171C', 'W': 'FFFFFF', 'P': pink, 'T': tan}, front='TT..... T...... WK...KW KK...KK PP...PP .......', top='TTT.... TTTT... TTT....', sides='TTT... TT....')
    f.box(-1.5, 6, 5, 3, 2, 1, 'FFFFFF F8F5F2', {'P': 'EE7F92', 'K': 'B58F94'}, front='.P. .K.')
    f.box(-1, 5, 4, 2, 1, 1, 'FFFFFF')
    for s in (-1, 1):
        f.part((1.8 * s, 12, 2), wag('rz', 12 * s, .32, 4.5, .1 if s < 0 else .55), swing('rx', 5, 2.4, .1 * s), on=1)
        f.box(-3 if s < 0 else 1, 12, 1.5, 2, 6, 1, fur if s > 0 else 'F8F4EF CDA982 F0EAE3', {'P': pink}, front='.. ' + ('.P ' if s < 0 else 'P. ') * 5)
    for s in (-1, 1):
        f.part((2.5 * s, 2, -2), pose('rx', 35, .5, 3.4), on=0)
        f.box(-4 if s < 0 else 1.5, 0, -4, 3, 3, 4, fur, {'T': tan}, sides='.... ....')
        f.box(-4 if s < 0 else 1, 0, 0, 3, 1, 3, 'FFFFFF F4EFEA')
        f.part((1.5 * s, 3, 2), pose('rx', -25, .5, 3.4), on=0)
        f.box(-2.5 if s < 0 else .5, 0, 2, 2, 3, 2, fur)
    return f


def axolotl():
    pink, deep, belly, hot = 'F9BFD7 F3B2CD FDCDE0', 'EA93BB E287B1', 'FEE6EF FBDBE8', 'DC4886 CC3A78 EC6A9E'
    f = Figure('axolotl', 7, 11, 10)
    f.part((0, 0, 0), swing('y', .9, 3), swing('rx', 4, 3, .25))
    f.part((0, 4, 0), swing('ry', 5, 2), on=0)
    f.box(-3, 2, -8, 6, 4, 9, pink, {'D': deep, 'B': belly}, top='..DD.. ' * 9, sides='D...D.... ....D...D ......... BBBBBBBBB', bottom='BBBBBB ' * 9)
    f.box(-.5, 6, -7, 1, 2, 6, deep)
    f.part((0, 5, 1), swing('ry', -5, 2), pose('rz', 12, 1.6, 6), on=1)
    f.box(-5, 2, 1, 10, 6, 6, pink, {'K': '1D1420', 'W': 'FFFFFF', 'P': 'F28CB6', 'M': 'B9507F', 'B': belly, 'D': deep}, front='.......... .......... .WK....KW. .KK....KK. PP.MMMM.PP BBBBBBBBBB', top='...D..D... .......... ..D....D.. ....DD....', bottom='BBBBBBBBBB ' * 6)
    for s in (-1, 1):
        for i, (y, far) in enumerate(((7, 40), (5, 8), (3, -22))):
            f.part((5 * s, y, 2.5), swing('rz', 9 * s, 1.5, .12 * i), swing('ry', 10 * s, 1.5, .1 * i), on=2)
            f.box(-9 if s < 0 else 5, y - .5 + (1 - i), 2, 4, 1, 1, hot)
            f.box(-8.5 if s < 0 else 5.5, y - 1.5 + (1 - i), 2.2, 3, 1, 1, 'F58AB3 EE7CA8')
    f.part((0, 4, -8), swing('ry', 22, 2, .1), on=1)
    f.box(-1, 1.5, -14, 2, 5, 6, pink, {'D': deep}, sides='DDDDD. D...D. ....D. D...D. DDDDD.', top='DD ' * 6)
    for x, z, k in ((-5, -1, 1), (3, -1, -1), (-5, -7, -1), (3, -7, 1)):
        f.part((x + 1, 3, z + 1), swing('rx', 24 * k, 2), on=1)
        f.box(x, 0, z, 2, 3, 2, pink, {'D': deep}, around='.. .. DD')
    return f


def bee():
    gold, brown = 'F6C445 EFB934 FBD058', '4A2C1A 3F2414 553720'
    f = Figure('bee', 8, 12, 10.5)
    f.part((0, 0, 0), swing('y', .9, 1.5), swing('rx', 4, 1.5, .25), swing('rz', 4, 2.1))
    band = '...BB..BB..'
    f.box(-4, 2, -5, 8, 8, 11, gold, {'B': brown, 'K': '24140E', 'W': '9EDCF0', 'P': 'F39A6C', 'L': 'FFE08A'}, sides=(band + ' ') * 8, top='........ ' * 3 + ('BBBBBBBB BBBBBBBB ........ ........ ') * 2,
          bottom='........ ' * 2 + ('BBBBBBBB BBBBBBBB ........ ........ ') * 2, front='LLLLLLLL ........ KK....KK KW....WK KK....KK PP.KK.PP ........ ........')
    f.box(-1, 5, -7, 2, 2, 2, brown)  # the sting
    for s in (-1, 1):
        f.part((2 * s, 10, 5), swing('rx', 9, 1.1, .2 * s), on=0)
        f.box(-2.5 if s < 0 else 1.5, 9.5, 5, 1, 2, 1, brown)
        f.box(-2.5 if s < 0 else 1.5, 11, 6, 1, 1, 2, brown)
    for s in (-1, 1):
        f.part((1.5 * s, 10, 0), swing('rz', 30 * s, .13), ('rz', 'pose', 0, 1, 0, 1), on=0)
        f.box(-9.5 if s < 0 else 1.5, 10.2, -5, 8, 0, 6, 'E9F7FC DCF0F8 F3FBFE', {'V': 'A9D5E6'}, top='V....... .V..V... ..VV.... ..V..V.. .V....V. VVVVVVVV', bottom='V....... .V..V... ..VV.... ..V..V.. .V....V. VVVVVVVV')
    for z in (-3, 0, 3):
        f.part((0, 2, z), swing('rx', 14, 1.5, z / 9), on=0)
        f.box(-3, 0, z, 1, 2, 1, brown); f.box(2, 0, z, 1, 2, 1, brown)
    return f


def creeper():
    green = '5FB551 4FA243 78C86A 92D686 419039 5FB551'
    f = Figure('creeper', 9, 17, 20)
    f.part((0, 0, 0), wag('x', .25, .09, 6))
    f.part((0, 4, 0), swing('rz', 2, 3), on=0)
    f.box(-3, 4, -2, 6, 8, 4, green)
    f.part((0, 12, 0), pose('ry', 30, 2.4, 6), pose('rx', 9, 1.4, 6, .5), swing('rz', 3, 3), on=1)
    f.box(-4, 12, -4, 8, 8, 8, green, {'K': '0D110C 131812', 'J': '263421'}, front='........ ........ .KK..KK. .KK..KK. ...KK... ..KKKK.. ..KJJK.. ..K..K..')
    for i, (x, z) in enumerate(((-3, 1), (0, 1), (-3, -5), (0, -5))):
        f.part((x + 1.5, 4, 0), swing('rx', 13 if i in (0, 3) else -13, 1.4), on=0)
        f.box(x, 0, z, 3, 4, 4, green, {'K': '10140F 1B2418'}, around='.... .... .... K.K.')
    return f


def melon():
    f = Figure('melon', 10, 13, 12)
    f.part((0, 0, 0), swing('ry', 24, 4))
    red, seed = 'EE4B42 E5403A F55A50', '2B1512'
    rows = ('GWRRRSRRRRWG', 'GWRRRRRRRRWG', 'GWRSRRRRSRWG', 'GWRRRRRRRRWG', 'GGWRRRSRRWGG', '.GWRRRRRRWG.', '.GGWWRRWWGG.', '..GGGWWGGG..', '....GGGG....')
    for i, row in enumerate(rows):
        x0 = len(row) - len(row.lstrip('.'))
        row = row.strip('.')
        f.box(x0 - 6, 10 - i, -2, len(row), 1, 4, '4E9A2C 438A25', {'R': red, 'S': seed, 'W': 'E6F2B4 DCEAA4', 'G': '4E9A2C 438A25 5AA836'}, ends=row, top=' '.join([row.replace('S', 'R')] * 4))
    f.part((0, 11, 0), on=0)
    f.box(-.5, 11, -.5, 1, 1, 1, '7A5C28')
    for x, y, every in ((-3, 2, .0), (3, 3, .5)):  # drops of juice
        f.part((0, 0, 0), fall('y', -4, 2.4, every), on=0)
        f.box(x, y, 0, 1, 1, 1, 'F55A50')
    return f


def ender():
    black = '1B1722 15121B 211C2A'
    f = Figure('ender', 11, 21, 31)
    f.part((0, 0, 0))
    f.part((0, 14, 0), swing('rx', 2, 3.4), wag('x', .3, .1, 7, .5), on=0)
    f.box(-3, 14, -1.5, 6, 9, 3, black)
    f.part((0, 23, 0), pose('ry', -28, 2.2, 7), wag('rz', 6, .16, 7, .5), on=1)
    f.box(-4, 23, -4, 8, 8, 8, black, {'P': 'E07CFA', 'W': 'FBE4FF', 'Q': 'B544E4'}, front='........ ........ ........ QPW..WPQ ........')
    for s in (-1, 1):
        f.part((4 * s, 22, 0), ('rx', 'swing', 3, 3.4, 0, 0), on=1)
        f.box(-5 if s < 0 else 3, 9, -1, 2, 14, 2, black)
        f.box(-5 if s < 0 else 3, 9, 1, 2, 2, 5, black)
    f.part((0, 10, 5), swing('rx', 3, 3.4), on=1)  # the block it carries
    f.box(-3, 8, 2, 6, 6, 6, '8A6240 7C5636 966C48', {'G': '6FB846 64AA3D 7CC552'}, top='GGGGGG ' * 6, around='GGGGGG G.GG.G')
    for s in (-1, 1):
        f.part((1.5 * s, 14, 0), swing('rx', 9 * s, 2.6), on=0)
        f.box(-3 if s < 0 else 1, 0, -1, 2, 14, 2, black)
    for i, (x, y, z) in enumerate(((-6, 18, 2), (6, 12, 1), (-5, 6, 3), (5, 24, -1))):
        f.part((x, y, z), swing('y', 2, 2.2, i * .27), swing('x', .8, 1.7, i * .4), on=0)
        f.box(x, y, z, 1, 1, 1, 'C85BF0 E59BFF')
    return f


def magma():
    dark, glow = '4A2018 3A1711 572920', 'FF9A2A FFB840 F57F1E'
    f = Figure('magma', 12, 12, 9)
    f.part((0, 0, 0), pose('y', 1.8, .6, 2.6))
    rows = ('..L....D.. .....D....', '.D...L.... YYY....YYY', 'OYY....YYO ..........', '..L.DD..L. ...DDDD...', '.D....L... ..D....D..')
    for i, row in enumerate(rows):
        f.part((0, 0, 0), pose('y', (4 - i) * .8, .6, 2.6), on=0)
        f.box(-5, 8 - 2 * i, -5, 10, 2, 10, dark, {'L': glow, 'O': 'F57F1E', 'Y': 'FFD65A FFE27A', 'D': '2C100B'}, front=row, sides=('..L....D.. ....DD....', '.D....L... ...L...D..')[i % 2], back='.L...D..L. ...D......',
              **({'top': '..D....L.. .L...D.... .......... ...L....D. .D........ ......L... ..D....... ....D...L. .L........ .....D....'} if i == 0 else {'top': 'L' * 10 + ' ' + 'LLLLLLLLLL ' * 9, 'bottom': 'LLLLLLLLLL ' * 10}))
        if i == 4: f.box(-3, .5, -3, 6, 7, 6, 'FFC84A FF9A2A FFB840')  # the glowing core, seen between the slices
    return f


def cherry():
    leaf = 'F7C3DE F0B2D2 FAD2E6 E79CC3'
    f = Figure('cherry', 13, 15, 17)
    f.part((0, 0, 0))
    f.box(-5, 0, -4, 10, 3, 8, '8A6240 7C5636 966C48', {'G': '74BC4A 69AE41 82CA57', 'P': 'F9CFE4'}, top='GGGGGGGPGG GPGGGGGGGG GGGGGPGGGG GGGGGGGGGG GGPGGGGGPG GGGGGGGGGG GGGGPGGGGG PGGGGGGGGG', around='GGGGGGGGGG G.GGG.GG.G')
    f.part((0, 3, 0), swing('rz', 2, 3.2), on=0)
    f.box(-1, 3, -1, 2, 6, 2, '4E2E3C 43252F 5C3A48')
    f.box(1, 6, -1, 2, 1, 1, '4E2E3C 43252F')
    f.part((0, 9, 0), swing('rz', 3, 3.2, .08), swing('rx', 2, 2.7), on=1)
    f.box(-6, 9, -5, 12, 4, 10, leaf)
    f.box(-4, 13, -4, 9, 3, 7, leaf)
    f.box(-2, 16, -2, 4, 1, 4, leaf)
    f.box(-7, 8, -1, 4, 3, 5, leaf)
    f.box(3, 7, 0, 4, 3, 4, leaf)
    for i, (x, z) in enumerate(((-4, 5), (2, 5.5), (5, 2), (-6, 2))):
        f.part((x, 9, z), fall('y', -8.5, 3.6, i * .27), swing('x', 1, 1.3, i * .3), swing('ry', 60, 1.9, i * .2), on=0)
        f.box(x, 9, z, 1, 1, 1, 'FBD9EA F4B7D5')
    return f


FIGURES = [skin, dog, frog, cat, panda, bunny, axolotl, bee, creeper, melon, ender, magma, cherry]


def moved(move, t):
    """The same as in PhonePet.java."""
    axis, kind, far, seconds, phase, every = move
    if kind == 'swing': return far * math.sin(2 * math.pi * (t / seconds + phase))
    if kind == 'fall': return far * ((t / seconds + phase) % 1)
    at = ((t / every + phase) % 1) * every
    hold = seconds if kind == 'pose' else .4 * every
    k = max(0., min(1., min(at, hold - at) / hold * 3.2))
    k = k * k * (3 - 2 * k)
    return far * k * (1 if kind == 'pose' else math.sin(2 * math.pi * t / seconds))


def turn(axis, degrees, p):
    a, (x, y, z) = math.radians(degrees), p
    c, s = math.cos(a), math.sin(a)
    return (x, y * c - z * s, y * s + z * c) if axis == 'rx' else (x * c + z * s, y, z * c - x * s) if axis == 'ry' else (x * c - y * s, x * s + y * c, z)


def sides(box):
    """The six faces of a box: each its four corners from the lower left one on, as seen from outside, with their places in the texture."""
    u, v, x, y, z, w, h, d, puff, _ = box
    x0, y0, z0, x1, y1, z1 = x - puff, y - puff, z - puff, x + w + puff, y + h + puff, z + d + puff
    def face(a, b, fw, fh, *corners): return corners, ((a, b + fh), (a + fw, b + fh), (a + fw, b), (a, b))
    out = []
    if w and h: out += [face(u + d, v + d, w, h, (x0, y0, z1), (x1, y0, z1), (x1, y1, z1), (x0, y1, z1)), face(u + 2 * d + w, v + d, w, h, (x1, y0, z0), (x0, y0, z0), (x0, y1, z0), (x1, y1, z0))]
    if d and h: out += [face(u, v + d, d, h, (x0, y0, z0), (x0, y0, z1), (x0, y1, z1), (x0, y1, z0)), face(u + d + w, v + d, d, h, (x1, y0, z1), (x1, y0, z0), (x1, y1, z0), (x1, y1, z1))]
    if w and d: out += [face(u + d, v, w, d, (x0, y1, z1), (x1, y1, z1), (x1, y1, z0), (x0, y1, z0)), face(u + d + w, v, w, d, (x0, y0, z0), (x1, y0, z0), (x1, y0, z1), (x0, y0, z1))]
    return out


def quads(f, t, slim=False):
    """Everything of the figure at a moment: corners around the point it hangs by, and places in its texture."""
    out = []
    for i, (_, _, _, boxes) in enumerate(f.parts):
        for box in boxes:
            if box[-1] == ('wide' if slim else 'slim'): continue
            for corners, places in sides(box):
                done = []
                for p in corners:
                    k = i
                    while k >= 0:
                        on, pivot, moves, _ = f.parts[k]
                        p = tuple(a - b for a, b in zip(p, pivot))
                        for m in reversed(moves):
                            by = moved(m, t)
                            p = turn(m[0], by, p) if len(m[0]) == 2 else tuple(a + (by if m[0] == n else 0) for a, n in zip(p, 'xyz'))
                        p, k = tuple(a + b for a, b in zip(p, pivot)), on
                    done.append((p[0], p[1] - f.hook, p[2]))
                out.append((done, places))
    return out


def draw(image, depth, corners, places, texture, clear=False):
    """One flat piece into a picture, nearer ones in front; corners in pixels of the picture."""
    import numpy as np
    (ax, ay, az), (bx, by, bz), _, (dx, dy, dz) = corners
    area = (bx - ax) * (dy - ay) - (by - ay) * (dx - ax)
    if area >= -1e-9: return  # seen from behind
    xs, ys = [c[0] for c in corners], [c[1] for c in corners]
    x0, x1, y0, y1 = max(0, int(min(xs))), min(image.shape[1], int(max(xs)) + 2), max(0, int(min(ys))), min(image.shape[0], int(max(ys)) + 2)
    if x0 >= x1 or y0 >= y1: return
    px, py = np.meshgrid(np.arange(x0, x1) + .5, np.arange(y0, y1) + .5)
    s = ((px - ax) * (dy - ay) - (py - ay) * (dx - ax)) / area
    r = ((bx - ax) * (py - ay) - (by - ay) * (px - ax)) / area
    z = az + s * (bz - az) + r * (dz - az)
    e1, e2 = (bx - ax, by - ay, bz - az), (dx - ax, dy - ay, dz - az)
    n = (-(e1[1] * e2[2] - e1[2] * e2[1]), -(e1[2] * e2[0] - e1[0] * e2[2]), -(e1[0] * e2[1] - e1[1] * e2[0]))
    l = math.sqrt(sum(a * a for a in n))
    light = .72 + .30 * max(0, n[1] * -1 / l) + .22 * max(0, n[2] / l) + .08 * n[0] / l
    (u0, v0), (u1, _), (_, v1) = places[0], places[1], places[3]
    u = np.clip((u0 + s * (u1 - u0)), min(u0, u1), max(u0, u1) - 1e-3).astype(int); v = np.clip(v0 + r * (v1 - v0), min(v0, v1), max(v0, v1) - 1e-3).astype(int)
    u, v = np.clip(u, 0, texture.shape[1] - 1), np.clip(v, 0, texture.shape[0] - 1)
    c = texture[v, u]
    see = (s >= 0) & (s <= 1) & (r >= 0) & (r <= 1) & (z > depth[y0:y1, x0:x1]) & (c[..., 3] > 127)
    image[y0:y1, x0:x1][see] = np.concatenate([np.clip(c[..., :3] * min(1.12, light), 0, 255), c[..., 3:]], -1)[see]
    depth[y0:y1, x0:x1][see] = z[see]


def picture(f, t, yaw, pitch, scale, size, at, texture=None):
    """A square picture of it, as large as scale pixels for one of its own, hanging from a point."""
    import numpy as np
    S = 3
    image, depth = np.zeros((size * S, size * S, 4)), np.full((size * S, size * S), -1e9)
    tex = np.asarray((texture or f.im).convert('RGBA')).astype(float)
    for corners, places in quads(f, t):
        pts = [turn('rx', pitch, turn('ry', yaw, c)) for c in corners]
        draw(image, depth, [((at[0] + x * scale) * S, (at[1] - y * scale) * S, z) for x, y, z in pts], places, tex)
    return Image.fromarray(image.astype('uint8')).resize((size, size), Image.BOX)


if __name__ == '__main__':
    lines = []
    for make in FIGURES:
        f = make()
        lines.append(f'figure {f.name} {f.size} {f.hook}')
        for on, pivot, moves, boxes in f.parts:
            lines.append('part ' + ' '.join(f'{v:g}' for v in (on, *pivot)))
            lines += ['move ' + ' '.join([m[0], m[1]] + [f'{v:g}' for v in m[2:]]) for m in moves if m[2]]
            lines += ['box ' + ' '.join([f'{v:g}' for v in b[:-1]] + [b[-1]]) for b in boxes]
        if f.name != 'skin': f.im.resize((N * UP, N * UP), Image.NEAREST).save(OUT / f'pet_{f.name}.png', optimize=True)
    if len(sys.argv) > 1:
        moments, cell = (0, .13, 1.1, 2.1), 190
        sheet = Image.new('RGB', (len(moments) * cell * 2, cell * -(-len(FIGURES) // 2)), (150, 176, 210))
        for i, make in enumerate(FIGURES):
            f = make()
            for k, t in enumerate(moments):
                im = picture(f, t, 30, 14, 155 / max(20, f.hook + 2), cell, (cell / 2, 22), Image.open(sys.argv[2]) if f.name == 'skin' and len(sys.argv) > 2 else None)
                sheet.paste(im, ((i % 2 * len(moments) + k) * cell, i // 2 * cell), im)
        sheet.save(sys.argv[1])
    (OUT / 'pets.txt').write_text('\n'.join(lines) + '\n', newline='\n')
