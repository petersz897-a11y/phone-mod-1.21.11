"""Draws the phone cases as pixel art in Minecraft's style: python icons/cases.py

A back is 16 x 32 pixels, seen from behind; everything on a case uses that one pixel size. The camera covers columns 1-7 and
rows 1-7 (to 9 on the rugged model). Ears stand beside the back, in pixels too; raised() lifts a piece of the picture out of it.
Written are one picture per case, parts.txt with what stands out (read by PhoneCaseMesh.java) and one sheet with small pictures
to choose from. Order: as in PhoneCosmetics.java.
"""
import pathlib, random
from PIL import Image, ImageDraw

OUT = pathlib.Path(__file__).parent.parent / 'src/main/resources/assets/craftphone/textures/gui/cases'
W, H, SIZE, CELL = 16, 32, 512, 256
PIXEL, LEFT, TOP = CELL * 6.25 / 250, CELL * 75 / 250, CELL * 42 / 250  # the small pictures: the proportions of Gfx.phoneCase


def rgb(colour): return tuple(int(colour[i:i + 2], 16) for i in (0, 2, 4))
def shade(c, k): return tuple(max(0, min(255, round(v * k))) for v in c)


class Case:
    def __init__(self, seed, *fur):
        self.r, self.back, self.parts = random.Random(seed), {}, []
        self.fill(0, 0, W, H, *fur)

    def fill(self, x, y, w, h, *colours):
        """Every pixel is one of these shades, as on Minecraft's blocks."""
        for b in range(y, y + h):
            for a in range(x, x + w): self.back[a, b] = rgb(self.r.choice(colours))

    def art(self, x, y, rows, colours):
        """Letters are colours, anything else stays as it is."""
        for b, row in enumerate(rows.split()):
            for a, letter in enumerate(row):
                if letter in colours: self.back[x + a, y + b] = rgb(self.r.choice(colours[letter].split()))

    def both(self, x, y, rows, colours):
        """The same on both sides of the middle."""
        self.art(x, y, rows, colours)
        self.art(W - x - len(rows.split()[0]), y, ' '.join(row[::-1] for row in rows.split()), colours)

    def raised(self, height, x, y, w, h, only=None):
        """Lifts these pixels (of the given colours) so many pixels out of the back; not its outermost ones, where the phone is round."""
        keep = only and {rgb(c) for c in only.split()}
        self.parts.append(('back', x, y, height, w, [self.back[a, b] if 0 < a < W - 1 and 0 < b < H - 1 and (not keep or self.back[a, b] in keep) else None for b in range(y, y + h) for a in range(x, x + w)]))

    def beside(self, deep, x, y, rows, colours, twice=True):
        """Stands beside the back, so many pixels thick."""
        rows = rows.split()
        w = len(rows[0])
        for left, turned in ((x, False), (W - x - w, True))[:1 + twice]:
            self.parts.append(('edge', left, y, deep, w, [rgb(self.r.choice(colours[c].split())) if c in colours else None for row in rows for c in (row[::-1] if turned else row)]))


def skin():
    c = Case(3, '79B8F2', '79B8F2', '7EBCF4')
    c.fill(0, 10, W, 8, '94C8F6', '94C8F6', '99CBF7')
    c.fill(0, 18, W, 5, 'B4DAFA', 'B4DAFA', 'B9DDFB')
    c.art(10, 1, 'OOOO OYYO OYYO OOOO', {'O': 'FFF2A6', 'Y': 'FFFBE0'})
    c.art(0, 11, '....WWWW........ ..WWWWWWW....WWW', {'W': 'FFFFFF F4F9FE'})
    c.art(0, 17, '...........WWWW. WW.......WWWWWWW', {'W': 'FFFFFF F4F9FE'})
    c.fill(0, 23, W, 9, '6DAA3C', '629C34', '78B746', '5B9130')
    c.art(0, 22, 'G..GG....G..G..G', {'G': '5B9130 6DAA3C'})
    c.art(0, 24, '.R............Y. RYR..........YOY .G............G. ................ ..Y..........R.. .YOY........RYR. ..G..........G..', {'R': 'E0403A', 'Y': 'FFE14A', 'O': 'F0A020', 'G': '3F6E22'})
    return c


def dog():
    c = Case(1, 'B4824F', 'AB7A48', 'BD8C59', 'B4824F')
    c.fill(0, 0, W, 2, '8A5B34', '80532F', '946439')
    c.art(8, 2, 'DDDDDDDD .DDD.DDD ..D...DD .......D', {'D': '8A5B34 80532F'})
    c.fill(7, 10, 2, 5, 'EBDCC4', 'E3D2B8')
    c.both(2, 12, 'WK. WK. ', {'W': 'FFFFFF', 'K': '1B130F'})
    c.both(1, 10, '.LLL', {'L': 'CFA476'})
    c.fill(4, 15, 8, 5, 'EBDCC4', 'E3D2B8', 'F2E6D2')
    c.art(4, 15, '..KNNK.. ...KK... ...BB... .BBPPBB. ...PQ...', {'K': '1B130F', 'N': '4A3A33', 'B': '6B4A34', 'P': 'F0808C', 'Q': 'D96573'})
    c.art(7, 20, 'PQ', {'P': 'F0808C', 'Q': 'D96573'})
    c.fill(5, 24, 6, 8, 'EBDCC4', 'E3D2B8', 'F2E6D2')
    c.fill(0, 22, W, 2, 'C22B2B', 'B32424', 'CE3535')
    c.art(7, 23, 'YY YO', {'Y': 'FBDB4B', 'O': 'D99A22'})
    c.both(1, 28, 'DDDD LLLL LLLL LKLK', {'D': '8A5B34', 'L': 'EBDCC4 E3D2B8', 'K': '8A5B34'})
    c.raised(1.5, 4, 15, 8, 4)
    c.raised(2, 6, 15, 4, 1)
    c.raised(.6, 0, 22, W, 2)
    c.raised(1, 7, 23, 2, 2)
    c.raised(.8, 1, 29, 4, 3)
    c.raised(.8, 11, 29, 4, 3)
    c.beside(1, 1, -3, 'DDDD. DDDDD DDDDD', {'D': '8A5B34 80532F 946439'})
    c.beside(1, -2, 1, 'DD DD DD DD .D', {'D': '8A5B34 80532F 946439'})
    return c


def frog():
    c = Case(2, '5C9E3B', '549536', '66AA44', '5C9E3B')
    for x, y, rows in ((9, 1, 'DD. DDD .DD'), (13, 4, 'DD DD'), (10, 6, 'DD'), (1, 10, 'D. DD'), (13, 10, 'DDD .DD'), (7, 9, 'DD')): c.art(x, y, rows, {'D': '3E7A29 448330'})
    c.both(6, 13, 'K.', {'K': '2C5A1D'})
    c.fill(0, 17, W, 1, '2C5A1D')
    c.art(0, 16, 'K..............K', {'K': '2C5A1D'})
    c.fill(0, 18, W, 9, 'CFE39B', 'C6DB90', 'D8EAA8')
    c.art(6, 18, 'PPPP .PP.', {'P': 'E5707E D86272'})
    c.fill(4, 27, 8, 5, 'CFE39B', 'C6DB90', 'D8EAA8')
    c.both(0, 22, '.GG. GGGG GGG. GGG. GGGG GGGG GGGG GGGG OGOG O.O.', {'G': '4B8C31 549536 438029', 'O': 'F08A3C'})
    c.raised(1, 0, 23, 4, 8)
    c.raised(1, 12, 23, 4, 8)
    c.raised(.6, 6, 18, 4, 2, 'E5707E D86272')
    c.beside(4, 1, -4, '.GGGG. GYYYYG GYKKYG GYKKYG', {'G': '5C9E3B 66AA44', 'Y': 'FFE889 FBE07A', 'K': '171A12'})
    return c


def cat():
    c = Case(5, '8F929C', '868994', '999CA6', '8F929C')
    c.art(8, 0, '..D..D.. ..D..D.. ..D..D.. .....D.. ........ DDD..... DDDD....', {'D': '5D606B 666975'})
    c.both(0, 9, 'DDD. .... DD.. .... DDD.', {'D': '5D606B 666975'})
    c.art(6, 9, 'D..D D..D D..D', {'D': '5D606B 666975'})
    c.both(2, 13, 'GGK GGK GGK', {'G': '9FE06A 8BD255', 'K': '14180F'})
    c.fill(5, 16, 6, 4, 'F2F2F0', 'E8E8E6')
    c.art(5, 16, '..PP.. ..KK.. .K..K.', {'P': 'F29AA6 E98997', 'K': '565963'})
    c.both(0, 17, 'WWW. .... WWW.', {'W': 'E2E4EA'})
    c.fill(4, 23, 8, 9, 'F2F2F0', 'E8E8E6')
    c.fill(0, 21, W, 2, '3A6FD0', '3264C0', '447ADB')
    c.art(7, 22, 'YY OK', {'Y': 'FBDB4B', 'O': 'D99A22', 'K': '6B4A10'})
    c.both(0, 25, 'DD DD .. DD DD', {'D': '5D606B 666975'})
    c.art(11, 23, '..TT .TTE .TT. .TT. .TT. TTT. TT.. TT..', {'T': '5D606B 666975 6E717D', 'E': 'F2F2F0'})
    c.raised(1, 5, 16, 6, 3)
    c.raised(1.4, 7, 16, 2, 1)
    c.raised(.6, 0, 21, W, 2)
    c.raised(1, 7, 22, 2, 2)
    c.raised(1, 11, 23, 4, 8, '5D606B 666975 6E717D F2F2F0')
    c.beside(1, 1, -4, '.D... .DD.. DPPD. DPPPD', {'D': '868994 7B7E89', 'P': 'F2A3AE E995A2'})
    return c


def panda():
    c = Case(6, 'F0F0EA', 'E6E6E0', 'F8F8F4', 'F0F0EA')
    c.both(1, 12, '.KKK KKWE KKKE KKK.', {'K': '24242A 1D1D22 2B2B32', 'W': 'FFFFFF', 'E': '4A3A30'})
    c.fill(5, 16, 6, 4, 'FFFFFF', 'F4F4F0')
    c.art(5, 16, '.KKKK. ..KK.. ..KK.. .K..K.', {'K': '24242A 1D1D22'})
    c.fill(0, 21, W, 5, '24242A', '1D1D22', '2B2B32')
    c.fill(4, 24, 8, 8, 'F0F0EA', 'E6E6E0', 'F8F8F4')
    c.both(0, 27, 'KKKK KKKK KPPK KPPK KKKK', {'K': '24242A 1D1D22 2B2B32', 'P': '6A5A5E 5C4D52'})
    c.fill(12, 18, 2, 14, '6FA83A', '7DB845', '649A33')
    for y in (20, 24, 28): c.fill(12, y, 2, 1, '456F22')
    c.art(10, 16, '.L.... LLL..L .LL.LL', {'L': '8CCB52 79B542'})
    c.art(14, 23, 'L. LL', {'L': '8CCB52 79B542'})
    c.raised(1.2, 5, 16, 6, 3)
    c.raised(.8, 0, 27, 4, 5)
    c.raised(.8, 12, 27, 4, 5)
    c.raised(1.2, 10, 16, 6, 16, '6FA83A 7DB845 649A33 456F22 8CCB52 79B542')
    c.beside(1, 1, -3, '.KKK. KKKKK KKKKK', {'K': '24242A 1D1D22 2B2B32'})
    return c


def bunny():
    c = Case(7, 'F4EFEA', 'EAE4DE', 'FBF8F5', 'F4EFEA')
    for x, y, rows in ((10, 1, 'TTT. TTTT .TTT'), (13, 6, 'TT TT'), (0, 10, 'TT TT'), (12, 19, '.TT TTT')): c.art(x, y, rows, {'T': 'C9A580 BF9A74'})
    c.both(2, 12, 'WKK KKK KKK', {'W': 'FFFFFF', 'K': '3A2026 2C171C'})
    c.both(1, 16, 'PP', {'P': 'F6B9C4'})
    c.fill(5, 15, 6, 4, 'FFFFFF', 'F8F5F2')
    c.art(5, 15, '..PP.. ..BB.. .BTTB. ..TT..', {'P': 'F08FA0 E67F92', 'B': 'A9858A', 'T': 'FFFFFF'})
    c.art(7, 17, 'AB AB', {'A': 'FFFFFF', 'B': 'E4DEDA'})
    c.art(5, 21, '...L.L. ...LLL. ..LOOL. ..OOOO. ..OODO. ..OOOO. ..DOO.. ..OOO.. ...OO.. ...OO.. ...O...', {'L': '5FAE3A 4E9A2D', 'O': 'F58A28 EA7A1B FF9C3E', 'D': 'C75F10'})
    c.both(0, 26, '.FFFF FFFFF FFFFF', {'F': 'FFFFFF F8F5F2'})
    c.both(0, 25, '.EEE.', {'E': 'D8CFC7'})
    c.both(1, 29, 'EEE', {'E': 'D8CFC7'})
    c.raised(1, 5, 15, 6, 3)
    c.raised(1.4, 7, 15, 2, 1)
    c.raised(1, 7, 21, 4, 11, '5FAE3A 4E9A2D F58A28 EA7A1B FF9C3E C75F10')
    c.raised(1.6, 1, 26, 4, 3)
    c.raised(1.6, 11, 26, 4, 3)
    c.beside(1, 3, -7, 'FFF FPF FPF FPF FPF FPF FFF', {'F': 'F4EFEA EAE4DE FBF8F5', 'P': 'F3A9B8 EA9AAB'})
    return c


def axolotl():
    c = Case(8, 'F7B6D2', 'F0A9C8', 'FCC4DB', 'F7B6D2')
    c.fill(9, 0, 2, 9, 'E88DB8', 'DF80AD')
    c.art(11, 2, '.S.. .... ...S S... .... ..S.', {'S': 'E88DB8'})
    c.both(1, 13, 'WK KK', {'W': 'FFFFFF', 'K': '1E1522'})
    c.art(4, 15, 'B......B .BBBBBB.', {'B': 'B34A7E'})
    c.both(0, 16, 'PPP', {'P': 'F07FAE'})
    c.fill(4, 19, 8, 13, 'FDDDEA', 'F8D2E2', 'FFE8F1')
    c.both(0, 21, 'DD.. DDD. DDDD D.DD D.D.', {'D': 'E88DB8 DF80AD'})
    c.both(0, 27, 'DDD. DDDD .DDD .D.D', {'D': 'E88DB8 DF80AD'})
    c.raised(.8, 0, 21, 4, 5, 'E88DB8 DF80AD')
    c.raised(.8, 12, 21, 4, 5, 'E88DB8 DF80AD')
    c.raised(.8, 0, 27, 4, 4, 'E88DB8 DF80AD')
    c.raised(.8, 12, 27, 4, 4, 'E88DB8 DF80AD')
    gill = {'M': 'D9407F C93572', 'L': 'F06DA0 E65C93'}
    c.beside(1, -4, 0, 'MM.. MLM. .MLL .... MM.. MLLL', gill)
    c.beside(1, 3, -3, 'M.M. LMLM LLLL', gill)
    return c


def bee():
    yellow = ('F0BC36', 'E8B02C', 'F7C947', 'F0BC36')
    c = Case(9, *yellow)
    c.fill(8, 0, 8, 3, 'F7D56B', 'FADB7C')
    for y in (21, 26, 30): c.fill(0, y, W, 2, '4B2D1A', '402515', '573720')
    c.both(1, 11, 'KKKK KBBK KBKK KKKK KKKK', {'K': '2B1A12 241510', 'B': '7FC4DC A5DCEC'})
    c.art(6, 16, 'B..B .BB.', {'B': '4B2D1A'})
    c.both(1, 16, 'PP', {'P': 'F29A6A'})
    c.both(0, 19, '.WWWW. WWWWWW WVWVWW WWVWWW WVWWW. .WWW..', {'W': 'E4F4FA D6ECF5', 'V': 'A6CFDF'})
    c.raised(.8, 1, 11, 4, 5)
    c.raised(.8, 11, 11, 4, 5)
    c.raised(1.5, 0, 19, 6, 6, 'E4F4FA D6ECF5 A6CFDF')
    c.raised(1.5, 10, 19, 6, 6, 'E4F4FA D6ECF5 A6CFDF')
    c.beside(1, 3, -4, 'KK. KK. .KK .KK', {'K': '2B1A12 3A2418'})
    return c


def creeper():
    c = Case(12, '5DB04F', '4C9C40', '74C265', '8FD383', '3E8735', '5DB04F', 'A9DF9E', '4C9C40')
    c.both(2, 12, 'KKKK KKKK KKJK KKJJ', {'K': '10140F 0B0E0A', 'J': '24331F'})
    c.fill(6, 16, 4, 2, '10140F', '0B0E0A')
    c.fill(4, 18, 8, 4, '10140F', '0B0E0A')
    c.both(4, 22, 'KK KK', {'K': '10140F 0B0E0A'})
    c.both(1, 27, 'SSSSSS', {'S': '2C6326'})
    c.both(1, 30, '...... KGKGKG', {'K': '1B2418', 'G': '3E8735'})
    c.raised(1.5, 1, 28, 6, 4)
    c.raised(1.5, 9, 28, 6, 4)
    return c


def melon():
    c = Case(13, '6CA62B', '76B233', '639B25')
    for x, y in c.back:
        if (x - y // 3 % 2) % 4 < 2 and c.r.random() < .85: c.back[x, y] = rgb(c.r.choice(('3F7A1E', '4A8723', '37701A')))
    def slab(x, y, w, h, *colours): # without its corners
        kept = {(a, b): c.back[a, b] for a in (x, x + w - 1) for b in (y, y + h - 1)}
        c.fill(x, y, w, h, *colours)
        c.back.update(kept)
    slab(1, 11, 14, 18, 'CFE28C', 'D8EA9A')
    slab(2, 12, 12, 16, 'F58A7A', 'F07C6D')
    c.fill(3, 13, 10, 14, 'E2433A', 'D93A33', 'EC5046', 'E2433A')
    c.art(4, 14, '.S.....S ........ ....S... S....... ......S. ..S..... ........ .....S.. S....... ...S...S ........ ......S.', {'S': '2A1712'})
    c.raised(.7, 1, 11, 14, 18, 'CFE28C D8EA9A')
    c.beside(1, 6, -3, 'LL.. .LSS ..SS', {'S': '8A6B2E 7B5E26', 'L': '5FAE3A 4E9A2D'}, twice=False)
    return c


def ender():
    c = Case(14, '17141C', '120F16', '1D1924', '17141C')
    c.both(1, 13, 'QPPPQ QWWPQ', {'Q': 'B23BE0', 'P': 'DE7BF8', 'W': 'F8D8FF'})
    c.both(1, 12, '.DDD.', {'D': '2B2336'})
    for _ in range(34):
        x, y = c.r.randrange(W), c.r.choice((*range(0, 11), *range(17, H)))
        c.back[x, y] = rgb(c.r.choice(('8A2FC0', 'B650E8', '5B1F86', '5B1F86', 'D98BFA')))
    pearl = '..EEEE.. .ELLEEE. ELWLEEED ELLEEEED EEEEEEDD EEEEEDDD .EEEDDD. ..DDDD..'
    c.art(4, 20, pearl, {'E': '1F7F78 24897F', 'L': '4FC2AE', 'W': 'C8FFF0', 'D': '0F4F50 135A59'})
    c.raised(1, 4, 20, 8, 8, '1F7F78 24897F 4FC2AE C8FFF0 0F4F50 135A59')
    c.raised(.5, 1, 13, 5, 2)
    c.raised(.5, 10, 13, 5, 2)
    return c


def magma():
    c = Case(15, '4A2018')
    points = [(x * 5.3 + c.r.uniform(0, 4.6), y * 4.6 + c.r.uniform(0, 4)) for x in range(-1, 4) for y in range(-1, 8)]
    for (x, y) in c.back:
        near = sorted(((x - a) ** 2 + (y - b) ** 2) ** .5 for a, b in points)
        gap = near[1] - near[0]
        c.back[x, y] = rgb(c.r.choice(('FFD65A', 'FFE88A', 'FDB93A')) if gap < .45 else c.r.choice(('F58A1F', 'E8741A')) if gap < 1.05 else c.r.choice(('B23F14', '9C3512')) if gap < 1.5 else c.r.choice(('4A2018', '3B1812', '57281D', '30130F')))
    dark = '4A2018 3B1812 57281D 30130F'
    c.raised(.8, 0, 10, W, 22, dark)
    c.raised(.8, 10, 0, 6, 10, dark)
    return c


def cherry():
    c = Case(16, 'A9DCF7', 'A3D8F5', 'AFE0F9')
    leaf = 'F4BBD9 EBA3CA DE8AB9 FBD3E7 F4BBD9'
    c.art(0, 0, ' '.join(('L' * 16,) * 15) + ' LLLLLLLL.LLLLLLL LLLLLL....LLLLLL .LLLL......LLLL. ..LL........LLL. ..L..........L..', {'L': leaf})
    for _ in range(26): c.back[c.r.randrange(W), c.r.randrange(16)] = rgb(c.r.choice(('C96FA3', 'FFE9F3')))
    c.art(5, 14, '...TTT.. T..TTT.. TT.TTT.T .TTTTTTT ..TTTT.. ..TTT... ..TTT... ..TTT... ..TTT... ..TTT... ..TTT... ..TTT...', {'T': '4A2A38 3B2030 5A3544'})
    c.fill(0, 26, W, 6, '6DAA3C', '629C34', '78B746', '5B9130')
    c.art(6, 25, '.TTTT. TTTTTT', {'T': '4A2A38 3B2030 5A3544'})
    c.art(0, 26, '.P...........P.. ...PP......P..PP P........P...... ..P..PP.....PP.. ......P..P.....P .PP.........P...', {'P': 'F4BBD9 FBD3E7 EBA3CA'})
    c.art(2, 20, '.P. ... P.. ..P', {'P': 'EBA3CA'})
    c.art(12, 21, '.P. P.. ... .P.', {'P': 'EBA3CA'})
    c.raised(1, 5, 14, 8, 13, '4A2A38 3B2030 5A3544')
    for x, y, w, h in ((0, 10, 5, 6), (11, 10, 5, 7), (10, 1, 5, 5)): c.raised(1, x, y, w, h)
    c.beside(2, 2, -2, '..LLLLLLLL.. LLLLLLLLLLLL', {'L': leaf}, twice=False)
    return c


CASES = [skin, dog, frog, cat, panda, bunny, axolotl, bee, creeper, melon, ender, magma, cherry]


def small(c):
    """The phone in its case as in the store: seen from behind, with the camera, and a shadow under what is raised."""
    im = Image.new('RGBA', (CELL, CELL))
    d = ImageDraw.Draw(im)
    def dot(x, y, colour): d.rectangle((round(LEFT + x * PIXEL), round(TOP + y * PIXEL), round(LEFT + (x + 1) * PIXEL) - 1, round(TOP + (y + 1) * PIXEL) - 1), fill=colour)
    def pixels(kind): return {(x + i % w, y + i // w): p for k, x, y, _, w, ps in c.parts if k == kind for i, p in enumerate(ps) if p}
    up = pixels('back')
    for (x, y), p in pixels('edge').items(): dot(x, y, p)
    for (x, y), p in c.back.items():
        if (x in (0, 15)) + (y in (0, 31)) == 2: continue  # its corners
        dot(x, y, shade(p, .74 if (x, y) not in up and ((x, y - 1) in up or (x - 1, y) in up) else 1.06 if (x, y) in up and (x, y - 1) not in up else 1))
    for y in range(1, 8):
        for x in range(1, 8):
            if (x in (1, 7)) + (y in (1, 7)) < 2: dot(x, y, rgb('1B1E24'))
    for y in (2, 5):
        for a, b, p in ((2, 0, '0A0B0E'), (3, 0, '0A0B0E'), (2, 1, '0A0B0E'), (3, 1, '2C3568')): dot(a, y + b, rgb(p))
        dot(2, y, rgb('8FA0D8'))
    dot(6, 2, rgb('F3EACB'))
    return im


if __name__ == '__main__':
    OUT.mkdir(parents=True, exist_ok=True)
    sheet, lines = Image.new('RGBA', (4 * CELL, 4 * CELL)), []
    for i, draw in enumerate(CASES):
        c, name = draw(), draw.__name__
        im = Image.new('RGB', (W, H))
        im.putdata([c.back[x, y] for y in range(H) for x in range(W)])
        im.resize((SIZE, SIZE), Image.NEAREST).save(OUT / f'{name}.png', optimize=True)
        sheet.paste(small(c), (i % 4 * CELL, i // 4 * CELL))
        for kind, x, y, size, w, pixels in c.parts:
            assert kind == 'back' and x >= 0 and x + w <= W and y + len(pixels) // w <= H and (y >= 10 or x >= 10) or kind == 'edge' and (y + len(pixels) // w <= 0 or y + len(pixels) // w <= 7 and (x + w <= 0 or x >= W)), (name, x, y)
            lines.append(' '.join([name, kind, str(x), str(y), str(size), str(w), *('%02X%02X%02X' % p if p else '-' for p in pixels)]))
    (OUT / 'parts.txt').write_text('\n'.join(lines) + '\n', newline='\n')
    sheet.save(OUT / 'previews.png', optimize=True)
