const COLS = 7, SIZE = 49, LEFT = 8.5, MOVES = 25, COLOURS = ['#F2495C', '#FFB020', '#35C46A', '#3D9BFF', '#B266FF', '#F4F7FF'];
let rows, above, grid, busy, moves, chosen, chain, from, tip, idle;
const get = (x, y) => x >= 0 && y >= 0 && x < COLS && y < rows ? grid[y][x] : null;
const gem = () => ({c: int(6), dx: 0, dy: 0, s: 1});
function matches() {
    const hit = new Set();
    for (const [dx, dy] of [[1, 0], [0, 1]]) for (let y = 0; y < rows; y++) for (let x = 0; x < COLS; x++) {
        const c = grid[y][x].c, run = [grid[y][x]];
        while (get(x + dx * run.length, y + dy * run.length)?.c === c) run.push(get(x + dx * run.length, y + dy * run.length));
        if (run.length > 2) run.forEach(r => hit.add(r));
    }
    return hit;
}
function swap(a, b) { const k = grid[a[1]][a[0]]; grid[a[1]][a[0]] = grid[b[1]][b[0]]; grid[b[1]][b[0]] = k; }
function possible() { for (let y = 0; y < rows; y++) for (let x = 0; x < COLS; x++) for (const [dx, dy] of [[1, 0], [0, 1]]) if (get(x + dx, y + dy)) { const a = [x, y], b = [x + dx, y + dy]; swap(a, b); const ok = matches().size > 0; swap(a, b); if (ok) return [a, b]; } return null; }
function fill() { do for (let y = 0; y < rows; y++) { grid[y] = []; for (let x = 0; x < COLS; x++) do grid[y][x] = gem(); while (get(x - 1, y)?.c === grid[y][x].c && get(x - 2, y)?.c === grid[y][x].c || get(x, y - 1)?.c === grid[y][x].c && get(x, y - 2)?.c === grid[y][x].c); } while (!possible()); }
function attempt(a, b) {
    if (busy || !get(...b)) return;
    chosen = tip = null; idle = 0;
    swap(a, b);
    const ok = matches().size > 0, p = get(...a), q = get(...b);
    if (!ok) swap(a, b); else { moves--; chain = 0; }
    const d = [(b[0] - a[0]) * SIZE, (b[1] - a[1]) * SIZE];
    if (ok) { p.dx = d[0]; p.dy = d[1]; q.dx = -d[0]; q.dy = -d[1]; } else { get(...a).dx = d[0] * .35; get(...a).dy = d[1] * .35; }
    busy = .17;
}
function settle() {
    const hit = matches();
    if (hit.size) {
        chain++;
        score += hit.size * 10 * chain;
        for (let y = 0; y < rows; y++) for (let x = 0; x < COLS; x++) if (hit.has(grid[y][x])) burst(LEFT + (x + .5) * SIZE, above + (y + .5) * SIZE, COLOURS[grid[y][x].c], 5, 120);
        for (let x = 0; x < COLS; x++) {
            const stay = []; for (let y = rows - 1; y >= 0; y--) if (!hit.has(grid[y][x])) stay.push([grid[y][x], y]);
            for (let y = rows - 1, i = 0; y >= 0; y--, i++) if (i < stay.length) { grid[y][x] = stay[i][0]; grid[y][x].dy = (stay[i][1] - y) * SIZE; } else { grid[y][x] = gem(); grid[y][x].dy = -(rows - stay.length) * SIZE; }
        }
        busy = .3;
    } else if (moves <= 0) over(score > 2500 ? 'Brilliant!' : 'No moves left');
    else if (!possible()) fill();
}
function draw1(c, x, y, s) { // every colour has its own shape
    g.save(); g.translate(x, y); g.scale(s, s);
    const dark = ['#B8243A', '#D07E00', '#1E8F48', '#1E6CC4', '#7C36C9', '#B7C0DA'][c], p = n => { const a = []; for (let i = 0; i < n; i++) a.push(Math.sin(i * 2 * Math.PI / n) * 18, -Math.cos(i * 2 * Math.PI / n) * 18); return a; };
    for (const [fill, k] of [[dark, 1.08], [COLOURS[c], .88]]) { g.save(); g.scale(k, k); if (c === 0) { g.rotate(Math.PI / 4); box(-14, -14, 28, 28, 5, fill); } else if (c === 1) ball(0, 0, 17, fill); else if (c === 2) box(-15.500, -15.500, 31, 31, 7, fill); else if (c === 3) shape(fill, ...p(6)); else if (c === 4) shape(fill, 0, -18, 19, 13, -19, 13); else shape(fill, ...p(5)); g.restore(); }
    g.globalAlpha = .5; g.fillStyle = '#fff'; g.beginPath(); g.ellipse(-4, -6, 5, 3, -.6, 0, 7); g.fill(); g.globalAlpha = 1; g.restore();
}
const spot = (x, y) => [Math.floor((x - LEFT) / SIZE), Math.floor((y - above) / SIZE)];
play({
    id: 'gems', title: 'Gem Match', colour: '#B266FF', calm: true, help: 'Swipe a gem to its neighbour. Three in a row burst. You have 25 moves.',
    start() { rows = Math.min(11, Math.floor((H - 130) / SIZE)); above = Math.max(84, (H - rows * SIZE) / 2 + 20); grid = []; fill(); moves = MOVES; busy = 0; chosen = from = tip = null; chain = idle = 0; },
    step(dt) {
        for (const row of grid) for (const c of row) { const k = Math.min(1, dt * 15); c.dx -= c.dx * k; c.dy -= c.dy * k; }
        if (busy > 0) { busy -= dt; if (busy <= 0) { busy = 0; settle(); } } else if ((idle += dt) > 7 && !tip) tip = possible();
    },
    draw(t) {
        sky('#2A1B52', '#120C2A');
        box(LEFT - 4, above - 4, COLS * SIZE + 8, rows * SIZE + 8, 14, 'rgba(255,255,255,.06)');
        g.save(); g.beginPath(); g.rect(0, above - 4, W, rows * SIZE + 8); g.clip();
        for (let y = 0; y < rows; y++) for (let x = 0; x < COLS; x++) {
            const c = grid[y][x], cx = LEFT + (x + .5) * SIZE, cy = above + (y + .5) * SIZE;
            if ((x + y) % 2) box(cx - SIZE / 2 + 1, cy - SIZE / 2 + 1, SIZE - 2, SIZE - 2, 8, 'rgba(255,255,255,.05)');
            if (chosen && chosen[0] === x && chosen[1] === y) box(cx - SIZE / 2 + 1, cy - SIZE / 2 + 1, SIZE - 2, SIZE - 2, 8, 'rgba(255,255,255,.3)');
            const hint = tip && tip.some(p => p[0] === x && p[1] === y);
            draw1(c.c, cx + c.dx, cy + c.dy, hint ? 1 + Math.sin(t * 8) * .09 : 1);
        }
        g.restore();
        text(moves, W / 2, 46, 30, moves < 6 ? '#FF8A8A' : '#fff'); text('moves', W / 2, 68, 12, 'rgba(255,255,255,.6)', 'center', 600);
    },
    down(x, y) { if (busy) return; const s = spot(x, y); if (!get(...s)) { chosen = null; return; } if (chosen && Math.abs(chosen[0] - s[0]) + Math.abs(chosen[1] - s[1]) === 1) { attempt(chosen, s); from = null; return; } chosen = s; from = [x, y]; },
    move(x, y, held) { if (!held || !from || !chosen || busy) return; const dx = x - from[0], dy = y - from[1]; if (Math.max(Math.abs(dx), Math.abs(dy)) < 18) return; from = null; attempt(chosen, Math.abs(dx) > Math.abs(dy) ? [chosen[0] + Math.sign(dx), chosen[1]] : [chosen[0], chosen[1] + Math.sign(dy)]); }
});
