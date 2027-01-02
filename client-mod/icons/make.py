"""Draws the app icons: python icons/make.py [preview.png]

Every icon is a 24x24 drawing on a full square; the phone cuts the rounded shape. Microsoft Edge renders them, so nothing
has to be installed. Output: src/main/resources/assets/craftphone/icons/<app>.png, 256x256.
The marks of Google, YouTube, Twitch, TikTok and Discord belong to their owners and only label the apps that open those sites.
"""
import base64, math, os, pathlib, shutil, subprocess, sys, tempfile

HERE = pathlib.Path(__file__).resolve().parent
OUT = HERE.parent / 'src/main/resources/assets/craftphone/icons'
W = 'fill="#fff"'


def line(d, w=1.9, c='#fff', extra=''):
    return f'<path d="{d}" fill="none" stroke="{c}" stroke-width="{w}" stroke-linecap="round" stroke-linejoin="round" {extra}/>'


def gear(teeth=8, outer=8.0, inner=6.1, hole=2.7):
    pts = []
    for i in range(teeth):
        a = 2 * math.pi * i / teeth
        for r, o in ((inner, -.27), (outer, -.17), (outer, .17), (inner, .27)):
            pts.append((12 + r * math.sin(a + o), 12 - r * math.cos(a + o)))
    ring = 'M' + 'L'.join(f'{x:.2f} {y:.2f}' for x, y in pts) + 'Z'
    return (f'<path d="{ring} M{12 - hole} 12a{hole} {hole} 0 1 0 {2 * hole} 0a{hole} {hole} 0 1 0 {-2 * hole} 0z" {W} fill-rule="evenodd" '
            'stroke="#fff" stroke-width="1" stroke-linejoin="round"/>')


def rays(n, r1, r2, w, c, cx=12, cy=12):
    return ''.join(line(f'M{cx + r1 * math.sin(2 * math.pi * i / n):.2f} {cy - r1 * math.cos(2 * math.pi * i / n):.2f}'
                        f'L{cx + r2 * math.sin(2 * math.pi * i / n):.2f} {cy - r2 * math.cos(2 * math.pi * i / n):.2f}', w, c) for i in range(n))


TIKTOK = ('M12.525.02c1.31-.02 2.61-.01 3.91-.02.08 1.53.63 3.09 1.75 4.17 1.12 1.11 2.7 1.62 4.24 1.79v4.03c-1.44-.05-2.89-.35-4.2-.97-.57-.26-1.1-.59-1.62-.93-.01 '
          '2.92.01 5.84-.02 8.75-.08 1.4-.54 2.79-1.35 3.94-1.31 1.92-3.58 3.17-5.91 3.21-1.43.08-2.86-.31-4.08-1.03-2.02-1.19-3.44-3.37-3.65-5.71-.02-.5-.03-1-.01-1.49.18-1.9 '
          '1.12-3.72 2.58-4.96 1.66-1.44 3.98-2.13 6.15-1.72.02 1.48-.04 2.96-.04 4.44-.99-.32-2.15-.23-3.02.37-.63.41-1.11 1.04-1.36 1.75-.21.51-.15 1.07-.14 1.61.24 1.64 1.82 '
          '3.02 3.5 2.87 1.12-.01 2.19-.66 2.77-1.61.19-.33.4-.67.41-1.06.1-1.79.06-3.57.07-5.36.01-4.03-.01-8.05.02-12.07z')
TWITCH = 'M11.571 4.714h1.715v5.143H11.57zm4.715 0H18v5.143h-1.714zM6 0L1.714 4.286v15.428h5.143V24l4.286-4.286h3.428L22.286 12V0zm14.571 11.143l-3.428 3.428h-3.429l-3 3v-3H6.857V1.714h13.714Z'
DISCORD = ('M20.317 4.37a19.79 19.79 0 0 0-4.885-1.515.074.074 0 0 0-.079.037c-.21.375-.444.865-.608 1.25a18.27 18.27 0 0 0-5.487 0 12.64 12.64 0 0 0-.617-1.25.077.077 0 0 0-.079-.037A19.74 '
           '19.74 0 0 0 3.677 4.37a.07.07 0 0 0-.032.027C.533 9.046-.32 13.58.099 18.057a.082.082 0 0 0 .031.057 19.9 19.9 0 0 0 5.993 3.03.078.078 0 0 0 .084-.028 14.09 14.09 0 0 0 '
           '1.226-1.994.076.076 0 0 0-.041-.106 13.1 13.1 0 0 1-1.872-.892.077.077 0 0 1-.008-.128 10.2 10.2 0 0 0 .372-.292.074.074 0 0 1 .077-.01c3.928 1.793 8.18 1.793 12.062 0a.074.074 '
           '0 0 1 .078.01c.12.098.246.198.373.292a.077.077 0 0 1-.006.127 12.3 12.3 0 0 1-1.873.892.077.077 0 0 0-.041.107c.36.698.772 1.362 1.225 1.993a.076.076 0 0 0 .084.028 19.84 19.84 0 '
           '0 0 6.002-3.03.077.077 0 0 0 .032-.054c.5-5.177-.838-9.674-3.549-13.66a.061.061 0 0 0-.031-.03zM8.02 15.33c-1.183 0-2.157-1.085-2.157-2.419 0-1.333.956-2.419 2.157-2.419 1.21 0 '
           '2.176 1.096 2.157 2.42 0 1.333-.956 2.418-2.157 2.418zm7.975 0c-1.183 0-2.157-1.085-2.157-2.419 0-1.333.955-2.419 2.157-2.419 1.21 0 2.176 1.096 2.157 2.42 0 1.333-.946 2.418-2.157 2.418z')
GOOGLE = [('#EA4335', 'M24 9.5c3.54 0 6.71 1.22 9.21 3.6l6.85-6.85C35.9 2.38 30.47 0 24 0 14.62 0 6.51 5.38 2.56 13.22l7.98 6.19C12.43 13.72 17.74 9.5 24 9.5z'),
          ('#4285F4', 'M46.98 24.55c0-1.57-.15-3.09-.38-4.55H24v9.02h12.94c-.58 2.96-2.26 5.48-4.78 7.18l7.73 6c4.51-4.18 7.09-10.36 7.09-17.65z'),
          ('#FBBC05', 'M10.53 28.59c-.48-1.45-.76-2.99-.76-4.59s.27-3.14.76-4.59l-7.98-6.19C.92 16.46 0 20.12 0 24c0 3.88.92 7.54 2.56 10.78l7.97-6.19z'),
          ('#34A853', 'M24 48c6.48 0 11.93-2.13 15.89-5.81l-7.73-6c-2.15 1.45-4.92 2.3-8.16 2.3-6.26 0-11.57-4.22-13.47-9.91l-7.98 6.19C6.51 42.62 14.62 48 24 48z')]


def mark(d, size, c='#fff', dx=0, dy=0):
    o = (24 - size) / 2
    return f'<path transform="translate({o + dx} {o + dy}) scale({size / 24})" d="{d}" fill="{c}"/>'


# app: (top colour, bottom colour, drawing)
ICONS = {
    'store': ('#3FA9FF', '#0B5CE8', line('M8.6 9V7.400a3.400 3.400 0 0 1 6.800 0V9', 1.7) + f'<path d="M5.300 8.300h13.400l.9 9.700a2 2 0 0 1-2 2.200H6.400a2 2 0 0 1-2-2.200z" {W}/>' + line('M12 10.900v5.600M9.400 14.100l2.600 2.600 2.600-2.600', 1.7, '#0F66EA')),
    'messages': ('#67E36F', '#1FB53C', f'<path d="M12 5.2c-4.5 0-8 2.85-8 6.4 0 2.1 1.2 3.95 3.1 5.1-.1 1-.6 1.95-1.4 2.7 1.6-.05 3.05-.55 4.2-1.55.67.1 1.38.15 2.1.15 4.5 0 8-2.85 8-6.4s-3.5-6.4-8-6.4z" {W}/>'),
    'phone': ('#6BE673', '#1DB23A', f'<path transform="rotate(-45 12 12) translate(0 .6)" d="M3.2 13.9c-.5-1.5-.2-3 1-4C6.2 8.3 9 7.6 12 7.6s5.8.7 7.8 2.3c1.2 1 1.5 2.5 1 4l-.35 1c-.25.75-1 1.15-1.8 1l-2.4-.5c-.75-.15-1.25-.75-1.3-1.5l-.1-1.6c-1.8-.5-3.9-.5-5.7 0l-.1 1.6c-.05.75-.55 1.35-1.3 1.5l-2.4.5c-.8.15-1.55-.25-1.8-1z" {W}/>'),
    'friends': ('#5AB6FF', '#0A6CF0', f'<g fill="#fff"><g opacity=".62"><circle cx="16.2" cy="9.6" r="2.6"/><path d="M15.2 13.4c3.3-.5 5.9 1.4 5.9 4.1 0 .5-.4.9-.9.9h-4z"/></g><circle cx="9.4" cy="8.8" r="3.3"/><path d="M9.4 13.2c-3.8 0-6.5 2-6.5 4.5 0 .6.5 1 1.1 1h10.8c.6 0 1.1-.4 1.1-1 0-2.5-2.7-4.5-6.5-4.5z"/></g>'),
    'discover': ('#6FE0F5', '#1593D6', f'<circle cx="12" cy="12" r="7.6" fill="none" stroke="#fff" stroke-width="1.7"/><path d="M15.9 8.1l-2.2 5.6-5.6 2.2 2.2-5.6z" {W} stroke="#fff" stroke-width=".5" stroke-linejoin="round"/><circle cx="12" cy="12" r="1.05" fill="#1FA6DD"/>'),
    'profile': ('#8E8BFF', '#4B45D1', f'<circle cx="12" cy="8.7" r="3.7" {W}/><path d="M12 13.6c-4.3 0-7.3 2.3-7.3 4.9 0 .6.5 1 1.1 1h12.4c.6 0 1.1-.4 1.1-1 0-2.6-3-4.9-7.3-4.9z" {W}/>'),
    'gifts': ('#FF7A93', '#E8204A', line('M12 8.2C9.9 8.2 8 7.3 8 5.9c0-1 .75-1.7 1.65-1.7C11.2 4.2 12 6.3 12 8.2zM12 8.2c2.1 0 4-.9 4-2.3 0-1-.75-1.7-1.65-1.7C12.8 4.2 12 6.3 12 8.2z', 1.5)
              + f'<path d="M5 8.2h6.2v3.6H4.3V8.9c0-.4.3-.7.7-.7zM12.8 8.2H19c.4 0 .7.3.7.7v2.9h-6.9zM5.3 13.2h5.9v6.6H6.5c-.7 0-1.2-.5-1.2-1.2zM12.8 13.2h5.9v5.4c0 .7-.5 1.2-1.2 1.2h-4.7z" {W}/>'),
    'games': ('#7C5CFF', '#4326C9', f'<path d="M7.6 7.4h8.8c2.6 0 4.3 2 4.7 4.6l.55 3.6c.3 2-1 3.3-2.5 3.3-1 0-1.75-.5-2.3-1.35l-1-1.5H8.15l-1 1.5c-.55.85-1.3 1.35-2.3 1.35-1.5 0-2.8-1.3-2.5-3.3L2.9 12c.4-2.6 2.1-4.6 4.7-4.6z" {W}/>'
              + line('M8.1 9.9v3.6M6.3 11.7h3.6', 1.5, '#4B2FD0') + '<circle cx="15" cy="12.9" r="1.05" fill="#FF375F"/><circle cx="17.3" cy="10.6" r="1.05" fill="#20B34A"/>'),
    'browser': ('#4FA8FF', '#0B57D8', '<circle cx="12" cy="12" r="7.6" fill="none" stroke="#fff" stroke-width="1.5"/><ellipse cx="12" cy="12" rx="3.3" ry="7.6" fill="none" stroke="#fff" stroke-width="1.4"/>' + line('M4.6 12h14.8M5.6 8.3h12.8M5.6 15.7h12.8', 1.3)),
    'google': ('#FFFFFF', '#EEF0F3', ''.join(f'<path transform="translate(5.4 5.4) scale(.275)" d="{d}" fill="{c}"/>' for c, d in GOOGLE)),
    'youtube': ('#FFFFFF', '#EEF0F3', '<rect x="3.6" y="6.2" width="16.8" height="11.6" rx="3.5" fill="#FF0033"/><path d="M10.1 9.2v5.6l4.8-2.8z" fill="#fff" stroke="#fff" stroke-width=".4" stroke-linejoin="round"/>'),
    'twitch': ('#A970FF', '#7B2FF2', mark(TWITCH, 13.6, dy=.4)),
    'tiktok': ('#1E1E22', '#000000', mark(TIKTOK, 13.4, '#25F4EE', -.55, -.4) + mark(TIKTOK, 13.4, '#FE2C55', .55, .4) + mark(TIKTOK, 13.4)),
    'discord': ('#7D88FF', '#4752E0', mark(DISCORD, 15)),
    'notes': ('#FFFFFF', '#F1F1F4', '<rect width="24" height="6.6" fill="#FFC828"/><rect y="6.6" width="24" height=".5" fill="#D9A512"/>' + line('M5 11.2h14M5 14.8h14M5 18.4h8.5', 1.25, '#B4B6BE')),
    'todo': ('#FFB340', '#F27A00', line('M4.7 7.3l1.3 1.3 2.4-2.7M4.7 12.3l1.3 1.3 2.4-2.7', 1.6) + '<circle cx="6.5" cy="17.4" r="1.5" fill="none" stroke="#fff" stroke-width="1.3"/>' + line('M11.5 7.4h7.8M11.5 12.4h7.8M11.5 17.4h7.8', 1.7)),
    'calendar': ('#FFFFFF', '#F1F1F4', '<rect width="24" height="7" fill="#FF3B30"/><g fill="#fff"><circle cx="8" cy="3.5" r=".95"/><circle cx="16" cy="3.5" r=".95"/></g>'
                 '<text x="12" y="19" text-anchor="middle" font-family="Segoe UI" font-weight="600" font-size="11.4" letter-spacing="-.3" fill="#1C1C1E">31</text>'),
    'calculator': ('#4A4A4F', '#1D1D20', '<rect x="5" y="4.2" width="14" height="4.4" rx="1.3" fill="#D6D8DE"/>' + ''.join(f'<circle cx="{x}" cy="{y}" r="1.45" fill="{"#FF9F0A" if x > 16 else "#fff"}"/>' for y in (11.6, 15.2, 18.8) for x in (6.5, 10.17, 13.84, 17.5))),
    'clock': ('#2C2C30', '#0B0B0D', '<circle cx="12" cy="12" r="8.5" fill="#fff"/>' + rays(12, 6.7, 7.4, .55, '#8E8E93') + line('M12 12V7.4', 1.3, '#1C1C1E') + line('M12 12l3.3 2', 1.3, '#1C1C1E') + line('M12 13.4l-.1-7.2', .5, '#FF9500', 'transform="rotate(205 12 12)"') + '<circle cx="12" cy="12" r=".95" fill="#FF9500"/>'),
    'weather': ('#4DB5FF', '#1167D8', '<circle cx="8.9" cy="8.9" r="3.6" fill="#FFD43A"/>' + rays(8, 4.9, 6.1, 1.1, '#FFD43A', 8.9, 8.9) + f'<path d="M9 19.2a3.6 3.6 0 0 1-.35-7.18 4.9 4.9 0 0 1 9.35 1.1 3.1 3.1 0 0 1-.2 6.08z" {W}/>'),
    'servers': ('#4FCBE0', '#127E9C', ''.join(f'<rect x="4.6" y="{y}" width="14.8" height="4.2" rx="1.4" {W}/><circle cx="7.4" cy="{y + 2.1}" r=".85" fill="#22C55E"/>' + line(f'M13 {y + 2.1}h3.8', .95, '#1A8BA8') for y in (4.7, 9.9, 15.1))),
    'waypoints': ('#8BD74B', '#3F9A1C', f'<path fill-rule="evenodd" d="M12 3.9c-3.4 0-6.1 2.65-6.1 5.95 0 4.2 4.4 8.55 5.6 9.9.27.3.73.3 1 0 1.2-1.35 5.6-5.7 5.6-9.9 0-3.3-2.7-5.95-6.1-5.95zm0 8.45a2.45 2.45 0 1 1 0-4.9 2.45 2.45 0 0 1 0 4.9z" {W}/>'),
    'recorder': ('#FF6A5E', '#D9201A', f'<rect x="3.6" y="7" width="11.6" height="10" rx="2.6" {W}/><path d="M16.4 10.6l3.1-2.1c.5-.35 1.1 0 1.1.55v5.9c0 .55-.6.9-1.1.55l-3.1-2.1z" {W}/><circle cx="9.4" cy="12" r="2.1" fill="#EE3A31"/>'),
    'camera': ('#F2F2F5', '#C9CBD2', '<path d="M8.6 7.2l1-1.7c.25-.4.6-.6 1.05-.6h2.7c.45 0 .8.2 1.05.6l1 1.7h2.7c1.1 0 1.9.8 1.9 1.9v7.7c0 1.1-.8 1.9-1.9 1.9H5.9c-1.1 0-1.9-.8-1.9-1.9V9.1c0-1.1.8-1.9 1.9-1.9z" fill="#2C2C30"/><circle cx="12" cy="12.9" r="4" fill="none" stroke="#F2F2F5" stroke-width="1.3"/><circle cx="12" cy="12.9" r="2.1" fill="#4DA3FF"/><circle cx="17.5" cy="9.6" r=".8" fill="#FFD43A"/>'),
    'screenshots': ('#FFFFFF', '#F0F0F4', '<defs><linearGradient id="sky" x2="0" y2="1"><stop stop-color="#C99BFF"/><stop offset="1" stop-color="#FF8FB4"/></linearGradient><clipPath id="pic"><rect x="4" y="5.2" width="16" height="13.6" rx="2.4"/></clipPath></defs>'
                    '<g clip-path="url(#pic)"><rect x="4" y="5" width="16" height="14" fill="url(#sky)"/><circle cx="15.6" cy="9.3" r="1.7" fill="#FFE27A"/><path d="M4 16.6l4.4-5 4.4 5.2v3H4z" fill="#7A3FD0"/><path d="M9.4 18.8l4.7-4.9 5.9 5.2v1H9z" fill="#5524A6"/></g>'),
    'search': ('#A9ADB6', '#6A6E78', '<circle cx="10.7" cy="10.7" r="5.3" fill="none" stroke="#fff" stroke-width="2.1"/>' + line('M14.8 14.8l4 4', 2.5)),
    'notifications': ('#FF7469', '#E2251B', f'<path d="M12 4a1.3 1.3 0 0 1 1.3 1.3v.35c2.35.55 3.9 2.55 3.9 5.1v2.75l1.35 2.05c.35.55 0 1.2-.65 1.2H6.1c-.65 0-1-.65-.65-1.2L6.8 13.5v-2.75c0-2.55 1.55-4.55 3.9-5.1V5.3A1.3 1.3 0 0 1 12 4zM9.9 17.9h4.2a2.1 2.1 0 0 1-4.2 0z" {W}/>'),
    'settings': ('#A4A8B1', '#5E626C', gear()),
}


def svg(name):
    top, bottom, art = ICONS[name]
    return (f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24" width="256" height="256"><defs><linearGradient id="bg-{name}" x2="0" y2="1">'
            f'<stop stop-color="{top}"/><stop offset="1" stop-color="{bottom}"/></linearGradient><radialGradient id="light-{name}" cx=".28" cy="0" r="1"><stop stop-color="#fff" stop-opacity=".34"/><stop offset="1" stop-color="#fff" stop-opacity="0"/></radialGradient>'
            f'<filter id="lift-{name}" x="-20%" y="-20%" width="140%" height="150%"><feDropShadow dx="0" dy=".55" stdDeviation=".55" flood-color="#000" flood-opacity=".3"/></filter></defs>'
            f'<rect width="24" height="24" fill="url(#bg-{name})"/><rect width="24" height="24" fill="url(#light-{name})"/><g filter="url(#lift-{name})">{art}</g></svg>')


def shoot(html, png, w, h):
    edge = next(p for p in (pathlib.Path(os.environ[v]) / 'Microsoft/Edge/Application/msedge.exe' for v in ('ProgramFiles(x86)', 'ProgramFiles')) if p.exists())
    t = tempfile.mkdtemp()
    try:
        page = pathlib.Path(t) / 'page.html'
        page.write_text(f'<!doctype html><meta charset="utf-8"><style>*{{margin:0}}svg{{display:block;float:left}}</style>{html}', 'utf-8')
        subprocess.run([str(edge), '--headless=new', '--disable-gpu', '--hide-scrollbars', '--force-device-scale-factor=1', f'--user-data-dir={t}/profile',
                        f'--window-size={w},{h}', f'--screenshot={png}', page.as_uri()], check=True, capture_output=True, timeout=60)
    finally:
        shutil.rmtree(t, ignore_errors=True)  # Edge may still be closing


if __name__ == '__main__':
    from PIL import Image
    names = list(ICONS)
    sheet = pathlib.Path(tempfile.gettempdir()) / 'craftphone-icons.png'
    shoot('<div style="width:1280px">' + ''.join(map(svg, names)) + '</div>', sheet, 1280, 256 * math.ceil(len(names) / 5) + 100)
    im = Image.open(sheet).convert('RGB')
    OUT.mkdir(parents=True, exist_ok=True)
    for i, n in enumerate(names):
        x, y = i % 5 * 256, i // 5 * 256
        im.crop((x, y, x + 256, y + 256)).save(OUT / f'{n}.png', optimize=True)
    if len(sys.argv) > 1: # as on the phone, large and in the size of a small screen
        def tile(n, size):
            data = base64.b64encode((OUT / f'{n}.png').read_bytes()).decode()
            return f'<div style="float:left;width:{size * 1.4}px;height:{size * 1.4}px"><img src="data:image/png;base64,{data}" style="width:{size}px;height:{size}px;border-radius:{size * .23}px"></div>'
        shoot('<body style="background:linear-gradient(#1b2436,#0c0f16);padding:24px"><div style="width:1090px;float:left">' + ''.join(tile(n, 150) for n in names) + '</div><div style="width:260px;float:left">' + ''.join(tile(n, 36) for n in names) + '</div>', pathlib.Path(sys.argv[1]).resolve(), 1420, 1110)
