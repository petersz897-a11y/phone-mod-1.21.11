"""Makes what the phone's App Store downloads: python store/build.py

Every game in src/ becomes one page without any outside parts, <id>.html, with an icon, <id>.png, and catalogue.json lists them
with their sizes and SHA-256. The phone reads these files from the main branch on GitHub: what is pushed there is in the store.
"""
import hashlib, json, pathlib, sys, tempfile

HERE = pathlib.Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / 'client-mod/icons'))
from make import shoot

GAMES = [
    ('snake', 'Garden Snake', '#2FA84F', 'Eat, grow, don\'t bite yourself', 'A hungry snake in a big garden. Every apple makes it longer and faster, and now and then a golden star brings five points at once.',
     'Swipe where the snake should go, or click the game and use the arrow keys.',
     '<path d="M5 17h8a3 3 0 0 0 0-6H9a3 3 0 0 1 0-6h7" fill="none" stroke="#0E3B20" stroke-width="5" stroke-linecap="round"/><path d="M5 17h8a3 3 0 0 0 0-6H9a3 3 0 0 1 0-6h7" fill="none" stroke="#B9F27C" stroke-width="3.400" stroke-linecap="round"/><circle cx="16.600" cy="4.300" r=".6" fill="#123"/><circle cx="18.600" cy="14.500" r="2.400" fill="#F0443A"/>'),
    ('bricks', 'Brick Bash', '#4D7CFF', 'Break the wall, keep the ball', 'Knock down wall after wall. Catch what falls out of the bricks: a wider bat, or two more balls.',
     'The bat follows your finger or the mouse; the arrow keys work too. Click to launch the ball.',
     ''.join(f'<rect x="{3.5 + 5.9 * x}" y="{4.5 + 3.2 * y}" width="5.200" height="2.500" rx=".7" fill="{c}"/>' for y, c in enumerate(('#FF5D5D', '#FFD93D', '#5BD96A')) for x in range(3) if (x, y) != (1, 2)) + '<circle cx="12" cy="15.300" r="1.500" fill="#fff"/><rect x="7.500" y="18.600" width="9" height="1.900" rx=".95" fill="#fff"/>'),
    ('bat', 'Cave Bat', '#7A4BE0', 'Flap through the dripstones', 'A little bat on its way home through a narrow cave. The lamps between the stones are worth an extra point.',
     'Click to flap, or use the up arrow. Keep a steady rhythm.',
     '<path d="M10 0h4l-1 6.500-1 1-1-1zM10 24h4l-1-4.500-1-1-1 1z" fill="#2A1F42"/><path d="M12 13c-3-4-7-4-9.500-2 2 0 2.500 1.200 2.500 2.500 1.500-.6 2.800 0 3.500 1.500h7c.7-1.500 2-2.100 3.500-1.500 0-1.300.5-2.500 2.500-2.500C19 9 15 9 12 13z" fill="#4B2F99"/><path d="M9 11.500l.3-3 2 1.700zM15 11.500l-.3-3-2 1.700z" fill="#D9C8FF"/><circle cx="12" cy="13" r="3.500" fill="#D9C8FF"/><circle cx="10.800" cy="12.600" r=".7" fill="#1A1030"/><circle cx="13.200" cy="12.600" r=".7" fill="#1A1030"/>'),
    ('dig', 'Dig Site', '#C9782E', 'Find every trap by thinking', 'Traps are buried under the sand. Every number tells how many of them touch that tile. Clear the site and a harder one waits.',
     'Click a tile to dig. Hold it, or choose Mark below, to put a flag on a trap. The first dig is always safe.',
     '<rect x="3.500" y="3.500" width="8" height="8" rx="1.600" fill="#E8D3AE"/><rect x="12.500" y="3.500" width="8" height="8" rx="1.600" fill="#F0B878"/><rect x="3.500" y="12.500" width="8" height="8" rx="1.600" fill="#F0B878"/><rect x="12.500" y="12.500" width="8" height="8" rx="1.600" fill="#E8D3AE"/><text x="7.500" y="9.900" text-anchor="middle" font-family="Segoe UI" font-weight="700" font-size="6.800" fill="#3D7BE0">1</text><text x="16.500" y="18.900" text-anchor="middle" font-family="Segoe UI" font-weight="700" font-size="6.800" fill="#E0483D">3</text><path d="M15.300 5v5.300" stroke="#4A2F1C" stroke-width="1" stroke-linecap="round"/><path d="M15.800 5l3.200 1.500-3.200 1.500z" fill="#E0342A"/>'),
    ('hop', 'Sky Hop', '#F2789F', 'Hop from step to step, up to the stars', 'Hop as high as you can. Blue steps move, brown ones break, and the yellow springs shoot you up.',
     'You hop by yourself. Steer with your finger, the mouse, or the arrow keys.',
     '<rect x="3" y="18.500" width="10" height="2.400" rx="1.200" fill="#3FA85C"/><rect x="14" y="13" width="7.500" height="2.200" rx="1.100" fill="#2F7BE0"/><ellipse cx="7.700" cy="7.600" rx="1.100" ry="2.800" fill="#fff" transform="rotate(-10 7.700 7.600)"/><ellipse cx="11.300" cy="7.600" rx="1.100" ry="2.800" fill="#fff" transform="rotate(10 11.300 7.600)"/><rect x="5.500" y="9" width="8" height="8" rx="3.600" fill="#fff"/><circle cx="8" cy="12.300" r=".8" fill="#3A1426"/><circle cx="11" cy="12.300" r=".8" fill="#3A1426"/>'),
    ('gems', 'Gem Match', '#8B45D9', 'Three in a row burst', 'Swap neighbours so that three or more gems of a kind meet. New ones fall from above, and every chain counts more. 25 moves, no hurry.',
     'Swipe a gem to its neighbour, or click one and then the other. If you wait, a possible move wiggles.',
     '<path d="M8 3.200L12 7.200 8 11.200 4 7.200z" fill="#FF5A6E"/><circle cx="16.200" cy="7.300" r="3.500" fill="#FFB020"/><rect x="4.600" y="13.400" width="6.800" height="6.800" rx="1.600" fill="#3FD27A"/><path d="M16.200 12.900l3.400 2v4l-3.400 2-3.400-2v-4z" fill="#4DA8FF"/><path d="M6.600 6.400l1.300-1.500M15 6l1-.8M6.300 15h1.700M15 15.400l1.200-.8" stroke="#fff" stroke-width=".9" stroke-linecap="round" opacity=".8"/>'),
    ('stack', 'Stack Up', '#2C9CDB', 'One more slab on the tower', 'Drop each slab right on the last one. What sticks out falls off. Three perfect drops in a row make the tower wider again.',
     'Click to drop the slab, or press the down arrow.',
     ''.join(f'<rect x="{x}" y="{y}" width="{w}" height="3" rx=".8" fill="{c}"/>' for x, y, w, c in ((5, 17.5, 14, '#1C4F8C'), (5.6, 14.2, 12.8, '#3BD0E8'), (6.6, 10.9, 11.2, '#8BE8C8'), (6.6, 7.6, 10, '#FFE27A'), (10.5, 3.6, 10, '#FF8FA8')))),
    ('rocks', 'Space Rocks', '#D94F2B', 'Clear the sky before it falls', 'Rocks come down faster and faster. Big ones break in two. Catch x3 for three shots at once and + for another life.',
     'Steer with your finger, the mouse, or the arrow keys. The ship shoots by itself.',
     '<path d="M12 8l3 6 3.800 4.500H14L12 20l-2-1.500H5.200L9 14z" fill="#fff"/><circle cx="12" cy="14.200" r="1.300" fill="#3D8BFF"/><path d="M4 4.500l3-1.300 2.300 1.600-.4 2.800-2.900 1L3.600 7zM15.500 3l2.800-.5 2.200 1.800-.7 2.600-2.600.6L15 5.600z" fill="#FFCBA8"/>'),
]


def page(game, name):
    parts = [(HERE / 'src' / f).read_text('utf-8') for f in ('kit.js', f'{game}.js')]
    return ('<!doctype html>\n<html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width"><title>' + name + '</title>\n'
            '<style>html,body{margin:0;height:100%;overflow:hidden;background:#10131c}canvas{display:block;width:100vw;height:100vh;touch-action:none;user-select:none}</style>\n'
            '<body><script>\n' + '\n'.join(parts) + '</script></body></html>\n')


def icon(colour, art):
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" width="256" height="256"><defs><linearGradient id="l" x2="0" y2="1"><stop stop-color="#fff" stop-opacity=".28"/>'
            f'<stop offset="1" stop-color="#000" stop-opacity=".18"/></linearGradient></defs><rect width="24" height="24" fill="{colour}"/><rect width="24" height="24" fill="url(#l)"/>{art}</svg>')


def sha(data): return hashlib.sha256(data).hexdigest()


if __name__ == '__main__':
    from PIL import Image
    sheet = pathlib.Path(tempfile.gettempdir()) / 'phoneos-games.png'
    shoot('<div style="width:1024px">' + ''.join(icon(c, art) for _, _, c, _, _, _, art in GAMES) + '</div>', sheet, 1024, 256 * ((len(GAMES) + 3) // 4) + 100)
    im, entries = Image.open(sheet).convert('RGB'), []
    for i, (game, name, colour, tagline, about, controls, _) in enumerate(GAMES):
        x, y = i % 4 * 256, i // 4 * 256
        im.crop((x, y, x + 256, y + 256)).save(HERE / f'{game}.png', optimize=True)
        html, png = page(game, name).encode('utf-8'), (HERE / f'{game}.png').read_bytes()
        (HERE / f'{game}.html').write_bytes(html)
        entries.append(dict(id=game, name=name, tagline=tagline, about=about, controls=controls, colour=colour, bytes=len(html), sha256=sha(html), iconBytes=len(png), iconSha256=sha(png)))
    (HERE / 'catalogue.json').write_bytes((json.dumps(dict(format=1, games=entries), indent=2) + '\n').encode('utf-8'))
    print(len(entries), 'games,', sum(e['bytes'] for e in entries) // 1024, 'KB')
