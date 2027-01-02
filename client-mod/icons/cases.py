"""Draws the phone cases: python icons/cases.py

One picture per case, seen from behind and 100 x 200 units large, saved square as a texture (the phone stretches it back), and
one sheet with small pictures to choose from. The camera covers x 7-49, y 7-49 (to 57 on the rugged model). What stands out of
a case in 3D is in PhoneCaseMesh.java; EARS only draws the same for the small pictures. Order: as in PhoneCosmetics.java.
"""
import math, pathlib, random, tempfile
from PIL import Image
from make import shoot

OUT = pathlib.Path(__file__).parent.parent / 'src/main/resources/assets/craftphone/textures/gui/cases'
SIZE, CELL, VIEW = 512, 256, '-75 -42 250 250'


def ell(x, y, rx, ry, fill, turn=0, extra=''):
    return f'<ellipse cx="{x}" cy="{y}" rx="{rx}" ry="{ry}" fill="{fill}" transform="rotate({turn} {x} {y})" {extra}/>'


def path(d, fill='none', stroke='none', width=0, extra=''):
    return f'<path d="{d}" fill="{fill}" stroke="{stroke}" stroke-width="{width}" stroke-linecap="round" stroke-linejoin="round" {extra}/>'


def both(draw):
    """The same on both sides of the middle."""
    return draw + f'<g transform="translate(100 0) scale(-1 1)">{draw}</g>'


def base(name, top, bottom):
    return (f'<defs><linearGradient id="{name}" x2="0" y2="1"><stop stop-color="{top}"/><stop offset="1" stop-color="{bottom}"/></linearGradient></defs>'
            f'<rect x="-5" y="-5" width="110" height="210" fill="url(#{name})"/>')


def eye(x, y, r, colour='#1B1512'):
    return ell(x, y, r, r * 1.12, colour) + ell(x - r * .3, y - r * .42, r * .34, r * .34, '#fff') + ell(x + r * .32, y + r * .4, r * .16, r * .16, '#fff')


def dog():
    return (base('dog', '#CF9459', '#B97A42') + path('M100 52C74 50 58 66 58 86s18 30 42 26z', '#8A5528')
            + path('M50 56c-5 14-6 28-4 44h8c2-16 1-30-4-44z', '#F7E7CD') + both(ell(33, 126, 21, 19, '#F7E7CD')) + ell(50, 140, 24, 20, '#F7E7CD')
            + path('M42 138h16v12c0 11-16 11-16 0z', '#F0657C') + path('M50 140v10', stroke='#C94660', width=1.3)
            + path('M50 120v10c0 9-17 10-20 1M50 130c0 9 17 10 20 1', stroke='#3A241A', width=2.4) + ell(50, 115, 11.5, 8.5, '#2A1913') + ell(46, 111.5, 3.6, 2, '#8D7468')
            + eye(27, 90, 7.5) + eye(73, 90, 7.5) + both(''.join(ell(x, y, 1.1, 1.1, '#B08A63') for x, y in ((22, 128), (28, 133), (20, 135))))
            + '<rect x="-5" y="172" width="110" height="14" fill="#D93A3A"/><rect x="-5" y="172" width="110" height="3" fill="#F06A62"/>'
            + ell(50, 186, 10, 10, '#F5C542') + ell(50, 186, 10, 10, 'none', 0, 'stroke="#C8951B" stroke-width="1.6"') + path('M45 184h10M45 188h10', stroke='#C8951B', width=1.8))


def frog():
    return (base('frog', '#6CC655', '#48A03C') + ell(50, 200, 46, 52, '#D8F0B4') + ''.join(ell(x, y, r, r * .8, '#3F9134', 0, 'opacity=".55"') for x, y, r in
            ((84, 22, 9), (70, 10, 4), (92, 44, 5), (8, 66, 5), (93, 150, 6), (6, 140, 7), (62, 36, 4)))
            + both(ell(43, 84, 2.1, 2.8, '#2E6B28') + ell(17, 112, 9, 6.5, '#F59AA8', 0, 'opacity=".75"'))
            + path('M14 96c10 30 62 30 72 0', stroke='#24521F', width=3.6) + path('M33 116c8 18 26 18 34 0-10 5.500-24 5.500-34 0z', '#24521F') + path('M40 124c4 7 16 7 20 0-6-3-14-3-20 0z', '#F0657C')
            + both(path('M6 200c0-14 6-22 14-24M20 176l-7 1M20 176l-4 7M20 176l2 8', stroke='#3A8730', width=3.4)))


def cat():
    stripes = path('M100 62l-20 5M100 74l-24 1M0 62l20 5M0 74l24 1M0 160l18-4M0 172l20-3M100 160l-18-4M100 172l-20-3M62 4l1 24M74 2v30M86 4l-1 24', stroke='#67718A', width=5)
    return (base('cat', '#A3ACBC', '#848EA1') + stripes + ell(50, 196, 30, 34, '#E9ECF2') + both(ell(40, 128, 13, 11, '#EEF1F6'))
            + both(ell(27, 98, 11, 12.5, '#26301F') + ell(27, 98, 9.3, 10.8, '#9BD65A') + ell(27, 98, 3, 9, '#141A10') + ell(23.5, 93, 2.6, 2.9, '#fff'))
            + path('M44.500 115h11c1.600 0 2 1.500 1 2.600l-5 5c-.9.900-2.100.9-3 0l-5-5c-1-1.100-.6-2.600 1-2.600z', '#F2879A')
            + path('M50 124v4c0 6-10 7-13 1M50 128c0 6 10 7 13 1', stroke='#4A4450', width=2)
            + both(path('M30 124L4 119M30 129L3 131M31 134L7 142', stroke='#F7F9FC', width=1.3)) + '<rect x="-5" y="158" width="110" height="9" fill="#3B6FD6"/>'
            + ell(50, 169, 7.5, 7.5, '#F7C948') + path('M43 167h14', stroke='#C8951B', width=1.5) + ell(50, 171.5, 1.7, 1.7, '#7A5A12'))


def panda():
    return (base('panda', '#FFFFFF', '#E6E9EE') + both(path('M0 148c20-4 34 8 34 24s-14 32-34 32z', '#1E1F24')) + ell(50, 192, 22, 20, '#FFFFFF')
            + both(ell(27, 94, 13, 17, '#1E1F24', 24)) + eye(29, 94, 6.6, '#0B0B0D') + eye(71, 94, 6.6, '#0B0B0D') + both(ell(29, 94, 6.8, 7.6, 'none', 0, 'stroke="#5A4638" stroke-width="1.4"'))
            + path('M43 115c0-4 14-4 14 0 0 4-5 7-7 7s-7-3-7-7z', '#1E1F24') + path('M50 122v4c0 6-9 7-12 1M50 126c0 6 9 7 12 1', stroke='#1E1F24', width=2.2)
            + both(ell(14, 120, 7.5, 5, '#F8B5C0', 0, 'opacity=".8"')) + path('M66 200L92 118', stroke='#6DB24A', width=6) + path('M74 176l4 2M81 153l4 2M87 133l4 2', stroke='#4C8A31', width=1.8)
            + path('M90 124c-9-10-16-9-20-6 5 6 12 9 20 6zM92 122c2-9 0-15-5-19-3 7-1 14 5 19z', '#7FC95A'))


def bunny():
    return (base('bunny', '#FBF6F8', '#F3E3EA') + ell(50, 200, 34, 34, '#FFFFFF') + eye(28, 96, 7.5, '#3A2530') + eye(72, 96, 7.5, '#3A2530')
            + both(ell(15, 115, 9.5, 6.5, '#FFB3C7', 0, 'opacity=".85"')) + both(ell(41, 124, 11, 9, '#FFFFFF')) + path('M44 112h12c2 0 2 2 1 3l-5 4.500c-1 1-3 1-4 0l-5-4.500c-1-1-1-3 1-3z', '#F27C9B')
            + '<rect x="44.500" y="130" width="5.200" height="9" rx="1.600" fill="#fff" stroke="#D9C3CC" stroke-width=".9"/><rect x="50.300" y="130" width="5.200" height="9" rx="1.600" fill="#fff" stroke="#D9C3CC" stroke-width=".9"/>'
            + path('M50 120v5c0 5-9 7-13 1M50 125c0 5 9 7 13 1', stroke='#8A5A6A', width=2) + both(path('M28 122L5 118M28 127L5 130', stroke='#D9BFC9', width=1.2))
            + path('M50 168c-5-9-17-7-17 1 0 7 10 9 17 3 7 6 17 4 17-3 0-8-12-10-17-1z', '#7FB8F0') + ell(50, 170, 4, 4, '#4F8FD0')
            + ''.join(ell(x, y, 2.2, 2.2, '#F9C6D6') for x, y in ((64, 16), (80, 26), (92, 12), (72, 40), (90, 46), (12, 64), (88, 70), (8, 150), (92, 150))))


def axolotl():
    return (base('axo', '#FBC0D4', '#F293B8') + ell(50, 198, 32, 40, '#FFE0EA') + eye(20, 92, 6, '#2A1A26') + eye(80, 92, 6, '#2A1A26')
            + path('M26 108c8 14 40 14 48 0', stroke='#A83A68', width=3) + both(ell(13, 106, 8, 5.5, '#F56C9C', 0, 'opacity=".55"'))
            + ''.join(ell(x, y, r, r, '#E8709F', 0, 'opacity=".6"') for x, y, r in ((62, 18, 2.4), (74, 12, 1.8), (84, 24, 2.8), (70, 34, 1.7), (92, 40, 2), (40, 78, 1.6), (50, 72, 2), (60, 79, 1.6)))
            + both(path('M4 158c10-2 18 2 22 10M26 168l-9 0M26 168l-5 6M26 168l1 8', stroke='#E0568A', width=4))
            + ''.join(ell(x, y, r, r, 'none', 0, 'stroke="#fff" stroke-width="1.400" opacity=".9"') + ell(x - r * .3, y - r * .3, r * .22, r * .22, '#fff') for x, y, r in ((88, 128, 5), (80, 142, 3), (91, 146, 2.2), (12, 134, 3.4))))


def bee():
    return (base('bee', '#FFD24A', '#F2AE1C') + ''.join(f'<path d="M-5 {y}c30 9 80 9 110 0v15c-30 9-80 9-110 0z" fill="#2A2118"/>' for y in (136, 166)) + path('M-5 194c30 9 80 9 110 0v20H-5z', '#2A2118')
            + both(ell(17, 142, 22, 13, '#EAF6FF', -24, 'opacity=".88" stroke="#A9CBE0" stroke-width="1.300"') + path('M28 147C20 143 12 139 4 137', stroke='#A9CBE0', width=1.2))
            + eye(28, 90, 8) + eye(72, 90, 8) + both(ell(14, 107, 8, 5.5, '#FF9A7A', 0, 'opacity=".8"')) + path('M36 104c6 11 22 11 28 0z', '#5A2A1E') + path('M42 109c4 4 12 4 16 0-5-2-11-2-16 0z', '#F0657C')
            + ''.join(path(f'M{x} {y}l5 3v6l-5 3-5-3v-6z', stroke='#F0A21A', width=1.5) for x, y in ((66, 8), (76, 8), (86, 8), (71, 17), (81, 17), (91, 17), (76, 26), (86, 26), (91, 35))))


def shark():
    teeth = ''.join(path(f'M{23 + 9 * i} {122 + [3, 0, -1.2, -1.2, 0, 3][i]}l4.500 9 4.500-9z', '#fff') for i in range(6)) + ''.join(path(f'M{28 + 9 * i} {146 + [-4, 0, 1, 0, -4][i]}l4.500-8 4.500 8z', '#fff') for i in range(5))
    return (base('shark', '#7FA3BE', '#58809F') + path('M-5 132C20 96 80 96 105 132v80H-5z', '#F1F6FA') + path('M19 126c16-10 46-10 62 0-4 30-58 30-62 0z', '#8E1F33') + path('M34 141c8-6 24-6 32 0-6 8-26 8-32 0z', '#E5566F') + teeth
            + eye(20, 92, 6.5, '#0E141A') + eye(80, 92, 6.5, '#0E141A') + both(path('M12 82l14 3', stroke='#3F627E', width=3.2)) + both(ell(45, 86, 1.6, 2.2, '#3F627E'))
            + both(path('M4 160c5 5 5 11 1 17M11 158c6 6 6 13 1 20M18 157c6 7 6 15 1 22', stroke='#B7C9D8', width=2.4)) + ''.join(ell(x, y, 3, 2, '#9DBDD3') for x, y in ((66, 20), (82, 32), (90, 14), (70, 42))))


def watermelon():
    r = random.Random(4)
    seeds = ''.join(f'<g transform="translate({x + r.uniform(-3, 3):.1f} {y + r.uniform(-4, 4):.1f}) rotate({r.uniform(-28, 28):.0f})"><path d="M0-5C3.400-1 3.400 4 0 4.600-3.400 4-3.400-1 0-5z" fill="#22140F"/>'
                    '<ellipse cx="-.9" cy=".6" rx=".7" ry="1.500" fill="#8A6A5C"/></g>' for x, y in ((66, 14), (86, 20), (74, 38), (92, 48), (14, 68), (38, 66), (62, 62), (84, 74), (24, 90), (50, 88), (72, 98), (92, 104), (10, 112), (36, 112), (58, 122), (80, 128), (20, 134), (44, 140)))
    return (base('melon', '#FF5C64', '#F23E50') + seeds + path('M-5 152c34 14 76 14 110 0v60H-5z', '#FFC9BE') + path('M-5 158c34 14 76 14 110 0v60H-5z', '#F3F8DF') + path('M-5 165c34 14 76 14 110 0v60H-5z', '#3E9B4A')
            + ''.join(path(f'M{x} {170 + 9 * math.sin(math.pi * (x + 5) / 110) * 1.05:.1f}l3 9-4 8 4 9-3 14', stroke='#1F6430', width=5) for x in (4, 20, 36, 52, 68, 84, 98)))


def galaxy():
    r = random.Random(11)
    clouds = ''.join(f'<radialGradient id="n{i}"><stop stop-color="{c}" stop-opacity=".85"/><stop offset="1" stop-color="{c}" stop-opacity="0"/></radialGradient><ellipse cx="{x}" cy="{y}" rx="{w}" ry="{h}" fill="url(#n{i})" transform="rotate(-32 {x} {y})"/>'
                     for i, (c, x, y, w, h) in enumerate((('#B13BD6', 70, 70, 74, 34), ('#2F6BE0', 24, 120, 66, 34), ('#F0558F', 66, 110, 44, 17), ('#26C2D8', 84, 30, 36, 20), ('#7A3BE8', 30, 176, 60, 30))))
    stars = ''.join(ell(round(r.uniform(0, 100), 1), round(r.uniform(0, 200), 1), (s := round(r.choice((.35, .45, .6, .9)), 2)), s, r.choice(('#fff', '#fff', '#CFE2FF', '#FFE6C4')), 0, f'opacity="{r.uniform(.55, 1):.2f}"') for _ in range(170))
    glints = ''.join(path(f'M{x} {y - s}Q{x} {y} {x + s} {y}Q{x} {y} {x} {y + s}Q{x} {y} {x - s} {y}Q{x} {y} {x} {y - s}z', '#fff') for x, y, s in ((80, 56, 6), (18, 82, 5), (60, 30, 3.5), (88, 168, 5), (40, 190, 3.5)))
    ring = 'M22 152C10 166 20 168 46 156S88 126 78 124'
    planet = ('<defs><linearGradient id="pl" x2="1" y2="1"><stop stop-color="#FFD08A"/><stop offset="1" stop-color="#C8527C"/></linearGradient><clipPath id="pc"><circle cx="50" cy="140" r="20"/></clipPath></defs>'
              '<circle cx="50" cy="140" r="20" fill="url(#pl)"/><g clip-path="url(#pc)" opacity=".4" stroke="#8C2F63" fill="none">' + ''.join(f'<path d="M24 {y}c16 7 36 7 52-3" stroke-width="{w}"/>' for y, w in ((130, 3), (141, 5), (152, 2.5))) + '</g>'
              + path(ring, stroke='#FFE7BE', width=3.2) + path(ring, stroke='#B98AD0', width=1))
    return base('space', '#140E33', '#0A0820') + clouds + stars + glints + planet


def lava():
    r, cols, rows, d = random.Random(21), 5, 10, 20
    p = {(x, y): (x * d + (0 if x in (-1, cols + 1) else r.uniform(-6.5, 6.5)) + (y % 2) * 8 - 4, y * d + r.uniform(-6.5, 6.5)) for x in range(-1, cols + 2) for y in range(-1, rows + 2)}
    rocks = ''
    for x in range(-1, cols + 1):
        for y in range(-1, rows + 1):
            c = [p[x, y], p[x + 1, y], p[x + 1, y + 1], p[x, y + 1]]
            mx, my = sum(a for a, _ in c) / 4, sum(b for _, b in c) / 4
            k = .80 if r.random() < .8 else .6
            pts = ' '.join(f'{mx + (a - mx) * k:.1f},{my + (b - my) * k:.1f}' for a, b in c)
            top = ' '.join(f'{mx + (a - mx) * k * .72 - .8:.1f},{my + (b - my) * k * .72 - 1:.1f}' for a, b in c)
            shade = r.choice(('#2B1D1B', '#332220', '#3B2724'))
            rocks += f'<polygon points="{pts}" fill="{shade}" stroke="{shade}" stroke-width="3" stroke-linejoin="round"/><polygon points="{top}" fill="#4A322D" stroke="#4A322D" stroke-width="2" stroke-linejoin="round" opacity=".55"/>'
    glow = ''.join(f'<radialGradient id="g{i}"><stop stop-color="#FFF3A0"/><stop offset="1" stop-color="#FFB321" stop-opacity="0"/></radialGradient><circle cx="{x}" cy="{y}" r="{s}" fill="url(#g{i})"/>' for i, (x, y, s) in enumerate(((70, 72, 46), (24, 130, 40), (74, 176, 44))))
    return base('lava', '#FF6A1A', '#E8380C') + glow + rocks


def blossom():
    def flower(x, y, s, turn, petal='#F7A9C4'):
        petals = ''.join(f'<path d="M0 0C-7-3-8-12-3-15L0-12.500 3-15C8-12 7-3 0 0z" fill="{petal}" stroke="#EC7FA6" stroke-width=".7" transform="rotate({72 * i})"/>' for i in range(5))
        stamens = ''.join(f'<g transform="rotate({72 * i + 36})"><path d="M0 0V-5.500" stroke="#C7426F" stroke-width=".7"/><circle cy="-6" r="1" fill="#FFD86B"/></g>' for i in range(5))
        return f'<g transform="translate({x} {y}) rotate({turn}) scale({s})">{petals}{stamens}<circle r="1.800" fill="#C7426F"/></g>'
    bark = path('M104 176C78 168 70 150 54 138S28 112 22 92M54 138c16-4 26-16 30-34M70 156c-16 6-30 6-44 18M84 104c0-12 4-22 8-30', stroke='#6B4235', width=5) + path('M104 174C80 166 72 149 56 137', stroke='#8D5B49', width=1.6)
    petals = ''.join(ell(x, y, 3.2, 1.9, '#F7A9C4', t) for x, y, t in ((66, 12, 30), (88, 26, -20), (12, 64, 50), (40, 84, 10), (10, 150, -40), (50, 186, 20), (88, 192, -30), (74, 190, 60), (60, 56, -50), (14, 190, 15)))
    buds = ''.join(ell(x, y, 3.4, 4.4, '#E8618F', t) for x, y, t in ((92, 72, 15), (26, 176, -60), (58, 120, 30)))
    flowers = (flower(24, 90, 1.25, 10) + flower(50, 130, 1.05, 40, '#FBC3D6') + flower(84, 102, 1.3, -14) + flower(70, 154, 1.2, 22) + flower(38, 168, 1, 5, '#FBC3D6') + flower(30, 116, .8, 60, '#FBC3D6')
               + flower(76, 42, 1.1, 18, '#FBC3D6') + flower(92, 134, .85, 50) + flower(86, 168, .75, 0, '#FBC3D6'))
    return base('sky', '#FDE9F0', '#F8CBDB') + petals + bark + buds + flowers


def ear(x, y, rx, ry, fill, turn=0): return both(ell(x, y, rx, ry, fill, turn))


EARS = {
    'dog': ear(-5, 14, 11, 25, '#7A4A22', 14),
    'frog': both(ell(23, -6, 12, 12, '#4E9F3D') + ell(23, -7, 9, 9, '#F6F7EE') + ell(23, -7, 5, 5, '#15171A')),
    'cat': both(path('M8 6L14-18 34 2z', '#8D97A8', '#8D97A8', 5) + path('M14 1L17-11 27 0z', '#F2A7B5', '#F2A7B5', 3)),
    'panda': ear(17, -4, 13, 13, '#1E1F24'),
    'bunny': both(ell(30, -16, 8.5, 24, '#F7F1F4', -8) + ell(30, -16, 4.5, 17, '#F5A9C0', -8)),
    'axolotl': both(path('M6 8L-9-5M6 15L-13 9M6 22L-13 24', stroke='#E0568A', width=5) + ell(-9, -5, 3.8, 3.8, '#C93A72') + ell(-13, 9, 3.8, 3.8, '#C93A72') + ell(-13, 24, 3.8, 3.8, '#C93A72')),
    'bee': both(path('M36 2L30-15', stroke='#2A2118', width=3.4) + ell(30, -16, 4.4, 4.4, '#2A2118')),
    'shark': path('M36 6L60-10 64 6z', '#44647F', '#44647F', 6),
}
CASES = [dog, frog, cat, panda, bunny, axolotl, bee, shark, watermelon, galaxy, lava, blossom]


def small(draw):
    """The phone in its case as in the store: what stands out behind the back, and the camera on it."""
    lens = ''.join(f'<circle cx="18" cy="{y}" r="8.400" fill="#9AA0AA"/><circle cx="18" cy="{y}" r="7" fill="#0E0F12"/><circle cx="18" cy="{y}" r="4.400" fill="#2C3568"/><circle cx="16" cy="{y - 2}" r="1.300" fill="#fff"/>' for y in (18, 38))
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{VIEW}" width="{CELL}" height="{CELL}">{EARS.get(draw.__name__, "")}<clipPath id="c-{draw.__name__}"><rect width="100" height="200" rx="13"/></clipPath>'
            f'<g clip-path="url(#c-{draw.__name__})">{draw()}</g><rect x="7" y="7" width="42" height="42" rx="12.600" fill="#1B1E24" stroke="#C9CDD4" stroke-width="1.600"/>{lens}<circle cx="39" cy="18" r="3.400" fill="#F3EACB"/></svg>')


if __name__ == '__main__':
    OUT.mkdir(parents=True, exist_ok=True)
    sheet = pathlib.Path(tempfile.gettempdir()) / 'phoneos-cases.png'
    full = ''.join(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 100 200" preserveAspectRatio="none" width="{SIZE}" height="{SIZE}">{d()}</svg>' for d in CASES)
    shoot(f'<div style="width:{4 * SIZE}px">{full}</div>', sheet, 4 * SIZE, 3 * SIZE + 100)
    im = Image.open(sheet).convert('RGB')
    for i, d in enumerate(CASES):
        x, y = i % 4 * SIZE, i // 4 * SIZE
        im.crop((x, y, x + SIZE, y + SIZE)).save(OUT / f'{d.__name__}.png', optimize=True)
    # Drawn on black and on white: what differs is how transparent it is.
    small_ones = ''.join(map(small, CASES))
    shots = []
    for back in ('#000', '#fff'):
        shoot(f'<body style="background:{back}"><div style="width:{4 * CELL}px">{small_ones}</div></body>', sheet, 4 * CELL, 4 * CELL + 100)
        shots.append(Image.open(sheet).convert('RGB').crop((0, 0, 4 * CELL, 4 * CELL)))
    out = Image.new('RGBA', shots[0].size)
    out.putdata([(0, 0, 0, 0) if (a := 255 - (w[1] - b[1])) <= 0 else (*(min(255, c * 255 // a) for c in b), a) for b, w in zip(shots[0].getdata(), shots[1].getdata())])
    out.save(OUT / 'previews.png', optimize=True)
