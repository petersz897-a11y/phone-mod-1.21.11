const COLS = 9, SIZE = 38, LEFT = 9, TOP = 54, NUMBERS = ['', '#3D7BE0', '#2E9E4F', '#E0483D', '#7A3DC9', '#B8642A', '#1F9DA8', '#33363F', '#8A8F9C'];
let rows, field, level, fresh, flagging, timer, pressed, long, left, done;
const cell = (x, y) => x >= 0 && y >= 0 && x < COLS && y < rows ? field[y * COLS + x] : null;
const around = c => { const out = []; for (let y = -1; y < 2; y++) for (let x = -1; x < 2; x++) if (x || y) { const n = cell(c.x + x, c.y + y); if (n) out.push(n); } return out; };
const traps = () => Math.min(Math.floor(COLS * rows * .22), 9 + level * 3);
function lay() { rows = Math.floor((H - TOP - 66) / SIZE); field = []; for (let y = 0; y < rows; y++) for (let x = 0; x < COLS; x++) field.push({x, y, trap: false, open: false, flag: false, n: 0}); fresh = true; done = 0; left = traps(); pressed = null; }
function open(c) {
    if (c.flag || c.open) return;
    if (fresh) { // the first dig is always safe, with room around it
        fresh = false;
        const near = new Set([c, ...around(c)]), rest = field.filter(f => !near.has(f));
        for (let i = traps(); i > 0; i--) rest.splice(int(rest.length), 1)[0].trap = true;
        for (const f of field) f.n = around(f).filter(a => a.trap).length;
    }
    if (c.trap) { for (const f of field) if (f.trap) f.open = true; burst(...mid(c), '#FF7A3D', 26, 240); over('Boom!'); return; }
    for (const todo = [c]; todo.length;) { const f = todo.pop(); if (f.open || f.flag) continue; f.open = true; score++; if (!f.n) todo.push(...around(f)); }
    if (field.every(f => f.open || f.trap)) { score += 20 + level * 5; done = 1.4; for (let i = 0; i < 5; i++) burst(rnd(60, 300), rnd(150, H - 150), pick(['#FFD447', '#5BD96A', '#4DA3FF']), 14, 200); }
}
const mid = c => [LEFT + c.x * SIZE + SIZE / 2, TOP + c.y * SIZE + SIZE / 2];
function flag(c) { if (!c.open && (c.flag || left > 0)) { c.flag = !c.flag; left += c.flag ? -1 : 1; } }
play({
    id: 'dig', title: 'Dig Site', colour: '#C9782E', calm: true, help: 'Dig up every safe tile. A number tells how many traps touch it. Hold a tile to mark it.',
    start() { level = 1; flagging = false; lay(); },
    step(dt) { if (done > 0 && (done -= dt) <= 0) { level++; lay(); } if (pressed && !long && (timer += dt) > .35) { long = true; flag(pressed); } },
    draw() {
        sky('#7A5230', '#4A2F1C');
        for (const c of field) {
            const x = LEFT + c.x * SIZE + 1.5, y = TOP + c.y * SIZE + 1.5, s = SIZE - 3, [mx, my] = mid(c);
            if (c.open) {
                box(x, y, s, s, 6, '#E8D3AE');
                if (c.trap) { ball(mx, my, 10, '#2B2B33'); for (let i = 0; i < 8; i++) { const a = i * Math.PI / 4; shape('#2B2B33', mx + Math.cos(a) * 15, my + Math.sin(a) * 15, mx + Math.cos(a + .35) * 9, my + Math.sin(a + .35) * 9, mx + Math.cos(a - .35) * 9, my + Math.sin(a - .35) * 9); } ball(mx - 3, my - 3, 3, '#8E93A3'); }
                else if (c.n) text(c.n, mx, my + 1, 21, NUMBERS[c.n]);
            } else {
                box(x, y, s, s, 6, c === pressed ? '#8C5B33' : '#9C6A3C'); box(x, y, s, s - 5, 6, c === pressed ? '#A56F42' : '#BE8750'); ball(x + 10, y + 10, 2, '#A06F41'); ball(x + 24, y + 20, 2.4, '#A06F41');
                if (c.flag) { g.fillStyle = '#4A2F1C'; g.fillRect(mx - 6, my - 12, 3, 22); shape('#F0443A', mx - 3, my - 12, mx + 11, my - 6, mx - 3, my); }
            }
        }
        const y = H - 54;
        box(12, y, 160, 42, 14, flagging ? '#5A3A22' : '#2F9E5A'); text('Dig', 92, y + 22, 18);
        box(188, y, 160, 42, 14, flagging ? '#D9463C' : '#5A3A22'); text('Mark  ' + left, 268, y + 22, 18);
        text(done > 0 ? 'All clear!' : 'Level ' + level, W / 2, 26, 15, done > 0 ? '#FFE27A' : 'rgba(255,255,255,.8)');
    },
    down(x, y) { if (y > H - 60) { flagging = x > W / 2; return; } if (done > 0) return; pressed = cell(Math.floor((x - LEFT) / SIZE), Math.floor((y - TOP) / SIZE)); long = false; timer = 0; },
    up(x, y) { const c = pressed; pressed = null; if (!c || long || done > 0 || cell(Math.floor((x - LEFT) / SIZE), Math.floor((y - TOP) / SIZE)) !== c) return; if (flagging) flag(c); else open(c); }
});
